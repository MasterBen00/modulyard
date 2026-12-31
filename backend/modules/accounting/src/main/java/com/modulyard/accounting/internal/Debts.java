package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.DEBT_RESERVE;
import static com.modulyard.accounting.Accounting.ENTRY;
import static com.modulyard.accounting.Accounting.INVOICE;
import static com.modulyard.accounting.Accounting.PAYMENT_PLAN;
import static java.math.BigDecimal.ZERO;

import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Customers who pay in parts, and a reserve for those who may never pay. */
@Component
class Debts {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final List<String> RATES = List.of("notDue", "late30", "late60", "late90", "lateMore");
    private static final List<String> AGES = List.of("Not due yet", "1 to 30 days late", "31 to 60 days late", "61 to 90 days late", "More than 90 days late");

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Ledger> ledger;
    private final ObjectProvider<Settlements> settlements;
    private final Company.Current companies;

    Debts(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Ledger> ledger, ObjectProvider<Settlements> settlements, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.settlements = settlements;
        this.companies = companies;
    }

    private int decimals() { return Company.decimals(companies.get().currencyCode()); }

    // ---- paying in parts

    void checkPlan(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        if (d.get("invoiceId") == null) return;
        var invoice = db.fetchSingle("SELECT number, contact_id, balance, state, kind FROM accounting.invoice WHERE id = ?::uuid", d.get("invoiceId"));
        var open = invoice.get(2, BigDecimal.class);
        if (!"OPEN".equals(invoice.get(3)) || "CREDIT".equals(invoice.get(4)) || open == null || open.signum() <= 0) {
            d.problem("invoiceId", "Choose an invoice that is posted and not paid yet.");
            return;
        }
        d.set("name", "Plan for " + invoice.get(0));
        d.set("contactId", invoice.get(1));
        d.set("amount", open);
        d.set("rest", open);
        var lines = d.lines("lines");
        boolean again = d.before() != null && (!java.util.Objects.equals(d.get("parts"), d.before().get("parts")) || !java.util.Objects.equals(d.get("every"), d.before().get("every")) || !java.util.Objects.equals(d.get("firstOn"), d.before().get("firstOn")));
        if (lines.isEmpty() || again) {
            if (!(d.get("parts") instanceof Integer n) || d.date("firstOn") == null) {
                if (d.get("parts") == null) d.problem("parts", "Say how many parts, or add them yourself below.");
                if (d.date("firstOn") == null) d.problem("firstOn", "Say when the first part is due.");
                return;
            }
            if (n < 2 || n > 120) {
                d.problem("parts", "Use between 2 and 120.");
                return;
            }
            var part = open.divide(BigDecimal.valueOf(n), decimals(), RoundingMode.DOWN);
            if (part.signum() == 0) {
                d.problem("parts", "The parts would be too small.");
                return;
            }
            var made = new ArrayList<Map<String, Object>>();
            for (int i = 0; i < n; i++) {
                var day = switch (d.text("every")) {
                    case "WEEK" -> d.date("firstOn").plusWeeks(i);
                    case "TWO_WEEKS" -> d.date("firstOn").plusWeeks(2L * i);
                    default -> d.date("firstOn").plusMonths(i);
                };
                made.add(new HashMap<>(Map.of("date", day, "amount", i == n - 1 ? open.subtract(part.multiply(BigDecimal.valueOf(n - 1))) : part)));
            }
            d.set("lines", made);
            lines = d.lines("lines");
        }
        var sum = ZERO;
        LocalDate first = null, before = null;
        for (int i = 0; i < lines.size(); i++) {
            var amount = (BigDecimal) lines.get(i).get("amount");
            var date = (LocalDate) lines.get(i).get("date");
            if (amount == null || date == null) return;
            if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > decimals()) d.problem("lines." + i + ".amount", "Enter an amount above zero.");
            if (before != null && !date.isAfter(before)) d.problem("lines." + i + ".date", "This must be after the part before it.");
            if (first == null) first = date;
            before = date;
            sum = sum.add(amount);
        }
        if (sum.compareTo(open) != 0) d.problem("lines", "The parts add up to " + companies.get().money(sum) + ", and " + companies.get().money(open) + " is open.");
        d.set("nextOn", first);
    }

    void start(Rec plan) {
        var item = db.fetchOne("SELECT id, due_on, balance FROM accounting.open_item WHERE source_id = ?::uuid AND owed ORDER BY id LIMIT 1 FOR UPDATE", plan.get("invoiceId"));
        if (item == null || item.get(2, BigDecimal.class).compareTo(plan.number("amount")) != 0) throw Problem.conflict("Something was paid since. Save the plan again, so the parts fit what is open now.");
        if (db.fetchOne("SELECT 1 FROM accounting.payment_plan WHERE open_item_id = ?::uuid AND state = 'RUNNING' LIMIT 1", item.get(0)) != null) throw Problem.conflict("This invoice has a plan already.");
        records.getObject().set(PAYMENT_PLAN, plan.id(), Map.of("state", "RUNNING", "dueBefore", item.get(1, LocalDate.class)), "started");
        db.execute("UPDATE accounting.payment_plan SET open_item_id = ?::uuid WHERE id = ?::uuid", item.get(0), plan.id());
        // Moves the day to pay to the first part.
        db.execute("UPDATE accounting.open_item SET balance = balance WHERE id = ?::uuid", item.get(0));
    }

    /** They did not keep to it: the whole rest is due as it was at first. */
    void end(Rec plan) {
        records.getObject().set(PAYMENT_PLAN, plan.id(), Map.of("state", "ENDED"), "ended");
        db.execute("UPDATE accounting.open_item SET due_on = ?::date WHERE id = (SELECT open_item_id FROM accounting.payment_plan WHERE id = ?::uuid)", plan.date("dueBefore"), plan.id());
    }

    // ---- the reserve

    void checkReserve(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        if (d.isNew()) {
            // Like the last time, as nothing here says what is right for your customers.
            var last = db.fetchOne("SELECT not_due, late30, late60, late90, late_more FROM accounting.debt_reserve WHERE state = 'POSTED' ORDER BY date DESC, id DESC LIMIT 1");
            for (int i = 0; i < RATES.size(); i++) d.setIfEmpty(RATES.get(i), last == null ? ZERO : last.get(i, BigDecimal.class));
        }
        for (var rate : RATES) if (d.number(rate) == null) d.set(rate, ZERO);
            else if (d.number(rate).signum() < 0 || d.number(rate).compareTo(HUNDRED) > 0) d.problem(rate, "Use between 0 and 100.");
        if (d.date("date") == null || !d.problems().isEmpty()) return;
        if (d.date("date").isAfter(companies.get().today())) {
            d.problem("date", "This day has not come yet.");
            return;
        }
        d.set("name", "Reserve on " + companies.get().date(d.date("date")));
        count(d.date("date"), RATES.stream().map(d::number).toList()).forEach(d::set);
    }

    private Map<String, Object> count(LocalDate day, List<BigDecimal> rates) {
        var owed = db.fetchSingle("""
                SELECT coalesce(sum(open) FILTER (WHERE late <= 0), 0), coalesce(sum(open) FILTER (WHERE late BETWEEN 1 AND 30), 0), coalesce(sum(open) FILTER (WHERE late BETWEEN 31 AND 60), 0), coalesce(sum(open) FILTER (WHERE late BETWEEN 61 AND 90), 0), coalesce(sum(open) FILTER (WHERE late > 90), 0)
                  FROM (SELECT d.day - o.due_on AS late, o.amount - coalesce((SELECT sum(s.amount) FROM accounting.settlement s WHERE s.undone_at IS NULL AND s.date <= d.day AND s.owed_id = o.id), 0) AS open
                          FROM accounting.open_item o JOIN accounting.entry e ON e.id = o.entry_id CROSS JOIN (SELECT ?::date AS day) d
                         WHERE o.side = 'CUSTOMER' AND o.owed AND greatest(o.date, e.date) <= d.day) x""", day);
        var lines = new ArrayList<Map<String, Object>>();
        var total = ZERO;
        for (int i = 0; i < AGES.size(); i++) {
            var open = owed.get(i, BigDecimal.class);
            var amount = open.multiply(rates.get(i)).divide(HUNDRED, decimals(), RoundingMode.HALF_UP);
            total = total.add(amount);
            lines.add(new HashMap<>(Map.of("age", AGES.get(i), "owed", open, "percent", rates.get(i), "amount", amount)));
        }
        var before = db.fetchSingle("SELECT coalesce(sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' WHERE l.account_id = ?::uuid AND e.date <= ?::date", account(), day).get(0, BigDecimal.class);
        return Map.of("lines", lines, "total", total, "before", before, "change", total.subtract(before));
    }

    private UUID account() { return ledger.getObject().accountOrAdd("DEBT_RESERVE", "1190", "Reserve for doubtful debts", "CURRENT_ASSET"); }

    void post(Rec r) {
        // Counted again, as invoices may have been paid since it was saved.
        var values = new HashMap<>(count(r.date("date"), RATES.stream().map(r::number).toList()));
        var change = (BigDecimal) values.get("change");
        if (change.signum() != 0) values.put("entryId", ledger.getObject().post(new Ledger.Posting(r.date("date"), "GENERAL", r.text("name") + " for doubtful debts", new Ledger.Source(DEBT_RESERVE, r.id(), r.text("name")),
                List.of(Ledger.Line.of(ledger.getObject().accountOrAdd("DEBT_RESERVE_COST", "6972", "Change in the reserve for doubtful debts", "EXPENSE"), change), Ledger.Line.of(account(), change.negate())), List.of())));
        values.put("state", "POSTED");
        records.getObject().set(DEBT_RESERVE, r.id(), values, "posted");
    }

    void cancel(Rec r) {
        if (db.fetchOne("SELECT 1 FROM accounting.debt_reserve WHERE state = 'POSTED' AND (date, id) > (?::date, ?::uuid) LIMIT 1", r.date("date"), r.id()) != null) throw Problem.conflict("A later reserve builds on this one. Cancel that first, or make a new one.");
        if (r.get("entryId") != null) ledger.getObject().reverse(r.link("entryId"), r.date("date"), settlements.getObject());
        records.getObject().set(DEBT_RESERVE, r.id(), Map.of("state", "CANCELLED"), "cancelled");
    }

    @Configuration
    static class Types {

        @Bean
        RecordType paymentPlan(Debts debts) {
            return new RecordType(PAYMENT_PLAN, "Payment plan", "Payment plans", "accounting.payment_plan", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("invoiceId", "Invoice", INVOICE).asRequired(), Field.link("contactId", "Customer", Contacts.CONTACT).asReadOnly(),
                    Field.choice("state", "State", "DRAFT", "Draft", "RUNNING", "Running", "DONE", "Paid", "ENDED", "Ended early").asReadOnly(), Field.of("parts", "Number of parts", Kind.WHOLE_NUMBER).hiddenInList(),
                    Field.choice("every", "One part each", "WEEK", "Week", "TWO_WEEKS", "Two weeks", "MONTH", "Month").startingWith("MONTH").asRequired().hiddenInList(), Field.of("firstOn", "First part on", Kind.DATE).hiddenInList(),
                    Field.lines("lines", "Parts. Left empty, they are made equal", "accounting.payment_plan_line", Field.of("date", "Pay by", Kind.DATE).asRequired(), Field.of("amount", "Amount", Kind.MONEY).asRequired()),
                    Field.of("amount", "Open at the start", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("rest", "Still to pay", Kind.MONEY).asReadOnly(), Field.of("nextOn", "Next part by", Kind.DATE).asReadOnly(), Field.of("dueBefore", "Day to pay without the plan", Kind.DATE).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("nextOn").beforeSave(debts::checkPlan).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("The customer has this plan. End it, then make another one."))
                    .beforeArchive(r -> { if (r.is("state", "RUNNING")) throw Problem.conflict("End the plan first."); }).printed(r -> "Payment plan", r -> r.is("state", "DRAFT") ? "Draft" : null, "dueBefore", "note", "every", "parts", "firstOn")
                    .action(new Action("start", "Start", INVOICE + ".post", true, r -> r.is("state", "DRAFT"), debts::start))
                    .action(new Action("end", "End early: all of it is due", INVOICE + ".post", true, r -> r.is("state", "RUNNING"), debts::end));
        }

        @Bean
        RecordType debtReserve(Debts debts) {
            return new RecordType(DEBT_RESERVE, "Reserve for doubtful debts", "Reserves for doubtful debts", "accounting.debt_reserve", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.of("date", "Day", Kind.DATE).startingWith("TODAY").asRequired(),
                    Field.choice("state", "State", "DRAFT", "Draft", "POSTED", "In the books", "CANCELLED", "Cancelled").asReadOnly(), Field.of("notDue", "% of what is not due yet", Kind.DECIMAL).hiddenInList(), Field.of("late30", "% of 1 to 30 days late", Kind.DECIMAL).hiddenInList(),
                    Field.of("late60", "% of 31 to 60 days late", Kind.DECIMAL).hiddenInList(), Field.of("late90", "% of 61 to 90 days late", Kind.DECIMAL).hiddenInList(), Field.of("lateMore", "% of more than 90 days late", Kind.DECIMAL).hiddenInList(),
                    Field.lines("lines", "How it is counted", "accounting.debt_reserve_line", Field.text("age", "Invoices"), Field.of("owed", "Open", Kind.MONEY), Field.of("percent", "%", Kind.DECIMAL), Field.of("amount", "Reserve", Kind.MONEY)).asReadOnly(),
                    Field.of("total", "Reserve needed", Kind.MONEY).asReadOnly(), Field.of("before", "In the books before", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("change", "To book", Kind.MONEY).asReadOnly(),
                    Field.link("entryId", "Journal entry", ENTRY).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-date").beforeSave(debts::checkReserve).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This is in the books, so it stays as it is."))
                    .action(new Action("post", "Put in the books", ENTRY + ".post", true, r -> r.is("state", "DRAFT"), debts::post))
                    .action(new Action("cancel", "Cancel", ENTRY + ".post", true, r -> r.is("state", "POSTED"), debts::cancel));
        }
    }
}
