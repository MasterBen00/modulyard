package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;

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
import com.modulyard.repairs.Repairs;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GarageTypes {

    static final String PLAN = "garage.plan.work", FLOOR = "garage.floor.work", DESK = "garage.desk.work", MONEY = "garage.money.record", REPORTS = "garage.reports.see", SETTINGS = "garage.settings.manage";
    private static final String[] FUELS = {"PETROL", "Petrol", "DIESEL", "Diesel", "HYBRID", "Hybrid", "PLUG_IN", "Plug-in hybrid", "ELECTRIC", "Electric", "GAS", "Gas", "OTHER", "Other"}, GEARS = {"MANUAL", "Manual", "AUTOMATIC", "Automatic"};
    static final String[] COLOURS = {"GREEN", "In order", "AMBER", "Soon", "RED", "Now", "NONE", "Not looked at"};

    private static Field name(String title) { return Field.text("name", title).asRequired().searchable(); }
    private static Field note() { return lng("note", "Note for us"); }
    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field number(String name, String title) { return Field.of(name, title, Kind.DECIMAL); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field moment(String name, String title) { return Field.of(name, title, Kind.MOMENT); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field car() { return Field.link("deviceId", "Car", Repairs.DEVICE).asRequired(); }
    private static Field series() { return Field.text("number", "Number").asReadOnly().searchable(); }
    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) { return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); }); }

    @Bean static ModuleTables garageTables() { return new ModuleTables("garage", List.of("contacts", "catalogue", "accounting", "repairs")); }
    @Bean
    static PersonalData garagePersonalData() {
        var mine = "t.device_id IN (SELECT d.id FROM repairs.device d WHERE d.contact_id = who.contact)";
        return new PersonalData(
                Place.of("Photos of the check of a car", "garage.check_photo").where("t.check_id IN (SELECT c.id FROM garage.check_up c JOIN repairs.device d ON d.id = c.device_id WHERE d.contact_id = who.contact)").delete(),
                Place.of("Checks of cars", "garage.check_up").where(mine).erase("answered_by", "text"),
                Place.of("Work put off", "garage.later").where(mine).erase("told", "note"),
                Place.of("Tyres we keep", "garage.tyres").where(mine).erase("note").busyWhen("t.state = 'STORED'", "Tyres of this person are still here."),
                Place.of("Files of cars", "garage.vehicle").where(mine).erase("name = 'Erased'", "wheel_lock", "note"),
                Place.of("Courtesy cars", "garage.drive").where("t.contact_id = who.contact").erase("driver", "licence", "licence_until", "signature", "note").busyWhen("t.state = 'OUT'", "This person still has one of our cars."));
    }
    @Bean NumberSeries garageCheckNumbers() { return new NumberSeries("CHK", "Checks of cars"); }
    @Bean NumberSeries garageTyreNumbers() { return new NumberSeries("TYR", "Tyres we keep"); }
    @Bean NumberSeries garageDriveNumbers() { return new NumberSeries("CCR", "Courtesy cars"); }
    @Bean
    ModuleManifest garageManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(PLAN, "Plan which car stands on which lift", false), new Permission(FLOOR, "Check cars and change tyres", false), new Permission(DESK, "Answer for customers, ask them to come, and hand over courtesy cars", false),
                new Permission(MONEY, "Take payments and make invoices for courtesy cars", false, Staff.NOTHING), new Permission(REPORTS, "See the reports of the workshop", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings of the workshop", false, Staff.NOTHING)));
        for (var key : List.of(VEHICLE, CHECK, LATER, TYRES, DRIVE, COURTESY, BAY, SHEET)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("garage", "Car workshop", List.of("contacts", "catalogue", "accounting", "repairs"), all);
    }
    @Bean RunningBillType garageDriveBill() { return new RunningBillType(DRIVE, "Courtesy car", MONEY, MONEY, MONEY, r -> r.number("total"), r -> r.is("state", "CANCELLED") ? "This was cancelled." : null, null); }

    // ---- set up

    @Bean
    RecordType garageBay(DSLContext db) {
        return RecordType.forSetUp(BAY, "Lift or place", "Lifts and places", "garage.bay", "name", name("Name"), Field.choice("kind", "Kind", "LIFT", "Lift", "FLOOR", "Place on the floor", "TYRES", "Tyres", "ALIGN", "Wheel alignment", "TEST", "Inspection", "PAINT", "Paint", "OUTSIDE", "Outside").asRequired().startingWith("LIFT"),
                        yes("online", "People can book it online").startingWith("true"), yes("outOfUse", "Out of use"), whole("place", "Place in the list").startingWith("0").hiddenInList(), note())
                .sortedBy("place").beforeArchive(r -> { if (db.fetchOne("SELECT 1 FROM garage.slot WHERE bay_id = ?::uuid AND ends_at > now() LIMIT 1", r.id()) != null) throw Problem.conflict("Cars are planned here. Move them first."); });
    }
    @Bean
    RecordType garageSheet(Checks rules) {
        return RecordType.forSetUp(SHEET, "What is checked", "What is checked", "garage.sheet", "name", name("Name"), yes("usual", "Used when nothing else is chosen"),
                        Field.lines("lines", "Lines", "garage.sheet_line", Field.text("area", "Part of the car").asRequired(), Field.text("text", "What").asRequired(), Field.text("unit", "Measured in, such as mm"), number("amber", "Soon from"), number("red", "Now from"), Field.link("faultId", "Price for it", Repairs.FAULT)))
                .sortedBy("name").beforeSave(rules::checkSheet);
    }
    @Bean
    RecordType garageCourtesy(Drives rules) {
        return RecordType.forSetUp(COURTESY, "Courtesy car", "Courtesy cars", "garage.courtesy", "name", name("Name, such as brand and model"), Field.text("plate", "Number plate").asRequired().searchable(), Field.choice("fuel", "Runs on", FUELS), Field.choice("gearbox", "Gearbox", GEARS), whole("meter", "Distance"), whole("fuelNow", "Fuel in eighths. 8 is full").startingWith("8"),
                        date("testOn", "Inspection until"), date("insuredUntil", "Insured until"), yes("outOfUse", "Out of use"), money("dayPrice", "Price for a day, with tax").hiddenInList(), whole("freeDistance", "Free distance for each day").hiddenInList(), money("distancePrice", "Price for each more, with tax").hiddenInList(), money("fuelPrice", "Price for each missing eighth, with tax").hiddenInList(),
                        Field.link("itemId", "Catalogue item on the invoice", Catalogue.ITEM).hiddenInList(), lng("damage", "Damage that is there already"), Field.of("photo", "Photo", Kind.FILE).hiddenInList(), note())
                .sortedBy("name").beforeSave(rules::checkCar).beforeArchive(rules::archiveCar);
    }

    // ---- cars

    @Bean
    RecordType garageVehicle(Cars rules) {
        return new RecordType(VEHICLE, "Car file", "Car files", "garage.vehicle", "name", Field.text("name", "Name").asReadOnly().searchable(), car(), Field.choice("fuel", "Runs on", FUELS), Field.choice("gearbox", "Gearbox", GEARS), Field.text("engine", "Engine, with its code").searchable(), whole("powerKw", "Power in kW").hiddenInList(), date("registeredOn", "First registered").hiddenInList(),
                Field.text("tyreSize", "Size of the tyres"), number("pressureFront", "Pressure in front, bar").hiddenInList(), number("pressureRear", "Pressure behind, bar").hiddenInList(), whole("wheelTorque", "Wheel bolts, Nm").hiddenInList(), Field.text("wheelLock", "Where the key for the wheel lock is").hiddenInList(),
                Field.text("oil", "Oil").hiddenInList(), number("oilLitres", "Litres of oil").hiddenInList(), Field.text("coolant", "Coolant").hiddenInList(),
                Field.lines("dates", "Days that must not be missed", "garage.vehicle_date", Field.text("text", "What").asRequired(), date("onDate", "On"), whole("everyMonths", "Again after so many months"), whole("atMeter", "Or at this distance"), whole("everyMeter", "And again after"), date("toldFor", "Told for").asReadOnly()), note())
                .sortedBy("name").beforeSave(rules::check);
    }
    @Bean
    RecordType garageCheckUp(Checks rules, Access access) {
        return new RecordType(CHECK, "Check of a car", "Checks of cars", "garage.check_up", "number", series(), Field.link("jobId", "Repair", Repairs.JOB).asRequired(), Field.link("deviceId", "Car", Repairs.DEVICE).asReadOnly(), Field.choice("state", "State", "OPEN", "Being checked", "SENT", "Waits for the owner", "ANSWERED", "Finished").asReadOnly(), Field.link("personId", "Checked by", Field.MEMBER).asReadOnly(), whole("meter", "Distance").asReadOnly().hiddenInList(),
                whole("red", "Now").asReadOnly(), whole("amber", "Soon").asReadOnly(), money("offered", "Offered").asReadOnly(), money("sold", "The owner said yes to").asReadOnly(), Field.of("text", "A word to the owner", Kind.LONG_TEXT).asReadOnly().hiddenInList(),
                Field.lines("lines", "Lines", "garage.check_line", Field.text("area", "Part of the car").asReadOnly(), Field.text("text", "What").asReadOnly(), Field.text("unit", "Measured in").asReadOnly(), number("amber", "Soon from").asReadOnly(), number("red", "Now from").asReadOnly(), number("value", "Value").asReadOnly(), Field.choice("colour", "Colour", COLOURS).asReadOnly(), Field.text("note", "Note").asReadOnly(), Field.link("faultId", "Price for it", Repairs.FAULT).asReadOnly(), money("price", "Price, with tax").asReadOnly(), Field.choice("answer", "Answer", "YES", "Yes", "LATER", "Later", "NO", "No").asReadOnly()),
                moment("sentAt", "Sent at").asReadOnly().hiddenInList(), moment("answeredAt", "Answered at").asReadOnly().hiddenInList(), Field.text("answeredBy", "Answered by").asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-number").beforeSave(rules::check).printed(r -> "Check of your car", r -> null, "state", "offered", "sold", "lines.amber", "lines.red", "lines.faultId", "personId")
                .action(step(CHECK, "reopen", "Open it again", true, access, r -> !r.is("state", "OPEN") && r.get("answeredBy") == null, rules::reopen));
    }
    @Bean
    RecordType garageLater(Cars rules, Access access) {
        return new RecordType(LATER, "Work put off", "Work put off", "garage.later", "name", name("What"), car(), Field.choice("colour", "How urgent", "AMBER", "Soon", "RED", "Now").asRequired().startingWith("AMBER"), Field.choice("state", "State", "OPEN", "Open", "DONE", "Done", "DROPPED", "Not wanted").asReadOnly(), date("foundOn", "Found on").startingWith("TODAY"), money("price", "Price then, with tax"), date("remindOn", "Ask again on"), date("remindedOn", "Asked on").asReadOnly().hiddenInList(),
                Field.text("told", "What the owner said"), Field.link("faultId", "Price for it", Repairs.FAULT).hiddenInList(), Field.link("checkId", "From check", CHECK).asReadOnly().hiddenInList(), Field.link("jobId", "Done with repair", Repairs.JOB).asReadOnly().hiddenInList(), note())
                .sortedBy("-foundOn").beforeSave(rules::checkLater)
                .action(step(LATER, "done", "It is done", false, access, r -> r.is("state", "OPEN"), r -> rules.drop(r, "DONE", "done"))).action(step(LATER, "drop", "Not wanted", true, access, r -> r.is("state", "OPEN"), r -> rules.drop(r, "DROPPED", "not wanted")));
    }
    @Bean
    RecordType garageTyreSet(Tyres rules) {
        return new RecordType(TYRES, "Set of tyres", "Tyres we keep", "garage.tyres", "number", series(), car(), Field.choice("season", "For", "SUMMER", "Summer", "WINTER", "Winter", "ALL", "All year").asRequired().startingWith("WINTER"), Field.choice("state", "Where they are", "STORED", "Here", "ON_CAR", "On the car", "GONE", "Given back or thrown away").asRequired().startingWith("STORED"), Field.text("place", "Place on the shelf").searchable(),
                Field.text("brand", "Brand and pattern").searchable(), Field.text("size", "Size, such as 205/55 R16 91V"), Field.text("made", "Week and year they were made").hiddenInList(), Field.choice("rims", "Rims", "NONE", "Without rims", "STEEL", "Steel", "ALLOY", "Alloy").asRequired().startingWith("STEEL").hiddenInList(), whole("pieces", "How many").startingWith("4").hiddenInList(),
                number("frontLeft", "Front left, mm"), number("frontRight", "Front right, mm"), number("rearLeft", "Rear left, mm"), number("rearRight", "Rear right, mm"), date("measuredOn", "Measured on").asReadOnly().hiddenInList(), date("storedOn", "Here since").asReadOnly(), money("price", "Price for a season, with tax").hiddenInList(), date("askedOn", "Asked to come on").asReadOnly().hiddenInList(), note())
                .sortedBy("-number").beforeSave(rules::check);
    }
    @Bean
    RecordType garageDrive(Drives rules, Access access) {
        return new RecordType(DRIVE, "Courtesy car agreement", "Courtesy car agreements", "garage.drive", "number", series(), Field.link("courtesyId", "Car", COURTESY).asRequired(), Field.link("jobId", "While we repair", Repairs.JOB), Field.link("contactId", "Customer. Left empty, the one of the repair", Contacts.CONTACT), Field.choice("state", "State", "BOOKED", "Promised", "OUT", "With the customer", "BACK", "Came back", "CANCELLED", "Cancelled").asReadOnly(), moment("fromAt", "From").asRequired(), moment("untilAt", "Until").asRequired(),
                Field.text("driver", "Driver").asReadOnly().searchable(), Field.text("licence", "Driving licence").asReadOnly().hiddenInList().sensitive(DESK), date("licenceUntil", "Licence until").asReadOnly().hiddenInList().sensitive(DESK), moment("outAt", "Went at").asReadOnly().hiddenInList(), moment("backAt", "Came back at").asReadOnly().hiddenInList(), whole("meterOut", "Distance when it went").asReadOnly().hiddenInList(), whole("meterIn", "Distance when it came back").asReadOnly().hiddenInList(), whole("fuelOut", "Fuel when it went, eighths").asReadOnly().hiddenInList(), whole("fuelIn", "Fuel when it came back, eighths").asReadOnly().hiddenInList(),
                lng("damageOut", "Damage when it went").asReadOnly(), lng("damageIn", "New damage").asReadOnly(), Field.of("signature", "Signature", Kind.FILE).asReadOnly().hiddenInList(), money("total", "Total, with tax").asReadOnly(), note())
                .sortedBy("-fromAt").beforeSave(rules::check).afterSave(rules::saved).lockedWhen(r -> r.is("state", "BACK") ? Optional.of("This car came back already.") : r.is("state", "CANCELLED") ? Optional.of("This was cancelled.") : Optional.empty())
                .printed(r -> "Agreement for a courtesy car", r -> null, "note", "state").action(step(DRIVE, "cancel", "Cancel", true, access, r -> r.is("state", "BOOKED"), rules::cancel));
    }
}
