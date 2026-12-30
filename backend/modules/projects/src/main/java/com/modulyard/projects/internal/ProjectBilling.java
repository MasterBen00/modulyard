package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.DocumentCheck;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.OrderLinks.ToBill;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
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
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Turns approved hours, fixed prices and finished milestones into draft invoices, each of them once. */
@Component
class ProjectBilling implements DocumentCheck {

    /** What is on an invoice now. An archived draft, or a line somebody took out, sets its hours free again. */
    static final String LIVE = "projects.charge c JOIN accounting.invoice i ON i.id = c.invoice_id AND i.archived_at IS NULL JOIN accounting.invoice_line l ON l.id = c.invoice_line_id AND c.active";
    private static final String HOURS = "t.state = 'APPROVED' AND t.archived_at IS NULL AND NOT t.not_billable AND t.hours > 0 AND NOT EXISTS (SELECT 1 FROM " + LIVE + " WHERE c.time_id = t.id)";
    private static final String TO_BILL_MILESTONES = "m.milestone AND m.amount IS NOT NULL AND m.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM " + LIVE + " WHERE c.task_id = m.id)";

    record Part(String title, BigDecimal hours, BigDecimal rate, BigDecimal amount) {}
    record Milestone(UUID id, String name, BigDecimal amount, boolean done, LocalDate dueOn) {}
    /** Something bought or spent for the project. @param cost what it cost us; @param price what the client pays */
    record Cost(UUID id, LocalDate date, String title, String from, BigDecimal cost, BigDecimal price) {}
    /** @param costs that the client did not pay yet, for whoever may see costs
     * @param noRate approved hours without a price, which cannot be billed; @param left of the fixed price; @param amount ready now */
    record Ready(String billing, boolean hasClient, List<Part> hours, BigDecimal noRate, BigDecimal price, BigDecimal billed, BigDecimal left, List<Milestone> milestones, BigDecimal amount, List<Cost> costs) {}
    /** @param by PERSON, TASK or ENTRY: what each line of the invoice shows; @param amount part of a fixed price, or null for all that is left; @param costs that go on the invoice too; @param onlyCosts leaves the work out */
    record Ask(LocalDate until, String by, BigDecimal amount, List<UUID> milestones, List<UUID> costs, boolean onlyCosts) {}

    private final DSLContext db;
    private final Records records;
    private final OrderLinks links;
    private final Company.Current companies;

    ProjectBilling(DSLContext db, Records records, OrderLinks links, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.links = links;
        this.companies = companies;
    }

    static Optional<String> invoiceOfHour(DSLContext db, UUID time) { return invoice(db, "time_id", time); }
    static Optional<String> invoiceOfMilestone(DSLContext db, UUID task) { return invoice(db, "task_id", task); }

    private static Optional<String> invoice(DSLContext db, String column, UUID id) {
        return db.fetchOptional("SELECT CASE WHEN i.state = 'DRAFT' THEN 'a draft invoice' ELSE 'invoice ' || i.number END FROM " + LIVE + " WHERE c." + column + " = ?::uuid LIMIT 1", id).map(r -> r.get(0, String.class));
    }

    /** From here on an archived draft can no longer be posted with these hours, even when somebody restores it. The project must be locked. */
    static void release(DSLContext db, UUID project) {
        db.execute("UPDATE projects.charge a SET active = false WHERE a.project_id = ?::uuid AND a.active AND NOT EXISTS (SELECT 1 FROM " + LIVE + " WHERE c.id = a.id)", project);
    }

    private record Hour(UUID id, BigDecimal hours, BigDecimal rate, String title) {}

    private List<Hour> hours(UUID project, LocalDate until, String by) {
        var company = companies.get();
        return db.resultQuery("SELECT t.id, t.hours, t.rate, u.name, k.name, t.date, t.note FROM projects.time_entry t JOIN platform.app_user u ON u.id = t.user_id LEFT JOIN projects.task k ON k.id = t.task_id WHERE t.project_id = ?::uuid AND t.rate IS NOT NULL AND t.date <= coalesce(?::date, 'infinity') AND "
                + HOURS + " ORDER BY " + switch (by) { case "TASK" -> "k.name NULLS LAST, k.id"; case "ENTRY" -> "t.date, u.name"; default -> "u.name, u.id"; } + ", t.date, t.id", project, until).fetch(r -> {
            var task = r.get(4, String.class);
            var note = r.get(6, String.class);
            return new Hour(r.get(0, UUID.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), switch (by) {
                case "TASK" -> task == null ? "Other work" : task;
                case "ENTRY" -> company.date(r.get(5, LocalDate.class)) + ", " + r.get(3, String.class) + (note != null ? ": " + note : task != null ? ": " + task : "");
                default -> r.get(3, String.class);
            });
        });
    }

