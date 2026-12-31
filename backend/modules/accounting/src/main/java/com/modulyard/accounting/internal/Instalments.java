package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.*;
import static java.math.BigDecimal.ZERO;

import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Ledger.Line;
import com.modulyard.platform.Actor;
import com.modulyard.platform.CashAhead;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Loans, costs and income spread over months, and fees for paying late: all that reaches the books bit by bit. */
@Component
class Instalments implements Daily, CashAhead {

    private static final BigDecimal YEAR = BigDecimal.valueOf(1200);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Ledger ledger;
    private final Jobs jobs;
    private final Notifications notifications;
    private final Company.Current companies;

    Instalments(DSLContext db, ObjectProvider<Records> records, Ledger ledger, Jobs jobs, Notifications notifications, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.jobs = jobs;
        this.notifications = notifications;
        this.companies = companies;
    }

    private int decimals() { return Company.decimals(companies.get().currencyCode()); }

    /** The day itself, or the first open day when the books are closed for it. */
    private LocalDate open(LocalDate day) {
        var closed = db.fetchOne("SELECT locked_until FROM accounting.settings FOR SHARE");
        return closed == null || closed.get(0) == null || day.isAfter(closed.get(0, LocalDate.class)) ? day : closed.get(0, LocalDate.class).plusDays(1);
    }

    private void kind(Draft d, String field, String... kinds) {
        if (d.get(field) == null) return;
        var found = db.fetchSingle("SELECT kind FROM accounting.account WHERE id = ?::uuid", d.get(field)).get(0, String.class);
        if (!List.of(kinds).contains(found)) d.problem(field, "This kind of account does not fit here.");
    }

    // ---- loans

    record Part(LocalDate date, BigDecimal payment, BigDecimal principal, BigDecimal interest, BigDecimal rest) {}

    /** One payment a month. Interest for a month is a twelfth of the yearly rate, on what is still owed. */
    static List<Part> plan(BigDecimal amount, BigDecimal percent, String method, LocalDate first, int payments, int decimals) {
        var rate = percent.divide(YEAR, MathContext.DECIMAL64);
        var same = switch (method) {
            case "EQUAL" -> rate.signum() == 0 ? amount.divide(BigDecimal.valueOf(payments), decimals, RoundingMode.HALF_UP)
                    : amount.multiply(rate).divide(BigDecimal.ONE.subtract(BigDecimal.ONE.divide(BigDecimal.ONE.add(rate).pow(payments, MathContext.DECIMAL64), MathContext.DECIMAL64)), decimals, RoundingMode.HALF_UP);
            case "PRINCIPAL" -> amount.divide(BigDecimal.valueOf(payments), decimals, RoundingMode.HALF_UP);
            default -> ZERO;
        };
        var plan = new ArrayList<Part>();
        var rest = amount;
        for (int i = 0; i < payments; i++) {
            var interest = rest.multiply(rate).setScale(decimals, RoundingMode.HALF_UP);
            // The last payment takes whatever rounding left over.
            var principal = i == payments - 1 ? rest : (method.equals("EQUAL") ? same.subtract(interest) : same).max(ZERO).min(rest);
            rest = rest.subtract(principal);
            plan.add(new Part(first.plusMonths(i), principal.add(interest), principal, interest, rest));
        }
        return plan;
    }

