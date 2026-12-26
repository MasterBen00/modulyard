package com.modulyard;

import static com.modulyard.PosDesk.line;
import static com.modulyard.PosDesk.pay;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RestaurantTest extends IntegrationTest {

    static final class Place {
        final Browser owner;
        final PosDesk p;
        final String table, soup, cola;

        Place(Browser owner) {
            this.owner = owner;
            new Books(owner);
            p = new PosDesk(owner).open(100);
            var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Plate", "symbol", "pl"));
            var hot = Fill.add(owner, "catalogue.category", Map.of("name", "Hot food"));
            var soups = Fill.add(owner, "catalogue.category", Map.of("name", "Soups", "parentId", hot));
            soup = Fill.add(owner, "catalogue.item", Map.of("name", "Soup", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", 50, "categoryId", soups));
            cola = Fill.add(owner, "catalogue.item", Map.of("name", "Cola", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", 20));
            Fill.add(owner, "pos.station", Map.of("name", "Stove", "categories", List.of(Map.of("categoryId", hot))));
            table = Fill.add(owner, "pos.table", Map.of("name", "T1", "area", "Garden", "seats", 4));
        }

        JsonNode open() { return owner.post("/api/pos/orders", Map.of("tableId", table, "guests", 2, "cashierId", p.cashier)).ok().body(); }

        static Map<String, Object> dish(String key, String item, String name, Object quantity, Integer course) {
            var d = new HashMap<String, Object>(Map.of("key", key, "itemId", item, "name", name, "quantity", quantity, "line", Map.of("name", name)));
            d.put("course", course);
            return d;
        }

        Answer put(String order, int version, Integer send, List<Map<String, Object>> lines) {
            var body = new HashMap<String, Object>(Map.of("version", version, "lines", lines));
            body.put("send", send);
            return owner.put("/api/pos/orders/" + order, body);
        }

        JsonNode tickets() { return owner.get("/api/pos/kitchen").ok().body().get("tickets"); }
    }

    static String key() { return UUID.randomUUID().toString(); }

    @Test
    void theKitchenGetsWhatIsNewAndHearsWhatIsTakenOff() {
        var r = new Place(signUp("Kitchen"));
        var order = r.open().get("id").asString();
        assertThat(r.open().get("id").asString()).as("the same table again").isEqualTo(order);
        String soup = key(), cola = key(), late = key();
        var dishes = new ArrayList<>(List.of(Place.dish(soup, r.soup, "Soup", 2, 1), Place.dish(cola, r.cola, "Cola", 1, null), Place.dish(late, r.soup, "Soup, big", 1, 2)));
        r.put(order, 1, 1, dishes).ok();
        r.put(order, 1, 0, dishes).is(409);
        var tickets = r.tickets();
        assertThat(tickets.size()).as("only the first course, and no cola").isEqualTo(1);
        assertThat(tickets.get(0).get("station").asString()).isEqualTo("Stove");
        assertThat(tickets.get(0).get("dishes").get(0).get("quantity").asInt()).isEqualTo(2);

        // The rest goes, and nothing goes twice.
        assertThat(r.put(order, 2, 0, dishes).ok().body().get("cooking").asInt()).isEqualTo(2);
        assertThat(r.put(order, 3, 0, dishes).ok().body().get("cooking").asInt()).isEqualTo(2);
        dishes.set(0, Place.dish(soup, r.soup, "Soup", 1, 1));
        r.put(order, 4, null, dishes).ok();
        tickets = r.tickets();
        assertThat(tickets.size()).isEqualTo(3);
        assertThat(tickets.get(2).get("dishes").get(0).get("quantity").asInt()).isEqualTo(-1);

        var first = tickets.get(0);
        r.owner.post("/api/pos/kitchen/dishes/" + first.get("dishes").get(0).get("id").asString(), Map.of("done", true)).ok();
        r.owner.post("/api/pos/kitchen/tickets/" + first.get("id").asString(), Map.of("state", "READY")).ok();
        assertThat(r.owner.get("/api/pos/tables").ok().body().get("orders").get(0).get("ready").asInt()).isEqualTo(1);
        r.owner.post("/api/pos/orders/" + order + "/served").ok();
        assertThat(r.tickets().size()).isEqualTo(2);
        var row = r.owner.get("/api/reports/pos.kitchen").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.get(1).asInt()).isEqualTo(3);
        assertThat(row.get(2).asInt()).isEqualTo(1);
    }

    @Test
    void guestsPayApartWithATipAndNobodyPaysTwice() {
        var r = new Place(signUp("Split table"));
        var settings = new HashMap<String, Object>(Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true, "tips", true));
        r.owner.put("/api/pos/settings", settings).ok();
        r.owner.put("/api/pos/settings", settings).ok();
        assertThat(r.p.start().get("reasons").valueStream().filter(x -> x.get("name").asString().equals("Tips to the staff")).count()).isEqualTo(1);
        var order = r.open().get("id").asString();
        String soup = key(), cola = key();
        r.put(order, 1, 0, List.of(Place.dish(soup, r.soup, "Soup", 2, null), Place.dish(cola, r.cola, "Cola", 1, null))).ok();

        var mine = r.p.sale(50, List.of(line(r.soup, 1, 50, "tableLine", soup)), List.of(pay(r.p.cash, 55)), "guestOrderId", order, "tip", 5);
        r.p.send(mine).ok();
        r.p.send(mine).ok();
        var left = r.owner.get("/api/pos/orders/" + order).ok().body();
        assertThat(left.get("lines").get(0).get("quantity").asInt()).isEqualTo(1);
        r.p.send(r.p.sale(100, List.of(line(r.soup, 2, 50, "tableLine", soup)), List.of(pay(r.p.cash, 100)), "guestOrderId", order)).is(409);
        // Keeping the order as the till shows it does not bring back what was paid, and tells the kitchen nothing.
        r.put(order, left.get("version").asInt(), 0, List.of(Place.dish(soup, r.soup, "Soup", 1, null), Place.dish(cola, r.cola, "Cola", 1, null))).ok();
        assertThat(r.tickets().size()).isEqualTo(1);

        r.p.send(r.p.sale(70, List.of(line(r.soup, 1, 50, "tableLine", soup), line(r.cola, 1, 20, "tableLine", cola)), List.of(pay(r.p.cash, 70)), "guestOrderId", order)).ok();
        assertThat(r.owner.get("/api/pos/tables").ok().body().get("orders").size()).isZero();
        r.owner.get("/api/pos/orders/" + order).is(409);
        // A till without a connection sold it again: the sale counts, and somebody has a look.
        r.p.send(r.p.sale(20, List.of(line(r.cola, 1, 20, "tableLine", cola)), List.of(pay(r.p.cash, 20)), "guestOrderId", order, "offline", true)).ok();
        var tips = r.owner.get("/api/reports/pos.tips").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(tips.get(2).asInt()).isEqualTo(5);
        assertThat(r.owner.get("/api/pos/shifts/" + r.p.shift + "/sums").ok().body().get("cash").asInt()).isEqualTo(100 + 55 + 70 + 20);
    }

    @Test
    void aTableIsMovedAndClearedWithAManager() {
        var r = new Place(signUp("Moving"));
        var order = r.open().get("id").asString();
        var other = Fill.add(r.owner, "pos.table", Map.of("name", "T2"));
        r.owner.post("/api/records/pos.table", Map.of("name", "t2")).is(422);
        var second = r.owner.post("/api/pos/orders", Map.of("tableId", other, "guests", 1, "cashierId", r.p.cashier)).ok().body().get("id").asString();
        r.owner.post("/api/pos/orders/" + order + "/move", Map.of("version", 1, "tableId", other)).is(409);
        r.owner.post("/api/pos/orders/" + second + "/clear", Map.of("version", 1, "cashierId", r.p.cashier, "shiftId", r.p.shift)).ok();
        assertThat(r.owner.post("/api/pos/orders/" + order + "/move", Map.of("version", 1, "tableId", other)).ok().body().get("name").asString()).isEqualTo("T2");
        r.put(order, 2, 0, List.of(Place.dish(key(), r.soup, "Soup", 1, null))).ok();
        var clear = new HashMap<String, Object>(Map.of("version", 3, "cashierId", r.p.cashier, "shiftId", r.p.shift));
        r.owner.post("/api/pos/orders/" + order + "/clear", clear).is(403);
        clear.put("approvalId", r.p.approval());
        r.owner.post("/api/pos/orders/" + order + "/clear", clear).ok();
        assertThat(r.tickets().size()).as("the order, and the word to stop").isEqualTo(2);
        // Somebody who picks it up has no table.
        r.owner.post("/api/pos/orders", Map.of("name", "", "cashierId", r.p.cashier)).is(422);
        assertThat(r.owner.post("/api/pos/orders", Map.of("name", "Rima, takes away", "cashierId", r.p.cashier)).ok().body().get("tableId").isNull()).isTrue();
        // As with a till, a role has to allow the kitchen screen first.
        var staff = addMember(r.owner, "Staff");
        staff.get("/api/pos/kitchen").is(403);
        staff.get("/api/pos/tables").is(403);
    }
}
