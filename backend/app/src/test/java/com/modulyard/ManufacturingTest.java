package com.modulyard;

import static com.modulyard.Stockroom.line;
import static com.modulyard.Workshop.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ManufacturingTest extends IntegrationTest {

    private static void same(JsonNode actual, Object expected) { assertThat(Books.number(actual)).isEqualByComparingTo(expected.toString()); }

    private static BigDecimal role(Browser owner, String role) {
        return everything().sql("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id WHERE a.role = ? AND a.company_id = ?::uuid")
                .params(role, owner.companyId()).query(BigDecimal.class).single();
    }

    /** What was put in is in products, in scrap, or not finished yet, and the books say the same. */
    private static void nothingGetsLost(Workshop w) {
        var unfinished = BigDecimal.ZERO;
        for (var o : w.owner.post("/api/records/" + ORDER + "/find", Map.of("size", 200)).ok().body().get("rows")) {
            var c = w.cost(o.get("id").asString());
            assertThat(sum(c, "materials", "labour", "machine", "overhead")).isEqualByComparingTo(sum(c, "finished", "scrap", "unfinished"));
            if (o.get("values").get("state").asString().equals("DONE")) same(c.get("unfinished"), 0);
            unfinished = unfinished.add(sum(c, "unfinished"));
        }
        assertThat(role(w.owner, "WORK_IN_PROGRESS")).isEqualByComparingTo(unfinished);
        assertThat(role(w.owner, "STOCK")).isEqualByComparingTo(w.value());
    }

    @Test
    void aProductNeverContainsItself() {
        var w = new Workshop(signUp("Circles"));
        var a = w.item("Table", 10);
        var b = w.item("Frame", 5);
        var c = w.item("Leg", 1);
        assertThat(w.draft(a, List.of(line(a, 1)), List.of()).status()).isEqualTo(422);
        w.list(a, List.of(line(b, 1)), List.of());
        w.list(b, List.of(line(c, 4)), List.of());
        // Three levels down, and a draft counts as well.
        var answer = w.draft(c, List.of(line(a, 1)), List.of());
        assertThat(answer.status()).isEqualTo(422);
        assertThat(answer.body().toString()).contains("Table is itself made with Leg");
        var d = w.item("Glue", 1);
        w.draft(d, List.of(line(w.item("Water", 1), 1)), List.of()).ok();
        assertThat(w.draft(c, List.of(line(d, 1)), List.of()).status()).isEqualTo(200);
        assertThat(w.draft(d, List.of(line(a, 1)), List.of()).status()).isEqualTo(422);
    }

    @Test
    void twoPeopleCannotCloseACircleAtTheSameMoment() throws Exception {
        var w = new Workshop(signUp("Race"));
        for (int i = 0; i < 5; i++) {
            var a = w.item("One " + i, 10);
            var b = w.item("Two " + i, 5);
            try (var people = Executors.newFixedThreadPool(2)) {
                var answers = people.invokeAll(List.<Callable<Answer>>of(() -> w.draft(a, List.of(line(b, 1)), List.of()), () -> w.draft(b, List.of(line(a, 1)), List.of())));
                assertThat(List.of(answers.get(0).get().status(), answers.get(1).get().status())).containsExactlyInAnyOrder(200, 422);
            }
        }
    }

    @Test
    void anOrderFromMaterialsToTheRealCostOfEachProduct() {
        var owner = signUp("Chairs");
        new Books(owner);
        var w = new Workshop(owner);
        owner.put("/api/manufacturing/settings", Map.of("overhead", 10, "plannedTime", true)).ok();
        var wood = w.item("Wood", 5);
        var paint = w.item("Paint", 8);
        var chair = w.item("Chair", 0);
        w.receive(line(wood, 100, "cost", 5), line(paint, 20, "cost", 8));
        w.list(chair, List.of(line(wood, 4, "step", 1), line(paint, 1, "step", 2, "taken", "HAND")), List.of(step("Cut", w.saw, 10, 5), step("Paint", w.saw, 0, 6)));
        var order = w.order(chair, 10, "dueOn", LocalDate.now().plusDays(2));
        var view = w.view(order);
        same(view.get("materials").get(0).get("quantity"), 40);
        same(view.get("materials").get(0).get("reserved"), 40);
        assertThat(view.get("steps").get(1).get("state").asString()).isEqualTo("WAITING");
        // Kept for the order, so nobody else gets it.
        assertThat(w.act(DELIVERY, w.delivery(line(wood, 61)), "deliver").status()).isEqualTo(422);

        // The second step has nothing before the first one hands over.
        assertThat(w.report(order, 2, 1, 0).status()).isEqualTo(422);
        w.time(order, 1, 60).ok();
        w.report(order, 1, 6, 0).ok();
        same(w.view(order).get("materials").get(0).get("used"), 24);
        assertThat(w.report(order, 2, 7, 0).body().toString()).contains("Only 6 are waiting here");
        nothingGetsLost(w);
        w.take(order, 1, 6).ok();
        w.time(order, 2, 30).ok();
        w.report(order, 2, 5, 1).ok();
        nothingGetsLost(w);
        same(w.stock(chair).get("level").get("onHand"), 5);
        w.report(order, 1, 4, 0).ok();
        w.take(order, 1, 4).ok();
        w.report(order, 2, 4, 0).ok();
        nothingGetsLost(w);
        assertThat(w.view(order).get("mayFinish").asBoolean()).isTrue();
        w.act(ORDER, order, "finish").ok();
        nothingGetsLost(w);

        // 40 wood at 5 and 10 paint at 8 are 280. 90 minutes are 45 for the person and 18 for the machine, and 10% on that.
        var cost = w.cost(order);
        same(cost.get("materials"), 280);
        same(cost.get("labour"), 45);
        same(cost.get("machine"), 18);
        same(cost.get("overhead"), "6.30");
        // One of ten pieces went wrong at the very end, so it carries a tenth.
        same(cost.get("scrap"), "34.93");
        same(cost.get("finished"), "314.37");
        assertThat(w.act(ORDER, order, "finish").status()).isGreaterThanOrEqualTo(400);
        assertThat(w.report(order, 2, 1, 0).status()).isEqualTo(409);
        // Every line can be opened: two materials taken in three goes each or fewer, and the work.
        assertThat(cost.get("lines").size()).isGreaterThanOrEqualTo(8);
    }

    @Test
    void anOrderCanGrowAndShrinkWhilePeopleWorkOnIt() {
        var owner = signUp("Resized");
        new Books(owner);
        var w = new Workshop(owner);
        owner.put("/api/manufacturing/settings", Map.of("overhead", 0, "plannedTime", true)).ok();
        var wood = w.item("Wood", 5);
        var chair = w.item("Chair", 0);
        w.receive(line(wood, 100, "cost", 5));
        w.list(chair, List.of(line(wood, 4, "step", 1)), List.of(step("Cut", w.saw, 10, 5), step("Paint", w.saw, 0, 6)));
        var order = w.order(chair, 10);
        var waits = w.order(chair, 20);
        same(w.view(waits).get("materials").get(0).get("reserved"), 60);
        var path = "/api/manufacturing/orders/" + order + "/quantity";

        w.report(order, 1, 6, 0).ok();
        assertThat(owner.post(path, Map.of("quantity", 5)).is(422).body().toString()).contains("6 were made or begun already");
        owner.post(path, Map.of("quantity", 10)).is(422);
        // Fewer: the wood it needs no more goes to the order that waits.
        owner.post(path, Map.of("quantity", 6)).ok();
        same(w.view(order).get("materials").get(0).get("quantity"), 24);
        same(w.view(waits).get("materials").get(0).get("reserved"), 76);
        assertThat(w.view(order).get("steps").get(0).get("state").asString()).isEqualTo("DONE");
        // Setting up 10 minutes and 6 pieces of 5 minutes, at 30 an hour.
        same(w.cost(order).get("labour"), 20);
        nothingGetsLost(w);

        // More: the step that was done goes on, and the time of its new pieces is added once.
        w.receive(line(wood, 50, "cost", 5));
        owner.post(path, Map.of("quantity", 8)).ok();
        assertThat(w.view(order).get("steps").get(0).get("state").asString()).isEqualTo("READY");
        same(w.view(order).get("materials").get(0).get("quantity"), 32);
        w.report(order, 1, 2, 0).ok();
        same(w.cost(order).get("labour"), 25);
        w.report(order, 2, 8, 0).ok();
        w.act(ORDER, order, "finish").ok();
        // 32 wood at 5, 50 and 48 minutes of a person at 30 and a machine at 12 an hour.
        same(w.cost(order).get("finished"), new BigDecimal("160").add(new BigDecimal("49.00")).add(new BigDecimal("19.60")));
        same(w.stock(chair).get("level").get("onHand"), 8);
        nothingGetsLost(w);
        owner.post(path, Map.of("quantity", 9)).is(409);
        // Changing it is for those who run production.
        addMember(owner, "Staff").post("/api/manufacturing/orders/" + waits + "/quantity", Map.of("quantity", 9)).is(403);
    }

    @Test
    void productsThatWereSoldBeforeTheOrderWasFinishedGetTheirRealCostToo() {
        for (var method : List.of("AVERAGE", "FIFO")) {
            var owner = signUp("Early " + method);
            new Books(owner);
            var w = new Workshop(owner);
            owner.put("/api/inventory/settings", Map.of("costMethod", method, "allowNegative", false)).ok();
            var wood = w.item("Wood", 5);
            var box = w.item("Box", 0);
            w.receive(line(wood, 10, "cost", 5));
            w.list(box, List.of(line(wood, 1)), List.of(step("Cut", w.saw, 0, 0)));
            var order = w.order(box, 10);
            w.report(order, 1, 6, 0).ok();
            w.act(DELIVERY, w.delivery(line(box, 3)), "deliver").ok();
            assertThat(role(owner, "COST_OF_GOODS")).isEqualByComparingTo("15");
            // Somebody enters the hours only now: 70 more, 7 for each box.
            w.time(order, 1, 100).ok();
            w.report(order, 1, 4, 0).ok();
            w.act(ORDER, order, "finish").ok();
            nothingGetsLost(w);
            assertThat(role(owner, "COST_OF_GOODS")).isEqualByComparingTo("36");
            assertThat(w.value()).isEqualByComparingTo("84");
        }
    }

    @Test
    void aSerialNumberGoesIntoOneProductOnly() {
        var w = new Workshop(signUp("Phones"));
        var battery = w.item("Battery", 9);
        var phone = w.item("Phone", 0);
        w.rule(battery, "SERIAL");
        w.rule(phone, "SERIAL");
        w.receive(line(battery, 3, "cost", 9, "lots", List.of("B1", "B2", "B3")));
        w.list(phone, List.of(line(battery, 1)), List.of());
        var first = w.order(phone, 1);
        var second = w.order(phone, 2);
        assertThat(w.report(first, 0, 1, 0).body().toString()).contains("Give 1 different serial numbers");
        w.report(first, 0, 1, 0, "P1").ok();
        // B1 is in P1, so nobody can take it again.
        assertThat(w.take(second, 0, 1, "B1").status()).isEqualTo(409);
        w.take(second, 0, 1, "B3").ok();
        assertThat(w.report(second, 0, 1, 0, "P1").status()).isEqualTo(409);
        w.report(second, 0, 2, 0, "P2", "P3").ok();
        assertThat(w.stock(battery).get("level").get("onHand").asString()).startsWith("0");
        var trace = w.owner.get("/api/reports/manufacturing.trace?number=b1").ok().body().get("result").get("rows");
        assertThat(trace.size()).isEqualTo(1);
        assertThat(trace.get(0).toString()).contains("P1").doesNotContain("P2");
        assertThat(w.owner.get("/api/reports/manufacturing.trace?number=P2").ok().body().get("result").get("rows").toString()).contains("B2").contains("B3").doesNotContain("B1");
        // What comes back is the same piece, and only once.
        w.act(ORDER, first, "finish").ok();
        var third = w.order(phone, 1);
        assertThat(w.report(third, 0, 1, 0, "P4").status()).isEqualTo(409);
        assertThat(w.view(third).get("materials").get(0).get("missing").asString()).startsWith("1");
    }

    @Test
    void aReleasedOrderKeepsItsOwnVersion() {
        var w = new Workshop(signUp("Versions"));
        var flour = w.item("Flour", 1);
        var bread = w.item("Bread", 0);
        w.receive(line(flour, 100, "cost", 1));
        var one = w.list(bread, List.of(line(flour, 2)), List.of(step("Bake", w.saw, 0, 1)));
        var order = w.order(bread, 5);
        assertThat(w.owner.put("/api/records/" + LIST + "/" + one, Map.of("version", 2, "values", Map.of("makes", 2))).status()).isEqualTo(422);
        var two = w.owner.post("/api/manufacturing/lists/" + one + "/version").ok().body().get("id").asString();
        assertThat(w.owner.post("/api/manufacturing/lists/" + one + "/version").status()).isEqualTo(409);
        var draft = w.get(LIST, two);
        same(draft.get("values").get("edition"), 2);
        w.owner.put("/api/records/" + LIST + "/" + two, Map.of("version", draft.get("version").asInt(), "values", Map.of("lines", List.of(line(flour, 3)), "steps", List.of(step("Bake", w.saw, 0, 1), step("Pack", w.saw, 0, 1))))).ok();
        w.act(LIST, two, "use").ok();
        assertThat(w.get(LIST, one).get("values").get("state").asString()).isEqualTo("OLD");
        same(w.view(order).get("materials").get(0).get("quantity"), 10);
        assertThat(w.view(order).get("steps").size()).isEqualTo(1);
        var next = w.order(bread, 5);
        same(w.view(next).get("materials").get(0).get("quantity"), 15);
        assertThat(w.view(next).get("steps").size()).isEqualTo(2);
        assertThat(w.owner.put("/api/records/" + ORDER + "/" + order, Map.of("version", w.get(ORDER, order).get("version").asInt(), "values", Map.of("quantity", 9))).status()).isEqualTo(422);
    }

    @Test
    void goodsOnHoldCannotBeSoldOrUsed() {
        var owner = signUp("Hold");
        new Books(owner);
        var w = new Workshop(owner);
        var milk = w.item("Milk", 1);
        var cheese = w.item("Cheese", 0);
        w.rule(milk, "BATCH");
        w.add(PLAN, Map.of("name", "Milk", "itemId", milk, "moment", "RECEIPT", "questions", List.of(Map.of("question", "Degrees", "most", 5), Map.of("question", "Smells fresh?"))));
        w.list(cheese, List.of(line(milk, 2)), List.of());
        var customer = w.delivery(line(milk, 5));
        w.act(DELIVERY, customer, "reserve");
        w.receive(line(milk, 10, "cost", 1, "lots", List.of("M1")));
        var check = w.waiting(milk).getFirst();
        same(check.get("values").get("quantity"), 10);
        same(w.stock(milk).get("level").get("onHand"), 0);
        assertThat(w.act(DELIVERY, customer, "deliver").status()).isEqualTo(422);
        var order = w.order(cheese, 2);
        assertThat(w.report(order, 0, 1, 0).status()).isEqualTo(409);
        assertThat(w.take(order, 0, 1, "M1").status()).isEqualTo(409);

        var id = check.get("id").asString();
        var questions = w.get(CHECK, id).get("values").get("answers");
        var good = List.of(Map.of("id", questions.get(0).get("id").asString(), "measured", 4), Map.of("id", questions.get(1).get("id").asString(), "ok", true));
        assertThat(w.decide(id, Map.of("accept", 10)).status()).isEqualTo(422);
        assertThat(w.decide(id, Map.of("answers", good, "accept", 11)).status()).isEqualTo(422);
        assertThat(w.decide(id, Map.of("answers", good, "accept", 8, "scrap", 2)).body().toString()).contains("Say what is wrong");
        w.decide(id, Map.of("answers", good, "accept", 8, "scrap", 2, "reason", w.reason)).ok();
        assertThat(w.decide(id, Map.of("answers", good, "accept", 10)).status()).isEqualTo(409);
        // What was accepted goes to those who wait: the order for cheese asked for four, the customer for five.
        same(w.stock(milk).get("level").get("onHand"), 8);
        same(w.stock(milk).get("level").get("reserved"), 8);
        nothingGetsLost(w);
    }

    @Test
    void goodsThatFailTheCheckGoBackToTheSupplier() {
        var owner = signUp("Back");
        var books = new Books(owner);
        var w = new Workshop(owner);
        var desk = new PurchasingDesk(owner);
        var bolt = w.item("Bolt", 2);
        w.rule(bolt, "BATCH");
        w.add(PLAN, Map.of("name", "Bolts", "itemId", bolt, "moment", "RECEIPT", "questions", List.of(Map.of("question", "Straight?"))));
        // The same item twice on one order: what goes back is taken from both lines.
        var order = desk.order(Map.of("itemId", bolt, "quantity", 6, "price", 2), Map.of("itemId", bolt, "quantity", 4, "price", 2));
        var receipt = desk.find("inventory.receipt", "state", "WAITING").get(0);
        var full = w.get("inventory.receipt", receipt.get("id").asString());
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : full.get("values").get("lines")) lines.add(Map.of("id", l.get("id").asString(), "itemId", bolt, "quantity", l.get("quantity"), "lots", List.of("B1")));
        owner.put("/api/records/inventory.receipt/" + receipt.get("id").asString(), Map.of("version", full.get("version").asInt(), "values", Map.of("lines", lines))).ok();
        w.act("inventory.receipt", receipt.get("id").asString(), "receive").ok();

        for (var check : w.waiting(bolt)) {
            var id = check.get("id").asString();
            var bad = List.of(Map.of("id", w.get(CHECK, id).get("values").get("answers").get(0).get("id").asString(), "ok", false));
            var all = Books.number(check.get("values").get("quantity"));
            assertThat(w.decide(id, Map.of("answers", bad, "back", all)).body().toString()).contains("Say what is wrong");
            w.decide(id, Map.of("answers", bad, "back", all.subtract(BigDecimal.ONE), "accept", 1, "reason", w.reason)).ok();
        }
        assertThat(w.waiting(bolt)).isEmpty();
        var sent = desk.find("inventory.delivery", "kind", "SUPPLIER_RETURN");
        assertThat(sent.size()).isPositive();
        for (var s : sent) assertThat(s.get("values").get("state").asString()).isEqualTo("DONE");
        var left = Books.number(w.stock(bolt).get("level").get("onHand"));
        assertThat(left).isBetween(BigDecimal.ONE, BigDecimal.TWO);
        var kept = BigDecimal.ZERO;
        for (var l : desk.get(PurchasingDesk.ORDER, order).get("values").get("lines")) kept = kept.add(Books.number(l.get("received"))).subtract(l.path("returned").isNumber() || l.path("returned").isString() ? Books.number(l.get("returned")) : BigDecimal.ZERO);
        assertThat(kept).isEqualByComparingTo(left);
        nothingGetsLost(w);
        books.check();

        // Goods somebody put aside by hand came from nobody in particular.
        var id = w.add(CHECK, Map.of("itemId", bolt, "warehouseId", full.get("values").get("warehouseId").asString(), "quantity", 1));
        assertThat(w.decide(id, Map.of("back", 1, "reason", w.reason)).body().toString()).contains("Only goods that a supplier brought");
    }

    @Test
    void finishedGoodsCanBeMadeBetter() {
        var owner = signUp("Better");
        new Books(owner);
        var w = new Workshop(owner);
        var steel = w.item("Steel", 10);
        var lock = w.item("Lock", 0);
        w.rule(lock, "SERIAL");
        w.receive(line(steel, 10, "cost", 10));
        w.add(PLAN, Map.of("name", "Lock", "itemId", lock, "moment", "END"));
        w.list(lock, List.of(line(steel, 1)), List.of(step("File", w.saw, 0, 10)));
        var order = w.order(lock, 3);
        w.report(order, 1, 3, 0, "L1", "L2", "L3").ok();
        same(w.stock(lock).get("level").get("onHand"), 0);
        var check = w.waiting(lock).getFirst().get("id").asString();
        assertThat(w.decide(check, Map.of("accept", 1, "rework", 1, "scrap", 1, "note", "Rough", "reworkLots", List.of("L2"), "scrapLots", List.of("L2"))).status()).isEqualTo(422);
        var rework = w.decide(check, Map.of("accept", 1, "rework", 1, "scrap", 1, "note", "Rough", "reworkLots", List.of("L2"), "scrapLots", List.of("L3"))).ok().body().get("id").asString();
        w.act(ORDER, order, "finish").ok();
        nothingGetsLost(w);
        same(w.stock(lock).get("level").get("onHand"), 1);
        w.time(rework, 1, 20).ok();
        w.report(rework, 1, 1, 0, "L2").ok();
        w.decide(w.waiting(lock).getFirst().get("id").asString(), Map.of("accept", 1)).ok();
        w.act(ORDER, rework, "finish").ok();
        same(w.stock(lock).get("level").get("onHand"), 2);
        nothingGetsLost(w);
    }

    @Test
    void piecesCheckedBetweenStepsWaitThere() {
        var owner = signUp("Between");
        new Books(owner);
        var w = new Workshop(owner);
        var cloth = w.item("Cloth", 2);
        var shirt = w.item("Shirt", 0);
        w.receive(line(cloth, 50, "cost", 2));
        w.add(PLAN, Map.of("name", "Seams", "itemId", shirt, "moment", "STEP", "step", 1));
        w.list(shirt, List.of(line(cloth, 2, "step", 1)), List.of(step("Sew", w.saw, 0, 5), step("Iron", w.saw, 0, 1)));
        var order = w.order(shirt, 10);
        w.report(order, 1, 10, 0).ok();
        assertThat(w.report(order, 2, 1, 0).status()).isEqualTo(422);
        assertThat(w.act(ORDER, order, "finish").status()).isEqualTo(409);
        w.decide(w.waiting(shirt).getFirst().get("id").asString(), Map.of("accept", 6, "rework", 3, "scrap", 1, "reason", w.reason)).ok();
        var steps = w.view(order).get("steps");
        same(steps.get(0).get("left"), 3);
        same(steps.get(1).get("left"), 6);
        w.report(order, 1, 3, 0).ok();
        // Making them better takes no new cloth.
        same(w.view(order).get("materials").get(0).get("used"), 20);
        w.decide(w.waiting(shirt).getFirst().get("id").asString(), Map.of("accept", 3)).ok();
        w.report(order, 2, 9, 0).ok();
        w.act(ORDER, order, "finish").ok();
        same(w.stock(shirt).get("level").get("onHand"), 9);
        nothingGetsLost(w);
    }

    @Test
    void manyPeopleReportingAtOnceNeverMakeMoreThanAsked() throws Exception {
        var w = new Workshop(signUp("Crowd"));
        var tin = w.item("Tin", 1);
        var can = w.item("Can", 0);
        w.receive(line(tin, 100, "cost", 1));
        w.list(can, List.of(line(tin, 1)), List.of(step("Press", w.saw, 0, 1)));
        var order = w.order(can, 10);
        var job = w.job(order, 1);
        try (var people = Executors.newFixedThreadPool(20)) {
            var done = 0;
            for (var a : people.invokeAll(java.util.Collections.nCopies(20, (Callable<Answer>) () -> w.owner.post("/api/manufacturing/work/" + job + "/report", Map.of("good", 1))))) if (a.get().status() == 200) done++;
            assertThat(done).isEqualTo(10);
        }
        same(w.stock(can).get("level").get("onHand"), 10);
        same(w.stock(tin).get("level").get("onHand"), 90);
    }

    @Test
    void whatOrdersAndStockAskForCanBeMade() {
        var w = new Workshop(signUp("Demand"));
        var wood = w.item("Wood", 5);
        var leg = w.item("Leg", 0);
        var stool = w.item("Stool", 0);
        w.list(leg, List.of(line(wood, 1)), List.of());
        w.list(stool, List.of(line(leg, 3)), List.of());
        w.add("inventory.reorder_rule", Map.of("itemId", stool, "warehouseId", w.main, "atLeast", 5, "fillTo", 20));
        w.add("inventory.reorder_rule", Map.of("itemId", wood, "warehouseId", w.main, "atLeast", 5, "fillTo", 20));
        w.act(DELIVERY, w.delivery(line(stool, 8)), "reserve").ok();
        var asked = w.owner.get("/api/manufacturing/to-make").ok().body();
        assertThat(asked.size()).isEqualTo(1);
        same(asked.get(0).get("quantity"), 28);
        assertThat(asked.get(0).get("waiting").size()).isEqualTo(1);
        w.owner.post("/api/manufacturing/to-make", Map.of("rows", List.of(Map.of("item", stool, "warehouse", w.main, "quantity", 28)))).ok();
        // Now the stools are planned, and their legs are missing.
        asked = w.owner.get("/api/manufacturing/to-make").ok().body();
        assertThat(asked.size()).isEqualTo(1);
        same(asked.get(0).get("quantity"), 84);
        assertThat(asked.get(0).get("name").asString()).isEqualTo("Leg");
        w.owner.post("/api/manufacturing/to-make", Map.of("rows", List.of(Map.of("item", leg, "warehouse", w.main, "quantity", 84)))).ok();
        assertThat(w.owner.get("/api/manufacturing/to-make").ok().body().size()).isZero();
        // Only what we do not make ourselves is bought.
        var buy = w.report("reorder", "").get("rows").toString();
        assertThat(buy).contains("Wood").doesNotContain("Stool");
    }

    @Test
    void workOnTheClock() {
        var owner = signUp("Clock");
        var w = new Workshop(owner);
        var staff = addMember(owner, "Staff");
        var tin = w.item("Tin", 1);
        var can = w.item("Can", 0);
        w.receive(line(tin, 100, "cost", 1));
        w.list(can, List.of(line(tin, 1)), List.of(step("Press", w.saw, 0, 1)));
        var one = w.order(can, 10);
        var two = w.order(can, 10);
        var job = w.job(one, 1);
        staff.post("/api/manufacturing/work/" + job + "/start").ok();
        staff.post("/api/manufacturing/work/" + job + "/start").ok();
        assertThat(staff.post("/api/manufacturing/work/" + w.job(two, 1) + "/start").body().toString()).contains("You are still working on");
        owner.post("/api/manufacturing/work/" + job + "/start").ok();
        // Two people stood at the machine for the same hour.
        everything().sql("UPDATE manufacturing.work_time SET started_at = started_at - interval '1 hour' WHERE work_order_id = ?::uuid").param(job).update();
        staff.post("/api/manufacturing/work/" + job + "/pause").ok();
        assertThat(w.view(one).get("steps").get(0).get("state").asString()).isEqualTo("DOING");
        owner.post("/api/manufacturing/work/" + job + "/pause").ok();
        assertThat(w.view(one).get("steps").get(0).get("state").asString()).isEqualTo("PAUSED");
        var cost = w.cost(one);
        assertThat(sum(cost, "labour")).isBetween(new BigDecimal("60"), new BigDecimal("60.20"));
        assertThat(sum(cost, "machine")).isBetween(new BigDecimal("12"), new BigDecimal("12.10"));
        // Staff works on the floor. What it costs and when an order ends is for others.
        assertThat(staff.get("/api/manufacturing/floor").ok().body().get("work").size()).isEqualTo(2);
        staff.get("/api/manufacturing/work/" + job).ok();
        staff.post("/api/manufacturing/work/" + job + "/report", Map.of("good", 2)).ok();
        assertThat(staff.get("/api/manufacturing/orders/" + one + "/cost").status()).isEqualTo(403);
        assertThat(staff.post("/api/records/" + ORDER + "/" + one + "/actions/finish").status()).isEqualTo(403);
        assertThat(staff.post("/api/manufacturing/orders/" + one + "/take", Map.of("lines", List.of())).status()).isEqualTo(403);
        assertThat(staff.get("/api/records/manufacturing.work_centre/" + w.saw).ok().body().toString()).doesNotContain("labourRate\":\"30");
        // Another company sees nothing of it.
        assertThat(signUp("Others").get("/api/manufacturing/work/" + job).status()).isEqualTo(404);
    }

    @Test
    void materialsComeBackAndAFailedOrderIsALoss() {
        var owner = signUp("Failed");
        new Books(owner);
        var w = new Workshop(owner);
        var gold = w.item("Gold", 100);
        var ring = w.item("Ring", 0);
        w.receive(line(gold, 5, "cost", 100));
        w.list(ring, List.of(line(gold, 1, "taken", "HAND")), List.of());
        var order = w.order(ring, 3);
        w.take(order, 0, 3).ok();
        assertThat(w.act(ORDER, order, "cancel").status()).isGreaterThanOrEqualTo(400);
        var line = w.view(order).get("materials").get(0).get("id").asString();
        assertThat(owner.post("/api/manufacturing/orders/" + order + "/back", Map.of("material", line, "quantity", 4)).status()).isEqualTo(422);
        owner.post("/api/manufacturing/orders/" + order + "/back", Map.of("material", line, "quantity", 2)).ok();
        same(w.stock(gold).get("level").get("onHand"), 4);
        w.act(ORDER, order, "finish").ok();
        same(w.cost(order).get("scrap"), 100);
        assertThat(role(owner, "PRODUCTION_SCRAP")).isEqualByComparingTo("100");
        nothingGetsLost(w);
        var next = w.order(ring, 2);
        w.act(ORDER, next, "cancel").ok();
        same(w.stock(gold).get("level").get("reserved"), 0);
    }

    @Test
    void aHundredRandomStepsLoseNothing() {
        for (var method : List.of("AVERAGE", "FIFO")) {
            var owner = signUp("Random " + method);
            new Books(owner);
            var w = new Workshop(owner);
            owner.put("/api/inventory/settings", Map.of("costMethod", method, "allowNegative", false)).ok();
            owner.put("/api/manufacturing/settings", Map.of("overhead", "7.5", "plannedTime", true)).ok();
            var raw = w.item("Raw", "3.33");
            var part = w.item("Part", 0);
            var whole = w.item("Whole", 0);
            w.receive(line(raw, 400, "cost", "3.33"));
            w.list(part, List.of(line(raw, 3, "waste", 10, "step", 1), line(raw, 1, "step", 2, "taken", "HAND")), List.of(step("A", w.saw, 7, 3), step("B", w.saw, 0, 2)));
            w.list(whole, List.of(line(part, 2)), List.of());
            var random = new Random(11);
            var open = new ArrayList<String>();
            for (int i = 0; i < 50; i++) {
                if (open.size() < 3) open.add(w.order(random.nextInt(3) == 0 ? whole : part, 2 + random.nextInt(6)));
                var order = open.get(random.nextInt(open.size()));
                int step = w.view(order).get("steps").isEmpty() ? 0 : 1 + random.nextInt(2);
                switch (random.nextInt(6)) {
                    case 0 -> { if (step > 0) w.time(order, step, 1 + random.nextInt(90)); }
                    case 1, 2 -> w.report(order, step, 1 + random.nextInt(3), random.nextInt(4) == 0 ? 1 : 0);
                    case 3 -> { if (step > 0) w.take(order, 1, 1); }
                    case 4 -> w.act(DELIVERY, w.delivery(line(random.nextBoolean() ? part : whole, 1)), "deliver");
                    default -> { if (w.act(ORDER, order, "finish").status() < 300) open.remove(order); }
                }
                if (i % 5 == 0) nothingGetsLost(w);
            }
            for (var order : open) w.act(ORDER, order, "finish");
            nothingGetsLost(w);
        }
    }

    @Test
    void reportsOpen() {
        var owner = signUp("Reports");
        new ManufacturingFill().fill(owner);
        for (var r : List.of("progress", "output", "scrap", "costs", "unfinished", "trace", "time")) {
            var report = owner.get("/api/reports/manufacturing." + r + "?from=2020-01-01&to=2099-01-01&number=x").ok().body();
            assertThat(report.get("result").get("problem").isNull()).as(r + ": " + report).isTrue();
        }
        var lists = owner.post("/api/records/" + LIST + "/find", Map.of()).ok().body().get("rows");
        var cost = owner.get("/api/manufacturing/lists/" + lists.get(0).get("id").asString() + "/cost?quantity=10").ok().body();
        // 20 wood at 5, and 55 minutes at 42 an hour with 10% on top.
        same(cost.get("total"), "142.35");
    }

    @Test
    void aBadMaterialIsFoundInWhatWasMadeWithIt() {
        var w = new Workshop(signUp("Bad flour"));
        String flour = w.item("Flour", 1), bread = w.item("Bread", 3);
        w.rule(flour, "BATCH");
        w.rule(bread, "BATCH");
        w.receive(Stockroom.line(flour, 10, "lots", List.of("F1")));
        w.list(bread, List.of(Map.of("itemId", flour, "quantity", 1)), List.of());
        w.report(w.order(bread, 4), 0, 4, 0, "B1").ok();
        w.act(Stockroom.DELIVERY, w.delivery(Stockroom.line(bread, 3)), "deliver").ok();
        var lot = w.find("inventory.lot", "number", "F1").get(0).get("id").asString();
        var path = "/api/inventory/lots/" + lot;
        var found = w.owner.get(path + "/recall").ok().body();
        assertThat(found.get("batches").valueStream().map(b -> b.get("number").asString())).containsExactly("F1", "B1");
        assertThat(found.get("customers").get(0).get("number").asString()).isEqualTo("B1");
        w.owner.post(path + "/hold-made-with-it").is(409);
        w.owner.put("/api/records/inventory.lot/" + lot, Map.of("version", w.get("inventory.lot", lot).get("version").asInt(), "values", Map.of("state", "HELD", "holdReason", "Stones in it"))).ok();
        assertThat(w.owner.post(path + "/hold-made-with-it").ok().body().get("held").asInt()).isOne();
        assertThat(w.find("inventory.lot", "number", "B1").get(0).toString()).contains("HELD");
        w.act(Stockroom.DELIVERY, w.delivery(Stockroom.line(bread, 1)), "deliver").is(422);
    }

    @Test
    void stopsTrainedPeopleAndProblemReports() {
        var owner = signUp("Machines");
        var w = new Workshop(owner);
        var now = java.time.OffsetDateTime.now();
        var today = java.time.LocalDate.now();
        var midday = today.minusDays(1).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime();
        w.add("manufacturing.stop", Map.of("centreId", w.saw, "why", "BROKEN", "startedAt", midday.toString(), "endedAt", midday.plusHours(2).toString()));
        owner.post("/api/records/manufacturing.stop", Map.of("centreId", w.saw, "why", "POWER", "startedAt", midday.plusHours(1).toString())).is(422);
        owner.post("/api/records/manufacturing.stop", Map.of("centreId", w.saw, "why", "POWER", "startedAt", now.plusDays(1).toString())).is(422);
        var stop = w.add("manufacturing.stop", Map.of("centreId", w.saw, "why", "POWER"));
        assertThat(owner.get("/api/morning").ok().body().toString()).contains("Machines that stand still");
        w.act("manufacturing.stop", stop, "run").ok();
        w.act("manufacturing.stop", stop, "run").is(409);
        var days = "?from=" + today.minusDays(1) + "&to=" + today.minusDays(1);
        var use = owner.get("/api/reports/manufacturing.machines" + days).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(Books.number(use.get(2))).isEqualByComparingTo("480");
        assertThat(Books.number(use.get(3))).isEqualByComparingTo("120");
        assertThat(Books.number(use.get(4))).isEqualByComparingTo("75");
        assertThat(Books.number(owner.get("/api/reports/manufacturing.stops" + days).ok().body().get("result").get("rows").get(0).get("values").get(3))).isEqualByComparingTo("120");

        // 5 minutes to set up and 5 for each of 12 pieces are 65 of 480 minutes, and 9 of 12 are good.
        var wood = w.item("Wood", 5);
        var chair = w.item("Chair", 20);
        w.receive(Stockroom.line(wood, 50, "cost", 5));
        w.list(chair, List.of(Stockroom.line(wood, 1)), List.of(Workshop.step("Saw", w.saw, 5, 5)));
        var order = w.order(chair, 20);
        w.time(order, 1, 60).ok();
        w.report(order, 1, 9, 3).ok();
        use = owner.get("/api/reports/manufacturing.machines?from=" + today + "&to=" + today).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(Books.number(use.get(6))).isEqualByComparingTo("75");
        assertThat(Books.number(use.get(7))).isEqualByComparingTo("10.2");

        var other = addMember(owner, "Staff").me().get("userId").asString();
        change(w, "manufacturing.work_centre", w.saw, Map.of("operators", List.of(Map.of("personId", other)))).ok();
        assertThat(owner.post("/api/manufacturing/work/" + w.job(order, 1) + "/start", Map.of()).is(409).body().toString()).contains("not on the list");
        var me = owner.me().get("userId").asString();
        change(w, "manufacturing.work_centre", w.saw, Map.of("operators", List.of(Map.of("personId", me, "untilOn", today.minusDays(1).toString())))).ok();
        owner.post("/api/manufacturing/work/" + w.job(order, 1) + "/start", Map.of()).is(409);
        change(w, "manufacturing.work_centre", w.saw, Map.of("operators", List.of(Map.of("personId", me, "untilOn", today.toString())))).ok();
        owner.post("/api/manufacturing/work/" + w.job(order, 1) + "/start", Map.of()).ok();

        var type = "manufacturing.problem";
        var problem = w.add(type, Map.of("title", "Legs break", "orderId", order, "actions", List.of(Map.of("what", "Dry the wood longer", "untilOn", today.minusDays(1).toString()))));
        assertThat(owner.get("/api/morning").ok().body().toString()).contains("Dry the wood longer");
        w.act(type, problem, "close").is(409);
        change(w, type, problem, Map.of("cause", "Wet wood", "causeKind", "MATERIAL", "result", "None broke in 100")).ok();
        w.act(type, problem, "close").is(409);
        change(w, type, problem, Map.of("actions", List.of(Map.of("what", "Dry the wood longer", "done", true)))).ok();
        w.act(type, problem, "close").ok();
        change(w, type, problem, Map.of("cause", "Other")).is(422);
    }

    private static Answer change(Workshop w, String type, String id, Map<String, Object> values) {
        var path = "/api/records/" + type + "/" + id;
        return w.owner.put(path, Map.of("version", w.owner.get(path).ok().body().get("record").get("version").asInt(), "values", values));
    }

    @Test
    void aMeasuringToolHasToBeRightBeforeItDecidesAboutGoods() {
        var owner = signUp("Measured");
        var w = new Workshop(owner);
        var pipe = w.item("Pipe", 5);
        var today = java.time.LocalDate.now();
        var tool = w.add("manufacturing.gauge", Map.of("name", "Caliper 7", "everyMonths", 6));
        w.add(Workshop.PLAN, Map.of("name", "Pipe", "itemId", pipe, "moment", "RECEIPT", "questions", List.of(Map.of("question", "Width", "least", 9, "most", 11, "gaugeId", tool))));
        w.receive(Stockroom.line(pipe, 4, "cost", 5));
        var check = w.waiting(pipe).getFirst().get("id").asString();
        var line = owner.get("/api/records/manufacturing.quality_check/" + check).ok().body().get("record").get("values").get("answers").get(0).get("id").asString();
        var decision = Map.<String, Object>of("answers", List.of(Map.of("id", line, "measured", 10)), "accept", 4);
        assertThat(w.decide(check, decision).is(409).body().toString()).contains("Caliper 7 has to be checked first");
        java.util.function.BiFunction<String, Object, Answer> calibrate = (result, shown) -> owner.post("/api/records/manufacturing.calibration", Map.of("gaugeId", tool, "date", today.toString(), "doneBy", "Lab", "result", result, "lines", List.of(Map.of("real", 10, "shown", shown, "allowed", "0.02"))));
        calibrate.apply("GOOD", "10.05").is(422);
        calibrate.apply("GOOD", "10.01").ok();
        w.decide(check, decision).ok();
        assertThat(owner.get("/api/reports/manufacturing.doubtful").ok().body().get("result").get("rows")).isEmpty();
        calibrate.apply("FAILED", "10.50").ok();
        assertThat(owner.get("/api/records/manufacturing.gauge/" + tool).ok().body().get("record").get("values").get("state").asString()).isEqualTo("FAILED");
        // It was measured with this tool since it was last right.
        assertThat(owner.get("/api/reports/manufacturing.doubtful").ok().body().get("result").get("rows")).hasSize(1);
        w.receive(Stockroom.line(pipe, 2, "cost", 5));
        assertThat(w.waiting(pipe)).hasSize(1);
    }

    @Test
    void aByProductTakesItsValueOffTheProduct() {
        var owner = signUp("Dairy");
        new Books(owner);
        var w = new Workshop(owner);
        var milk = w.item("Milk", 5);
        var cheese = w.item("Cheese", 0);
        var whey = w.item("Whey", 1);
        w.receive(line(milk, 100, "cost", 5));
        assertThat(owner.post("/api/records/manufacturing.material_list", Map.of("itemId", cheese, "lines", List.of(Map.of("itemId", milk, "quantity", 10)), "byProducts", List.of(Map.of("itemId", cheese, "quantity", 1)))).status()).isEqualTo(422);
        var list = w.add("manufacturing.material_list", Map.of("itemId", cheese, "lines", List.of(Map.of("itemId", milk, "quantity", 10)), "byProducts", List.of(Map.of("itemId", whey, "quantity", 8, "value", 0.5))));
        same(owner.get("/api/manufacturing/lists/" + list + "/cost?quantity=1").ok().body().get("total"), 46);
        w.act("manufacturing.material_list", list, "use").ok();
        var order = w.order(cheese, 5);
        var path = "/api/manufacturing/orders/" + order + "/by-products";
        same(owner.get(path).ok().body().get(0).get("expected"), 40);
        owner.post(path, Map.of("item", whey, "quantity", 40)).is(409);
        owner.post("/api/manufacturing/orders/" + order + "/report", Map.of("good", 5, "scrap", 0)).ok();
        nothingGetsLost(w);
        owner.post(path, Map.of("item", whey, "quantity", 0)).is(422);
        owner.post(path, Map.of("item", whey, "quantity", 40)).ok();
        nothingGetsLost(w);
        same(w.stock(whey).get("level").get("onHand"), 40);
        w.act(ORDER, order, "finish").ok();
        nothingGetsLost(w);
        same(w.cost(order).get("finished"), 230);
    }

    @Test
    void aNewVersionNeedsAnApprovedChange() {
        var owner = signUp("Changes");
        var boss = addMember(owner, "Manager");
        var w = new Workshop(owner);
        owner.put("/api/manufacturing/settings", Map.of("overhead", 0, "plannedTime", true, "changesNeeded", true)).ok();
        Fill.add(owner, "organisation.approval_rule", Map.of("name", "Changes", "appliesTo", "manufacturing.engineering_change", "approverId", boss.me().get("userId").asString()));
        String lid = w.item("Lid", 5), steel = w.item("Steel", 2), tin = w.item("Tin", 1);
        var first = w.list(lid, List.of(Map.of("itemId", steel, "quantity", 2)), List.of());
        var box = w.list(w.item("Box", 9), List.of(Map.of("itemId", lid, "quantity", 1)), List.of());
        var order = w.order(lid, 3);
        var next = owner.post("/api/manufacturing/lists/" + first + "/version").ok().body().get("id").asString();
        java.util.function.Consumer<List<Map<String, Object>>> lines = l -> owner.put("/api/records/" + LIST + "/" + next, Map.of("version", owner.get("/api/records/" + LIST + "/" + next).ok().body().get("record").get("version").asInt(), "values", Map.of("lines", l))).ok();
        lines.accept(List.of(Map.of("itemId", steel, "quantity", 1), Map.of("itemId", tin, "quantity", 4)));
        assertThat(w.act(LIST, next, "use").is(409).body().toString()).contains("engineering change");
        var type = "manufacturing.engineering_change";
        owner.post("/api/records/" + type, Map.of("name", "Old one", "listId", first, "reason", "COST", "why", "x")).is(422);
        var change = Fill.add(owner, type, Map.of("name", "Thinner steel", "listId", next, "reason", "SUPPLY", "why", "Steel is hard to get"));

        var effect = owner.get("/api/manufacturing/changes/" + change + "/effect").ok().body();
        assertThat(effect.get("parts").valueStream().map(p -> p.get("name").asString() + " " + (p.get("before").isNull() ? "-" : Books.number(p.get("before")).toPlainString()) + " " + Books.number(p.get("after")).toPlainString())).containsExactly("Steel 2 1", "Tin - 4");
        assertThat(effect.get("orders").get(0).get("id").asString()).isEqualTo(order);
        assertThat(effect.get("usedIn").get(0).get("list").asString()).isEqualTo(box);
        assertThat(Books.number(effect.get("costBefore"))).isEqualByComparingTo("4");
        assertThat(Books.number(effect.get("costAfter"))).isEqualByComparingTo("6");

        w.act(type, change, "send").ok();
        // Somebody changes the draft in the meantime, so the answer is for something else.
        lines.accept(List.of(Map.of("itemId", steel, "quantity", 1), Map.of("itemId", tin, "quantity", 5)));
        var asked = boss.get("/api/my-approvals").ok().body().get(0).get("id").asString();
        assertThat(boss.post("/api/approvals/" + asked, Map.of("approve", true)).is(409).body().toString()).contains("changed after this was sent");
        w.act(type, change, "back").ok();
        w.act(type, change, "send").ok();
        boss.post("/api/approvals/" + boss.get("/api/my-approvals").ok().body().get(0).get("id").asString(), Map.of("approve", true)).ok();
        assertThat(w.get(type, change).get("values").get("state").asString()).isEqualTo("DONE");
        assertThat(w.get(LIST, next).get("values").get("state").asString()).isEqualTo("ACTIVE");
    }
}
