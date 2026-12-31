package com.modulyard.accounting.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.platform.reports.Report.Answers;
import com.modulyard.platform.reports.Report.Result;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Every figure is added up from posted entries, never from a stored total. */
@Configuration
class Reports {

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field ON = Field.of("on", "On", Kind.DATE);
    private static final Field SIDE = Field.choice("side", "Who", "CUSTOMER", "Customers", "SUPPLIER", "Suppliers");
    private static final String RESULT_KINDS = "('INCOME', 'OTHER_INCOME', 'COST_OF_SALES', 'EXPENSE')";

    private final DSLContext db;
    private final Company.Current companies;
    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.accounting.BudgetCheck> budgets;

    Reports(DSLContext db, Company.Current companies, org.springframework.beans.factory.ObjectProvider<com.modulyard.accounting.BudgetCheck> budgets) {
        this.budgets = budgets;
        this.db = db;
        this.companies = companies;
    }

    private static Report report(String name, String title, String about, List<Field> questions, Function<Answers, Result> make) {
        return new Report("accounting." + name, title, about, AccountingTypes.REPORTS, questions, make);
    }

    private static String ledger(UUID account, LocalDate from, LocalDate to) {
        return "/reports/accounting.general_ledger?account=" + account + "&from=" + from + "&to=" + to;
    }

    private static String entry(UUID id) {
        return "/r/" + Accounting.ENTRY + "/" + id;
    }

    /** @param balance debit less credit */
    private record Sum(UUID id, String name, String kind, BigDecimal balance) {}