    void checkLoan(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        d.setIfEmpty("balance", ZERO);
        boolean borrowed = "BORROWED".equals(d.get("direction"));
        kind(d, "bankId", "BANK");
        kind(d, "loanAccountId", borrowed ? new String[] {"LONG_LIABILITY", "CURRENT_LIABILITY"} : new String[] {"CURRENT_ASSET", "FIXED_ASSET"});
        kind(d, "interestAccountId", borrowed ? new String[] {"EXPENSE"} : new String[] {"OTHER_INCOME", "INCOME"});
        var amount = d.number("amount");
        var percent = d.number("percent");
        if (amount != null && amount.signum() <= 0) d.problem("amount", "This must be more than zero.");
        if (amount != null && amount.stripTrailingZeros().scale() > decimals()) d.problem("amount", "Use at most " + decimals() + " digits after the point.");
        if (percent != null && (percent.signum() < 0 || percent.compareTo(HUNDRED) > 0)) d.problem("percent", "Use between 0 and 100.");
        if (d.get("payments") instanceof Integer n && (n < 1 || n > 600)) d.problem("payments", "Use between 1 and 600.");
        if (d.date("startsOn") != null && d.date("firstOn") != null && !d.date("firstOn").isAfter(d.date("startsOn"))) d.problem("firstOn", "This must be after the day of the loan.");
        if (!d.problems().isEmpty() || amount == null || percent == null || d.get("method") == null || d.date("firstOn") == null || !(d.get("payments") instanceof Integer count)) return;
        // Shown before anything reaches the books.
        d.set("lines", plan(amount, percent, d.text("method"), d.date("firstOn"), count, decimals()).stream().map(p -> {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("date", p.date());
            line.put("payment", p.payment());
            line.put("principal", p.principal());
            line.put("interest", p.interest());
            line.put("rest", p.rest());
            return line;
        }).toList());
    }

    void startLoan(Rec loan) {
        boolean borrowed = loan.text("direction").equals("BORROWED");
        var values = new HashMap<String, Object>();
        if (loan.get("interestAccountId") == null) values.put("interestAccountId", borrowed ? ledger.accountOrAdd("LOAN_INTEREST", "6960", "Interest on loans", "EXPENSE") : ledger.accountOrAdd("LOAN_INCOME", "4910", "Interest received", "OTHER_INCOME"));
        // What was in the books before, such as from opening balances, is not entered twice.
        if (!loan.yes("inBooks")) {
            var amount = borrowed ? loan.number("amount") : loan.number("amount").negate();
            values.put("entryId", ledger.post(new Ledger.Posting(loan.date("startsOn"), "CASH", (borrowed ? "Loan received: " : "Loan given: ") + loan.text("name"), new Ledger.Source(LOAN, loan.id(), loan.text("name")),
                    List.of(Line.of(loan.link("bankId"), amount), Line.of(loan.link("loanAccountId"), amount.negate())), List.of())));
        }
        values.put("state", "RUNNING");
        values.put("balance", loan.number("amount"));
        values.put("nextOn", loan.date("firstOn"));
        records.getObject().set(LOAN, loan.id(), values, "started");
    }

    /** Books one payment, and says whether there is another. */
    private void pay(Rec loan, UUID line, LocalDate day, BigDecimal principal, BigDecimal interest, BigDecimal rest) {
        boolean borrowed = loan.text("direction").equals("BORROWED");
        var date = open(day);
        var bank = principal.add(interest);
        var entry = ledger.post(new Ledger.Posting(date, "CASH", "Payment for " + loan.text("name"), new Ledger.Source(LOAN, loan.id(), loan.text("name")),
                List.of(Line.of(loan.link("loanAccountId"), borrowed ? principal : principal.negate()), Line.of(loan.link("interestAccountId"), borrowed ? interest : interest.negate()),
                        Line.of(loan.link("bankId"), borrowed ? bank.negate() : bank)), List.of()));
        db.execute("UPDATE accounting.loan_line SET paid_on = ?::date, entry_id = ?::uuid WHERE id = ?::uuid", date, entry, line);
        var next = db.fetchSingle("SELECT min(date) FROM accounting.loan_line WHERE parent_id = ?::uuid AND paid_on IS NULL", loan.id()).get(0, LocalDate.class);
        var values = new HashMap<String, Object>();
        values.put("balance", rest);
        values.put("nextOn", next);
        if (next == null) values.put("state", "DONE");
        records.getObject().set(LOAN, loan.id(), values, "payment booked");
    }

    void payNext(Rec loan, boolean onItsDay) {
        var line = db.fetchSingle("SELECT id, date, principal, interest, rest FROM accounting.loan_line WHERE parent_id = ?::uuid AND paid_on IS NULL ORDER BY position LIMIT 1", loan.id());
        var due = line.get(1, LocalDate.class);
        var today = companies.get().today();
        pay(loan, line.get(0, UUID.class), !onItsDay && due.isAfter(today) ? today : due, line.get(2, BigDecimal.class), line.get(3, BigDecimal.class), line.get(4, BigDecimal.class));
    }

