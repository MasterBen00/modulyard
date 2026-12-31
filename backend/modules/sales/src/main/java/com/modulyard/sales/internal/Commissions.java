package com.modulyard.sales.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.Sales;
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
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/**
 * What sellers earn. A statement works out everything somebody ever earned up to a day and takes off what earlier statements gave.
 * So a sale that is credited or refunded later takes its commission back by itself, in the next statement.
 */
@Component
class Commissions implements Daily {

    static final String POST = Sales.COMMISSION + ".approve";

    private record Rule(UUID id, UUID person, UUID team, UUID item, UUID category, BigDecimal percent, boolean margin, boolean billed, LocalDate from, LocalDate to) {
        /** The rule that says most about the sale wins: first who sold, then what was sold. */
        int weight() { return (person != null ? 8 : team != null ? 4 : 0) + (item != null ? 2 : category != null ? 1 : 0); }
    }
    private record Key(UUID order, UUID rule) {}
    private static final class Sum { BigDecimal base = BigDecimal.ZERO, earned = BigDecimal.ZERO, before = BigDecimal.ZERO, percent = BigDecimal.ZERO; }

    /**
     * Every line of an order on a posted invoice or credit note, before tax. "Came in" is the part of it the customer really paid: money received for an invoice, or given back for a credit note.
     * A credit note that only lowers an unpaid invoice changes nothing there, as nothing had come in for it.
     */
    private static final String LINES = """
            SELECT o.id, o.date, o.team_id, l.item_id, i.category_id, x.sign * (d.amount - CASE WHEN n.tax_included THEN d.tax ELSE 0 END) AS net,
                   x.sign * k.quantity * coalesce(c.unit, i.cost, 0) AS cost,
                   CASE WHEN n.total = 0 THEN 1 ELSE least(p.money / n.total, 1) END AS came_in
              FROM sales.sales_order o JOIN accounting.order_link k ON k.order_id = o.id AND k.state = 'DONE' AND k.way IN ('BILLED', 'CREDITED') AND k.document_type = 'accounting.invoice'
              JOIN sales.sales_order_line l ON l.id = k.order_line_id JOIN accounting.invoice_line d ON d.id = k.document_line_id JOIN accounting.invoice n ON n.id = d.parent_id
              LEFT JOIN catalogue.item i ON i.id = l.item_id
              CROSS JOIN LATERAL (SELECT CASE k.way WHEN 'BILLED' THEN 1 ELSE -1 END AS sign) x
              CROSS JOIN LATERAL (SELECT sum(m.value) / nullif(sum(m.quantity), 0) AS unit FROM accounting.order_link m WHERE m.order_line_id = l.id AND m.state = 'DONE' AND m.way = 'MOVED') c
              CROSS JOIN LATERAL (
                   SELECT coalesce(sum(s.amount), 0) AS money FROM accounting.open_item own JOIN accounting.settlement s ON own.id IN (s.owed_id, s.paid_id) AND s.undone_at IS NULL AND s.date <= ?::date
                     JOIN accounting.open_item other ON other.id IN (s.owed_id, s.paid_id) AND other.id <> own.id AND other.source_type = 'accounting.receipt' WHERE own.source_id = n.id) p
             WHERE o.owner_id = ?::uuid AND n.state <> 'DRAFT' AND n.date <= ?::date
            """;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ItemLookup items;
    private final Ledger ledger;
    private final Numbers numbers;
    private final Company.Current companies;

    Commissions(DSLContext db, ObjectProvider<Records> records, ItemLookup items, Ledger ledger, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.items = items;
        this.ledger = ledger;
        this.numbers = numbers;
        this.companies = companies;
    }

