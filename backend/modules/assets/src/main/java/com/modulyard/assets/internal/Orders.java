package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.accounting.Ledger;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Breakdowns people report, and the work on assets. */
@Component
class Orders {

    static final String HANDLE = "assets.request.handle";
    static final List<String> ACTIVE = List.of("OPEN", "STARTED");

    record Begin(String warranty, String note) {}
    record Finish(BigDecimal downtimeHours, String result, String cause) {}
    /** @param warrantyUntil when the asset is under warranty today, otherwise null; @param ask a repair may not start before someone chose */
    record View(LocalDate warrantyUntil, String warrantyTerms, UUID supplierId, String supplier, boolean ask, boolean canWork, String waiting, String delivery, UUID deliveryId, String deliveryType, BigDecimal downtime) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Numbers numbers;
    private final Company.Current companies;
    private final Settings settings;
    private final Holding holding;
    private final Plans plans;
    private final People people;
    private final Access access;
    private final ItemLookup items;
    private final ObjectProvider<Goods> goods;
    private final Ledger ledger;

    Orders(DSLContext db, ObjectProvider<Records> records, Numbers numbers, Company.Current companies, Settings settings, Holding holding, Plans plans, People people, Access access, ItemLookup items, ObjectProvider<Goods> goods, Ledger ledger) {
        this.db = db;
        this.records = records;
        this.numbers = numbers;
        this.companies = companies;
        this.settings = settings;
        this.holding = holding;
        this.plans = plans;
        this.people = people;
        this.access = access;
        this.items = items;
        this.goods = goods;
        this.ledger = ledger;
    }

    // ---- breakdowns

    void checkRequest(Draft d) {
        d.setIfEmpty("priority", "NORMAL");
        if (d.isNew()) d.set("state", "NEW");
        if (d.isNew() || !d.before().link("assetId").equals(d.get("assetId"))) {
            holding.ours(d);
            if (!d.isNew() && !d.before().is("state", "NEW")) d.problem("assetId", "Someone works on this already. Report a new breakdown instead.");
        }
        if (d.isNew() && d.problems().isEmpty()) d.set("number", numbers.next("BRK", companies.get().today()));
    }

    void savedRequest(Rec r) {
        var boss = settings.get().alertUserId();
        if (r.is("state", "NEW") && boss != null && people.first(r.id(), "NEW", companies.get().today()))
            people.tell(List.of(boss), (r.is("priority", "URGENT") ? "Urgent breakdown: " : "New breakdown: ") + r.text("title") + ", " + r.labels().get("assetId"), REQUEST, r.id());
    }

    void take(Rec r) { records.getObject().set(REQUEST, r.id(), Map.of("state", "TAKEN", "takenById", Actor.current().userId()), "taken"); }

    void close(Rec r, String state, String action) {
        records.getObject().set(REQUEST, r.id(), Map.of("state", state), action);
        people.tell(java.util.Arrays.asList(r.link("ownerId")), r.text("number") + ", " + r.text("title") + ": " + action, REQUEST, r.id());
    }

    void again(Rec r) {
        var values = new HashMap<String, Object>(Map.of("state", "NEW"));
        values.put("takenById", null);
        records.getObject().set(REQUEST, r.id(), values, "opened again");
    }

    void order(Rec r) {
        var values = new HashMap<String, Object>(Map.of("title", r.text("title"), "assetId", r.get("assetId"), "kind", "REPAIR", "priority", r.text("priority"), "requestId", r.id(), "dueOn", companies.get().today()));
        values.put("instructions", r.text("detail"));
        values.put("assigneeId", r.get("takenById"));
        Actor.withModuleRights(() -> records.getObject().make(WORK_ORDER, values));
        records.getObject().set(REQUEST, r.id(), Map.of("state", "ORDERED"), "work order made");
    }

    // ---- work orders

