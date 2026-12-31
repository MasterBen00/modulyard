package com.modulyard.repairs.internal;

import static com.modulyard.repairs.Repairs.*;

import com.modulyard.accounting.RunningBillType;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RepairTypes {

    static final String REPORTS = "repairs.reports.see", SETTINGS = "repairs.settings.manage", MONEY = "repairs.money.record";
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable(), NOTE = lng("note", "Note for us");
    private static final String[] LOOKS = {"GOOD", "Good", "WORN", "Worn", "BAD", "Broken", "UNKNOWN", "Could not test"};

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field moment(String name, String title) { return Field.of(name, title, Kind.MOMENT); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field picture() { return Field.of("photo", "Photo", Kind.FILE).hiddenInList(); }
    private static Field auto() { return Field.text("name", "Name").asReadOnly().searchable(); }
    private static Field tax() { return Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP); }
    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }

    @Bean static ModuleTables shopRepairTables() { return new ModuleTables("repairs", List.of("contacts", "catalogue", "accounting")); }
    @Bean
    static PersonalData shopRepairPersonalData() {
        var mine = "t.job_id IN (SELECT j.id FROM repairs.job j WHERE j.contact_id = who.contact)";
        return new PersonalData(
                Place.of("Messages about a repair", "repairs.event").where(mine).delete(), Place.of("Photos of a repair", "repairs.photo").where(mine).delete(), Place.of("Page of a repair", "repairs.page_key").where(mine).delete(),
                Place.of("Things we lent", "repairs.loan").where(mine).erase("note", "looked", "back_looked").busyWhen("t.state = 'OUT'", "This person still has something we lent."),
                Place.of("Repairs", "repairs.job").where("t.contact_id = who.contact").erase("problem = 'Erased'", "code", "found", "advice", "note", "answered_by", "given_to", "stars_text", "shelf").busyWhen("t.state NOT IN ('RETURNED', 'CANCELLED')", "A repair for this person is still open."),
                Place.of("Things of customers", "repairs.device").where("t.contact_id = who.contact").erase("serial", "plate", "note", "photo"));
    }
    @Bean NumberSeries shopRepairNumbers() { return new NumberSeries("JOB", "Repairs"); }
    @Bean
    ModuleManifest repairsManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(Bench.DESK, "Work at the counter: take things in, send prices, talk with customers and give things back", false), new Permission(Bench.WORKING, "Work at the bench: move repairs, use the clock, take parts and write down tests", false),
                new Permission(MONEY, "Take payments, add charges and make invoices for repairs", false, Staff.NOTHING), new Permission(REPORTS, "See the reports of the repair shop", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings of the repair shop", false, Staff.NOTHING)));
        for (var key : List.of(JOB, DEVICE, WORK, LOAN, LOANER, FAULT, KIND)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("repairs", "Repair shop", List.of("contacts", "catalogue", "accounting"), all);
    }
    @Bean RunningBillType shopRepairBill() { return new RunningBillType(JOB, "Repair", MONEY, MONEY, MONEY, r -> r.number("total"), r -> r.is("state", "CANCELLED") ? "This repair was cancelled." : null, null); }

    // ---- set up

    @Bean
    RecordType shopRepairKind(Things rules) {
        return RecordType.forSetUp(KIND, "Kind of thing", "Kinds of things", "repairs.kind", "name", NAME, Field.text("numberName", "What its number is called, such as IMEI"), yes("plate", "It has a number plate"), Field.choice("meter", "What is counted", "NONE", "Nothing", "DISTANCE", "Distance", "HOURS", "Hours").asRequired().startingWith("NONE"), yes("asksCode", "We need a code to open it"),
                        whole("serviceMonths", "Service after so many months"), whole("serviceMeter", "Or after this distance or hours").hiddenInList(), whole("warrantyDays", "Days of warranty on our work. Left empty, the usual days"), Field.of("things", "What often comes with it", Kind.TAGS).hiddenInList(), yes("open", "Shown on the page for customers").startingWith("true"), whole("place", "Place in the list").startingWith("0").hiddenInList(),
                        Field.lines("checks", "What is checked", "repairs.kind_check", Field.text("text", "What").asRequired(), Field.choice("moment", "When", "BOTH", "Before and after", "IN", "Before", "OUT", "After").asRequired().startingWith("BOTH")))
                .sortedBy("place").beforeSave(rules::checkKind);
    }
    @Bean
    RecordType shopRepairFault(Things rules) {
        return RecordType.forSetUp(FAULT, "Price for a repair", "Price list", "repairs.fault", "name", NAME, Field.link("kindId", "For", KIND).asRequired(), Field.text("model", "Model. Left empty, all of them").searchable(), Field.of("price", "Price of the work, with tax", Kind.MONEY).asRequired(), yes("priceFrom", "This is the lowest price"), Field.link("itemId", "Catalogue item of the work", Catalogue.ITEM).hiddenInList(), tax().hiddenInList(),
                        whole("minutes", "Minutes it takes"), whole("warrantyDays", "Days of warranty. Left empty, those of the kind").hiddenInList(), lng("about", "About it. Customers read this"), yes("open", "Shown on the page for customers").startingWith("true"), whole("place", "Place in the list").startingWith("0").hiddenInList(),
                        Field.lines("parts", "Parts it needs", "repairs.fault_part", Field.link("itemId", "Part", Catalogue.ITEM).asRequired(), Field.of("quantity", "How many", Kind.DECIMAL).asRequired().startingWith("1"), Field.of("price", "Price each, with tax. Left empty, it is in the price of the work", Kind.MONEY)))
                .sortedBy("place").beforeSave(rules::checkFault);
    }
    @Bean
    RecordType shopRepairLoaner(DSLContext db) {
        return RecordType.forSetUp(LOANER, "Thing we lend", "Things we lend", "repairs.loaner", "name", NAME, Field.link("kindId", "Kind", KIND), Field.text("serial", "Serial number").searchable(), Field.text("things", "What comes with it"), yes("broken", "Broken"), picture(), NOTE)
                .sortedBy("name").beforeArchive(r -> { if (db.fetchOne("SELECT 1 FROM repairs.loan WHERE loaner_id = ?::uuid AND state = 'OUT' AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("A customer has this now."); });
    }

    // ---- the work

    @Bean
    RecordType shopRepairDevice(Things rules) {
        return new RecordType(DEVICE, "Thing of a customer", "Things of customers", "repairs.device", "name", Field.text("name", "Name. Left empty, brand and model").searchable(), Field.link("contactId", "Owner", Contacts.CONTACT).asRequired(), Field.link("kindId", "Kind", KIND).asRequired(), Field.text("brand", "Brand").searchable(), Field.text("model", "Model").searchable(), Field.text("serial", "Serial number").searchable(), Field.text("plate", "Number plate").searchable(),
                Field.text("colour", "Colour").hiddenInList(), whole("year", "Year").hiddenInList(), date("boughtOn", "Bought on").hiddenInList(), date("warrantyUntil", "Warranty of the maker until").hiddenInList(), whole("meter", "Distance or hours"), date("meterOn", "Read on").asReadOnly().hiddenInList(),
                date("serviceOn", "Next service on"), whole("serviceMeter", "Next service at").hiddenInList(), yes("reminders", "Remind the owner of the service").startingWith("true").hiddenInList(), picture(), NOTE)
                .sortedBy("name").beforeSave(rules::checkDevice).beforeArchive(rules::archiveDevice);
    }
    @Bean
    RecordType shopRepairJob(Bench rules, Access access) {
        return new RecordType(JOB, "Repair", "Repairs", "repairs.job", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(), Field.link("deviceId", "What is repaired", DEVICE).asRequired(),
                Field.choice("state", "State", "BOOKED", "Asked for", "RECEIVED", "Came in", "CHECKING", "We look at it", "QUOTED", "Waits for the customer", "AGREED", "Can begin", "PARTS", "Waits for parts", "WORKING", "On the bench", "TESTING", "Being tested", "READY", "Ready", "RETURNED", "Given back", "CANCELLED", "Cancelled").asReadOnly(),
                Field.choice("outcome", "How it ended", "FIXED", "Repaired", "NOT_FIXED", "Could not be repaired", "DECLINED", "Customer said no", "KEPT", "Left with us").asReadOnly().hiddenInList(), Field.choice("priority", "How urgent", "NORMAL", "Normal", "SOON", "Soon", "NOW", "Now").asRequired().startingWith("NORMAL"),
                Field.link("technicianId", "Who repairs it", Field.MEMBER), moment("promisedAt", "Promised for"), Field.text("shelf", "Shelf or place"), Field.choice("how", "How it comes to us", "COUNTER", "Brought to the counter", "POST", "Sent by post", "PICKUP", "We collect it", "VISIT", "We go there").asRequired().startingWith("COUNTER").hiddenInList(), moment("comesAt", "Comes at").hiddenInList(), moment("receivedAt", "Came in at").asReadOnly().hiddenInList(),
                Field.of("problem", "What is wrong", Kind.LONG_TEXT).asRequired().searchable().hiddenInList(), Field.of("things", "What came with it", Kind.TAGS).hiddenInList(), whole("meter", "Distance or hours").hiddenInList(), Field.of("most", "We may go up to this price without asking", Kind.MONEY).hiddenInList(),
                Field.choice("warranty", "Who pays", "NONE", "The customer", "OURS", "Our warranty", "MAKER", "Warranty of the maker").asRequired().startingWith("NONE").hiddenInList(), Field.link("againId", "Comes back from repair", JOB).hiddenInList(), lng("found", "What we found and did. The customer reads this"),
                Field.lines("lines", "Work and parts, prices with tax", "repairs.job_line", Field.choice("kind", "Kind", "WORK", "Work", "PART", "Part", "OTHER", "Other").asRequired().startingWith("WORK"), Field.text("text", "What").asRequired(), Field.link("itemId", "Catalogue item", Catalogue.ITEM), Field.of("quantity", "How many", Kind.DECIMAL).asRequired().startingWith("1"), Field.of("price", "Price each", Kind.MONEY), tax(),
                        yes("free", "The warranty pays"), yes("optional", "An extra"), Field.choice("answer", "Customer", "OPEN", "Not asked", "YES", "Yes", "NO", "No").asReadOnly().startingWith("OPEN"), Field.of("lots", "Batch or serial numbers", Kind.TAGS), Field.link("faultId", "From the price list", FAULT).asReadOnly()),
                Field.of("total", "The customer pays", Kind.MONEY).asReadOnly(), Field.of("worth", "Worth with what the warranty pays", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("agreed", "Agreed price", Kind.MONEY).asReadOnly().hiddenInList(), moment("quotedAt", "Price sent at").asReadOnly().hiddenInList(), date("quoteUntil", "Price is good until").asReadOnly().hiddenInList(), moment("answeredAt", "Answered at").asReadOnly().hiddenInList(), Field.text("answeredBy", "Answered by").asReadOnly().hiddenInList(),
                Field.lines("checks", "How it looked, and what was tested", "repairs.job_check", Field.text("text", "What").asRequired(), Field.choice("before", "Before", LOOKS), Field.choice("after", "After", LOOKS), Field.text("note", "Note")),
                lng("advice", "Advice for the customer"), whole("warrantyDays", "Days of warranty. Left empty, as in the price list").hiddenInList(), date("warrantyUntil", "Our warranty until").asReadOnly().hiddenInList(), moment("readyAt", "Ready at").asReadOnly().hiddenInList(), moment("remindedAt", "Reminded at").asReadOnly().hiddenInList(), whole("reminders", "Reminders").asReadOnly().hiddenInList(), moment("returnedAt", "Given back at").asReadOnly().hiddenInList(), Field.text("givenTo", "Given to").asReadOnly().hiddenInList(),
                whole("stars", "Stars from the customer").asReadOnly().hiddenInList(), lng("starsText", "What the customer said").asReadOnly(), moment("movedAt", "In this state since").asReadOnly().hiddenInList(), yes("online", "Asked for online").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-number").beforeSave(rules::check).afterSave(rules::saved).beforeArchive(rules::checkArchive)
                .printed(r -> Bench.OVER.contains(r.text("state")) || r.is("state", "READY") ? "Repair" : "Receipt for your repair", r -> null, "note", "technicianId", "shelf", "priority", "movedAt", "reminders", "remindedAt", "online", "stars", "starsText", "worth", "state", "lines.itemId", "lines.answer", "lines.lots", "lines.faultId")
                .lockedWhen(r -> r.is("state", "READY") ? Optional.of("It is ready. Open it again to change it.") : Bench.OVER.contains(r.text("state")) ? Optional.of("This repair is over.") : Optional.empty())
                .action(step(JOB, "arrive", "It is here", false, access, r -> r.is("state", "BOOKED"), rules::arrive)).action(step(JOB, "quote", "Send the price", true, access, r -> Bench.ACTIVE.contains(r.text("state")) && !r.is("state", "QUOTED") && !r.lines("lines").isEmpty() && Bench.needsYes(r), rules::quote))
                .action(step(JOB, "ready", "It is repaired", true, access, r -> List.of("AGREED", "WORKING", "TESTING").contains(r.text("state")) && !Bench.needsYes(r), r -> rules.ready(r, "FIXED"))).action(step(JOB, "reopen", "Open it again", true, access, r -> r.is("state", "READY"), rules::reopen))
                .action(step(JOB, "remind", "Remind the customer", true, access, r -> r.is("state", "READY") || r.is("state", "QUOTED"), rules::remind)).action(step(JOB, "cancel", "Cancel", true, access, r -> r.is("state", "BOOKED"), rules::cancel));
    }
    @Bean
    RecordType shopRepairWork(Bench rules) {
        return new RecordType(WORK, "Time on a repair", "Time on repairs", "repairs.work", "name", auto(), Field.link("jobId", "Repair", JOB).asRequired(), Field.link("personId", "Who. Left empty, you", Field.MEMBER), moment("startedAt", "From. Left empty, now"), moment("endedAt", "Until. Empty while the clock runs"), whole("minutes", "Minutes"), Field.text("text", "What was done"))
                .sortedBy("-startedAt").beforeSave(rules::checkWork);
    }
    @Bean
    RecordType shopRepairLoan(Things rules, Access access) {
        return new RecordType(LOAN, "Lent to a customer", "Lent to customers", "repairs.loan", "name", auto(), Field.link("loanerId", "What", LOANER).asRequired(), Field.link("jobId", "While we repair", JOB).asRequired(), date("outOn", "From").startingWith("TODAY"), date("dueOn", "Back by"), Field.choice("state", "State", "OUT", "With the customer", "BACK", "Came back").asReadOnly(), date("backOn", "Came back on").asReadOnly(),
                Field.text("looked", "How it looked when it went"), Field.text("backLooked", "How it looked when it came back").asReadOnly().hiddenInList(), yes("damaged", "Came back damaged").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-outOn").beforeSave(rules::checkLoan).lockedWhen(r -> r.is("state", "BACK") ? Optional.of("This came back already.") : Optional.empty()).printed(r -> "Lent to a customer", r -> null, "note")
                .action(step(LOAN, "back", "Came back in order", true, access, r -> r.is("state", "OUT"), r -> rules.back(r, null, false))).action(step(LOAN, "damaged", "Came back damaged", true, access, r -> r.is("state", "OUT"), r -> rules.back(r, null, true)));
    }
}
