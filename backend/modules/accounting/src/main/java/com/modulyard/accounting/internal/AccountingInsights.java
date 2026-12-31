package com.modulyard.accounting.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.platform.insight.Figure.on;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Company;
import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.insight.Watch.Finding;
import com.modulyard.platform.records.Field.Kind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class AccountingInsights {

    /** One kind of account in the books, income above zero. */
    private static final String BOOKS = """
            SELECT sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id
             WHERE e.state = 'POSTED' AND\s""";
    private static final String PROFIT = "accounting.profit_and_loss";

    private final DSLContext db;
    private final Company.Current companies;

    AccountingInsights(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    private Figure period(String key, String title, String about, Better better, String sign, String kinds) {
        return new Figure("accounting." + key, title, about, AccountingTypes.REPORTS, Kind.MONEY, better, false, "/reports/" + PROFIT + "?from={from}&to={to}",
                between(db, BOOKS.replace("sum(", sign + "sum(") + "e.date BETWEEN ?::date AND ?::date AND a.kind IN (" + kinds + ")"));
    }

    private Figure balance(String key, String title, String about, Better better, String sign, String kind, String link) {
        return new Figure("accounting." + key, title, about, AccountingTypes.REPORTS, Kind.MONEY, better, true, link, on(db, BOOKS.replace("sum(", sign + "sum(") + "e.date <= ?::date AND a.kind = '" + kind + "'"));
    }

    private List<Finding> open(String side, String type, String when, LocalDate day) {
        var company = companies.get();
        return db.fetch("""
                SELECT o.number, c.name, o.balance, o.due_on, o.source_id, o.entry_id FROM accounting.open_item o JOIN contacts.contact c ON c.id = o.contact_id
                 WHERE o.side = ? AND o.owed AND o.balance > 0 AND""" + " " + when + " ORDER BY o.due_on, o.balance DESC LIMIT " + Watch.MOST, side, day)
                .map(r -> new Finding(r.get(0) + ", " + r.get(1) + ": " + company.number(r.get(2, BigDecimal.class)) + " due " + company.date(r.get(3, LocalDate.class)),
                        r.get(4) == null ? "/r/" + Accounting.ENTRY + "/" + r.get(5) : "/r/" + type + "/" + r.get(4)));
    }

    /** For the CRM: what may make a customer leave. */
    @Bean
    static com.modulyard.contacts.CustomerSign lateInvoices(org.jooq.DSLContext db) {
        return new com.modulyard.contacts.CustomerSign("accounting.invoice.view", (today, contact) -> db.resultQuery("""
                SELECT contact_id, CASE WHEN max(?::date - due_on) > 60 THEN 40 WHEN max(?::date - due_on) > 30 THEN 25 ELSE 10 END,
                       CASE count(*) WHEN 1 THEN 'An invoice is ' ELSE count(*) || ' invoices are late, the oldest by ' END || max(?::date - due_on) || CASE count(*) WHEN 1 THEN ' days late' ELSE ' days' END
                  FROM accounting.open_item WHERE side = 'CUSTOMER' AND owed AND balance > 0 AND due_on < ?::date AND (?::uuid IS NULL OR contact_id = ?::uuid) GROUP BY contact_id""", today, today, today, today, contact, contact).fetch(r -> new com.modulyard.contacts.CustomerSign.Found(r.get(0, java.util.UUID.class), r.get(1, Integer.class), r.get(2, String.class))));
    }

    @Bean
    Insights bookInsights(Cheques cheques) {
        return new Insights("accounting", List.of(cheques.toHandle(),
                new Watch("accounting.overdue", "Customers who are late to pay", Watch.Kind.UNPAID, "The day to pay has passed. Send a reminder or call them.", AccountingTypes.REPORTS, day -> open("CUSTOMER", Accounting.INVOICE, "o.due_on < ?::date", day)),
                new Watch("accounting.to_pay", "Bills to pay this week", Watch.Kind.UNPAID, "These are late, or due in the next 7 days.", AccountingTypes.REPORTS, day -> open("SUPPLIER", Accounting.BILL, "o.due_on <= ?::date + 7", day)),
                new Watch("accounting.below_zero", "Cash or bank below zero", Watch.Kind.UNUSUAL, "Cash cannot be below zero, so a receipt is probably missing. A bank account can be, if the bank allows it.", AccountingTypes.REPORTS, day -> Watch.rows(db, "accounting.account", """
                        SELECT a.name || ': ' || sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), a.id FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id
                         WHERE e.state = 'POSTED' AND a.kind = 'BANK' GROUP BY a.id HAVING sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) < 0 ORDER BY a.name""")),
                new Watch("accounting.over_budget", "Costs above budget", Watch.Kind.UNUSUAL, "More was spent than planned for the whole budget. Check the costs, or change the budget.", AccountingTypes.REPORTS, day -> db.fetch("""
                        SELECT b.name || ', ' || a.name, sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), min(x.amount), b.id FROM accounting.budget b JOIN accounting.budget_line x ON x.parent_id = b.id JOIN accounting.account a ON a.id = x.account_id
                          JOIN accounting.entry_line l ON l.account_id = a.id AND (b.cost_centre_id IS NULL OR l.cost_centre_id = b.cost_centre_id) JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' AND e.date BETWEEN b.starts_on AND b.ends_on
                         WHERE b.archived_at IS NULL AND ?::date BETWEEN b.starts_on AND b.ends_on AND a.kind IN ('COST_OF_SALES', 'EXPENSE')
                         GROUP BY b.id, x.id, a.id HAVING sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) > min(x.amount) ORDER BY b.name, a.name LIMIT """ + " " + Watch.MOST, day)
                        .map(r -> new Finding(r.get(0) + ": " + companies.get().number(r.get(1, BigDecimal.class)) + " of " + companies.get().number(r.get(2, BigDecimal.class)), "/reports/accounting.budget?budget=" + r.get(3) + "&on=" + day))),
                new Watch("accounting.guarantees", "Bank guarantees that end soon", Watch.Kind.LATE, "They end within 30 days or have ended. Ask the bank for more time, or write down how it ended so the money it keeps comes back.", Accounting.GUARANTEE + ".view", day -> Watch.rows(db, Accounting.GUARANTEE, """
                        SELECT name || ', until ' || ends_on, id FROM accounting.guarantee WHERE archived_at IS NULL AND state = 'OPEN' AND ends_on <= ?::date + 30 ORDER BY ends_on, id""", day)),
                new Watch("accounting.drafts", "Drafts nobody posted", Watch.Kind.CHECK, "An invoice or bill counts only after it is posted. Post it, or archive it when it was a mistake.", AccountingTypes.REPORTS, day -> {
                    var found = new ArrayList<Finding>();
                    for (var type : List.of(Accounting.INVOICE, Accounting.BILL)) found.addAll(Watch.rows(db, type, "SELECT '" + (type.equals(Accounting.BILL) ? "Bill from " : "Invoice for ") + "' || c.name || ': ' || t.total, t.id FROM " + type
                            + " t JOIN contacts.contact c ON c.id = t.contact_id WHERE t.state = 'DRAFT' AND t.archived_at IS NULL AND t.created_at < now() - interval '7 days' ORDER BY t.id"));
                    return found;
                }),
                new Watch("accounting.same_bill", "Bills that may be entered twice", Watch.Kind.CHECK, "The same supplier has two bills with the same amount within 7 days. If one is a mistake, start a supplier credit from it.", AccountingTypes.REPORTS, day -> Watch.rows(db, Accounting.BILL, """
                        SELECT c.name || ': ' || a.number || ' and ' || b.number || ', ' || b.total, b.id FROM accounting.bill a JOIN accounting.bill b ON b.contact_id = a.contact_id AND b.total = a.total AND b.id > a.id AND b.kind = 'NORMAL' AND b.state <> 'DRAFT' AND b.archived_at IS NULL
                          JOIN contacts.contact c ON c.id = a.contact_id WHERE a.kind = 'NORMAL' AND a.state <> 'DRAFT' AND a.archived_at IS NULL AND abs(b.date - a.date) <= 7 AND b.total > 0
                           AND NOT EXISTS (SELECT 1 FROM accounting.bill x WHERE x.against_id IN (a.id, b.id) AND x.state <> 'DRAFT') ORDER BY b.id DESC""")),
                new Watch("accounting.odd_bill", "Bills far above what is usual", Watch.Kind.UNUSUAL, "The bill is more than 3 times what this supplier usually asks. Check the paper before you pay: a comma may be in the wrong place, or somebody else may have sent it.", AccountingTypes.REPORTS, day -> Watch.rows(db, Accounting.BILL, """
                        SELECT c.name || ': ' || b.total || ', usually about ' || round(u.middle, 2), b.id FROM accounting.bill b JOIN contacts.contact c ON c.id = b.contact_id
                          JOIN LATERAL (SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY x.total)::numeric AS middle, count(*) AS bills FROM accounting.bill x
                                         WHERE x.contact_id = b.contact_id AND x.id <> b.id AND x.kind = 'NORMAL' AND x.state <> 'DRAFT' AND x.archived_at IS NULL AND x.date BETWEEN b.date - 365 AND b.date) u ON u.bills >= 4
                         WHERE b.kind = 'NORMAL' AND b.archived_at IS NULL AND b.date > ?::date - 14 AND u.middle > 0 AND b.total > 3 * u.middle ORDER BY b.total / u.middle DESC, b.id""", day)),
                new Watch("accounting.bank_lines", "Bank lines without a match", Watch.Kind.CHECK, "These are on the bank statement and not in the books. Match them, so that both say the same.", AccountingTypes.REPORTS, day -> db.fetch("""
                        SELECT to_char(date, 'FMDD Mon YYYY') || ', ' || description || ': ' || amount, account_id FROM accounting.bank_line WHERE state = 'NEW' ORDER BY date, id LIMIT\s""" + Watch.MOST)
                        .map(r -> new Finding(r.get(0, String.class), "/accounting/bank?account=" + r.get(1))))),
                List.of(
                        period("income", "Income", "Everything posted on sales accounts in these days, before tax and less credit notes.", Better.MORE, "", "'INCOME'"),
                        period("costs", "Costs", "Everything posted on cost of sales and expense accounts in these days.", Better.LESS, "-", "'COST_OF_SALES', 'EXPENSE'"),
                        period("profit", "Net profit", "Income and other income, less cost of sales and expenses. The same as the last line of the profit and loss.", Better.MORE, "", "'INCOME', 'OTHER_INCOME', 'COST_OF_SALES', 'EXPENSE'"),
                        balance("cash", "Cash and bank", "What the cash and bank accounts hold in the books on that day.", Better.MORE, "-", "BANK", "/reports/accounting.balance_sheet?on={to}"),
                        balance("receivable", "Owed by customers", "What customers still had to pay on that day, less what they paid ahead.", Better.NEITHER, "-", "RECEIVABLE", "/reports/accounting.ageing?side=CUSTOMER&on={to}"),
                        balance("payable", "Owed to suppliers", "What we still had to pay suppliers on that day, less what we paid ahead.", Better.NEITHER, "", "PAYABLE", "/reports/accounting.ageing?side=SUPPLIER&on={to}"),
                        new Figure("accounting.overdue", "Overdue from customers", "The unpaid part of customers' documents whose day to pay had passed.", AccountingTypes.REPORTS, Kind.MONEY, Better.LESS, true, "/reports/accounting.open_documents?side=CUSTOMER&on={to}", on(db, """
                                SELECT sum(o.amount - coalesce(u.used, 0))
                                  FROM (SELECT ?::date AS day) d CROSS JOIN accounting.open_item o
                                  JOIN accounting.entry e ON e.id = o.entry_id
                                  LEFT JOIN LATERAL (SELECT s.owed_id AS item, sum(s.amount) AS used FROM accounting.settlement s WHERE s.undone_at IS NULL AND s.date <= d.day GROUP BY s.owed_id) u ON u.item = o.id
                                 WHERE o.side = 'CUSTOMER' AND o.owed AND greatest(o.date, e.date) <= d.day AND o.due_on < d.day"""))),
                List.of(
                        new Undo(Accounting.ENTRY, r -> r.is("state", "DRAFT") ? null : r.get("sourceId") != null ? Step.never("It was made by another document. Undo that one, and this follows.") : Step.by("reverse", "A second entry with the opposite amounts is posted, linked to this one.", "The books")),
                        new Undo(Accounting.INVOICE, r -> r.is("state", "DRAFT") || r.is("kind", "CREDIT") ? null : Step.by("credit", "A credit note with the same lines is started. Check it and post it.", "What the customer owes", "Sales and tax")),
                        new Undo(Accounting.BILL, r -> r.is("state", "DRAFT") || r.is("kind", "CREDIT") ? null : Step.by("credit", "A supplier credit with the same lines is started. Check it and post it.", "What we owe the supplier", "Costs and tax")),
                        new Undo(Accounting.RECEIPT, r -> r.is("state", "POSTED") ? Step.by("reverse", "The money is taken back out of the books, and the invoices it paid are open again.", "Cash or bank", "What the customer owes") : null),
                        new Undo(Accounting.SUPPLIER_PAYMENT, r -> r.is("state", "POSTED") ? Step.by("reverse", "The money is put back in the books, and the bills it paid are open again.", "Cash or bank", "What we owe the supplier") : null),
                        new Undo(Accounting.TRANSFER, r -> r.is("state", "POSTED") ? Step.by("reverse", "The money goes back to the first account in the books.", "Both accounts") : null),
                        new Undo(Accounting.CASH_ENTRY, r -> r.is("state", "POSTED") ? Step.by("reverse", "The opposite entry is posted.", "Cash or bank", "Income or costs") : null)),
                new Dashboard("Money", List.of(number("accounting.income"), number("accounting.profit"), number("accounting.cash"), number("accounting.overdue"),
                        trend("accounting.income", "BAR"), trend("accounting.profit", "LINE"), report("accounting.ageing", "TABLE", Map.of("side", "CUSTOMER")), report("accounting.open_documents", "TABLE", Map.of("side", "SUPPLIER")))));
    }
}