    private record Group(String title, BigDecimal rate, UUID only) {}

    /** Hours with the same title and rate share a line. */
    private static Map<Group, List<Hour>> grouped(List<Hour> hours, String by) {
        var groups = new LinkedHashMap<Group, List<Hour>>();
        for (var h : hours) groups.computeIfAbsent(new Group(h.title(), h.rate().stripTrailingZeros(), by.equals("ENTRY") ? h.id() : null), k -> new ArrayList<>()).add(h);
        return groups;
    }

    private static BigDecimal sum(List<Hour> hours) { return hours.stream().map(Hour::hours).reduce(BigDecimal.ZERO, BigDecimal::add); }

    Ready ready(UUID id, LocalDate until) {
        var project = Actor.withModuleRights(() -> records.get(PROJECT, id));
        int decimals = Company.decimals(companies.get().currencyCode());
        var billing = project.text("billing");
        var parts = new ArrayList<Part>();
        BigDecimal noRate = BigDecimal.ZERO, billed = BigDecimal.ZERO, left = null, amount = BigDecimal.ZERO;
        List<Milestone> milestones = List.of();
        switch (billing) {
            case "TIME" -> {
                grouped(hours(id, until, "PERSON"), "PERSON").forEach((group, hours) -> parts.add(new Part(group.title(), sum(hours), group.rate(), sum(hours).multiply(group.rate()).setScale(decimals, RoundingMode.HALF_UP))));
                noRate = db.fetchSingle("SELECT coalesce(sum(t.hours), 0) FROM projects.time_entry t WHERE t.project_id = ?::uuid AND t.rate IS NULL AND " + HOURS, id).get(0, BigDecimal.class);
                amount = parts.stream().map(Part::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            }
            case "FIXED" -> {
                billed = fixedBilled(id);
                left = project.number("price") == null ? null : project.number("price").subtract(billed).max(BigDecimal.ZERO);
                amount = left == null ? BigDecimal.ZERO : left;
            }
            case "MILESTONE" -> {
                milestones = db.resultQuery("SELECT m.id, m.name, m.amount, m.state = 'DONE', m.due_on FROM projects.task m WHERE m.project_id = ?::uuid AND " + TO_BILL_MILESTONES + " ORDER BY m.due_on NULLS LAST, m.id", id)
                        .fetch(r -> new Milestone(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, Boolean.class), r.get(4, LocalDate.class)));
                amount = milestones.stream().filter(Milestone::done).map(Milestone::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            }
            default -> {}
        }
        return new Ready(billing, project.get("contactId") != null, parts, noRate, project.number("price"), billed, left, milestones, amount, project.get("contactId") != null && Actor.current().can(ProjectsTypes.MONEY) ? costs(project) : List.of());
    }

    /** From bills, cash entries and expense claims with the project's label. What we sold from stock is on its own invoice, and wages are billed as hours. */
    private List<Cost> costs(Rec project) {
        int decimals = Company.decimals(companies.get().currencyCode());
        var factor = project.number("costMarkup") == null ? BigDecimal.ONE : BigDecimal.ONE.add(project.number("costMarkup").movePointLeft(2));
        return db.resultQuery("""
                SELECT spent.id, e.date, coalesce(spent.description, e.description, a.name), coalesce(e.source_number, e.number), coalesce(spent.debit, 0) - coalesce(spent.credit, 0)
                  FROM accounting.entry_line spent JOIN accounting.entry e ON e.id = spent.parent_id AND e.state = 'POSTED' AND e.journal IN ('PURCHASES', 'CASH', 'GENERAL') AND e.reverses_id IS NULL
                  JOIN accounting.account a ON a.id = spent.account_id AND a.kind IN ('COST_OF_SALES', 'EXPENSE')
                 WHERE spent.cost_centre_id = ?::uuid AND NOT EXISTS (SELECT 1 FROM accounting.entry r WHERE r.reverses_id = e.id)
                   AND NOT EXISTS (SELECT 1 FROM """ + " " + LIVE + " WHERE c.entry_line_id = spent.id) ORDER BY e.date, spent.id LIMIT 500", project.link("costCentreId"))
                .fetch(r -> new Cost(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(4, BigDecimal.class).multiply(factor).setScale(decimals, RoundingMode.HALF_UP)));
    }

    private List<Line> costLines(Rec project, List<UUID> chosen) {
        Actor.current().require(ProjectsTypes.MONEY);
        var open = costs(project).stream().filter(c -> chosen.contains(c.id())).toList();
        if (open.size() != chosen.size()) throw Problem.conflict("One of these costs is on an invoice already, or was taken back.");
        return open.stream().map(c -> new Line(UUID.randomUUID(), c.title(), BigDecimal.ONE, c.price(), List.of(), null, c.id())).toList();
    }

    /** Before tax, as it stands on the invoices, less what was credited. */
    BigDecimal fixedBilled(UUID project) {
        return db.fetchSingle("SELECT coalesce(sum(l.amount - CASE WHEN i.tax_included THEN l.tax ELSE 0 END - coalesce((SELECT sum(k.value) FROM accounting.order_link k WHERE k.order_id = c.project_id AND k.order_line_id = c.part_id AND k.way = 'CREDITED' AND k.state = 'DONE'), 0)), 0) FROM "
                + LIVE + " WHERE c.project_id = ?::uuid AND c.time_id IS NULL AND c.task_id IS NULL AND c.entry_line_id IS NULL", project).get(0, BigDecimal.class);
    }

    private record Line(UUID part, String title, BigDecimal quantity, BigDecimal price, List<UUID> hours, UUID milestone, UUID cost) {
        Line(UUID part, String title, BigDecimal quantity, BigDecimal price, List<UUID> hours, UUID milestone) { this(part, title, quantity, price, hours, milestone, null); }
    }

    /** Makes one draft invoice. Two people doing this at once wait for each other, and the second finds nothing left. */
    UUID bill(UUID id, Ask ask) {
        Actor.current().require(ProjectsTypes.BILL);
        records.get(PROJECT, id);
        var chosen = ask.milestones() == null ? List.<UUID>of() : ask.milestones().stream().distinct().sorted().toList();
        // A task being changed is locked before its project, so the same order here cannot end in a deadlock.
        for (var milestone : chosen) Actor.withModuleRights(() -> records.lock(TASK, milestone));
        var project = Actor.withModuleRights(() -> records.lock(PROJECT, id));
        if (project.archived()) throw Problem.conflict("Restore this project first.");
        if (project.get("contactId") == null) throw Problem.invalidField("contactId", "Choose the client of this project first.");
        release(db, id);
        var lines = new ArrayList<Line>(ask.onlyCosts() ? List.of() : switch (project.text("billing")) {
            case "TIME" -> hourLines(id, ask);
            case "FIXED" -> List.of(fixedLine(project, ask));
            case "MILESTONE" -> milestoneLines(id, chosen);
            case "MEASURED" -> throw Problem.invalid("Make the invoice of this project under Work and quantities.");
            case "PREPAID" -> throw Problem.invalid("This project has prepaid hours. Bill those instead.");
            default -> throw Problem.invalid("This project is not billed. Choose another way of billing first.");
        });
        if (ask.costs() != null && !ask.costs().isEmpty()) lines.addAll(costLines(project, ask.costs().stream().distinct().toList()));
        if (lines.isEmpty()) throw Problem.conflict("There is nothing left to bill. Someone else may have just done it.");
        if (lines.size() > 500) throw Problem.invalid("That makes more than 500 lines. Add them up by person or task, or choose an earlier day.");
        var invoice = links.bill(PROJECT, id, Accounting.INVOICE, Map.of("contactId", project.get("contactId")), lines.stream().map(l -> {
            var values = new HashMap<String, Object>(Map.of("description", project.text("name") + ": " + l.title(), "quantity", l.quantity(), "price", l.price(), "costCentreId", project.get("costCentreId")));
            if (l.cost() == null) values.put("itemId", project.get("itemId"));
            return new ToBill(l.part(), values);
        }).toList());
        var made = Actor.withModuleRights(() -> records.get(Accounting.INVOICE, invoice)).lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var place = (UUID) made.get(i).get("id");
            if (line.hours().isEmpty()) charge(id, line, null, invoice, place);
            for (var hour : line.hours()) charge(id, line, hour, invoice, place);
        }
        return invoice;
    }

