package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class AssetsTypes {

    static final String REPORTS = "assets.reports.see", SETTINGS = "assets.settings.manage";
    private static final String BRANCH = "organisation.branch";
    private static final String[] METHODS = {"NONE", "Does not lose value", "STRAIGHT", "The same amount each month", "DECLINING", "A yearly % of what is left", "UNITS", "By use, from a meter"};
    private static final String[] STARTS = {"MONTH", "The whole first month counts", "DAYS", "By days"};
    private static final String[] CONDITIONS = {"NEW", "New", "GOOD", "Good", "WORN", "Worn", "DAMAGED", "Damaged"};
    private static final String[] PRIORITIES = {"LOW", "Low", "NORMAL", "Normal", "HIGH", "High", "URGENT", "Urgent"};
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList();

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData assetsPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Things handed over", "assets.assignment").where("t.holder_contact_id = who.contact").erase("note", "signed_by", "signature"));
    }

    @Bean
    static ModuleTables assetsTables() {
        return new ModuleTables("assets", List.of("contacts", "catalogue", "accounting"));
    }

    @Bean NumberSeries assetsNumbers() { return new NumberSeries("AST", "Assets"); }
    @Bean NumberSeries assetsBreakdownNumbers() { return new NumberSeries("BRK", "Breakdowns"); }
    @Bean NumberSeries assetsWorkNumbers() { return new NumberSeries("WO", "Work orders"); }
    @Bean NumberSeries assetsDisposalNumbers() { return new NumberSeries("DSP", "Sold and disposed assets"); }

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY).sensitive(Values.SEE); }
    private static Field set(Field field) { return field.asReadOnly().hiddenInList(); }

    @Bean
    RecordType assetsAsset(Holding holding) {
        // Changed only by its own screens, because handing over and value both keep a history.
        return RecordType.forSetUp(ASSET, "Asset", "Assets", "assets.asset", "name",
                Field.text("number", "Number").asReadOnly().searchable(), NAME, Field.link("categoryId", "Category", CATEGORY).asRequired(),
                Field.choice("state", "State", "FREE", "Free", "GIVEN", "With someone", "DISPOSED", "Sold or disposed").asReadOnly(),
                Field.link("holderId", "With", Field.MEMBER).asReadOnly(), Field.link("holderContactId", "With contact", Contacts.CONTACT).asReadOnly().hiddenInList(), Field.link("placeId", "Place", PLACE),
                Field.text("serial", "Serial number").searchable(), Field.text("model", "Make and model").hiddenInList(), Field.link("parentId", "Part of", ASSET).hiddenInList(),
                Field.choice("condition", "Condition", CONDITIONS).hiddenInList(), Field.link("supplierId", "Supplier", Contacts.CONTACT).hiddenInList(), Field.of("boughtOn", "Bought on", Kind.DATE).hiddenInList(),
                Field.of("warrantyUntil", "Warranty until", Kind.DATE), Field.of("warrantyTerms", "What the warranty covers", Kind.LONG_TEXT).hiddenInList(), NOTE,
                Field.of("missingSince", "Not found since", Kind.DATE).asReadOnly().hiddenInList(), Field.text("stoppedBecause", "Nobody may use it now, because").hiddenInList(),
                money("cost", "Cost").asReadOnly().hiddenInList(), money("depreciated", "Depreciated").asReadOnly().hiddenInList(), money("bookValue", "Book value").asReadOnly(), set(money("residual", "Value at the end")), set(money("planValue", "Worth when its plan started anew")), set(Field.of("building", "Still being built", Kind.YES_NO)),
                set(Field.choice("valueFrom", "Value comes from", "BILL", "A supplier bill", "OPENING", "An opening value").sensitive(Values.SEE)), set(Field.of("valuedOn", "Value recorded on", Kind.DATE).sensitive(Values.SEE)),
                set(Field.choice("method", "Loses value", METHODS).sensitive(Values.SEE)), set(Field.choice("startRule", "First month", STARTS).sensitive(Values.SEE)), set(Field.of("depreciateFrom", "Loses value from", Kind.DATE).sensitive(Values.SEE)),
                set(whole("lifeMonths", "Months of use").sensitive(Values.SEE)), set(Field.of("ratePercent", "Yearly %", Kind.DECIMAL).sensitive(Values.SEE)), set(Field.link("meterId", "Meter", METER).sensitive(Values.SEE)), set(Field.of("lifeUnits", "Use in its whole life", Kind.DECIMAL).sensitive(Values.SEE)),
                set(Field.link("assetAccountId", "Asset account", Accounting.ACCOUNT).sensitive(Values.SEE)), set(Field.link("depreciationAccountId", "Accumulated depreciation account", Accounting.ACCOUNT).sensitive(Values.SEE)), set(Field.link("expenseAccountId", "Depreciation cost account", Accounting.ACCOUNT).sensitive(Values.SEE)))
                .sortedBy("-number").beforeSave(holding::check).afterSave(holding::saved).beforeArchive(holding::archive)
                .lockedWhen(r -> r.is("state", "DISPOSED") && !r.archived() ? Optional.of("This asset was sold or disposed, so it stays as it was.") : Optional.empty())
                .printed(r -> "Asset", r -> null, "missingSince", "stoppedBecause", "planValue", "building", "valueFrom", "valuedOn", "startRule", "meterId", "assetAccountId", "depreciationAccountId", "expenseAccountId");
    }

    @Bean
    RecordType assetsCategory(Settings settings) {
        return RecordType.forSetUp(CATEGORY, "Asset category", "Asset categories", "assets.category", "name", NAME, Field.choice("method", "Loses value", METHODS).asRequired().startingWith("STRAIGHT"),
                whole("lifeMonths", "Months of use"), Field.of("ratePercent", "Yearly %, for a % of what is left", Kind.DECIMAL).hiddenInList(), Field.of("residualPercent", "Value at the end, % of the cost", Kind.DECIMAL).startingWith("0").hiddenInList(),
                Field.choice("startRule", "First month", STARTS).asRequired().startingWith("MONTH").hiddenInList(),
                Field.link("assetAccountId", "Asset account", Accounting.ACCOUNT).choosingFrom("kind=FIXED_ASSET").hiddenInList(), Field.link("depreciationAccountId", "Accumulated depreciation account", Accounting.ACCOUNT).choosingFrom("kind=FIXED_ASSET").hiddenInList(),
                Field.link("expenseAccountId", "Depreciation cost account", Accounting.ACCOUNT).choosingFrom("kind=EXPENSE").hiddenInList(), NOTE)
                .beforeSave(d -> checkCategory(d, settings));
    }

    private static void checkCategory(Draft d, Settings settings) {
        d.setIfEmpty("method", "STRAIGHT");
        d.setIfEmpty("startRule", "MONTH");
        d.setIfEmpty("residualPercent", BigDecimal.ZERO);
        boolean declining = "DECLINING".equals(d.text("method")), byTime = declining || "STRAIGHT".equals(d.text("method"));
        if (byTime && d.get("lifeMonths") == null) d.problem("lifeMonths", "Enter how many months it is used, such as 60.");
        if (d.get("lifeMonths") instanceof Integer n && (n < 1 || n > 1200)) d.problem("lifeMonths", "Enter between 1 and 1200.");
        if (declining && d.get("ratePercent") == null) d.problem("ratePercent", "Enter the yearly percentage.");
        percent(d, "ratePercent", true);
        percent(d, "residualPercent", false);
        for (var name : List.of("assetAccountId", "depreciationAccountId")) if (d.get(name) != null && !"FIXED_ASSET".equals(settings.kind(d.link(name)))) d.problem(name, "Choose a fixed asset account.");
        if (d.get("assetAccountId") != null && d.get("assetAccountId").equals(d.get("depreciationAccountId"))) d.problem("depreciationAccountId", "Choose another account than for the assets themselves.");
        if (d.get("expenseAccountId") != null && !List.of("EXPENSE", "COST_OF_SALES").contains(String.valueOf(settings.kind(d.link("expenseAccountId"))))) d.problem("expenseAccountId", "Choose an account for costs.");
    }

    private static void percent(Draft d, String field, boolean aboveZero) {
        var n = d.number(field);
        if (n != null && (n.signum() < 0 || (aboveZero && n.signum() == 0) || n.compareTo(BigDecimal.valueOf(100)) > 0)) d.problem(field, aboveZero ? "Enter more than 0 and at most 100." : "Enter between 0 and 100.");
    }

    @Bean
    RecordType assetsPlace(Holding holding) {
        return RecordType.forSetUp(PLACE, "Place", "Places", "assets.place", "name", NAME, Field.link("parentId", "Inside", PLACE), Field.link("branchId", "Branch", BRANCH), NOTE).beforeSave(holding::checkPlace).beforeArchive(holding::archivePlace);
    }

    @Bean
    RecordType assetsAssignment() {
        return new RecordType(ASSIGNMENT, "Hand-over", "Hand-overs", "assets.assignment", "name", Field.text("name", "Name").asReadOnly().searchable().hiddenInList(), Field.link("assetId", "Asset", ASSET).asReadOnly(),
                Field.choice("kind", "What", "START", "Added", "GIVE", "Handed over", "RETURN", "Taken back", "MOVE", "Moved", "COUNT", "Corrected after a count").asReadOnly(),
                Field.link("holderId", "With", Field.MEMBER).asReadOnly(), Field.link("holderContactId", "With contact", Contacts.CONTACT).asReadOnly(), Field.link("placeId", "Place", PLACE).asReadOnly(),
                Field.of("startedAt", "From", Kind.MOMENT).asReadOnly(), Field.of("endedAt", "Until", Kind.MOMENT).asReadOnly(), Field.of("dueBackOn", "Expected back on", Kind.DATE).asReadOnly().hiddenInList(),
                Field.choice("condition", "Condition", CONDITIONS).asReadOnly().hiddenInList(), Field.text("signedBy", "Signed by").asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                .sortedBy("-startedAt").createdBySystem().lockedWhen(r -> Optional.of("Hand-overs stay as they were."));
    }

    @Bean
    RecordType assetsDisposal(Values values) {
        return new RecordType(DISPOSAL, "Disposal", "Sold and disposed", "assets.disposal", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("assetId", "Asset", ASSET).asReadOnly(),
                Field.choice("kind", "What happened", "SOLD", "Sold", "SCRAPPED", "Scrapped", "LOST", "Lost or stolen", "GIVEN_AWAY", "Given away").asReadOnly(), Field.of("date", "Date", Kind.DATE).asReadOnly(),
                Field.choice("state", "State", "DONE", "Done", "UNDONE", "Undone").asReadOnly(), Field.link("buyerId", "Buyer", Contacts.CONTACT).asReadOnly().hiddenInList(),
                money("amount", "Received").asReadOnly(), money("bookValue", "Book value then").asReadOnly(), money("gain", "Gain or loss").asReadOnly(), set(money("residual", "Value at the end")),
                set(Field.link("accountId", "Money went to", Accounting.ACCOUNT).sensitive(Values.SEE)), set(Field.link("entryId", "Journal entry", Accounting.ENTRY).sensitive(Values.SEE)), Field.of("reason", "Reason", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                .sortedBy("-date").createdBySystem().lockedWhen(r -> Optional.of("This is in the books. Undo it when it was a mistake."))
                .action(new Action("undo", "Undo", Values.POST, true, r -> r.is("state", "DONE"), values::undoDisposal));
    }

    @Bean
    RecordType assetsMeter(Meters meters) {
        return RecordType.forSetUp(METER, "Meter", "Meters", "assets.meter", "name", Field.text("name", "Name, such as Odometer").asRequired().searchable(), Field.link("assetId", "Asset", ASSET).asRequired(), Field.text("unit", "Counts, such as km or hours").asRequired(),
                Field.of("reading", "Last reading", Kind.DECIMAL).asReadOnly(), Field.of("total", "Total use", Kind.DECIMAL).asReadOnly(), Field.of("readOn", "Read on", Kind.DATE).asReadOnly()).beforeSave(meters::check).beforeArchive(meters::archive);
    }

    @Bean
    RecordType assetsChecklist() {
        return RecordType.forSetUp(CHECKLIST, "Checklist", "Checklists", "assets.checklist", "name", NAME, Field.lines("lines", "Checks", "assets.checklist_line", Field.text("text", "Check").asRequired(), Field.of("needed", "Needed to finish", Kind.YES_NO)))
                .beforeSave(d -> { if (d.lines("lines").isEmpty()) d.problem("lines", "Add at least one check."); });
    }

    @Bean
    RecordType assetsPlan(Plans plans) {
        return RecordType.forSetUp(PLAN, "Maintenance plan", "Maintenance plans", "assets.plan", "name", NAME, Field.link("assetId", "Asset", ASSET).asRequired(),
                Field.choice("dueBy", "Due by", "DATE", "Date", "METER", "Meter", "EITHER", "Date or meter, whichever comes first").asRequired().startingWith("DATE"),
                whole("every", "Every, for a date").hiddenInList(), Field.choice("everyUnit", "Days, weeks, months or years", "DAY", "Days", "WEEK", "Weeks", "MONTH", "Months", "YEAR", "Years").hiddenInList(), Field.of("nextOn", "Next on", Kind.DATE), whole("daysBefore", "Make the work order so many days before").startingWith("0").hiddenInList(),
                Field.link("meterId", "Meter", METER).hiddenInList(), Field.of("everyUse", "Every so much use, such as 5000", Kind.DECIMAL).hiddenInList(), Field.of("nextAt", "Next at a total use of", Kind.DECIMAL),
                Field.choice("countFrom", "Count the next time from", "DONE", "The day it was done", "FIXED", "The day it was due").asRequired().startingWith("DONE").hiddenInList(),
                Field.link("checklistId", "Checklist", CHECKLIST).hiddenInList(), Field.link("assigneeId", "Who does it", Field.MEMBER), Field.choice("priority", "Priority", PRIORITIES).asRequired().startingWith("NORMAL").hiddenInList(),
                Field.of("instructions", "Instructions", Kind.LONG_TEXT).hiddenInList(), Field.lines("parts", "Parts needed each time", "assets.plan_part", Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired()))
                .beforeSave(plans::check).beforeArchive(plans::archive)
                .action(new Action("order", "Make the work order now", PLAN + ".edit", true, r -> true, plans::now));
    }

    @Bean
    RecordType assetsRequest(Orders orders) {
        return new RecordType(REQUEST, "Breakdown", "Breakdowns", "assets.request", "title", Field.text("number", "Number").asReadOnly().searchable(), Field.text("title", "What is wrong").asRequired().searchable(), Field.link("assetId", "Asset", ASSET).asRequired(),
                Field.choice("priority", "Priority", PRIORITIES).asRequired().startingWith("NORMAL"), Field.of("stopped", "It cannot be used", Kind.YES_NO),
                Field.choice("state", "State", "NEW", "New", "TAKEN", "Taken", "ORDERED", "Has a work order", "DONE", "Solved", "REFUSED", "Not needed").asReadOnly(),
                Field.of("detail", "More about it", Kind.LONG_TEXT).hiddenInList(), Field.of("reportedAt", "Reported", Kind.MOMENT).asReadOnly(), Field.link("takenById", "Taken by", Field.MEMBER).asReadOnly())
                .sortedBy("-number").beforeSave(orders::checkRequest).afterSave(orders::savedRequest).printPictures(r -> true)
                .lockedWhen(r -> List.of("DONE", "REFUSED").contains(r.text("state")) ? Optional.of("This breakdown is closed.") : Optional.empty())
                .beforeArchive(r -> { if (r.is("state", "ORDERED")) throw com.modulyard.platform.Problem.conflict("There is a work order for it. Cancel that first."); })
                .action(new Action("order", "Make work order", Orders.HANDLE, false, AssetsTypes::waiting, orders::order))
                .action(new Action("take", "I take this", Orders.HANDLE, false, r -> r.is("state", "NEW"), orders::take))
                .action(new Action("solve", "Solved already", Orders.HANDLE, true, AssetsTypes::waiting, r -> orders.close(r, "DONE", "solved")))
                .action(new Action("refuse", "Not needed", Orders.HANDLE, true, AssetsTypes::waiting, r -> orders.close(r, "REFUSED", "closed, nothing has to be done")))
                .action(new Action("again", "Open again", Orders.HANDLE, true, r -> List.of("DONE", "REFUSED").contains(r.text("state")), orders::again));
    }

    private static boolean waiting(Rec r) { return List.of("NEW", "TAKEN").contains(r.text("state")); }

    static final List<String> CAUSES = List.of("WEAR", "MISUSE", "NO_CARE", "PART", "POWER", "ACCIDENT", "OTHER");

    @Bean
    RecordType assetsWorkOrder(Orders orders, ObjectProvider<Goods> goods) {
        var fields = new ArrayList<Field>(List.of(Field.text("number", "Number").asReadOnly().searchable(), Field.text("title", "What has to be done").asRequired().searchable(), Field.link("assetId", "Asset", ASSET).asRequired(),
                Field.choice("kind", "Kind", "REPAIR", "Repair", "PLANNED", "Planned maintenance", "OTHER", "Other work").asRequired().startingWith("REPAIR").hiddenInList(),
                Field.choice("state", "State", "OPEN", "Open", "STARTED", "Started", "DONE", "Done", "CANCELLED", "Cancelled").asReadOnly(), Field.choice("priority", "Priority", PRIORITIES).asRequired().startingWith("NORMAL"),
                Field.of("dueOn", "Due on", Kind.DATE), Field.link("assigneeId", "Who does it", Field.MEMBER), Field.of("needsPermit", "Needs a work permit first", Kind.YES_NO).startingWith("false").hiddenInList(), Field.of("instructions", "Instructions", Kind.LONG_TEXT).hiddenInList(), Field.link("checklistId", "Add the checks of", CHECKLIST).hiddenInList(),
                Field.lines("checks", "Checks", "assets.work_check", Field.text("text", "Check").asRequired(), Field.of("needed", "Needed", Kind.YES_NO), Field.of("done", "Done", Kind.YES_NO), Field.text("note", "Note")),
                Field.lines("labour", "Hours worked", "assets.work_labour", Field.link("personId", "Who", Field.MEMBER), Field.of("date", "Date", Kind.DATE), Field.of("hours", "Hours", Kind.DECIMAL).asRequired(), Field.text("note", "Note")),
                Field.lines("parts", "Parts used", "assets.work_part", Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired(), Field.text("note", "Note"))));
        if (goods.getIfAvailable() != null) fields.add(Field.link("warehouseId", "Parts come from", goods.getObject().placeType()).hiddenInList());
        fields.addAll(List.of(Field.lines("costs", "Outside costs, such as a repair shop", "assets.work_cost", Field.text("description", "What for").asRequired(), Field.link("supplierId", "Supplier", Contacts.CONTACT), Field.of("amount", "Amount", Kind.MONEY).asRequired()).sensitive(Values.SEE),
                money("labourRate", "Cost of one hour").hiddenInList(), Field.of("downtimeHours", "Hours it could not be used", Kind.DECIMAL).hiddenInList(), Field.choice("cause", "Why it broke", "WEAR", "Worn out", "MISUSE", "Used wrongly", "NO_CARE", "Not looked after", "PART", "Bad part", "POWER", "Power or supply", "ACCIDENT", "Accident", "OTHER", "Something else").hiddenInList(), Field.of("result", "What was done", Kind.LONG_TEXT).hiddenInList(),
                set(Field.of("labourHours", "Hours worked in all", Kind.DECIMAL)), set(money("labourCost", "Labour cost")), set(money("partsCost", "Parts cost")), set(money("outsideCost", "Outside cost")), money("totalCost", "Total cost").asReadOnly(),
                set(Field.choice("warranty", "Warranty", "CLAIM", "The supplier pays", "PAID", "We pay, although there is warranty")), set(Field.text("warrantyNote", "About the warranty")),
                set(Field.of("startedAt", "Started", Kind.MOMENT)), Field.of("finishedOn", "Finished on", Kind.DATE).asReadOnly().hiddenInList(),
                set(Field.link("requestId", "Breakdown", REQUEST)), set(Field.link("planId", "Maintenance plan", PLAN)), set(whole("round", "Time of the plan"))));
        return new RecordType(WORK_ORDER, "Work order", "Work orders", "assets.work_order", "title", fields.toArray(Field[]::new))
                .sortedBy("-number").beforeSave(orders::check).afterSave(orders::saved).beforeArchive(orders::archive).printPictures(r -> true)
                .lockedWhen(r -> Orders.ACTIVE.contains(r.text("state")) || r.archived() ? Optional.empty() : Optional.of(r.is("state", "DONE") ? "This work is finished." : "This work order was cancelled."))
                .printed(r -> "Work order", r -> null, "checklistId", "round", "labourRate", "labourCost", "partsCost", "outsideCost", "totalCost", "costs", "requestId", "planId")
                .action(new Action("cancel", "Cancel work order", WORK_ORDER + ".edit", true, r -> Orders.ACTIVE.contains(r.text("state")), orders::cancel));
    }

    @Bean
    RecordType assetsAudit(Audits audits) {
        return RecordType.forSetUp(AUDIT, "Audit", "Audits", "assets.audit", "name", Field.text("name", "Name, empty for the place and date").searchable(), Field.link("placeId", "Place", PLACE).asRequired(), Field.of("placesBelow", "Also the places inside it", Kind.YES_NO).hiddenInList(),
                Field.of("date", "Date", Kind.DATE).startingWith("TODAY"), Field.choice("state", "State", "OPEN", "Counting", "DONE", "Finished").asReadOnly(), set(Field.of("finishedAt", "Finished at", Kind.MOMENT)), NOTE)
                .sortedBy("-date").beforeSave(audits::check).afterSave(audits::saved).lockedWhen(r -> r.is("state", "DONE") && !r.archived() ? Optional.of("This audit is finished.") : Optional.empty());
    }

    @Bean
    ModuleManifest assetsManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(Values.SEE, "See what assets are worth and what maintenance costs", false, Staff.NOTHING), new Permission(Values.POST, "Record values, post depreciation, sell and dispose", false, Staff.NOTHING),
                new Permission(Holding.GIVE, "Hand over, take back and move assets", false, Staff.NOTHING), new Permission(Meters.READ, "Record what a meter shows", false, Staff.USUAL),
                new Permission(Orders.HANDLE, "Take and close breakdowns", false, Staff.NOTHING), new Permission(REPORTS, "See asset reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change asset settings", false, Staff.NOTHING)));
        for (var key : List.of(ASSET, REQUEST, WORK_ORDER, ASSIGNMENT, DISPOSAL, AUDIT, METER, PLAN, CHECKLIST, PLACE, CATEGORY, com.modulyard.assets.Assets.BOOK, Conditions.CONDITION)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> t.permissions().stream()
                // Everyone may report a breakdown and work on their own orders. Making orders is for those who plan, and the other two make themselves.
                .map(p -> List.of(WORK_ORDER + ".create", ASSIGNMENT + ".create", ASSIGNMENT + ".edit", DISPOSAL + ".create", DISPOSAL + ".edit").contains(p.key()) ? new Permission(p.key(), p.title(), p.scoped(), Staff.NOTHING) : p).forEach(all::add));
        // Drivers write down their own trips and fuel. Fines are for those who manage the vehicles.
        for (var key : List.of(TRIP, FUEL, VEHICLE, INCIDENT)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> t.permissions().stream()
                .map(p -> p.forStaff(key.equals(TRIP) || key.equals(FUEL) ? Staff.OWN : key.equals(VEHICLE) && p.key().endsWith(".view") ? Staff.USUAL : Staff.NOTHING)).forEach(all::add));
        for (var key : Premises.ALL) types.stream().filter(t -> t.key().equals(key)).forEach(t -> t.permissions().forEach(p -> all.add(p.forStaff(key.equals(Premises.CHECK) ? Staff.OWN : p.key().endsWith(".view") ? Staff.USUAL : Staff.NOTHING))));
        all.add(new Permission(Permits.APPROVE, "Approve work permits", false, Staff.NOTHING));
        types.stream().filter(t -> t.key().equals(Permits.PERMIT)).forEach(t -> t.permissions().forEach(p -> all.add(p.forStaff(Staff.OWN))));
        return new ModuleManifest("assets", "Assets and maintenance", List.of("contacts", "catalogue", "accounting"), all);
    }
}
