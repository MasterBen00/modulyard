package com.modulyard;

import static com.modulyard.PosDesk.line;
import static com.modulyard.PosDesk.pay;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Goods kept for a customer who pays bit by bit, and goods that lie in another shop. */
class PosLayawayTest extends IntegrationTest {

    private static final String DESKS = "pos.layaway", STOCK = "inventory.transfer", KEPT = "/api/pos/layaways";

    private Browser owner;
    private Stockroom stock;
    private PosDesk p;
    private String item, ann;

    private void shop(String name) {
        owner = signUp(name);
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh")).ok();
        stock = new Stockroom(owner);
        item = stock.add("catalogue.item", Map.of("name", "Chair", "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit, "cost", 60, "salesPrice", 100));
        stock.receive(Stockroom.line(item, 5, "cost", 60));
        p = new PosDesk(owner).open(100);
        ann = Fill.add(owner, "contacts.contact", Map.of("name", "Ann", "kind", "PERSON", "customer", true));
    }

    private JsonNode level() { return stock.stock(item).get("level"); }

    private Map<String, Object> aside(Object quantity, Object price, Object deposit, Object... more) {
        var all = new HashMap<String, Object>(Map.of("key", UUID.randomUUID().toString(), "shiftId", p.shift, "cashierId", p.cashier, "contactId", ann, "keepUntil", LocalDate.now(ZoneId.of("Asia/Dhaka")).plusDays(30).toString(),
                "lines", List.of(line(item, quantity, price, "listPrice", 100)), "deposit", pay(p.cash, deposit)));
        for (int i = 0; i < more.length; i += 2) all.put((String) more[i], more[i + 1]);
        return all;
    }

    private Map<String, Object> step(Object... more) {
        var all = new HashMap<String, Object>(Map.of("key", UUID.randomUUID().toString(), "shiftId", p.shift, "cashierId", p.cashier));
        for (int i = 0; i < more.length; i += 2) all.put((String) more[i], more[i + 1]);
        return all;
    }

    private JsonNode customer() { return owner.get("/api/pos/customers/" + ann).ok().body(); }

    @Test
    void depositsPayForWhatIsCollectedAndNothingElse() {
        shop("Kept goods");
        var first = aside(2, 95, 50);
        var id = owner.post(KEPT, first).ok().body().get("id").asString();
        // The same request again, as after a lost answer.
        assertThat(owner.post(KEPT, first).ok().body().get("id").asString()).isEqualTo(id);
        assertThat(level().get("onHand").asDecimal()).isEqualByComparingTo("5");
        assertThat(level().get("available").asDecimal()).isEqualByComparingTo("3");
        assertThat(p.sums().get("cash").asDecimal()).isEqualByComparingTo("150");
        assertThat(p.sums().get("deposits").asDecimal()).isEqualByComparingTo("50");
        assertThat(p.sums().get("total").asDecimal()).isZero();

        owner.post(KEPT + "/" + id + "/deposits", step("deposit", pay(p.card, 141))).is(422);
        owner.post(KEPT + "/" + id + "/deposits", step("deposit", pay(p.account, 10))).is(422);
        var more = step("deposit", pay(p.card, 40));
        owner.post(KEPT + "/" + id + "/deposits", more).ok();
        assertThat(owner.post(KEPT + "/" + id + "/deposits", more).ok().body().get("paid").asDecimal()).isEqualByComparingTo("90");

        // The deposit is no store credit for something else.
        assertThat(customer().get("credit").asDecimal()).isZero();
        p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(pay(p.credit, 90), pay(p.cash, 10)), "contactId", ann)).is(422);
        p.sequence--;
        // The stock room cannot send the kept goods away.
        var delivery = owner.post("/api/records/inventory.delivery/find", Map.of()).ok().body().get("rows").valueStream().filter(r -> r.toString().contains("Kept at the till")).findFirst().orElseThrow().get("id").asString();
        owner.post("/api/records/inventory.delivery/" + delivery + "/actions/deliver").is(409);

        var other = Fill.add(owner, "contacts.contact", Map.of("name", "Bob", "kind", "PERSON", "customer", true));
        p.send(p.sale(190, List.of(line(item, 2, 95, "listPrice", 100)), List.of(pay(p.cash, 190)), "contactId", other, "layawayId", id)).is(422);
        p.sequence--;
        var sale = p.send(p.sale(190, List.of(line(item, 2, 95, "listPrice", 100)), List.of(pay(p.credit, 90), pay(p.cash, 100)), "contactId", ann, "layawayId", id)).ok().body().get("id").asString();
        assertThat(p.record("pos.sale", sale).get("toCheck").isNull()).isTrue();
        assertThat(p.record(DESKS, id).get("state").asString()).isEqualTo("COLLECTED");
        assertThat(level().get("onHand").asDecimal()).isEqualByComparingTo("3");
        assertThat(level().get("available").asDecimal()).isEqualByComparingTo("3");
        assertThat(customer().get("credit").asDecimal()).isZero();
        assertThat(customer().get("owed").asDecimal()).isZero();
        p.send(p.sale(190, List.of(line(item, 2, 95)), List.of(pay(p.cash, 190)), "contactId", ann, "layawayId", id)).is(409);
        p.sequence--;
        owner.post(KEPT + "/" + id + "/cancel", step()).is(409);
        var closed = p.close(250).ok().body();
        assertThat(closed.get("cash").asDecimal()).isEqualByComparingTo("250");
    }