    void check(Draft d) {
        if (d.isNew()) {
            d.set("state", "OPEN");
            d.setIfEmpty("kind", "REPAIR");
            d.setIfEmpty("labourRate", settings.get().hourlyRate());
        }
        d.setIfEmpty("priority", "NORMAL");
        if (d.isNew() || !d.before().link("assetId").equals(d.get("assetId"))) {
            holding.ours(d);
            if (!d.isNew() && !d.before().is("state", "OPEN")) d.problem("assetId", "The work has started. Make a new work order for another asset.");
            if (!d.isNew() && (d.get("planId") != null || d.get("requestId") != null)) d.problem("assetId", "This work order came from a plan or a breakdown of that asset.");
        }
        if (d.get("checklistId") != null && (d.isNew() || !d.get("checklistId").equals(d.before().get("checklistId")))) {
            var checks = new ArrayList<>(d.lines("checks"));
            for (var line : db.fetch("SELECT text, needed FROM assets.checklist_line WHERE parent_id = ?::uuid ORDER BY position", d.link("checklistId"))) {
                var check = new HashMap<String, Object>(Map.of("text", line.get(0), "needed", line.get(1), "done", false));
                check.put("note", null);
                checks.add(check);
            }
            d.set("checks", checks);
        }
        positive(d, "labour", "hours", BigDecimal.valueOf(24 * 31));
        positive(d, "parts", "quantity", null);
        positive(d, "costs", "amount", null);
        if (d.get("labourRate") != null && d.number("labourRate").signum() < 0) d.problem("labourRate", "This cannot be below zero.");
        if (d.get("downtimeHours") != null && d.number("downtimeHours").signum() < 0) d.problem("downtimeHours", "This cannot be below zero.");
        if (d.get("assigneeId") != null) d.set("ownerId", d.get("assigneeId"));
        if (!d.problems().isEmpty()) return;
        var hours = sum(d.lines("labour"), "hours");
        var parts = BigDecimal.ZERO;
        for (var line : d.lines("parts")) parts = parts.add(cost(line));
        money(d.values(), hours, d.number("labourRate"), parts, sum(d.lines("costs"), "amount"));
        if (d.isNew()) d.set("number", numbers.next("WO", companies.get().today()));
    }

    private static void positive(Draft d, String lines, String field, BigDecimal most) {
        var all = d.lines(lines);
        for (int i = 0; i < all.size(); i++) {
            var n = (BigDecimal) all.get(i).get(field);
            if (n != null && (n.signum() <= 0 || (most != null && n.compareTo(most) > 0))) d.problem(lines + "." + i + "." + field, most == null ? "Enter more than zero." : "Enter more than zero and at most " + most + ".");
        }
    }

