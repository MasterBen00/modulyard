package com.modulyard;

import static com.modulyard.PosDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class PosTest extends IntegrationTest {

    private static void same(JsonNode actual, Object expected) { assertThat(Books.number(actual)).isEqualByComparingTo(expected.toString()); }

    private static BigDecimal balance(Books books, String account) {
        var report = books.report("trial_balance", "on=2099-12-31");
        return report.toString().contains(account) ? books.figure(report, account, 1).subtract(books.figure(report, account, 2)) : BigDecimal.ZERO;
    }

    private Browser colleague(Browser owner, Map<String, String> permissions) {
        var role = "Role " + System.nanoTime();
        owner.post("/api/roles", Map.of("name", role, "permissions", permissions)).ok();
        return addMember(owner, role);
    }

    private record Shop(Browser owner, Books books, Stockroom stock, PosDesk till, String item) {}

    /** Twenty chairs that cost 60 and sell for 100. */
    @Autowired JobWorker worker;

    private Shop shop(String name) {
        var owner = signUp(name);
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var item = stock.add("catalogue.item", Map.of("name", "Chair", "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit, "cost", 60, "salesPrice", 100));
        stock.receive(Stockroom.line(item, 20, "cost", 60));
        return new Shop(owner, books, stock, new PosDesk(owner), item);
    }

    private static JsonNode level(Shop s) { return s.stock.stock(s.item).get("level").get("onHand"); }

    @Test
    void aShiftAddsUpInTheTillTheBooksAndTheStock() {
        var s = shop("Whole shift");
        var p = s.till.open(500);
        var tax = s.books.tax("VAT 15%");
        // 230 with 15% inside is 200 and 30.
        var first = p.send(p.sale(230, List.of(line(s.item, 2, 115, "taxGroupId", tax, "taxPercent", 15)), List.of(pay(p.card, 100), Map.of("methodId", p.cash, "amount", 130, "received", 150)))).ok().body();
        assertThat(first.get("number").asString()).isEqualTo("T1-1-0001");
        var receipt = p.receipt(first.get("id").asString());
        same(receipt.get("net"), 200);
        same(receipt.get("tax"), 30);
        same(receipt.get("payments").get(1).get("change"), 20);
        same(level(s), 18);
        var plain = p.sell(300, line(s.item, 3, 100));
        p.move(p.in, 50);
        p.move(p.out, 80);
        p.send(p.sale(-100, List.of(p.back(plain, 0, 1)), List.of(pay(p.cash, -100)), "approvalId", p.approval())).ok();
        same(level(s), 16);
        // 500 + 130 + 300 + 50 - 80 - 100
        same(p.sums().get("cash"), 800);
        p.close(795).ok();
        var shift = p.record(SHIFT, p.shift);
        same(shift.get("expected"), 800);
        same(shift.get("difference"), -5);
        assertThat(balance(s.books, "Cash in till 1")).isEqualByComparingTo("295");
        assertThat(balance(s.books, "Card payments on their way")).isEqualByComparingTo("100");
        assertThat(balance(s.books, "Cash differences")).isEqualByComparingTo("5");
        assertThat(s.stock.value()).isEqualByComparingTo("960");
        s.books.check();
        var margin = s.owner.get("/api/reports/pos.margin?from=2020-01-01&to=2099-12-31&by=ITEM").ok().body().get("result").get("rows").get(0).get("values");
        same(margin.get(1), 400);
        same(margin.get(2), 240);
        for (var by : List.of("DAY", "HOUR", "ITEM", "CATEGORY", "CASHIER", "TILL", "MONTH")) {
            var rows = s.owner.get("/api/reports/pos.sales?from=2020-01-01&to=2099-12-31&by=" + by).ok().body().get("result").get("rows");
            same(rows.get(rows.size() - 1).get("values").get(3), 400);
        }
        s.owner.get("/api/reports/pos.payments?from=2020-01-01&to=2099-12-31").ok();
        s.owner.get("/api/reports/pos.shifts?from=2020-01-01&to=2099-12-31").ok();
    }

    @Test
    void shiftSettlementUsesLiveTenderTotalsAndIndependentReview() {
        var s = shop("Shift settlement");
        var p = s.till.open(100);
        var cashier = colleague(s.owner, Map.of("pos.shift.view", "OWN"));
        var accountant = colleague(s.owner, Map.of("pos.shift.view", "ALL", "pos.shift.review", "ALL"));
        var queue = "/api/morning/focus?keys=pos.settlement";
        p.close(100).ok();
        assertThat(s.owner.get(queue).ok().body().get(0).get("findings").isEmpty()).isTrue();
        p.open(100);
        var path = "/api/pos/shifts/" + p.shift + "/settlement";
        p.send(p.sale(100, List.of(line(s.item, 1, 100)), List.of(pay(p.card, 100)))).ok();
        var late = p.sale(100, List.of(line(s.item, 1, 100)), List.of(pay(p.card, 100)), "offline", true);
        s.owner.post("/api/pos/shifts/" + p.shift + "/close", Map.of("device", p.device,
                "cashierId", p.cashier, "pin", "1973", "counted", 100, "counts", List.of(Map.of("methodId", p.card, "counted", 95)))).ok();
        var settlement = accountant.get(path).ok().body();
        same(settlement.get("amounts").get(1).get("difference"), -5);
        var revision = settlement.get("revision").asLong();
        var explanation = Map.of("revision", revision, "note", "A card settlement is short by five.");
        var review = Map.of("revision", revision, "note", "Checked the processor statement.");
        cashier.get(path).is(404);
        assertThat(cashier.get(queue).ok().body().get(0).get("findings").isEmpty()).isTrue();
        accountant.post(path + "/explain", explanation).is(403);
        assertThat(s.owner.get(queue).ok().body().toString()).contains("Needs explanation");
        var explained = s.owner.post(path + "/explain", explanation).ok().body();
        assertThat(s.owner.post(path + "/explain", explanation).ok().body()).isEqualTo(explained);
        s.owner.post(path + "/review", review).is(409);
        assertThat(accountant.get(queue).ok().body().toString()).contains("Awaiting review");
        var reviewed = accountant.post(path + "/review", review).ok().body();
        assertThat(accountant.post(path + "/review", review).ok().body()).isEqualTo(reviewed);
        assertThat(accountant.get(queue).ok().body().get(0).get("findings").isEmpty()).isTrue();
        assertThat(balance(s.books, "Cash differences")).isZero();
        p.send(late).ok();
        s.owner.post(path + "/explain", explanation).is(409);
        var updated = accountant.get(path).ok().body();
        assertThat(updated.get("explanation").isNull()).isTrue();
        same(updated.get("amounts").get(1).get("difference"), -105);
        same(p.record(SHIFT, p.shift).get("counts").valueStream().filter(c -> c.get("methodId").asString().equals(p.card)).findFirst().orElseThrow().get("expected"), 100);
        s.books.check();
    }

    /** After an hour without a connection the till sends everything, and some of it again because an answer got lost. */
    @Test
    void anHourOfOfflineSalesArrivesOnceAndCompletely() throws Exception {
        var s = shop("Hour");
        var p = s.till.open(50);
        var sales = new java.util.ArrayList<Callable<Answer>>();
        for (int i = 0; i < 15; i++) {
            var sale = p.sale(100, List.of(line(s.item, 1, 100)), List.of(pay(p.cash, 100)), "offline", true, "soldAt", java.time.OffsetDateTime.now().minusMinutes(60 - 4 * i));
            sales.add(() -> p.send(sale));
            sales.add(() -> p.send(sale));
        }
        java.util.Collections.shuffle(sales, new java.util.Random(9));
        try (var threads = Executors.newFixedThreadPool(6)) {
            for (var a : threads.invokeAll(sales)) a.get().ok();
        }
        same(p.sums().get("receipts"), 15);
        same(p.sums().get("cash"), 1550);
        same(level(s), 5);
        p.close(1550).ok();
        same(p.record(SHIFT, p.shift).get("difference"), 0);
        s.books.check();
    }

    /** The connection may break after the server saved a sale and before the till heard of it. */
    @Test
    void aSaleSentManyTimesAtOnceIsSavedOnce() throws Exception {
        var s = shop("Twice");
        var p = s.till.open(0);
        var sale = p.sale(200, List.of(line(s.item, 2, 100)), List.of(pay(p.cash, 200)), "offline", true);
        try (var threads = Executors.newFixedThreadPool(8)) {
            var answers = threads.invokeAll(java.util.Collections.nCopies(8, (Callable<Answer>) () -> p.send(sale)));
            for (var a : answers) assertThat(a.get().ok().body().get("number").asString()).isEqualTo("T1-1-0001");
        }
        same(p.sums().get("receipts"), 1);
        same(p.sums().get("cash"), 200);
        same(level(s), 18);
        // The same key with something else in it is a mistake, not the same sale.
        var other = new java.util.HashMap<>(sale);
        other.put("total", 100);
        p.send(other).is(409);
        // The same number with another key too.
        var again = new java.util.HashMap<>(sale);
        again.put("key", UUID.randomUUID().toString());
        p.send(again).is(409);
        s.books.check();
    }

    /** The server may stop after the sale is saved and before the goods are moved. */
    @Test
    void whatWasLeftUndoneIsDoneMinutesLater() {
        var s = shop("Power cut");
        var p = s.till.open(100);
        var sale = p.send(p.sale(2500, List.of(line(s.item, 25, 100)), List.of(pay(p.cash, 2500)), "offline", true)).ok().body().get("id").asString();
        assertThat(p.record(SALE, sale).get("goods").asString()).isEqualTo("WAITING");
        s.stock.receive(Stockroom.line(s.item, 10, "cost", 60));
        assertThat(everything().sql("UPDATE platform.job SET run_at = now() WHERE company_id = ? AND kind = 'long.pos-goods' AND status = 'waiting'").param(s.owner.companyId()).update()).isEqualTo(1);
        worker.runWaiting();
        assertThat(p.record(SALE, sale).get("goods").asString()).isEqualTo("DONE");
        same(level(s), 5);
        s.books.check();
    }

    @Test
    void theMorningTriesEverySaleOnItsOwn() {
        var s = shop("Next morning");
        var p = s.till.open(100);
        var table = s.stock.add("catalogue.item", Map.of("name", "Table", "kind", "GOODS", "state", "ACTIVE", "unitId", s.stock.unit, "cost", 60, "salesPrice", 100));
        var never = p.send(p.sale(100, List.of(line(table, 1, 100)), List.of(pay(p.cash, 100)), "offline", true)).ok().body().get("id").asString();
        var later = p.send(p.sale(2500, List.of(line(s.item, 25, 100)), List.of(pay(p.cash, 2500)), "offline", true)).ok().body().get("id").asString();
        assertThat(p.record(SALE, later).get("goods").asString()).isEqualTo("WAITING");
        s.stock.receive(Stockroom.line(s.item, 10, "cost", 60));
        s.owner.daily();
        worker.runWaiting();
        // The one that still has no goods must not undo the other.
        assertThat(p.record(SALE, later).get("goods").asString()).isEqualTo("DONE");
        assertThat(p.record(SALE, never).get("goods").asString()).isEqualTo("WAITING");
        same(level(s), 5);
        s.books.check();
    }

    @Test
    void tillsThatSellTheSameGoodsAtOnceNeverWaitInACircle() throws Exception {
        var s = shop("Saturday");
        var second = s.stock.add("catalogue.item", Map.of("name", "Table", "kind", "GOODS", "state", "ACTIVE", "unitId", s.stock.unit, "cost", 60, "salesPrice", 100));
        s.stock.receive(Stockroom.line(s.item, 100, "cost", 60));
        s.stock.receive(Stockroom.line(second, 100, "cost", 60));
        var p = s.till.open(100);
        var sales = new java.util.ArrayList<Map<String, Object>>();
        for (int i = 0; i < 40; i++) sales.add(p.sale(200, i % 2 == 0 ? List.of(line(s.item, 1, 100), line(second, 1, 100)) : List.of(line(second, 1, 100), line(s.item, 1, 100)), List.of(pay(p.cash, 200))));
        try (var people = Executors.newFixedThreadPool(6)) {
            for (var sold : people.invokeAll(sales.stream().map(x -> (Callable<IntegrationTest.Answer>) () -> p.send(x)).toList()))
                assertThat(p.record(SALE, sold.get().ok().body().get("id").asString()).get("goods").asString()).isEqualTo("DONE");
        }
        same(level(s), 80);
        s.books.check();
    }

    @Test
    void offlineSalesAreKeptWhateverHappenedMeanwhile() {
        var s = shop("Offline");
        var p = s.till.open(100);
        // 25 leave although the books know of 20, far below the price, without a manager, after the shift was closed and the settings changed.
        var big = p.sale(500, List.of(line(s.item, 25, 20, "listPrice", 100)), List.of(pay(p.cash, 500)), "offline", true);
        var archived = p.sale(100, List.of(line(s.item, 1, 100)), List.of(pay(p.cash, 100)), "offline", true);
        s.owner.put("/api/pos/settings", Map.of("taxIncluded", false, "maxDiscount", 5, "returnsByManagers", true)).ok();
        p.close(700).ok();
        same(p.record(SHIFT, p.shift).get("difference"), 600);
        var id = p.send(big).ok().body().get("id").asString();
        var saved = p.record(SALE, id);
        assertThat(saved.get("toCheck").asString()).contains("No manager approved").contains("old settings");
        assertThat(saved.get("goods").asString()).isEqualTo("WAITING");
        assertThat(saved.get("goodsProblem").asString()).contains("Chair");
        var queue = "/api/morning/focus?keys=pos.stock_pending";
        assertThat(s.owner.get(queue).ok().body().get(0).get("findings").toString()).contains(id, "Chair");
        var arrived = p.send(archived).ok().body();
        assertThat(p.send(archived).ok().body().get("id")).isEqualTo(arrived.get("id"));
        var shift = p.record(SHIFT, p.shift);
        same(shift.get("late"), 2);
        same(shift.get("expected"), 700);
        same(shift.get("difference"), 0);
        assertThat(balance(s.books, "Cash differences")).isZero();
        assertThat(balance(s.books, "Cash in till 1")).isEqualByComparingTo("600");
        // The goods arrive, and the sale takes them.
        s.stock.receive(Stockroom.line(s.item, 10, "cost", 60));
        s.owner.post("/api/records/pos.sale/" + id + "/actions/move").ok();
        same(level(s), 4);
        assertThat(p.record(SALE, id).get("goods").asString()).isEqualTo("DONE");
        assertThat(s.owner.get(queue).ok().body().get(0).get("findings").isEmpty()).isTrue();
        s.owner.post("/api/records/pos.sale/" + id + "/actions/checked").ok();
        assertThat(p.record(SALE, id).get("toCheck").isNull()).isTrue();
        s.books.check();
    }

    @Test
    void neverMoreComesBackThanWasSold() throws Exception {
        var s = shop("Returns");
        var p = s.till.open(1000);
        var receipt = p.sell(500, line(s.item, 5, 100));
        // Without a manager nothing comes back.
        p.send(p.sale(-100, List.of(p.back(receipt, 0, 1)), List.of(pay(p.cash, -100)))).is(403);
        p.send(p.sale(-600, List.of(p.back(receipt, 0, 6)), List.of(pay(p.cash, -600)), "approvalId", p.approval())).is(409);
        var dear = p.back(receipt, 0, 1);
        dear.put("price", 150);
        p.send(p.sale(-150, List.of(dear), List.of(pay(p.cash, -150)), "approvalId", p.approval())).is(422);
        // Four people take back 2 each of 5. Two can.
        var all = new java.util.ArrayList<Callable<Answer>>();
        for (int i = 0; i < 4; i++) {
            var sale = p.sale(-200, List.of(p.back(receipt, 0, 2)), List.of(pay(p.cash, -200)), "approvalId", p.approval());
            all.add(() -> p.send(sale));
        }
        try (var threads = Executors.newFixedThreadPool(4)) {
            int ok = 0;
            for (var a : threads.invokeAll(all)) if (a.get().status() == 200) ok++;
            assertThat(ok).isEqualTo(2);
        }
        same(p.receipt(receipt.get("id").asString()).get("lines").get(0).get("left"), 1);
        same(level(s), 19);
        // The last one is damaged and goes for another, which costs more.
        var damaged = p.back(receipt, 0, 1);
        damaged.put("damaged", true);
        p.send(p.sale(20, List.of(damaged, line(s.item, 1, 120)), List.of(pay(p.cash, 20)), "approvalId", p.approval())).ok();
        same(level(s), 18);
        s.books.check();
    }

    @Test
    void aCrossStoreReturnNeedsApprovalAndPutsStockAndRefundAtTheReceivingStore() throws Exception {
        var s = shop("Cross-store return");
        var p = s.till;
        var east = Fill.add(s.owner, "organisation.branch", Map.of("name", "East"));
        var west = Fill.add(s.owner, "organisation.branch", Map.of("name", "West"));
        var destination = Fill.add(s.owner, "inventory.warehouse", Map.of("name", "West stock", "branchId", west));
        var westCash = Fill.add(s.owner, "accounting.account", Map.of("name", "West drawer", "code", "1097", "kind", "BANK"));
        var till = s.owner.get("/api/records/pos.till/" + p.till).ok().body().get("record");
        s.owner.put("/api/records/pos.till/" + p.till, Map.of("version", till.get("version").asInt(),
                "values", Map.of("warehouseId", s.stock.main, "branchId", east))).ok();
        var westTill = Fill.add(s.owner, "pos.till", Map.of("name", "West till", "code", "WEST", "accountId", westCash,
                "warehouseId", destination, "branchId", west));
        var anotherTill = Fill.add(s.owner, "pos.till", Map.of("name", "West second till", "code", "WEST2", "accountId", westCash,
                "warehouseId", destination, "branchId", west));
        p.open(0);
        var tax = s.books.tax("VAT 15%");
        var receipt = p.sell(345, line(s.item, 3, 115, "taxGroupId", tax, "taxPercent", 15));
        p.close(345).ok();
        s.owner.put("/api/pos/settings", Map.of("taxIncluded", false, "maxDiscount", 5, "returnsByManagers", false)).ok();
        var cashier = colleague(s.owner, Map.of("pos.sell", "ALL", "pos.sale.view", "OWN"));
        var found = cashier.get("/api/pos/receipts?number=" + receipt.get("number").asString() + "&tillId=" + westTill).ok().body();
        assertThat(found.get("sourceBranch").asString()).isEqualTo("East");
        assertThat(found.get("crossStore").asBoolean()).isTrue();
        p.open(westTill, 500);
        var first = p.sale(-115, List.of(p.back(receipt, 0, 1)), List.of(pay(p.cash, -115)), "taxIncluded", true);
        cashier.post("/api/pos/sales", first).is(403);
        first.put("offline", true);
        cashier.post("/api/pos/sales", first).is(403);
        first.put("approvalId", p.approval());
        var refunded = cashier.post("/api/pos/sales", first).ok().body();
        assertThat(cashier.post("/api/pos/sales", first).ok().body().get("id")).isEqualTo(refunded.get("id"));
        same(p.receipt(refunded.get("id").asString()).get("tax"), -15);
        same(p.sums().get("cash"), 385);
        var split = p.sale(-345, List.of(p.back(receipt, 0, 1), p.back(receipt, 0, 2)), List.of(pay(p.cash, -345)),
                "taxIncluded", true, "approvalId", p.approval());
        cashier.post("/api/pos/sales", split).is(409);
        var left = p.sale(-230, List.of(p.back(receipt, 0, 2)), List.of(pay(p.cash, -230)), "taxIncluded", true, "approvalId", p.approval());
        p.open(anotherTill, 500);
        var right = p.sale(-230, List.of(p.back(receipt, 0, 2)), List.of(pay(p.cash, -230)), "taxIncluded", true, "approvalId", p.approval());
        try (var threads = Executors.newFixedThreadPool(2)) {
            var results = threads.invokeAll(List.<Callable<Answer>>of(
                    () -> cashier.post("/api/pos/sales", left), () -> cashier.post("/api/pos/sales", right)));
            assertThat(List.of(results.get(0).get().status(), results.get(1).get().status())).containsExactlyInAnyOrder(200, 409);
        }
        var stock = s.stock.stock(s.item).get("warehouses");
        same(stock.valueStream().filter(place -> place.get("id").asString().equals(destination)).findFirst().orElseThrow().get("level").get("onHand"), 3);
        same(stock.valueStream().filter(place -> place.get("id").asString().equals(s.stock.main)).findFirst().orElseThrow().get("level").get("onHand"), 17);
        assertThat(balance(s.books, "West drawer")).isEqualByComparingTo("-345");
        s.books.check();
    }

    @Test
    void creditHasALimitAndStoreCreditIsUsedOnce() {
        var s = shop("Credit");
        var p = s.till.open(0);
        var customer = Fill.add(s.owner, "contacts.contact", Map.of("name", "Regular", "kind", "PERSON", "customer", true, "creditLimit", 250));
        p.send(p.sale(200, List.of(line(s.item, 2, 100)), List.of(pay(p.account, 200)))).is(422);
        var first = p.send(p.sale(200, List.of(line(s.item, 2, 100)), List.of(pay(p.account, 200)), "contactId", customer)).ok().body().get("id").asString();
        p.send(p.sale(100, List.of(line(s.item, 1, 100)), List.of(pay(p.account, 100)), "contactId", customer)).is(422);
        p.send(p.sale(100, List.of(line(s.item, 1, 100)), List.of(pay(p.account, 100)), "contactId", customer, "approvalId", p.approval())).ok();
        same(s.owner.get("/api/pos/customers/" + customer).ok().body().get("owed"), 300);
        // Goods bought on account come back: they owe less.
        p.send(p.sale(-100, List.of(p.back(p.receipt(first), 0, 1)), List.of(pay(p.account, -100)), "contactId", customer, "approvalId", p.approval())).ok();
        same(s.owner.get("/api/pos/customers/" + customer).ok().body().get("owed"), 200);
        // Goods paid in cash come back for store credit.
        var other = Fill.add(s.owner, "contacts.contact", Map.of("name", "Second", "kind", "PERSON", "customer", true));
        var cash = p.sell(100, line(s.item, 1, 100));
        p.send(p.sale(-100, List.of(p.back(cash, 0, 1)), List.of(pay(p.credit, -100)), "contactId", other, "approvalId", p.approval())).ok();
        same(s.owner.get("/api/pos/customers/" + other).ok().body().get("credit"), 100);
        p.send(p.sale(200, List.of(line(s.item, 2, 100)), List.of(pay(p.credit, 200)), "contactId", other)).is(422);
        p.send(p.sale(200, List.of(line(s.item, 2, 100)), List.of(pay(p.credit, 100), pay(p.cash, 100)), "contactId", other)).ok();
        same(s.owner.get("/api/pos/customers/" + other).ok().body().get("credit"), 0);
        same(s.owner.get("/api/pos/customers/" + other).ok().body().get("owed"), 0);
        s.books.check();
    }

    @Test
    void aBigDiscountNeedsAManagerOnceForEachSale() {
        var s = shop("Discount");
        var p = s.till.open(0);
        p.sell(95, line(s.item, 1, 100, "discount", 5));
        var cheap = line(s.item, 1, 100, "discount", 50);
        p.send(p.sale(50, List.of(cheap), List.of(pay(p.cash, 50)))).is(403);
        s.owner.post("/api/pos/approvals", Map.of("shiftId", p.shift, "managerId", p.manager, "pin", "0000")).is(422);
        s.owner.post("/api/pos/approvals", Map.of("shiftId", p.shift, "managerId", p.cashier, "pin", "1973")).is(422);
        var approval = p.approval();
        var id = p.send(p.sale(50, List.of(cheap), List.of(pay(p.cash, 50)), "approvalId", approval)).ok().body().get("id").asString();
        assertThat(p.record(SALE, id).get("approvedById").asString()).isEqualTo(p.manager);
        p.send(p.sale(50, List.of(cheap), List.of(pay(p.cash, 50)), "approvalId", approval)).is(403);
        // A till that hides the real price is found out.
        var hidden = p.send(p.sale(10, List.of(line(s.item, 1, 10)), List.of(pay(p.cash, 10)))).ok().body().get("id").asString();
        assertThat(p.record(SALE, hidden).get("toCheck").asString()).contains("its price is 100");
        // Amounts that do not fit together are refused.
        p.send(p.sale(90, List.of(line(s.item, 1, 100)), List.of(pay(p.cash, 90)))).is(422);
        p.send(p.sale(100, List.of(line(s.item, 1, 100)), List.of(pay(p.cash, 90)))).is(422);
    }

    @Test
    void aPinCannotBeGuessedAndIsNeverShown() {
        var s = shop("Pin");
        var p = s.till;
        s.owner.put("/api/pos/cashiers/" + p.cashier + "/pin", Map.of("pin", "1234")).is(422);
        s.owner.put("/api/pos/cashiers/" + p.cashier + "/pin", Map.of("pin", "7777")).is(422);
        int last = 0;
        // A busy self checkout: right ones do not count.
        for (int i = 0; i < 20; i++) s.owner.post("/api/pos/pin", Map.of("cashierId", p.cashier, "pin", "1973")).ok();
        for (int i = 0; i < 16; i++) last = s.owner.post("/api/pos/pin", Map.of("cashierId", p.cashier, "pin", "50" + (10 + i))).status();
        assertThat(last).isEqualTo(429);
        s.owner.post("/api/pos/pin", Map.of("cashierId", p.cashier, "pin", "1973")).is(429);
        assertThat(said(s.owner.get("/api/records/pos.cashier/" + p.cashier).ok().body())).doesNotContain("1973").doesNotContain("hash");
    }

    @Test
    void aFinishedSaleNeverChanges() {
        var s = shop("Fixed");
        var p = s.till.open(0);
        var id = p.sell(100, line(s.item, 1, 100)).get("id").asString();
        var version = s.owner.get("/api/records/pos.sale/" + id).ok().body().get("record").get("version").asInt();
        assertThat(s.owner.put("/api/records/pos.sale/" + id, Map.of("version", version, "values", Map.of("total", 1))).status()).isGreaterThanOrEqualTo(400);
        assertThat(s.owner.delete("/api/records/pos.sale/" + id).status()).isGreaterThanOrEqualTo(400);
        same(p.record(SALE, id).get("total"), 100);
        for (var sql : List.of("UPDATE pos.sale SET total = 1 WHERE id = ?::uuid", "DELETE FROM pos.payment WHERE parent_id = ?::uuid", "UPDATE pos.sale_line SET quantity = 1 + quantity WHERE parent_id = ?::uuid")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> everything().sql(sql).param(id).update()).hasStackTraceContaining("never changes");
        }
    }

    @Test
    void oneTillIsOpenOnOneDevice() {
        var s = shop("Device");
        var p = s.till.open(0);
        var other = Map.of("tillId", p.till, "device", "device-" + UUID.randomUUID(), "cashierId", p.cashier, "pin", "1973", "opening", 0);
        s.owner.post("/api/pos/shifts", other).is(409);
        var close = "/api/pos/shifts/" + p.shift + "/close";
        s.owner.post(close, Map.of("device", other.get("device"), "cashierId", p.cashier, "pin", "1973", "counted", 0)).is(422);
        s.owner.post(close, Map.of("device", other.get("device"), "cashierId", p.manager, "pin", "8264", "counted", 0)).ok();
        s.owner.post("/api/pos/shifts", other).ok();
        assertThat(p.start().get("tills").get(0).get("shift").get("name").asString()).isEqualTo("T1-2");
    }

    /** The till keeps prices for when it has no connection. They must be the ones the server would give. */
    @Test
    void theItemsOnATillHaveTheSamePricesAsTheServer() {
        var s = shop("Prices");
        var box = s.stock.add("catalogue.unit", Map.of("name", "Box", "symbol", "bx", "decimals", 0));
        var group = s.stock.add("catalogue.category", Map.of("name", "Furniture"));
        var inside = s.stock.add("catalogue.category", Map.of("name", "Tables", "parentId", group));
        var table = s.stock.add("catalogue.item", Map.of("name", "Table", "kind", "GOODS", "state", "ACTIVE", "unitId", s.stock.unit, "salesPrice", 99.99, "categoryId", inside, "barcode", "TBL-1", "packs", List.of(Map.of("unitId", box, "quantity", 6, "price", 500, "barcode", "TBL-6"))));
        s.stock.add("catalogue.price_list", Map.of("name", "Everybody", "currencyCode", "BDT", "everyone", true, "rules", List.of(Map.of("categoryId", group, "minQuantity", 3, "discount", 12.5), Map.of("itemId", table, "minQuantity", 10, "price", 70), Map.of("minQuantity", 5, "discount", 1))));
        s.stock.add("catalogue.price_list", Map.of("name", "Later", "currencyCode", "BDT", "everyone", true, "startsOn", "2098-01-01", "rules", List.of(Map.of("itemId", table, "minQuantity", 1, "price", 1))));
        var all = new java.util.ArrayList<JsonNode>();
        for (var next = ""; next != null; ) {
            var page = s.owner.get("/api/pos/items?size=1" + next).ok().body();
            page.get("items").forEach(all::add);
            next = page.get("next").isNull() ? null : "&after=" + page.get("next").asString();
        }
        assertThat(all).hasSize(2);
        for (var item : all) for (int quantity : List.of(1, 2, 3, 4, 5, 9, 10, 50)) {
            BigDecimal mine = null;
            for (var b : item.get("prices")) if (Books.number(b.get("from")).intValue() <= quantity) mine = Books.number(b.get("price"));
            var asked = s.owner.post("/api/pos/prices", Map.of("lines", List.of(Map.of("itemId", item.get("id").asString(), "quantity", quantity)))).ok().body().get(0);
            same(asked, mine);
        }
        var found = all.stream().filter(i -> i.get("name").asString().equals("Table")).findFirst().orElseThrow();
        assertThat(found.get("barcodes").toString()).contains("TBL-1").contains("TBL-6");
        assertThat(found.get("units").size()).isEqualTo(2);
    }

    @Test
    void aCashierNeedsOnlyTheRightToSell() {
        var s = shop("Rights");
        var p = s.till.open(0);
        var person = colleague(s.owner, Map.of("pos.sell", "ALL"));
        person.get("/api/pos/start").ok();
        person.post("/api/pos/sales", p.sale(100, List.of(line(s.item, 1, 100)), List.of(pay(p.cash, 100)))).ok();
        same(level(s), 19);
        person.get("/api/pos/settings").is(403);
        person.put("/api/pos/cashiers/" + p.cashier + "/pin", Map.of("pin", "2580")).is(403);
        person.get("/api/reports/pos.margin?from=2020-01-01&to=2099-12-31").is(403);
        var nobody = colleague(s.owner, Map.of("contacts.contact.view", "ALL"));
        nobody.get("/api/pos/start").is(403);
        nobody.get("/api/pos/receipts?number=T1-1-0001").is(403);
        // Another company sees nothing of it.
        var stranger = signUp("Stranger");
        stranger.get("/api/pos/receipts?number=T1-1-0001").is(422);
        stranger.get("/api/pos/shifts/" + p.shift + "/sums").is(404);
    }

    @Test
    void aReceiptGoesOutByEmail() {
        var s = shop("Mail");
        var p = s.till.open(0);
        var id = p.sell(100, line(s.item, 1, 100)).get("id").asString();
        s.owner.post("/api/pos/receipts/" + id + "/email", Map.of("email", "no address")).is(422);
        s.owner.post("/api/pos/receipts/" + id + "/email", Map.of("email", newEmail())).ok();
    }

    @Test
    void aCashierSeesHowFarTheGoalIs() {
        var s = shop("Goals");
        var p = s.till.open(0);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"));
        var goal = Map.<String, Object>of("cashierId", p.cashier, "startsOn", today.minusDays(3).toString(), "endsOn", today.plusDays(3).toString(), "amount", 1000);
        Fill.add(p.owner, "pos.goal", goal);
        p.owner.post("/api/records/pos.goal", goal).is(422);
        p.sell(200, line(s.item, 2, 100));
        var mine = p.owner.get("/api/pos/goals/" + p.cashier).ok().body();
        assertThat(mine.size()).isEqualTo(1);
        assertThat(mine.get(0).get("sold").asDecimal()).isEqualByComparingTo("200");
        assertThat(mine.get(0).get("percent").asDecimal()).isEqualByComparingTo("20");
        assertThat(mine.get(0).get("aDay").asDecimal()).isEqualByComparingTo("200");
        assertThat(p.owner.get("/api/reports/pos.goals?from=" + today + "&to=" + today).ok().body().toString()).contains("20.0");
        addMember(p.owner, "Staff").get("/api/pos/goals/" + p.cashier).is(403);
    }

    @Test
    void aDishTakesItsIngredientsFromStock() {
        var s = shop("Cafe");
        var gram = Fill.add(s.owner, "catalogue.unit", Map.of("name", "Gram", "symbol", "g", "decimals", 0));
        var beans = Fill.add(s.owner, "catalogue.item", Map.of("name", "Beans", "kind", "GOODS", "state", "ACTIVE", "unitId", gram, "salesPrice", 1, "cost", 2));
        var coffee = Fill.add(s.owner, "catalogue.item", Map.of("name", "Coffee", "kind", "SERVICE", "state", "ACTIVE", "unitId", gram, "salesPrice", 200));
        s.stock.receive(Stockroom.line(beans, 1000, "cost", 2));
        assertThat(s.owner.post("/api/records/pos.recipe", Map.of("itemId", beans, "makes", 1, "parts", List.of(Map.of("itemId", beans, "quantity", 1)))).status()).isEqualTo(422);
        assertThat(s.owner.post("/api/records/pos.recipe", Map.of("itemId", coffee, "makes", 100, "parts", List.of(Map.of("itemId", beans, "quantity", 1)))).status()).as("too little to count").isEqualTo(422);
        // Ten cups need 180 g, and a tenth more is lost.
        Fill.add(s.owner, "pos.recipe", Map.of("itemId", coffee, "makes", 10, "parts", List.of(Map.of("itemId", beans, "quantity", 200, "waste", 10))));

        var sold = s.till.open(50).sell(400, PosDesk.line(coffee, 2, 200));
        var id = sold.get("id").asString();
        assertThat(s.till.record(SALE, id).get("goods").asString()).isEqualTo("DONE");
        assertThat(Books.number(s.stock.stock(beans).get("level").get("onHand"))).isEqualByComparingTo("956");
        assertThat(everything().sql("SELECT cost FROM pos.sale_line WHERE parent_id = ?::uuid").param(id).query(java.math.BigDecimal.class).single()).isEqualByComparingTo("88");
        var row = s.owner.get("/api/reports/pos.recipes").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(Books.number(row.get(2))).isEqualByComparingTo("44");
        assertThat(Books.number(row.get(3))).isEqualByComparingTo("22");
    }
}