    private void charge(UUID project, Line line, UUID hour, UUID invoice, UUID invoiceLine) {
        db.execute("INSERT INTO projects.charge (company_id, project_id, part_id, time_id, task_id, entry_line_id, invoice_id, invoice_line_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid)",
                Actor.current().requireCompany(), project, line.part(), hour, line.milestone(), line.cost(), invoice, invoiceLine);
    }

    private List<Line> hourLines(UUID project, Ask ask) {
        var by = ask.by() == null ? "PERSON" : ask.by();
        if (!List.of("PERSON", "TASK", "ENTRY").contains(by)) throw Problem.invalidField("by", "Choose one from the list.");
        return grouped(hours(project, ask.until(), by), by).entrySet().stream()
                .map(e -> new Line(UUID.randomUUID(), e.getKey().title(), sum(e.getValue()), e.getKey().rate(), e.getValue().stream().map(Hour::id).toList(), null)).toList();
    }

    private Line fixedLine(Rec project, Ask ask) {
        if (project.get("price") == null) throw Problem.invalidField("price", "Enter the fixed price of this project first.");
        var left = project.number("price").subtract(fixedBilled(project.id()));
        if (left.signum() <= 0) throw Problem.conflict("The whole price was billed already.");
        var amount = ask.amount() == null ? left : ask.amount();
        if (amount.signum() <= 0) throw Problem.invalidField("amount", "This must be more than zero.");
        if (amount.stripTrailingZeros().scale() > Company.decimals(companies.get().currencyCode())) throw Problem.invalidField("amount", "This has too many decimals.");
        if (amount.compareTo(left) > 0) throw Problem.invalidField("amount", "Only " + companies.get().money(left) + " of the price is left to bill.");
        return new Line(UUID.randomUUID(), amount.compareTo(project.number("price")) == 0 ? "fixed price" : "part of the fixed price", BigDecimal.ONE, amount, List.of(), null);
    }