    private static BigDecimal sum(List<Map<String, Object>> lines, String field) { return lines.stream().map(l -> (BigDecimal) l.get(field)).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add); }

    /** What the catalogue says a part costs. What leaves the stock gets its real cost when the work is finished. */
    private BigDecimal cost(Map<String, Object> part) {
        var item = db.fetchOne("SELECT cost FROM catalogue.item WHERE id = ?::uuid", part.get("itemId"));
        return item == null || item.get(0) == null || part.get("quantity") == null ? BigDecimal.ZERO : round(item.get(0, BigDecimal.class).multiply((BigDecimal) part.get("quantity")));
    }

    private BigDecimal round(BigDecimal amount) { return amount.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    private void money(Map<String, Object> values, BigDecimal hours, BigDecimal rate, BigDecimal parts, BigDecimal outside) {
        var labour = round(hours.multiply(holding.zero(rate)));
        values.put("labourHours", hours);
        values.put("labourCost", labour);
        values.put("partsCost", parts);
        values.put("outsideCost", outside);
        values.put("totalCost", labour.add(parts).add(outside));
    }

    void saved(Rec r) {
        if (r.get("assigneeId") != null && ACTIVE.contains(r.text("state")) && people.first(r.id(), "GIVEN " + r.get("assigneeId"), LocalDate.EPOCH))
            people.tell(List.of(r.link("assigneeId")), "Work for you: " + r.text("number") + ", " + r.text("title") + ", " + r.labels().get("assetId"), WORK_ORDER, r.id());
    }

    private record Warranty(LocalDate until, String terms, UUID supplierId, String supplier) {}

    /** The warranty of the asset today, or null. */
    private Warranty warranty(UUID asset) {
        return db.resultQuery("SELECT a.warranty_until, a.warranty_terms, a.supplier_id, c.name FROM assets.asset a LEFT JOIN contacts.contact c ON c.id = a.supplier_id WHERE a.id = ?::uuid AND a.warranty_until >= ?::date", asset, companies.get().today())
                .fetchOne(r -> new Warranty(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class)));
    }

    View view(Rec r) {
        var w = ACTIVE.contains(r.text("state")) ? warranty(r.link("assetId")) : null;
        var row = db.fetchSingle("SELECT delivery_id, delivery_type FROM assets.work_order WHERE id = ?::uuid", r.id());
        var id = row.get(0, UUID.class);
        var needed = r.lines("checks").stream().filter(l -> Boolean.TRUE.equals(l.get("needed")) && !Boolean.TRUE.equals(l.get("done"))).count();
        boolean stock = !r.lines("parts").isEmpty() && goods.getIfAvailable() != null;
        return new View(w == null ? null : w.until(), w == null ? null : w.terms(), w == null ? null : w.supplierId(), w == null ? null : w.supplier(), w != null && r.is("kind", "REPAIR") && r.get("warranty") == null,
                Actor.current().can(WORK_ORDER + ".edit") && !r.archived(), needed == 0 ? null : needed == 1 ? "1 needed check is not done yet." : needed + " needed checks are not done yet.",
                stock ? id != null ? "The parts left the stock." : "The parts leave the stock when the work is finished." : null, id, row.get(1, String.class), r.get("downtimeHours") != null ? r.number("downtimeHours") : downtime(r));
    }

    /** @param r locked. A repair under warranty waits until someone says who pays. */
    void start(Rec r, Begin b) { start(r, b, OffsetDateTime.now()); }

    void start(Rec r, Begin b, OffsetDateTime at) {
        access.edit(WORK_ORDER, r);
        if (!r.is("state", "OPEN")) throw Problem.conflict("This work has started already.");
        if (r.yes("needsPermit") && db.fetchOne("SELECT 1 FROM assets.permit WHERE work_order_id = ?::uuid AND state = 'APPROVED' AND archived_at IS NULL AND now() BETWEEN starts_at AND ends_at LIMIT 1", r.id()) == null)
            throw Problem.conflict("This work needs an approved work permit that holds now.");
        var values = new HashMap<String, Object>(Map.of("state", "STARTED", "startedAt", at));
        var w = r.is("kind", "REPAIR") ? warranty(r.link("assetId")) : null;
        if (w != null) {
            if (b.warranty() == null || !List.of("CLAIM", "PAID").contains(b.warranty())) throw Problem.invalidField("warranty", "This asset is under warranty until " + companies.get().date(w.until()) + (w.supplier() == null ? "" : " from " + w.supplier()) + ". Say who pays before the repair starts.");
            values.put("warranty", b.warranty());
            values.put("warrantyNote", b.note());
        }
        records.getObject().set(WORK_ORDER, r.id(), values, w == null ? "started" : b.warranty().equals("CLAIM") ? "started, repaired under warranty" : "started, paid by us although there is warranty");
    }

    /** From the moment it was reported as stopped until now. */
    private BigDecimal downtime(Rec r) {
        if (r.get("requestId") == null) return null;
        var row = db.fetchOne("SELECT reported_at FROM assets.request WHERE id = ?::uuid AND stopped", r.link("requestId"));
        return row == null ? null : BigDecimal.valueOf(Duration.between(row.get(0, OffsetDateTime.class), OffsetDateTime.now()).toMinutes()).max(BigDecimal.ZERO).divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP);
    }

    /** @param r locked */
    void finish(Rec r, Finish f) {
        access.edit(WORK_ORDER, r);
        if (!r.is("state", "STARTED")) throw Problem.conflict(r.is("state", "OPEN") ? "Start this work first." : "This work is closed already.");
        var missing = r.lines("checks").stream().filter(l -> Boolean.TRUE.equals(l.get("needed")) && !Boolean.TRUE.equals(l.get("done"))).map(l -> (String) l.get("text")).toList();
        if (!missing.isEmpty()) throw Problem.invalidField("checks", "These checks are needed first: " + String.join(", ", missing) + ".");
        if (r.is("warranty", "CLAIM") && !r.lines("costs").isEmpty()) throw Problem.invalidField("costs", "The supplier repairs this under warranty, but there are outside costs. Remove them, or say that we pay.");
        if (f.downtimeHours() != null && f.downtimeHours().signum() < 0) throw Problem.invalidField("downtimeHours", "This cannot be below zero.");
        if (f.cause() != null && !AssetsTypes.CAUSES.contains(f.cause())) throw Problem.invalidField("cause", "Choose one from the list.");
        var today = companies.get().today();
        if (r.get("requestId") != null) {
            var request = records.getObject().lock(REQUEST, r.link("requestId"));
            if (request.is("state", "ORDERED")) close(request, "DONE", "solved");
        }
        if (r.get("planId") != null) plans.next(r.link("planId"), today);
        var parts = takeParts(r, today);
        var values = new HashMap<String, Object>();
        money(values, sum(r.lines("labour"), "hours"), r.number("labourRate"), parts, sum(r.lines("costs"), "amount"));
        values.put("state", "DONE");
        values.put("finishedOn", today);
        values.put("downtimeHours", f.downtimeHours() != null ? f.downtimeHours() : r.get("downtimeHours") != null ? r.get("downtimeHours") : downtime(r));
        if (f.cause() != null) values.put("cause", f.cause());
        if (f.result() != null && !f.result().isBlank()) values.put("result", f.result().strip());
        records.getObject().set(WORK_ORDER, r.id(), values, "finished");
    }

    /** Lets the supplier or us pay after all. */
    void payer(Rec r, Begin b) {
        access.edit(WORK_ORDER, r);
        if (!r.is("state", "STARTED") || r.get("warranty") == null) throw Problem.conflict("This is no longer possible. Reload to see what changed.");
        if (b.warranty() == null || !List.of("CLAIM", "PAID").contains(b.warranty())) throw Problem.invalidField("warranty", "Choose one from the list.");
        records.getObject().set(WORK_ORDER, r.id(), Map.of("warranty", b.warranty()), b.warranty().equals("CLAIM") ? "the supplier pays" : "we pay");
    }

    /** Takes parts from the stock when there is one, and says what all parts cost. */
    private BigDecimal takeParts(Rec r, LocalDate today) {
        var stock = goods.getIfAvailable();
        var leave = new ArrayList<Goods.Line>();
        var cost = BigDecimal.ZERO;
        for (var line : r.lines("parts")) {
            var item = items.get((UUID) line.get("itemId"));
            if (stock != null && item.stocked()) leave.add(new Goods.Line(item.id(), null, (BigDecimal) line.get("quantity"), null));
            else cost = cost.add(cost(line));
        }
        if (leave.isEmpty()) return cost;
        var started = stock.start(new Goods.Order(Goods.Way.DELIVER, settings.ownUse(), today, r.link("warehouseId"), r.text("number"), null, null, false, leave));
        db.execute("UPDATE assets.work_order SET delivery_type = ?, delivery_id = ?::uuid, labour_cost = 0, outside_cost = 0, parts_cost = 0, total_cost = 0 WHERE id = ?::uuid", started.type(), started.id(), r.id());
        stock.finish(started.type(), started.id());
        return cost.add(db.fetchSingle("SELECT parts_cost FROM assets.work_order WHERE id = ?::uuid", r.id()).get(0, BigDecimal.class));
    }

    /** What the parts really cost. The stock booked them as sold, but we used them ourselves, so the cost moves to repairs. */
    @EventListener
    void moved(Goods.Done done) {
        var order = db.fetchOne("SELECT id, number FROM assets.work_order WHERE delivery_id = ?::uuid LIMIT 1", done.id());
        if (order == null) return;
        var value = done.lines().stream().map(Goods.DoneLine::value).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (done.cancelled()) value = value.negate();
        db.execute("UPDATE assets.work_order SET parts_cost = parts_cost + ?, total_cost = total_cost + ? WHERE id = ?::uuid", value, value, order.get(0, UUID.class));
        var sold = ledger.find("COST_OF_GOODS");
        if (sold.isPresent() && round(value).signum() != 0) ledger.post(new Ledger.Posting(done.date(), "STOCK", "Parts for " + order.get(1), new Ledger.Source(WORK_ORDER, order.get(0, UUID.class), order.get(1, String.class)),
                List.of(Ledger.Line.of(settings.repairs(), round(value)), Ledger.Line.of(sold.get(), round(value).negate())), List.of()));
    }

    /** @param r locked */
    void cancel(Rec r) {
        access.edit(WORK_ORDER, r);
        records.getObject().set(WORK_ORDER, r.id(), Map.of("state", "CANCELLED"), "cancelled");
        if (r.get("requestId") != null && records.getObject().lock(REQUEST, r.link("requestId")).is("state", "ORDERED"))
            records.getObject().set(REQUEST, r.link("requestId"), Map.of("state", "TAKEN"), "work order cancelled");
        if (r.get("planId") != null) plans.next(r.link("planId"), companies.get().today());
    }

    void archive(Rec r) {
        if (ACTIVE.contains(r.text("state"))) throw Problem.conflict("Cancel this work order first.");
    }
}