    private List<Sum> sums(LocalDate from, LocalDate to, UUID costCentre) {
        return db.resultQuery("""
                SELECT a.id, a.code || ' ' || a.name, a.kind, sum(coalesce(l.debit, 0) - coalesce(l.credit, 0))
                  FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id
                 WHERE e.state = 'POSTED' AND (?::date IS NULL OR e.date >= ?::date) AND e.date <= ?::date AND (?::uuid IS NULL OR l.cost_centre_id = ?::uuid)
                 GROUP BY a.id ORDER BY a.code
                """, from, from, to, costCentre, costCentre).fetch(r -> new Sum(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class)));
    }

    private LocalDate start() {
        var first = db.fetchSingle("SELECT min(date) FROM accounting.entry WHERE state = 'POSTED'").get(0, LocalDate.class);
        return first == null ? companies.get().today() : first;
    }

    @Bean
    Report trialBalance() {
        return report("trial_balance", "Trial balance", "The balance of every account. Both columns always add up to the same.", List.of(ON), a -> {
            var on = a.date("on");
            var start = start();
            var sheet = sheet(text("Account"), money("Debit"), money("Credit"));
            BigDecimal debit = ZERO, credit = ZERO;
            for (var s : sums(null, on, null)) {
                if (s.balance().signum() == 0) continue;
                if (s.balance().signum() > 0) debit = debit.add(s.balance()); else credit = credit.subtract(s.balance());
                sheet.row(0, ledger(s.id(), start, on), s.name(), s.balance().signum() > 0 ? s.balance() : null, s.balance().signum() < 0 ? s.balance().negate() : null);
            }
            if (debit.compareTo(credit) != 0) sheet.problem("The two sides differ. Please report this; it should never happen.");
            return sheet.total("Total", debit, credit).done();
        });
    }

    @Bean
    Report generalLedger() {
        return report("general_ledger", "General ledger", "Every posting on one account, with a running balance.",
                List.of(Field.link("account", "Account", Accounting.ACCOUNT).asRequired(), FROM, TO, Field.link("contact", "Contact", Contacts.CONTACT)), a -> {
            var account = a.link("account");
            var contact = a.link("contact");
            var where = " FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id LEFT JOIN contacts.contact c ON c.id = l.contact_id WHERE e.state = 'POSTED' AND l.account_id = ?::uuid AND (?::uuid IS NULL OR l.contact_id = ?::uuid) AND ";
            var balance = db.fetchSingle("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0)" + where + "e.date < ?::date", account, contact, contact, a.date("from")).get(0, BigDecimal.class);
            var sheet = sheet(date("Date"), text("Entry"), text("Description"), text("Contact"), money("Debit"), money("Credit"), money("Balance"));
            sheet.row(0, null, a.date("from"), null, "Balance before", null, null, null, balance);
            BigDecimal debit = ZERO, credit = ZERO;
            for (var r : db.fetch("SELECT e.date, e.number, coalesce(l.description, e.description), c.name, l.debit, l.credit, e.id" + where + "e.date BETWEEN ?::date AND ?::date ORDER BY e.date, e.id, l.position",
                    account, contact, contact, a.date("from"), a.date("to"))) {
                var in = AccountingTypes.value(r.get(4, BigDecimal.class));
                var out = AccountingTypes.value(r.get(5, BigDecimal.class));
                balance = balance.add(in).subtract(out);
                debit = debit.add(in);
                credit = credit.add(out);
                sheet.row(0, entry(r.get(6, UUID.class)), r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), balance);
            }
            return sheet.total(null, null, "Total", null, debit, credit, balance).note(db.fetchSingle("SELECT code || ' ' || name FROM accounting.account WHERE id = ?::uuid", account).get(0, String.class)).done();
        });
    }

    @Bean
    Report profitAndLoss() {
        return report("profit_and_loss", "Profit and loss", "What was earned, what it cost and what is left, beside the same number of days before.",
                List.of(FROM, TO, Field.link("costCentre", "Cost centre", Accounting.COST_CENTRE)), a -> {
            var from = a.date("from");
            var to = a.date("to");
            // Whole months are compared with whole months.
            boolean months = from.getDayOfMonth() == 1 && to.plusDays(1).getDayOfMonth() == 1;
            var before = months ? from.minusMonths(ChronoUnit.MONTHS.between(from, to.plusDays(1))) : from.minusDays(ChronoUnit.DAYS.between(from, to) + 1);
            var now = sums(from, to, a.link("costCentre"));
            var earlier = sums(before, from.minusDays(1), a.link("costCentre"));
            var sheet = sheet(text("Account"), money("Amount"), money("Before"));
            var income = part(sheet, "Sales", now, earlier, "INCOME", true, from, to);
            var cost = part(sheet, "Cost of sales", now, earlier, "COST_OF_SALES", false, from, to);
            var gross = minus(income, cost);
            sheet.total("Gross profit", gross[0], gross[1]);
            var other = part(sheet, "Other income", now, earlier, "OTHER_INCOME", true, from, to);
            var expense = part(sheet, "Expenses", now, earlier, "EXPENSE", false, from, to);
            var profit = minus(new BigDecimal[] {gross[0].add(other[0]), gross[1].add(other[1])}, expense);
            return sheet.total("Net profit", profit[0], profit[1]).note("Before is " + companies.get().date(before) + " to " + companies.get().date(from.minusDays(1)) + ".").done();
        });
    }

    @Bean
    Report budgetReport() {
        return report("budget", "Budget and actual", "What was planned until a day, beside what really happened.",
                List.of(Field.link("budget", "Budget", Accounting.BUDGET).asRequired(), ON), a -> {
            var budget = db.fetchOne("SELECT name, starts_on, ends_on, cost_centre_id FROM accounting.budget WHERE id = ?::uuid", a.link("budget"));
            if (budget == null) throw com.modulyard.platform.Problem.notFound();
            var from = budget.get(1, LocalDate.class);
            var end = budget.get(2, LocalDate.class);
            var to = a.date("on").isAfter(end) ? end : a.date("on");
            var sheet = sheet(text("Account"), money("Whole budget"), money("Planned until then"), money("Actual"), money("Difference"));
            if (to.isBefore(from)) return sheet.note("This budget has not started yet.").done();
            var part = Budgets.part(from, end, to);
            var now = sums(from, to, budget.get(3, UUID.class));
            int decimals = Company.decimals(companies.get().currencyCode());
            var profit = new BigDecimal[] {ZERO, ZERO, ZERO};
            var used = new java.util.HashSet<UUID>();
            for (boolean income : new boolean[] {true, false}) {
                var lines = db.fetch("SELECT a.id, a.code || ' ' || a.name, l.amount FROM accounting.budget_line l JOIN accounting.account a ON a.id = l.account_id WHERE l.parent_id = ?::uuid AND (a.kind IN ('INCOME', 'OTHER_INCOME')) = ? ORDER BY a.code", a.link("budget"), income);
                if (lines.isEmpty()) continue;
                sheet.heading(income ? "Income" : "Costs");
                var total = new BigDecimal[] {ZERO, ZERO, ZERO};
                for (var l : lines) {
                    var id = l.get(0, UUID.class);
                    used.add(id);
                    var whole = l.get(2, BigDecimal.class);
                    var planned = whole.multiply(part).setScale(decimals, java.math.RoundingMode.HALF_UP);
                    var actual = of(now, id, income);
                    // Above zero is good: more income or less cost than planned.
                    sheet.row(1, ledger(id, from, to), l.get(1, String.class), whole, planned, actual, income ? actual.subtract(planned) : planned.subtract(actual));
                    var all = new BigDecimal[] {whole, planned, actual};
                    for (int i = 0; i < 3; i++) total[i] = total[i].add(all[i]);
                }
                sheet.total(income ? "Total income" : "Total costs", total[0], total[1], total[2], income ? total[2].subtract(total[1]) : total[1].subtract(total[2]));
                for (int i = 0; i < 3; i++) profit[i] = income ? profit[i].add(total[i]) : profit[i].subtract(total[i]);
            }
            var other = now.stream().filter(s -> !used.contains(s.id()) && RESULT_KINDS.contains("'" + s.kind() + "'") && s.balance().signum() != 0).toList();
            if (!other.isEmpty()) {
                sheet.heading("Not in the budget");
                for (var s : other) {
                    var amount = s.balance().negate();
                    sheet.row(1, ledger(s.id(), from, to), s.name(), null, null, amount, amount);
                    profit[2] = profit[2].add(amount);
                }
            }
            var ordered = budgets.getObject().promised();
            var waiting = db.fetch("SELECT a.id, a.code || ' ' || a.name FROM accounting.budget_line l JOIN accounting.account a ON a.id = l.account_id WHERE l.parent_id = ?::uuid AND a.kind IN ('COST_OF_SALES', 'EXPENSE') ORDER BY a.code", a.link("budget")).stream()
                    .map(l -> java.util.Map.entry(l.get(1, String.class), com.modulyard.accounting.BudgetCheck.sum(ordered, l.get(0, UUID.class), budget.get(3, UUID.class), from, end))).filter(e -> e.getValue().signum() != 0).toList();
            if (!waiting.isEmpty()) {
                sheet.heading("Ordered, not billed yet. Not in the figures above");
                for (var w : waiting) sheet.row(1, null, w.getKey(), null, null, w.getValue().setScale(decimals, java.math.RoundingMode.HALF_UP), null);
            }
            return sheet.total("Result", profit[0], profit[1], profit[2], profit[2].subtract(profit[1])).note("From " + companies.get().date(from) + " to " + companies.get().date(to) + ". A difference above zero is good.").done();
        });
    }

    private static BigDecimal[] minus(BigDecimal[] a, BigDecimal[] b) {
        return new BigDecimal[] {a[0].subtract(b[0]), a[1].subtract(b[1])};
    }

    private static BigDecimal[] part(Report.Sheet sheet, String title, List<Sum> now, List<Sum> earlier, String kind, boolean credit, LocalDate from, LocalDate to) {
        var names = new java.util.TreeMap<String, UUID>();
        for (var list : List.of(now, earlier)) for (var s : list) if (s.kind().equals(kind)) names.put(s.name(), s.id());
        var total = new BigDecimal[] {ZERO, ZERO};
        if (names.isEmpty()) return total;
        sheet.heading(title);
        names.forEach((name, id) -> {
            var a = of(now, id, credit);
            var b = of(earlier, id, credit);
            total[0] = total[0].add(a);
            total[1] = total[1].add(b);
            sheet.row(1, ledger(id, from, to), name, a, b);
        });
        sheet.total("Total " + title.toLowerCase(java.util.Locale.ROOT), total[0], total[1]);
        return total;
    }

    private static BigDecimal of(List<Sum> sums, UUID id, boolean credit) {
        var found = sums.stream().filter(s -> s.id().equals(id)).map(Sum::balance).findFirst().orElse(ZERO);
        return credit ? found.negate() : found;
    }

    @Bean
    Report balanceSheet() {
        return report("balance_sheet", "Balance sheet", "What the business owns and owes on one day.", List.of(ON), a -> {
            var on = a.date("on");
            var start = start();
            var sums = sums(null, on, null);
            var sheet = sheet(text("Account"), money("Amount"));
            var assets = side(sheet, sums, start, on, false, "Cash and bank", "BANK", "Owed by customers", "RECEIVABLE", "Other current assets", "CURRENT_ASSET", "Fixed assets", "FIXED_ASSET");
            sheet.total("Total assets", assets);
            var debts = side(sheet, sums, start, on, true, "Owed to suppliers", "PAYABLE", "Other current liabilities", "CURRENT_LIABILITY", "Long-term liabilities", "LONG_LIABILITY");
            sheet.total("Total liabilities", debts);
            var equity = side(sheet, sums, start, on, true, "Owner's equity", "EQUITY");
            var year = LocalDate.of(on.getYear(), companies.get().financialYearMonth(), 1);
            if (year.isAfter(on)) year = year.minusYears(1);
            var profit = profit(sums(year, on, null));
            var earlier = profit(sums).subtract(profit);
            if (earlier.signum() != 0) sheet.row(1, "/reports/accounting.profit_and_loss?from=" + start + "&to=" + year.minusDays(1), "Profit kept from earlier years", earlier);
            sheet.row(1, "/reports/accounting.profit_and_loss?from=" + year + "&to=" + on, "Profit this financial year", profit);
            equity = equity.add(profit).add(earlier);
            sheet.total("Total equity", equity).total("Liabilities and equity", debts.add(equity));
            if (assets.compareTo(debts.add(equity)) != 0) sheet.problem("The two sides differ. Please report this; it should never happen.");
            return sheet.done();
        });
    }

    private static BigDecimal profit(List<Sum> sums) {
        return sums.stream().filter(s -> RESULT_KINDS.contains("'" + s.kind() + "'")).map(s -> s.balance().negate()).reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal side(Report.Sheet sheet, List<Sum> sums, LocalDate start, LocalDate on, boolean credit, String... titlesAndKinds) {
        var total = ZERO;
        for (int i = 0; i < titlesAndKinds.length; i += 2) {
            var kind = titlesAndKinds[i + 1];
            var found = sums.stream().filter(s -> s.kind().equals(kind) && s.balance().signum() != 0).toList();
            if (found.isEmpty() && !kind.equals("EQUITY")) continue;
            sheet.heading(titlesAndKinds[i]);
            for (var s : found) {
                var amount = credit ? s.balance().negate() : s.balance();
                total = total.add(amount);
                sheet.row(1, ledger(s.id(), start, on), s.name(), amount);
            }
        }
        return total;
    }

    @Bean
    Report cashFlow() {
        return report("cash_flow", "Cash flow", "Where money came from and where it went, from the cash and bank accounts.", List.of(FROM, TO), a -> {
            var from = a.date("from");
            var to = a.date("to");
            // Opening balances are where the books begin, not money that moved.
            var bank = "SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id WHERE e.state = 'POSTED' AND a.kind = 'BANK' AND ";
            var before = db.fetchSingle(bank + "(e.date < ?::date OR (e.journal = 'OPENING' AND e.date <= ?::date))", from, to).get(0, BigDecimal.class);
            var after = db.fetchSingle(bank + "e.date <= ?::date", to).get(0, BigDecimal.class);
            var moved = db.resultQuery("""
                    SELECT a.id, CASE a.kind WHEN 'RECEIVABLE' THEN 'Customers' WHEN 'PAYABLE' THEN 'Suppliers' ELSE a.code || ' ' || a.name END, a.kind, sum(coalesce(l.credit, 0) - coalesce(l.debit, 0))
                      FROM accounting.entry e JOIN accounting.entry_line l ON l.parent_id = e.id JOIN accounting.account a ON a.id = l.account_id
                     WHERE e.state = 'POSTED' AND e.date BETWEEN ?::date AND ?::date AND e.journal <> 'OPENING' AND a.kind <> 'BANK'
                       AND EXISTS (SELECT 1 FROM accounting.entry_line b JOIN accounting.account ba ON ba.id = b.account_id WHERE b.parent_id = e.id AND ba.kind = 'BANK')
                     GROUP BY a.id ORDER BY a.code
                    """, from, to).fetch(r -> new Sum(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class)));
            var sheet = sheet(text("Account"), money("Amount"));
            sheet.total("Cash and bank at the start", before);
            var total = ZERO;
            for (var group : List.of(List.of("Daily business"), List.of("Equipment and other fixed assets", "FIXED_ASSET"), List.of("Owners and loans", "EQUITY", "LONG_LIABILITY"))) {
                var found = moved.stream().filter(s -> s.balance().signum() != 0 && (group.size() > 1 ? group.contains(s.kind()) : !List.of("FIXED_ASSET", "EQUITY", "LONG_LIABILITY").contains(s.kind()))).toList();
                if (found.isEmpty()) continue;
                var sum = found.stream().map(Sum::balance).reduce(ZERO, BigDecimal::add);
                sheet.heading(group.getFirst());
                for (var s : found) sheet.row(1, ledger(s.id(), from, to), s.name(), s.balance());
                sheet.total("Change", sum);
                total = total.add(sum);
            }
            sheet.total("Cash and bank at the end", after);
            if (before.add(total).compareTo(after) != 0) sheet.problem("The changes do not explain the end balance. Please report this; it should never happen.");
            return sheet.done();
        });
    }

    /** What was open on a day: the amount less what was settled by then. */
    private static final String OPEN = """
            SELECT o.*, o.amount - coalesce(u.used, 0) AS open, d.day
              FROM (SELECT ?::date AS day) d CROSS JOIN accounting.open_item o
              JOIN accounting.entry e ON e.id = o.entry_id
              LEFT JOIN LATERAL (SELECT x.item, sum(x.used) AS used FROM (
                    SELECT s.owed_id AS item, s.amount AS used FROM accounting.settlement s WHERE s.undone_at IS NULL AND s.date <= d.day
                    UNION ALL SELECT s.paid_id, coalesce(s.paid_amount, s.amount) FROM accounting.settlement s WHERE s.undone_at IS NULL AND s.date <= d.day) x GROUP BY x.item) u ON u.item = o.id
             WHERE o.side = ? AND greatest(o.date, e.date) <= d.day""";

    private static String who(Answers a) {
        return a.text("side") == null ? "CUSTOMER" : a.text("side");
    }

    @Bean
    Report ageing() {
        return report("ageing", "Overdue ageing", "How long customers have owed you, or you have owed suppliers.", List.of(SIDE, ON), a -> {
            var side = who(a);
            var sheet = sheet(text("Contact"), money("Not due"), money("1 to 30 days"), money("31 to 60"), money("61 to 90"), money("Over 90"), money("Unused credit"), money("Total"));
            var totals = new BigDecimal[7];
            Arrays.fill(totals, ZERO);
            for (var r : db.fetch("""
                    SELECT c.id, c.name, coalesce(sum(open) FILTER (WHERE owed AND day <= due_on), 0), coalesce(sum(open) FILTER (WHERE owed AND day - due_on BETWEEN 1 AND 30), 0),
                           coalesce(sum(open) FILTER (WHERE owed AND day - due_on BETWEEN 31 AND 60), 0), coalesce(sum(open) FILTER (WHERE owed AND day - due_on BETWEEN 61 AND 90), 0),
                           coalesce(sum(open) FILTER (WHERE owed AND day - due_on > 90), 0), coalesce(-sum(open) FILTER (WHERE NOT owed), 0), sum(CASE WHEN owed THEN open ELSE -open END)
                      FROM (%s) o JOIN contacts.contact c ON c.id = o.contact_id WHERE open > 0 GROUP BY c.id ORDER BY c.name""".formatted(OPEN), a.date("on"), side)) {
                var values = new Object[8];
                values[0] = r.get(1, String.class);
                for (int i = 0; i < 7; i++) {
                    var amount = r.get(i + 2, BigDecimal.class);
                    values[i + 1] = amount;
                    totals[i] = totals[i].add(amount);
                }
                sheet.row(0, "/reports/accounting.open_documents?side=" + side + "&on=" + a.date("on") + "&contact=" + r.get(0), values);
            }
            var last = new Object[8];
            last[0] = "Total";
            System.arraycopy(totals, 0, last, 1, 7);
            sheet.total(last);
            var books = db.fetchSingle("""
                    SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id
                     WHERE e.state = 'POSTED' AND e.date <= ?::date AND a.kind = ?""", a.date("on"), side.equals("CUSTOMER") ? "RECEIVABLE" : "PAYABLE").get(0, BigDecimal.class);
            if ((side.equals("CUSTOMER") ? books : books.negate()).compareTo(totals[6]) != 0) sheet.problem("This does not match the ledger. Please report this; it should never happen.");
            return sheet.done();
        });
    }

    @Bean
    Report customerGroups() {
        return report("customer_groups", "Customer groups", "Who your best customers are, who is new, and who used to buy and stopped, from the invoices of three years.", List.of(ON), a -> {
            var on = a.date("on");
            var sheet = sheet(text("Customer"), text("Group"), Report.date("Last bought"), Report.number("Invoices"), money("Bought in 12 months"), money("Bought in 3 years"));
            // Credit notes lower the amount. The best are the first fifth by money of the last year.
            var rows = db.fetch("""
                    WITH bought AS (SELECT i.contact_id AS id, max(i.date) FILTER (WHERE i.kind = 'NORMAL') AS last, min(i.date) FILTER (WHERE i.kind = 'NORMAL') AS first, count(*) FILTER (WHERE i.kind = 'NORMAL') AS n,
                             coalesce(sum(CASE i.kind WHEN 'CREDIT' THEN -i.net ELSE i.net END) FILTER (WHERE i.date > ?::date - 365), 0) AS year, sum(CASE i.kind WHEN 'CREDIT' THEN -i.net ELSE i.net END) AS total
                           FROM accounting.invoice i WHERE i.state <> 'DRAFT' AND i.date BETWEEN ?::date - 1095 AND ?::date GROUP BY i.contact_id),
                         placed AS (SELECT b.*, row_number() OVER (ORDER BY b.year DESC, b.id) AS place, count(*) FILTER (WHERE b.year > 0) OVER () AS buyers FROM bought b WHERE b.n > 0)
                    SELECT c.id, c.name, p.last, p.n, p.year, p.total,
                           CASE WHEN p.last <= ?::date - 365 THEN 5 WHEN p.last <= ?::date - 120 AND p.n >= 3 THEN 4 WHEN p.year > 0 AND p.place <= ceil(p.buyers * 0.2) AND p.n >= 2 THEN 1 WHEN p.first > ?::date - 90 THEN 3 WHEN p.n >= 3 THEN 2 ELSE 6 END AS part
                      FROM placed p JOIN contacts.contact c ON c.id = p.id ORDER BY part, p.year DESC, p.total DESC, c.name""", on, on, on, on, on, on);
            var names = List.of("Best", "Regular", "New", "At risk: bought often, now quiet", "Lost: nothing for a year", "Now and then");
            BigDecimal year = ZERO, total = ZERO;
            for (var r : rows) {
                year = year.add(r.get(4, BigDecimal.class));
                total = total.add(r.get(5, BigDecimal.class));
                sheet.row(0, "/r/contacts.contact/" + r.get(0), r.get(1), names.get(r.get(6, Integer.class) - 1), r.get(2, LocalDate.class), r.get(3, Long.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class));
            }
            sheet.note("Best: among the first fifth by money of the last 12 months, with at least two invoices. Regular: three invoices or more. New: the first one is less than 90 days old. Amounts are before tax. Sales at a till without an invoice are not counted.");
            return sheet.total("Total", null, null, null, year, total).done();
        });
    }

    @Bean
    Report openDocuments() {
        return report("open_documents", "Due list", "What is still to be paid, the oldest first.", List.of(SIDE, ON, Field.link("contact", "Contact", Contacts.CONTACT)), a -> {
            var sheet = sheet(date("Due"), text("Contact"), text("Document"), date("Date"), number("Days late"), money("Amount"), money("Still open"));
            var total = ZERO;
            for (var r : db.fetch("""
                    SELECT o.due_on, c.name, o.number, o.date, greatest(day - o.due_on, 0), CASE WHEN owed THEN amount ELSE -amount END, CASE WHEN owed THEN open ELSE -open END, o.source_type, o.source_id, o.entry_id, o.owed
                      FROM (%s) o JOIN contacts.contact c ON c.id = o.contact_id WHERE open > 0 AND (?::uuid IS NULL OR c.id = ?::uuid) ORDER BY o.due_on, c.name, o.id""".formatted(OPEN),
                    a.date("on"), who(a), a.link("contact"), a.link("contact"))) {
                total = total.add(r.get(6, BigDecimal.class));
                sheet.row(0, r.get(7) == null ? entry(r.get(9, UUID.class)) : "/r/" + r.get(7) + "/" + r.get(8), r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class),
                        r.get(10, Boolean.class) ? new BigDecimal(r.get(4, Integer.class)) : null, r.get(5, BigDecimal.class), r.get(6, BigDecimal.class));
            }
            return sheet.total(null, "Total", null, null, null, null, total).done();
        });
    }

    @Bean
    Report statement() {
        return report("statement", "Statement of account", "Everything with one customer or supplier, ready to send.",
                List.of(Field.link("contact", "Contact", Contacts.CONTACT).asRequired(), SIDE, FROM, TO), a -> {
            boolean customer = who(a).equals("CUSTOMER");
            var contact = a.link("contact");
            var where = " FROM accounting.open_item o JOIN accounting.entry e ON e.id = o.entry_id WHERE o.side = ? AND o.contact_id = ?::uuid AND ";
            var balance = db.fetchSingle("SELECT coalesce(sum(CASE WHEN o.owed THEN o.amount ELSE -o.amount END), 0)" + where + "greatest(o.date, e.date) < ?::date", who(a), contact, a.date("from")).get(0, BigDecimal.class);
            var sheet = sheet(date("Date"), text("Document"), text("Description"), date("Due"), money(customer ? "Charged" : "Billed"), money("Paid or credited"), money("Balance"));
            sheet.row(0, null, a.date("from"), null, "Balance before", null, null, null, balance);
            BigDecimal charged = ZERO, paid = ZERO;
            for (var r : db.fetch("SELECT o.date, o.number, e.description, o.due_on, o.owed, o.amount, o.source_type, o.source_id, e.id" + where
                    + "greatest(o.date, e.date) BETWEEN ?::date AND ?::date ORDER BY greatest(o.date, e.date), o.date, o.id", who(a), contact, a.date("from"), a.date("to"))) {
                boolean owed = r.get(4, Boolean.class);
                var amount = r.get(5, BigDecimal.class);
                balance = owed ? balance.add(amount) : balance.subtract(amount);
                if (owed) charged = charged.add(amount); else paid = paid.add(amount);
                sheet.row(0, r.get(6) == null ? entry(r.get(8, UUID.class)) : "/r/" + r.get(6) + "/" + r.get(7), r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), owed ? r.get(3, LocalDate.class) : null,
                        owed ? amount : null, owed ? null : amount, balance);
            }
            return sheet.total(null, null, customer ? "Balance to pay" : "We owe", null, charged, paid, balance)
                    .note(db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", contact).get(0, String.class)).done();
        });
    }

    @Bean
    Report taxSummary() {
        return report("tax_summary", "Tax summary", "Tax charged on sales and paid on purchases, for your tax return.", List.of(FROM, TO), a -> {
            var sheet = sheet(text("Tax"), number("Rate %"), money("Before tax"), money("Tax"));
            var out = taxes(sheet, a, "SALES", true, "Charged on sales");
            var in = taxes(sheet, a, "PURCHASES", true, "Paid on purchases, can be claimed back");
            taxes(sheet, a, "PURCHASES", false, "Paid on purchases, part of the cost");
            var due = out.subtract(in);
            return sheet.total(due.signum() < 0 ? "Tax to carry forward or claim back" : "Tax to pay", null, null, due.abs()).done();
        });
    }

    private BigDecimal taxes(Report.Sheet sheet, Answers a, String side, boolean claimable, String title) {
        var found = db.fetch("""
                SELECT g.id, g.name, t.percent, sum(t.base), sum(t.tax) FROM accounting.tax_entry t JOIN accounting.entry e ON e.id = t.entry_id JOIN catalogue.tax_group g ON g.id = t.tax_group_id
                 WHERE e.date BETWEEN ?::date AND ?::date AND t.side = ? AND t.claimable = ? GROUP BY g.id, t.percent ORDER BY g.name, t.percent""", a.date("from"), a.date("to"), side, claimable);
        if (found.isEmpty()) return ZERO;
        sheet.heading(title);
        BigDecimal base = ZERO, tax = ZERO;
        for (var r : found) {
            base = base.add(r.get(3, BigDecimal.class));
            tax = tax.add(r.get(4, BigDecimal.class));
            sheet.row(1, "/reports/accounting.tax_detail?tax=" + r.get(0) + "&side=" + side + "&from=" + a.date("from") + "&to=" + a.date("to"), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class));
        }
        sheet.total("Total", null, base, tax);
        return tax;
    }

    @Bean
    Report taxDetail() {
        return report("tax_detail", "Tax detail", "Every document behind the tax summary.", List.of(Field.choice("side", "On", "SALES", "Sales", "PURCHASES", "Purchases"), Field.link("tax", "Tax", Catalogue.TAX_GROUP), FROM, TO), a -> {
            var sheet = sheet(date("Date"), text("Document"), text("Description"), text("Tax"), number("Rate %"), money("Before tax"), money("Tax amount"));
            BigDecimal base = ZERO, tax = ZERO;
            for (var r : db.fetch("""
                    SELECT e.date, coalesce(e.source_number, e.number), e.description, g.name, t.percent, t.base, t.tax, e.source_type, e.source_id, e.id
                      FROM accounting.tax_entry t JOIN accounting.entry e ON e.id = t.entry_id JOIN catalogue.tax_group g ON g.id = t.tax_group_id
                     WHERE e.date BETWEEN ?::date AND ?::date AND (?::text IS NULL OR t.side = ?) AND (?::uuid IS NULL OR g.id = ?::uuid) ORDER BY e.date, e.id, g.name""",
                    a.date("from"), a.date("to"), a.text("side"), a.text("side"), a.link("tax"), a.link("tax"))) {
                base = base.add(r.get(5, BigDecimal.class));
                tax = tax.add(r.get(6, BigDecimal.class));
                sheet.row(0, r.get(7) == null ? entry(r.get(9, UUID.class)) : "/r/" + r.get(7) + "/" + r.get(8), r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                        r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class));
            }
            return sheet.total(null, null, "Total", null, null, base, tax).done();
        });
    }

    @Bean
    Report withheldTax() {
        return report("withheld_tax", "Tax withheld", "Tax you kept back from suppliers, or customers kept back from you.", List.of(SIDE, FROM, TO), a -> {
            boolean customer = who(a).equals("CUSTOMER");
            var table = customer ? "receipt" : "supplier_payment";
            var sheet = sheet(date("Date"), text("Payment"), text("Contact"), text("Kind"), money("Whole amount"), money("Withheld"));
            BigDecimal whole = ZERO, total = ZERO;
            for (var r : db.fetch("SELECT p.date, p.number, c.name, w.name, p.amount + p.withheld, p.withheld, p.id FROM accounting." + table + " p JOIN contacts.contact c ON c.id = p.contact_id LEFT JOIN accounting.withholding w ON w.id = p.withholding_id"
                    + " WHERE p.state = 'POSTED' AND p.withheld > 0 AND p.date BETWEEN ?::date AND ?::date ORDER BY p.date, p.id", a.date("from"), a.date("to"))) {
                whole = whole.add(r.get(4, BigDecimal.class));
                total = total.add(r.get(5, BigDecimal.class));
                sheet.row(0, "/r/accounting." + table + "/" + r.get(6), r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class));
            }
            return sheet.total(null, null, "Total", null, whole, total).done();
        });
    }
}
