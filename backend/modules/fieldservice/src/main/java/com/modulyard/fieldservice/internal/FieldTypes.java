package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.FieldService.*;

import com.modulyard.accounting.RunningBillType;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class FieldTypes {

    static final String REPORTS = "fieldservice.reports.see", SETTINGS = "fieldservice.settings.manage", MONEY = "fieldservice.money.record";
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable(), NOTE = lng("note", "Note for us");

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field moment(String name, String title) { return Field.of(name, title, Kind.MOMENT); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field tax() { return Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP); }
    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }

    @Bean static ModuleTables fieldServiceTables() { return new ModuleTables("fieldservice", List.of("contacts", "catalogue", "accounting")); }
    @Bean
    static PersonalData fieldServicePersonalData() {
        var mine = "t.visit_id IN (SELECT v.id FROM fieldservice.visit v WHERE v.contact_id = who.contact)";
        return new PersonalData(
                Place.of("Messages about a visit", "fieldservice.event").where(mine).delete(), Place.of("Photos of a visit", "fieldservice.photo").where(mine).delete(), Place.of("Page of a visit", "fieldservice.page_key").where(mine).delete(),
                Place.of("Visits", "fieldservice.visit").where("t.contact_id = who.contact").erase("problem", "found", "advice", "note", "answered_by", "signed_by", "stars_text", "cancelled_why").busyWhen("t.state NOT IN ('DONE', 'CANCELLED')", "A visit to this person is still open."),
                Place.of("Service plans", "fieldservice.plan").where("t.contact_id = who.contact").erase("note").busyWhen("t.state <> 'ENDED'", "This person has a service plan."),
                Place.of("What stands at customers", "fieldservice.equipment").where("t.site_id IN (SELECT s.id FROM fieldservice.site s WHERE s.contact_id = who.contact)").erase("spot", "serial", "note", "photo"),
                Place.of("Places of customers", "fieldservice.site").where("t.contact_id = who.contact").erase("name = 'Erased'", "address = 'Erased'", "area", "person", "phone", "access", "lat", "lng", "note"));
    }
    @Bean NumberSeries fieldServiceVisitNumbers() { return new NumberSeries("FSV", "Visits of field service"); }
    @Bean NumberSeries fieldServicePlanNumbers() { return new NumberSeries("PLAN", "Service plans"); }
    @Bean
    ModuleManifest fieldServiceManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(Visits.DESK, "Plan visits, send prices and talk with customers", false), new Permission(Visits.WORKING, "Do the visits: say that they are on the way, use the checklist, take parts and finish", false),
                new Permission(MONEY, "Take payments, add charges and make invoices for visits", false, Staff.NOTHING), new Permission(REPORTS, "See the reports of field service", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings of field service", false, Staff.NOTHING)));
        for (var key : List.of(VISIT, SITE, EQUIPMENT, PLAN, WORKER, KIND)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("fieldservice", "Field service", List.of("contacts", "catalogue", "accounting"), all);
    }
    @Bean RunningBillType fieldServiceVisitBill() { return new RunningBillType(VISIT, "Visit", MONEY, MONEY, MONEY, r -> r.number("total"), r -> r.is("state", "CANCELLED") ? "This visit was cancelled." : null, null); }
    @Bean RunningBillType fieldServicePlanBill() { return new RunningBillType(PLAN, "Service plan", MONEY, MONEY, MONEY, r -> null, r -> null, null); }

    // ---- set up

    @Bean
    RecordType fieldServiceKind(Places rules) {
        return RecordType.forSetUp(KIND, "Kind of visit", "Kinds of visits", "fieldservice.kind", "name", NAME, whole("minutes", "Minutes it takes").asRequired().startingWith("60"), money("price", "Price, with tax").asRequired().startingWith("0"), money("hourPrice", "And for each hour of work, with tax"), tax().hiddenInList(), Field.link("itemId", "Catalogue item of the work", Catalogue.ITEM).hiddenInList(),
                        Field.of("skills", "Who goes needs these skills", Kind.TAGS), lng("about", "About it. Customers read this"), yes("open", "Customers can ask for it online").startingWith("true"), whole("place", "Place in the list").startingWith("0").hiddenInList(),
                        Field.lines("checks", "What is done and checked", "fieldservice.kind_check", Field.text("text", "What").asRequired(), yes("must", "Must be answered")))
                .sortedBy("place").beforeSave(rules::checkKind);
    }
    @Bean
    RecordType fieldServiceWorker(Places rules, ObjectProvider<Goods> goods) {
        var fields = new ArrayList<Field>(List.of(Field.text("name", "Name. Left empty, as they sign in").searchable(), Field.link("personId", "Who", Field.MEMBER).asRequired(), Field.of("skills", "Skills", Kind.TAGS), Field.text("area", "Area they work in"), Field.text("starts", "Begins at").asRequired().startingWith("08:00"), Field.text("ends", "Ends at").asRequired().startingWith("17:00"),
                Field.of("days", "Days, such as MON TUE. Left empty, Monday to Friday", Kind.TAGS).hiddenInList(), Field.text("plate", "Number plate of the van").hiddenInList(), NOTE));
        if (goods.getIfAvailable() != null) fields.add(Field.link("warehouseId", "Parts come from this van or warehouse", goods.getObject().placeType()).hiddenInList());
        return RecordType.forSetUp(WORKER, "Technician", "Technicians", "fieldservice.worker", "name", fields.toArray(Field[]::new)).sortedBy("name").beforeSave(rules::checkWorker).beforeArchive(rules::archiveWorker);
    }

    // ---- where we go

    @Bean
    RecordType fieldServiceSite(Places rules) {
        return new RecordType(SITE, "Place of a customer", "Places of customers", "fieldservice.site", "name", Field.text("name", "Name. Left empty, the name of the customer").searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(), Field.of("address", "Address. Left empty, that of the customer", Kind.LONG_TEXT).searchable(), Field.text("area", "Area"), Field.text("person", "Whom to ask for").hiddenInList(), Field.of("phone", "Phone there", Kind.PHONE).hiddenInList(),
                lng("access", "How to get in, such as gate, parking and keys"), Field.of("lat", "On the map: latitude", Kind.DECIMAL).hiddenInList(), Field.of("lng", "On the map: longitude", Kind.DECIMAL).hiddenInList(), NOTE)
                .sortedBy("name").beforeSave(rules::checkSite).beforeArchive(rules::archiveSite);
    }
    @Bean
    RecordType fieldServiceEquipment(Places rules) {
        return new RecordType(EQUIPMENT, "Equipment of a customer", "Equipment of customers", "fieldservice.equipment", "name", NAME, Field.link("siteId", "Stands at", SITE).asRequired(), Field.text("spot", "Where exactly"), Field.text("brand", "Brand").searchable(), Field.text("model", "Model").searchable(), Field.text("serial", "Serial number").searchable(), date("installedOn", "Installed on"), date("warrantyUntil", "Warranty of the maker until"), date("servicedOn", "Last visit").asReadOnly(),
                Field.of("photo", "Photo", Kind.FILE).hiddenInList(), NOTE).sortedBy("name").beforeArchive(rules::archiveEquipment);
    }
    @Bean
    RecordType fieldServicePlan(Plans rules, Access access) {
        return new RecordType(PLAN, "Service plan", "Service plans", "fieldservice.plan", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("contactId", "Customer. Left empty, that of the place", Contacts.CONTACT), Field.link("siteId", "Place", SITE).asRequired(), Field.link("equipmentId", "Equipment", EQUIPMENT), Field.link("kindId", "Kind of visit", KIND).asRequired(), Field.link("workerId", "Usually goes", WORKER).hiddenInList(),
                Field.choice("state", "State", "ACTIVE", "Runs", "PAUSED", "Paused", "ENDED", "Ended").asReadOnly(), date("startsOn", "Begins on").asRequired().startingWith("TODAY").hiddenInList(), date("endsOn", "Ends on"), whole("everyMonths", "A visit every so many months").asRequired().startingWith("12"), date("nextOn", "Next visit on. Left empty, the first day"), money("price", "Price each time it is charged, with tax").asRequired().startingWith("0"), tax().hiddenInList(),
                whole("billMonths", "Charged every so many months").asRequired().startingWith("12").hiddenInList(), date("billOn", "Next charge on").asReadOnly(), yes("partsFree", "Parts are in the price").hiddenInList(), yes("callsFree", "Other visits to this place are in the price too").hiddenInList(), NOTE)
                .sortedBy("number").beforeSave(rules::check).afterSave(rules::saved).printed(r -> "Service plan", r -> null, "note")
                .lockedWhen(r -> r.is("state", "ENDED") ? Optional.of("This plan has ended.") : Optional.empty())
                .action(step(PLAN, "pause", "Pause", true, access, r -> r.is("state", "ACTIVE"), r -> rules.turn(r, "PAUSED"))).action(step(PLAN, "resume", "Go on", false, access, r -> r.is("state", "PAUSED"), r -> rules.turn(r, "ACTIVE"))).action(step(PLAN, "end", "End the plan", true, access, r -> !r.is("state", "ENDED"), r -> rules.turn(r, "ENDED")));
    }

    // ---- the work

    @Bean
    RecordType fieldServiceVisit(Visits rules, Access access) {
        return new RecordType(VISIT, "Visit", "Visits", "fieldservice.visit", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("contactId", "Customer. Left empty, that of the place", Contacts.CONTACT), Field.link("siteId", "Place", SITE).asRequired(), Field.link("equipmentId", "Equipment", EQUIPMENT), Field.link("kindId", "Kind of visit", KIND).asRequired(),
                Field.choice("state", "State", "ASKED", "To be planned", "PLANNED", "Planned", "ON_WAY", "On the way", "WORKING", "At work", "DONE", "Done", "CANCELLED", "Cancelled").asReadOnly(), Field.choice("priority", "How urgent", "NORMAL", "Normal", "SOON", "Soon", "NOW", "Now").asRequired().startingWith("NORMAL"), Field.of("problem", "What is it about", Kind.LONG_TEXT).searchable().hiddenInList(),
                Field.link("workerId", "Who goes", WORKER), moment("startsAt", "Begins at"), whole("minutes", "Minutes. Left empty, as usual").hiddenInList(), date("wishOn", "The customer would like").hiddenInList(), Field.choice("wishPart", "Time of the day", "ANY", "Any time", "MORNING", "Morning", "AFTERNOON", "Afternoon").hiddenInList(), date("dueOn", "Has to be done by").hiddenInList(),
                Field.choice("pays", "Who pays", "CUSTOMER", "The customer", "PLAN", "The service plan", "WARRANTY", "Our warranty").asRequired().startingWith("CUSTOMER").hiddenInList(), Field.link("planId", "Service plan", PLAN).hiddenInList(), Field.link("againId", "After visit", VISIT).asReadOnly().hiddenInList(), money("most", "We may go up to this price without asking").hiddenInList(),
                Field.lines("lines", "Work and parts, prices with tax", "fieldservice.visit_line", Field.choice("kind", "Kind", "WORK", "Work", "PART", "Part", "TIME", "Time", "OTHER", "Other").asRequired().startingWith("WORK"), Field.text("text", "What").asRequired(), Field.link("itemId", "Catalogue item", Catalogue.ITEM), Field.of("quantity", "How many", Kind.DECIMAL).asRequired().startingWith("1"), money("price", "Price each"), tax(), yes("free", "The customer does not pay it"), Field.of("lots", "Batch or serial numbers", Kind.TAGS)),
                money("total", "The customer pays").asReadOnly(), money("worth", "Worth with what is free").asReadOnly().hiddenInList(), money("agreed", "Agreed price").asReadOnly().hiddenInList(), moment("quotedAt", "Price sent at").asReadOnly().hiddenInList(), moment("answeredAt", "Answered at").asReadOnly().hiddenInList(), Field.text("answeredBy", "Answered by").asReadOnly().hiddenInList(),
                Field.lines("checks", "What is done and checked", "fieldservice.visit_check", Field.text("text", "What").asRequired(), yes("must", "Must be answered"), Field.choice("result", "Result", "GOOD", "Good", "BAD", "Not good", "NONE", "Does not apply"), Field.text("note", "Note")),
                lng("found", "What we found and did. The customer reads this"), lng("advice", "Advice for the customer"), Field.choice("outcome", "How it ended", "FIXED", "Finished", "AGAIN", "We come again", "NOT_FIXED", "Could not be done", "NOBODY", "Nobody was there").asReadOnly().hiddenInList(), moment("wayAt", "On the way at").asReadOnly().hiddenInList(), moment("arrivedAt", "Began at").asReadOnly().hiddenInList(), moment("doneAt", "Done at").asReadOnly().hiddenInList(),
                whole("pauseMinutes", "Minutes of pause").asReadOnly().hiddenInList(), whole("worked", "Minutes of work").asReadOnly().hiddenInList(), Field.text("signedBy", "Signed by").asReadOnly().hiddenInList(), date("warrantyUntil", "Our warranty until").asReadOnly().hiddenInList(), whole("stars", "Stars from the customer").asReadOnly().hiddenInList(), lng("starsText", "What the customer said").asReadOnly(), yes("online", "Asked for online").asReadOnly().hiddenInList(), Field.text("cancelledWhy", "Why it was cancelled").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-number").beforeSave(rules::check).afterSave(rules::saved).beforeArchive(rules::checkArchive)
                .printed(r -> r.is("state", "DONE") ? "Report of our visit" : "Visit", r -> null, "note", "priority", "wishOn", "wishPart", "dueOn", "online", "stars", "starsText", "worth", "state", "lines.itemId", "lines.lots", "checks.must", "againId")
                .lockedWhen(r -> r.is("state", "DONE") ? Optional.of("This visit is done. Open it again to change it.") : r.is("state", "CANCELLED") ? Optional.of("This visit was cancelled.") : Optional.empty())
                .action(step(VISIT, "quote", "Send the price", true, access, r -> Visits.OPEN.contains(r.text("state")) && Visits.needsYes(r), rules::quote)).action(step(VISIT, "reopen", "Open it again", true, access, r -> r.is("state", "DONE"), rules::reopen))
                .action(step(VISIT, "restore", "Plan it again", false, access, r -> r.is("state", "CANCELLED"), rules::restore));
    }
}