    private List<Line> milestoneLines(UUID project, List<UUID> chosen) {
        if (chosen.isEmpty()) throw Problem.invalid("Choose at least one finished milestone.");
        var lines = db.resultQuery("SELECT m.id, m.name, m.amount FROM projects.task m WHERE m.project_id = ?::uuid AND m.id = ANY(?::uuid[]) AND m.state = 'DONE' AND " + TO_BILL_MILESTONES + " ORDER BY m.due_on NULLS LAST, m.id", project, chosen.toArray(UUID[]::new))
                .fetch(r -> new Line(UUID.randomUUID(), r.get(1, String.class), BigDecimal.ONE, r.get(2, BigDecimal.class), List.of(), r.get(0, UUID.class)));
        if (lines.size() != chosen.size()) throw Problem.conflict("One of these is not finished, has no amount, or was billed already.");
        return lines;
    }

    // ---- what happens to the invoice afterwards

    /** A draft that was archived and restored may hold hours that went to another invoice meanwhile. */
    @Override
    public void beforePosting(String type, Rec document) {
        if (!type.equals(Accounting.INVOICE)) return;
        var projects = db.fetch("SELECT DISTINCT project_id FROM projects.charge WHERE invoice_id = ?::uuid ORDER BY 1", document.id()).getValues(0, UUID.class);
        for (var project : projects) db.fetch("SELECT 1 FROM projects.project WHERE id = ?::uuid FOR UPDATE", project);
        if (projects.isEmpty()) return;
        var gone = db.fetch("SELECT invoice_line_id FROM projects.charge WHERE invoice_id = ?::uuid AND NOT active", document.id()).getValues(0, UUID.class);
        for (var line : document.lines("lines")) if (gone.contains(line.get("id"))) {
            throw Problem.conflict("\"" + line.get("description") + "\" was billed or corrected elsewhere while this invoice was archived. Remove that line, or archive this invoice.");
        }
    }

    /** A credit note for a whole line frees its hours, so they can be billed again. For a part of it they stay billed. */
    @EventListener
    @Order(OrderLinks.FIRST + 20)
    void credited(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.INVOICE)) return;
        for (var link : links.ofDocument(posted.id())) {
            if (!link.orderType().equals(PROJECT) || !link.way().equals(OrderLinks.CREDITED) || !link.state().equals("DONE")) continue;
            db.fetch("SELECT 1 FROM projects.project WHERE id = ?::uuid FOR UPDATE", link.order());
            db.execute("""
                    UPDATE projects.charge c SET active = false WHERE c.part_id = ?::uuid AND c.active
                       AND (SELECT sum(k.value) FROM accounting.order_link k WHERE k.order_id = c.project_id AND k.order_line_id = c.part_id AND k.way = 'CREDITED' AND k.state = 'DONE')
                        >= (SELECT sum(k.value) FROM accounting.order_link k WHERE k.order_id = c.project_id AND k.order_line_id = c.part_id AND k.way = 'BILLED' AND k.state = 'DONE')""", link.line());
        }
    }
}
