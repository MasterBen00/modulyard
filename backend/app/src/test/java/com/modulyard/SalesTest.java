package com.modulyard;

import static com.modulyard.SalesGoodsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class SalesTest extends IntegrationTest {

    @Autowired com.modulyard.platform.internal.jobs.JobWorker worker;

    private static void same(JsonNode actual, Object expected) { same(Books.number(actual), expected); }
    private static void same(BigDecimal actual, Object expected) { assertThat(actual).isEqualByComparingTo(expected.toString()); }
    private static String message(Answer answer) { return answer.is(422).body().toString(); }
    private static String bank(Books books) { return books.owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "kind", "operator", "is", "value", "BANK")))).ok().body().get("rows").get(0).get("id").asString(); }

    private static BigDecimal balance(Books books, String account) {
        var report = books.report("trial_balance", "on=2099-12-31");
        return report.toString().contains(account) ? books.figure(report, account, 1).subtract(books.figure(report, account, 2)) : BigDecimal.ZERO;
    }

    /** The whole way: buy 100, sell 40, deliver in two parts, take part of the money, and take 5 back. */
    @Test
    void stockAndMoneyAreRightAtTheEndOfASale() {
        var owner = signUp("Whole way");
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Chair", 100);
        stock.receive(Stockroom.line(item, 100, "cost", 100));
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 40, "price", 250));
        assertThat(s.text(ORDER, order, "promisedOn")).isEqualTo(s.text(ORDER, order, "date"));
        same(stock.stock(item).get("level").get("available"), 60);
        s.act(ORDER, order, "bill").is(409);
        s.deliver(25);
        same(s.line(order, "delivered"), 25);
        var progress = owner.get("/api/sales/insight/" + ORDER + "/" + order).ok().body().get("fulfillment");
        assertThat(progress.get("promisedOn").asString()).isEqualTo(s.text(ORDER, order, "promisedOn"));
        var line = progress.get("lines").get(0);
        same(line.get("ordered"), 40);
        same(line.get("delivered"), 25);
        same(line.get("remaining"), 15);
        same(line.get("netBilled"), 0);
        var first = s.bill(order);
        same(s.number(INVOICE, first, "total"), 6250);
        s.deliver(15);
        var second = s.bill(order);
        same(s.number(INVOICE, second, "total"), 3750);
        assertThat(s.text(ORDER, order, "state")).isEqualTo("DONE");
        s.pay(bank(books), first, 5000);
        s.giveBack(order, 5, Map.of(), "GOOD");
        same(stock.stock(item).get("level").get("onHand"), 65);
        same(stock.value(), 6500);
        // 10,000 sold, less 5,000 paid and 1,250 given back.
        same(balance(books, "1100 Customers"), 3750);
        same(s.line(order, "returned"), 5);
        same(s.line(order, "billed"), 35);
        line = owner.get("/api/sales/insight/" + ORDER + "/" + order).ok().body().get("fulfillment").get("lines").get(0);
        same(line.get("delivered"), 40);
        same(line.get("remaining"), 0);
        same(line.get("returned"), 5);
        same(line.get("netBilled"), 35);
        books.check();
    }

    @Test
    void billingShowsOnlyVisibleDocumentsAndWhatWasAppliedToThisOrder() {
        var owner = signUp("Order billing");
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Table", 5);
        stock.receive(Stockroom.line(item, 10, "cost", 5));
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 10, "price", 100));
        s.deliver(6);
        var first = s.bill(order);
        s.deliver(4);
        var second = s.bill(order);
        var unrelated = s.bill(s.order(Map.of("billing", "ORDER"), work("Another sale", 500)));
        var receipt = Fill.add(owner, RECEIPT, Map.of("contactId", s.customer, "accountId", bank(books), "amount", 350, "lines", List.of(
                Map.of("documentId", first, "amount", 100), Map.of("documentId", second, "amount", 200), Map.of("documentId", unrelated, "amount", 50))));
        s.act(RECEIPT, receipt, "post").ok();

        var path = "/api/sales/orders/" + order + "/billing";
        var documents = owner.get(path).ok().body().get(0).get("documents");
        assertThat(documents.size()).isEqualTo(2);
        for (var document : documents) {
            var isFirst = document.get("id").asString().equals(first);
            assertThat(document.get("id").asString()).isEqualTo(isFirst ? first : second);
            same(document.get("balance"), isFirst ? 500 : 200);
            var allocations = document.get("allocations");
            assertThat(allocations.size()).isEqualTo(1);
            assertThat(allocations.get(0).get("id").asString()).isEqualTo(receipt);
            same(allocations.get(0).get("amount"), isFirst ? 100 : 200);
        }
        owner.post("/api/roles", Map.of("name", "Seller", "permissions", Map.of("sales.order.view", "ALL"))).ok();
        assertThat(addMember(owner, "Seller").get(path).ok().body().size()).isZero();
        owner.post("/api/roles", Map.of("name", "Invoice reader", "permissions", Map.of("sales.order.view", "ALL", "accounting.invoice.view", "ALL"))).ok();
        var reader = addMember(owner, "Invoice reader").get(path).ok().body().get(0).get("documents");
        assertThat(reader.size()).isEqualTo(2);
        for (var document : reader) assertThat(document.get("allocations").size()).isZero();
    }

    @Test
    void aBackorderCanShipFromAnotherWarehouse() {
        var owner = signUp("Two warehouses");
        new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Bench", 5);
        var second = stock.add("inventory.warehouse", Map.of("name", "Second store"));
        var shortStore = stock.add("inventory.warehouse", Map.of("name", "Short store"));
        stock.receive(Stockroom.line(item, 80, "cost", 5));
        stock.run(Stockroom.RECEIPT, Map.of("contactId", stock.contact, "warehouseId", second,
                "lines", List.of(Stockroom.line(item, 40, "cost", 5))), "receive");
        stock.run(Stockroom.RECEIPT, Map.of("contactId", stock.contact, "warehouseId", shortStore,
                "lines", List.of(Stockroom.line(item, 10, "cost", 5))), "receive");
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 100, "price", 10));
        s.deliver(60);
        var firstInvoice = s.bill(order);
        var backorder = s.only(DELIVERY, "WAITING");
        var before = stock.get(DELIVERY, backorder);
        var path = "/api/inventory/deliveries/" + backorder + "/warehouse";
        var version = before.get("version").asInt();
        owner.put(path, Map.of("warehouse", shortStore, "version", version)).is(409);
        assertThat(stock.get(DELIVERY, backorder)).isEqualTo(before);
        owner.put(path, Map.of("warehouse", second, "version", version)).ok();
        var moved = stock.get(DELIVERY, backorder);
        assertThat(moved.get("values").get("warehouseId").asString()).isEqualTo(second);
        assertThat(moved.get("values").get("lines").get(0).get("id")).isEqualTo(before.get("values").get("lines").get(0).get("id"));
        assertThat(s.text(DELIVERY, backorder, "state")).isEqualTo("READY");
        owner.put(path, Map.of("warehouse", second, "version", version)).ok();
        assertThat(stock.get(DELIVERY, backorder)).isEqualTo(moved);
        owner.put(path, Map.of("warehouse", shortStore, "version", version)).is(409);
        for (var store : stock.stock(item).get("warehouses")) {
            var storeId = store.get("id").asString();
            same(store.get("level").get("reserved"), storeId.equals(second) ? 40 : 0);
        }
        s.deliver(40);
        var finalInvoice = s.bill(order);
        same(s.number(INVOICE, firstInvoice, "total"), 600);
        same(s.number(INVOICE, finalInvoice, "total"), 400);
        same(s.line(order, "delivered"), 100);
        assertThat(s.text(ORDER, order, "state")).isEqualTo("DONE");
    }

    @Test
    void aSplitCreatesOnlyOneNewDeliveryAndBothShipAgainstTheOrder() throws Exception {
        var owner = signUp("Split before shipping");
        new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Chair", 5);
        var second = stock.add("inventory.warehouse", Map.of("name", "Second store"));
        stock.receive(Stockroom.line(item, 12, "cost", 5));
        stock.run(Stockroom.RECEIPT, Map.of("contactId", stock.contact, "warehouseId", second,
                "lines", List.of(Stockroom.line(item, 8, "cost", 5))), "receive");

        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 10, "price", 10));
        var first = s.only(DELIVERY, "READY");
        var doc = stock.get(DELIVERY, first);
        var line = doc.get("values").get("lines").get(0).get("id").asString();
        var path = "/api/inventory/deliveries/" + first + "/split";
        var input = Map.of("warehouse", second, "version", doc.get("version").asInt(), "quantities", Map.of(line, "4"));
        String split;
        try (var people = Executors.newFixedThreadPool(2)) {
            var replies = people.invokeAll(List.<Callable<Answer>>of(() -> owner.post(path, input), () -> owner.post(path, input)));
            var one = replies.get(0).get();
            var two = replies.get(1).get();
            assertThat(List.of(one.status(), two.status())).containsExactlyInAnyOrder(200, 409);
            split = (one.status() == 200 ? one : two).body().get("id").asString();
        }
        assertThat(s.find(DELIVERY, "state", "READY")).containsExactlyInAnyOrder(first, split);
        same(s.get(DELIVERY, first).get("lines").get(0).get("quantity"), 6);
        same(s.get(DELIVERY, split).get("lines").get(0).get("quantity"), 4);
        s.act(DELIVERY, first, "deliver").ok();
        s.act(DELIVERY, split, "deliver").ok();
        same(s.line(order, "delivered"), 10);
        same(s.number(INVOICE, s.bill(order), "total"), 100);

        var later = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 10, "price", 10));
        var waiting = s.only(DELIVERY, "WAITING");
        var pending = stock.get(DELIVERY, waiting);
        var pendingLine = pending.get("values").get("lines").get(0).get("id").asString();
        var splitLater = owner.post("/api/inventory/deliveries/" + waiting + "/split", Map.of("warehouse", second,
                "version", pending.get("version").asInt(), "quantities", Map.of(pendingLine, 4))).ok().body().get("id").asString();
        s.act(ORDER, later, "cancel").ok();
        assertThat(s.text(DELIVERY, waiting, "state")).isEqualTo("CANCELLED");
        assertThat(s.text(DELIVERY, splitLater, "state")).isEqualTo("CANCELLED");
        same(stock.stock(item).get("level").get("reserved"), 0);
    }

    @Test
    void anAcceptedQuoteKeepsItsPricesAndBecomesOneOrder() {
        var owner = signUp("Quote");
        new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.add("catalogue.item", Map.of("name", "Table", "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit, "cost", 50, "salesPrice", 100));
        var quote = s.draft(QUOTE, Map.of("terms", "Half first"), List.of(Stockroom.line(item, 2, "section", "Furniture"), work("Assembly", 30, "optional", true), work("Polish", 7, "optional", true)));
        same(s.number(QUOTE, quote, "total"), 200);
        owner.upload("/api/files/of/" + QUOTE + "/" + quote, "table.png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 1, 2}).ok();
        s.edit(QUOTE, quote, Map.of("pictures", true), Map.of()).ok();
        s.act(QUOTE, quote, "finish").ok();
        s.act(QUOTE, quote, "send").ok();
        var guest = new Browser();
        var link = "/api/open/" + emailedToken(s.email);
        var view = guest.get(link).ok().body();
        assertThat(view.get("html").asString()).contains("Furniture").contains("Half first").contains("data:image/png;base64").doesNotContain("cost");
        assertThat(view.get("choices").size()).isEqualTo(2);
        guest.post(link + "/comment", Map.of("name", "Rina", "note", "Which wood?")).ok();
        guest.post(link + "/answers/accept", Map.of("name", "Rina", "chosen", List.of(view.get("choices").get(0).get("id").asString()))).ok();
        guest.post(link + "/answers/accept", Map.of("name", "Rina")).is(409);
        same(s.number(QUOTE, quote, "total"), 230);
        assertThat(s.text(QUOTE, quote, "answeredBy")).isEqualTo("Rina");
        s.edit(QUOTE, quote, Map.of("terms", "All later"), Map.of(0, Map.of("price", 1))).is(422);
        s.act(QUOTE, quote, "change").is(409);
        // The item gets dearer. The order still has the agreed price.
        var version = owner.get("/api/records/catalogue.item/" + item).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/catalogue.item/" + item, Map.of("version", version, "values", Map.of("salesPrice", 500))).ok();
        var orders = s.find(ORDER, "quoteId", quote);
        assertThat(orders).hasSize(1);
        same(s.number(ORDER, orders.getFirst(), "total"), 230);
        assertThat(s.get(ORDER, orders.getFirst()).get("lines").size()).isEqualTo(2);
        assertThat(s.text(ORDER, orders.getFirst(), "terms")).isEqualTo("Half first");
    }

    @Test
    void changingAQuoteClosesTheOldAddressAndKeepsBothVersions() {
        var owner = signUp("Versions");
        new Books(owner);
        var s = new SalesGoodsDesk(owner);
        var quote = s.draft(QUOTE, Map.of(), List.of(work("Roof", 900)));
        s.act(QUOTE, quote, "finish").ok();
        s.act(QUOTE, quote, "send").ok();
        var link = "/api/open/" + emailedToken(s.email);
        s.act(QUOTE, quote, "change").ok();
        new Browser().get(link).is(404);
        s.edit(QUOTE, quote, Map.of(), Map.of(0, Map.of("price", 800))).ok();
        s.act(QUOTE, quote, "finish").ok();
        assertThat(owner.get("/api/records/" + QUOTE + "/" + quote + "/more").ok().body().get("versions").size()).isEqualTo(2);
        s.act(QUOTE, quote, "send").ok();
        new Browser().post("/api/open/" + emailedToken(s.email) + "/answers/decline", Map.of("name", "Omar", "note", "Too dear")).ok();
        assertThat(s.text(QUOTE, quote, "lostReason")).isEqualTo("Too dear");
    }

    @Test
    void aQuoteEndsOnItsDay() {
        var owner = signUp("Ends");
        new Books(owner);
        var s = new SalesGoodsDesk(owner);
        var quote = s.draft(QUOTE, Map.of(), List.of(work("Wall", 90)));
        s.act(QUOTE, quote, "finish").ok();
        everything().sql("UPDATE sales.quote SET date = '2020-01-01', valid_until = '2020-02-01' WHERE id = ?::uuid").param(quote).update();
        s.act(QUOTE, quote, "accept").is(409);
        owner.daily();
        assertThat(s.text(QUOTE, quote, "state")).isEqualTo("EXPIRED");
    }

    @Test
    void neverMoreIsBilledThanTheRuleAllows() throws Exception {
        var owner = signUp("Limits");
        new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Lamp", 5);
        stock.receive(Stockroom.line(item, 50, "cost", 5));
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 10, "price", 20));
        s.deliver(6);
        s.act(ORDER, order, "bill").ok();
        var first = s.only(INVOICE, "DRAFT");
        s.edit(INVOICE, first, Map.of(), Map.of(0, Map.of("quantity", 7))).ok();
        assertThat(message(s.act(INVOICE, first, "post"))).contains("only 6 are delivered and kept");
        // Two invoices for the same goods at the same moment: one of them is refused.
        s.edit(INVOICE, first, Map.of(), Map.of(0, Map.of("quantity", 1))).ok();
        s.act(ORDER, order, "bill").ok();
        var second = s.find(INVOICE, "state", "DRAFT").stream().filter(i -> !i.equals(first)).findFirst().orElseThrow();
        s.edit(INVOICE, first, Map.of(), Map.of(0, Map.of("quantity", 6))).ok();
        s.edit(INVOICE, second, Map.of(), Map.of(0, Map.of("quantity", 6))).ok();
        try (var people = Executors.newFixedThreadPool(2)) {
            var done = people.invokeAll(List.<Callable<Answer>>of(() -> s.act(INVOICE, first, "post"), () -> s.act(INVOICE, second, "post")));
            assertThat(List.of(done.get(0).get().status(), done.get(1).get().status())).containsExactlyInAnyOrder(200, 422);
        }
        same(s.line(order, "billed"), 6);
    }

    @Test
    void cancellingReleasesTheStockAndGivesBackWhatWasBilled() {
        var owner = signUp("Cancel");
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Bench", 5);
        stock.receive(Stockroom.line(item, 10, "cost", 5));
        var order = s.order(Map.of("warehouseId", stock.main, "billing", "ORDER"), Stockroom.line(item, 8, "price", 20));
        same(stock.stock(item).get("level").get("available"), 2);
        s.bill(order);
        same(balance(books, "1100 Customers"), 160);
        s.act(ORDER, order, "cancel").ok();
        same(stock.stock(item).get("level").get("available"), 10);
        same(balance(books, "1100 Customers"), 0);
        same(balance(books, "4000 Sales"), 0);
        assertThat(s.text(ORDER, order, "state")).isEqualTo("CANCELLED");
        var cancelled = owner.get("/api/sales/insight/" + ORDER + "/" + order).ok().body().get("fulfillment").get("lines").get(0);
        assertThat(cancelled.get("remaining").isNull()).isTrue();
        s.act(ORDER, order, "bill").is(409);
        // After a delivery it is too late to cancel, but the rest can be let go.
        var other = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 8, "price", 20));
        s.deliver(3);
        s.act(ORDER, other, "cancel").is(409);
        s.act(ORDER, other, "close").ok();
        var closed = owner.get("/api/sales/insight/" + ORDER + "/" + other).ok().body().get("fulfillment").get("lines").get(0);
        same(closed.get("delivered"), 3);
        same(closed.get("remaining"), 0);
        same(stock.stock(item).get("level").get("available"), 7);
        same(s.number(INVOICE, s.bill(other), "total"), 60);
        books.check();
    }

    @Test
    void aRefundIsNeverMoreThanWasPaid() {
        var owner = signUp("Refund");
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Radio", 30);
        stock.receive(Stockroom.line(item, 20, "cost", 30));
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 10, "price", 100));
        s.deliver(10);
        s.pay(bank(books), s.bill(order), 700);
        s.act(ORDER, order, "return").ok();
        var id = s.only(RETURN, "WAITING");
        s.edit(RETURN, id, Map.of("outcome", "REFUND"), Map.of(0, Map.of("quantity", 5, "condition", "DAMAGED"))).ok();
        s.act(RETURN, id, "finish").is(422);
        s.edit(RETURN, id, Map.of("accountId", bank(books)), Map.of(0, Map.of("quantity", 11))).ok();
        assertThat(message(s.act(RETURN, id, "finish"))).contains("only 10");
        s.edit(RETURN, id, Map.of(), Map.of(0, Map.of("quantity", 5))).ok();
        s.act(RETURN, id, "finish").ok();
        // 500 are credited: 300 cancel the unpaid part, so 200 are paid back.
        same(s.number(RETURN, id, "credited"), 500);
        same(s.number(RETURN, id, "refunded"), 200);
        same(balance(books, "1100 Customers"), 0);
        // The damaged ones came in and were written off.
        same(stock.stock(item).get("level").get("onHand"), 10);
        same(stock.value(), 300);
        books.check();
    }

    @Test
    void anExchangeSendsTheSameAgain() {
        var owner = signUp("Exchange");
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Kettle", 10);
        stock.receive(Stockroom.line(item, 20, "cost", 10));
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 4, "price", 25));
        s.deliver(4);
        s.giveBack(order, 1, Map.of("outcome", "EXCHANGE"), "GOOD");
        // Nothing was billed yet, so there is no credit note.
        same(s.number(INVOICE, s.bill(order), "total"), 75);
        var again = s.only(ORDER, "DRAFT");
        same(s.number(ORDER, again, "total"), 25);
        s.act(ORDER, again, "confirm").ok();
        s.deliver(1);
        same(s.number(INVOICE, s.bill(again), "total"), 25);
        books.check();
    }

    @Test
    void aDepositIsADebtUntilTheRealInvoiceUsesIt() {
        var owner = signUp("Deposit");
        var books = new Books(owner);
        var s = new SalesGoodsDesk(owner);
        var order = s.order(Map.of("depositPercent", 30, "billing", "MILESTONES", "milestones", List.of(Map.of("name", "Start", "percent", 33.333), Map.of("name", "End", "percent", 66.667))), work("House", 1000, "taxGroupId", books.tax("VAT 15%")));
        s.act(ORDER, order, "deposit").ok();
        s.act(ORDER, order, "deposit").is(409);
        var deposit = s.only(INVOICE, "DRAFT");
        s.act(INVOICE, deposit, "post").ok();
        same(balance(books, "2300 Customer deposits"), -345);
        same(balance(books, "4000 Sales"), 0);
        s.bill(order);
        s.bill(order);
        s.act(ORDER, order, "bill").is(409);
        same(balance(books, "2300 Customer deposits"), 0);
        same(balance(books, "4000 Sales"), -1000);
        // Deposit and both invoices together are exactly the order.
        same(balance(books, "1100 Customers"), 1150);
        var posted = owner.get("/api/sales/orders/" + order + "/billing").ok().body().get(0).get("documents");
        assertThat(posted.size()).isEqualTo(3);
        var depositCount = 0;
        for (var document : posted) if (document.get("id").asString().equals(deposit)) depositCount++;
        assertThat(depositCount).isEqualTo(1);
        assertThat(s.text(ORDER, order, "state")).isEqualTo("DONE");
        books.check();
    }

    @Test
    void cancellingGivesTheDepositBack() {
        var owner = signUp("Deposit back");
        var books = new Books(owner);
        var s = new SalesGoodsDesk(owner);
        var order = s.order(Map.of("depositPercent", 50), work("Boat", 1000));
        s.act(ORDER, order, "deposit").ok();
        var deposit = s.only(INVOICE, "DRAFT");
        s.act(INVOICE, deposit, "post").ok();
        s.pay(bank(books), deposit, 500);
        s.act(ORDER, order, "cancel").ok();
        same(balance(books, "2300 Customer deposits"), 0);
        same(balance(books, "1100 Customers"), -500);
        books.check();
    }

    @Test
    void anOrderBeyondTheCreditLimitIsHeldUntilSomebodyAllowsIt() {
        var owner = signUp("Credit");
        new Books(owner);
        var s = new SalesGoodsDesk(owner, Map.of("creditLimit", 1000));
        s.order(Map.of("billing", "ORDER"), work("One", 700));
        var order = s.order(Map.of("billing", "ORDER"), work("Two", 400));
        assertThat(s.text(ORDER, order, "state")).isEqualTo("HELD");
        assertThat(s.text(ORDER, order, "holdReason")).contains("1,100.00");
        owner.post("/api/roles", Map.of("name", "Seller", "permissions", Map.of("sales.order.view", "ALL", "sales.order.edit", "ALL", "sales.order.confirm", "ALL"))).ok();
        addMember(owner, "Seller").post("/api/records/" + ORDER + "/" + order + "/actions/release").is(403);
        s.act(ORDER, order, "release").ok();
        assertThat(s.text(ORDER, order, "state")).isEqualTo("CONFIRMED");
        // A larger order after a change needs a new yes.
        s.act(ORDER, order, "change").ok();
        s.edit(ORDER, order, Map.of(), Map.of(0, Map.of("price", 500))).ok();
        s.act(ORDER, order, "confirm").ok();
        assertThat(s.text(ORDER, order, "state")).isEqualTo("HELD");
        // Somebody who is late with paying is held too, whatever the limit.
        var late = new SalesGoodsDesk(owner);
        var invoice = late.bill(late.order(Map.of("billing", "ORDER"), work("Three", 5)));
        everything().sql("UPDATE accounting.open_item SET due_on = '2020-01-01' WHERE source_id = ?::uuid").param(invoice).update();
        assertThat(late.text(ORDER, late.order(Map.of(), work("Four", 5)), "holdReason")).contains("5.00 is overdue");
    }

    @Test
    void aLoweredPriceNeedsTheSameApprovalAsADiscount() {
        var owner = signUp("Discount");
        new Books(owner);
        var boss = addMember(owner, "Manager");
        Fill.add(owner, "organisation.approval_rule", Map.of("name", "Large discount", "appliesTo", ORDER, "approverId", boss.me().get("userId").asString(), "abovePercent", 10));
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.add("catalogue.item", Map.of("name", "Phone", "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit, "cost", 60, "salesPrice", 100));
        assertThat(s.text(ORDER, s.order(Map.of(), Stockroom.line(item, 1, "discount", 10)), "state")).isEqualTo("CONFIRMED");
        var order = s.order(Map.of(), Stockroom.line(item, 1, "price", 80));
        assertThat(s.text(ORDER, order, "state")).isEqualTo("WAITING");
        boss.post("/api/approvals/" + boss.get("/api/my-approvals").ok().body().get(0).get("id").asString(), Map.of("approve", true)).ok();
        assertThat(s.text(ORDER, order, "state")).isEqualTo("CONFIRMED");
        owner.put("/api/sales/settings", Map.of("minMargin", 30, "quoteDays", 30, "overdueDays", 0)).ok();
        var line = owner.get("/api/sales/insight/" + ORDER + "/" + order).ok().body().get("lines").get(0);
        same(line.get("off"), 20);
        same(line.get("margin"), 25);
        assertThat(line.get("low").asBoolean()).isTrue();
        assertThat(line.get("why").toString()).contains("100.00");
        owner.post("/api/roles", Map.of("name", "Seller", "permissions", Map.of("sales.order.view", "ALL"))).ok();
        var seen = addMember(owner, "Seller").get("/api/sales/insight/" + ORDER + "/" + order).ok().body();
        assertThat(seen.get("lines").get(0).get("margin").isNull()).isTrue();
        assertThat(seen.get("lines").get(0).get("cost").isNull()).isTrue();
    }

    @Test
    void aConfirmedOrderChangesOnlyWhereNothingHappenedYet() {
        var owner = signUp("Changes");
        new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Brick", 1);
        stock.receive(Stockroom.line(item, 100, "cost", 1));
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 50, "price", 2));
        s.deliver(20);
        s.act(ORDER, order, "change").ok();
        assertThat(message(s.edit(ORDER, order, Map.of(), Map.of(0, Map.of("quantity", 10))))).contains("20 were already delivered");
        s.edit(ORDER, order, Map.of(), Map.of(0, Map.of("quantity", 30))).ok();
        s.act(ORDER, order, "confirm").ok();
        same(stock.stock(item).get("level").get("available"), 70);
        s.deliver(10);
        s.bill(order);
        assertThat(s.text(ORDER, order, "state")).isEqualTo("DONE");
        s.act(ORDER, order, "again").ok();
        same(s.number(ORDER, s.only(ORDER, "DRAFT"), "total"), 60);
    }

    @Test
    void ordersComeInFromAFileWithTheirLines() {
        var owner = signUp("Order file");
        new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        stock.add("catalogue.item", Map.of("name", "Spoon", "code", "SP-1", "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit, "salesPrice", 3));
        var name = owner.get("/api/records/contacts.contact/" + s.customer).ok().body().get("record").get("values").get("name").asString();
        var file = "Number,Customer,Item,Quantity\nA-1," + name + ",SP-1,10\nA-2," + name + ",Fork,1\nA-1,,Spoon,5\nA-2,,SP-1,2\n";
        var uploaded = owner.upload("/api/imports/" + ORDER, "orders.csv", file.getBytes()).ok().body();
        assertThat(uploaded.get("suggested").toString()).isEqualTo("{\"0\":\"#same\",\"1\":\"contactId\",\"2\":\"lines.itemId\",\"3\":\"lines.quantity\"}");
        var run = "/api/imports/run/" + uploaded.get("id").asString();
        owner.post(run + "/start", Map.of("mapping", uploaded.get("suggested"))).ok();
        worker.runWaiting();
        var status = owner.get(run).ok().body();
        assertThat(status.get("added").asInt()).isEqualTo(1);
        // Both rows of the order that failed can be corrected and imported again.
        assertThat(status.get("problems").toString()).contains("\"row\":1").contains("\"row\":3").contains("Item: \\\"Fork\\\" was not found.");
        same(s.number(ORDER, s.only(ORDER, "DRAFT"), "total"), 45);
    }

    @Test
    void everyReportAddsUp() {
        var owner = signUp("Sales reports");
        new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner, Map.of("tags", List.of("north")));
        var me = owner.me().get("userId").asString();
        Fill.add(owner, "sales.area", Map.of("name", "North", "tag", "north"));
        var team = Fill.add(owner, "sales.team", Map.of("name", "Home", "leaderId", me));
        Fill.add(owner, "sales.target", Map.of("teamId", team, "startsOn", "2020-01-01", "endsOn", "2099-12-31", "amount", 400));
        var item = stock.item("Pot", 6);
        stock.receive(Stockroom.line(item, 100, "cost", 6));
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 12, "price", 10));
        s.deliver(12);
        s.bill(order);
        s.giveBack(order, 2, Map.of(), "GOOD");
        s.order(Map.of(), work("Delivery", 100));
        for (var by : List.of("CUSTOMER", "ITEM", "CATEGORY", "PERSON", "TEAM", "AREA", "MONTH")) {
            var total = report(owner, "sales", "&by=" + by);
            same(total.get(total.size() - 1).get("values").get(2), 200);
            var margin = report(owner, "margin", "&by=" + by);
            same(margin.get(margin.size() - 1).get("values").get(2), 60);
        }
        assertThat(report(owner, "sales", "&by=AREA").get(0).get("values").get(0).asString()).isEqualTo("North");
        same(report(owner, "targets", "").get(0).get("values").get(5), 50);
        same(report(owner, "returns", "").get(0).get("values").get(7), 20);
        var open = report(owner, "open_orders", "");
        same(open.get(open.size() - 1).get("values").get(7), 100);
        var quote = s.draft(QUOTE, Map.of(), List.of(work("Shed", 900)));
        s.act(QUOTE, quote, "finish").ok();
        s.act(QUOTE, quote, "accept").ok();
        for (var by : List.of("PERSON", "TEAM", "CUSTOMER", "MONTH")) same(report(owner, "conversion", "&by=" + by).get(0).get("values").get(5), 100);
        report(owner, "conversion", "&by=REASON");
    }

    private static JsonNode report(Browser owner, String name, String more) {
        var result = owner.get("/api/reports/sales." + name + "?from=2020-01-01&to=2099-12-31" + more).ok().body().get("result");
        assertThat(result.get("problem").isNull()).isTrue();
        return result.get("rows");
    }

    @Test
    void offersFollowTheirRulesAndTypedDiscountsWin() {
        var owner = signUp("Offers");
        var s = new SalesDesk(owner);
        var piece = Fill.add(owner, "catalogue.unit", Map.of("name", "Offer piece", "symbol", "op"));
        java.util.function.BiFunction<String, Integer, String> item = (name, price) -> Fill.add(owner, "catalogue.item", Map.of("name", name, "kind", "SERVICE", "state", "ACTIVE", "unitId", piece, "salesPrice", price));
        String tea = item.apply("Tea", 100), cup = item.apply("Cup", 40), pot = item.apply("Pot", 500);
        java.util.function.Consumer<Map<String, Object>> offer = values -> { var all = new HashMap<String, Object>(Map.of("startsOn", "2026-01-01")); all.putAll(values); Fill.add(owner, "sales.offer", all); };
        offer.accept(Map.of("name", "Tea ten", "kind", "PERCENT", "percent", 10, "itemId", tea));
        offer.accept(Map.of("name", "Four plus one", "kind", "FREE", "buy", 4, "free", 1, "itemId", tea));
        offer.accept(Map.of("name", "Pot and tea", "kind", "PERCENT", "percent", 20, "itemId", pot, "withItemId", tea));
        offer.accept(Map.of("name", "Secret", "kind", "PERCENT", "percent", 50, "itemId", cup, "code", "cups"));
        offer.accept(Map.of("name", "Over", "kind", "PERCENT", "percent", 90, "startsOn", "2026-01-01", "endsOn", "2026-01-02"));
        owner.post("/api/records/sales.offer", Map.of("name", "Wrong", "kind", "FREE", "startsOn", "2026-01-01", "buy", 0)).is(422);

        java.util.function.BiFunction<String, Object, Map<String, Object>> line = (id, quantity) -> new HashMap<>(Map.of("itemId", id, "quantity", quantity));
        // Without the tick nothing happens.
        assertThat(s.number(ORDER, s.draft(ORDER, Map.of("offers", false), List.of(line.apply(tea, 3))), "total")).isEqualByComparingTo("300");
        // 3 teas: 10% saves 30, and there is nothing free yet.
        var order = s.draft(ORDER, Map.of("offers", true), List.of(line.apply(tea, 3), line.apply(cup, 2), line.apply(pot, 1)));
        // 270 + 80 + 400
        assertThat(s.number(ORDER, order, "total")).isEqualByComparingTo("750");
        // 8 teas: two free ones are worth 200, more than 10% of 800. A changed quantity takes the old offer off.
        s.edit(ORDER, order, Map.of("offerCode", "Cups"), Map.of(0, Map.of("quantity", 8))).ok();
        // 800 + 40 + 400
        assertThat(s.number(ORDER, order, "total")).isEqualByComparingTo("1240");
        var lines = s.get(ORDER, order).get("lines");
        assertThat(lines).hasSize(4);
        assertThat(Books.number(lines.get(3).get("quantity"))).isEqualByComparingTo("2");
        assertThat(lines.get(3).get("description").asString()).contains("Tea", "Four plus one");
        var free = lines.get(3).get("id").asString();
        // Saved once more, nothing is added twice.
        s.edit(ORDER, order, Map.of(), Map.of()).ok();
        assertThat(s.get(ORDER, order).get("lines")).hasSize(4);
        assertThat(s.number(ORDER, order, "total")).isEqualByComparingTo("1240");
        assertThat(s.get(ORDER, order).get("lines").get(3).get("id").asString()).isEqualTo(free);
        // Somebody gives 5% on the pot, and that is all it gets.
        s.edit(ORDER, order, Map.of(), Map.of(2, Map.of("discount", 5))).ok();
        assertThat(s.number(ORDER, order, "total")).isEqualByComparingTo("1315");
        s.edit(ORDER, order, Map.of("offerCode", "nothing"), Map.of()).is(422);
        s.act(ORDER, order, "confirm").ok();
        assertThat(s.text(ORDER, order, "state")).isEqualTo("CONFIRMED");
        // Two teas at 100, and half of two cups at 40.
        var report = owner.get("/api/reports/sales.offers?from=2026-01-01&to=2099-12-31").ok().body().get("result");
        assertThat(report.toString()).contains("Four plus one", "Secret").doesNotContain("Tea ten", "Pot and tea");
        assertThat(new Books(owner).figure(report, "Total", 3)).isEqualByComparingTo("240");

        // What a customer accepted stays, also after the offer has ended.
        var quote = s.draft(QUOTE, Map.of("offers", true), List.of(line.apply(tea, 4)));
        assertThat(s.get(QUOTE, quote).get("lines")).hasSize(2);
        s.act(QUOTE, quote, "finish").ok();
        everything().sql("UPDATE sales.offer SET ends_on = '2026-01-02' WHERE company_id = ?").param(owner.companyId()).update();
        s.act(QUOTE, quote, "accept").ok();
        var made = s.find(ORDER, "quoteId", quote).getFirst();
        assertThat(s.get(ORDER, made).get("lines")).hasSize(2);
        assertThat(s.number(ORDER, made, "total")).isEqualByComparingTo("400");
    }

    @Test
    void commissionFollowsTheMoneyAndIsTakenBackAfterARefund() {
        var owner = signUp("Commission");
        var me = owner.me().get("userId").asString();
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Lamp", 30);
        stock.receive(Stockroom.line(item, 40, "cost", 30));
        var rule = Fill.add(owner, "sales.commission_rule", Map.of("name", "Everybody", "percent", 10, "ofWhat", "SALES", "earnedWhen", "PAID", "startsOn", "2026-01-01"));
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 10, "price", 100));
        s.deliver(10);
        var invoice = s.bill(order);
        java.util.function.Supplier<String> statement = () -> Fill.add(owner, "sales.commission", Map.of("personId", me));
        var first = statement.get();
        // Billed, but nothing came in.
        same(s.number("sales.commission", first, "total"), 0);
        s.act("sales.commission", first, "approve").is(409);
        owner.post("/api/records/sales.commission", Map.of("personId", me)).is(422);
        s.pay(bank(books), invoice, 700);
        s.act("sales.commission", first, "refresh").ok();
        same(s.number("sales.commission", first, "total"), 70);
        s.act("sales.commission", first, "approve").ok();
        s.act("sales.commission", first, "pay").ok();
        same(balance(books, "6150 Sales commission"), 70);
        same(balance(books, "2230 Commission owed"), 0);
        // A rule that paid somebody stays as it was.
        owner.put("/api/records/sales.commission_rule/" + rule, Map.of("version", owner.get("/api/records/sales.commission_rule/" + rule).ok().body().get("record").get("version").asInt(), "values", Map.of("percent", 12))).is(422);

        // 500 go back: 300 were never paid, and 200 are money. So 500 stay, which is 50.
        s.giveBack(order, 5, Map.of("outcome", "REFUND", "accountId", bank(books)), "GOOD");
        var second = statement.get();
        same(s.number("sales.commission", second, "total"), -20);
        s.act("sales.commission", second, "approve").is(409);
        // The next sale pays for it. Of what is left, a rule for this item gives a part of the margin as soon as it is billed.
        Fill.add(owner, "sales.commission_rule", Map.of("name", "Lamps", "percent", 20, "ofWhat", "MARGIN", "earnedWhen", "BILLED", "startsOn", "2026-01-01", "itemId", stock.item("Other", 1)));
        var next = s.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 4, "price", 100));
        s.deliver(4);
        s.pay(bank(books), s.bill(next), 400);
        s.act("sales.commission", second, "refresh").ok();
        same(s.number("sales.commission", second, "total"), 20);
        s.act("sales.commission", second, "cancel").ok();

        // Nobody approves their own when there are others, and people without the right see nothing.
        var seller = addMember(owner, "Staff");
        var third = statement.get();
        s.act("sales.commission", third, "approve").is(409);
        assertThat(seller.get("/api/records/sales.commission/" + third).status()).isIn(403, 404);
        var theirs = Fill.add(owner, "sales.commission", Map.of("personId", seller.me().get("userId").asString()));
        seller.get("/api/records/sales.commission/" + theirs).ok();
        seller.post("/api/records/sales.commission/" + theirs + "/actions/approve").is(403);
        seller.post("/api/records/sales.commission", Map.of("personId", me)).is(403);
        books.check();
    }

    @Test
    void theRuleThatSaysMostWinsAndMarginCountsTheCost() {
        var owner = signUp("Margin commission");
        var me = owner.me().get("userId").asString();
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        new Books(owner);
        var item = stock.item("Desk", 30);
        stock.receive(Stockroom.line(item, 10, "cost", 30));
        Fill.add(owner, "sales.commission_rule", Map.of("name", "All", "percent", 50, "ofWhat", "SALES", "earnedWhen", "BILLED", "startsOn", "2026-01-01"));
        Fill.add(owner, "sales.commission_rule", Map.of("name", "Desks", "percent", 20, "ofWhat", "MARGIN", "earnedWhen", "BILLED", "startsOn", "2026-01-01", "itemId", item));
        owner.post("/api/records/sales.commission_rule", Map.of("name", "Both", "percent", 5, "ofWhat", "SALES", "earnedWhen", "PAID", "startsOn", "2026-01-01", "personId", me, "teamId", Fill.add(owner, "sales.team", Map.of("name", "T")))).is(422);
        var order = s.order(Map.of("warehouseId", stock.main, "billing", "ORDER"), Stockroom.line(item, 2, "price", 100), work("Assembly", 40));
        s.bill(order);
        // Desks: 20% of (200 - 60) = 28. Assembly: 50% of 40 = 20.
        var id = Fill.add(owner, "sales.commission", Map.of("personId", me));
        same(s.number("sales.commission", id, "total"), 48);
        assertThat(s.get("sales.commission", id).get("lines")).hasSize(2);
    }

    @Test
    void sellersSeeWhatGoesWithAnOrder() {
        var owner = signUp("Suggest");
        var stock = new Stockroom(owner);
        new Books(owner);
        var s = new SalesGoodsDesk(owner);
        var tea = stock.item("Tea", 1);
        var cup = stock.add("catalogue.item", Map.of("name", "Cup", "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit));
        var green = stock.add("catalogue.item", Map.of("name", "Green tea", "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit));
        var spoon = stock.item("Spoon", 1);
        Fill.add(owner, "catalogue.price_list", Map.of("name", "All", "everyone", true, "rules", List.of(Map.of("itemId", cup, "price", 7), Map.of("itemId", green, "price", 7))));
        Fill.add(owner, "sales.suggestion", Map.of("itemId", tea, "otherId", cup, "why", "Matches the tin"));
        Fill.add(owner, "sales.suggestion", Map.of("itemId", tea, "otherId", green, "kind", "INSTEAD"));
        owner.post("/api/records/sales.suggestion", Map.of("itemId", tea, "otherId", tea)).is(422);
        owner.post("/api/records/sales.suggestion", Map.of("itemId", tea, "otherId", cup)).is(422);
        for (int i = 0; i < 3; i++) s.order(Map.of("warehouseId", stock.main), Stockroom.line(tea, 1, "price", 10), Stockroom.line(spoon, 1, "price", 2));

        var order = s.draft(ORDER, Map.of("warehouseId", stock.main), List.of(Stockroom.line(tea, 4, "price", 10)));
        var road = "/api/sales/suggestions/sales.order/" + order;
        var ideas = owner.get(road).ok().body();
        assertThat(ideas.valueStream().map(x -> x.get("name").asString())).containsExactly("Cup", "Green tea", "Spoon");
        assertThat(ideas.get(0).get("why").asString()).isEqualTo("Matches the tin");
        assertThat(ideas.get(2).get("why").asString()).isEqualTo("100% of orders like this had it too");
        owner.post(road, Map.of("item", spoon, "version", 1)).is(409);
        owner.post(road, Map.of("item", cup, "version", 1)).ok();
        var line = ideas.get(1).get("instead").asString();
        owner.post(road, Map.of("item", green, "instead", line, "version", 1)).is(409);
        owner.post(road, Map.of("item", green, "instead", line, "version", 2)).ok();
        var lines = s.get(ORDER, order).get("lines");
        assertThat(lines.valueStream().map(l -> l.get("description").asString())).containsExactly("Green tea", "Cup");
        same(lines.get(0).get("quantity"), 4);
        s.act(ORDER, order, "confirm").ok();
        assertThat(owner.get(road).ok().body()).isEmpty();
        owner.post(road, Map.of("item", spoon, "version", 5)).is(409);
    }

    @Test
    void theForecastTakesLastYearTimesTheGrowth() {
        var owner = signUp("Sales forecast");
        new Books(owner);
        var s = new SalesDesk(owner);
        var now = com.modulyard.platform.Today.in(java.time.ZoneId.of("Asia/Dhaka")).withDayOfMonth(1);
        assertThat(owner.get("/api/reports/sales.forecast").ok().body().toString()).contains("no full month");
        s.order(Map.of("date", now.minusMonths(1).toString()), work("Work", 300));
        assertThat(Books.number(owner.get("/api/reports/sales.forecast").ok().body().get("result").get("rows").get(1).get("values").get(2))).isEqualByComparingTo("300");
        s.order(Map.of("date", now.minusMonths(13).toString()), work("Work", 200));
        s.order(Map.of("date", now.minusMonths(16).toString()), work("Work", 50));
        s.order(Map.of("date", now.minusMonths(11).toString()), work("Work", 1000));
        var rows = owner.get("/api/reports/sales.forecast?months=3").ok().body().get("result").get("rows");
        // 300 against 200 is half as much again.
        assertThat(Books.number(rows.get(1).get("values").get(2))).isEqualByComparingTo("1500");
        assertThat(Books.number(rows.get(2).get("values").get(2))).isEqualByComparingTo("100");
    }

    @Test
    void aContractKeepsItsPriceAndOrdersItsParts() {
        var owner = signUp("Contract");
        var s = new SalesDesk(owner);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Hour " + System.nanoTime(), "symbol", "h", "decimals", 0));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Guarding", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit));
        Fill.add(owner, "sales.offer", Map.of("name", "Everything", "startsOn", "2026-01-01", "percent", 50));
        var today = java.time.LocalDate.now();
        var type = "sales.contract";
        var id = Fill.add(owner, type, Map.of("name", "Night guard", "contactId", s.customer, "endsOn", today.plusDays(20), "lines", List.of(Map.of("itemId", item, "quantity", 50, "price", 12)), "releases", List.of(Map.of("date", today.plusDays(1), "itemId", item, "quantity", 5))));
        s.act(type, id, "order").is(409);
        s.act(type, id, "start").ok();
        owner.daily();
        owner.daily();
        var orders = s.find(SalesDesk.ORDER, "contractId", id);
        assertThat(orders).hasSize(1);
        assertThat(Books.number(s.get(SalesDesk.ORDER, orders.getFirst()).get("total"))).isEqualByComparingTo("60");
        s.act(type, id, "order").ok();
        s.act(type, id, "order").is(409);
        var row = owner.get("/api/reports/sales.contracts").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(Books.number(row.get(5))).isEqualByComparingTo("50");
        assertThat(owner.get("/api/morning").ok().body().toString()).contains("Night guard");
    }

    @Test
    void exportPapersComeFromTheOrderAndAddUp() {
        var owner = signUp("Export");
        new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var order = s.order(Map.of("warehouseId", stock.main), Stockroom.line(stock.item("Chair", 100), 4, "price", 250));
        s.act(ORDER, order, "export").ok();
        var invoice = s.find("sales.export_invoice", "orderId", order).getFirst();
        same(s.number("sales.export_invoice", invoice, "total"), 1000);
        java.util.function.BiFunction<String, Map<String, Object>, Answer> edit = (type, values) -> {
            var id = s.find(type, "orderId", order).getFirst();
            return owner.put("/api/records/" + type + "/" + id, Map.of("version", owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", values));
        };
        s.act("sales.export_invoice", invoice, "finish").is(409);
        edit.apply("sales.export_invoice", Map.of("terms", "FOB", "transport", "AIR")).is(422);
        edit.apply("sales.export_invoice", Map.of("lines", List.of(Map.of("description", "Chair", "quantity", 4, "price", 250, "customsCode", "94")))).is(422);
        edit.apply("sales.export_invoice", Map.of("terms", "CIF", "freight", 90, "insurance", 10, "lines", List.of(Map.of("description", "Chair", "quantity", 4, "price", 250, "customsCode", "9401.61")))).ok();
        same(s.number("sales.export_invoice", invoice, "total"), 1100);
        var list = s.find("sales.packing_list", "orderId", order).getFirst();
        edit.apply("sales.packing_list", Map.of("lines", List.of(Map.of("pieces", 2, "kind", "BOX", "contents", "2 chairs", "net", 12, "gross", 11)))).is(422);
        edit.apply("sales.packing_list", Map.of("lines", List.of(Map.of("pieces", 2, "kind", "BOX", "contents", "2 chairs", "net", 12, "gross", "13.5", "length", 100, "width", 50, "height", 80)))).ok();
        same(s.number("sales.packing_list", list, "gross"), 27);
        same(s.number("sales.packing_list", list, "volume"), "0.8");
        s.act("sales.packing_list", list, "finish").ok();
        edit.apply("sales.packing_list", Map.of("marks", "A1")).is(422);
    }

    @Test
    void ordersAheadAreForTheFirstDayAndNeverForMoreThanWillCome() {
        var owner = signUp("Ahead");
        new Books(owner);
        var room = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = room.item("Console", 10);
        var day = java.time.LocalDate.now().plusDays(40).toString();
        owner.put("/api/records/catalogue.item/" + item, Map.of("version", owner.get("/api/records/catalogue.item/" + item).ok().body().get("record").get("version").asInt(), "values", Map.of("salesPrice", 100, "comesOn", day, "preorderMost", 5))).ok();
        var first = s.order(Map.of(), work("Console", 100, "itemId", item, "quantity", 3));
        assertThat(s.text(ORDER, first, "promisedOn")).isEqualTo(day);
        var second = s.draft(ORDER, Map.of(), List.of(work("Console", 100, "itemId", item, "quantity", 3)));
        assertThat(s.act(ORDER, second, "confirm").is(409).body().toString()).contains("Only 2 more of Console");
        s.act(ORDER, first, "cancel").ok();
        s.act(ORDER, second, "confirm").ok();
    }
}
