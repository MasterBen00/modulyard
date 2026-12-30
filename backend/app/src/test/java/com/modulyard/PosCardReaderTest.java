package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.PosDesk.line;
import static com.modulyard.PosDesk.pay;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** With the practice reader: an amount that ends in .13 is refused, .77 waits until it is cancelled, and .99 cannot be sent back. */
class PosCardReaderTest extends IntegrationTest {

    private static final String PAYMENTS = "/api/pos/card-payments", READERS = "/api/pos/settings/readers";

    @Autowired JobWorker worker;
    private Browser owner;
    private PosDesk p;
    private String item;

    private void shop(String name) {
        owner = signUp(name);
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh")).ok();
        var unit = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc", "decimals", 0));
        item = add(owner, "catalogue.item", Map.of("name", "Haircut", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", 10));
        p = new PosDesk(owner).open(100);
    }

    /** What a shop does once, in the settings. */
    static void connect(Browser owner, PosDesk p) {
        owner.post("/api/connections", Map.of("connector", "fake-terminal", "settings", Map.of("account", "a", "key", "practice-key"))).ok();
        owner.put(READERS + "/" + p.till, Map.of("reader", "front")).ok();
        var card = owner.get("/api/records/pos.method/" + p.card).ok().body().get("record");
        var values = new HashMap<String, Object>(Map.of("onReader", true));
        owner.put("/api/records/pos.method/" + p.card, Map.of("version", card.get("version").asInt(), "values", values)).ok();
    }

    static Map<String, Object> asked(PosDesk p, String bill, Object amount) { return Map.of("key", UUID.randomUUID().toString(), "billKey", bill, "shiftId", p.shift, "methodId", p.card, "amount", amount); }

    private JsonNode read(String bill, Object amount) { return owner.post(PAYMENTS, asked(p, bill, amount)).ok().body(); }
    private Map<String, Object> byCard(JsonNode payment, Object amount) { return Map.of("methodId", p.card, "amount", amount, "reference", payment.get("reference").asString()); }
    private JsonNode record(String id) { return p.record("pos.card_payment", id); }
    private JsonNode payments() { return owner.post("/api/records/pos.card_payment/find", Map.of()).ok().body().get("rows"); }

    @Test
    void theReaderTakesTheMoneyAndTheReceiptKnowsIt() {
        shop("Reader shop");
        assertThat(owner.get(READERS).ok().body().get("ready").asBoolean()).isFalse();
        owner.post(PAYMENTS, asked(p, "b", 10)).is(400);
        var bill = UUID.randomUUID().toString();
        owner.post(PAYMENTS, asked(p, bill, 10)).is(409);
        connect(owner, p);
        assertThat(owner.get(READERS).ok().body().get("readers").findValuesAsString("name")).contains("Practice reader");
        owner.put(READERS + "/" + p.till, Map.of("reader", "unknown")).is(422);
        assertThat(p.start().get("tills").get(0).get("reader").asBoolean()).isTrue();
        owner.post(PAYMENTS, asked(p, bill, "10.123")).is(422);

        var ask = asked(p, bill, 10);
        var paid = owner.post(PAYMENTS, ask).ok().body();
        assertThat(paid.get("state").asString()).isEqualTo("PAID");
        assertThat(owner.post(PAYMENTS, ask).ok().body().get("id")).as("the same request again").isEqualTo(paid.get("id"));
        // The till was closed before the sale was saved, and the bill finds its payment.
        assertThat(owner.get("/api/pos/bills/" + bill + "/card-payments").ok().body()).singleElement().isEqualTo(paid);

        assertThat(p.send(p.sale(12, List.of(line(item, 1, 12)), List.of(byCard(paid, 12)))).is(409).body().toString()).contains("another amount");
        p.sequence--;
        var sale = p.send(p.sale(10, List.of(line(item, 1, 10)), List.of(byCard(paid, 10)))).ok().body().get("id").asString();
        assertThat(record(paid.get("id").asString()).get("saleId").asString()).isEqualTo(sale);
        assertThat(owner.get("/api/pos/bills/" + bill + "/card-payments").ok().body()).isEmpty();
        assertThat(p.send(p.sale(10, List.of(line(item, 1, 10)), List.of(byCard(paid, 10)))).is(409).body().toString()).contains("another receipt");
        p.sequence--;
        // Another machine still works, with the number on its slip.
        p.send(p.sale(10, List.of(line(item, 1, 10)), List.of(Map.of("methodId", p.card, "amount", 10, "reference", "SLIP 17")))).ok();
    }

    @Test
    void aRefusedCardIsAskedAgainAndACancelledOneIsOver() {
        shop("Refused");
        connect(owner, p);
        var bill = UUID.randomUUID().toString();
        var refused = read(bill, "10.13");
        assertThat(refused.get("state").asString()).isEqualTo("FAILED");
        assertThat(refused.get("problem").asString()).isEqualTo("Your card was declined.");
        assertThat(owner.post(PAYMENTS + "/" + refused.get("id").asString() + "/again").ok().body().get("reference")).as("the same payment, so nobody pays twice").isEqualTo(refused.get("reference"));
        p.send(p.sale("10.13", List.of(line(item, 1, "10.13")), List.of(byCard(refused, "10.13")))).is(409);
        p.sequence--;

        var waiting = read(bill, "10.77");
        assertThat(waiting.get("state").asString()).isEqualTo("WAITING");
        // The next customer: what was left halfway leaves the reader first.
        assertThat(read(UUID.randomUUID().toString(), 5).get("state").asString()).isEqualTo("PAID");
        assertThat(record(waiting.get("id").asString()).get("state").asString()).isEqualTo("CANCELLED");
        var second = read(bill, "11.77");
        assertThat(owner.post(PAYMENTS + "/" + second.get("id").asString() + "/cancel").ok().body().get("state").asString()).isEqualTo("CANCELLED");

        // A reader that is switched off says so at once.
        owner.put(READERS + "/" + p.till, Map.of("reader", "back")).ok();
        var off = read(bill, 8);
        assertThat(off.get("state").asString()).isEqualTo("FAILED");
        assertThat(off.get("problem").asString()).contains("off or has no internet");
    }

    @Test
    void aReturnGoesBackToTheSameCard() {
        shop("Card returns");
        connect(owner, p);
        var paid = read(UUID.randomUUID().toString(), 20);
        var receipt = p.receipt(p.send(p.sale(20, List.of(line(item, 2, 10)), List.of(byCard(paid, 20)))).ok().body().get("id").asString());
        var card = "/api/pos/sale-lines/" + receipt.get("lines").get(0).get("id").asString() + "/card";
        assertThat(Books.number(owner.get(card).ok().body().get("left"))).isEqualByComparingTo("20");
        // Without a manager nothing is given back, not even on the card.
        p.send(p.sale(-10, List.of(p.back(receipt, 0, 1)), List.of(byCard(paid, -10)))).is(403);
        p.sequence--;
        assertThat(payments()).hasSize(1);
        var back = p.send(p.sale(-10, List.of(p.back(receipt, 0, 1)), List.of(byCard(paid, -10)), "approvalId", p.approval())).ok().body().get("id").asString();
        worker.runWaiting();
        var refund = payments().valueStream().map(r -> record(r.get("id").asString())).filter(r -> r.hasNonNull("refundOfId")).findFirst().orElseThrow();
        assertThat(refund.get("state").asString()).isEqualTo("PAID");
        assertThat(refund.get("saleId").asString()).isEqualTo(back);
        assertThat(Books.number(owner.get(card).ok().body().get("left"))).isEqualByComparingTo("10");
    }

    @Test
    void aPaymentWithoutAReceiptGoesBackAndARefusedRefundIsSeen() {
        shop("No receipt");
        connect(owner, p);
        var paid = read(UUID.randomUUID().toString(), "10.99");
        var undo = PAYMENTS + "/" + paid.get("id").asString() + "/undo";
        owner.post(undo).ok();
        owner.post(undo).is(409);
        worker.runWaiting();
        var refund = payments().valueStream().map(r -> r.get("id").asString()).filter(id -> record(id).hasNonNull("refundOfId")).findFirst().orElseThrow();
        assertThat(record(refund).get("state").asString()).isEqualTo("FAILED");
        assertThat(record(refund).get("problem").asString()).contains("could not be sent back");
        var version = owner.get("/api/records/pos.card_payment/" + refund).ok().body().get("record").get("version").asInt();
        owner.post("/api/records/pos.card_payment/" + refund + "/actions/again", Map.of("version", version)).ok();
        assertThat(record(refund).get("state").asString()).isEqualTo("WAITING");
        worker.runWaiting();
        assertThat(record(refund).get("state").asString()).isEqualTo("FAILED");
    }
}
