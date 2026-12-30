package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.inventory.Inventory;
import com.modulyard.inventory.StockPlans;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;

@Configuration
class ManufacturingTypes {

    static final String COSTS = "manufacturing.costs.see";
    static final String REPORTS = "manufacturing.reports.see";
    // Ends with ".create", so new Staff roles start with it.
    static final String FLOOR = "manufacturing.floor.create";
    static final String RUN = "manufacturing.order.run";
    static final String DECIDE = "manufacturing.quality_check.decide";
    static final String SETTINGS = "manufacturing.settings.manage";
    static final String MAINTENANCE = "manufacturing.maintenance_window";
    static final String PLAN_VIEW = "manufacturing.material_plan.view";

    private static final String[] TAKEN = {"AUTO", "When work is reported", "HAND", "By hand"};

    @Bean
    static ModuleTables manufacturingTables() {
        return new ModuleTables("manufacturing", List.of("contacts", "catalogue", "accounting", "inventory"));
    }

    private static Predicate<Rec> in(String... states) { return r -> !r.archived() && List.of(states).contains(r.text("state")); }

    @Bean
    RecordType scrapReason() {
        return RecordType.forSetUp(REASON, "Scrap reason", "Scrap reasons", "manufacturing.scrap_reason", "name", Field.text("name", "Name").asRequired().searchable());
    }

