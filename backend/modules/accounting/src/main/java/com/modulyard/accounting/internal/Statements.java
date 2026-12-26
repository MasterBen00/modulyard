package com.modulyard.accounting.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.Formula;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Statements a company lays out itself: its own headings, accounts and sums, for any period or day. */
@Configuration
class Statements {

    static final String LAYOUT = "accounting.statement_layout";
    private static final int MOST_COLUMNS = 24;
    /** Above zero when it comes in, or when it is owed to others. */
    private static final List<String> CREDIT = List.of("INCOME", "OTHER_INCOME", "RESULT", "PAYABLE", "CURRENT_LIABILITY", "LONG_LIABILITY", "EQUITY");
    private static final List<String> RESULT = List.of("INCOME", "OTHER_INCOME", "COST_OF_SALES", "EXPENSE");

    private record Account(UUID id, String code, String name, String kind) {}
    private record Column(String title, LocalDate from, LocalDate to) {}

    private final DSLContext db;
    private final Company.Current companies;

    Statements(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Bean
    RecordType statementLayout(ObjectProvider<Records> records) {
        return new RecordType(LAYOUT, "Statement layout", "Statement layouts", "accounting.statement_layout", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.choice("covers", "Shows", "PERIOD", "What happened in a period", "DAY", "What there is on a day").startingWith("PERIOD").asRequired(),
                Field.of("note", "Note under the title", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("lines", "Lines", "accounting.statement_layout_line", Field.text("title", "Text").asRequired(),
                        Field.choice("does", "This line", "ACCOUNTS", "Adds up accounts", "SUM", "Works something out", "HEADING", "Is a heading").asRequired(), Field.text("mark", "Short name, to use in a formula"),
                        Field.choice("accountKind", "Accounts of this kind", "INCOME", "Sales income", "COST_OF_SALES", "Cost of sales", "EXPENSE", "Expense", "OTHER_INCOME", "Other income", "RESULT", "Everything earned and spent", "BANK", "Cash and bank",
                                "RECEIVABLE", "Owed by customers", "CURRENT_ASSET", "Current asset", "FIXED_ASSET", "Fixed asset", "PAYABLE", "Owed to suppliers", "CURRENT_LIABILITY", "Current liability", "LONG_LIABILITY", "Long-term liability", "EQUITY", "Owner's equity"),
                        Field.text("fromCode", "From account code"), Field.text("toCode", "To account code"), Field.choice("counted", "Above zero means", "IN", "Earned, or owed to others", "OUT", "Spent, or owned by us"),
                        Field.of("eachAccount", "Show every account", Kind.YES_NO), Field.text("formula", "Formula, such as sales - costs")))
                .beforeSave(this::check)
                .action(new Action("fill", "Fill in the usual lines", LAYOUT + ".edit", false, r -> r.lines("lines").isEmpty(),
                        r -> records.getObject().change(LAYOUT, r.id(), r.version(), Map.of("lines", usual(r.text("covers").equals("DAY"))))));
    }

    private static Map<String, Object> line(String title, String does, String mark, String kind, String formula) {
        var line = new HashMap<String, Object>(Map.of("title", title, "does", does, "eachAccount", kind != null && !kind.equals("RESULT")));
        line.put("mark", mark);
        line.put("accountKind", kind);
        line.put("formula", formula);
        return line;
    }

    private static List<Map<String, Object>> usual(boolean day) {
        return day ? List.of(line("What we own", "HEADING", null, null, null), line("Cash and bank", "ACCOUNTS", "cash", "BANK", null), line("Owed by customers", "ACCOUNTS", "customers", "RECEIVABLE", null),
                        line("Other current assets", "ACCOUNTS", "other_assets", "CURRENT_ASSET", null), line("Fixed assets", "ACCOUNTS", "fixed", "FIXED_ASSET", null), line("Total owned", "SUM", "owned", null, "cash + customers + other_assets + fixed"),
                        line("What we owe", "HEADING", null, null, null), line("Owed to suppliers", "ACCOUNTS", "suppliers", "PAYABLE", null), line("Other current liabilities", "ACCOUNTS", "other_owed", "CURRENT_LIABILITY", null),
                        line("Long-term liabilities", "ACCOUNTS", "long_owed", "LONG_LIABILITY", null), line("Total owed", "SUM", "owed", null, "suppliers + other_owed + long_owed"),
                        line("What belongs to the owners", "HEADING", null, null, null), line("Owner's equity", "ACCOUNTS", "equity", "EQUITY", null), line("Profit so far", "ACCOUNTS", "profit", "RESULT", null), line("Total owed and owners", "SUM", "all_owed", null, "owed + equity + profit"))
                : List.of(line("Sales", "ACCOUNTS", "sales", "INCOME", null), line("Cost of sales", "ACCOUNTS", "costs", "COST_OF_SALES", null), line("Gross profit", "SUM", "gross", null, "sales - costs"),
                        line("Gross profit in % of sales", "SUM", "gross_part", null, "gross / sales * 100"), line("Other income", "ACCOUNTS", "other", "OTHER_INCOME", null), line("Expenses", "ACCOUNTS", "expenses", "EXPENSE", null),
                        line("Net profit", "SUM", "net", null, "gross + other - expenses"));
    }

    private void check(Draft draft) {
        var marks = new HashSet<String>();
        var accounts = accounts();
        var lines = draft.lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var at = "lines." + i + ".";
            var does = (String) line.get("does");
            if (does == null) continue;
            if (!does.equals("ACCOUNTS")) for (var name : List.of("accountKind", "fromCode", "toCode", "counted")) line.put(name, null);
            if (!does.equals("SUM")) line.put("formula", null);
            else try {
                // Only lines above can be used, so nothing can go round in a circle.
                for (var name : new Formula((String) line.get("formula")).names()) if (!marks.contains(name)) draft.problem(at + "formula", "No line above has the short name \"" + name + "\".");
            } catch (Formula.Wrong e) {
                draft.problem(at + "formula", e.getMessage());
            }
            if (does.equals("ACCOUNTS")) {
                if (line.get("accountKind") == null && line.get("fromCode") == null) draft.problem(at + "accountKind", "Choose a kind of account, or a first and last code.");
                else if (line.get("counted") == null) {
                    var kind = line.get("accountKind") != null ? line.get("accountKind") : accounts.stream().filter(a -> fits(line, a)).map(Account::kind).findFirst().orElse(null);
                    if (kind != null) line.put("counted", CREDIT.contains(kind) ? "IN" : "OUT");
                }
            }
            if (line.get("mark") == null) continue;
            var mark = ((String) line.get("mark")).strip().toLowerCase(Locale.ROOT);
            line.put("mark", mark);
            if (does.equals("HEADING")) draft.problem(at + "mark", "A heading has no amount.");
            else if (!mark.matches("[a-z][a-z0-9_]{0,29}") || Formula.TAKEN.contains(mark)) draft.problem(at + "mark", "Use small letters, digits and _, starting with a letter.");
            else if (!marks.add(mark)) draft.problem(at + "mark", "Another line has this short name.");
        }
    }

    private static boolean fits(Map<String, Object> line, Account a) {
        var kind = line.get("accountKind");
        if (kind != null && !(kind.equals("RESULT") ? RESULT.contains(a.kind()) : kind.equals(a.kind()))) return false;
        var from = (String) line.get("fromCode");
        var to = (String) line.get("toCode");
        // 4000 to 49 also takes 4990: a last code counts for everything that starts with it.
        return (from == null || a.code().compareTo(from) >= 0) && (to == null ? from == null || kind != null || a.code().startsWith(from) : a.code().compareTo(to) <= 0 || a.code().startsWith(to));
    }

    private List<Account> accounts() {
        return db.fetch("SELECT id, code, name, kind FROM accounting.account ORDER BY code").map(r -> new Account(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
    }

    private List<Column> columns(boolean day, LocalDate from, LocalDate to, String beside) {
        var company = companies.get();
        var now = day ? company.date(to) : company.date(from) + " to " + company.date(to);
        if ("YEAR".equals(beside)) {
            var last = to.plusDays(1).getDayOfMonth() == 1 ? to.plusDays(1).minusYears(1).minusDays(1) : to.minusYears(1);
            return List.of(new Column(now, from, to), new Column("A year before", from.minusYears(1), last));
        }
        if ("BEFORE".equals(beside)) {
            if (day) return List.of(new Column(now, from, to), new Column(company.date(from.minusDays(1)), from, from.minusDays(1)));
            boolean months = from.getDayOfMonth() == 1 && to.plusDays(1).getDayOfMonth() == 1;
            var before = months ? from.minusMonths(ChronoUnit.MONTHS.between(from, to.plusDays(1))) : from.minusDays(ChronoUnit.DAYS.between(from, to) + 1);
            return List.of(new Column(now, from, to), new Column("Before", before, from.minusDays(1)));
        }
        if (!"MONTHS".equals(beside)) return List.of(new Column(now, from, to));
        var all = new ArrayList<Column>();
        for (var first = from; !first.isAfter(to); first = first.withDayOfMonth(1).plusMonths(1)) {
            var last = first.withDayOfMonth(first.lengthOfMonth());
            all.add(new Column(first.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) + " " + first.getYear(), first, last.isAfter(to) ? to : last));
            if (all.size() > MOST_COLUMNS) throw Problem.invalidField("from", "Choose at most " + MOST_COLUMNS + " months.");
        }
        if (!day && all.size() > 1) all.add(new Column("Together", from, to));
        return all;
    }

    /** Debit less credit for each account. */
    private Map<UUID, BigDecimal> sums(boolean day, Column column, UUID costCentre) {
        var sums = new HashMap<UUID, BigDecimal>();
        db.fetch("""
                SELECT l.account_id, sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id
                 WHERE e.state = 'POSTED' AND (?::boolean OR e.date >= ?::date) AND e.date <= ?::date AND (?::uuid IS NULL OR l.cost_centre_id = ?::uuid) GROUP BY 1""", day, column.from(), column.to(), costCentre, costCentre)
                .forEach(r -> sums.put(r.get(0, UUID.class), r.get(1, BigDecimal.class)));
        return sums;
    }

    @Bean
    Report ownStatementReport(ObjectProvider<Records> records) {
        return new Report("accounting.own_statement", "Statements of your own", "A statement with your own lines, as laid out under Statement layouts.", AccountingTypes.REPORTS,
                List.of(Field.link("layout", "Layout", LAYOUT).asRequired(), Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE), Field.choice("beside", "Beside it", "BEFORE", "The time before", "YEAR", "A year before", "MONTHS", "Every month"), Field.link("costCentre", "Cost centre", com.modulyard.accounting.Accounting.COST_CENTRE)), a -> {
            var name = db.fetchOne("SELECT covers, note FROM accounting.statement_layout WHERE id = ?::uuid", a.link("layout"));
            if (name == null) throw Problem.notFound();
            boolean day = name.get(0, String.class).equals("DAY");
            var columns = columns(day, a.date("from"), a.date("to"), a.text("beside"));
            var sums = columns.stream().map(c -> sums(day, c, a.link("costCentre"))).toList();
            var heads = new ArrayList<Report.Column>(List.of(Report.text("")));
            for (var c : columns) heads.add(Report.money(c.title()));
            var sheet = Report.sheet(heads.toArray(Report.Column[]::new));
            var accounts = accounts();
            var used = new LinkedHashMap<UUID, Integer>();
            var known = new HashMap<String, BigDecimal[]>();
            int decimals = Company.decimals(companies.get().currencyCode());
            for (var r : db.fetch("SELECT title, does, mark, account_kind, from_code, to_code, counted, each_account, formula FROM accounting.statement_layout_line WHERE parent_id = ?::uuid ORDER BY position", a.link("layout"))) {
                var title = r.get(0, String.class);
                var values = new BigDecimal[columns.size()];
                switch (r.get(1, String.class)) {
                    case "HEADING" -> { sheet.heading(title); continue; }
                    case "SUM" -> {
                        var formula = new Formula(r.get(8, String.class));
                        for (int i = 0; i < values.length; i++) {
                            int at = i;
                            try {
                                values[i] = formula.value(n -> known.get(n)[at] == null ? BigDecimal.ZERO : known.get(n)[at]).setScale(decimals, RoundingMode.HALF_UP);
                            } catch (Formula.Wrong e) {
                                // Such as a part of nothing. The place stays empty.
                                values[i] = null;
                            }
                        }
                        sheet.total(row(title, values));
                    }
                    default -> {
                        var line = new HashMap<String, Object>();
                        line.put("accountKind", r.get(3));
                        line.put("fromCode", r.get(4));
                        line.put("toCode", r.get(5));
                        boolean in = "IN".equals(r.get(6, String.class)), each = r.get(7, Boolean.class);
                        java.util.Arrays.fill(values, BigDecimal.ZERO);
                        var rows = new ArrayList<Account>();
                        for (var account : accounts) if (fits(line, account)) {
                            used.merge(account.id(), 1, Integer::sum);
                            if (sums.stream().noneMatch(s -> s.getOrDefault(account.id(), BigDecimal.ZERO).signum() != 0)) continue;
                            rows.add(account);
                            for (int i = 0; i < values.length; i++) values[i] = values[i].add(amount(sums.get(i), account, in));
                        }
                        if (!each) sheet.row(0, null, row(title, values));
                        else {
                            sheet.heading(title);
                            for (var account : rows) {
                                var amounts = new BigDecimal[values.length];
                                for (int i = 0; i < values.length; i++) amounts[i] = amount(sums.get(i), account, in);
                                sheet.row(1, "/reports/accounting.general_ledger?account=" + account.id() + "&from=" + columns.getFirst().from() + "&to=" + columns.getFirst().to(), row(account.code() + " " + account.name(), amounts));
                            }
                            sheet.total(row("Total " + title.toLowerCase(Locale.ROOT), values));
                        }
                    }
                }
                if (r.get(2) != null) known.put(r.get(2, String.class), values);
            }
            var note = new ArrayList<String>();
            if (name.get(1) != null) note.add(name.get(1, String.class));
            var left = accounts.stream().filter(x -> (day || RESULT.contains(x.kind())) && !used.containsKey(x.id()) && sums.stream().anyMatch(s -> s.getOrDefault(x.id(), BigDecimal.ZERO).signum() != 0)).map(x -> x.code() + " " + x.name()).toList();
            if (!left.isEmpty()) note.add("Not on this statement: " + String.join(", ", left.subList(0, Math.min(10, left.size()))) + (left.size() > 10 ? " and " + (left.size() - 10) + " more" : "") + ".");
            var twice = accounts.stream().filter(x -> used.getOrDefault(x.id(), 0) > 1).map(x -> x.code() + " " + x.name()).limit(10).toList();
            if (!twice.isEmpty()) note.add("On more than one line: " + String.join(", ", twice) + ".");
            return (note.isEmpty() ? sheet : sheet.note(String.join(" ", note))).done();
        });
    }

    private static BigDecimal amount(Map<UUID, BigDecimal> sums, Account account, boolean in) {
        var amount = sums.getOrDefault(account.id(), BigDecimal.ZERO);
        return in ? amount.negate() : amount;
    }

    private static Object[] row(String title, BigDecimal[] values) {
        var row = new Object[values.length + 1];
        row[0] = title;
        System.arraycopy(values, 0, row, 1, values.length);
        return row;
    }
}