    /** Pays everything that is left today, with interest for the days since the last payment. */
    void repay(Rec loan) {
        var today = companies.get().today();
        var last = db.fetchSingle("SELECT max(date) FROM accounting.loan_line WHERE parent_id = ?::uuid AND paid_on IS NOT NULL", loan.id()).get(0, LocalDate.class);
        var since = last == null ? loan.date("startsOn") : last;
        if (loan.date("nextOn").isBefore(today)) throw Problem.conflict("Book the payment of " + companies.get().date(loan.date("nextOn")) + " first.");
        var rest = loan.number("balance");
        var interest = rest.multiply(loan.number("percent")).multiply(BigDecimal.valueOf(Math.max(ChronoUnit.DAYS.between(since, today), 0))).divide(BigDecimal.valueOf(36500), decimals(), RoundingMode.HALF_UP);
        var first = db.fetchSingle("SELECT id FROM accounting.loan_line WHERE parent_id = ?::uuid AND paid_on IS NULL ORDER BY position LIMIT 1", loan.id()).get(0, UUID.class);
        db.execute("DELETE FROM accounting.loan_line WHERE parent_id = ?::uuid AND paid_on IS NULL AND id <> ?::uuid", loan.id(), first);
        db.execute("UPDATE accounting.loan_line SET date = ?::date, payment = ?, principal = ?, interest = ?, rest = 0 WHERE id = ?::uuid", today, rest.add(interest), rest, interest, first);
        pay(loan, first, today, rest, interest, ZERO);
    }

    // ---- costs and income over months