    @Bean
    RecordType workCentre() {
        return RecordType.forSetUp(CENTRE, "Work centre", "Work centres", "manufacturing.work_centre", "name", Field.text("name", "Name").asRequired().searchable(),
                Field.of("labourRate", "Cost of one person per hour", Kind.MONEY).sensitive(COSTS), Field.of("machineRate", "Cost of the machine per hour", Kind.MONEY).sensitive(COSTS), Field.of("dayHours", "Hours it works a day", Kind.DECIMAL).startingWith("8"),
                Field.lines("operators", "Who may work here, empty for everybody", "manufacturing.operator", Field.link("personId", "Person", Field.MEMBER).asRequired(), Field.of("untilOn", "Trained until", Kind.DATE), Field.text("note", "Note")), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(d -> {
                    d.setIfEmpty("dayHours", BigDecimal.valueOf(8));
                    if (d.number("dayHours").signum() <= 0 || d.number("dayHours").compareTo(BigDecimal.valueOf(24)) > 0) d.problem("dayHours", "Use more than 0 and at most 24 hours.");
                    for (var name : List.of("labourRate", "machineRate")) if (d.number(name) != null && d.number(name).signum() < 0) d.problem(name, "This cannot be below zero.");
                });
    }

    @Bean
    RecordType maintenanceWindow() {
        return new RecordType(MAINTENANCE, "Maintenance window", "Maintenance windows", MAINTENANCE, "name",
                Field.text("name", "Name").asRequired().searchable(), Field.link("centreId", "Work centre", CENTRE).asRequired(),
                Field.of("startsOn", "First day", Kind.DATE).startingWith("TODAY").asRequired(),
                Field.of("endsOn", "Last day", Kind.DATE).asRequired(),
                Field.of("hoursPerDay", "Hours unavailable each day. Empty for the whole day", Kind.DECIMAL),
                Field.text("reference", "Maintenance reference").hiddenInList())
                .sortedBy("-startsOn").beforeSave(d -> {
                    var start = d.date("startsOn");
                    var end = d.date("endsOn");
                    if (start != null && end != null && (end.isBefore(start) || end.isAfter(start.plusDays(365))))
                        d.problem("endsOn", "Choose a last day from the first day through the next year.");
                    var hours = d.number("hoursPerDay");
                    if (hours != null && (hours.signum() <= 0 || hours.compareTo(BigDecimal.valueOf(24)) > 0))
                        d.problem("hoursPerDay", "Enter more than zero and at most 24 hours.");
                });
    }

    @Bean
    RecordType materialList(MaterialLists lists, ByProducts byProducts, VariantLists variants, DSLContext db) {
        return RecordType.forSetUp(LIST, "Material list", "Material lists", "manufacturing.material_list", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("itemId", "Product", Catalogue.ITEM).asRequired(),
                Field.of("edition", "Version", Kind.WHOLE_NUMBER).asReadOnly(), Field.choice("state", "Status", "DRAFT", "Draft", "ACTIVE", "In use", "OLD", "Out of use").asReadOnly(), Field.of("makes", "These materials make", Kind.DECIMAL).startingWith("1"),
                Field.of("batchLeast", "Smallest batch", Kind.DECIMAL).hiddenInList(), Field.of("batchMost", "Largest batch", Kind.DECIMAL).hiddenInList(), Field.of("keepsDays", "Keeps for, in days", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.of("startsOn", "Used from", Kind.DATE), Field.of("endsOn", "Used until", Kind.DATE),
                Field.lines("lines", "Materials", "manufacturing.material_line", Field.link("itemId", "Material", Catalogue.ITEM).asRequired(), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired(), Field.link("unitId", "Unit", Catalogue.UNIT), Field.of("waste", "Expected waste %", Kind.DECIMAL),
                        Field.of("step", "Used in step", Kind.WHOLE_NUMBER), Field.choice("taken", "Taken from stock", TAKEN).startingWith("AUTO"), Field.of("onlyFor", "Only for variants", Kind.TAGS), Field.of("sameVariant", "Same variant of it", Kind.YES_NO)),
                Field.lines("byProducts", "By-products, which come out as well", "manufacturing.list_by_product", Field.link("itemId", "Item", Catalogue.ITEM).choosingFrom("kind=GOODS").asRequired(), Field.of("quantity", "Quantity in its own unit", Kind.DECIMAL).asRequired(), Field.of("value", "Value of one", Kind.MONEY)),
                Field.lines("steps", "Steps", "manufacturing.material_step", Field.text("name", "Step").asRequired(), Field.link("centreId", "Work centre", CENTRE), Field.of("setupMinutes", "Minutes to set up", Kind.DECIMAL), Field.of("runMinutes", "Running minutes", Kind.DECIMAL), Field.of("pieceRate", "Pay for each good piece", Kind.MONEY),
                        Field.link("supplierId", "Done by another company", com.modulyard.contacts.Contacts.CONTACT).choosingFrom("supplier=true"), Field.of("price", "Its price for one", Kind.MONEY), Field.of("days", "Days it takes there", Kind.WHOLE_NUMBER), Field.of("onlyFor", "Only for variants", Kind.TAGS), Field.of("instructions", "Instructions", Kind.LONG_TEXT)),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(), Field.link("fromListId", "Made from the list", LIST).asReadOnly().hiddenInList())
                .beforeSave(d -> { lists.check(d); byProducts.check(d); variants.check(d); }).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("Orders may use this version, so it stays as it is. Make a new version to change it."))
                .beforeArchive(r -> { if (r.is("state", "ACTIVE")) throw Problem.conflict("This list is in use. Take it out of use first."); })
                .action(new Action("use", "Take into use", LIST + ".edit", false, in("DRAFT"), lists::use))
                .action(new Action("variants", "Make lists for new variants", LIST + ".edit", false, r -> r.is("state", "ACTIVE") && variants.waiting(r), lists::newVariants))
                .action(new Action("stop", "Take out of use", LIST + ".edit", true, in("ACTIVE"), lists::stop));
    }

    @Bean
    RecordType productionOrder(Production production, DSLContext db) {
        return new RecordType(ORDER, "Production order", "Production orders", "manufacturing.production_order", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("itemId", "Product", Catalogue.ITEM).asRequired(),
                Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired(), Field.of("made", "Made", Kind.DECIMAL).asReadOnly(), Field.of("scrapped", "Scrap", Kind.DECIMAL).asReadOnly(),
                Field.choice("state", "Status", "PLANNED", "Planned", "RELEASED", "Released", "DOING", "Being made", "DONE", "Finished", "CANCELLED", "Cancelled").asReadOnly(), Field.of("startsOn", "Start", Kind.DATE).startingWith("TODAY"), Field.of("dueOn", "Due", Kind.DATE),
                Field.of("scheduledOn", "Scheduled start", Kind.DATE).asReadOnly().hiddenInList(),
                Field.of("urgent", "Urgent", Kind.YES_NO), Field.text("orderNumber", "For").searchable(), Field.link("listId", "Material list", LIST).hiddenInList(), Field.link("warehouseId", "Warehouse", Inventory.WAREHOUSE).hiddenInList(),
                Field.choice("kind", "Kind", "MAKE", "Make", "REWORK", "Rework").asReadOnly().hiddenInList(), Field.text("lot", "Batch number").hiddenInList(), Field.of("expiresOn", "Best before", Kind.DATE).hiddenInList(),
                Field.lines("materials", "Materials", "manufacturing.order_material", Field.link("itemId", "Material", Catalogue.ITEM).asRequired(), Field.of("quantity", "Needed", Kind.DECIMAL).asRequired(), Field.of("used", "Taken", Kind.DECIMAL).asReadOnly(), Field.of("step", "In step", Kind.WHOLE_NUMBER), Field.choice("taken", "Taken from stock", TAKEN)),
                Field.of("doneOn", "Finished on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-number").beforeSave(production::check)
                .lockedWhen(r -> r.is("state", "PLANNED") ? Optional.empty() : Optional.of(List.of("DONE", "CANCELLED").contains(r.text("state")) ? "This order is closed." : "This order is released, so it keeps its own materials and steps."))
                .beforeArchive(r -> { if (List.of("RELEASED", "DOING").contains(r.text("state"))) throw Problem.conflict("Finish or cancel this order first."); })
                .printed(r -> "Production order", r -> null, "ownerId")
                .action(new Action("release", "Release", RUN, false, in("PLANNED"), production::release))
                .action(new Action("finish", "Finish order", RUN, true, in("DOING"), production::finish))
                .action(new Action("cancel", "Cancel order", RUN, true, r -> in("PLANNED", "RELEASED", "DOING").test(r)
                        && db.fetchOne("SELECT 1 FROM manufacturing.issue WHERE order_id = ?::uuid UNION ALL SELECT 1 FROM manufacturing.work_cost WHERE order_id = ?::uuid LIMIT 1", r.id(), r.id()) == null, production::cancel));
    }

    @Bean
    RecordType manufacturingWork() {
        return new RecordType(WORK, "Work order", "Work orders", "manufacturing.work_order", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("orderId", "Production order", ORDER).asReadOnly(), Field.of("step", "Step", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(),
                Field.link("centreId", "Work centre", CENTRE).asReadOnly(), Field.link("supplierId", "Done by another company", com.modulyard.contacts.Contacts.CONTACT).asReadOnly().hiddenInList(), Field.choice("state", "Status", "WAITING", "Waiting", "READY", "Ready", "DOING", "Being done", "PAUSED", "Paused", "DONE", "Done", "CANCELLED", "Cancelled").asReadOnly(),
                Field.of("good", "Good", Kind.DECIMAL).asReadOnly(), Field.of("scrapped", "Scrap", Kind.DECIMAL).asReadOnly(), Field.of("instructions", "Instructions", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("name").lockedWhen(r -> Optional.of("Work orders change on the floor screen.")).beforeArchive(r -> { throw Problem.conflict("A work order belongs to its production order."); });
    }

    @Bean
    RecordType qualityPlan(Quality quality) {
        return RecordType.forSetUp(PLAN, "Quality plan", "Quality plans", "manufacturing.quality_plan", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("itemId", "Item", Catalogue.ITEM).asRequired(),
                Field.choice("moment", "Check", "RECEIPT", "When it is received", "STEP", "After a step", "END", "When it is made").asRequired().startingWith("END"), Field.of("step", "After step number", Kind.WHOLE_NUMBER),
                Field.choice("sample", "How many to look at", "ALL", "Every piece", "A065", "A sample, very strict (AQL 0.65)", "A100", "A sample, strict (AQL 1.0)", "A150", "A sample (AQL 1.5)", "A250", "A sample, usual (AQL 2.5)", "A400", "A sample, for small faults (AQL 4.0)", "A650", "A sample, mild (AQL 6.5)").startingWith("ALL").hiddenInList(),
                Field.lines("questions", "What to check", "manufacturing.quality_question", Field.text("question", "Question").asRequired(), Field.of("least", "At least", Kind.DECIMAL), Field.of("most", "At most", Kind.DECIMAL), Field.link("gaugeId", "Measured with", com.modulyard.manufacturing.Manufacturing.GAUGE)), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(quality::checkPlan);
    }

    @Bean
    RecordType qualityCheck(Quality quality) {
        return new RecordType(CHECK, "Quality check", "Quality checks", "manufacturing.quality_check", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.link("warehouseId", "Warehouse", Inventory.WAREHOUSE).asRequired().hiddenInList(),
                Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired(), Field.of("sampleSize", "Look at", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(), Field.of("mostBad", "Bad ones allowed in the sample", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(), Field.of("foundBad", "Bad ones found in the sample", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(), Field.of("lots", "Batch or serial numbers", Kind.TAGS), Field.choice("state", "Status", "WAITING", "Waiting", "DONE", "Decided").asReadOnly(),
                Field.choice("moment", "Why", "RECEIPT", "Received", "STEP", "After a step", "END", "Made", "STOCK", "Put aside by hand").asReadOnly(), Field.text("source", "From").asReadOnly().searchable(),
                Field.of("accepted", "Accepted", Kind.DECIMAL).asReadOnly(), Field.of("reworked", "To rework", Kind.DECIMAL).asReadOnly(), Field.of("scrapped", "Thrown away", Kind.DECIMAL).asReadOnly(), Field.of("returned", "Back to the supplier", Kind.DECIMAL).asReadOnly().hiddenInList(), Field.link("receiptId", "Receipt", Inventory.RECEIPT).asReadOnly().hiddenInList(),
                Field.link("planId", "Quality plan", PLAN).asReadOnly().hiddenInList(), Field.link("orderId", "Production order", ORDER).asReadOnly().hiddenInList(), Field.link("workOrderId", "Work order", WORK).asReadOnly().hiddenInList(), Field.link("reworkId", "Rework order", ORDER).asReadOnly().hiddenInList(),
                Field.link("reasonId", "Reason", REASON).asReadOnly().hiddenInList(), Field.link("decidedById", "Decided by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("decidedOn", "Decided on", Kind.DATE).asReadOnly().hiddenInList(),
                Field.lines("answers", "Results", "manufacturing.quality_answer", Field.text("question", "Question").asReadOnly(), Field.of("least", "At least", Kind.DECIMAL).asReadOnly(), Field.of("most", "At most", Kind.DECIMAL).asReadOnly(), Field.of("measured", "Measured", Kind.DECIMAL).asReadOnly(),
                        Field.of("ok", "Good", Kind.YES_NO).asReadOnly(), Field.text("note", "Note").asReadOnly(), Field.link("gaugeId", "Measured with", com.modulyard.manufacturing.Manufacturing.GAUGE).asReadOnly()).asReadOnly(),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-number").beforeSave(quality::check).afterSave(quality::saved).lockedWhen(r -> Optional.of(r.is("state", "WAITING") ? "Decide about these goods with the button on this page." : "Somebody decided about these goods already."))
                .beforeArchive(r -> { if (r.is("state", "WAITING")) throw Problem.conflict("These goods still wait. Decide about them first."); });
    }

    /** Tells the stock module what production will bring and take. */
    @Bean
    StockPlans productionPlans(DSLContext db) {
        return new StockPlans() {
            @Override public BigDecimal incoming(UUID item, UUID warehouse) {
                return db.fetchSingle("SELECT coalesce(sum(quantity - made - scrapped), 0) FROM manufacturing.production_order WHERE item_id = ?::uuid AND state IN ('PLANNED', 'RELEASED', 'DOING') AND archived_at IS NULL AND (?::uuid IS NULL OR warehouse_id = ?::uuid)", item, warehouse, warehouse).get(0, BigDecimal.class);
            }
            @Override public BigDecimal outgoing(UUID item, UUID warehouse) {
                return db.fetchSingle("SELECT coalesce(sum(greatest(m.quantity - m.used, 0)), 0) FROM manufacturing.order_material m JOIN manufacturing.production_order o ON o.id = m.parent_id WHERE m.item_id = ?::uuid AND o.state IN ('PLANNED', 'RELEASED', 'DOING') AND o.archived_at IS NULL AND (?::uuid IS NULL OR o.warehouse_id = ?::uuid)", item, warehouse, warehouse).get(0, BigDecimal.class);
            }
            @Override public boolean made(UUID item) {
                return db.fetchOne("SELECT 1 FROM manufacturing.material_list WHERE item_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL LIMIT 1", item) != null;
            }
        };
    }

    @Bean
    ModuleManifest manufacturingManifest(RecordType materialList, RecordType workCentre, RecordType productionOrder, RecordType manufacturingWork, RecordType scrapReason, RecordType qualityPlan, RecordType qualityCheck, RecordType machineStop, RecordType problemReport, RecordType measuringTool, RecordType calibration, RecordType engineeringChange, RecordType outsideWork, RecordType ingredientFacts, RecordType maintenanceWindow) {
        var all = new ArrayList<Permission>(List.of(new Permission(FLOOR, "Work on the floor screen: start, pause and report", false), new Permission(RUN, "Release, finish and cancel production orders, and take materials", false, Staff.NOTHING),
                new Permission(DECIDE, "Accept, rework or throw away goods that wait for a check", false, Staff.NOTHING), new Permission(COSTS, "See what products cost to make", false, Staff.NOTHING),
                new Permission(REPORTS, "See production reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change production settings", false, Staff.NOTHING),
                new Permission(PLAN_VIEW, "See the material plan", false, Staff.NOTHING)));
        for (var type : List.of(productionOrder, manufacturingWork, outsideWork, qualityCheck, materialList, workCentre, qualityPlan, scrapReason, machineStop, problemReport, measuringTool, calibration, engineeringChange, ingredientFacts, maintenanceWindow))
            for (var p : type.permissions()) all.add((type == productionOrder || type == maintenanceWindow) && !p.key().endsWith(".view") ? p.forStaff(Staff.NOTHING) : p);
        return new ModuleManifest("manufacturing", "Manufacturing", List.of("contacts", "catalogue", "accounting", "inventory"), all);
    }

    @Bean NumberSeries productionNumbers() { return new NumberSeries("MO", "Production orders"); }
    @Bean NumberSeries checkNumbers() { return new NumberSeries("QC", "Quality checks"); }

    @org.springframework.stereotype.Component
    static class Arrivals {

        private final Production production;
        private final DSLContext db;

        Arrivals(Production production, DSLContext db) {
            this.production = production;
            this.db = db;
        }

        /** After the quality checks took theirs, orders that wait for materials get what came in. */
        @EventListener
        @Order
        void received(Goods.Done done) {
            if (done.cancelled() || !done.type().equals(Inventory.RECEIPT)) return;
            var place = db.fetchOne("SELECT warehouse_id FROM inventory.receipt WHERE id = ?::uuid", done.id());
            if (place != null) production.reserveWaiting(place.get(0, UUID.class), done.lines().stream().filter(l -> l.quantity().signum() > 0).map(Goods.DoneLine::item).distinct().toList());
        }

        @EventListener
        void transferred(com.modulyard.inventory.TransferArrived event) {
            production.reserveWaiting(event.warehouse(), event.items());
        }
    }
}
