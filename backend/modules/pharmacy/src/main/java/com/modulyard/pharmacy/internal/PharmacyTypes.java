package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.RunningBillType;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Daily;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PharmacyTypes {

    static final String HEALTH = "pharmacy.health.see", CHECK = "pharmacy.fill.check", GIVE = "pharmacy.fill.give", MONEY = "pharmacy.money.change", BOOK = "pharmacy.register.see", WRITE = "pharmacy.register.write", REPORTS = "pharmacy.reports.see", SETTINGS = "pharmacy.settings.manage";
    private static final List<String> BASIS = List.of("contacts", "catalogue", "accounting");

    private static Field text(String name, String title) { return Field.text(name, title); }
    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field number(String name, String title) { return Field.of(name, title, Kind.DECIMAL); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field moment(String name, String title) { return Field.of(name, title, Kind.MOMENT).asReadOnly().hiddenInList(); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field file(String name, String title) { return Field.of(name, title, Kind.FILE).hiddenInList(); }
    private static Field no() { return Field.text("number", "Number").asReadOnly().searchable(); }
    private static Field person(String name, String title) { return Field.link(name, title, Field.MEMBER).asReadOnly().hiddenInList(); }
    private static Field substance(String title) { return Field.link("substanceId", title, SUBSTANCE).asRequired(); }
    private static Field note() { return lng("note", "Note for us"); }
    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }
    private static Predicate<Rec> in(String... states) { return r -> List.of(states).contains(r.text("state")); }

    @Bean static ModuleTables pharmacyTables() { return new ModuleTables("pharmacy", BASIS); }
    @Bean
    static PersonalData pharmacyPersonalData() {
        var mine = "t.patient_id IN (SELECT p.id FROM pharmacy.patient p WHERE p.contact_id = who.contact)";
        var inPatient = "t.parent_id IN (SELECT p.id FROM pharmacy.patient p WHERE p.contact_id = who.contact)";
        return new PersonalData(Place.of("Patient", "pharmacy.patient").where("t.contact_id = who.contact").erase("name = 'Erased'", "born_on", "conditions", "member_number", "note"), Place.of("Allergies", "pharmacy.patient_allergy").where(inPatient).erase("text"), Place.of("Medicines from elsewhere", "pharmacy.patient_takes").where(inPatient).erase("text"),
                Place.of("Prescriptions", "pharmacy.prescription").where("t.contact_id = who.contact").erase("note"), Place.of("Medicines handed out", "pharmacy.fill").where("t.contact_id = who.contact").erase("given_to", "proof", "signature", "note"), Place.of("Questions to the pharmacy", "pharmacy.request").where(mine).erase("name = 'Erased'", "text", "answer"),
                Place.of("Doctors", "pharmacy.prescriber").where("t.contact_id = who.contact").erase("phone", "email", "note"));
    }
    @Bean NumberSeries pharmacyPrescriptionNumbers() { return new NumberSeries("RX", "Prescriptions"); }
    @Bean NumberSeries pharmacyFillNumbers() { return new NumberSeries("FIL", "Medicines handed out"); }
    @Bean NumberSeries pharmacyClaimNumbers() { return new NumberSeries("CLA", "Claims to insurers"); }
    @Bean
    ModuleManifest pharmacyManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(HEALTH, "See allergies, illnesses and other medicines of patients", false, Staff.NOTHING), new Permission(CHECK, "Check medicines as the pharmacist, and hand out controlled ones", false, Staff.NOTHING), new Permission(GIVE, "Hand out medicines that were checked", false, Staff.NOTHING),
                new Permission(MONEY, "Change prices, and take payments for medicines", false, Staff.NOTHING), new Permission(BOOK, "See the book of controlled medicines", false, Staff.NOTHING), new Permission(WRITE, "Write in the book of controlled medicines", false, Staff.NOTHING),
                new Permission(REPORTS, "See the reports of the pharmacy", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings of the pharmacy", false, Staff.NOTHING)));
        // Who takes which medicine is nobody's business until somebody is given the right.
        for (var key : List.of(PRESCRIPTION, FILL, PATIENT, REQUEST, CLAIM, MEDICINE, PRESCRIBER, PLAN, SUBSTANCE, INTERACTION, FRIDGE)) for (var type : types) if (type.key().equals(key)) for (var p : type.permissions()) all.add(p.forStaff(Staff.NOTHING));
        return new ModuleManifest("pharmacy", "Pharmacy", BASIS, all);
    }
    @Bean RunningBillType pharmacyFillBill() { return new RunningBillType(FILL, "Medicines", MONEY, MONEY, MONEY, null, r -> r.is("state", "CANCELLED") ? "This was cancelled." : r.is("state", "PREPARING") ? "The pharmacist has to check this first." : null, null); }
    @Bean Daily pharmacyMorning(Counter counter) { return counter::remind; }

    // ---- medicines

    @Bean
    RecordType pharmacySubstance() {
        return RecordType.forSetUp(SUBSTANCE, "Substance", "Substances", "pharmacy.substance", "name", text("name", "Name").asRequired().searchable(), text("family", "Family. An allergy to one counts for the whole family"), note()).sortedBy("name");
    }
    @Bean
    RecordType pharmacyInteraction(Care rules) {
        return RecordType.forSetUp(INTERACTION, "Not together", "Not together", "pharmacy.interaction", "name", text("name", "Which").asReadOnly().searchable(), Field.link("firstId", "Substance", SUBSTANCE).asRequired().hiddenInList(), Field.link("secondId", "With", SUBSTANCE).asRequired().hiddenInList(),
                Field.choice("severity", "How serious", "AVOID", "Do not give together", "CARE", "Take care").asRequired().startingWith("CARE"), Field.of("text", "What happens, and what to do", Kind.LONG_TEXT).asRequired(), text("source", "Where this is written").hiddenInList()).sortedBy("name").beforeSave(rules::checkInteraction);
    }
    @Bean
    RecordType pharmacyMedicine(Care rules) {
        return RecordType.forSetUp(MEDICINE, "Medicine", "Medicines", "pharmacy.medicine", "name", text("name", "Name").asReadOnly().searchable(), Field.link("itemId", "Item in the catalogue", Catalogue.ITEM).asRequired().hiddenInList(),
                Field.choice("supply", "Who may get it", "FREE", "Anybody", "PHARMACIST", "After a word with the pharmacist", "PRESCRIPTION", "Only with a prescription").asRequired().startingWith("PRESCRIPTION"), yes("controlled", "Controlled: each one is written in the book"), yes("cold", "Has to stay cold"), text("form", "Form, such as tablet or syrup"), text("strength", "Strength, such as 500 mg"),
                Field.lines("lines", "What works in it", "pharmacy.medicine_substance", substance("Substance"), text("amount", "Amount, such as 500 mg")), whole("minAge", "From which age").hiddenInList(), number("most", "At most so many at once without a prescription").hiddenInList(), text("usualDose", "Usual dose").hiddenInList(), text("warnings", "Printed on the label, such as May make you sleepy").hiddenInList(),
                text("place", "Where it lies").hiddenInList(), file("leaflet", "Leaflet"), note()).sortedBy("name").beforeSave(rules::checkMedicine);
    }
    @Bean
    RecordType pharmacyPlan(Care rules) {
        return RecordType.forSetUp(PLAN, "Insurer", "Insurers", "pharmacy.plan", "name", text("name", "Name").asRequired().searchable(), Field.link("contactId", "Who gets the invoice", Contacts.CONTACT).asRequired(), number("patientPercent", "The patient pays, in %").asRequired().startingWith("0"), money("patientFixed", "And each time this amount").asRequired().startingWith("0"),
                yes("everything", "Pays for every medicine that is not in the list below").startingWith("true"), Field.lines("lines", "Rules for single medicines", "pharmacy.plan_line", Field.link("medicineId", "Medicine", MEDICINE).asRequired(), yes("covered", "Is paid").startingWith("true"), money("most", "Pays at most for one"), number("patientPercent", "The patient pays, in %")),
                whole("claimDays", "Send a claim after so many days").hiddenInList().asRequired().startingWith("30"), note()).sortedBy("name").beforeSave(rules::checkPlan);
    }
    @Bean
    RecordType pharmacyPrescriber() {
        return RecordType.forSetUp(PRESCRIBER, "Doctor", "Doctors", "pharmacy.prescriber", "name", text("name", "Name").asRequired().searchable(), text("licence", "Licence number").searchable(), text("practice", "Practice or hospital").searchable(), Field.of("phone", "Phone", Kind.PHONE), Field.of("email", "Email", Kind.EMAIL).hiddenInList(), Field.link("contactId", "Contact", Contacts.CONTACT).hiddenInList(), note()).sortedBy("name");
    }
    @Bean
    RecordType pharmacyFridge(Care rules) {
        return RecordType.forSetUp(FRIDGE, "Fridge", "Fridges", "pharmacy.fridge", "name", text("name", "Name").asRequired().searchable(), number("lowest", "Lowest, in °C").asRequired().startingWith("2"), number("highest", "Highest, in °C").asRequired().startingWith("8"), whole("everyHours", "Read it every so many hours").asRequired().startingWith("24"), note()).sortedBy("name").beforeSave(rules::checkFridge);
    }

    // ---- people and prescriptions

    @Bean
    RecordType pharmacyPatient(Care rules) {
        return new RecordType(PATIENT, "Patient", "Patients", "pharmacy.patient", "name", text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Contact", Contacts.CONTACT).asRequired().hiddenInList(), date("bornOn", "Born on"),
                yes("noAllergies", "We asked: no allergies").hiddenInList().sensitive(HEALTH), Field.lines("allergies", "Allergies", "pharmacy.patient_allergy", substance("Substance"), text("text", "What happens")).sensitive(HEALTH), Field.lines("takes", "Medicines from elsewhere", "pharmacy.patient_takes", substance("Substance"), text("text", "How much, and since when")).sensitive(HEALTH),
                lng("conditions", "Illnesses and what else matters").sensitive(HEALTH), Field.link("planId", "Insurer", PLAN), text("memberNumber", "Number of the member").hiddenInList().searchable(), yes("remind", "Remind them when a medicine is used up").hiddenInList().startingWith("true"), note()).sortedBy("name").beforeSave(rules::checkPatient).afterSave(rules::savedPatient);
    }
    @Bean
    RecordType pharmacyPrescription(Counter rules, Access access) {
        return new RecordType(PRESCRIPTION, "Prescription", "Prescriptions", "pharmacy.prescription", "number", no(), Field.link("patientId", "Patient", PATIENT).asRequired(), Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly().hiddenInList(), Field.link("prescriberId", "Doctor", PRESCRIBER).asRequired(), date("date", "Written on").asRequired().startingWith("TODAY"),
                date("validUntil", "Valid until. Left empty, as usual"), Field.choice("state", "State", "OPEN", "Can be used", "DONE", "Used up", "CANCELLED", "Cancelled").asReadOnly(), Field.link("planId", "Insurer. Left empty, that of the patient", PLAN).hiddenInList(), text("outsideNumber", "Number on the paper").searchable().hiddenInList(), file("paper", "Photo or scan"),
                Field.lines("lines", "Medicines", "pharmacy.prescription_line", Field.link("medicineId", "Medicine", MEDICINE).asRequired(), number("quantity", "How many each time").asRequired(), text("dose", "How to take it").asRequired(), whole("days", "Is enough for so many days"), whole("refills", "How often again").startingWith("0"), yes("noSwap", "No other medicine instead"), number("used", "Handed out").asReadOnly()),
                date("nextOn", "Used up around").asReadOnly(), note()).sortedBy("-number").beforeSave(rules::check).beforeArchive(rules::checkArchive)
                .lockedWhen(r -> r.is("state", "CANCELLED") ? Optional.of("This prescription was cancelled.") : r.id() != null && rules.started(r) ? Optional.of("Something was handed out already, so it stays as the doctor wrote it.") : Optional.empty())
                .action(step(PRESCRIPTION, "cancel", "Cancel it", true, access, in("OPEN"), rules::cancelRx));
    }
    @Bean
    RecordType pharmacyFill(Counter rules, Access access) {
        return new RecordType(FILL, "Medicines to hand out", "Medicines to hand out", "pharmacy.fill", "number", no(), Field.link("patientId", "Patient", PATIENT).asReadOnly(), Field.link("prescriptionId", "Prescription", PRESCRIPTION).asReadOnly(), Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly().hiddenInList(), date("date", "Day").asReadOnly(),
                Field.choice("state", "State", "PREPARING", "Being made ready", "READY", "Lies ready", "GIVEN", "Handed out", "CANCELLED", "Cancelled").asReadOnly(),
                Field.lines("lines", "Medicines", "pharmacy.fill_line", Field.link("medicineId", "Medicine", MEDICINE).asReadOnly(), number("quantity", "How many").asReadOnly(), text("dose", "How to take it").asReadOnly(), whole("days", "Days").asReadOnly(), Field.of("lots", "Batches", Kind.TAGS).asReadOnly(), money("price", "Price of one").asReadOnly(), money("patientPays", "Patient pays").asReadOnly(), money("planPays", "Insurer pays").asReadOnly(), Field.of("rxLineId", "Line", Kind.TEXT).asReadOnly()),
                money("total", "Price").asReadOnly(), money("patientPays", "Patient pays").asReadOnly(), money("planPays", "Insurer pays").asReadOnly().hiddenInList(), Field.link("planId", "Insurer", PLAN).asReadOnly().hiddenInList(), Field.link("claimId", "Claim", CLAIM).asReadOnly().hiddenInList(), text("refusedWhy", "Why the insurer did not pay").asReadOnly().hiddenInList(),
                person("preparedBy", "Prepared by"), person("checkedBy", "Checked by"), moment("checkedAt", "Checked at"), person("givenBy", "Handed out by"), moment("givenAt", "Handed out at"), text("givenTo", "Handed out to").asReadOnly().hiddenInList(), text("proof", "They showed").asReadOnly().hiddenInList(), yes("explained", "It was explained").asReadOnly().hiddenInList(), lng("signature", "Signature").asReadOnly(), note())
                .sortedBy("-number").createdBySystem().beforeArchive(r -> { if (!List.of("GIVEN", "CANCELLED").contains(r.text("state"))) throw com.modulyard.platform.Problem.conflict("Hand it out or cancel it first."); })
                .printed(r -> "Medicines", r -> null, "note", "signature", "preparedBy", "checkedBy", "givenBy", "refusedWhy", "claimId", "lines.rxLineId", "ownerId")
                .action(new Action("check", "Everything is right", CHECK, true, in("PREPARING"), r -> rules.checked(rules.hold(FILL, r.id())))).action(new Action("open", "Open it again", CHECK, true, in("READY"), r -> rules.reopen(rules.hold(FILL, r.id()))))
                .action(step(FILL, "cancel", "Cancel it", true, access, in("PREPARING", "READY"), r -> rules.cancel(rules.hold(FILL, r.id())))).action(new Action("notGiven", "It was not handed out", CHECK, true, in("GIVEN"), r -> rules.notGiven(rules.hold(FILL, r.id()))));
    }
    @Bean
    RecordType pharmacyClaim(Claims rules, Access access) {
        return new RecordType(CLAIM, "Claim", "Claims", "pharmacy.claim", "number", no(), Field.link("planId", "Insurer", PLAN).asReadOnly(), date("until", "Handed out until").asReadOnly(), Field.choice("state", "State", "OPEN", "Open", "SENT", "Sent", "CANCELLED", "Cancelled").asReadOnly(), whole("fills", "How many").asReadOnly(), money("total", "Amount").asReadOnly(),
                moment("sentAt", "Sent at"), Field.link("invoiceId", "Invoice", Accounting.INVOICE).asReadOnly().hiddenInList(), note()).sortedBy("-number").createdBySystem().beforeArchive(r -> { if (r.is("state", "OPEN")) throw com.modulyard.platform.Problem.conflict("Send it or cancel it first."); })
                .action(step(CLAIM, "send", "Send, and start the invoice", true, access, in("OPEN"), rules::send)).action(step(CLAIM, "cancel", "Cancel it", true, access, in("OPEN"), rules::cancel));
    }
    @Bean
    RecordType pharmacyRequest() {
        return new RecordType(REQUEST, "Question of a patient", "Questions of patients", "pharmacy.request", "name", text("name", "About").asReadOnly().searchable(), Field.link("patientId", "Patient", PATIENT).asReadOnly(), Field.link("prescriptionId", "Prescription", PRESCRIPTION).asReadOnly(), lng("text", "What they wrote").asReadOnly(),
                Field.choice("state", "State", "NEW", "New", "DONE", "Done").asReadOnly(), lng("answer", "Our answer").asReadOnly(), Field.link("fillId", "Made ready", FILL).asReadOnly().hiddenInList()).sortedBy("state").createdBySystem();
    }
}
