package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Paper;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;

/** Letters and contracts with gaps such as {{record.name}}, filled from a record of any module and printed on the company's paper. */
@Component
class Templates {

    record Wish(UUID template, RecordLinks.Target record, UUID folder, String name) {}
    /** @param unknown gaps that this record has nothing for */
    record Filled(String title, String text, List<String> unknown) {}
    record Gap(String key, String title) {}
    private record Ready(Filled filled, UUID type, String page) {}

    private static final Pattern GAP = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.]{1,100})\\s*}}");
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*");
    private static final String TABLE = "\u0001";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<RecordLinks> links;
    private final Company.Current companies;
    private final Paper paper;
    private final TransactionTemplate transaction;

    Templates(DSLContext db, ObjectProvider<Records> records, ObjectProvider<RecordLinks> links, Company.Current companies, Paper paper, TransactionTemplate transaction) {
        this.db = db;
        this.records = records;
        this.links = links;
        this.companies = companies;
        this.paper = paper;
        this.transaction = transaction;
    }

    void checkClause(Draft clause) {
        if (clause.text("key") != null && !clause.text("key").matches("[a-z0-9_]{1,60}")) clause.problem("key", "Use small letters, numbers and _ only, such as late_payment.");
        else if (clause.text("key") != null && db.fetchOne("SELECT 1 FROM documents.clause WHERE key = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", clause.text("key"), clause.before() == null ? null : clause.before().id()) != null) clause.problem("key", "Another clause has this short name.");
        if (clause.before() != null && clause.text("key") != null && !clause.text("key").equals(clause.before().text("key")) && !users(clause.before().text("key")).isEmpty()) clause.problem("key", "It is used in " + String.join(", ", users(clause.before().text("key"))) + ". Change that first.");
        checkGaps(clause, "text", List.of());
    }

    void notUsed(Rec clause) {
        var users = users(clause.text("key"));
        if (!users.isEmpty()) throw Problem.conflict("It is used in " + String.join(", ", users) + ". Change that first.");
    }

    private List<String> users(String key) {
        return db.fetch("SELECT name FROM documents.template WHERE archived_at IS NULL AND text ~ ? ORDER BY lower(name) LIMIT 5", "\\{\\{\\s*clause\\." + key + "\\s*\\}\\}").getValues(0, String.class);
    }

    /** Puts the text of clauses in first, as they may have gaps too. A clause in a clause is not possible, so this ends. */
    private String withClauses(String text) {
        if (!text.contains("clause.")) return text;
        var clauses = db.fetch("SELECT key, text FROM documents.clause WHERE archived_at IS NULL").intoMap(r -> r.get(0, String.class), r -> r.get(1, String.class));
        return GAP.matcher(text).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(m.group(1).startsWith("clause.") ? clauses.getOrDefault(m.group(1).substring(7), m.group()) : m.group()));
    }

    void check(Draft template) {
        checkGaps(template, "title", List.of());
        checkGaps(template, "text", db.fetch("SELECT 'clause.' || key FROM documents.clause WHERE archived_at IS NULL").getValues(0, String.class));
    }

    private void checkGaps(Draft template, String field, List<String> clauses) {
            var text = template.text(field);
            if (text == null) return;
            if (GAP.matcher(text).replaceAll("").contains("{{")) template.problem(field, "A gap is not complete. Write it like {{record.name}}.");
            GAP.matcher(text).results().map(m -> m.group(1)).filter(g -> !g.startsWith("record.") && !clauses.contains(g) && !List.of("today", "company.name", "company.details", "me.name").contains(g)).findFirst()
                    .ifPresent(g -> template.problem(field, "{{" + g + "}} is not known. Use today, company.name, company.details, me.name, or record. and the name of a detail."));
    }

    /** What can be put in a template for this kind of record. */
    List<Gap> gaps(String typeKey) {
        var gaps = new ArrayList<>(List.of(new Gap("today", "Today's date"), new Gap("company.name", "Name of our company"), new Gap("company.details", "Address and details of our company"), new Gap("me.name", "Name of whoever makes the document")));
        db.fetch("SELECT key, name FROM documents.clause WHERE archived_at IS NULL ORDER BY lower(name)").forEach(r -> gaps.add(new Gap("clause." + r.get(0), "Clause: " + r.get(1))));
        if (typeKey == null || typeKey.isBlank()) return gaps;
        var type = links.getObject().types().get(typeKey);
        if (type == null) throw Problem.notFound();
        Actor.current().require(typeKey + ".view");
        for (var field : type.fields()) if (field.viewPermission() == null || Actor.current().can(field.viewPermission())) gaps.add(new Gap("record." + field.name(), field.title()));
        return gaps;
    }

    Filled fill(Wish wish) {
        return ready(wish, false).filled();
    }

    record Made(byte[] pdf, String title, UUID type) {}

    /** The slow part runs outside a transaction. */
    Made pdf(Wish wish) {
        var ready = transaction.execute(s -> ready(wish, true));
        if (!ready.filled().unknown().isEmpty()) throw Problem.invalid("This record has nothing for: " + String.join(", ", ready.filled().unknown()) + ". Change the template, or choose another record.");
        return new Made(paper.pdf(ready.page()), ready.filled().title(), ready.type());
    }

    private Ready ready(Wish wish, boolean page) {
        if (wish.template() == null) throw Problem.invalidField("template", "Choose a template.");
        var template = records.getObject().get(TEMPLATE, wish.template());
        if (template.archived()) throw Problem.invalidField("template", "This template is archived.");
        var record = wish.record() == null || wish.record().id() == null ? null : links.getObject().mayPointAt(wish.record());
        var company = companies.get();
        var unknown = new LinkedHashSet<String>();
        var title = GAP.matcher(template.text("title")).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(value(m.group(1), wish, record, company, unknown).replace(TABLE, "")));
        var text = GAP.matcher(withClauses(template.text("text"))).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(value(m.group(1), wish, record, company, unknown)));
        return new Ready(new Filled(title, text.replace(TABLE, ""), List.copyOf(unknown)), template.link("typeId"), page ? paper.page(title, company.date(company.today()), html(text)) : null);
    }

    private String value(String gap, Wish wish, Rec record, Company company, LinkedHashSet<String> unknown) {
        switch (gap) {
            case "today" -> { return company.date(company.today()); }
            case "company.name" -> { return company.name(); }
            case "company.details" -> { return company.printDetails() == null ? "" : company.printDetails(); }
            case "me.name" -> {
                var me = Actor.current().userId();
                return me == null ? "" : db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", me).get(0, String.class);
            }
            default -> { /* From the record, below. */ }
        }
        var name = gap.startsWith("record.") ? gap.substring("record.".length()) : "";
        if (record == null || !record.values().containsKey(name)) {
            unknown.add(gap);
            return "";
        }
        var field = links.getObject().types().get(wish.record().type()).fields().stream().filter(f -> f.name().equals(name)).findFirst().orElse(null);
        if (field != null && field.kind() == Kind.LINES) return table(field, record.lines(name), company);
        return clean(show(field, record.get(name), record.labels().get(name), company));
    }

    private static String clean(String text) {
        return text.replace(TABLE, "");
    }

    /** One line of text for each row. The mark in front and between the columns makes it a table on paper. */
    private static String table(Field lines, List<Map<String, Object>> rows, Company company) {
        var columns = lines.lines().stream().filter(f -> f.viewPermission() == null || Actor.current().can(f.viewPermission())).filter(f -> rows.stream().anyMatch(r -> r.get(f.name()) != null)).toList();
        if (columns.isEmpty()) return "";
        var out = new ArrayList<String>();
        out.add(columns.stream().map(Field::title).collect(Collectors.joining(" " + TABLE + "| ", TABLE, "")));
        for (var row : rows) out.add(columns.stream().map(f -> clean(show(f, row.get(f.name()), (String) row.get(f.name() + "Label"), company)).replaceAll("\\s+", " ")).collect(Collectors.joining(" " + TABLE + "| ", TABLE, "")));
        return "\n" + String.join("\n", out) + "\n";
    }

    private static String show(Field field, Object value, String label, Company company) {
        if (value == null) return "";
        if (label != null) return label;
        // The other record is hidden from this person, so its number would be all there is.
        if (field != null && field.kind() == Kind.LINK) return "";
        if (field != null && field.kind() == Kind.CHOICE) return field.choices().stream().filter(c -> c.value().equals(value)).map(Field.Choice::title).findFirst().orElse(value.toString());
        return switch (value) {
            case BigDecimal n -> field != null && field.kind() == Kind.MONEY ? company.money(n) : company.number(n);
            case LocalDate d -> company.date(d);
            case OffsetDateTime m -> company.moment(m);
            case Boolean b -> b ? "Yes" : "No";
            case String[] tags -> String.join(", ", tags);
            default -> value.toString();
        };
    }

    /** Simple marks only: # for a heading, - for a list, ** for bold, --- for a line. Everything is escaped first. */
    static String html(String text) {
        var out = new StringBuilder();
        String open = "";
        boolean head = false;
        for (var raw : (text + "\n").split("\n", -1)) {
            var line = raw.strip();
            String kind = line.startsWith(TABLE) ? "table" : line.startsWith("- ") ? "ul" : line.isEmpty() || line.startsWith("# ") || line.startsWith("## ") || line.equals("---") ? "" : "p";
            if (!kind.equals(open)) {
                if (!open.isEmpty()) out.append("</").append(open).append('>');
                if (!kind.isEmpty()) out.append('<').append(kind).append('>');
                head = kind.equals("table");
            } else if (kind.equals("p")) out.append("<br>");
            open = kind;
            if (line.isEmpty()) continue;
            if (kind.equals("table")) {
                var cell = head ? "th" : "td";
                out.append("<tr>");
                for (var part : line.substring(1).split(" ?" + TABLE + "\\| ", -1)) out.append('<').append(cell).append('>').append(rich(part)).append("</").append(cell).append('>');
                out.append("</tr>");
                head = false;
            }
            else if (kind.equals("ul")) out.append("<li>").append(rich(line.substring(2))).append("</li>");
            else if (line.equals("---")) out.append("<hr>");
            else if (line.startsWith("## ")) out.append("<h3>").append(rich(line.substring(3))).append("</h3>");
            else if (line.startsWith("# ")) out.append("<h2>").append(rich(line.substring(2))).append("</h2>");
            else out.append(rich(line));
        }
        return out.toString();
    }

    private static String rich(String text) {
        return BOLD.matcher(HtmlUtils.htmlEscape(text)).replaceAll("<strong>$1</strong>");
    }
}