    void checkSpread(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        d.setIfEmpty("balance", ZERO);
        boolean cost = "COST".equals(d.get("kind"));
        kind(d, "accountId", cost ? new String[] {"EXPENSE", "COST_OF_SALES"} : new String[] {"INCOME", "OTHER_INCOME"});
        kind(d, "waitingId", cost ? new String[] {"CURRENT_ASSET"} : new String[] {"CURRENT_LIABILITY", "LONG_LIABILITY"});
        var amount = d.number("amount");
        if (amount != null && amount.signum() <= 0) d.problem("amount", "This must be more than zero.");
        if (amount != null && amount.stripTrailingZeros().scale() > decimals()) d.problem("amount", "Use at most " + decimals() + " digits after the point.");
        if (d.get("months") instanceof Integer n && (n < 1 || n > 240)) d.problem("months", "Use between 1 and 240.");
        if (d.yes("isWaiting") && d.get("waitingId") == null) d.problem("waitingId", "Choose the account it is on now.");
        if (d.date("date") != null && d.date("startsOn") != null && d.date("startsOn").with(TemporalAdjusters.lastDayOfMonth()).isBefore(d.date("date"))) d.problem("startsOn", "The first month cannot end before the day it was billed.");
        if (!d.problems().isEmpty() || amount == null || d.date("startsOn") == null || !(d.get("months") instanceof Integer months)) return;
        var lines = new ArrayList<Map<String, Object>>();
        if (d.yes("byDays")) {
            LocalDate first = d.date("startsOn"), end = first.plusMonths(months);
            long all = ChronoUnit.DAYS.between(first, end);
            var counted = ZERO;
            for (var from = first; from.isBefore(end); from = from.withDayOfMonth(1).plusMonths(1)) {
                var last = from.with(TemporalAdjusters.lastDayOfMonth());
                var next = last.plusDays(1).isBefore(end) ? last.plusDays(1) : end;
                // A running total, so the parts add up to all of it.
                var upTo = amount.multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(first, next))).divide(BigDecimal.valueOf(all), decimals(), RoundingMode.HALF_UP);
                lines.add(new LinkedHashMap<>(Map.of("date", last, "amount", upTo.subtract(counted))));
                counted = upTo;
            }
            d.set("lines", lines);
            return;
        }
        var each = amount.divide(BigDecimal.valueOf(months), decimals(), RoundingMode.HALF_UP);
        var rest = amount;
        for (int i = 0; i < months; i++) {
            var part = i == months - 1 ? rest : each.min(rest);
            rest = rest.subtract(part);
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("date", d.date("startsOn").withDayOfMonth(1).plusMonths(i).with(TemporalAdjusters.lastDayOfMonth()));
            line.put("amount", part);
            lines.add(line);
        }
        d.set("lines", lines);
    }

    void startSpread(Rec spread) {
        boolean cost = spread.text("kind").equals("COST");
        var values = new HashMap<String, Object>();
        var waiting = spread.link("waitingId");
        if (waiting == null) values.put("waitingId", waiting = cost ? ledger.accountOrAdd("PREPAID", "1240", "Costs paid ahead", "CURRENT_ASSET") : ledger.accountOrAdd("DEFERRED", "2210", "Income received ahead", "CURRENT_LIABILITY"));
        if (!spread.yes("isWaiting")) values.put("entryId", move(spread, waiting, spread.date("date"), spread.number("amount").negate(), "Spread over months: "));
        values.put("state", "RUNNING");
        values.put("balance", spread.number("amount"));
        values.put("nextOn", spread.lines("lines").getFirst().get("date"));
        records.getObject().set(SPREAD, spread.id(), values, "started");
        count(records.getObject().lock(SPREAD, spread.id()), companies.get().today());
    }

    /** Above zero goes to the account for costs or income, below zero comes back from there. */
    private UUID move(Rec spread, UUID waiting, LocalDate day, BigDecimal amount, String what) {
        var signed = spread.text("kind").equals("COST") ? amount : amount.negate();
        return ledger.post(new Ledger.Posting(open(day), "GENERAL", what + spread.text("name"), new Ledger.Source(SPREAD, spread.id(), spread.text("name")),
                List.of(Line.of(spread.link("accountId"), signed).about(null, spread.link("costCentreId")), Line.of(waiting, signed.negate())), List.of()));
    }

    /** Books each month that has ended. */
    private void count(Rec spread, LocalDate today) {
        var rest = spread.number("balance");
        var due = db.fetch("SELECT id, date, amount FROM accounting.spread_line WHERE parent_id = ?::uuid AND entry_id IS NULL AND date <= ?::date ORDER BY position", spread.id(), today);
        for (var line : due) {
            var entry = move(spread, spread.link("waitingId"), line.get(1, LocalDate.class), line.get(2, BigDecimal.class), "Month's part of ");
            db.execute("UPDATE accounting.spread_line SET entry_id = ?::uuid WHERE id = ?::uuid", entry, line.get(0, UUID.class));
            rest = rest.subtract(line.get(2, BigDecimal.class));
        }
        if (!due.isEmpty()) counted(spread, rest);
    }

    private void counted(Rec spread, BigDecimal rest) {
        var values = new HashMap<String, Object>();
        values.put("balance", rest);
        values.put("nextOn", db.fetchSingle("SELECT min(date) FROM accounting.spread_line WHERE parent_id = ?::uuid AND entry_id IS NULL", spread.id()).get(0, LocalDate.class));
        if (rest.signum() == 0) values.put("state", "DONE");
        records.getObject().set(SPREAD, spread.id(), values, "counted");
    }

    /** For example when an insurance is cancelled: what is left counts today. */
    void finishSpread(Rec spread) {
        var today = companies.get().today();
        count(spread, today);
        var rest = records.getObject().get(SPREAD, spread.id()).number("balance");
        if (rest.signum() == 0) return;
        var entry = move(spread, spread.link("waitingId"), today, rest, "The rest of ");
        var first = db.fetchSingle("SELECT id FROM accounting.spread_line WHERE parent_id = ?::uuid AND entry_id IS NULL ORDER BY position LIMIT 1", spread.id()).get(0, UUID.class);
        db.execute("DELETE FROM accounting.spread_line WHERE parent_id = ?::uuid AND entry_id IS NULL AND id <> ?::uuid", spread.id(), first);
        db.execute("UPDATE accounting.spread_line SET date = ?::date, amount = ?, entry_id = ?::uuid WHERE id = ?::uuid", today, rest, entry, first);
        counted(spread, ZERO);
    }

    // ---- fees for paying late

    private void fee(UUID item, LocalDate today) {
        var set = db.fetchSingle("SELECT late_fee_percent, late_fee_days, late_fee_post FROM accounting.settings");
        var o = db.fetchOne("SELECT i.id, i.number, i.contact_id, i.branch_id, o.balance, o.due_on FROM accounting.open_item o JOIN accounting.invoice i ON i.id = o.source_id WHERE o.id = ?::uuid AND o.balance > 0 FOR UPDATE OF o", item);
        var percent = set.get(0, BigDecimal.class);
        if (o == null || percent == null) return;
        int month = month(o.get(5, LocalDate.class).plusDays(set.get(1, Integer.class)), today);
        if (month < 0 || db.fetchOne("SELECT 1 FROM accounting.late_fee WHERE open_item_id = ?::uuid AND month >= ? LIMIT 1", item, month) != null) return;
        var amount = o.get(4, BigDecimal.class).multiply(percent).divide(HUNDRED, decimals(), RoundingMode.HALF_UP);
        if (amount.signum() == 0) return;
        var line = new HashMap<String, Object>(Map.of("description", "Late fee for " + o.get(1) + ": " + percent.stripTrailingZeros().toPlainString() + "% of " + companies.get().money(o.get(4, BigDecimal.class)),
                "quantity", BigDecimal.ONE, "price", amount, "accountId", ledger.accountOrAdd("LATE_FEES", "4920", "Fees for late payment", "OTHER_INCOME")));
        var values = new HashMap<String, Object>(Map.of("kind", "DEBIT", "againstId", o.get(0, UUID.class), "contactId", o.get(2, UUID.class), "date", today, "lines", List.of(line)));
        if (o.get(3) != null) values.put("branchId", o.get(3, UUID.class));
        var note = records.getObject().create(INVOICE, values);
        if (set.get(2, Boolean.class)) records.getObject().act(INVOICE, note, "post");
        db.execute("INSERT INTO accounting.late_fee (company_id, open_item_id, month, invoice_id) VALUES (?::uuid, ?::uuid, ?, ?::uuid)", Actor.current().requireCompany(), item, month, note);
    }

    /** How many whole months ago the first fee was due, or below zero when it is not due yet. */
    private static int month(LocalDate first, LocalDate today) {
        return today.isBefore(first) ? -1 : (int) ChronoUnit.MONTHS.between(first, today);
    }

    /** Takes what a customer will never pay out of the books' debts, as a cost. */
    void writeOff(Rec invoice, com.modulyard.accounting.Settlements settlements) {
        var debt = settlements.of(invoice.id());
        var today = companies.get().today();
        var name = "Bad debt " + invoice.text("number");
        // Tax that counts when the money comes was never due for this part, so it is no cost.
        var taxes = db.fetchSingle("SELECT tax_by_payment FROM accounting.settings").get(0, Boolean.class) ? unpaidTax(debt) : List.<Ledger.Tax>of();
        var tax = taxes.stream().map(Ledger.Tax::tax).reduce(ZERO, BigDecimal::add);
        var entry = ledger.post(new Ledger.Posting(today, "GENERAL", name + ", " + invoice.labels().get("contactId"), null,
                List.of(Line.of(ledger.accountOrAdd("BAD_DEBTS", "6970", "Bad debts", "EXPENSE"), debt.balance().add(tax)).about(name, null), Line.of(ledger.account("TAX_OUT"), tax.negate()).about(name, null),
                        Line.of(ledger.account("RECEIVABLE"), debt.balance().negate()).contact(debt.contact(), today).about(name, null).in(debt.currency(), debt.currency() == null ? null : debt.foreignBalance().negate())), taxes));
        var credit = db.fetchSingle("SELECT id FROM accounting.open_item WHERE entry_id = ?::uuid", entry).get(0, UUID.class);
        settlements.settle(debt.id(), credit, debt.left(), today, true);
    }

    /** The tax in what is still open, with a minus sign. */
    private List<Ledger.Tax> unpaidTax(com.modulyard.accounting.Settlements.Item debt) {
        return db.resultQuery("SELECT t.tax_group_id, t.percent, -round(t.base * o.balance / o.amount, ?), -round(t.tax * o.balance / o.amount, ?) FROM accounting.tax_entry t JOIN accounting.open_item o ON o.entry_id = t.entry_id WHERE o.id = ?::uuid AND t.side = 'SALES'", decimals(), decimals(), debt.id())
                .fetch(r -> new Ledger.Tax("SALES", r.get(0, UUID.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), true));
    }

    // ---- every morning

    static final String KIND = "accounting_instalment";
    record Due(String type, UUID id, LocalDate day) {}

    @Override
    public void run(LocalDate today) {
        db.fetch("SELECT id FROM accounting.loan WHERE state = 'RUNNING' AND archived_at IS NULL AND next_on <= ?::date", today).forEach(r -> jobs.add(KIND, new Due(LOAN, r.get(0, UUID.class), today)));
        db.fetch("SELECT id FROM accounting.spread WHERE state = 'RUNNING' AND archived_at IS NULL AND next_on <= ?::date", today).forEach(r -> jobs.add(KIND, new Due(SPREAD, r.get(0, UUID.class), today)));
        // No fee on a fee: those are debit notes.
        db.fetch("""
                SELECT o.id FROM accounting.open_item o JOIN accounting.invoice i ON i.id = o.source_id AND i.kind = 'NORMAL' CROSS JOIN accounting.settings s
                 WHERE o.side = 'CUSTOMER' AND o.owed AND o.balance > 0 AND s.late_fee_percent IS NOT NULL AND o.due_on + s.late_fee_days <= ?::date
                   AND NOT EXISTS (SELECT 1 FROM accounting.payment_plan p WHERE p.open_item_id = o.id AND p.state = 'RUNNING')""", today).forEach(r -> jobs.add(KIND, new Due("fee", r.get(0, UUID.class), today)));
    }

    @Component
    static class Booker implements Jobs.Handler<Due> {
        private final Instalments instalments;
        private final TransactionTemplate transaction;
        Booker(Instalments instalments, TransactionTemplate transaction) { this.instalments = instalments; this.transaction = transaction; }
        @Override public String kind() { return KIND; }
        @Override public Class<Due> payloadType() { return Due.class; }
        @Override public void run(Due due) {
            try {
                transaction.executeWithoutResult(s -> instalments.book(due));
            } catch (Problem e) {
                if (!due.type().equals("fee")) transaction.executeWithoutResult(s -> instalments.tell(due.type(), due.id(), " could not be booked: " + e.getMessage()));
            }
        }
    }

    private void book(Due due) {
        if (due.type().equals("fee")) {
            fee(due.id(), due.day());
            return;
        }
        var record = records.getObject().lock(due.type(), due.id());
        if (!record.text("state").equals("RUNNING") || record.date("nextOn").isAfter(due.day())) return;
        if (due.type().equals(SPREAD)) count(record, due.day());
        else if (!record.yes("post")) {
            // Told once, on the day. After that the list shows it as late.
            if (record.date("nextOn").equals(due.day())) tell(LOAN, due.id(), " has a payment today. Book it when the money has moved.");
        } else while (record.text("state").equals("RUNNING") && !record.date("nextOn").isAfter(due.day())) {
            payNext(record, true);
            record = records.getObject().get(LOAN, due.id());
        }
    }

    private void tell(String type, UUID id, String what) {
        var record = records.getObject().get(type, id);
        if (record.get("ownerId") instanceof UUID owner) notifications.remind(Notifications.Kind.ALERT, List.of(owner), "\"" + record.text("name") + "\"" + what, type, id);
    }

    // ---- the cash forecast

    @Override public String title() { return "Loan payments"; }
    @Override public String permission() { return LOAN + ".view"; }

    @Override
    public List<Expected> until(LocalDate today, LocalDate last) {
        return db.fetch("SELECT greatest(p.date, ?::date), sum(CASE l.direction WHEN 'LENT' THEN p.payment ELSE -p.payment END) FROM accounting.loan l JOIN accounting.loan_line p ON p.parent_id = l.id WHERE l.state = 'RUNNING' AND l.archived_at IS NULL AND p.paid_on IS NULL AND p.date <= ?::date GROUP BY 1",
                today, last).map(r -> new Expected(r.get(0, LocalDate.class), r.get(1, BigDecimal.class)));
    }
}