    void checkRule(Draft d) {
        if (d.get("personId") != null && d.get("teamId") != null) d.problem("teamId", "Choose a person or a team, not both.");
        if (d.get("itemId") != null && d.get("categoryId") != null) d.problem("categoryId", "Choose an item or a category, not both.");
        if (d.number("percent") != null && (d.number("percent").signum() < 0 || d.number("percent").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("percent", "Use between 0 and 100.");
        if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        if (d.isNew() || db.fetchOne("SELECT 1 FROM sales.commission_line l JOIN sales.commission c ON c.id = l.parent_id WHERE l.rule_id = ?::uuid AND c.state IN ('APPROVED', 'PAID') LIMIT 1", d.before().id()) == null) return;
        for (var name : List.of("personId", "teamId", "itemId", "categoryId", "ofWhat", "earnedWhen", "startsOn")) if (!java.util.Objects.equals(d.get(name), d.before().get(name))) d.problem(name, "People were paid by this rule. End it, and make a new one.");
        if (d.number("percent") != null && d.number("percent").compareTo(d.before().number("percent")) != 0) d.problem("percent", "People were paid by this rule. End it, and make a new one.");
    }

    private List<Rule> rules(UUID person) {
        return db.resultQuery("""
                SELECT r.id, r.person_id, r.team_id, r.item_id, r.category_id, r.percent, r.of_what = 'MARGIN', r.earned_when = 'BILLED', r.starts_on, r.ends_on FROM sales.commission_rule r
                 WHERE r.archived_at IS NULL AND (r.person_id IS NULL OR r.person_id = ?::uuid)""", person)
                .fetch(r -> new Rule(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, BigDecimal.class), r.get(6, Boolean.class), r.get(7, Boolean.class), r.get(8, LocalDate.class), r.get(9, LocalDate.class)))
                .stream().sorted(java.util.Comparator.comparingInt(Rule::weight).reversed().thenComparing(Rule::from, java.util.Comparator.reverseOrder()).thenComparing(Rule::id)).toList();
    }

    /** @return what is new for this person, by order and rule; without what did not change */
    private Map<Key, Sum> work(UUID person, LocalDate until, UUID statement) {
        var rules = rules(person);
        var above = new HashMap<UUID, List<UUID>>();
        var all = new LinkedHashMap<Key, Sum>();
        for (var r : db.fetch(LINES + " ORDER BY o.date, o.id, l.position", until, person, until)) {
            var day = r.get(1, LocalDate.class);
            var categories = r.get(4) == null ? List.<UUID>of() : above.computeIfAbsent(r.get(4, UUID.class), items::categoryAndAbove);
            var rule = rules.stream().filter(x -> !day.isBefore(x.from()) && (x.to() == null || !day.isAfter(x.to())) && (x.team() == null || x.team().equals(r.get(2))) && (x.item() == null || x.item().equals(r.get(3)))
                    && (x.category() == null || categories.contains(x.category()))).findFirst().orElse(null);
            if (rule == null) continue;
            var base = r.get(5, BigDecimal.class);
            if (rule.margin()) base = base.subtract(r.get(6, BigDecimal.class));
            if (!rule.billed()) base = base.multiply(r.get(7, BigDecimal.class));
            var sum = all.computeIfAbsent(new Key(r.get(0, UUID.class), rule.id()), k -> new Sum());
            sum.base = sum.base.add(base);
            sum.percent = rule.percent();
        }
        int decimals = Company.decimals(companies.get().currencyCode());
        for (var sum : all.values()) {
            // A sale at a loss gives nothing, but takes nothing from the seller either.
            sum.base = sum.base.setScale(decimals, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
            sum.earned = sum.base.multiply(sum.percent).movePointLeft(2).setScale(decimals, RoundingMode.HALF_UP);
        }
        for (var r : db.fetch("""
                SELECT l.order_id, l.rule_id, sum(l.amount), max(l.percent) FROM sales.commission_line l JOIN sales.commission c ON c.id = l.parent_id
                 WHERE c.person_id = ?::uuid AND c.state IN ('APPROVED', 'PAID') AND c.id IS DISTINCT FROM ?::uuid GROUP BY l.order_id, l.rule_id ORDER BY 1, 2""", person, statement)) {
            var sum = all.computeIfAbsent(new Key(r.get(0, UUID.class), r.get(1, UUID.class)), k -> new Sum());
            sum.before = r.get(2, BigDecimal.class);
            if (sum.percent.signum() == 0) sum.percent = r.get(3, BigDecimal.class);
        }
        all.values().removeIf(s -> s.earned.compareTo(s.before) == 0);
        return all;
    }

    void check(Draft d) {
        d.setIfEmpty("number", "Draft");
        d.setIfEmpty("state", "DRAFT");
        if (d.date("untilOn") != null && d.date("untilOn").isAfter(companies.get().today())) d.problem("untilOn", "This day has not come yet.");
        if (d.isNew() && db.fetchOne("SELECT 1 FROM sales.commission WHERE person_id = ?::uuid AND state = 'DRAFT' AND archived_at IS NULL LIMIT 1", d.get("personId")) != null) d.problem("personId", "This person has a draft already. Finish or cancel that one first.");
        if (!d.isNew() && !d.before().is("state", "DRAFT")) {
            // Approved: only how it is paid can still change.
            for (var name : List.of("personId", "untilOn")) if (!java.util.Objects.equals(d.get(name), d.before().get(name))) d.problem(name, "This was approved, so it stays.");
            return;
        }
        if (!d.problems().isEmpty()) return;
        // Whose it is decides who may see it.
        d.set("ownerId", d.get("personId"));
        fill(d);
    }

    private void fill(Draft d) {
        var lines = new ArrayList<Map<String, Object>>();
        var total = BigDecimal.ZERO;
        for (var e : work(d.link("personId"), d.date("untilOn"), d.isNew() ? null : d.before().id()).entrySet()) {
            var s = e.getValue();
            var amount = s.earned.subtract(s.before);
            total = total.add(amount);
            lines.add(new HashMap<>(Map.of("orderId", e.getKey().order(), "ruleId", e.getKey().rule(), "base", s.base, "percent", s.percent, "earned", s.earned, "before", s.before, "amount", amount)));
        }
        d.set("lines", lines);
        d.set("total", total);
    }

    void refresh(Rec r) { records.getObject().change(Sales.COMMISSION, r.id(), r.version(), Map.of("untilOn", companies.get().today())); }

    void approve(Rec given) {
        // Two people must not give the same commission twice, and nothing may have changed since the draft was made.
        db.fetch("SELECT 1 FROM sales.commission WHERE person_id = ?::uuid ORDER BY id FOR UPDATE", given.link("personId"));
        if (given.link("personId").equals(Actor.current().userId()) && db.fetchSingle("SELECT count(*) FROM platform.membership").get(0, Integer.class) > 1) throw Problem.conflict("Someone else has to approve your own commission.");
        var now = BigDecimal.ZERO;
        for (var s : work(given.link("personId"), given.date("untilOn"), given.id()).values()) now = now.add(s.earned.subtract(s.before));
        if (now.compareTo(given.number("total")) != 0) throw Problem.conflict("Something changed since this was worked out. Work it out again first.");
        if (now.signum() <= 0) throw Problem.conflict("There is nothing to pay. What was too much is taken from the next sales.");
        var today = companies.get().today();
        var number = numbers.next("COM", today, null);
        ledger.post(new Ledger.Posting(today, "SALES", "Commission " + number, new Ledger.Source(Sales.COMMISSION, given.id(), number), List.of(Ledger.Line.of(cost(), now), Ledger.Line.of(owed(), now.negate())), List.of()));
        records.getObject().set(Sales.COMMISSION, given.id(), Map.of("state", "APPROVED", "number", number), "approved");
    }

    void pay(Rec r) {
        var bank = r.link("bankId") != null ? r.link("bankId") : ledger.find("BANK").orElse(null);
        if (bank == null) throw Problem.invalidField("bankId", "Choose the cash or bank account.");
        if (!Actor.withModuleRights(() -> records.getObject().get(Accounting.ACCOUNT, bank)).is("kind", "BANK")) throw Problem.invalidField("bankId", "Choose a cash or bank account.");
        var on = r.date("payOn") != null ? r.date("payOn") : companies.get().today();
        ledger.post(new Ledger.Posting(on, "CASH", "Commission " + r.text("number") + ", paid", new Ledger.Source(Sales.COMMISSION, r.id(), r.text("number")), List.of(Ledger.Line.of(owed(), r.number("total")), Ledger.Line.of(bank, r.number("total").negate())), List.of()));
        records.getObject().set(Sales.COMMISSION, r.id(), Map.of("state", "PAID", "payOn", on, "bankId", bank), "paid");
    }

    private UUID cost() { return ledger.accountOrAdd("COMMISSION", "6150", "Sales commission", "EXPENSE"); }
    private UUID owed() { return ledger.accountOrAdd("COMMISSION_OWED", "2230", "Commission owed", "CURRENT_LIABILITY"); }

    /** On the first day of a month, everybody who earned something gets a draft up to the last day of the month before. */
    @Override
    public void run(LocalDate today) {
        if (today.getDayOfMonth() != 1 || db.fetchOne("SELECT 1 FROM sales.commission_rule WHERE archived_at IS NULL LIMIT 1") == null) return;
        var until = today.minusDays(1);
        for (var person : db.fetch("""
                SELECT DISTINCT o.owner_id FROM sales.sales_order o JOIN platform.membership m ON m.user_id = o.owner_id WHERE o.state IN ('CONFIRMED', 'DONE')
                   AND NOT EXISTS (SELECT 1 FROM sales.commission c WHERE c.person_id = o.owner_id AND c.state = 'DRAFT' AND c.archived_at IS NULL) ORDER BY 1 LIMIT 500""").getValues(0, UUID.class)) {
            if (!work(person, until, null).isEmpty()) records.getObject().make(Sales.COMMISSION, Map.of("personId", person, "untilOn", until));
        }
    }

    @Configuration
    static class Types {

        @Bean
        RecordType commissionRule(Commissions commissions) {
            return RecordType.forSetUp(Sales.COMMISSION_RULE, "Commission rule", "Commission rules", "sales.commission_rule", "name",
                    Field.text("name", "Name").asRequired().searchable(), Field.of("percent", "Percent", Kind.DECIMAL).asRequired(),
                    Field.choice("ofWhat", "Of", "SALES", "Sales before tax", "MARGIN", "Margin").startingWith("SALES").asRequired(), Field.choice("earnedWhen", "Earned when", "PAID", "The customer paid", "BILLED", "The invoice is sent").startingWith("PAID").asRequired(),
                    Field.of("startsOn", "For orders from", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("endsOn", "Until", Kind.DATE),
                    Field.link("personId", "Only for this person", Field.MEMBER), Field.link("teamId", "Or for this team", Sales.TEAM), Field.link("itemId", "Only for this item", Catalogue.ITEM), Field.link("categoryId", "Or for this category", Catalogue.CATEGORY))
                    .beforeSave(commissions::checkRule);
        }

        @Bean
        RecordType commission(Commissions commissions) {
            return new RecordType(Sales.COMMISSION, "Commission", "Commissions", "sales.commission", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("personId", "Person", Field.MEMBER).asRequired(),
                    Field.choice("state", "State", "DRAFT", "Draft", "APPROVED", "Approved, to be paid", "PAID", "Paid", "CANCELLED", "Cancelled").asReadOnly(), Field.of("untilOn", "Earned until", Kind.DATE).startingWith("TODAY").asRequired(),
                    Field.of("payOn", "Paid on", Kind.DATE).hiddenInList(), Field.link("bankId", "Paid from", Accounting.ACCOUNT).choosingFrom("kind=BANK").hiddenInList(),
                    Field.lines("lines", "Sales", "sales.commission_line", Field.link("orderId", "Order", Sales.ORDER).asReadOnly(), Field.link("ruleId", "Rule", Sales.COMMISSION_RULE).asReadOnly(), Field.of("base", "Counts for", Kind.MONEY).asReadOnly(),
                            Field.of("percent", "Percent", Kind.DECIMAL).asReadOnly(), Field.of("earned", "Earned in all", Kind.MONEY).asReadOnly(), Field.of("before", "Given before", Kind.MONEY).asReadOnly(), Field.of("amount", "Now", Kind.MONEY).asReadOnly()),
                    Field.of("total", "Total", Kind.MONEY).asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-untilOn").beforeSave(commissions::check).lockedWhen(r -> switch (r.text("state")) { case "DRAFT", "APPROVED" -> Optional.<String>empty(); case "PAID" -> Optional.of("This was paid."); default -> Optional.of("This was cancelled."); })
                    .beforeArchive(r -> { if (!r.text("state").equals("CANCELLED")) throw Problem.conflict("Cancel this first."); })
                    .action(new Action("refresh", "Work it out again", Sales.COMMISSION + ".create", false, r -> r.is("state", "DRAFT"), commissions::refresh))
                    .action(new Action("approve", "Approve", POST, true, r -> r.is("state", "DRAFT"), commissions::approve))
                    .action(new Action("pay", "Mark as paid", POST, true, r -> r.is("state", "APPROVED"), commissions::pay))
                    .action(new Action("cancel", "Cancel", Sales.COMMISSION + ".create", true, r -> r.is("state", "DRAFT"), r -> commissions.records.getObject().set(Sales.COMMISSION, r.id(), Map.of("state", "CANCELLED"), "cancelled")));
        }
    }
}
