package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.Actor;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class AccountingTest extends IntegrationTest {

    @Autowired DSLContext db;
    @Autowired TransactionTemplate transaction;

    private static final String INVOICE = "accounting.invoice", BILL = "accounting.bill", RECEIPT = "accounting.receipt", PAYMENT = "accounting.supplier_payment", ENTRY = "accounting.entry";

    private static String customer(Books b, String name) {
        return b.add("contacts.contact", Map.of("name", name, "kind", "ORGANISATION", "customer", true, "supplier", true, "paymentDays", 10, "email", "pay@example.test"));
    }

    private static Map<String, Object> line(Object price, String... tax) {
        var line = new HashMap<String, Object>(Map.of("description", "Work", "price", price));
        if (tax.length > 0) line.put("taxGroupId", tax[0]);
        return line;
    }

    private static Map<String, Object> doc(String contact, String date, List<Map<String, Object>> lines) {
        return new HashMap<>(Map.of("contactId", contact, "date", date, "lines", lines));
    }

    private static Map<String, Object> bill(String contact, String date, String reference, List<Map<String, Object>> lines) {
        var bill = doc(contact, date, lines);
        bill.put("reference", reference);
        return bill;
    }

    private static Map<String, Object> pay(Books b, String contact, String date, Object amount, Object... documentsAndAmounts) {
        var values = new HashMap<String, Object>(Map.of("contactId", contact, "date", date, "accountId", b.account("1020"), "amount", amount));
        var lines = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < documentsAndAmounts.length; i += 2) lines.add(Map.of("documentId", documentsAndAmounts[i], "amount", documentsAndAmounts[i + 1]));
        values.put("lines", lines);
        return values;
    }

    private static void same(BigDecimal actual, Object expected) {
        assertThat(actual).isEqualByComparingTo(expected.toString());
    }

    /**
     * Worked by hand. Sales 10,000 + 2,000 with 15% VAT, a 1,000 credit. Purchases 4,000 with claimable VAT and 1,000 with 5% VAT that cannot be claimed.
     * Rent 1,500. Sales 11,000 less purchases 5,050 is 5,950, less rent is 4,450.
     */
    @Test
    void aMonthOfTradingMatchesTheAnswerWorkedByHand() {
        var b = new Books(signUp("Hand worked"));
        var shop = customer(b, "Shop");
        var maker = customer(b, "Maker");
        var vat = b.tax("VAT 15%");
        b.owner.upload("/api/accounting/opening?date=2026-01-01&save=true", "opening.csv", "Account code,Debit,Credit\n1020,20000,\n3000,,20000\n".getBytes()).ok();
        var first = b.post(INVOICE, doc(shop, "2026-01-03", List.of(line(10000, vat))));
        b.post(INVOICE, doc(shop, "2026-01-10", List.of(line(2000, vat))));
        b.act(INVOICE, first, "credit").ok();
        var credit = b.owner.post("/api/records/" + INVOICE + "/find", Map.of("filters", List.of(Map.of("field", "kind", "operator", "is", "value", "CREDIT")))).ok().body().get("rows").get(0);
        var creditId = credit.get("id").asString();
        b.owner.put("/api/records/" + INVOICE + "/" + creditId, Map.of("version", 1, "values", Map.of("date", "2026-01-12", "dueOn", "2026-01-12", "lines", List.of(line(1000, vat))))).ok();
        b.act(INVOICE, creditId, "post").ok();
        same(Books.number(b.get(INVOICE, first).get("balance")), 10350);
        assertThat(b.get(INVOICE, creditId).get("state").asString()).isEqualTo("PAID");
        b.post(BILL, bill(maker, "2026-01-05", "A1", List.of(line(4000, vat))));
        b.post(BILL, bill(maker, "2026-01-06", "A2", List.of(line(1000, b.tax("VAT 5%")))));
        b.post("accounting.cash_entry", Map.of("direction", "SPENT", "date", "2026-01-08", "bankId", b.account("1020"), "accountId", b.account("6100"), "description", "Rent", "amount", 1500));
        b.post(RECEIPT, pay(b, shop, "2026-01-20", 10350, first, 10350));

        var profit = b.report("profit_and_loss", "from=2026-01-01&to=2026-01-31");
        same(b.figure(profit, "4000 Sales", 1), 11000);
        same(b.figure(profit, "5000 Purchases", 1), 5050);
        same(b.figure(profit, "Gross profit", 1), 5950);
        same(b.figure(profit, "Net profit", 1), 4450);
        same(b.figure(profit, "Net profit", 2), 0);
        var trial = b.report("trial_balance", "on=2026-01-31");
        same(b.figure(trial, "Total", 1), b.figure(trial, "Total", 2));
        same(b.figure(trial, "1020 Bank account", 1), 28850);
        var sheet = b.report("balance_sheet", "on=2026-01-31");
        // Bank 28,850, customers 2,300, VAT to claim 600. Suppliers 5,650, VAT owed 1,650, capital 20,000, profit 4,450.
        same(b.figure(sheet, "Total assets", 1), 31750);
        same(b.figure(sheet, "Total liabilities", 1), 7300);
        same(b.figure(sheet, "Liabilities and equity", 1), 31750);
        var tax = b.report("tax_summary", "from=2026-01-01&to=2026-01-31");
        same(b.figure(tax, "Tax to pay", 3), 1050);
        var cash = b.report("cash_flow", "from=2026-01-01&to=2026-01-31");
        same(b.figure(cash, "at the start", 1), 20000);
        same(b.figure(cash, "Customers", 1), 10350);
        same(b.figure(cash, "at the end", 1), 28850);
        var statement = b.report("statement", "contact=" + shop + "&from=2026-01-01&to=2026-01-31");
        same(Books.number(statement.get("rows").get(statement.get("rows").size() - 1).get("values").get(6)), 2300);
        b.check();
        // Each figure opens to its entries.
        assertThat(profit.get("rows").get(1).get("link").asString()).startsWith("/reports/accounting.general_ledger?account=");
        assertThat(b.owner.download("GET", "/api/reports/accounting.trial_balance/file?format=csv&on=2026-01-31", null).body()).asString().contains("1020 Bank account");
        assertThat(b.owner.download("GET", "/api/reports/accounting.trial_balance/file?format=xlsx", null).statusCode()).isEqualTo(200);
    }

    @Test
    void theBooksStayRightWhateverHappens() {
        var b = new Books(signUp("Random"));
        b.owner.put("/api/accounting/settings", Map.of("paymentDays", 30, "roundTo", 1, "reminderDays", List.of())).ok();
        var random = new Random(7);
        var contacts = List.of(customer(b, "One"), customer(b, "Two"));
        var taxes = List.of(b.tax("VAT 15%"), b.tax("VAT 7.5%"), b.tax("VAT exempt"));
        var payments = new ArrayList<String[]>();
        for (int i = 0; i < 60; i++) {
            boolean sales = random.nextBoolean();
            var contact = contacts.get(random.nextInt(2));
            var date = LocalDate.of(2026, 7, 1).plusDays(random.nextInt(90)).toString();
            var type = sales ? INVOICE : BILL;
            switch (random.nextInt(5)) {
                case 0, 1, 2 -> {
                    var lines = new ArrayList<Map<String, Object>>();
                    for (int l = 0; l <= random.nextInt(3); l++) {
                        var line = line(BigDecimal.valueOf(random.nextInt(1, 99999), 2), taxes.get(random.nextInt(3)));
                        line.put("quantity", BigDecimal.valueOf(random.nextInt(1, 9999), 3));
                        line.put("discount", random.nextInt(0, 30));
                        lines.add(line);
                    }
                    var doc = bill(contact, date, "R" + i, lines);
                    doc.put("taxIncluded", random.nextBoolean());
                    doc.put("kind", random.nextInt(4) == 0 ? "CREDIT" : "NORMAL");
                    b.post(type, doc);
                }
                case 3 -> {
                    var open = b.owner.post("/api/records/" + type + "/find", Map.of("filters", List.of(Map.of("field", "state", "operator", "is", "value", "OPEN"), Map.of("field", "kind", "operator", "is", "value", "NORMAL"),
                            Map.of("field", "contactId", "operator", "is", "value", contact)))).ok().body().get("rows");
                    var parts = new ArrayList<Object>();
                    var sum = BigDecimal.ZERO;
                    for (var doc : open) {
                        var amount = Books.number(doc.get("values").get("balance"));
                        if (random.nextBoolean()) amount = amount.divide(BigDecimal.valueOf(2), 2, java.math.RoundingMode.DOWN).max(new BigDecimal("0.01"));
                        parts.add(doc.get("id").asString());
                        parts.add(amount);
                        sum = sum.add(amount);
                    }
                    var payment = sales ? RECEIPT : PAYMENT;
                    payments.add(new String[] {payment, b.post(payment, pay(b, contact, date, sum.add(BigDecimal.valueOf(random.nextInt(1, 500))), parts.toArray()))});
                }
                default -> {
                    if (payments.isEmpty()) continue;
                    var chosen = payments.remove(random.nextInt(payments.size()));
                    b.act(chosen[0], chosen[1], "reverse").ok();
                }
            }
        }
        b.check();
        for (var type : List.of(INVOICE, BILL)) {
            var table = type.equals(INVOICE) ? "accounting.invoice" : "accounting.bill";
            assertThat(everything().sql("SELECT count(*)::int FROM " + table + " d LEFT JOIN accounting.open_item o ON o.source_id = d.id WHERE d.company_id = ? AND d.state <> 'DRAFT' AND d.balance <> coalesce(o.balance, 0)")
                    .param(b.owner.companyId()).query(Integer.class).single()).isZero();
        }
        assertThat(everything().sql("""
                SELECT count(*)::int FROM accounting.open_item o WHERE company_id = ? AND balance <> amount
                    - (SELECT coalesce(sum(s.amount), 0) FROM accounting.settlement s WHERE undone_at IS NULL AND o.id IN (owed_id, paid_id))""").param(b.owner.companyId()).query(Integer.class).single()).isZero();
    }

    @Test
    void postedEntriesNeverChangeAndClosedMonthsStayClosed() {
        var b = new Books(signUp("Closed"));
        var shop = customer(b, "Shop");
        var bank = b.account("1020");
        var equity = b.account("3000");
        List<Map<String, Object>> lines = List.of(Map.of("accountId", bank, "debit", 100), Map.of("accountId", equity, "credit", 100));
        var entry = b.post(ENTRY, Map.of("date", "2026-02-10", "lines", lines));
        b.owner.put("/api/records/" + ENTRY + "/" + entry, Map.of("version", 2, "values", Map.of("description", "x"))).is(422);
        b.owner.post("/api/records/" + ENTRY + "/" + entry + "/archive").is(409);
        var company = b.owner.companyId();
        for (var sql : List.of("UPDATE accounting.entry SET date = date + 1", "UPDATE accounting.entry_line SET debit = debit + 1 WHERE debit > 0", "DELETE FROM accounting.entry_line",
                "INSERT INTO accounting.entry_line (company_id, parent_id, position, account_id, debit) SELECT company_id, parent_id, 9, account_id, 5 FROM accounting.entry_line LIMIT 1")) {
            assertThatThrownBy(() -> change(company, sql)).hasMessageContaining("never changes");
        }
        assertThatThrownBy(() -> change(company, "DELETE FROM accounting.entry")).hasMessageContaining("permission denied");
        var lopsided = b.add(ENTRY, Map.of("date", "2026-02-10", "lines", List.of(Map.of("accountId", bank, "debit", 100), Map.of("accountId", equity, "credit", 90))));
        b.act(ENTRY, lopsided, "post").is(422);
        assertThatThrownBy(() -> change(company, "UPDATE accounting.entry SET state = 'POSTED' WHERE state = 'DRAFT'")).hasMessageContaining("does not balance");

        b.owner.post("/api/accounting/months/close", Map.of("month", "2026-02")).is(409);
        b.owner.post("/api/records/" + ENTRY + "/" + lopsided + "/archive").ok();
        b.owner.post("/api/accounting/months/close", Map.of("month", "2026-02")).ok();
        b.owner.post("/api/accounting/months/close", Map.of("month", "2099-01")).is(422);
        var late = b.add(INVOICE, doc(shop, "2026-02-28", List.of(line(5))));
        b.act(INVOICE, late, "post").is(422);
        assertThatThrownBy(() -> change(company, "WITH e AS (SELECT 1) UPDATE accounting.settings SET locked_until = NULL; INSERT INTO accounting.entry (company_id, date, journal, state) VALUES ('" + company + "', '2026-02-01', 'GENERAL', 'POSTED')")).hasMessageContaining("Add the lines");
        // Reversing something in a closed month happens today instead.
        b.act(ENTRY, entry, "reverse").ok();
        b.act(ENTRY, entry, "reverse").is(409);
        same(b.figure(b.report("trial_balance", "on=2026-02-28"), "1020 Bank account", 1), 100);

        b.owner.post("/api/roles", Map.of("name", "Closer", "permissions", Map.of("accounting.books.close", "ALL"))).ok();
        var closer = addMember(b.owner, "Closer");
        closer.post("/api/accounting/months/open", Map.of("month", "2026-02")).is(403);
        closer.get("/api/reports/accounting.trial_balance").is(403);
        closer.get("/api/accounting/months").ok();
        b.owner.post("/api/accounting/months/open", Map.of("month", "2026-02")).ok();
        b.act(INVOICE, late, "post").ok();
        b.check();
    }

    @Test
    void monthCloseFindsDraftsOlderThanTheFirstPostedEntry() {
        var b = new Books(signUp("Review the close"));
        var customer = customer(b, "Buying office");
        var older = b.add(INVOICE, doc(customer, "2026-01-10", List.of(line(30))));
        b.post(INVOICE, doc(customer, "2026-02-15", List.of(line(90))));
        b.add(INVOICE, doc(customer, "2026-03-03", List.of(line(40))));
        var months = "/api/accounting/months";
        var close = Map.of("month", "2026-02");
        assertThat(b.owner.post(months + "/close", close).is(409).body().toString()).contains("One document");
        var step = b.add("accounting.close_step", Map.of("name", "Review carryover", "assigneeId", b.owner.me().get("userId").asString(), "dueDay", 3, "needed", true));
        b.owner.upload("/api/accounting/bank/" + b.account("1020") + "/import", "bank.csv", "Date,Description,Amount\n2026-01-20,Unmatched,10\n".getBytes()).ok();
        var reviewPath = months + "/2026-02/review";
        var review = b.owner.get(reviewPath).ok().body();
        assertThat(review.get("drafts").asInt()).isEqualTo(1);
        assertThat(review.get("unmatched").asInt()).isEqualTo(1);
        assertThat(review.get("missingRequired").get(0).asString()).contains("Review carryover");
        assertThat(b.owner.get(months).ok().body().valueStream().filter(m -> m.get("month").asString().equals("2026-01")).findFirst().orElseThrow().get("drafts").asInt()).isEqualTo(1);
        addMember(b.owner, "Staff").get(reviewPath).is(403);
        b.owner.post("/api/records/" + INVOICE + "/" + older + "/archive").ok();
        b.owner.post(months + "/close", close).is(409);
        b.owner.post(months + "/2026-02/steps/" + step, Map.of("done", true)).ok();
        assertThat(b.owner.get(reviewPath).ok().body().get("drafts").asInt()).isZero();
        b.owner.post(months + "/close", close).ok();
        same(b.figure(b.report("trial_balance", "on=2026-02-28"), "1100 Customers", 1), 90);
    }

    @Test
    void nothingIsPaidTwiceAndTheRestStaysAsAnAdvance() throws Exception {
        var b = new Books(signUp("Paying"));
        var shop = customer(b, "Shop");
        var invoice = b.post(INVOICE, doc(shop, "2026-03-01", List.of(line(100))));
        assertThat(b.get(INVOICE, invoice).get("dueOn").asString()).isEqualTo("2026-03-11");
        b.owner.post("/api/records/" + RECEIPT, pay(b, shop, "2026-03-02", 500, invoice, 101)).is(422);
        b.owner.post("/api/records/" + RECEIPT, pay(b, customer(b, "Else"), "2026-03-02", 100, invoice, 100)).is(422);
        var receipts = new ArrayList<String>();
        for (int i = 0; i < 6; i++) receipts.add(b.add(RECEIPT, pay(b, shop, "2026-03-02", 150, invoice, 100)));
        try (var pool = Executors.newFixedThreadPool(6)) {
            var tries = receipts.stream().map(r -> pool.submit(() -> b.act(RECEIPT, r, "post").status())).toList();
            int posted = 0;
            for (var t : tries) if (t.get() == 200) posted++;
            assertThat(posted).isEqualTo(1);
        }
        assertThat(b.get(INVOICE, invoice).get("state").asString()).isEqualTo("PAID");
        var second = b.post(INVOICE, doc(shop, "2026-03-05", List.of(line(70))));
        var view = b.owner.get("/api/accounting/open/" + INVOICE + "/" + second).ok().body();
        var advance = view.get("choices").get(0);
        same(Books.number(advance.get("balance")), 50);
        var match = Map.of("owed", view.get("item").get("id").asString(), "paid", advance.get("id").asString(), "amount", 50);
        b.owner.post("/api/accounting/settle", match).ok();
        b.owner.post("/api/accounting/settle", match).is(422);
        same(Books.number(b.get(INVOICE, second).get("balance")), 20);
        var paidBy = b.owner.get("/api/accounting/open/" + INVOICE + "/" + second).ok().body().get("settled").get(0);
        // Reversing the payment opens both invoices again.
        b.act(RECEIPT, paidBy.get("sourceId").asString(), "reverse").ok();
        same(Books.number(b.get(INVOICE, invoice).get("balance")), 100);
        same(Books.number(b.get(INVOICE, second).get("balance")), 70);
        assertThat(b.get(INVOICE, invoice).get("state").asString()).isEqualTo("OPEN");
        b.check();
    }

    @Test
    void taxIsWithheldAtTheRateOfTheDay() {
        var b = new Books(signUp("Withholding"));
        var maker = customer(b, "Maker");
        var rent = b.add("accounting.withholding", Map.of("name", "Own rule", "rates", List.of(Map.of("startsOn", "2026-01-01", "percent", 5), Map.of("startsOn", "2026-07-01", "percent", 10))));
        var bill = b.post(BILL, bill(maker, "2026-06-01", "W1", List.of(line(1000, b.tax("VAT 15%")))));
        var values = new HashMap<String, Object>(Map.of("contactId", maker, "date", "2026-06-30", "accountId", b.account("1020"), "withholdingId", rent, "lines", List.of(Map.of("documentId", bill))));
        var id = b.post(PAYMENT, values);
        same(Books.number(b.get(PAYMENT, id).get("withheld")), 50);
        same(Books.number(b.get(PAYMENT, id).get("amount")), 1100);
        assertThat(b.get(BILL, bill).get("state").asString()).isEqualTo("PAID");
        same(b.figure(b.report("trial_balance", "on=2026-06-30"), "(TDS)", 2), 50);
        b.act(PAYMENT, id, "reverse").ok();
        values.put("date", "2026-07-01");
        same(Books.number(b.get(PAYMENT, b.add(PAYMENT, values)).get("withheld")), 100);
        b.check();
    }

    @Test
    void theSameBillIsNoticedAndPaymentRunsNeedASecondPerson() {
        var b = new Books(signUp("Runs"));
        var maker = customer(b, "Maker");
        var other = customer(b, "Other");
        var one = b.post(BILL, bill(maker, "2026-04-01", "X-9", List.of(line(100))));
        var twin = bill(maker, "2026-04-02", "x-9", List.of(line(100)));
        assertThat(b.owner.post("/api/records/" + BILL, twin).is(422).body().get("fields").get("reference").asString()).contains("already entered");
        twin.put("sameReferenceOk", true);
        b.post(BILL, twin);
        b.post(BILL, bill(other, "2026-04-02", "X-9", List.of(line(30))));
        var all = new HashMap<String, Object>();
        for (var p : List.of("accounting.payment_run.view", "accounting.payment_run.create", "accounting.payment_run.edit", "accounting.payment_run.approve", "accounting.bill.view", "accounting.account.view",
                "accounting.supplier_payment.create", "accounting.supplier_payment.post", "accounting.supplier_payment.view", "contacts.contact.view")) all.put(p, "ALL");
        b.owner.post("/api/roles", Map.of("name", "Payer", "permissions", all)).ok();
        var maker1 = addMember(b.owner, "Payer");
        var checker = addMember(b.owner, "Payer");
        var run = maker1.post("/api/records/accounting.payment_run", Map.of("accountId", b.account("1020"), "date", "2026-04-20", "dueUntil", "2026-05-30")).ok().body().get("id").asString();
        same(Books.number(b.get("accounting.payment_run", run).get("total")), 230);
        maker1.post("/api/records/accounting.payment_run/" + run + "/actions/approve").is(403);
        // The list for the bank has only accounts somebody checked.
        var account = b.owner.post("/api/records/contacts.bank_account", Map.of("contactId", maker, "accountName", "=Maker", "accountNumber", "0012345", "bank", "City", "checkedHow", "Called")).ok().body().get("id").asString();
        var list = "/api/accounting/payment-runs/" + run + "/bank-list";
        assertThat(b.owner.get(list).ok().body().get("lines").valueStream().allMatch(l -> l.get("account").isNull())).isTrue();
        b.owner.post("/api/records/contacts.bank_account/" + account + "/actions/approve").ok();
        assertThat(b.owner.get(list).ok().body().get("lines").get(0).get("account").get("number").asString()).isEqualTo("0012345");
        assertThat(maker1.get(list).ok().body().get("lines").get(0).get("account").isNull()).isTrue();
        maker1.get(list + ".csv").is(403);
        assertThat(new String(b.owner.download("GET", list + ".csv", null).body(), java.nio.charset.StandardCharsets.UTF_8)).contains("\"'=Maker\",\"0012345\",\"City\"").doesNotContain("Other");
        checker.post("/api/records/accounting.payment_run/" + run + "/actions/approve").ok();
        assertThat(b.get(BILL, one).get("state").asString()).isEqualTo("PAID");
        assertThat(b.owner.post("/api/records/" + PAYMENT + "/find", Map.of()).ok().body().get("total").asInt()).isEqualTo(2);
        b.check();
    }

    @Test
    void openingBalancesAreCheckedBeforeAnythingIsSaved() {
        var b = new Books(signUp("Opening"));
        customer(b, "Old Shop");
        var path = "/api/accounting/opening?date=2026-01-01&save=";
        var bad = "Account code,Contact,Reference,Due date,Debit,Credit\n1020,,,,\"1,000\",\n1100,Nobody,INV-7,2025-12-01,50,\n9999,,,,,5\n";
        var preview = b.owner.upload(path + "false", "a.csv", bad.getBytes()).ok().body();
        assertThat(preview.get("problem").asString()).contains("fixing");
        assertThat(preview.get("lines").get(1).get("problem").asString()).contains("contact");
        b.owner.upload(path + "true", "a.csv", bad.getBytes()).is(422);
        var good = "Account code,Contact,Reference,Due date,Debit,Credit\n1020,,,,1000,\n1100,old shop,INV-7,2025-12-01,50,\n3000,,,,,1050\n";
        b.owner.upload(path + "true", "a.csv", good.getBytes()).ok();
        var ageing = b.report("ageing", "side=CUSTOMER&on=2026-01-10");
        same(b.figure(ageing, "Old Shop", 3), 50);
        b.check();
    }

    @Test
    void bankLinesAreMatchedOnceAndNeverImportedTwice() {
        var b = new Books(signUp("Bank"));
        var shop = customer(b, "Shop");
        var bank = b.account("1020");
        var path = "/api/accounting/bank/";
        b.post("accounting.cash_entry", Map.of("direction", "SPENT", "date", "2026-05-03", "bankId", bank, "accountId", b.account("6100"), "description", "Rent", "amount", 80));
        var invoice = b.post(INVOICE, doc(shop, "2026-05-01", List.of(line(200))));
        var file = "My bank\nDate,Details,Money out,Money in\n04/05/2026,RENT,80.00,\n05/05/2026,SHOP,,200.00\n06/05/2026,FEE,2.50,\n06/05/2026,FEE,2.50,\n";
        var preview = b.owner.upload(path + bank + "/preview", "s.csv", file.getBytes()).ok().body();
        assertThat(preview.get("transactions").asInt()).isEqualTo(4);
        assertThat(preview.get("from").asString()).isEqualTo("2026-05-04");
        assertThat(preview.get("to").asString()).isEqualTo("2026-05-06");
        same(Books.number(preview.get("inflow")), 200);
        same(Books.number(preview.get("outflow")), 85);
        var invalid = (file + "07/05/2026,ERROR,invalid,\n").getBytes();
        b.owner.upload(path + bank + "/preview", "s.csv", invalid).is(422);
        b.owner.upload(path + bank + "/import", "s.csv", invalid).is(422);
        signUp("Separate bank company").upload(path + bank + "/preview", "s.csv", file.getBytes()).is(404);
        assertThat(b.owner.get(path + bank).ok().body().get("waiting").asInt()).isZero();
        assertThat(b.owner.upload(path + bank + "/import", "s.csv", file.getBytes()).ok().body().get("added").asInt()).isEqualTo(4);
        assertThat(b.owner.upload(path + bank + "/import", "s.csv", (file + "07/05/2026,NEW,1,\n").getBytes()).ok().body().get("known").asInt()).isEqualTo(4);
        var view = b.owner.get(path + bank).ok().body();
        assertThat(view.get("waiting").asInt()).isEqualTo(5);
        var lines = view.get("lines");
        var rent = lines.get(0).get("suggestions").get(0);
        assertThat(rent.get("type").asString()).isEqualTo(ENTRY);
        var match = Map.of("type", ENTRY, "id", rent.get("id").asString());
        b.owner.post(path + "lines/" + lines.get(0).get("id").asString() + "/match", match).ok();
        b.owner.post(path + "lines/" + lines.get(2).get("id").asString() + "/match", match).is(409);
        assertThat(lines.get(1).get("suggestions").get(0).get("id").asString()).isEqualTo(invoice);
        b.owner.post(path + "lines/" + lines.get(1).get("id").asString() + "/match", Map.of("type", INVOICE, "id", invoice)).ok();
        assertThat(b.get(INVOICE, invoice).get("state").asString()).isEqualTo("PAID");
        for (int i = 2; i < 5; i++) b.owner.post(path + "lines/" + lines.get(i).get("id").asString() + "/record", Map.of("accountId", b.account("6900"))).ok();
        var done = b.owner.get(path + bank).ok().body();
        same(Books.number(done.get("books")), 114);
        same(Books.number(done.get("statement")), 114);
        assertThat(done.get("entries")).isEmpty();
        b.check();
    }

    @Test
    void aBankLineOffersWhatWasChosenForTheSameWordsBefore() {
        var b = new Books(signUp("Remember"));
        var bank = b.account("1020");
        var path = "/api/accounting/bank/";
        b.owner.upload(path + bank + "/import", "a.csv", "Date,Description,Amount\n2026-01-31,Service fee 01/2026,-3\n2026-02-28,Service fee 02/2026,-3\n".getBytes()).ok();
        for (var line : b.owner.get(path + bank).ok().body().get("lines")) {
            assertThat(line.get("before")).isEmpty();
            b.owner.post(path + "lines/" + line.get("id").asString() + "/record", Map.of("accountId", b.account("6900"))).ok();
        }
        b.owner.upload(path + bank + "/import", "b.csv", "Date,Description,Amount\n2026-03-31,SERVICE FEE 03/2026,-4\n2026-03-31,Service fee back,3\n2026-03-31,Service fee 03/2026,4\n".getBytes()).ok();
        var lines = b.owner.get(path + bank).ok().body().get("lines");
        assertThat(lines.get(0).get("before")).hasSize(1);
        assertThat(lines.get(0).get("before").get(0).get("accountId").asString()).isEqualTo(b.account("6900"));
        assertThat(lines.get(0).get("before").get(0).get("times").asInt()).isEqualTo(2);
        // Other words, or money that goes the other way, are something else.
        assertThat(lines.get(1).get("before")).isEmpty();
        assertThat(lines.get(2).get("before")).isEmpty();
    }

    @Test
    void remindersGoOutOncePerStep() {
        var b = new Books(signUp("Reminders"));
        var shop = customer(b, "Late shop");
        b.owner.put("/api/accounting/settings", Map.of("paymentDays", 30, "reminderDays", List.of(1, 7))).ok();
        b.post(INVOICE, doc(shop, LocalDate.now().minusDays(40).toString(), List.of(line(10))));
        b.post(INVOICE, doc(shop, LocalDate.now().toString(), List.of(line(10))));
        b.owner.daily();
        b.owner.daily();
        assertThat(everything().sql("SELECT count(*)::int FROM platform.job WHERE company_id = ? AND payload->>'subject' LIKE 'Reminder:%'").param(b.owner.companyId()).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void anAccountThatIsStillUsedStaysAsItIs() {
        var b = new Books(signUp("Used accounts"));
        var account = Fill.add(b.owner, "accounting.account", Map.of("code", "1595", "name", "Machines worn off", "kind", "FIXED_ASSET"));
        var category = Fill.add(b.owner, "assets.category", Map.of("name", "Machines", "method", "NONE", "depreciationAccountId", account));
        var path = "/api/records/accounting.account/" + account;
        assertThat(b.owner.put(path, Map.of("version", 1, "values", Map.of("kind", "PAYABLE"))).is(422).body().toString()).contains("already in use");
        assertThat(b.owner.post(path + "/archive").is(409).body().toString()).contains("still used by");
        b.owner.post("/api/records/assets.category/" + category + "/archive").ok();
        b.owner.post(path + "/archive").ok();
    }

    @Test
    void itemsChooseTheirAccounts() {
        var b = new Books(signUp("Item accounts"));
        var shop = customer(b, "Shop");
        var piece = b.add("catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var food = b.add("catalogue.category", Map.of("name", "Food"));
        var snacks = b.add("catalogue.category", Map.of("name", "Snacks", "parentId", food));
        var chips = b.add("catalogue.item", Map.of("name", "Chips", "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "salesPrice", 25, "categoryId", snacks, "taxGroupId", b.tax("VAT 15%")));
        var foodSales = b.add("accounting.account", Map.of("code", "4100", "name", "Food sales", "kind", "INCOME"));
        b.add("accounting.item_accounts", Map.of("categoryId", food, "salesAccountId", foodSales));
        b.post(INVOICE, doc(shop, "2026-07-02", List.of(new HashMap<>(Map.of("itemId", chips, "quantity", 4)))));
        var trial = b.report("trial_balance", "on=2026-07-31");
        same(b.figure(trial, "Food sales", 2), 100);
        same(b.figure(trial, "Customers", 1), 115);
        b.owner.put("/api/records/accounting.account/" + foodSales, Map.of("version", 1, "values", Map.of("kind", "EXPENSE"))).is(422);
    }

    private int change(java.util.UUID company, String sql) {
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> db.execute(sql));
        }
    }

    @Autowired com.modulyard.platform.internal.jobs.JobWorker worker;

    @Test
    void aBudgetIsComparedWithWhatHappened() {
        var owner = signUp("Budget");
        var books = new Books(owner);
        var rent = books.account("6500");
        books.post("accounting.cash_entry", Map.of("direction", "SPENT", "bankId", books.account("1020"), "accountId", rent, "description", "Pens", "date", "2026-02-10", "amount", 150));
        var budget = books.add("accounting.budget", Map.of("name", "Year", "startsOn", "2026-01-01", "endsOn", "2026-12-31", "lines", List.of(Map.of("accountId", rent, "amount", 1200), Map.of("accountId", books.account("4000"), "amount", 6000))));
        owner.post("/api/records/accounting.budget", Map.of("name", "Wrong", "startsOn", "2026-01-01", "endsOn", "2026-12-31", "lines", List.of(Map.of("accountId", books.account("1020"), "amount", 1)))).is(422);
        var report = books.report("budget", "budget=" + budget + "&on=2026-02-28");
        // Two of twelve months: 200 planned, 150 spent.
        same(books.figure(report, "Total costs", 1), 1200);
        same(books.figure(report, "Total costs", 2), 200);
        same(books.figure(report, "Total costs", 3), 150);
        same(books.figure(report, "Total costs", 4), 50);
        same(books.figure(report, "Total income", 4), -1000);
        same(books.figure(report, "Result", 4), -950);
    }

    @Test
    void anInvoiceComesBackByItselfOnceForEachDay() {
        var owner = signUp("Repeat");
        var books = new Books(owner);
        var customer = books.add("contacts.contact", Map.of("name", "Buyer", "kind", "PERSON", "customer", true));
        var first = books.post("accounting.invoice", Map.of("contactId", customer, "date", "2026-01-05", "dueOn", "2026-01-15", "lines", List.of(Map.of("description", "Rent", "price", 100))));
        var today = com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault());
        owner.post("/api/records/accounting.repeat", Map.of("name", "Past", "invoiceId", first, "every", "MONTH", "startsOn", today.minusDays(1).toString())).is(422);
        owner.post("/api/records/accounting.repeat", Map.of("name", "Nothing", "every", "MONTH", "startsOn", today.toString())).is(422);
        var repeat = books.add("accounting.repeat", Map.of("name", "Rent", "invoiceId", first, "every", "WEEK", "startsOn", today.toString(), "endsOn", today.plusDays(8).toString(), "post", true));
        // Two mornings of the same day.
        owner.daily();
        owner.daily();
        worker.runWaiting();
        var made = books.get("accounting.repeat", repeat);
        assertThat(made.get("made")).hasSize(1);
        assertThat(made.get("nextOn").asString()).isEqualTo(today.plusWeeks(1).toString());
        var invoice = books.get("accounting.invoice", made.get("made").get(0).get("invoiceId").asString());
        assertThat(invoice.get("state").asString()).isEqualTo("OPEN");
        assertThat(invoice.get("dueOn").asString()).isEqualTo(today.plusDays(10).toString());
        same(Books.number(invoice.get("total")), 100);
        // A closed month leaves a draft and says so, instead of making nothing.
        everything().sql("UPDATE accounting.repeat SET next_on = ?::date WHERE id = ?::uuid").param(today.toString()).param(repeat).update();
        everything().sql("DELETE FROM accounting.repeat_made WHERE parent_id = ?::uuid").param(repeat).update();
        everything().sql("UPDATE accounting.settings SET locked_until = ?::date WHERE company_id = ?::uuid").param(today.toString()).param(owner.companyId()).update();
        owner.daily();
        worker.runWaiting();
        var draft = books.get("accounting.repeat", repeat).get("made");
        assertThat(draft).hasSize(1);
        assertThat(books.get("accounting.invoice", draft.get(0).get("invoiceId").asString()).get("state").asString()).isEqualTo("DRAFT");
        assertThat(owner.get("/api/notifications").ok().body().toString()).contains("made as a draft");
        books.check();
    }

    @Test
    void aMonthClosesOnlyAfterItsStepsAreSignedOff() {
        var b = new Books(signUp("Month end"));
        b.owner.post("/api/roles", Map.of("name", "Helper", "permissions", Map.of("accounting.close_step.view", "OWN"))).ok();
        var ann = addMember(b.owner, "Helper");
        var annId = ann.me().get("userId").asString();
        var step = "accounting.close_step";
        b.owner.post("/api/records/" + step, Map.of("name", "x", "assigneeId", annId, "dueDay", 31)).is(422);
        var cash = b.add(step, Map.of("name", "Count the cash", "assigneeId", annId, "dueDay", 3, "needed", true));
        var bank = b.add(step, Map.of("name", "Match the bank", "assigneeId", b.owner.me().get("userId").asString(), "dueDay", 5, "needed", true));
        b.add(step, Map.of("name", "Tidy up", "assigneeId", annId, "dueDay", 9, "needed", false));
        var steps = "/api/accounting/months/2026-02/steps";
        assertThat(b.owner.get(steps).ok().body()).hasSize(3);
        // Others see and tick only what is theirs.
        assertThat(ann.get(steps).ok().body()).hasSize(2);
        ann.post(steps + "/" + bank, Map.of("done", true)).is(404);
        ann.get("/api/accounting/months").is(403);
        assertThat(b.owner.post("/api/accounting/months/close", Map.of("month", "2026-02")).is(409).body().toString()).contains("Count the cash").contains("Match the bank").doesNotContain("Tidy up");
        ann.post(steps + "/" + cash, Map.of("done", true, "note", "120.50 in the drawer")).ok();
        ann.post(steps + "/" + cash, Map.of("done", true)).ok();
        b.owner.post(steps + "/" + bank, Map.of("done", true)).ok();
        b.owner.post(steps + "/" + bank, Map.of("done", false)).ok();
        b.owner.post("/api/accounting/months/close", Map.of("month", "2026-02")).is(409);
        b.owner.post(steps + "/" + bank, Map.of("done", true)).ok();
        b.owner.post("/api/accounting/months/close", Map.of("month", "2026-02")).ok();
        // What was signed off stays as it was.
        ann.post(steps + "/" + cash, Map.of("done", false)).is(409);
        var kept = b.owner.get(steps).ok().body();
        assertThat(kept).hasSize(2);
        assertThat(kept.get(0).get("note").asString()).isEqualTo("120.50 in the drawer");
        ann.post("/api/accounting/months/2099-01/steps/" + cash, Map.of("done", true)).is(422);
    }

    @Test
    void aChequeSettlesTheDebtButTheBankMovesOnlyWhenItPays() throws Exception {
        var owner = signUp("Cheques");
        var books = new Books(owner);
        String customer = books.add("contacts.contact", Map.of("name", "Late Ltd", "kind", "PERSON", "customer", true)), supplier = books.add("contacts.contact", Map.of("name", "Paper Ltd", "kind", "PERSON", "supplier", true));
        var today = com.modulyard.platform.Today.in(java.time.ZoneId.of("Asia/Dhaka"));
        var invoice = books.post("accounting.invoice", Map.of("contactId", customer, "date", "2026-01-05", "lines", List.of(Map.of("description", "Rent", "price", 100))));
        String bank = books.account("1020"), in = "accounting.cheque_in", out = "accounting.cheque_out";
        var values = Map.<String, Object>of("contactId", customer, "chequeNo", "0042", "bankName", "City Bank", "date", "2026-01-10", "chequeDate", "2026-02-10", "lines", List.of(Map.of("documentId", invoice)));
        var cheque = books.post(in, values);
        owner.post("/api/records/" + in, values).is(422);
        assertThat(books.get("accounting.invoice", invoice).get("state").asString()).isEqualTo("PAID");
        assertThat(balance(books, "1020")).isZero();
        assertThat(balance(books, "1045")).isEqualByComparingTo("100");

        // It needs an account to be paid into, and a day the bank could have paid.
        books.act(in, cheque, "clear").is(409);
        change(owner, in, cheque, Map.of("bankId", bank, "clearedOn", "2026-02-01")).is(422);
        change(owner, in, cheque, Map.of("amount", 90)).is(422);
        change(owner, in, cheque, Map.of("bankId", bank, "clearedOn", "2026-02-12")).ok();
        books.act(in, cheque, "clear").ok();
        assertThat(balance(books, "1020")).isEqualByComparingTo("100");
        assertThat(balance(books, "1045")).isZero();
        assertThat(books.get("accounting.invoice", invoice).get("balance").asDouble()).isZero();

        // The bank takes it back. The customer owes the money again, and may hand the same cheque in again.
        books.act(in, cheque, "bounce").ok();
        books.act(in, cheque, "bounce").is(409);
        assertThat(balance(books, "1020")).isZero();
        assertThat(books.get("accounting.invoice", invoice).get("state").asString()).isEqualTo("OPEN");
        var again = books.post(in, values);
        books.act(in, again, "cancel").ok();

        // A cheque of ours for next month is money that will leave, and its number is used up.
        var bill = books.post("accounting.bill", Map.of("contactId", supplier, "date", "2026-01-05", "reference", "P-1", "lines", List.of(Map.of("description", "Paper", "price", 60, "accountId", books.account("6500")))));
        var ours = Map.<String, Object>of("contactId", supplier, "chequeNo", "777", "bankId", bank, "chequeDate", today.plusDays(20).toString(), "lines", List.of(Map.of("documentId", bill)));
        var given = books.post(out, ours);
        books.act(out, given, "clear").is(409);
        assertThat(balance(books, "2045")).isEqualByComparingTo("-60");
        assertThat(books.report("cash_forecast", "weeks=4").toString()).contains("Cheques");
        books.act(out, given, "cancel").ok();
        assertThat(balance(books, "2045")).isZero();
        owner.post("/api/records/" + out, ours).is(422);
        assertThat(books.get("accounting.bill", bill).get("state").asString()).isEqualTo("OPEN");
        books.check();
    }

    private static Answer change(Browser who, String type, String id, Map<String, Object> values) {
        return who.put("/api/records/" + type + "/" + id, Map.of("version", who.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", values));
    }

    private static BigDecimal balance(Books books, String code) {
        return everything().sql("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id WHERE e.state = 'POSTED' AND a.code = ? AND a.company_id = ?")
                .params(code, books.owner.companyId()).query(BigDecimal.class).single();
    }

    @Test
    void theBankKeepsMoneyForAGuaranteeAndGivesItBack() {
        var b = new Books(signUp("Guarantee"));
        var type = "accounting.guarantee";
        var values = new java.util.HashMap<String, Object>(Map.of("name", "Machine from China", "contactId", customer(b, "Maker"), "bankName", "City", "direction", "GIVEN", "kind", "LETTER", "amount", 1000, "startsOn", LocalDate.now().toString(), "margin", 200, "fee", 15));
        b.owner.post("/api/records/" + type, values).is(422);
        values.put("bankId", b.account("1020"));
        var id = b.add(type, values);
        java.util.function.Function<String, BigDecimal> holds = code -> everything().sql("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id WHERE a.code = ? AND a.company_id = (SELECT company_id FROM accounting.guarantee WHERE id = ?::uuid)").params(code, id).query(BigDecimal.class).single();
        b.act(type, id, "open").ok();
        same(holds.apply("1250"), 200);
        same(holds.apply("6900"), 15);
        same(holds.apply("1020"), -215);
        var version = b.owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt();
        b.owner.put("/api/records/" + type + "/" + id, Map.of("version", version, "values", Map.of("amount", 900))).is(422);
        b.owner.put("/api/records/" + type + "/" + id, Map.of("version", version, "values", Map.of("endsOn", LocalDate.now().plusDays(5).toString()))).ok();
        b.act(type, id, "returned").ok();
        same(holds.apply("1250"), 0);
        b.act(type, id, "back").ok();
        same(holds.apply("1250"), 200);
        b.act(type, id, "back").ok();
        same(holds.apply("1020"), 0);
        assertThat(b.get(type, id).get("state").asString()).isEqualTo("DRAFT");
        b.check();
    }

    @Test
    void customersFallIntoGroupsByWhatTheyBought() {
        var owner = signUp("Groups");
        var b = new Books(owner);
        var today = java.time.LocalDate.now();
        java.util.function.BiConsumer<String, int[]> buys = (name, daysAgo) -> {
            var contact = Fill.add(owner, "contacts.contact", Map.of("name", name, "kind", "PERSON", "customer", true));
            for (int i = 1; i < daysAgo.length; i++) {
                var id = Fill.add(owner, "accounting.invoice", Map.of("contactId", contact, "date", today.minusDays(daysAgo[i]).toString(), "dueOn", today.toString(), "kind", "NORMAL", "lines", List.of(Map.of("description", "Work", "quantity", 1, "price", daysAgo[0], "accountId", b.account("4000")))));
                owner.post("/api/records/accounting.invoice/" + id + "/actions/post").ok();
            }
        };
        buys.accept("Star", new int[] {900, 10, 200, 300});
        buys.accept("Often", new int[] {50, 10, 40, 100});
        buys.accept("Fresh", new int[] {60, 5});
        buys.accept("Quiet", new int[] {70, 150, 180, 200});
        buys.accept("Gone", new int[] {40, 500});
        var rows = owner.get("/api/reports/accounting.customer_groups?on=" + today).ok().body().get("result").get("rows");
        assertThat(rows.valueStream().limit(5).map(r -> r.get("values").get(0).asString() + " " + r.get("values").get(1).asString().split(":")[0]).toList())
                .containsExactly("Star Best", "Often Regular", "Fresh New", "Quiet At risk", "Gone Lost");
    }
}
