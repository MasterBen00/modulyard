package com.modulyard.projects.internal;

import static com.modulyard.platform.reports.Report.*;
import static com.modulyard.projects.Projects.MEASUREMENT;
import static com.modulyard.projects.Projects.PROJECT;
import static com.modulyard.projects.Projects.SITE_DAY;
import static com.modulyard.projects.Projects.SUBCONTRACT;
import static com.modulyard.projects.Projects.WORK_ITEM;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.OrderLinks.ToBill;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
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
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Building work: what was agreed, what was measured on site, and what is paid for it now and held back for later. */
@Configuration
class Construction {

    static final String APPROVE = "projects.measurement.approve";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Numbers numbers;
    private final Company.Current companies;

    Construction(DSLContext db, ObjectProvider<Records> records, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.numbers = numbers;
        this.companies = companies;
    }

    @Bean static NumberSeries measurementNumbers() { return new NumberSeries("MSR", "Measurements"); }
    @Bean static NumberSeries subcontractNumbers() { return new NumberSeries("SUBC", "Subcontracts"); }

    private static void stays(Draft d, String field, String text) {
        if (!d.isNew() && d.get(field) != null && !d.get(field).equals(d.before().get(field))) d.problem(field, text);
    }

    @Bean
    RecordType projectWorkItem() {
        return new RecordType(WORK_ITEM, "Work item", "Work items", "projects.work_item", "name", Field.text("code", "Number, such as 2.3").asRequired().searchable(), Field.text("name", "Work").asRequired().searchable(), Field.link("projectId", "Project", PROJECT).asRequired(),
                Field.text("section", "Part of the work, such as Foundations"), Field.text("unit", "Unit, such as m²").asRequired(), Field.of("quantity", "Agreed quantity", Kind.DECIMAL).asRequired(), Field.of("price", "Price for one unit", Kind.MONEY).sensitive(ProjectsTypes.MONEY),
                Field.of("costPrice", "Expected cost of one unit", Kind.MONEY).hiddenInList().sensitive(ProjectsTypes.MONEY), Field.of("measured", "Measured so far", Kind.DECIMAL).asReadOnly())
                .printed(r -> "Work item", r -> null, "price", "costPrice", "ownerId").sortedBy("code").beforeSave(d -> {
                    for (var f : List.of("quantity", "price", "costPrice")) if (d.number(f) != null && d.number(f).signum() < 0) d.problem(f, "This cannot be below zero.");
                    stays(d, "projectId", "This stays with its project.");
                    if (d.text("code") != null && d.get("projectId") != null && db.fetchOne("SELECT 1 FROM projects.work_item WHERE project_id = ?::uuid AND lower(code) = lower(?) AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("projectId"), d.text("code"), d.isNew() ? null : d.before().id()) != null)
                        d.problem("code", "Another work item of this project has this number.");
                }).beforeArchive(r -> {
                    if (r.number("measured").signum() != 0) throw Problem.conflict("This was measured already, so it stays.");
                });
    }

    // ---- what was measured

    @Bean
    RecordType projectMeasurement() {
        return new RecordType(MEASUREMENT, "Measurement", "Measurements", "projects.measurement", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("projectId", "Project", PROJECT).asRequired(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY").asRequired(),
                Field.choice("state", "State", "DRAFT", "Draft", "APPROVED", "Approved").asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("lines", "What was measured", "projects.measurement_line", Field.link("workItemId", "Work item", WORK_ITEM).asRequired(), Field.text("place", "Where"), Field.of("pieces", "Times", Kind.DECIMAL), Field.of("length", "Length", Kind.DECIMAL), Field.of("width", "Width", Kind.DECIMAL),
                        Field.of("height", "Height", Kind.DECIMAL), Field.of("quantity", "Quantity", Kind.DECIMAL).asReadOnly()))
                .sortedBy("-date").beforeSave(d -> {
                    d.setIfEmpty("state", "DRAFT");
                    if (d.isNew() && d.date("date") != null) d.set("number", numbers.next("MSR", d.date("date")));
                    stays(d, "projectId", "This stays with its project.");
                    var lines = d.lines("lines");
                    if (lines.isEmpty()) d.problem("lines", "Add at least one line.");
                    for (int i = 0; i < lines.size(); i++) {
                        var line = lines.get(i);
                        BigDecimal all = null;
                        for (var f : List.of("pieces", "length", "width", "height")) if (line.get(f) instanceof BigDecimal n) all = all == null ? n : all.multiply(n);
                        if (all == null) d.problem("lines." + i + ".pieces", "Enter how many, or a length, width or height. What you enter is multiplied.");
                        else line.put("quantity", all.setScale(3, RoundingMode.HALF_UP).stripTrailingZeros());
                        if (line.get("workItemId") != null && d.get("projectId") != null && db.fetchOne("SELECT 1 FROM projects.work_item WHERE id = ?::uuid AND project_id = ?::uuid LIMIT 1", line.get("workItemId"), d.link("projectId")) == null) d.problem("lines." + i + ".workItemId", "This belongs to another project.");
                    }
                    if (d.problems().isEmpty()) d.set("lines", lines);
                })
                .lockedWhen(r -> r.is("state", "APPROVED") ? Optional.of("This was approved. Open it again to change it, or measure the difference.") : Optional.empty())
                .action(new Action("approve", "Approve", APPROVE, false, r -> r.is("state", "DRAFT"), r -> decide(r, "APPROVED", "approved")))
                .action(new Action("open", "Open again", APPROVE, true, r -> r.is("state", "APPROVED"), r -> decide(r, "DRAFT", "opened again")));
    }

    private void decide(Rec r, String state, String words) {
        db.fetch("SELECT 1 FROM projects.project WHERE id = ?::uuid FOR UPDATE", r.link("projectId"));
        records.getObject().set(MEASUREMENT, r.id(), Map.of("state", state), words);
        db.execute("""
                UPDATE projects.work_item w SET measured = (SELECT coalesce(sum(l.quantity), 0) FROM projects.measurement_line l JOIN projects.measurement m ON m.id = l.parent_id WHERE l.work_item_id = w.id AND m.state = 'APPROVED' AND m.archived_at IS NULL)
                 WHERE w.project_id = ?::uuid""", r.link("projectId"));
        if (db.fetchOne("SELECT 1 FROM projects.work_item WHERE project_id = ?::uuid AND measured < 0 LIMIT 1", r.link("projectId")) != null) throw Problem.conflict("Then less than nothing would be measured for a work item.");
        if (state.equals("DRAFT")) for (var w : billed(r.link("projectId"))) if (w.waiting().add(w.billed()).compareTo(w.measured()) > 0) throw Problem.conflict(w.code() + " " + w.name() + " is on an invoice already with more than what would be left. Measure the difference instead.");
    }

    // ---- the diary

    @Bean
    RecordType projectSiteDay() {
        return new RecordType(SITE_DAY, "Site day", "Site diary", "projects.site_day", "name", Field.text("name", "Day").asReadOnly().searchable(), Field.link("projectId", "Project", PROJECT).asRequired(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY").asRequired(),
                Field.choice("weather", "Weather", "DRY", "Dry", "RAIN", "Rain", "STORM", "Storm", "SNOW", "Snow", "HOT", "Very hot", "COLD", "Very cold"), Field.of("temperature", "Temperature in °C", Kind.DECIMAL).hiddenInList(),
                Field.lines("crews", "Who was there", "projects.site_crew", Field.text("name", "Crew or trade").asRequired(), Field.link("contactId", "Company", Contacts.CONTACT), Field.of("people", "People", Kind.DECIMAL).asRequired(), Field.of("hours", "Hours each", Kind.DECIMAL).asRequired()),
                Field.of("people", "People on site", Kind.DECIMAL).asReadOnly(), Field.of("hours", "Hours on site", Kind.DECIMAL).asReadOnly(), Field.of("work", "Work done", Kind.LONG_TEXT).hiddenInList().searchable(), Field.of("deliveries", "Deliveries and machines", Kind.LONG_TEXT).hiddenInList(),
                Field.of("visitors", "Visitors and what they said", Kind.LONG_TEXT).hiddenInList(), Field.of("safety", "Accidents and safety", Kind.LONG_TEXT).hiddenInList(), Field.of("stopped", "What stopped the work", Kind.LONG_TEXT).hiddenInList(), Field.of("lostHours", "Hours lost", Kind.DECIMAL),
                Field.choice("state", "State", "OPEN", "Open", "SIGNED", "Signed off").asReadOnly(), Field.link("signedBy", "Signed off by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("signedAt", "Signed off at", Kind.MOMENT).asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(d -> {
                    d.setIfEmpty("state", "OPEN");
                    if (d.date("date") == null) return;
                    if (d.date("date").isAfter(companies.get().today())) d.problem("date", "This day is still to come.");
                    if (d.get("projectId") != null && db.fetchOne("SELECT 1 FROM projects.site_day WHERE project_id = ?::uuid AND date = ?::date AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("projectId"), d.date("date"), d.isNew() ? null : d.before().id()) != null)
                        d.problem("date", "This day is in the diary already. Open it and add to it.");
                    BigDecimal people = BigDecimal.ZERO, hours = BigDecimal.ZERO;
                    for (var c : d.lines("crews")) if (c.get("people") instanceof BigDecimal p && c.get("hours") instanceof BigDecimal h) {
                        people = people.add(p);
                        hours = hours.add(p.multiply(h));
                    }
                    d.set("people", people);
                    d.set("hours", hours.stripTrailingZeros());
                    d.set("name", companies.get().date(d.date("date")));
                })
                .lockedWhen(r -> r.is("state", "SIGNED") ? Optional.of("This day was signed off, so nobody can change it any more.") : Optional.empty())
                .action(new Action("sign", "Sign off", SITE_DAY + ".edit", true, r -> r.is("state", "OPEN"), r -> records.getObject().set(SITE_DAY, r.id(), Map.of("state", "SIGNED", "signedBy", Actor.current().userId(), "signedAt", OffsetDateTime.now(ZoneOffset.UTC)), "signed off")));
    }

    // ---- subcontractors

    @Bean
    RecordType projectSubcontract() {
        return new RecordType(SUBCONTRACT, "Subcontract", "Subcontracts", "projects.subcontract", "name", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "Work").asRequired().searchable(), Field.link("projectId", "Project", PROJECT).asRequired(),
                Field.link("contactId", "Subcontractor", Contacts.CONTACT).choosingFrom("supplier=true").asRequired(), Field.of("startsOn", "Starts on", Kind.DATE).hiddenInList(), Field.of("endsOn", "Ends on", Kind.DATE), Field.of("total", "Agreed, before tax", Kind.MONEY).asReadOnly(),
                Field.of("holdPercent", "Held back from each bill, in %", Kind.DECIMAL).startingWith("0").hiddenInList(), Field.of("holdUntil", "Held back until", Kind.DATE).hiddenInList(), Field.link("accountId", "Cost account", Accounting.ACCOUNT).hiddenInList(), Field.of("terms", "What was agreed", Kind.LONG_TEXT).hiddenInList(),
                Field.choice("state", "State", "OPEN", "Open", "DONE", "Closed").asReadOnly(),
                Field.lines("lines", "Work", "projects.subcontract_line", Field.link("workItemId", "Work item", WORK_ITEM), Field.text("name", "What").asRequired(), Field.text("unit", "Unit"), Field.of("quantity", "Agreed", Kind.DECIMAL).asRequired(), Field.of("price", "Price", Kind.MONEY).asRequired(),
                        Field.of("done", "Done so far", Kind.DECIMAL).startingWith("0")))
                .beforeSave(this::subcontract)
                .lockedWhen(r -> r.is("state", "DONE") ? Optional.of("This is closed. Open it again to change it.") : Optional.empty())
                .action(new Action("close", "Close", SUBCONTRACT + ".edit", false, r -> r.is("state", "OPEN"), r -> records.getObject().set(SUBCONTRACT, r.id(), Map.of("state", "DONE"), "closed")))
                .action(new Action("open", "Open again", SUBCONTRACT + ".edit", false, r -> r.is("state", "DONE"), r -> records.getObject().set(SUBCONTRACT, r.id(), Map.of("state", "OPEN"), "opened again")));
    }

    private void subcontract(Draft d) {
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("holdPercent", BigDecimal.ZERO);
        if (d.isNew()) d.set("number", numbers.next("SUBC", companies.get().today()));
        if (d.number("holdPercent").signum() < 0 || d.number("holdPercent").compareTo(BigDecimal.valueOf(50)) > 0) d.problem("holdPercent", "Use between 0 and 50.");
        if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the start.");
        var linked = d.isNew() ? List.<UUID>of() : db.fetch("SELECT DISTINCT order_line_id FROM accounting.order_link WHERE order_id = ?::uuid AND state <> 'CANCELLED'", d.before().id()).getValues(0, UUID.class);
        if (!linked.isEmpty()) for (var f : List.of("projectId", "contactId")) stays(d, f, "There are bills for this subcontract, so this stays.");
        var lines = d.lines("lines");
        if (lines.isEmpty()) d.problem("lines", "Add at least one line.");
        var total = BigDecimal.ZERO;
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line.get("done") == null) line.put("done", BigDecimal.ZERO);
            for (var f : List.of("quantity", "price", "done")) if (line.get(f) instanceof BigDecimal n && (n.signum() < 0 || f.equals("quantity") && n.signum() == 0)) d.problem("lines." + i + "." + f, "This is too low.");
            if (line.get("quantity") instanceof BigDecimal q && line.get("price") instanceof BigDecimal p) total = total.add(q.multiply(p));
            if (line.get("workItemId") != null && d.get("projectId") != null && db.fetchOne("SELECT 1 FROM projects.work_item WHERE id = ?::uuid AND project_id = ?::uuid LIMIT 1", line.get("workItemId"), d.link("projectId")) == null) d.problem("lines." + i + ".workItemId", "This belongs to another project.");
        }
        if (d.problems().isEmpty()) d.set("lines", lines);
        d.set("total", total.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP));
        for (var id : linked) if (!id.equals(d.before().id()) && lines.stream().noneMatch(l -> id.equals(l.get("id")))) d.problem("lines", "A line with a bill cannot be taken out.");
    }

    // ---- money

    record Work(UUID id, String code, String name, String section, String unit, BigDecimal quantity, BigDecimal price, BigDecimal costPrice, BigDecimal measured, BigDecimal billed, BigDecimal waiting) {}
    /** @param held taken off bills or invoices that are posted, less what was released; @param waiting the same in drafts */
    record Held(BigDecimal held, BigDecimal waiting) {
        BigDecimal all() { return held.add(waiting); }
    }

    /** @param waiting on draft invoices */
    List<Work> billed(UUID project) {
        return db.resultQuery("""
                SELECT w.id, w.code, w.name, w.section, w.unit, w.quantity, w.price, w.cost_price, w.measured, coalesce(k.billed, 0), coalesce(k.waiting, 0)
                  FROM projects.work_item w LEFT JOIN LATERAL (
                       SELECT sum(l.quantity * CASE WHEN k.way = 'CREDITED' THEN -1 ELSE 1 END) FILTER (WHERE i.state <> 'DRAFT') billed, sum(l.quantity) FILTER (WHERE i.state = 'DRAFT' AND k.way = 'BILLED') waiting
                         FROM accounting.order_link k JOIN accounting.invoice_line l ON l.id = k.document_line_id JOIN accounting.invoice i ON i.id = l.parent_id AND i.archived_at IS NULL
                        WHERE k.order_id = w.project_id AND k.order_line_id = w.id AND k.state <> 'CANCELLED') k ON true
                 WHERE w.project_id = ?::uuid AND w.archived_at IS NULL ORDER BY w.section NULLS FIRST, string_to_array(btrim(regexp_replace(w.code, '[^0-9]+', '.', 'g'), '.'), '.')::numeric[], w.code""", project)
                .fetch(r -> new Work(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class),
                        r.get(9, BigDecimal.class).stripTrailingZeros(), r.get(10, BigDecimal.class).stripTrailingZeros()));
    }

    /** The lines for held money are linked to the order itself, not to one of its lines. */
    private Held held(UUID order, boolean ofSubcontractor) {
        var kind = ofSubcontractor ? "bill" : "invoice";
        return db.fetchSingle("SELECT coalesce(sum(x.amount) FILTER (WHERE x.state <> 'DRAFT'), 0), coalesce(sum(x.amount) FILTER (WHERE x.state = 'DRAFT'), 0) FROM (SELECT i.state, l.amount * CASE WHEN k.way = 'CREDITED' THEN 1 ELSE -1 END AS amount FROM accounting.order_link k JOIN accounting." + kind
                + "_line l ON l.id = k.document_line_id JOIN accounting." + kind + " i ON i.id = l.parent_id AND i.archived_at IS NULL WHERE k.order_id = ?::uuid AND k.order_line_id = k.order_id AND k.state <> 'CANCELLED') x", order)
                .map(r -> new Held(r.get(0, BigDecimal.class), r.get(1, BigDecimal.class)));
    }

    record Accounts(UUID clientHeldAccountId, String clientHeldAccount, UUID heldAccountId, String heldAccount) {}

    private Accounts accounts() {
        var r = db.fetchOne("SELECT s.client_held_account_id, a.name, s.held_account_id, b.name FROM projects.settings s LEFT JOIN accounting.account a ON a.id = s.client_held_account_id LEFT JOIN accounting.account b ON b.id = s.held_account_id");
        return r == null ? new Accounts(null, null, null, null) : new Accounts(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class));
    }