    @Test
    void aCancelledOneGivesTheMoneyBackOrKeepsItAsCredit() {
        shop("Kept back");
        // A price far below the usual one needs a manager, as for a sale.
        owner.post(KEPT, aside(1, 50, 10)).is(403);
        var cheap = owner.post(KEPT, aside(1, 50, 10, "approvalId", p.approval())).ok().body().get("id").asString();
        p.send(p.sale(50, List.of(line(item, 1, 50, "listPrice", 100)), List.of(pay(p.credit, 10), pay(p.cash, 40)), "contactId", ann, "layawayId", cheap)).ok();

        var money = owner.post(KEPT, aside(1, 100, 30)).ok().body().get("id").asString();
        owner.post(KEPT + "/" + money + "/deposits", step("deposit", pay(p.card, 20))).ok();
        owner.post(KEPT + "/" + money + "/cancel", step("methodId", p.cash)).is(403);
        var stop = step("methodId", p.cash, "approvalId", p.approval());
        assertThat(owner.post(KEPT + "/" + money + "/cancel", stop).ok().body().get("state").asString()).isEqualTo("CANCELLED");
        owner.post(KEPT + "/" + money + "/cancel", stop).ok();
        assertThat(customer().get("credit").asDecimal()).isZero();
        assertThat(customer().get("owed").asDecimal()).isZero();
        assertThat(level().get("available").asDecimal()).isEqualByComparingTo("4");
        // 100 to begin with, 10 and 40 for the first, and 30 less 50 for the second.
        assertThat(p.sums().get("cash").asDecimal()).isEqualByComparingTo("130");

        var kept = owner.post(KEPT, aside(1, 100, 25)).ok().body().get("id").asString();
        owner.post(KEPT + "/" + kept + "/cancel", step()).ok();
        assertThat(customer().get("credit").asDecimal()).isEqualByComparingTo("25");
        p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(pay(p.credit, 25), pay(p.cash, 75)), "contactId", ann)).ok();

        // More than there is can be kept too, and the till says what is missing.
        var many = owner.post(KEPT, aside(9, 100, 0)).ok().body();
        assertThat(many.get("missing").get(0).asString()).isEqualTo("Chair");
        owner.post(KEPT + "/" + many.get("id").asString() + "/keep", Map.of("keepUntil", "2020-01-01")).is(422);
        everything().sql("UPDATE pos.layaway SET keep_until = '2026-01-01' WHERE id = ?::uuid").param(many.get("id").asString()).update();
        assertThat(owner.get(KEPT + "?find=ann").ok().body().get(0).get("late").asBoolean()).isTrue();
        assertThat(owner.get(KEPT + "?find=nobody").ok().body().size()).isZero();
        var others = signUp("Other shop");
        assertThat(others.get(KEPT).ok().body().size()).isZero();
        others.post(KEPT + "/" + many.get("id").asString() + "/keep", Map.of("keepUntil", "2099-01-01")).is(404);
    }

    @Test
    void aTillSeesTheStockOfOtherShopsAndAsksForIt() {
        shop("Two shops");
        var shops = owner.get("/api/pos/stock/" + item + "/shops?till=" + p.till).ok().body();
        var main = shops.get(0).get("id").asString();
        assertThat(shops.get(0).get("free").asDecimal()).isEqualByComparingTo("5");
        var city = stock.add("inventory.warehouse", Map.of("name", "City shop"));
        var ask = Map.of("till", p.till, "from", main, "quantity", 2);
        owner.post("/api/pos/stock/" + item + "/ask", ask).is(409);
        var version = owner.get("/api/records/pos.till/" + p.till).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/pos.till/" + p.till, Map.of("version", version, "values", Map.of("warehouseId", city))).ok();
        var transfer = owner.post("/api/pos/stock/" + item + "/ask", ask).ok().body().get("id").asString();
        owner.post("/api/pos/stock/" + item + "/ask", Map.of("till", p.till, "from", city, "quantity", 2)).is(422);
        assertThat(p.record(STOCK, transfer).get("state").asString()).isEqualTo("WAITING");
        owner.post("/api/records/" + STOCK + "/" + transfer + "/actions/send").ok();
        assertThat(owner.get("/api/pos/stock/" + item + "/shops?till=" + p.till).ok().body().valueStream().filter(s -> s.get("id").asString().equals(main)).findFirst().orElseThrow().get("free").asDecimal()).isEqualByComparingTo("3");
    }
}
