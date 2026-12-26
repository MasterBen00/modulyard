package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.TAX_FORM;
import static com.modulyard.accounting.Accounting.TAX_RETURN;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Returns for VAT, GST or sales tax. A form says which figure goes in which box. A return works the boxes out from the posted documents and,
 * once filed, stays as it is. What is posted into its months later comes in the next return, so nothing is left out or counted twice.
 */
@Component
class TaxReturns {

    private static final String POST = TAX_RETURN + ".post";
    /** One box with a sign before it. */
    private static final Pattern PART = Pattern.compile("([+-])\\s*([A-Za-z0-9.]+)\\s*");
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Ledger> ledger;
    private final ObjectProvider<Settlements> settlements;
    private final Company.Current companies;
    private final Numbers numbers;

    TaxReturns(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Ledger> ledger, ObjectProvider<Settlements> settlements, Company.Current companies, Numbers numbers) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.settlements = settlements;
        this.companies = companies;
        this.numbers = numbers;
    }

    // ---- forms

    /** @return box to sign, or null when it is not written like 1 + 2 - 4 */
    private static Map<String, Integer> parts(String boxes) {
        if (boxes == null) return null;
        var text = boxes.strip();
        if (!text.startsWith("-") && !text.startsWith("+")) text = "+" + text;
        var found = new LinkedHashMap<String, Integer>();
        var m = PART.matcher(text);
        int at = 0;
        while (m.find() && m.start() == at) {
            if (found.put(m.group(2), m.group(1).equals("+") ? 1 : -1) != null) return null;
            at = m.end();
        }
        return at == text.length() && !found.isEmpty() ? found : null;
    }

    private static boolean adds(Object figure) { return "SUM".equals(figure) || "APART".equals(figure); }

    void checkForm(Draft d) {
        var lines = d.lines("lines");
        if (lines.isEmpty()) d.problem("lines", "Add at least one box.");
        var before = new ArrayList<String>();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var code = line.get("code") instanceof String c ? c.strip() : "";
            if (!code.matches("[A-Za-z0-9.]{1,12}")) d.problem("lines." + i + ".code", "Use letters, digits and dots only.");
            else if (before.contains(code)) d.problem("lines." + i + ".code", "This box is here twice.");
            if (adds(line.get("figure"))) {
                var parts = parts((String) line.get("boxes"));
                if (parts == null) d.problem("lines." + i + ".boxes", "Write it like 1 + 2 - 4.");
                else for (var part : parts.keySet()) if (!before.contains(part)) d.problem("lines." + i + ".boxes", "Box " + part + " must stand above this one.");
            } else line.put("boxes", null);
            if (adds(line.get("figure")) || "TYPED".equals(line.get("figure"))) line.put("taxGroupId", null);
            line.put("code", code);
            before.add(code);
        }
    }

    // ---- what is in a return

    /**
     * Entries with tax up to the last day that no filed return has. Those from before the first day are only taken when an earlier return covered
     * their day, as before the first return the tax was declared some other way.
     */
    private static final String OPEN = """
            FROM accounting.entry e WHERE e.state = 'POSTED' AND e.date <= ?::date AND EXISTS (SELECT 1 FROM accounting.tax_entry t WHERE t.entry_id = e.id)
             AND NOT EXISTS (SELECT 1 FROM accounting.tax_return_entry x WHERE x.entry_id = e.id)
             AND (e.date >= ?::date OR e.date >= (SELECT min(r.starts_on) FROM accounting.tax_return r WHERE r.state = 'FILED'))""";

    private record Sum(String side, UUID group, boolean claimable, BigDecimal base, BigDecimal tax) {}

    private List<Sum> sums(LocalDate from, LocalDate to) {
        return db.resultQuery("SELECT t.side, t.tax_group_id, t.claimable, sum(t.base), sum(t.tax) FROM accounting.tax_entry t WHERE t.entry_id IN (SELECT e.id " + OPEN + ") GROUP BY 1, 2, 3", to, from)
                .fetch(r -> new Sum(r.get(0, String.class), r.get(1, UUID.class), r.get(2, Boolean.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class)));
    }

    private static BigDecimal of(List<Sum> sums, String figure, UUID group) {
        return sums.stream().filter(s -> group == null || s.group().equals(group)).filter(s -> s.side().equals(figure.startsWith("SALES") ? "SALES" : "PURCHASES"))
                .filter(s -> !figure.equals("PURCHASE_TAX") || s.claimable()).filter(s -> !figure.equals("PURCHASE_COST") || !s.claimable())
                .map(s -> figure.endsWith("BASE") ? s.base() : s.tax()).reduce(ZERO, BigDecimal::add);
    }

    private static final Map<String, String> HOW = Map.of("SALES_BASE", "Sales before tax", "SALES_TAX", "Tax on sales", "PURCHASE_BASE", "Purchases before tax", "PURCHASE_TAX", "Tax on purchases, claimed back",
            "PURCHASE_COST", "Tax on purchases, not claimed", "TYPED", "Typed in");

    private List<Map<String, Object>> boxes(UUID form, LocalDate from, LocalDate to, List<Map<String, Object>> before) {
        var typed = new HashMap<Object, Object>();
        for (var line : before) typed.put(line.get("code"), line.get("amount"));
        var sums = sums(from, to);
        var values = new HashMap<String, BigDecimal>();
        var made = new ArrayList<Map<String, Object>>();
        for (var r : db.fetch("SELECT l.code, l.title, l.figure, l.tax_group_id, l.boxes, l.whole, g.name FROM accounting.tax_form_line l LEFT JOIN catalogue.tax_group g ON g.id = l.tax_group_id WHERE l.parent_id = ?::uuid ORDER BY l.position", form)) {
            var figure = r.get(2, String.class);
            BigDecimal amount;
            if (adds(figure)) {
                amount = parts(r.get(4, String.class)).entrySet().stream().map(p -> values.get(p.getKey()).multiply(BigDecimal.valueOf(p.getValue()))).reduce(ZERO, BigDecimal::add);
                if (figure.equals("APART")) amount = amount.abs();
            } else if (figure.equals("TYPED")) amount = typed.get(r.get(0)) instanceof BigDecimal n ? n : ZERO;
            else amount = of(sums, figure, r.get(3, UUID.class));
            if (r.get(5, Boolean.class)) amount = amount.setScale(0, RoundingMode.DOWN);
            values.put(r.get(0, String.class), amount);
            var line = new HashMap<String, Object>();
            line.put("code", r.get(0));
            line.put("title", r.get(1));
            line.put("how", adds(figure) ? "Box " + r.get(4) : HOW.get(figure) + (r.get(6) == null ? "" : ", " + r.get(6)));
            line.put("amount", amount);
            made.add(line);
        }
        return made;
    }

    private int late(LocalDate from, LocalDate to) { return db.fetchSingle("SELECT count(*) " + OPEN + " AND e.date < ?::date", to, from, from).get(0, Integer.class); }

    void check(Draft d) {
        if (d.isNew()) d.set("state", "DRAFT");
        LocalDate from = d.date("startsOn"), to = d.date("endsOn");
        if (from == null || to == null || d.get("formId") == null) return;
        if (to.isBefore(from)) {
            d.problem("endsOn", "This is before the first day.");
            return;
        }
        var last = lastDay();
        if (last != null && !from.isAfter(last)) d.problem("startsOn", "A return is filed up to " + companies.get().date(last) + ". Start on the day after.");
        d.set("lines", boxes(d.link("formId"), from, to, d.lines("lines")));
        d.set("late", late(from, to));
        if (d.isNew()) d.set("number", numbers.next("TAXR", companies.get().today()));
    }

    private LocalDate lastDay() { return db.fetchSingle("SELECT max(ends_on) FROM accounting.tax_return WHERE state = 'FILED'").get(0, LocalDate.class); }

    // ---- steps

    private List<Map<String, Object>> now(Rec r) { return boxes(r.link("formId"), r.date("startsOn"), r.date("endsOn"), r.lines("lines")); }

    void again(Rec r) {
        records.getObject().set(TAX_RETURN, r.id(), Map.of("lines", now(r), "late", late(r.date("startsOn"), r.date("endsOn"))), "worked out again");
    }

    private static boolean same(List<Map<String, Object>> a, List<Map<String, Object>> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).get("code").equals(b.get(i).get("code")) || ((BigDecimal) a.get(i).get("amount")).compareTo((BigDecimal) b.get(i).get("amount")) != 0) return false;
        return true;
    }

    void file(Rec r) {
        LocalDate from = r.date("startsOn"), to = r.date("endsOn"), today = companies.get().today();
        // One at a time, so no entry gets into two returns.
        db.execute("SELECT 1 FROM accounting.settings FOR UPDATE");
        if (!to.isBefore(today)) throw Problem.conflict("These months are not over yet.");
        var last = lastDay();
        if (last != null && !from.isAfter(last)) throw Problem.conflict("A return is filed up to " + companies.get().date(last) + " already.");
        if (!same(now(r), r.lines("lines"))) throw Problem.conflict("Something was posted since these figures were worked out. Work them out again and look at them first.");
        var sums = sums(from, to);
        var out = of(sums, "SALES_TAX", null);
        var in = of(sums, "PURCHASE_TAX", null);
        db.execute("INSERT INTO accounting.tax_return_entry (company_id, entry_id, return_id) SELECT e.company_id, e.id, ?::uuid " + OPEN, r.id(), to, from);
        var values = new HashMap<String, Object>(Map.of("state", "FILED", "filedOn", today));
        var book = ledger.getObject();
        var lines = new ArrayList<Ledger.Line>();
        if (out.signum() != 0) lines.add(Ledger.Line.of(book.account("TAX_OUT"), out));
        if (in.signum() != 0) lines.add(Ledger.Line.of(book.account("TAX_IN"), in.negate()));
        var due = out.subtract(in);
        if (due.signum() != 0) lines.add(Ledger.Line.of(book.accountOrAdd("TAX_DUE", "2120", "Tax to pay after returns", "CURRENT_LIABILITY"), due.negate()));
        // On the last day of the return, or today when those books are closed.
        var closed = db.fetchSingle("SELECT locked_until FROM accounting.settings").get(0, LocalDate.class);
        if (!lines.isEmpty()) values.put("entryId", book.post(new Ledger.Posting(closed != null && !to.isAfter(closed) ? today : to, "GENERAL", "Tax return " + r.text("number"), new Ledger.Source(TAX_RETURN, r.id(), r.text("number")), lines, List.of())));
        records.getObject().set(TAX_RETURN, r.id(), values, "filed");
    }

    void back(Rec r) {
        if (!r.date("endsOn").equals(lastDay())) throw Problem.conflict("Take back the newest return first.");
        if (r.get("entryId") != null) ledger.getObject().reverse(r.link("entryId"), companies.get().today(), settlements.getObject());
        db.execute("DELETE FROM accounting.tax_return_entry WHERE return_id = ?::uuid", r.id());
        var values = new HashMap<String, Object>(Map.of("state", "DRAFT"));
        values.put("filedOn", null);
        values.put("entryId", null);
        records.getObject().set(TAX_RETURN, r.id(), values, "taken back");
    }

    @Configuration
    static class Types {

        @Bean NumberSeries taxReturnNumbers() { return new NumberSeries("TAXR", "Tax returns"); }

        @Bean
        RecordType taxForm(TaxReturns returns) {
            return RecordType.forSetUp(TAX_FORM, "Tax return form", "Tax return forms", "accounting.tax_form", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("source", "Where the form is published"),
                    Field.lines("lines", "Boxes, from top to bottom", "accounting.tax_form_line", Field.text("code", "Box").asRequired(), Field.text("title", "What it is called").asRequired(),
                            Field.choice("figure", "Figure", "SALES_BASE", "Sales before tax", "SALES_TAX", "Tax on sales", "PURCHASE_BASE", "Purchases before tax", "PURCHASE_TAX", "Tax on purchases that is claimed back", "PURCHASE_COST", "Tax on purchases that is not claimed",
                                    "SUM", "Other boxes together", "APART", "Other boxes together, without a minus sign", "TYPED", "Typed in by hand").asRequired(),
                            Field.link("taxGroupId", "Only this tax", Catalogue.TAX_GROUP), Field.text("boxes", "Which boxes, such as 1 + 2 - 4"), Field.of("whole", "Without the part after the point", Kind.YES_NO)))
                    .beforeSave(returns::checkForm);
        }

        @Bean
        RecordType taxReturn(TaxReturns returns) {
            return new RecordType(TAX_RETURN, "Tax return", "Tax returns", "accounting.tax_return", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("formId", "Form", TAX_FORM).asRequired(),
                    Field.of("startsOn", "First day", Kind.DATE).asRequired(), Field.of("endsOn", "Last day", Kind.DATE).asRequired(), Field.of("dueOn", "To file by", Kind.DATE), Field.choice("state", "State", "DRAFT", "Draft", "FILED", "Filed").asReadOnly(),
                    Field.of("filedOn", "Marked as filed on", Kind.DATE).asReadOnly().hiddenInList(), Field.text("reference", "Reference from the tax office").searchable().hiddenInList(), Field.of("late", "Late documents from earlier months", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(),
                    Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(), Field.link("entryId", "Journal entry", Accounting.ENTRY).asReadOnly().hiddenInList(),
                    Field.lines("lines", "Boxes. Only typed ones keep what you enter", "accounting.tax_return_line", Field.text("code", "Box").asRequired(), Field.text("title", "What it is").asReadOnly(), Field.text("how", "Comes from").asReadOnly(), Field.of("amount", "Amount", Kind.MONEY)))
                    .sortedBy("-endsOn").beforeSave(returns::check).lockedWhen(r -> r.is("state", "FILED") ? Optional.of("This return is filed. Take it back to change it.") : Optional.empty())
                    .printed(r -> "Tax return", r -> null, "state", "late", "note", "entryId", "dueOn")
                    .action(new Action("again", "Work out again", TAX_RETURN + ".edit", false, r -> r.is("state", "DRAFT"), returns::again))
                    .action(new Action("file", "Mark as filed", POST, true, r -> r.is("state", "DRAFT"), returns::file))
                    .action(new Action("back", "Take back", POST, true, r -> r.is("state", "FILED"), returns::back));
        }

        @Bean
        Report taxReturnDetail(DSLContext db) {
            return new Report("accounting.tax_return_detail", "Behind a tax return", "Every document that a filed return counted.", AccountingTypes.REPORTS, List.of(Field.link("return", "Tax return", TAX_RETURN).asRequired()), a -> {
                var sheet = sheet(date("Date"), text("Document"), text("Side"), text("Tax"), number("Rate %"), money("Before tax"), money("Tax amount"));
                for (var r : db.fetch("""
                        SELECT e.date, coalesce(e.source_number, e.number), CASE t.side WHEN 'SALES' THEN 'Sales' ELSE 'Purchases' END, g.name, t.percent, t.base, t.tax, coalesce(e.source_type, 'accounting.entry'), coalesce(e.source_id, e.id)
                          FROM accounting.tax_return_entry x JOIN accounting.entry e ON e.id = x.entry_id JOIN accounting.tax_entry t ON t.entry_id = e.id JOIN catalogue.tax_group g ON g.id = t.tax_group_id
                         WHERE x.return_id = ?::uuid ORDER BY t.side DESC, e.date, e.id""", a.link("return")))
                    sheet.row(0, "/r/" + r.get(7) + "/" + r.get(8), r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class));
                return sheet.done();
            });
        }
    }

    /** Forms that are ready to add. Each company may then change its own copy. */
    @RestController
    @RequestMapping("/api/accounting/tax-forms")
    static class Ready {

        record Box(String code, String title, String figure, String boxes, boolean whole) {}
        record Form(String key, String name, String about, String source, List<Box> boxes) {}
        record Offer(String key, String name, String about, String source) {}
        record Made(UUID id) {}

        private static final List<Form> ALL = List.of(
                new Form("simple", "Tax return", "Tax on sales, tax on purchases and the difference, with a box for corrections.", null, List.of(
                        new Box("1", "Sales before tax", "SALES_BASE", null, false), new Box("2", "Tax on sales", "SALES_TAX", null, false), new Box("3", "Purchases before tax", "PURCHASE_BASE", null, false),
                        new Box("4", "Tax on purchases, claimed back", "PURCHASE_TAX", null, false), new Box("5", "Corrections", "TYPED", null, false), new Box("6", "Tax to pay, or to get back when below zero", "SUM", "2 - 4 + 5", false))),
                new Form("uk", "UK VAT return", "The nine boxes of the United Kingdom. Type boxes 2, 8 and 9, which are only for goods between Northern Ireland and the EU.",
                        "HMRC, VAT Notice 700/12, updated 19 December 2025: https://www.gov.uk/guidance/how-to-fill-in-and-submit-your-vat-return-vat-notice-70012", List.of(
                        new Box("1", "VAT due in the period on sales and other outputs", "SALES_TAX", null, false), new Box("2", "VAT due in the period on acquisitions of goods made in Northern Ireland from EU member states", "TYPED", null, false),
                        new Box("3", "Total VAT due", "SUM", "1 + 2", false), new Box("4", "VAT reclaimed in the period on purchases and other inputs", "PURCHASE_TAX", null, false),
                        new Box("5", "Net VAT to pay to HMRC or reclaim", "APART", "3 - 4", false), new Box("6", "Total value of sales and all other outputs excluding any VAT", "SALES_BASE", null, true),
                        new Box("7", "Total value of purchases and all other inputs excluding any VAT", "PURCHASE_BASE", null, true), new Box("8", "Total value of supplies of goods from Northern Ireland to EU member states, excluding any VAT", "TYPED", null, true),
                        new Box("9", "Total value of acquisitions of goods into Northern Ireland from EU member states, excluding any VAT", "TYPED", null, true))));

        private final Records records;

        Ready(Records records) { this.records = records; }

        @GetMapping
        List<Offer> offers() {
            com.modulyard.platform.Actor.current().require(TAX_FORM + ".create");
            return ALL.stream().map(f -> new Offer(f.key(), f.name(), f.about(), f.source())).toList();
        }

        @PostMapping("/{key}")
        @Transactional
        public Made add(@PathVariable String key) {
            com.modulyard.platform.Actor.current().require(TAX_FORM + ".create");
            var form = ALL.stream().filter(f -> f.key().equals(key)).findFirst().orElseThrow(Problem::notFound);
            var values = new HashMap<String, Object>(Map.of("name", form.name()));
            if (form.source() != null) values.put("source", form.source());
            values.put("lines", form.boxes().stream().map(b -> {
                var line = new HashMap<String, Object>(Map.of("code", b.code(), "title", b.title(), "figure", b.figure(), "whole", b.whole()));
                line.put("boxes", b.boxes());
                return line;
            }).toList());
            return new Made(records.make(TAX_FORM, values));
        }
    }
}