    private UUID heldAccount(boolean ofSubcontractor) {
        var id = ofSubcontractor ? accounts().heldAccountId() : accounts().clientHeldAccountId();
        if (id == null) throw Problem.conflict("Choose the account for " + (ofSubcontractor ? "money you hold back from subcontractors" : "money your clients hold back") + " in the project settings first.");
        return id;
    }

    /** A line without tax and cost centre: it moves money between what is due now and what is due later. */
    private ToBill heldLine(UUID order, boolean ofSubcontractor, String text, BigDecimal amount) {
        return new ToBill(order, Map.of("description", text, "quantity", BigDecimal.ONE, "price", amount, "accountId", heldAccount(ofSubcontractor)));
    }

    private BigDecimal round(BigDecimal n) { return n.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    private UUID bill(String type, Rec order, String document, List<ToBill> lines, BigDecimal value, BigDecimal percent, OrderLinks links) {
        if (lines.isEmpty()) throw Problem.conflict("There is nothing new to bill.");
        if (percent != null && percent.signum() > 0) {
            var keep = round(value.multiply(percent).divide(HUNDRED, 6, RoundingMode.HALF_UP));
            if (keep.signum() != 0) lines.add(heldLine(order.id(), type.equals(SUBCONTRACT), percent.stripTrailingZeros().toPlainString() + "% held back", keep.negate()));
        }
        return links.bill(type, order.id(), document, Map.of("contactId", order.get("contactId")), lines);
    }

    private UUID release(String type, Rec order, String document, BigDecimal amount, OrderLinks links) {
        var left = held(order.id(), type.equals(SUBCONTRACT));
        var most = left.held().add(left.waiting().min(BigDecimal.ZERO));
        if (most.signum() <= 0) throw Problem.conflict("No money is held back at the moment.");
        var now = amount == null ? most : round(amount);
        if (now.signum() <= 0) throw Problem.invalidField("amount", "This must be more than zero.");
        if (now.compareTo(most) > 0) throw Problem.invalidField("amount", "Only " + companies.get().money(most) + " is held back.");
        return links.bill(type, order.id(), document, Map.of("contactId", order.get("contactId")), List.of(heldLine(order.id(), type.equals(SUBCONTRACT), "Money held back, " + order.text("name"), now)));
    }

    // ---- reports

    @Bean
    Report projectHeldBack() {
        return new Report("projects.held_back", "Money held back", "What clients hold back from your invoices, and what you hold back from subcontractors. Only posted invoices and bills count.", ProjectsTypes.MONEY, List.of(), a -> {
            var sheet = sheet(text("Project or subcontract"), text("Client or subcontractor"), text("Who holds it"), money("Held back"), date("Until"));
            BigDecimal clients = BigDecimal.ZERO, subs = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT p.id, p.name, c.name, p.hold_until, false FROM projects.project p JOIN contacts.contact c ON c.id = p.contact_id WHERE EXISTS (SELECT 1 FROM accounting.order_link k WHERE k.order_id = p.id AND k.order_line_id = p.id)
                    UNION ALL SELECT s.id, s.name, c.name, s.hold_until, true FROM projects.subcontract s JOIN contacts.contact c ON c.id = s.contact_id WHERE EXISTS (SELECT 1 FROM accounting.order_link k WHERE k.order_id = s.id AND k.order_line_id = s.id)
                    ORDER BY 5, 4 NULLS LAST, 2""")) {
                boolean sub = r.get(4, Boolean.class);
                var held = held(r.get(0, UUID.class), sub).held();
                if (held.signum() == 0) continue;
                if (sub) subs = subs.add(held); else clients = clients.add(held);
                sheet.row(0, "/r/" + (sub ? SUBCONTRACT : PROJECT) + "/" + r.get(0), r.get(1), r.get(2), sub ? "We do" : "The client", held, r.get(3));
            }
            sheet.note("Clients hold back " + companies.get().money(clients) + ". We hold back " + companies.get().money(subs) + " from subcontractors.");
            return sheet.done();
        });
    }

    @Bean
    Report projectSiteDays() {
        return new Report("projects.site_days", "People on site and lost hours", "From the site diary, for each project and month.", SITE_DAY + ".view", List.of(Field.link("project", "Project", PROJECT)), a -> {
            var sheet = sheet(text("Project"), text("Month"), number("Days"), number("Hours on site"), number("Hours lost"), number("Days with rain, storm or snow"));
            for (var r : db.fetch("""
                    SELECT p.id, p.name, to_char(d.date, 'YYYY-MM'), count(*), sum(d.hours), coalesce(sum(d.lost_hours), 0), count(*) FILTER (WHERE d.weather IN ('RAIN', 'STORM', 'SNOW')) FROM projects.site_day d JOIN projects.project p ON p.id = d.project_id
                     WHERE d.archived_at IS NULL AND (?::uuid IS NULL OR d.project_id = ?::uuid) GROUP BY 1, 2, 3 ORDER BY 2, 3 DESC""", a.link("project"), a.link("project")))
                sheet.row(0, "/r/" + PROJECT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
            return sheet.done();
        });
    }

    // ---- for the screens

    @RestController
    @RequestMapping("/api/projects")
    static class Web {

        record WorkView(String project, UUID contactId, List<Work> items, BigDecimal holdPercent, LocalDate holdUntil, Held held, boolean seesMoney, boolean bills) {}
        record SubcontractView(BigDecimal done, BigDecimal billed, BigDecimal waiting, BigDecimal toBill, Held held) {}
        record Release(BigDecimal amount) {}
        record Made(UUID id) {}

        private final Construction site;
        private final DSLContext db;
        private final Records records;
        private final OrderLinks links;
        private final History history;

        Web(Construction site, DSLContext db, Records records, OrderLinks links, History history) {
            this.site = site;
            this.db = db;
            this.records = records;
            this.links = links;
            this.history = history;
        }

        @GetMapping("/{id}/work")
        @Transactional(readOnly = true)
        public WorkView work(@PathVariable UUID id) {
            var project = records.get(PROJECT, id);
            Actor.current().require(WORK_ITEM + ".view");
            boolean money = Actor.current().can(ProjectsTypes.MONEY);
            var items = site.billed(id).stream().map(w -> money ? w : new Work(w.id(), w.code(), w.name(), w.section(), w.unit(), w.quantity(), null, null, w.measured(), w.billed(), w.waiting())).toList();
            return new WorkView(project.text("name"), project.link("contactId"), items, project.number("holdPercent"), project.date("holdUntil"), money ? site.held(id, false) : null, money, Actor.current().can(ProjectsTypes.BILL) && project.is("billing", "MEASURED") && !project.archived());
        }

        private Rec project(UUID id) {
            Actor.current().require(ProjectsTypes.BILL);
            records.get(PROJECT, id);
            var project = Actor.withModuleRights(() -> records.lock(PROJECT, id));
            if (project.archived()) throw Problem.conflict("Restore this project first.");
            if (project.get("contactId") == null) throw Problem.conflict("Choose the client of this project first.");
            return project;
        }

        /** An invoice for all that was measured and approved since the last one. */
        @PostMapping("/{id}/bill-measured")
        @Transactional
        public Made bill(@PathVariable UUID id) {
            var project = project(id);
            if (!project.is("billing", "MEASURED")) throw Problem.conflict("This project is billed in another way. Choose \"By measured work\" on the project first.");
            var lines = new ArrayList<ToBill>();
            var value = BigDecimal.ZERO;
            for (var w : site.billed(id)) {
                var left = w.measured().subtract(w.billed()).subtract(w.waiting());
                if (left.signum() <= 0) continue;
                if (w.price() == null) throw Problem.conflict("Enter a price for " + w.code() + " " + w.name() + " first.");
                var values = new HashMap<String, Object>(Map.of("description", w.code() + " " + w.name() + " (" + w.unit() + ")", "quantity", left, "price", w.price()));
                values.put("costCentreId", project.get("costCentreId"));
                values.put("itemId", null);
                lines.add(new ToBill(w.id(), values));
                value = value.add(site.round(left.multiply(w.price())));
            }
            return new Made(site.bill(PROJECT, project, Accounting.INVOICE, lines, value, project.number("holdPercent"), links));
        }

        @PostMapping("/{id}/release-held")
        @Transactional
        public Made release(@PathVariable UUID id, @RequestBody Release body) { return new Made(site.release(PROJECT, project(id), Accounting.INVOICE, body.amount(), links)); }

        private Rec subcontract(UUID id) {
            Actor.current().require(ProjectsTypes.BILL);
            records.get(SUBCONTRACT, id);
            var order = Actor.withModuleRights(() -> records.lock(SUBCONTRACT, id));
            if (order.archived()) throw Problem.conflict("Restore this subcontract first.");
            return order;
        }

        private Map<UUID, OrderLinks.Sum> sums(Rec order) { return links.sums(order.id(), order.lines("lines").stream().map(l -> Map.<String, Object>of("id", l.get("id"))).toList()); }

        @GetMapping("/subcontracts/{id}")
        @Transactional(readOnly = true)
        public SubcontractView subcontractView(@PathVariable UUID id) {
            var order = records.get(SUBCONTRACT, id);
            var sums = sums(order);
            BigDecimal done = BigDecimal.ZERO, billed = BigDecimal.ZERO, waiting = BigDecimal.ZERO, left = BigDecimal.ZERO;
            for (var l : order.lines("lines")) {
                var s = sums.get((UUID) l.get("id"));
                var price = (BigDecimal) l.get("price");
                var n = (BigDecimal) l.get("done");
                done = done.add(n.multiply(price));
                billed = billed.add(s.netBilled().multiply(price));
                waiting = waiting.add(s.billing().multiply(price));
                left = left.add(n.subtract(s.netBilled()).subtract(s.billing()).max(BigDecimal.ZERO).multiply(price));
            }
            return new SubcontractView(site.round(done), site.round(billed), site.round(waiting), site.round(left), site.held(id, true));
        }

        /** A draft bill for what was done since the last one, less what is held back. */
        @PostMapping("/subcontracts/{id}/bill")
        @Transactional
        public Made billSubcontract(@PathVariable UUID id) {
            var order = subcontract(id);
            var sums = sums(order);
            var centre = Actor.withModuleRights(() -> records.get(PROJECT, order.link("projectId"))).get("costCentreId");
            var lines = new ArrayList<ToBill>();
            var value = BigDecimal.ZERO;
            for (var l : order.lines("lines")) {
                var s = sums.get((UUID) l.get("id"));
                var left = ((BigDecimal) l.get("done")).subtract(s.netBilled()).subtract(s.billing());
                if (left.signum() <= 0) continue;
                var price = (BigDecimal) l.get("price");
                var values = new HashMap<String, Object>(Map.of("description", l.get("name") + (l.get("unit") == null ? "" : " (" + l.get("unit") + ")"), "quantity", left, "price", price));
                values.put("costCentreId", centre);
                values.put("accountId", order.get("accountId"));
                lines.add(new ToBill((UUID) l.get("id"), values));
                value = value.add(site.round(left.multiply(price)));
            }
            return new Made(site.bill(SUBCONTRACT, order, Accounting.BILL, lines, value, order.number("holdPercent"), links));
        }

        @PostMapping("/subcontracts/{id}/release-held")
        @Transactional
        public Made releaseSubcontract(@PathVariable UUID id, @RequestBody Release body) { return new Made(site.release(SUBCONTRACT, subcontract(id), Accounting.BILL, body.amount(), links)); }

        @GetMapping("/held-accounts")
        @Transactional(readOnly = true)
        public Accounts accounts() {
            Actor.current().require(ProjectsTypes.SETTINGS);
            return site.accounts();
        }

        @PutMapping("/held-accounts")
        @Transactional
        public void accounts(@RequestBody Accounts next) {
            Actor.current().require(ProjectsTypes.SETTINGS);
            check("clientHeldAccountId", next.clientHeldAccountId(), true);
            check("heldAccountId", next.heldAccountId(), false);
            db.execute("INSERT INTO projects.settings (company_id, client_held_account_id, held_account_id) VALUES (?::uuid, ?::uuid, ?::uuid) ON CONFLICT (company_id) DO UPDATE SET client_held_account_id = excluded.client_held_account_id, held_account_id = excluded.held_account_id",
                    Actor.current().requireCompany(), next.clientHeldAccountId(), next.heldAccountId());
            history.add("company", Actor.current().companyId(), "changed the accounts for money held back");
        }

        private void check(String field, UUID id, boolean owedToUs) {
            if (id == null) return;
            var found = db.fetchOne("SELECT kind FROM accounting.account WHERE id = ?::uuid AND archived_at IS NULL", id);
            if (found == null || !(owedToUs ? List.of("CURRENT_ASSET") : List.of("CURRENT_LIABILITY", "LONG_LIABILITY")).contains(found.get(0, String.class))) throw Problem.invalidField(field, owedToUs ? "Choose an account of the kind Current asset." : "Choose an account of the kind Current or Long-term liability.");
        }
    }
}
