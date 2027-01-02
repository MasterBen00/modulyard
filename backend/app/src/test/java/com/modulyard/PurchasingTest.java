package com.modulyard;

import static com.modulyard.PurchasingDesk.*;
import static com.modulyard.Stockroom.RECEIPT;
import static com.modulyard.Stockroom.line;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PurchasingTest extends IntegrationTest {

    private static void same(JsonNode actual, Object expected) { assertThat(Books.number(actual)).isEqualByComparingTo(expected.toString()); }
    private static JsonNode orderLine(PurchasingDesk p, String order) { return p.get(ORDER, order).get("values").get("lines").get(0); }
    private static String message(Answer answer) { return answer.is(422).body().toString(); }

    private static BigDecimal waiting(Books books) {
        var report = books.report("trial_balance", "on=2099-12-31");
        // An account at zero is not in the report.
        if (!report.toString().contains("2210 Goods received")) return BigDecimal.ZERO;
        return books.figure(report, "2210 Goods received, not billed yet", 2).subtract(books.figure(report, "2210 Goods received, not billed yet", 1));
    }

    private static String receipt(PurchasingDesk p) {
        var rows = p.find(RECEIPT, "state", "WAITING");
        assertThat(rows.size()).isEqualTo(1);
        return rows.get(0).get("id").asString();
    }

    @Test
    void aBillForMoreThanArrivedIsHeldAndSaysWhy() {
        var owner = signUp("Short delivery");
        var books = new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        var item = s.item("Chair", 9);
        var order = p.order(line(item, 100, "price", 250));
        same(s.stock(item).get("level").get("incoming"), 100);
        var receipt = receipt(p);
        p.edit(RECEIPT, receipt, Map.of(), Map.of(0, Map.of("received", 90))).ok();
        p.act(RECEIPT, receipt, "receive").ok();
        same(orderLine(p, order).get("received"), 90);
        assertThat(waiting(books)).isEqualByComparingTo("22500");
        p.act(ORDER, order, "bill").ok();
        var bill = p.bill();
        same(p.get(BILL, bill).get("values").get("lines").get(0).get("quantity"), 90);
        p.edit(BILL, bill, Map.of("reference", "S-1"), Map.of(0, Map.of("quantity", 100))).ok();
        assertThat(message(p.act(BILL, bill, "post"))).contains("Billed 100, received 90, difference 10 at 250.00");
        assertThat(owner.get("/api/purchasing/match/" + bill).ok().body().get("held").asString()).contains("difference 10");
        var queue = "/api/morning/focus?keys=purchasing.held_bills";
        assertThat(owner.get(queue).ok().body().toString()).contains(bill, "Quantity difference");
        owner.post("/api/purchasing/match/" + bill + "/accept", Map.of("note", "")).is(422);
        owner.post("/api/purchasing/match/" + bill + "/accept", Map.of("note", "The rest is on its way")).ok();
        assertThat(owner.get(queue).ok().body().get(0).get("count").asInt()).isZero();
        p.act(BILL, bill, "post").ok();
        assertThat(waiting(books)).isEqualByComparingTo("-2500");
        p.act(RECEIPT, receipt(p), "receive").ok();
        assertThat(waiting(books)).isEqualByComparingTo("0");
        assertThat(p.text(ORDER, order, "state")).isEqualTo("DONE");
        assertThat(s.value()).isEqualByComparingTo("25000");
        books.check();
    }

    @Test
    void anAcceptedDifferenceDoesNotCoverALargerOne() {
        var owner = signUp("Larger");
        new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        var order = p.order(line(s.item("Desk", 9), 10, "price", 10));
        p.act(RECEIPT, receipt(p), "receive").ok();
        p.act(ORDER, order, "bill").ok();
        var bill = p.bill();
        p.edit(BILL, bill, Map.of("reference", "S-1"), Map.of(0, Map.of("price", 11))).ok();
        assertThat(message(p.act(BILL, bill, "post"))).contains("The price is 11.00, ordered at 10.00");
        owner.post("/api/purchasing/match/" + bill + "/accept", Map.of("note", "Fine")).ok();
        p.edit(BILL, bill, Map.of(), Map.of(0, Map.of("price", 12))).ok();
        p.act(BILL, bill, "post").is(422);
        owner.put("/api/purchasing/settings", Map.of("over", 0, "under", 0, "price", 20)).ok();
        p.act(BILL, bill, "post").ok();
    }

    /** Goods came in at 10 and were billed at 12: the 2 are a price difference, and nothing stays on the waiting account. */
    @Test
    void theWaitingAccountEndsAtZeroWhenThePriceDiffers() {
        var owner = signUp("Price");
        var books = new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        owner.put("/api/purchasing/settings", Map.of("over", 0, "under", 0, "price", 50)).ok();
        var order = p.order(line(s.item("Mug", 9), 10, "price", 10));
        p.act(RECEIPT, receipt(p), "receive").ok();
        p.act(ORDER, order, "bill").ok();
        var bill = p.bill();
        p.edit(BILL, bill, Map.of("reference", "S-1"), Map.of(0, Map.of("price", 12))).ok();
        p.act(BILL, bill, "post").ok();
        assertThat(waiting(books)).isEqualByComparingTo("0");
        assertThat(books.figure(books.report("trial_balance", "on=2099-12-31"), "5020 Purchase price differences", 1)).isEqualByComparingTo("20");
        books.check();
    }

    /** 100 with 15% inside is 86.9565... for one. */
    @Test
    void goodsBoughtAtAPriceWithTaxInsideArrive() {
        var owner = signUp("Tax inside");
        var books = new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        var order = Fill.add(owner, ORDER, Map.of("contactId", p.supplier, "taxIncluded", true, "lines", List.of(line(s.item("Lamp", 9), 7, "price", 100, "taxGroupId", books.tax("VAT 15%")))));
        p.act(ORDER, order, "place").ok();
        p.act(RECEIPT, receipt(p), "receive").ok();
        assertThat(s.value()).isEqualByComparingTo("608.70");
        p.act(ORDER, order, "bill").ok();
        var bill = p.bill();
        p.edit(BILL, bill, Map.of("reference", "S-1"), Map.of()).ok();
        p.act(BILL, bill, "post").ok();
        assertThat(waiting(books)).isEqualByComparingTo("0");
        books.check();
    }

    @Test
    void sendingGoodsBackExpectsACredit() {
        var owner = signUp("Back");
        var books = new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        var item = s.item("Bag", 9);
        var order = p.order(line(item, 10, "price", 10));
        p.act(RECEIPT, receipt(p), "receive").ok();
        p.act(ORDER, order, "bill").ok();
        var bill = p.bill();
        p.edit(BILL, bill, Map.of("reference", "S-1"), Map.of()).ok();
        p.act(BILL, bill, "post").ok();
        String paymentType = "accounting.supplier_payment";
        var payment = Fill.add(owner, paymentType, Map.of("contactId", p.supplier, "accountId", books.account("1010"), "amount", 85,
                "lines", List.of(Map.of("documentId", bill, "amount", 85))));
        p.act(paymentType, payment, "post").ok();
        p.act(ORDER, order, "return").ok();
        var back = p.find("inventory.delivery", "state", "READY").size() == 1 ? p.find("inventory.delivery", "state", "READY") : p.find("inventory.delivery", "state", "WAITING");
        var id = back.get(0).get("id").asString();
        p.edit("inventory.delivery", id, Map.of("closeRest", true), Map.of(0, Map.of("picked", 4))).ok();
        p.act("inventory.delivery", id, "deliver").ok();
        same(orderLine(p, order).get("returned"), 4);
        var credit = p.bill();
        assertThat(p.text(BILL, credit, "kind")).isEqualTo("CREDIT");
        same(p.get(BILL, credit).get("values").get("total"), 40);
        var expected = "/api/morning/focus?keys=purchasing.awaiting_credit";
        var unused = "/api/morning/focus?keys=purchasing.unused_credit";
        assertThat(owner.get(expected).ok().body().toString()).contains(order);
        p.edit(BILL, credit, Map.of("reference", "C-1"), Map.of(0, Map.of("quantity", 2))).ok();
        p.act(BILL, credit, "post").ok();
        assertThat(owner.get(expected).ok().body().toString()).contains(order);
        assertThat(owner.get(unused).ok().body().toString()).contains(credit, "5 ");
        p.act(BILL, bill, "credit").ok();
        var remainder = p.bill();
        p.edit(BILL, remainder, Map.of("reference", "C-2"), Map.of(0, Map.of("quantity", 2))).ok();
        p.act(BILL, remainder, "post").ok();
        assertThat(owner.get(expected).ok().body().get(0).get("count").asInt()).isZero();

        var next = books.post(BILL, Map.of("contactId", p.supplier, "reference", "S-2", "lines", List.of(Map.of("description", "New goods", "price", 25))));
        var owed = owner.get("/api/accounting/open/" + BILL + "/" + next).ok().body().get("item").get("id").asString();
        var paid = owner.get("/api/accounting/open/" + BILL + "/" + credit).ok().body().get("item").get("id").asString();
        owner.post("/api/accounting/settle", Map.of("owed", owed, "paid", paid, "amount", 2)).ok();
        assertThat(owner.get(unused).ok().body().toString()).contains(credit, "3 ");
        owner.post("/api/accounting/settle", Map.of("owed", owed, "paid", paid, "amount", 3)).ok();
        var paidRemainder = owner.get("/api/accounting/open/" + BILL + "/" + remainder).ok().body().get("item").get("id").asString();
        owner.post("/api/accounting/settle", Map.of("owed", owed, "paid", paidRemainder, "amount", 20)).ok();
        assertThat(owner.get(unused).ok().body().get(0).get("count").asInt()).isZero();
        assertThat(waiting(books)).isEqualByComparingTo("0");
        same(s.stock(item).get("level").get("onHand"), 6);
        assertThat(s.value()).isEqualByComparingTo("60");
        books.check();
    }

    @Test
    void moreThanOrderedIsRefusedUnlessTheLimitAllowsIt() {
        var owner = signUp("Over");
        new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        var item = s.item("Nail", 1);
        var order = p.order(line(item, 100, "price", 1));
        var receipt = receipt(p);
        p.edit(RECEIPT, receipt, Map.of(), Map.of(0, Map.of("received", 105))).ok();
        assertThat(message(p.act(RECEIPT, receipt, "receive"))).contains("more than the 100");
        same(s.stock(item).get("level").get("onHand"), 0);
        owner.put("/api/purchasing/settings", Map.of("over", 5, "under", 10, "price", 0)).ok();
        p.act(RECEIPT, receipt, "receive").ok();
        same(orderLine(p, order).get("received"), 105);
        // Inside the lower limit nothing more is expected.
        var second = p.order(line(item, 100, "price", 1));
        receipt = receipt(p);
        p.edit(RECEIPT, receipt, Map.of(), Map.of(0, Map.of("received", 92))).ok();
        p.act(RECEIPT, receipt, "receive").ok();
        assertThat(p.find(RECEIPT, "state", "WAITING").size()).isZero();
        assertThat(p.text(ORDER, second, "state")).isEqualTo("ORDERED");
    }

    @Test
    void twoBillsAtOnceNeverPayForTheSameGoodsTwice() throws Exception {
        var owner = signUp("Twice");
        new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        var order = p.order(line(s.item("Lamp", 9), 10, "price", 10));
        p.act(RECEIPT, receipt(p), "receive").ok();
        p.act(ORDER, order, "bill").ok();
        var first = p.bill();
        // A smaller first draft leaves room for a second one, and then both grow to everything.
        p.edit(BILL, first, Map.of("reference", "S-1"), Map.of(0, Map.of("quantity", 4))).ok();
        p.act(ORDER, order, "bill").ok();
        var second = p.find(BILL, "state", "DRAFT").valueStream().map(r -> r.get("id").asString()).filter(id -> !id.equals(first)).findFirst().orElseThrow();
        p.edit(BILL, first, Map.of(), Map.of(0, Map.of("quantity", 10))).ok();
        p.edit(BILL, second, Map.of("reference", "S-2"), Map.of(0, Map.of("quantity", 10))).ok();
        try (var people = Executors.newFixedThreadPool(2)) {
            var done = people.invokeAll(List.<Callable<Answer>>of(() -> p.act(BILL, first, "post"), () -> p.act(BILL, second, "post")));
            assertThat(List.of(done.get(0).get().status(), done.get(1).get().status())).containsExactlyInAnyOrder(200, 422);
        }
        same(orderLine(p, order).get("billed"), 10);
    }

    @Test
    void anApprovedOrderCannotGainValueWithoutNewApproval() {
        var owner = signUp("Approve");
        new Books(owner);
        var boss = addMember(owner, "Manager");
        Fill.add(owner, "organisation.approval_rule", Map.of("name", "Large", "appliesTo", ORDER, "approverId", boss.me().get("userId").asString(), "aboveAmount", 500));
        var p = new PurchasingDesk(owner);
        assertThat(p.text(ORDER, p.order(Map.of("description", "Small", "price", 400)), "state")).isEqualTo("ORDERED");
        var order = p.order(Map.of("description", "Big", "price", 900));
        assertThat(p.text(ORDER, order, "state")).isEqualTo("WAITING");
        p.edit(ORDER, order, Map.of(), Map.of(0, Map.of("price", 5))).is(422);
        var asked = boss.get("/api/my-approvals").ok().body();
        assertThat(asked.size()).isEqualTo(1);
        boss.post("/api/approvals/" + asked.get(0).get("id").asString(), Map.of("approve", true)).ok();
        assertThat(p.text(ORDER, order, "state")).isEqualTo("ORDERED");
        // Less is fine, more is asked again.
        p.act(ORDER, order, "change").ok();
        p.edit(ORDER, order, Map.of(), Map.of(0, Map.of("price", 800))).ok();
        p.act(ORDER, order, "place").ok();
        assertThat(p.text(ORDER, order, "state")).isEqualTo("ORDERED");
        p.act(ORDER, order, "change").ok();
        p.edit(ORDER, order, Map.of(), Map.of(0, Map.of("price", 1000))).ok();
        p.act(ORDER, order, "place").ok();
        assertThat(p.text(ORDER, order, "state")).isEqualTo("WAITING");
        boss.post("/api/approvals/" + boss.get("/api/my-approvals").ok().body().get(0).get("id").asString(), Map.of("approve", false)).is(422);
        boss.post("/api/approvals/" + boss.get("/api/my-approvals").ok().body().get(0).get("id").asString(), Map.of("approve", false, "note", "Too much")).ok();
        assertThat(p.text(ORDER, order, "state")).isEqualTo("DRAFT");
        assertThat(owner.get("/api/records/" + ORDER + "/" + order + "/more").ok().body().get("versions").size()).isEqualTo(2);
    }

    private static String asked(Browser person) { return person.get("/api/my-approvals").ok().body().valueStream().map(a -> a.get("id").asString()).findFirst().orElse(null); }

    @Test
    void approvalGoesStepByStepThroughRolesStandInsAndLateApprovers() {
        var owner = signUp("Steps");
        new Books(owner);
        var boss = addMember(owner, "Manager");
        var keeper = addMember(owner, "Staff");
        var helper = addMember(owner, "Staff");
        var rules = "organisation.approval_rule";
        Fill.add(owner, rules, Map.of("name", "First", "appliesTo", ORDER, "roleId", owner.roleId("Manager"), "step", 1));
        Fill.add(owner, rules, Map.of("name", "Second", "appliesTo", ORDER, "approverId", keeper.me().get("userId").asString(), "step", 2, "days", 3, "lateApproverId", boss.me().get("userId").asString()));
        owner.post("/api/records/" + rules, Map.of("name", "Nobody", "appliesTo", ORDER)).is(422);
        var p = new PurchasingDesk(owner);
        var order = p.order(Map.of("description", "Big", "price", 900));
        assertThat(asked(keeper)).isNull();
        boss.post("/api/approvals/" + asked(boss), Map.of("approve", true)).ok();
        assertThat(p.text(ORDER, order, "state")).isEqualTo("WAITING");
        assertThat(asked(boss)).isNull();
        // The second approver is away, so the stand-in is asked too.
        assertThat(asked(helper)).isNull();
        var today = java.time.LocalDate.now();
        keeper.put("/api/my-stand-in", Map.of("personId", helper.me().get("userId").asString(), "from", today.minusDays(1).toString(), "until", today.plusDays(1).toString())).ok();
        var question = asked(helper);
        assertThat(question).isEqualTo(asked(keeper));
        // After three days the first one may decide as well.
        everything().sql("UPDATE platform.approval SET asked_at = asked_at - interval '4 days' WHERE id = ?::uuid").param(question).update();
        owner.daily();
        assertThat(asked(boss)).isEqualTo(question);
        helper.post("/api/approvals/" + question, Map.of("approve", true)).ok();
        assertThat(p.text(ORDER, order, "state")).isEqualTo("ORDERED");
    }

    @Test
    void nobodyApprovesTheirOwnRequestUnlessTheRuleAllowsIt() {
        var owner = signUp("Own");
        new Books(owner);
        var me = owner.me().get("userId").asString();
        var rule = Fill.add(owner, "organisation.approval_rule", Map.of("name", "Me", "appliesTo", "purchasing.request", "approverId", me));
        var p = new PurchasingDesk(owner);
        Map<String, Object> values = Map.of("reason", "New pens", "lines", List.of(Map.of("description", "Pens", "price", 5, "supplierId", p.supplier)));
        var request = Fill.add(owner, "purchasing.request", values);
        p.act("purchasing.request", request, "ask").ok();
        assertThat(p.text("purchasing.request", request, "state")).isEqualTo("WAITING");
        owner.post("/api/approvals/" + owner.get("/api/my-approvals").ok().body().get(0).get("id").asString(), Map.of("approve", true)).is(403);
        owner.put("/api/records/organisation.approval_rule/" + rule, Map.of("version", p.get("organisation.approval_rule", rule).get("version").asInt(), "values", Map.of("ownOk", true))).ok();
        var second = Fill.add(owner, "purchasing.request", values);
        p.act("purchasing.request", second, "ask").ok();
        assertThat(p.text("purchasing.request", second, "state")).isEqualTo("APPROVED");
        p.act("purchasing.request", second, "order").ok();
        assertThat(p.find(ORDER, "requestId", second).size()).isEqualTo(1);
    }

    @Test
    void quotesAreComparedAndTheChosenOneBecomesTheOrder() {
        var owner = signUp("Quotes");
        new Books(owner);
        var a = new PurchasingDesk(owner);
        var b = new PurchasingDesk(owner);
        var ask = Fill.add(owner, "purchasing.quote_request", Map.of("lines", List.of(Map.of("description", "Paint", "quantity", 10), Map.of("description", "Brush", "quantity", 2)), "suppliers", List.of(Map.of("contactId", a.supplier), Map.of("contactId", b.supplier))));
        a.act("purchasing.quote_request", ask, "send").ok();
        var quotes = a.find("purchasing.supplier_quote", "quoteRequestId", ask);
        assertThat(quotes.size()).isEqualTo(2);
        var ids = quotes.valueStream().collect(java.util.stream.Collectors.toMap(q -> q.get("values").get("contactId").asString(), q -> q.get("id").asString()));
        a.act("purchasing.supplier_quote", ids.get(a.supplier), "choose").is(409);
        a.edit("purchasing.supplier_quote", ids.get(a.supplier), Map.of("days", 3), Map.of(0, Map.of("price", 9), 1, Map.of("price", 4))).ok();
        a.edit("purchasing.supplier_quote", ids.get(b.supplier), Map.of(), Map.of(0, Map.of("price", 8))).ok();
        var table = owner.get("/api/purchasing/compare/" + ask).ok().body();
        for (var s : table.get("suppliers")) {
            boolean first = s.get("quote").asString().equals(ids.get(a.supplier));
            assertThat(s.get("complete").asBoolean()).isEqualTo(first);
            assertThat(s.get("best").asBoolean()).isEqualTo(first);
            same(s.get("net"), first ? 98 : 80);
        }
        a.act("purchasing.supplier_quote", ids.get(a.supplier), "choose").ok();
        assertThat(a.text("purchasing.supplier_quote", ids.get(b.supplier), "state")).isEqualTo("NOT_CHOSEN");
        same(a.find(ORDER, "contactId", a.supplier).get(0).get("values").get("total"), 98);
        a.act("purchasing.supplier_quote", ids.get(b.supplier), "choose").is(409);
    }

    @Test
    void supplierPricesFollowTheDayAndTheQuantity() {
        var owner = signUp("Levels");
        new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        var item = s.item("Cup", 7);
        for (var price : List.<Map<String, Object>>of(Map.of("price", 5), Map.of("price", 4, "minQuantity", 100), Map.of("price", 3, "startsOn", "2099-01-01"), Map.of("price", 2, "startsOn", "2020-01-01", "endsOn", "2020-02-01"))) {
            var values = new java.util.HashMap<String, Object>(Map.of("contactId", p.supplier, "itemId", item));
            values.putAll(price);
            Fill.add(owner, "purchasing.supplier_price", values);
        }
        same(orderLine(p, p.draft(line(item, 99))).get("price"), 5);
        same(orderLine(p, p.draft(line(item, 100))).get("price"), 4);
        same(orderLine(new PurchasingDesk(owner), new PurchasingDesk(owner).draft(line(item, 100))).get("price"), 7);
    }

    @Test
    void theAskerConfirmsTheWorkAndOnlyThenItIsBilled() {
        var owner = signUp("Work");
        new Books(owner);
        var asker = addMember(owner, "Manager");
        var p = new PurchasingDesk(owner);
        var request = Fill.add(asker, "purchasing.request", Map.of("reason", "Roof", "lines", List.of(Map.of("description", "Fix the roof", "quantity", 10, "price", 30, "supplierId", p.supplier))));
        asker.post("/api/records/purchasing.request/" + request + "/actions/ask").ok();
        p.act("purchasing.request", request, "order").ok();
        var order = p.find(ORDER, "requestId", request).get(0).get("id").asString();
        p.act(ORDER, order, "place").ok();
        p.act(ORDER, order, "bill").is(409);
        p.act(ORDER, order, "work").ok();
        var work = p.find("purchasing.service_receipt", "orderId", order).get(0);
        assertThat(work.get("values").get("confirmById").asString()).isEqualTo(asker.me().get("userId").asString());
        owner.post("/api/roles", Map.of("name", "Buyer", "permissions", Map.of("purchasing.service_receipt.view", "ALL", "purchasing.service_receipt.edit", "ALL"))).ok();
        var other = addMember(owner, "Buyer");
        other.post("/api/records/purchasing.service_receipt/" + work.get("id").asString() + "/actions/confirm").is(403);
        var asked = new PurchasingDesk(asker, p.supplier);
        asked.edit("purchasing.service_receipt", work.get("id").asString(), Map.of(), Map.of(0, Map.of("quantity", 6))).ok();
        asked.act("purchasing.service_receipt", work.get("id").asString(), "confirm").ok();
        p.act(ORDER, order, "bill").ok();
        same(p.get(BILL, p.bill()).get("values").get("total"), 180);
    }

    @Test
    void whatRunsLowBecomesOrdersAndCancellingFreesEverything() {
        var owner = signUp("Low");
        new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        var item = s.item("Tea", 7);
        Fill.add(owner, "inventory.reorder_rule", Map.of("itemId", item, "warehouseId", s.main, "atLeast", 5, "fillTo", 50, "supplierId", p.supplier));
        var low = owner.get("/api/purchasing/low").ok().body();
        same(low.get(0).get("amount"), 50);
        assertThat(owner.post("/api/purchasing/low", Map.of("rows", List.of(Map.of("item", item, "warehouse", s.main, "supplier", p.supplier, "amount", 50)))).ok().body().get("orders").asInt()).isEqualTo(1);
        var order = p.find(ORDER, "state", "DRAFT").get(0).get("id").asString();
        p.act(ORDER, order, "place").ok();
        assertThat(owner.get("/api/purchasing/low").ok().body().size()).isZero();
        p.act(ORDER, order, "cancel").ok();
        same(s.stock(item).get("level").get("incoming"), 0);
        assertThat(p.text(ORDER, order, "state")).isEqualTo("CANCELLED");
    }

    @Test
    void eachMorningDraftsAreMadeOnceForWhatRunsLow() {
        var owner = signUp("Morning");
        new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        Fill.add(owner, "inventory.reorder_rule", Map.of("itemId", s.item("Tea", 7), "warehouseId", s.main, "atLeast", 5, "fillTo", 50, "supplierId", p.supplier));
        Fill.add(owner, "inventory.reorder_rule", Map.of("itemId", s.item("Milk", 7), "warehouseId", s.main, "atLeast", 5, "fillTo", 20, "supplierId", p.supplier));
        owner.daily();
        assertThat(p.find(ORDER, "state", "DRAFT").size()).isZero();
        var me = owner.me().get("userId").asString();
        owner.put("/api/purchasing/settings", Map.of("over", 0, "under", 0, "price", 0, "morningOrdersFor", me)).ok();
        owner.daily();
        owner.daily();
        var made = p.find(ORDER, "state", "DRAFT");
        assertThat(made.size()).isEqualTo(1);
        assertThat(p.get(ORDER, made.get(0).get("id").asString()).get("values").get("lines").size()).isEqualTo(2);
        assertThat(owner.get("/api/notifications").ok().body().toString()).contains("runs low");
    }

    @Test
    void anOrderUsesUpItsBudgetBeforeTheBillComes() {
        var owner = signUp("Budget");
        var books = new Books(owner);
        var p = new PurchasingDesk(owner);
        owner.put("/api/purchasing/settings", Map.of("over", 0, "under", 0, "price", 0, "budgetCheck", true)).ok();
        var today = com.modulyard.platform.Today.in(java.time.ZoneId.of("Asia/Dhaka"));
        var budget = Fill.add(owner, "accounting.budget", Map.of("name", "Buying", "startsOn", today.minusDays(20).toString(), "endsOn", today.plusDays(20).toString(), "lines", List.of(Map.of("accountId", books.account("5000"), "amount", 100))));
        owner.post("/api/roles", Map.of("name", "Buyer", "permissions", Map.of("purchasing.order.view", "ALL", "purchasing.order.create", "ALL", "purchasing.order.edit", "ALL", "purchasing.order.place", "ALL", "contacts.contact.view", "ALL"))).ok();
        var buyer = new PurchasingDesk(addMember(owner, "Buyer"), p.supplier);
        p.order(Map.of("description", "Cleaning", "quantity", 1, "price", 80));
        assertThat(books.report("budget", "budget=" + budget + "&on=" + today).toString()).contains("Ordered, not billed yet").contains("80");
        var draft = buyer.draft(Map.of("description", "Windows", "quantity", 1, "price", 50));
        assertThat(buyer.act(ORDER, draft, "place").is(409).body().toString()).contains("30.00 more than Buying has for");
        assertThat(buyer.text(ORDER, draft, "state")).isEqualTo("DRAFT");
        buyer.order(Map.of("description", "Small", "quantity", 1, "price", 20));
        // The owner may go over it, and that is written down.
        var over = p.order(Map.of("description", "More cleaning", "quantity", 1, "price", 50));
        assertThat(owner.get("/api/records/purchasing.order/" + over + "/history").ok().body().toString()).contains("went over the budget: ").contains("50.00 more than Buying has for");
    }

    @Test
    void ordersThatLookOddAreShown() {
        var owner = signUp("Odd orders");
        new Books(owner);
        var s = new Stockroom(owner);
        var p = new PurchasingDesk(owner);
        addMember(owner, "Staff");
        var me = owner.me().get("userId").asString();
        Fill.add(owner, "organisation.approval_rule", Map.of("name", "Large", "appliesTo", ORDER, "aboveAmount", 1000, "approverId", me));
        var item = s.item("Chair", 9);
        p.order(line(item, 1, "price", 600));
        var second = p.order(line(item, 1, "price", 900));
        var seen = owner.get("/api/morning").ok().body().toString();
        assertThat(seen).contains("2 orders, together 1500").contains("50% more").contains("purchasing.new_supplier").contains(second);
    }

    @Test
    void everyReportAddsUp() {
        var owner = signUp("Reports");
        new Books(owner);
        var p = new PurchasingDesk(owner);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Visit", "symbol", "v", "decimals", 0));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Cleaning", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "cost", 10));
        p.order(line(item, 2, "price", 10));
        var order = p.order(line(item, 3, "price", 12));
        p.act(ORDER, order, "work").ok();
        p.act("purchasing.service_receipt", p.find("purchasing.service_receipt", "orderId", order).get(0).get("id").asString(), "confirm").ok();
        p.act(ORDER, order, "bill").ok();
        p.edit(BILL, p.bill(), Map.of("reference", "1"), Map.of()).ok();
        p.act(BILL, p.bill(), "post").ok();
        for (var by : List.of("SUPPLIER", "ITEM", "CATEGORY", "MONTH")) {
            var rows = owner.get("/api/reports/purchasing.spend?from=2020-01-01&to=2099-12-31&by=" + by).ok().body().get("result").get("rows");
            same(rows.get(rows.size() - 1).get("values").get(2), 36);
        }
        var open = owner.get("/api/reports/purchasing.open_orders").ok().body().get("result").get("rows");
        same(open.get(open.size() - 1).get("values").get(7), 20);
        var changes = owner.get("/api/reports/purchasing.price_changes?from=2020-01-01&to=2099-12-31").ok().body().get("result").get("rows");
        same(changes.get(0).get("values").get(6), 20);
        owner.get("/api/reports/purchasing.late?from=2020-01-01&to=2099-12-31").ok();
    }

    @Test
    void suppliersAreScoredAndTheCheaperOneIsShown() {
        var owner = signUp("Which supplier");
        new Books(owner);
        var s = new Stockroom(owner);
        var dear = new PurchasingDesk(owner);
        var cheap = new PurchasingDesk(owner);
        var item = s.item("Lamp", 9);
        var today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(2).toString();
        var order = Fill.add(owner, ORDER, Map.of("contactId", dear.supplier, "expectedOn", today, "lines", List.of(line(item, 10, "price", 5))));
        dear.act(ORDER, order, "place").ok();
        dear.act(RECEIPT, receipt(dear), "receive").ok();
        // The forecast knows that this item came on the day it was ordered.
        s.act("inventory.delivery", s.delivery(line(item, 1)), "deliver").ok();
        same(s.report("forecast", "lead=14").get("rows").get(0).get("values").get(7), 0);
        dear.order(line(item, 10, "price", 6));
        cheap.order(line(item, 10, "price", 4));

        var range = "?from=2020-01-01&to=2099-12-31";
        JsonNode mine = null;
        for (var row : owner.get("/api/reports/purchasing.supplier_score" + range).ok().body().get("result").get("rows")) if (row.get("link").asString().endsWith(dear.supplier)) mine = row.get("values");
        // In time and nothing sent back, but dearer than before: (100 + 100 + 0) / 3.
        same(mine.get(1), 2);
        same(mine.get(2), 100);
        same(mine.get(3), 100);
        same(mine.get(4), 0);
        same(mine.get(5), 67);
        var savings = owner.get("/api/reports/purchasing.savings" + range).ok().body().get("result").get("rows");
        var row = savings.get(0).get("values");
        same(row.get(2), 5.5);
        same(row.get(4), 4);
        same(row.get(5), 20);
        same(row.get(6), 30);
        same(savings.get(savings.size() - 1).get("values").get(6), 30);
    }

    @Test
    void anAgreementOrdersItsPartsInTimeAndCountsWhatIsLeft() {
        var owner = signUp("Agreement");
        var p = new PurchasingDesk(owner);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Hour " + System.nanoTime(), "symbol", "h", "decimals", 0));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Cleaning", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit));
        var other = Fill.add(owner, "catalogue.item", Map.of("name", "Painting", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit));
        var today = java.time.LocalDate.now();
        var type = "purchasing.agreement";
        var lines = List.of(Map.of("itemId", item, "quantity", 100, "price", 7));
        owner.post("/api/records/" + type, Map.of("name", "Bad", "contactId", p.supplier, "endsOn", today.plusDays(90), "lines", lines, "releases", List.of(Map.of("date", today, "itemId", other, "quantity", 1)))).is(422);
        var id = Fill.add(owner, type, Map.of("name", "Year", "contactId", p.supplier, "endsOn", today.plusDays(90), "lines", lines,
                "releases", List.of(Map.of("date", today.plusDays(3), "itemId", item, "quantity", 10), Map.of("date", today.plusDays(60), "itemId", item, "quantity", 20))));
        owner.daily();
        assertThat(p.find(PurchasingDesk.ORDER, "agreementId", id)).isEmpty();
        p.act(type, id, "start").ok();
        owner.daily();
        owner.daily();
        var orders = p.find(PurchasingDesk.ORDER, "agreementId", id);
        assertThat(orders).hasSize(1);
        var order = p.get(PurchasingDesk.ORDER, orders.get(0).get("id").asString()).get("values");
        assertThat(order.get("expectedOn").asString()).isEqualTo(today.plusDays(3).toString());
        assertThat(Books.number(order.get("lines").get(0).get("price"))).isEqualByComparingTo("7");
        // The part that was ordered cannot be moved or taken out.
        var values = p.get(type, id).get("values");
        owner.put("/api/records/" + type + "/" + id, Map.of("version", p.get(type, id).get("version").asInt(), "values", Map.of("releases", List.of()))).is(422);
        assertThat(values.get("releases").get(0).get("orderId").asString()).isEqualTo(orders.get(0).get("id").asString());
        p.act(type, id, "order").ok();
        p.act(type, id, "order").is(409);
        var row = owner.get("/api/reports/purchasing.agreements").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(Books.number(row.get(5))).isEqualByComparingTo("100");
        assertThat(Books.number(row.get(6))).isZero();
    }

    @Test
    void aNeededPaperOfASupplierStopsOrdersUntilItIsAccepted() {
        var owner = signUp("Papers");
        var books = new Books(owner);
        var p = new PurchasingDesk(owner);
        var today = java.time.LocalDate.now();
        var email = newEmail();
        var who = owner.get("/api/records/contacts.contact/" + p.supplier).ok().body().get("record");
        owner.put("/api/records/contacts.contact/" + p.supplier, Map.of("version", who.get("version").asInt(), "values", Map.of("email", email))).ok();
        var paper = Fill.add(owner, "purchasing.supplier_paper", Map.of("name", "Fire insurance", "contactId", p.supplier, "kind", "INSURANCE", "needed", true, "expiresOn", today.plusDays(20)));
        var order = Fill.add(owner, PurchasingDesk.ORDER, Map.of("contactId", p.supplier, "lines", List.of(Map.of("description", "Paint", "quantity", 1, "price", 10))));
        assertThat(p.act(PurchasingDesk.ORDER, order, "place").is(409).body().toString()).contains("Fire insurance");
        p.act("purchasing.supplier_paper", paper, "accept").ok();
        p.act(PurchasingDesk.ORDER, order, "place").ok();
        java.util.function.IntSupplier asked = () -> everything().sql("SELECT count(*) FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? AND payload->>'subject' LIKE 'Please send us a new paper%'").param(email).query(Integer.class).single();
        owner.daily();
        owner.daily();
        assertThat(asked.getAsInt()).isEqualTo(1);
        // Another end date is another paper, so somebody looks at it again.
        owner.put("/api/records/purchasing.supplier_paper/" + paper, Map.of("version", owner.get("/api/records/purchasing.supplier_paper/" + paper).ok().body().get("record").get("version").asInt(), "values", Map.of("expiresOn", today.plusDays(400)))).ok();
        assertThat(p.text("purchasing.supplier_paper", paper, "state")).isEqualTo("WAITING");
        assertThat(books).isNotNull();
    }

    @Test
    void aCompanyAsksToBecomeASupplierAndSomebodyDecides() {
        var owner = signUp("Sign-up");
        new Books(owner);
        var company = owner.me().get("companyId").asString();
        var path = "/api/open/suppliers/" + company;
        var outside = new Browser();
        assertThat(outside.get(path).status()).isEqualTo(404);
        owner.put("/api/purchasing/sign-up", Map.of("active", true, "intro", "Hello", "tellId", owner.me().get("userId").asString(), "papers", List.of("TAX", "BANK"))).ok();
        assertThat(owner.put("/api/purchasing/sign-up", Map.of("active", true, "papers", List.of("WRONG"))).status()).isEqualTo(422);
        assertThat(outside.get(path).ok().body().get("papers").size()).isEqualTo(2);

        assertThat(outside.post(path, Map.of("name", "Paper mill")).status()).isEqualTo(422);
        assertThat(outside.post(path, Map.of("name", "Paper mill", "person", "Ada", "email", "a@b.test\nBcc: x@y.test", "offers", "Paper")).status()).isEqualTo(422);
        var email = newEmail();
        var wish = Map.of("name", "Paper mill", "person", "Ada", "email", email, "offers", "Paper", "address", "Road 1", "city", "Feni", "website", "https://example.test");
        outside.post(path, wish).ok();
        outside.post(path, wish).ok();
        var list = owner.post("/api/records/purchasing.application/find", Map.of()).ok().body().get("rows");
        assertThat(list.size()).as("sent twice counts once").isEqualTo(1);
        var id = list.get(0).get("id").asString();

        var buyer = addMember(owner, "Staff");
        assertThat(buyer.post("/api/records/purchasing.application/" + id + "/actions/accept").status()).isIn(403, 404);
        owner.post("/api/records/purchasing.application/" + id + "/actions/accept").ok();
        assertThat(owner.post("/api/records/purchasing.application/" + id + "/actions/refuse").status()).isEqualTo(409);
        var contact = owner.get("/api/records/purchasing.application/" + id).ok().body().get("record").get("values").get("contactId").asString();
        var values = owner.get("/api/records/contacts.contact/" + contact).ok().body().get("record").get("values");
        assertThat(values.get("supplier").asBoolean()).isTrue();
        assertThat(values.get("addresses").get(0).get("city").asString()).isEqualTo("Feni");
        assertThat(everything().sql("SELECT count(*) FROM purchasing.supplier_paper WHERE contact_id = ?::uuid AND needed AND state = 'WAITING'").param(contact).query(Integer.class).single()).isEqualTo(2);

        // The same company again is shown as known, and a refusal leaves the contact as it was.
        outside.post(path, wish).ok();
        var again = everything().sql("SELECT id::text FROM purchasing.application WHERE company_id = ?::uuid AND state = 'NEW' AND contact_id = ?::uuid").params(company, contact).query(String.class).single();
        owner.post("/api/records/purchasing.application/" + again + "/actions/refuse").ok();
        assertThat(everything().sql("SELECT count(*) FROM contacts.contact WHERE company_id = ?::uuid AND kind = 'ORGANISATION' AND name = 'Paper mill'").param(company).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void aSuppliersListIsComparedBeforeItIsKept() {
        var owner = signUp("Supplier lists");
        var piece = Fill.add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        java.util.function.BiFunction<String, String, String> item = (name, code) -> Fill.add(owner, "catalogue.item", Map.of("name", name, "code", code, "kind", "GOODS", "state", "ACTIVE", "unitId", piece));
        String bolt = item.apply("Bolt", "B-1"), nut = item.apply("Nut", "N-1"), old = item.apply("Washer", "W-1");
        String ali = Fill.add(owner, "contacts.contact", Map.of("name", "Ali", "kind", "PERSON", "supplier", true)), bea = Fill.add(owner, "contacts.contact", Map.of("name", "Bea", "kind", "PERSON", "supplier", true));
        Fill.add(owner, "purchasing.supplier_price", Map.of("contactId", ali, "itemId", bolt, "price", 10, "code", "X77", "startsOn", "2020-01-01"));
        Fill.add(owner, "purchasing.supplier_price", Map.of("contactId", ali, "itemId", old, "price", 3, "startsOn", "2020-01-01"));
        Fill.add(owner, "purchasing.supplier_price", Map.of("contactId", bea, "itemId", bolt, "price", 11, "startsOn", "2020-01-01"));
        var found = owner.post("/api/purchasing/supplier-list/compare", Map.of("contactId", ali, "rows", List.of(Map.of("code", "x77", "price", "Tk 1,012.50"), Map.of("code", "N-1", "price", "2,5"), Map.of("code", "nobody", "price", "1"), Map.of("code", "N-1", "price", "9")))).ok().body();
        var rows = found.get("rows");
        assertThat(rows.get(0).get("item").asString()).isEqualTo(bolt);
        assertThat(rows.get(0).get("price").asString()).isEqualTo("1012.50");
        assertThat(rows.get(0).get("was").asString()).isEqualTo("10");
        assertThat(rows.get(0).get("otherName").asString()).isEqualTo("Bea");
        assertThat(rows.get(1).get("price").asString()).isEqualTo("2.5");
        assertThat(rows.get(2).get("item").isNull()).isTrue();
        assertThat(rows.get(3).get("problem").asString()).contains("twice");
        assertThat(found.get("missing").valueStream().map(m -> m.get("name").asString())).containsExactly("Washer");

        var done = owner.post("/api/purchasing/supplier-list", Map.of("contactId", ali, "gone", List.of(old), "rows", List.of(Map.of("item", bolt, "unit", piece, "price", "12", "code", "X77"), Map.of("item", nut, "unit", piece, "price", "2.5")))).ok().body();
        assertThat(done.get("changed").asInt()).isEqualTo(2);
        assertThat(done.get("ended").asInt()).isEqualTo(1);
        var offers = owner.get("/api/purchasing/items/" + bolt + "/prices").ok().body();
        assertThat(offers.valueStream().map(o -> o.get("supplier").asString() + " " + o.get("price").asString() + " " + o.get("best").asBoolean())).containsExactly("Bea 11 true", "Ali 12 false");
        assertThat(owner.get("/api/purchasing/items/" + old + "/prices").ok().body()).isEmpty();
        addMember(owner, "Staff").post("/api/purchasing/supplier-list", Map.of("contactId", ali)).is(403);
    }
}
