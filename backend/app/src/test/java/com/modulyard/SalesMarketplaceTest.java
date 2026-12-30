package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Orders from a connected marketplace, here the practice one: two cups that we know, and something that we do not. */
class SalesMarketplaceTest extends IntegrationTest {

    private static final String AT = "/api/sales/marketplace", SOLD = "sales.market_order", ORDER = "sales.order", CODE = "sales.market_item";

    @Autowired JobWorker worker;

    private static void connect(Browser owner, String account) {
        var market = owner.post("/api/connections", Map.of("connector", "fake-marketplace", "settings", Map.of("account", account, "key", "k"))).ok().body().get("id").asString();
        var state = owner.post("/api/connections/" + market + "/sign-in").ok().body().get("url").asString().replaceAll(".*state=([^&]+).*", "$1");
        owner.post("/api/connections/signed-in", Map.of("state", state, "code", "practice")).ok();
    }

    private static Map<String, Object> settings(SalesDesk s, String warehouse) { return Map.of("contact", s.customer, "warehouse", warehouse, "stock", true, "since", LocalDate.now(ZoneId.of("Asia/Dhaka")).minusDays(2).toString()); }

    private static String item(Stockroom stock, String code) { return stock.add("catalogue.item", Map.of("name", "Item " + code, "code", code, "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit, "cost", 1)); }

    private static JsonNode sold(SalesDesk s, String number) { return s.get(SOLD, s.find(SOLD, "number", number).getFirst()); }

    private static JsonNode level(Browser owner, String code) { return owner.get(AT + "/stock").ok().body().valueStream().filter(l -> l.get("code").asString().equals(code)).findFirst().orElseThrow(); }

    @Test
    void whatIsSoldThereBecomesAnOrderHere() {
        var owner = signUp("Market shop");
        var s = new SalesGoodsDesk(owner);
        var stock = new Stockroom(owner);
        var cup = item(stock, "DEMO-1");
        stock.receive(Stockroom.line(cup, 10, "cost", 1));
        owner.put(AT, Map.of("contact", s.customer, "since", "2020-01-01")).is(422);
        owner.put(AT, settings(s, stock.main)).ok();
        worker.runWaiting();
        assertThat(s.find(SOLD, "number", "P-1001")).as("nothing is connected yet").isEmpty();

        connect(owner, "a");
        owner.post(AT + "/now", Map.of()).ok();
        worker.runWaiting();
        assertThat(owner.get(AT).ok().body().get("problem").isNull()).isTrue();
        var known = sold(s, "P-1001");
        assertThat(known.get("state").asString()).isEqualTo("PLACED");
        assertThat(known.get("problem").isNull()).as(known.toString()).isTrue();
        var order = known.get("orderId").asString();
        assertThat(s.number(ORDER, order, "total")).isEqualByComparingTo("24.70");
        assertThat(s.text(ORDER, order, "reference")).isEqualTo("P-1001");
        assertThat(s.text(ORDER, order, "address")).contains("1 Main Street");
        assertThat(level(owner, "DEMO-1").get("here").asInt()).as("two are put aside").isEqualTo(8);
        assertThat(level(owner, "UNKNOWN-9").get("here").isNull()).isTrue();

        // Looking again changes nothing.
        owner.post(AT + "/now", Map.of()).ok();
        worker.runWaiting();
        assertThat(s.find(ORDER, "reference", "P-1001")).hasSize(1);

        var lost = s.find(SOLD, "number", "P-1002").getFirst();
        assertThat(s.text(SOLD, lost, "state")).isEqualTo("FAILED");
        assertThat(s.text(SOLD, lost, "problem")).contains("UNKNOWN-9");
        var plate = item(stock, "PLATE");
        s.act(SOLD, lost, "again").is(422);
        Fill.add(owner, CODE, Map.of("code", "unknown-9", "itemId", plate));
        owner.post("/api/records/" + CODE, Map.of("code", "UNKNOWN-9", "itemId", cup)).is(422);
        s.act(SOLD, lost, "again").ok();
        assertThat(s.text(SOLD, lost, "state")).isEqualTo("PLACED");
        assertThat(s.text(SOLD, lost, "problem")).isEqualTo("Not everything is in stock.");
    }

    @Test
    void theMarketplaceHearsThatItWasSent() {
        var owner = signUp("Market sender");
        var s = new SalesGoodsDesk(owner);
        var stock = new Stockroom(owner);
        stock.receive(Stockroom.line(item(stock, "DEMO-1"), 10, "cost", 1));
        connect(owner, "a");
        owner.put(AT, settings(s, stock.main)).ok();
        worker.runWaiting();
        var id = s.find(SOLD, "number", "P-1001").getFirst();
        owner.post(AT + "/" + id + "/sent", Map.of("number", "123")).is(422);
        owner.post(AT + "/" + id + "/sent", Map.of("courier", "Post", "number", "000")).ok();
        worker.runWaiting();
        assertThat(s.text(SOLD, id, "problem")).contains("not of a parcel");
        s.deliver(2);
        assertThat(s.text(SOLD, id, "state")).as("told again once the goods have left").isEqualTo("PLACED");
        owner.post(AT + "/" + id + "/sent", Map.of("courier", "Post", "number", "123")).ok();
        worker.runWaiting();
        assertThat(s.text(SOLD, id, "state")).isEqualTo("SENT");
        owner.post(AT + "/" + id + "/sent", Map.of()).is(409);
        addMember(owner, "Staff").get(AT).is(403);
        signUp("Market stranger").post(AT + "/" + id + "/sent", Map.of()).is(404);
    }

    @Test
    void aCancelledOrderIsCancelledHereToo() {
        var owner = signUp("Market regret");
        var s = new SalesGoodsDesk(owner);
        var stock = new Stockroom(owner);
        stock.receive(Stockroom.line(item(stock, "DEMO-1"), 10, "cost", 1));
        connect(owner, "a");
        owner.put(AT, settings(s, stock.main)).ok();
        worker.runWaiting();
        var order = sold(s, "P-1001").get("orderId").asString();
        var connection = owner.get("/api/connections").ok().body().get("connections").get(0).get("id").asString();
        owner.delete("/api/connections/" + connection).ok();
        connect(owner, "cancels");
        owner.post(AT + "/now", Map.of()).ok();
        worker.runWaiting();
        assertThat(sold(s, "P-1001").get("state").asString()).isEqualTo("CANCELLED");
        assertThat(sold(s, "P-1002").get("state").asString()).isEqualTo("CANCELLED");
        assertThat(s.text(ORDER, order, "state")).isEqualTo("CANCELLED");
        assertThat(level(owner, "DEMO-1").get("here").asInt()).isEqualTo(10);
        owner.delete(AT).ok();
        assertThat(owner.get(AT).ok().body().get("on").asBoolean()).isFalse();
    }
}
