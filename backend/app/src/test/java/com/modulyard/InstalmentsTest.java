package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Loans, costs over months, fees for late payment and debts that are given up. The figures are worked out by hand. */
class InstalmentsTest extends IntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired com.modulyard.platform.internal.jobs.JobWorker worker;

    private static final LocalDate TODAY = com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault());

    /** What an account holds: debits above zero. */
    private static void holds(Browser owner, String code, String amount) {
        assertThat(everything().sql("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id WHERE a.company_id = ? AND a.code = ?")
                .params(owner.companyId(), code).query(BigDecimal.class).single()).as(code).isEqualByComparingTo(amount);
    }

    private static void same(tools.jackson.databind.JsonNode value, String expected) { assertThat(Books.number(value)).isEqualByComparingTo(expected); }

    @Test
    void aLoanIsPaidBackByItsPlan() {
        var owner = signUp("Borrower");
        var books = new Books(owner);
        var values = new java.util.HashMap<String, Object>(Map.of("name", "Van", "direction", "BORROWED", "amount", 12000, "percent", 12, "method", "EQUAL", "startsOn", "2026-01-10", "firstOn", "2026-02-10", "payments", 3,
                "bankId", books.account("1020"), "loanAccountId", books.account("2500")));
        values.put("post", true);
        var loan = books.add("accounting.loan", values);
        // Seen before it starts. 12,000 × 1% ÷ (1 − 1.01⁻³) = 4,080.27, and the last payment takes the rounding.
        var plan = books.get("accounting.loan", loan).get("lines");
        assertThat(plan).hasSize(3);
        for (var row : List.of(List.of("4080.27", "3960.27", "120.00", "8039.73"), List.of("4080.27", "3999.87", "80.40", "4039.86"), List.of("4080.26", "4039.86", "40.40", "0"))) {
            var line = plan.get(List.of("8039.73", "4039.86", "0").indexOf(row.get(3)));
            same(line.get("payment"), row.get(0));
            same(line.get("principal"), row.get(1));
            same(line.get("interest"), row.get(2));
            same(line.get("rest"), row.get(3));
        }
        holds(owner, "2500", "0");
        books.act("accounting.loan", loan, "pay").is(409);
        books.act("accounting.loan", loan, "start").ok();
        holds(owner, "2500", "-12000");
        holds(owner, "1020", "12000");
        // February is closed, so its payment lands on the first open day.
        everything().sql("UPDATE accounting.settings SET locked_until = '2026-02-28' WHERE company_id = ?").param(owner.companyId()).update();
        owner.daily();
        owner.daily();
        worker.runWaiting();
        var paid = books.get("accounting.loan", loan);
        assertThat(paid.get("state").asString()).isEqualTo("DONE");
        assertThat(paid.get("lines").get(0).get("paidOn").asString()).isEqualTo("2026-03-01");
        assertThat(paid.get("lines").get(2).get("paidOn").asString()).isEqualTo("2026-04-10");
        holds(owner, "2500", "0");
        holds(owner, "6960", "240.80");
        holds(owner, "1020", "-240.80");
        books.check();
    }

    @Test
    void moneyLentCanBeRepaidEarly() {
        var owner = signUp("Lender");
        var books = new Books(owner);
        var values = new java.util.HashMap<String, Object>(Map.of("name", "Sister company", "direction", "LENT", "amount", 10000, "percent", 10, "method", "INTEREST", "startsOn", TODAY.minusDays(20).toString(), "firstOn", TODAY.plusDays(5).toString(),
                "payments", 6, "bankId", books.account("1020"), "loanAccountId", books.account("2500")));
        owner.post("/api/records/accounting.loan", values).is(422);
        values.put("loanAccountId", books.account("1200"));
        var loan = books.add("accounting.loan", values);
        books.act("accounting.loan", loan, "start").ok();
        holds(owner, "1200", "10000");
        // The forecast knows the payment of 83.33 next week.
        assertThat(books.report("cash_forecast", "weeks=4").toString()).contains("Loan payments").contains("83.33");
        books.act("accounting.loan", loan, "repay").ok();
        // 10,000 × 10% × 20 ÷ 365
        holds(owner, "4910", "-54.79");
        holds(owner, "1200", "0");
        var done = books.get("accounting.loan", loan);
        assertThat(done.get("state").asString()).isEqualTo("DONE");
        assertThat(done.get("lines")).hasSize(1);
        var staff = addMember(owner, "Staff");
        staff.get("/api/records/accounting.loan/" + loan).is(403);
        books.check();
    }

    @Test
    void aCostReachesTheMonthsItBelongsTo() {
        var owner = signUp("Insured");
        var books = new Books(owner);
        var days = books.add("accounting.spread", Map.of("name", "Insurance", "kind", "COST", "amount", 365, "accountId", books.account("6500"), "date", "2026-01-05", "startsOn", "2026-01-16", "months", 12, "byDays", true));
        var parts = books.get("accounting.spread", days).get("lines");
        assertThat(parts).hasSize(13);
        assertThat(java.util.List.of(parts.get(0).get("amount").asDouble(), parts.get(1).get("amount").asDouble(), parts.get(12).get("amount").asDouble())).containsExactly(16.0, 28.0, 15.0);
        var old = books.add("accounting.spread", Map.of("name", "Licence", "kind", "COST", "amount", 1000, "accountId", books.account("6500"), "date", "2026-01-05", "startsOn", "2026-01-15", "months", 3));
        books.act("accounting.spread", old, "start").ok();
        var lines = books.get("accounting.spread", old).get("lines");
        same(lines.get(0).get("amount"), "333.33");
        same(lines.get(2).get("amount"), "333.34");
        assertThat(lines.get(1).get("date").asString()).isEqualTo("2026-02-28");
        // Moved out and counted again: the year holds nothing more than before, and nothing waits.
        assertThat(books.get("accounting.spread", old).get("state").asString()).isEqualTo("DONE");
        holds(owner, "1240", "0");
        holds(owner, "6500", "0");

        var income = books.add("accounting.spread", Map.of("name", "Yearly service", "kind", "INCOME", "amount", 1200, "accountId", books.account("4000"), "date", TODAY.toString(), "startsOn", TODAY.withDayOfMonth(1).plusMonths(1).toString(), "months", 12));
        owner.post("/api/records/accounting.spread", Map.of("name", "Wrong", "kind", "INCOME", "amount", 1, "accountId", books.account("6500"), "date", TODAY.toString(), "startsOn", TODAY.toString(), "months", 1)).is(422);
        books.act("accounting.spread", income, "start").ok();
        holds(owner, "2210", "-1200");
        holds(owner, "4000", "1200");
        owner.daily();
        worker.runWaiting();
        holds(owner, "2210", "-1200");
        books.act("accounting.spread", income, "finish").ok();
        holds(owner, "2210", "0");
        holds(owner, "4000", "0");
        books.check();
    }

    @Test
    void lateInvoicesCostAFeeAndCanBeGivenUp() {
        var owner = signUp("Patient");
        var books = new Books(owner);
        var customer = books.add("contacts.contact", Map.of("name", "Slow payer", "kind", "PERSON", "customer", true));
        var invoice = books.post("accounting.invoice", Map.of("contactId", customer, "date", TODAY.minusDays(70).toString(), "dueOn", TODAY.minusDays(40).toString(), "lines", List.of(Map.of("description", "Work", "price", 500))));
        owner.daily();
        worker.runWaiting();
        assertThat(fees(owner)).isEmpty();
        owner.put("/api/accounting/settings", Map.of("paymentDays", 30, "lateFeePercent", 200)).is(422);
        owner.put("/api/accounting/settings", Map.of("paymentDays", 30, "lateFeePercent", 2, "lateFeeDays", 5, "lateFeePost", true)).ok();
        owner.daily();
        owner.daily();
        worker.runWaiting();
        // Only the fee for this month, although two could have been asked, and none on the fee itself.
        assertThat(fees(owner)).hasSize(1);
        var note = books.get("accounting.invoice", fees(owner).getFirst());
        same(note.get("total"), "10");
        assertThat(note.get("state").asString()).isEqualTo("OPEN");
        assertThat(note.get("againstId").asString()).isEqualTo(invoice);
        holds(owner, "4920", "-10");

        books.act("accounting.invoice", invoice, "write_off").ok();
        books.act("accounting.invoice", invoice, "write_off").is(409);
        assertThat(books.get("accounting.invoice", invoice).get("state").asString()).isEqualTo("PAID");
        holds(owner, "6970", "500");
        holds(owner, "1100", "10");
        books.check();
    }

    @Test
    void aPlanLetsACustomerPayInParts() {
        var owner = signUp("Parts");
        var books = new Books(owner);
        var today = com.modulyard.platform.Today.in(java.time.ZoneId.of("Asia/Dhaka"));
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Buyer", "kind", "PERSON", "customer", true, "email", "parts@example.test"));
        owner.put("/api/accounting/settings", Map.of("paymentDays", 30, "reminderDays", List.of(1), "lateFeePercent", 2, "lateFeePost", true)).ok();
        var invoice = books.post("accounting.invoice", Map.of("contactId", customer, "date", today.minusDays(90).toString(), "dueOn", today.minusDays(60).toString(), "lines", List.of(Map.of("description", "Work", "price", 100))));
        owner.post("/api/records/accounting.payment_plan", Map.of("invoiceId", invoice)).is(422);
        var plan = Fill.add(owner, "accounting.payment_plan", Map.of("invoiceId", invoice, "parts", 3, "firstOn", today.minusDays(40).toString()));
        var lines = books.get("accounting.payment_plan", plan).get("lines");
        same(lines.get(0).get("amount"), "33.33");
        same(lines.get(2).get("amount"), "33.34");
        books.act("accounting.payment_plan", plan, "start").ok();
        books.act("accounting.payment_plan", plan, "start").is(409);
        owner.put("/api/records/accounting.payment_plan/" + plan, Map.of("version", 2, "values", Map.of("parts", 2))).is(422);

        // Two parts have passed. The third is no debt yet, and a plan has no late fees.
        assertThat(late(owner)).isEqualByComparingTo("66.66");
        owner.daily();
        worker.runWaiting();
        assertThat(fees(owner)).isEmpty();
        assertThat(everything().sql("SELECT payload::text FROM platform.job WHERE company_id = ? AND payload::text LIKE '%parts@example.test%'").param(owner.companyId()).query(String.class).list()).singleElement().asString().contains("66.66");

        var paid = books.post("accounting.receipt", Map.of("contactId", customer, "accountId", books.account("1020"), "amount", 70, "lines", List.of(Map.of("documentId", invoice, "amount", 70))));
        assertThat(late(owner)).isZero();
        same(books.get("accounting.payment_plan", plan).get("rest"), "30");
        assertThat(books.get("accounting.payment_plan", plan).get("nextOn").asString()).isEqualTo(lines.get(2).get("date").asString());

        books.act("accounting.payment_plan", plan, "end").ok();
        assertThat(late(owner)).isEqualByComparingTo("30");
        var second = Fill.add(owner, "accounting.payment_plan", Map.of("invoiceId", invoice, "lines", List.of(Map.of("date", today.plusDays(5).toString(), "amount", 10), Map.of("date", today.plusDays(9).toString(), "amount", 20))));
        books.act("accounting.payment_plan", second, "start").ok();
        books.post("accounting.receipt", Map.of("contactId", customer, "accountId", books.account("1020"), "amount", 30, "lines", List.of(Map.of("documentId", invoice, "amount", 30))));
        assertThat(books.get("accounting.payment_plan", second).get("state").asString()).isEqualTo("DONE");
        owner.post("/api/records/accounting.payment_plan", Map.of("invoiceId", invoice, "parts", 2, "firstOn", today.toString())).is(422);
        books.check();
    }

    private static java.math.BigDecimal late(Browser owner) {
        return everything().sql("SELECT coalesce(sum(p.amount), 0) FROM accounting.open_item o CROSS JOIN LATERAL accounting.parts_of(o) p WHERE o.company_id = ? AND o.owed AND p.due_on < current_date").param(owner.companyId()).query(java.math.BigDecimal.class).single();
    }

    @Test
    void aReserveBooksOnlyWhatChanged() {
        var owner = signUp("Reserve");
        var books = new Books(owner);
        var today = com.modulyard.platform.Today.in(java.time.ZoneId.of("Asia/Dhaka"));
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Buyer", "kind", "PERSON", "customer", true));
        var old = books.post("accounting.invoice", Map.of("contactId", customer, "date", today.minusDays(200).toString(), "dueOn", today.minusDays(150).toString(), "lines", List.of(Map.of("description", "Work", "price", 100))));
        books.post("accounting.invoice", Map.of("contactId", customer, "date", today.toString(), "dueOn", today.plusDays(10).toString(), "lines", List.of(Map.of("description", "Work", "price", 1000))));
        var first = Fill.add(owner, "accounting.debt_reserve", Map.of("notDue", 1, "lateMore", 50, "date", today.minusDays(1).toString()));
        same(books.get("accounting.debt_reserve", first).get("total"), "50");
        books.act("accounting.debt_reserve", first, "post").ok();
        holds(owner, "1190", "-50");
        holds(owner, "6972", "50");
        // The percents of the last time are taken over.
        var second = Fill.add(owner, "accounting.debt_reserve", Map.of("date", today.toString()));
        same(books.get("accounting.debt_reserve", second).get("change"), "10");
        books.act("accounting.invoice", old, "write_off").ok();
        books.act("accounting.debt_reserve", second, "post").ok();
        holds(owner, "1190", "-10");
        books.act("accounting.debt_reserve", first, "cancel").is(409);
        books.act("accounting.debt_reserve", second, "cancel").ok();
        holds(owner, "1190", "-50");
        books.check();
    }

    private static List<String> fees(Browser owner) {
        return everything().sql("SELECT invoice_id::text FROM accounting.late_fee WHERE company_id = ?").param(owner.companyId()).query(String.class).list();
    }
}
