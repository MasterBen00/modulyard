package com.modulyard;

import static com.modulyard.Stockroom.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class InventoryTest extends IntegrationTest {

    private static BigDecimal balance(Books books, String account) {
        var report = books.report("trial_balance", "on=2099-12-31");
        return report.toString().contains(account) ? books.figure(report, account, 1).subtract(books.figure(report, account, 2)) : BigDecimal.ZERO;
    }

    private static void level(JsonNode stock, Object onHand, Object reserved, Object incoming, Object outgoing) {
        var level = stock.get("level");
        same(level.get("onHand"), onHand);
        same(level.get("reserved"), reserved);
        same(level.get("incoming"), incoming);
        same(level.get("outgoing"), outgoing);
    }

    private static void same(JsonNode actual, Object expected) {
        assertThat(Books.number(actual)).isEqualByComparingTo(expected.toString());
    }

    private static String state(Stockroom s, String type, String id) { return s.get(type, id).get("values").get("state").asString(); }

    /** Changes one record the way the form does: the lines as they are, with some values changed. */
    private static Answer edit(Stockroom s, String type, String id, Map<String, Object> values, Map<Integer, Map<String, Object>> lines) {
        var record = s.get(type, id);
        var all = new ArrayList<Map<String, Object>>();
        int i = 0;
        for (var line : record.get("values").get("lines")) {
            var copy = new HashMap<String, Object>();
            for (var name : List.of("id", "itemId", "unitId", "quantity", "locationId", "lot", "counted")) if (line.hasNonNull(name)) copy.put(name, line.get(name).asString());
            copy.putAll(lines.getOrDefault(i++, Map.of()));
            all.add(copy);
        }
        var body = new HashMap<>(values);
        body.put("lines", all);
        return s.owner.put("/api/records/" + type + "/" + id, Map.of("version", record.get("version").asInt(), "values", body));
    }

    @Test
    void fiftyPeopleReservingTheLastTenNeverPromiseMoreThanThereIs() throws Exception {
        var s = new Stockroom(signUp("Last ten"));
        var item = s.item("Lamp", 8);
        s.receive(line(item, 10));
        var deliveries = new ArrayList<String>();
        for (int i = 0; i < 50; i++) deliveries.add(s.delivery(line(item, 1)));
        try (var people = Executors.newFixedThreadPool(50)) {
            for (var work : people.invokeAll(deliveries.stream().map(d -> (java.util.concurrent.Callable<Answer>) () -> s.act(DELIVERY, d, "reserve")).toList())) work.get().ok();
        }
        level(s.stock(item), 10, 10, 0, 50);
        assertThat(deliveries.stream().filter(d -> state(s, DELIVERY, d).equals("READY")).count()).isEqualTo(10);
        // Letting one go gives it to somebody who waits.
        s.act(DELIVERY, deliveries.stream().filter(d -> state(s, DELIVERY, d).equals("READY")).findFirst().orElseThrow(), "cancel").ok();
        s.receive(line(item, 5));
        assertThat(deliveries.stream().filter(d -> state(s, DELIVERY, d).equals("READY")).count()).isEqualTo(15);
    }

    @Test
    void valueInStockAlwaysEqualsTheBooks() {
        for (var method : List.of("AVERAGE", "FIFO")) {
            var owner = signUp("Random " + method);
            var books = new Books(owner);
            var s = new Stockroom(owner);
            owner.put("/api/inventory/settings", Map.of("costMethod", method, "allowNegative", true)).ok();
            var items = List.of(s.item("A", "3.33"), s.item("B", "0.07"), s.item("C", "119.99"));
            var random = new Random(7);
            for (int i = 0; i < 60; i++) {
                var item = items.get(random.nextInt(3));
                var amount = 1 + random.nextInt(40);
                switch (random.nextInt(5)) {
                    case 0, 1 -> s.receive(line(item, amount, "cost", BigDecimal.valueOf(random.nextInt(50_000), 3)));
                    case 2, 3 -> s.act(DELIVERY, s.delivery(line(item, amount)), "deliver").ok();
                    default -> s.run("inventory.adjustment", Map.of("reason", "FOUND", "locationId", s.place(s.main), "lines", List.of(line(item, amount))), "post");
                }
            }
            assertThat(s.value()).isEqualByComparingTo(books.figure(books.report("trial_balance", "on=2099-12-31"), "1300 Stock", 1).subtract(books.figure(books.report("trial_balance", "on=2099-12-31"), "1300 Stock", 2)));
            books.check();
        }
    }

    /** Bought 10 at 5 and 10 at 7. Selling 12 costs 72 on average (12 x 6), and 64 when the first go first (10 x 5 + 2 x 7). */
    @Test
    void costFollowsTheChosenMethod() {
        for (var method : Map.of("AVERAGE", 48, "FIFO", 56).entrySet()) {
            var s = new Stockroom(signUp("Cost " + method.getKey()));
            s.owner.put("/api/inventory/settings", Map.of("costMethod", method.getKey(), "allowNegative", false)).ok();
            var item = s.item("Bolt", 1);
            s.receive(line(item, 10, "cost", 5));
            s.receive(line(item, 10, "cost", 7));
            s.act(DELIVERY, s.delivery(line(item, 12)), "deliver").ok();
            assertThat(s.value()).isEqualByComparingTo(String.valueOf(method.getValue()));
            assertThat(s.owner.put("/api/inventory/settings", Map.of("costMethod", method.getKey().equals("FIFO") ? "AVERAGE" : "FIFO", "allowNegative", false)).status()).isEqualTo(422);
        }
    }

    @Test
    void aPartDeliveryLeavesTheRestAndGoodsThatAreNotThereCannotLeave() {
        var s = new Stockroom(signUp("Parts"));
        var item = s.item("Chair", 20);
        var receipt = s.add(RECEIPT, Map.of("contactId", s.contact, "warehouseId", s.main, "lines", List.of(line(item, 30, "received", 12, "cost", 20))));
        level(s.stock(item), 0, 0, 30, 0);
        s.act(RECEIPT, receipt, "receive").ok();
        level(s.stock(item), 12, 0, 18, 0);
        var delivery = s.delivery(line(item, 20));
        s.act(DELIVERY, delivery, "reserve").ok();
        assertThat(state(s, DELIVERY, delivery)).isEqualTo("WAITING");
        level(s.stock(item), 12, 12, 18, 20);
        assertThat(s.act(DELIVERY, delivery, "deliver").status()).isEqualTo(422);
        assertThat(edit(s, DELIVERY, delivery, Map.of(), Map.of(0, Map.of("quantity", 25))).status()).isEqualTo(422);
        edit(s, DELIVERY, delivery, Map.of(), Map.of(0, Map.of("picked", 12))).ok();
        var focus = "/api/morning/focus?keys=inventory.short_picks,sales.held";
        var focused = s.owner.get(focus).ok().body();
        assertThat(focused.size()).isEqualTo(2);
        for (var check : focused) if (check.get("key").asString().equals("inventory.short_picks")) {
            assertThat(check.get("count").asInt()).isEqualTo(1);
            assertThat(check.get("findings").get(0).get("link").asString()).isEqualTo("/r/" + DELIVERY + "/" + delivery);
        }
        s.owner.post("/api/roles", Map.of("name", "Own deliveries", "permissions", Map.of("inventory.delivery.view", "OWN"))).ok();
        var scoped = addMember(s.owner, "Own deliveries").get(focus).ok().body();
        assertThat(scoped.size()).isEqualTo(1);
        assertThat(scoped.get(0).get("count").asInt()).isZero();
        s.act(DELIVERY, delivery, "deliver").ok();
        var resolved = s.owner.get("/api/morning/focus?keys=inventory.short_picks").ok().body().get(0);
        assertThat(resolved.get("count").asInt()).isZero();
        level(s.stock(item), 0, 0, 18, 8);
        // The rest waits for new goods and gets them as soon as they come.
        var rest = s.find(DELIVERY, "state", "WAITING").get(0).get("id").asString();
        s.act(RECEIPT, s.find(RECEIPT, "state", "WAITING").get(0).get("id").asString(), "receive").ok();
        assertThat(state(s, DELIVERY, rest)).isEqualTo("READY");
        level(s.stock(item), 18, 8, 0, 8);
        assertThat(s.act(DELIVERY, delivery, "deliver").status()).isEqualTo(409);
    }

    @Test
    void aSerialNumberIsInOnePlaceAndCanBeFollowed() {
        var s = new Stockroom(signUp("Serials"));
        var item = s.item("Phone", 200);
        s.rule(item, "SERIAL");
        s.receive(line(item, 3, "cost", "66.67", "lots", List.of("SN1", "SN2", "SN3")));
        var twice = s.add(RECEIPT, Map.of("contactId", s.contact, "warehouseId", s.main, "lines", List.of(line(item, 1, "lots", List.of("sn2")))));
        assertThat(s.act(RECEIPT, twice, "receive").status()).isEqualTo(409);
        var short1 = s.add(RECEIPT, Map.of("contactId", s.contact, "warehouseId", s.main, "lines", List.of(line(item, 2, "lots", List.of("SN9")))));
        assertThat(s.act(RECEIPT, short1, "receive").status()).isEqualTo(422);
        s.act(DELIVERY, s.delivery(line(item, 1, "lots", List.of("SN2"))), "deliver").ok();
        s.run(RECEIPT, Map.of("kind", "CUSTOMER_RETURN", "contactId", s.contact, "warehouseId", s.main, "lines", List.of(line(item, 1, "lots", List.of("SN2")))), "receive");
        var lot = s.find("inventory.lot", "number", "SN2").get(0).get("id").asString();
        var what = new ArrayList<String>();
        for (var row : s.report("trace", "lot=" + lot).get("rows")) if (row.get("look").asString().equals("NORMAL")) what.add(row.get("values").get(1).asString());
        assertThat(what).containsExactly("Received", "Delivered", "Returned by customer");
    }

    @Test
    void theBatchThatExpiresFirstLeavesFirstAndAnExpiredOneStays() {
        var s = new Stockroom(signUp("Batches"));
        var item = s.item("Milk", 1);
        s.rule(item, "BATCH");
        s.receive(line(item, 5, "lots", List.of("LATE"), "expiresOn", "2099-05-01"), line(item, 5, "lots", List.of("SOON"), "expiresOn", "2099-01-01"), line(item, 5, "lots", List.of("OLD"), "expiresOn", "2020-01-01"));
        s.act(DELIVERY, s.delivery(line(item, 7)), "deliver").ok();
        var left = new HashMap<String, BigDecimal>();
        for (var row : s.report("on_hand", "").get("rows")) left.put(row.get("values").get(2).asString(), Books.number(row.get("values").get(5)));
        assertThat(left).hasSize(2);
        assertThat(left.get("LATE")).isEqualByComparingTo("3");
        assertThat(left.get("OLD")).isEqualByComparingTo("5");
        assertThat(s.act(DELIVERY, s.delivery(line(item, 4)), "deliver").status()).isEqualTo(422);
        s.run("inventory.adjustment", Map.of("reason", "EXPIRED", "locationId", s.place(s.main), "lines", List.of(line(item, 5, "lots", List.of("OLD")))), "post");
        level(s.stock(item), 3, 0, 0, 4);
    }

    @Test
    void aHeldBatchStaysAndACalledBackOneFindsItsCustomers() {
        var s = new Stockroom(signUp("Recall"));
        var item = s.item("Cheese", 2);
        s.rule(item, "BATCH");
        s.receive(line(item, 6, "lots", List.of("BAD"), "expiresOn", "2099-01-01"));
        s.receive(line(item, 6, "lots", List.of("GOOD"), "expiresOn", "2099-05-01"));
        var bad = s.find("inventory.lot", "number", "BAD").get(0).get("id").asString();
        s.act(DELIVERY, s.delivery(line(item, 2)), "deliver").ok();
        var promised = s.delivery(line(item, 3));
        s.act(DELIVERY, promised, "reserve").ok();

        set(s, bad, Map.of("state", "HELD")).is(422);
        set(s, bad, Map.of("state", "HELD", "holdReason", "Smells")).ok();
        // The promise moved to the other batch.
        assertThat(s.get(DELIVERY, promised).get("values").get("state").asString()).isEqualTo("READY");
        var level = s.stock(item).get("level");
        assertThat(Books.number(level.get("onHand"))).isEqualByComparingTo("10");
        assertThat(Books.number(level.get("available"))).isEqualByComparingTo("3");
        s.act(DELIVERY, s.delivery(line(item, 1, "lots", List.of("BAD"))), "deliver").is(422);
        s.act(DELIVERY, promised, "deliver").ok();

        var path = "/api/inventory/lots/" + bad;
        assertThat(Books.number(s.owner.get(path + "/recall").ok().body().get("customers").get(0).get("quantity"))).isEqualByComparingTo("2");
        s.owner.post(path + "/tell", Map.of("message", "Bring it back.")).is(409);
        set(s, bad, Map.of("state", "RECALLED")).ok();
        // Nobody can write to a customer without an address.
        assertThat(s.owner.post(path + "/tell", Map.of("message", "Bring it back.")).ok().body().get("sent").asInt()).isZero();
        var version = s.get("contacts.contact", s.contact).get("version").asInt();
        s.owner.put("/api/records/contacts.contact/" + s.contact, Map.of("version", version, "values", Map.of("email", newEmail()))).ok();
        s.owner.post(path + "/tell", Map.of("message", " ")).is(422);
        assertThat(s.owner.post(path + "/tell", Map.of("message", "Bring it back.")).ok().body().get("sent").asInt()).isOne();
        assertThat(s.owner.post(path + "/tell", Map.of("message", "Bring it back.")).ok().body().get("sent").asInt()).isZero();
        addMember(s.owner, "Staff").post(path + "/tell", Map.of("message", "Bring it back.")).is(403);

        // What came back is no longer with them, and it stays with us.
        s.run(RECEIPT, Map.of("kind", "CUSTOMER_RETURN", "contactId", s.contact, "warehouseId", s.main, "lines", List.of(line(item, 2, "lots", List.of("BAD")))), "receive");
        assertThat(s.owner.get(path + "/recall").ok().body().get("customers")).isEmpty();
        var waiting = s.delivery(line(item, 9));
        s.act(DELIVERY, waiting, "reserve").ok();
        assertThat(s.get(DELIVERY, waiting).get("values").get("state").asString()).isEqualTo("WAITING");
        // Fine again: 3 good ones and 6 of this batch.
        set(s, bad, Map.of("state", "FINE")).ok();
        assertThat(s.get(DELIVERY, waiting).get("values").get("state").asString()).isEqualTo("READY");
    }

    @Test
    void freightIsSharedOverWhatCameInAlsoWhenSomeIsSold() {
        var owner = signUp("Freight");
        var books = new Books(owner);
        var s = new Stockroom(owner);
        String cup = s.item("Cup", 10), pot = s.item("Pot", 20);
        var receipt = s.receive(line(cup, 10, "cost", 10), line(pot, 5, "cost", 20));
        s.act(DELIVERY, s.delivery(line(cup, 4)), "deliver").ok();
        var open = s.add(RECEIPT, Map.of("contactId", s.contact, "warehouseId", s.main, "lines", List.of(line(cup, 1))));
        java.util.function.BiFunction<String, Object, Map<String, Object>> values = (id, amount) -> Map.of("splitBy", "VALUE", "receipts", List.of(Map.of("receiptId", id)), "costs", List.of(Map.of("description", "Ship", "amount", amount)));
        owner.post("/api/records/inventory.landed_cost", values.apply(open, 5)).is(422);
        var id = s.run("inventory.landed_cost", values.apply(receipt, 50), "post");
        // Both cost 100, so each gets 25. Of the cups 4 of 10 are gone: 10 goes to the cost of sales, 15 stays.
        assertThat(s.value()).isEqualByComparingTo("200");
        assertThat(balance(books, "1360 Freight and duty to share")).isEqualByComparingTo("-50");
        s.act("inventory.landed_cost", id, "post").is(409);
        // Shared by quantity: 10 cups and 5 pots.
        var again = s.add("inventory.landed_cost", Map.of("splitBy", "QUANTITY", "receipts", List.of(Map.of("receiptId", receipt)), "costs", List.of(Map.of("description", "Duty", "amount", 10), Map.of("description", "Port", "amount", 20))));
        var shares = s.get("inventory.landed_cost", again).get("values").get("shares");
        assertThat(shares.valueStream().map(x -> Books.number(x.get("amount")).intValue()).sorted()).containsExactly(10, 20);
        books.check();
    }

    private static Answer set(Stockroom s, String lot, Map<String, Object> values) {
        return s.owner.put("/api/records/inventory.lot/" + lot, Map.of("version", s.get("inventory.lot", lot).get("version").asInt(), "values", values));
    }

    @Test
    void aTransferIsOnItsWayUntilItArrives() {
        var s = new Stockroom(signUp("Transfers"));
        var item = s.item("Box", 4);
        var shop = s.add("inventory.warehouse", Map.of("name", "Shop"));
        s.receive(line(item, 10, "cost", 4));
        var transfer = s.run("inventory.transfer", Map.of("fromId", s.place(s.main), "toId", s.place(shop), "lines", List.of(line(item, 6))), "send");
        level(s.stock(item), 4, 0, 6, 0);
        assertThat(s.value()).isEqualByComparingTo("40");
        s.act("inventory.transfer", transfer, "arrive").ok();
        level(s.stock(item), 10, 0, 0, 0);
        assertThat(s.act("inventory.transfer", transfer, "arrive").status()).isEqualTo(409);
        assertThat(s.owner.post("/api/records/inventory.warehouse/" + shop + "/archive").status()).isEqualTo(409);
    }

    @Test
    void aBlindCountIsApprovedAndGoodsThatMovedMeanwhileAreNoMistake() {
        var s = new Stockroom(signUp("Counting"));
        var cup = s.item("Cup", 2);
        var bowl = s.item("Bowl", 3);
        s.receive(line(cup, 20, "cost", 2), line(bowl, 10, "cost", 3));
        var count = s.run(COUNT, Map.of("warehouseId", s.main, "blind", true), "start");
        var lines = s.get(COUNT, count).get("values").get("lines");
        assertThat(lines.size()).isEqualTo(2);
        assertThat(lines.get(0).hasNonNull("expected")).isFalse();
        // Rows are sorted by name: the bowl first. Someone counts 9 bowls and 20 cups, then 5 cups are sold.
        edit(s, COUNT, count, Map.of(), Map.of(0, Map.of("counted", 9), 1, Map.of("counted", 20))).ok();
        s.act(DELIVERY, s.delivery(line(cup, 5)), "deliver").ok();
        s.act(COUNT, count, "finish").ok();
        lines = s.get(COUNT, count).get("values").get("lines");
        same(lines.get(0).get("difference"), -1);
        same(lines.get(1).get("difference"), 0);
        s.act(COUNT, count, "approve").ok();
        level(s.stock(bowl), 9, 0, 0, 0);
        level(s.stock(cup), 15, 0, 0, 0);
        assertThat(s.value()).isEqualByComparingTo("57");
    }

    @Test
    void goodsOfOthersHaveNoValueAndLeaveLast() {
        var s = new Stockroom(signUp("Consignment"));
        var item = s.item("Vase", 30);
        s.run(RECEIPT, Map.of("contactId", s.contact, "warehouseId", s.main, "theirs", true, "lines", List.of(line(item, 4, "cost", 30))), "receive");
        assertThat(s.value()).isEqualByComparingTo("0");
        s.receive(line(item, 2, "cost", 30));
        s.act(DELIVERY, s.delivery(line(item, 3)), "deliver").ok();
        assertThat(s.value()).isEqualByComparingTo("0");
        level(s.stock(item), 3, 0, 0, 0);
    }

    @Test
    void whatToBuyLooksAtWhatIsComingAndAsked() {
        var s = new Stockroom(signUp("Reorder"));
        var item = s.item("Soap", 1);
        s.add("inventory.reorder_rule", Map.of("itemId", item, "warehouseId", s.main, "atLeast", 10, "fillTo", 40));
        s.receive(line(item, 15));
        assertThat(s.report("reorder", "").get("rows").size()).isZero();
        s.delivery(line(item, 8));
        same(s.report("reorder", "").get("rows").get(0).get("values").get(5), 33);
        s.add(RECEIPT, Map.of("contactId", s.contact, "warehouseId", s.main, "lines", List.of(line(item, 20))));
        assertThat(s.report("reorder", "").get("rows").size()).isZero();
    }

    @Test
    void theForecastFollowsThePaceAndTheSeason() {
        var s = new Stockroom(signUp("Forecast"));
        var item = s.item("Umbrella", 1);
        s.receive(line(item, 1000, "cost", 1));
        var moves = new java.util.ArrayList<String>();
        for (int quantity : new int[] {91, 50, 100}) s.act(DELIVERY, s.delivery(line(item, quantity)), "deliver").ok();
        // The three deliveries: lately, 13 weeks before today a year ago, and the 13 weeks after that.
        moves.addAll(everything().sql("SELECT id::text FROM inventory.move WHERE item_id = ?::uuid AND to_id IS NULL ORDER BY quantity").param(item).query(String.class).list());
        for (var m : Map.of(0, 380, 1, 5, 2, 340).entrySet()) everything().sql(
                // Movements never change, so only this one transaction may do it.
                "DO $$ BEGIN PERFORM set_config('session_replication_role', 'replica', true); UPDATE inventory.move SET date = date - " + m.getValue() + " WHERE id = '" + moves.get(m.getKey()) + "'; END $$").update();
        var values = s.report("forecast", "plan=30&safety=6&lead=14").get("rows").get(0).get("values");
        assertThat(values.get(1).asDouble()).isEqualTo(2.0);
        assertThat(values.get(2).asDouble()).isEqualTo(2.0);
        assertThat(values.get(3).asDouble()).isEqualTo(759);
        assertThat(values.get(8).asDouble()).isEqualTo(40);
        assertThat(values.get(9).asDouble()).isZero();
        assertThat(s.report("forecast", "plan=365&safety=6&lead=14").get("rows").get(0).get("values").get(9).asDouble()).isEqualTo(11);
    }

    @Test
    void everyReportOpensAndAScanFindsThings() {
        var s = new Stockroom(signUp("Reports and scans"));
        var item = s.add("catalogue.item", Map.of("name", "Pen", "kind", "GOODS", "state", "ACTIVE", "unitId", s.unit, "barcode", "4006381333931"));
        s.receive(line(item, 3, "cost", 1));
        for (var name : List.of("on_hand", "value", "ageing", "slow", "expiry", "shortages", "reorder", "losses", "pick_list")) s.report(name, "");
        assertThat(s.report("stock_card", "item=" + item).get("rows").size()).isEqualTo(2);
        assertThat(s.owner.get("/api/inventory/scan?code=4006381333931").ok().body().get("item").asString()).isEqualTo(item);
        assertThat(s.owner.get("/api/inventory/scan?code=nothing").status()).isEqualTo(422);
        // A phone that counts without a connection knows the codes of this count, and only those.
        var other = s.add("catalogue.item", Map.of("name", "Ink", "kind", "GOODS", "state", "ACTIVE", "unitId", s.unit, "barcode", "4006381333948"));
        var count = s.run(COUNT, Map.of("warehouseId", s.main), "start");
        var codes = s.owner.get("/api/inventory/counts/" + count + "/codes").ok().body();
        assertThat(codes.findValuesAsString("code")).contains("4006381333931").doesNotContain("4006381333948");
        assertThat(codes.findValuesAsString("item")).contains(item).doesNotContain(other);
        assertThat(signUp("Someone else").get("/api/inventory/counts/" + count + "/codes").status()).isEqualTo(404);
    }

    @Test
    void shortStockIsSharedOutAsAPersonDecides() {
        var owner = signUp("Shares");
        var room = new Stockroom(owner);
        var item = room.item("Rice", 2);
        room.receive(Stockroom.line(item, 10));
        var ids = new ArrayList<String>();
        for (var name : List.of("First", "Second")) {
            var contact = Fill.add(owner, "contacts.contact", Map.of("name", name, "kind", "ORGANISATION", "customer", true));
            ids.add(room.run(Stockroom.DELIVERY, new java.util.HashMap<>(Map.of("contactId", contact, "lines", List.of(Stockroom.line(item, 8)))), "reserve"));
        }
        var url = "/api/inventory/items/" + item + "/share";
        var place = owner.get(url).ok().body().get("places").get(0);
        same(place.get("free"), 10);
        same(place.get("rows").get(0).get("promised"), 8);
        same(place.get("rows").get(1).get("promised"), 2);
        java.util.function.BiFunction<Object, Object, IntegrationTest.Answer> share = (a, b) -> owner.put(url, Map.of("warehouse", place.get("id").asString(), "shares", List.of(Map.of("delivery", ids.get(0), "quantity", a), Map.of("delivery", ids.get(1), "quantity", b))));
        share.apply(6, 5).is(409);
        share.apply(9, 1).is(422);
        share.apply(2.5, 1).is(422);
        share.apply(2, 8).ok();
        assertThat(room.get(Stockroom.DELIVERY, ids.get(1)).get("values").get("state").asString()).isEqualTo("READY");
        assertThat(room.get(Stockroom.DELIVERY, ids.get(0)).get("values").get("state").asString()).isEqualTo("WAITING");
        level(room.stock(item), 10, 10, 0, 16);
        room.act(Stockroom.DELIVERY, ids.get(1), "deliver").ok();
        share.apply(1, 1).is(409);
        // What arrives now goes to the one who still waits.
        room.receive(Stockroom.line(item, 20));
        assertThat(room.get(Stockroom.DELIVERY, ids.get(0)).get("values").get("state").asString()).isEqualTo("READY");
        addMember(owner, "Staff").put(url, Map.of()).is(403);
    }

    @Test
    void goodsGetAProposedShelf() {
        var owner = signUp("Shelves");
        var s = new Stockroom(owner);
        var path = "/api/inventory/put-away";
        var nails = s.item("Nails", 1);
        s.rule(nails, "BATCH");
        s.receive(Stockroom.line(nails, 30, "cost", 1, "lots", List.of("N1")));
        assertThat(owner.get(path).ok().body()).as("no shelves yet").isEmpty();
        var rack = Fill.add(owner, "inventory.location", Map.of("warehouseId", s.main, "label", "Rack"));
        var one = Fill.add(owner, "inventory.location", Map.of("warehouseId", s.main, "label", "R1", "parentId", rack));
        var two = Fill.add(owner, "inventory.location", Map.of("warehouseId", s.main, "label", "R2", "parentId", rack));
        assertThat(owner.get(path).ok().body().get(0).get("to").isNull()).isTrue();
        owner.post("/api/records/inventory.put_rule", Map.of("itemId", nails, "locationId", s.place(s.main))).is(422);
        owner.post("/api/records/inventory.put_rule", Map.of("locationId", rack)).is(422);
        Fill.add(owner, "inventory.put_rule", Map.of("itemId", nails, "locationId", rack, "most", 40));
        var row = owner.get(path).ok().body().get(0);
        assertThat(row.get("to").get("id").asString()).isEqualTo(one);
        assertThat(row.get("lot").asString()).isEqualTo("N1");
        owner.post(path, Map.of("item", nails, "from", s.place(s.main), "to", one, "quantity", 30, "lot", "N1")).ok();
        assertThat(owner.get(path).ok().body()).isEmpty();
        // 30 lie there and 40 fit, so 20 more go to the next one, and 10 beside their own kind.
        s.receive(Stockroom.line(nails, 20, "cost", 1, "lots", List.of("N2")));
        assertThat(owner.get(path).ok().body().get(0).get("to").get("id").asString()).isEqualTo(two);
        owner.post(path, Map.of("item", nails, "from", s.place(s.main), "to", two, "quantity", 15, "lot", "N2")).ok();
        assertThat(owner.get(path).ok().body().get(0).get("to").get("id").asString()).isEqualTo(one);
        owner.post(path, Map.of("item", nails, "from", s.place(s.main), "to", two, "quantity", 50, "lot", "N2")).is(422);
        var staff = addMember(owner, "Staff");
        assertThat(staff.post(path, Map.of("item", nails, "from", s.place(s.main), "quantity", 1)).status()).isIn(403, 422);
    }
}
