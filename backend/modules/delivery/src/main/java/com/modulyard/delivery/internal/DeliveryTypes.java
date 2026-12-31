package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.accounting.Accounting;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class DeliveryTypes {

    /** DRIVE ends in "view", so the usual Staff role gets it: a driver sees only their own work anyway. */
    static final String PLAN = "delivery.plan", DRIVE = "delivery.drive.view", CASH = "delivery.cash.manage", REPORTS = "delivery.reports.view", SETTINGS = "delivery.settings.manage";
    private static final String[] WEEKDAYS = {"MONDAY", "Monday", "TUESDAY", "Tuesday", "WEDNESDAY", "Wednesday", "THURSDAY", "Thursday", "FRIDAY", "Friday", "SATURDAY", "Saturday", "SUNDAY", "Sunday"};
    private static final String[] PROOFS = {"ANY", "A photo, signature, code or scan", "PHOTO", "Photo", "SIGNATURE", "Signature", "CODE", "Code the customer got", "BARCODE", "Scan of every parcel", "NONE", "Nothing"};

    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList();

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData deliveryPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Delivery proofs", "delivery.proof").where("t.job_id IN (SELECT j.id FROM delivery.job j WHERE (j.contact_id = who.contact OR lower(j.email) = who.email))").deleteFiles(),
                com.modulyard.platform.PersonalData.Place.of("Delivery attempts", "delivery.attempt").where("t.job_id IN (SELECT j.id FROM delivery.job j WHERE (j.contact_id = who.contact OR lower(j.email) = who.email))").erase("note", "received_by", "lat", "lng"),
                com.modulyard.platform.PersonalData.Place.of("Claims about deliveries", "delivery.claim").where("t.job_id IN (SELECT j.id FROM delivery.job j WHERE (j.contact_id = who.contact OR lower(j.email) = who.email))").erase("story = 'Erased'", "answer"),
                com.modulyard.platform.PersonalData.Place.of("Deliveries", "delivery.job").orEmail("email").erase("recipient = 'Erased person'", "phone", "email", "address = 'Erased'", "instructions", "customer_note", "note", "received_by", "lat", "lng").busyWhen("t.state IN ('NEW', 'PLANNED', 'OUT')", "A delivery is on its way."));
    }

    @Bean
    static ModuleTables deliveryTables() { return new ModuleTables("delivery", List.of("contacts", "accounting")); }

    @Bean NumberSeries deliveryJobNumbers() { return new NumberSeries("DRP", "Delivery jobs"); }
    @Bean NumberSeries deliveryClaimNumbers() { return new NumberSeries("DMG", "Claims about deliveries"); }
    @Bean NumberSeries deliveryRouteNumbers() { return new NumberSeries("RTE", "Delivery routes"); }
    @Bean NumberSeries deliveryHandoverNumbers() { return new NumberSeries("HND", "Cash handovers of drivers"); }

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field lat() { return Field.of("lat", "Place on the map: latitude, such as 23.8103", Kind.DECIMAL).hiddenInList(); }
    private static Field lng() { return Field.of("lng", "Place on the map: longitude, such as 90.4125", Kind.DECIMAL).hiddenInList(); }
    private static Field shown(Field f) { return f.asReadOnly().hiddenInList(); }

    @Bean
    RecordType deliveryJob(JobRules rules) {
        return new RecordType(JOB, "Delivery job", "Delivery jobs", "delivery.job", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.choice("kind", "Kind", "DELIVER", "Bring to a customer", "COLLECT", "Collect a return", "TRANSFER", "Move between our places").startingWith("DELIVER").hiddenInList(),
                Field.choice("state", "State", "NEW", "To plan", "PLANNED", "Planned", "OUT", "On the way", "DONE", "Delivered", "FAILED", "Not delivered", "RETURNED", "Returned", "CANCELLED", "Cancelled").asReadOnly(),
                Field.link("contactId", "Customer", Contacts.CONTACT).hiddenInList(), Field.text("recipient", "Name at the door").asRequired().searchable(), Field.of("phone", "Phone", Kind.PHONE).hiddenInList(), Field.of("email", "Email", Kind.EMAIL).hiddenInList(),
                Field.of("address", "Address", Kind.LONG_TEXT).asRequired().searchable(), Field.link("areaId", "Area", AREA), lat(), lng(),
                Field.of("date", "Day", Kind.DATE).startingWith("TODAY"), Field.text("windowFrom", "Not before, such as 09:00").hiddenInList(), Field.text("windowTo", "Not after, such as 12:00").hiddenInList(),
                whole("parcels", "Parcels").startingWith("1").hiddenInList(), Field.of("needs", "The driver has to be able to, such as: lift, two people", Kind.TAGS).hiddenInList(), Field.of("weight", "Weight, kg", Kind.DECIMAL).hiddenInList(), Field.of("keepFrom", "Never colder than, °C", Kind.DECIMAL).hiddenInList(), Field.of("keepTo", "Never warmer than, °C", Kind.DECIMAL).hiddenInList(), Field.of("handling", "Special handling, such as fragile", Kind.TAGS).hiddenInList(), Field.of("goods", "What is inside", Kind.LONG_TEXT).hiddenInList(), Field.of("goodsValue", "Worth of the goods", Kind.MONEY).hiddenInList(),
                Field.of("charge", "Delivery charge. Empty to take it from the area", Kind.MONEY).hiddenInList(), Field.of("cashDue", "Cash to collect", Kind.MONEY).startingWith("0"), Field.choice("proof", "Proof at the door", PROOFS).hiddenInList(),
                Field.of("instructions", "For the driver", Kind.LONG_TEXT).hiddenInList(), shown(Field.of("customerNote", "Wish of the customer", Kind.LONG_TEXT)), NOTE,
                Field.link("merchantId", "Sent by the merchant", MERCHANT).hiddenInList(), Field.text("merchantRef", "Order number of the merchant").searchable().hiddenInList(),
                Field.text("sourceNumber", "For").asReadOnly().searchable().hiddenInList(), Field.link("driverId", "Driver", DRIVER).asReadOnly(), shown(Field.link("courierId", "Courier", COURIER)), shown(Field.link("routeId", "Route", ROUTE)), shown(whole("tries", "Tries")),
                shown(Field.of("doneAt", "Finished at", Kind.MOMENT)), shown(whole("lateMinutes", "Minutes late")), shown(Field.text("receivedBy", "Received by")), shown(Field.of("cashCollected", "Cash collected", Kind.MONEY)), shown(Field.text("failedBecause", "Why it did not work")))
                .sortedBy("-date").beforeSave(rules::check).afterSave(rules::saved).beforeArchive(rules::archive).lockedWhen(JobRules::locked)
                .printed(r -> r.is("kind", "COLLECT") ? "Collection note" : "Delivery note", r -> null, "state", "note", "lat", "lng", "areaId", "charge", "goodsValue", "proof", "routeId", "tries", "lateMinutes", "failedBecause", "email")
                .action(new Action("again", "Try again", JOB + ".edit", false, r -> r.is("state", "FAILED"), rules::again))
                .action(new Action("back", "Parcel is back at the depot", JOB + ".edit", false, r -> List.of("NEW", "FAILED", "CANCELLED").contains(r.text("state")) && rules.withDriver(r.id()) != null || r.is("state", "DONE") && r.is("kind", "COLLECT") && rules.withDriver(r.id()) != null, rules::back))
                .action(new Action("return", "Give back to the sender", JOB + ".edit", true, r -> r.is("state", "FAILED"), rules::giveBack))
                .action(new Action("cancel", "Cancel job", JOB + ".edit", true, r -> List.of("NEW", "PLANNED", "FAILED").contains(r.text("state")), rules::cancel));
    }

    @Bean
    RecordType deliveryRoute(Planning planning, Access access) {
        return new RecordType(ROUTE, "Delivery route", "Delivery routes", "delivery.route", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.of("date", "Day", Kind.DATE).asReadOnly(), Field.link("driverId", "Driver", DRIVER).asReadOnly(), Field.link("vehicleId", "Vehicle", VEHICLE),
                Field.choice("state", "State", "PLANNED", "Planned", "RUNNING", "On the way", "DONE", "Finished", "CANCELLED", "Cancelled").asReadOnly(), Field.text("startTime", "Leaves at, such as 09:00").asRequired(),
                shown(Field.of("acceptedAt", "Accepted at", Kind.MOMENT)), shown(Field.of("startedAt", "Started at", Kind.MOMENT)), shown(Field.of("endedAt", "Finished at", Kind.MOMENT)),
                shown(Field.of("plannedKm", "Planned km, in straight lines", Kind.DECIMAL)), shown(Field.of("phoneKm", "Km from the driver's phone", Kind.DECIMAL)), Field.of("meterKm", "Km from the vehicle's meter", Kind.DECIMAL).hiddenInList(),
                Field.of("otherCost", "Other cost, such as tolls", Kind.MONEY).hiddenInList(), NOTE)
                .createdBySystem().sortedBy("-date").beforeSave(DeliveryTypes::checkRoute)
                .lockedWhen(r -> r.is("state", "CANCELLED") ? Optional.of("This route was cancelled.") : Optional.empty())
                .beforeArchive(r -> { if (!r.is("state", "CANCELLED")) throw Problem.conflict("Only a cancelled route can be archived."); })
                .action(new Action("cancel", "Cancel route", ROUTE + ".edit", true, r -> r.is("state", "PLANNED"), r -> { access.edit(ROUTE, r); planning.cancelRoute(r); }));
    }

    private static void checkRoute(Draft d) {
        if (d.get("startTime") != null && !Clock.isTime(d.text("startTime"))) d.problem("startTime", "Enter a time such as 09:00.");
        if (!d.isNew() && !d.before().is("state", "PLANNED") && !java.util.Objects.equals(d.get("startTime"), d.before().get("startTime"))) d.problem("startTime", "The route has started already.");
        notBelowZero(d, "meterKm", "otherCost");
    }

    private static void notBelowZero(Draft d, String... fields) { for (var f : fields) if (d.number(f) != null && d.number(f).signum() < 0) d.problem(f, "This cannot be below zero."); }

    private static void times(Draft d, String lines) {
        var all = d.lines(lines);
        for (int i = 0; i < all.size(); i++) {
            var from = (String) all.get(i).get("starts");
            var to = (String) all.get(i).get("ends");
            if (from != null && !Clock.isTime(from)) d.problem(lines + "." + i + ".starts", "Enter a time such as 09:00.");
            if (to != null && !Clock.isTime(to)) d.problem(lines + "." + i + ".ends", "Enter a time such as 17:00.");
            else if (from != null && to != null && to.compareTo(from) <= 0) d.problem(lines + "." + i + ".ends", "This is not after the start.");
        }
    }

    @Bean
    RecordType deliveryArea() {
        return RecordType.forSetUp(AREA, "Delivery area", "Delivery areas", "delivery.area", "name", NAME, Field.of("places", "Postcodes or place names that are in the address", Kind.TAGS), lat(), lng(),
                Field.of("freeFrom", "Free when the goods are worth at least", Kind.MONEY), whole("dailyCapacity", "Most jobs a day"), Field.link("hubId", "Delivered from the hub", HUB), NOTE,
                Field.lines("charges", "Charges by weight. The first line that fits counts", "delivery.area_charge", Field.of("upToKg", "Up to kg. Empty for everything heavier", Kind.DECIMAL), Field.of("charge", "Charge", Kind.MONEY).asRequired()),
                Field.lines("windows", "Times when we deliver here. Without any, every time is fine", "delivery.area_window", Field.choice("weekday", "Day, empty for every day", WEEKDAYS), Field.text("starts", "From, such as 09:00").asRequired(), Field.text("ends", "To, such as 12:00").asRequired(), whole("capacity", "Most jobs")))
                .beforeSave(d -> {
                    JobRules.range(d, "lat", 90);
                    JobRules.range(d, "lng", 180);
                    if ((d.get("lat") == null) != (d.get("lng") == null)) d.problem(d.get("lat") == null ? "lat" : "lng", "Enter both numbers of the place on the map, or neither.");
                    notBelowZero(d, "freeFrom");
                    if (d.get("dailyCapacity") instanceof Integer n && n < 0) d.problem("dailyCapacity", "This cannot be below zero.");
                    times(d, "windows");
                    var windows = d.lines("windows");
                    for (int i = 0; i < windows.size(); i++) if (windows.get(i).get("capacity") instanceof Integer n && n < 0) d.problem("windows." + i + ".capacity", "This cannot be below zero.");
                    var charges = d.lines("charges");
                    for (int i = 0; i < charges.size(); i++) {
                        if (charges.get(i).get("upToKg") instanceof java.math.BigDecimal n && n.signum() <= 0) d.problem("charges." + i + ".upToKg", "Enter more than zero, or leave it empty.");
                        if (charges.get(i).get("charge") instanceof java.math.BigDecimal n && n.signum() < 0) d.problem("charges." + i + ".charge", "This cannot be below zero.");
                    }
                });
    }

    @Bean
    RecordType deliveryVehicleCheck(ObjectProvider<Records> records) {
        return new RecordType(CHECK, "Vehicle check", "Vehicle checks", "delivery.vehicle_check", "name", Field.text("name", "Check").asReadOnly().searchable(), Field.link("vehicleId", "Vehicle", VEHICLE).asReadOnly(), Field.link("driverId", "Driver", DRIVER).asReadOnly(),
                shown(Field.link("routeId", "Route", ROUTE)), Field.of("checkedAt", "Checked at", Kind.MOMENT).asReadOnly(), Field.choice("state", "State", "GOOD", "All fine", "PROBLEM", "Problem", "SOLVED", "Solved").asReadOnly(),
                Field.of("problems", "What was wrong", Kind.LONG_TEXT).asReadOnly(), shown(Field.of("points", "What was looked at", Kind.LONG_TEXT)), Field.of("solved", "How it was solved", Kind.LONG_TEXT).hiddenInList())
                .createdBySystem().sortedBy("-checkedAt")
                .action(new Action("solve", "Problem is solved", CHECK + ".edit", false, r -> r.is("state", "PROBLEM"), r -> records.getObject().set(CHECK, r.id(), java.util.Map.of("state", "SOLVED"), "solved")));
    }

    @Bean
    RecordType deliveryVehicle() {
        return RecordType.forSetUp(VEHICLE, "Vehicle", "Vehicles", "delivery.vehicle", "name", NAME, Field.text("plate", "Number plate").searchable(), Field.of("mostKg", "May carry, kg", Kind.DECIMAL), whole("mostParcels", "Room for parcels"), Field.of("costPerKm", "Cost per km", Kind.MONEY), NOTE)
                .beforeSave(d -> {
                    if (d.number("mostKg") != null && d.number("mostKg").signum() <= 0) d.problem("mostKg", "Enter more than zero.");
                    if (d.get("mostParcels") instanceof Integer n && n <= 0) d.problem("mostParcels", "Enter more than zero.");
                    notBelowZero(d, "costPerKm");
                });
    }

    @Bean
    RecordType deliveryDriver(DSLContext db) {
        return RecordType.forSetUp(DRIVER, "Driver", "Drivers", "delivery.driver", "name", NAME, Field.link("userId", "Signs in as", Field.MEMBER), Field.of("phone", "Phone", Kind.PHONE), Field.link("vehicleId", "Usual vehicle", VEHICLE), Field.link("hubId", "Starts from the hub", HUB).hiddenInList(), Field.of("skills", "Can do, such as: lift, two people", Kind.TAGS).hiddenInList(), Field.of("shareLocation", "Allows us to see where they are during a route. Only the driver can change this", Kind.YES_NO).asReadOnly().hiddenInList(), NOTE,
                Field.lines("hours", "Working hours. Without any, every time is fine", "delivery.driver_hours", Field.choice("weekday", "Day", WEEKDAYS).asRequired(), Field.text("starts", "From, such as 09:00").asRequired(), Field.text("ends", "To, such as 17:00").asRequired()),
                Field.lines("off", "Days off", "delivery.driver_off", Field.of("fromDate", "First day", Kind.DATE).asRequired(), Field.of("toDate", "Last day", Kind.DATE), Field.text("why", "Why")))
                .beforeSave(d -> {
                    times(d, "hours");
                    var off = d.lines("off");
                    for (int i = 0; i < off.size(); i++) {
                        var line = off.get(i);
                        if (line.get("toDate") == null) line.put("toDate", line.get("fromDate"));
                        if (line.get("fromDate") instanceof java.time.LocalDate from && line.get("toDate") instanceof java.time.LocalDate to && to.isBefore(from)) d.problem("off." + i + ".toDate", "This is before the first day.");
                    }
                    var id = d.isNew() ? null : d.before().id();
                    if (d.get("userId") != null && db.fetchOne("SELECT 1 FROM delivery.driver WHERE user_id = ?::uuid AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL LIMIT 1", d.link("userId"), id) != null) d.problem("userId", "This person is another driver already.");
                    boolean other = id != null && !java.util.Objects.equals(d.get("userId"), d.before().get("userId"));
                    if (other && db.fetchOne("SELECT 1 FROM delivery.route WHERE driver_id = ?::uuid AND state IN ('PLANNED', 'RUNNING') AND archived_at IS NULL LIMIT 1", id) != null) d.problem("userId", "This driver still has a route. Finish or cancel it first.");
                    // Somebody else did not agree to it.
                    if (other) d.set("shareLocation", false);
                })
                .beforeArchive(r -> {
                    if (db.fetchOne("SELECT 1 FROM delivery.route WHERE driver_id = ?::uuid AND state IN ('PLANNED', 'RUNNING') AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("This driver still has a route. Finish or cancel it first.");
                    if (db.fetchOne("SELECT 1 FROM delivery.parcel WHERE driver_id = ?::uuid LIMIT 1", r.id()) != null) throw Problem.conflict("This driver still has parcels.");
                    if (db.fetchSingle("SELECT coalesce(sum(CASE kind WHEN 'COLLECTED' THEN amount ELSE -amount END), 0) <> 0 FROM delivery.cash_entry WHERE driver_id = ?::uuid", r.id()).get(0, Boolean.class)) throw Problem.conflict("This driver still has cash to hand over.");
                });
    }

    @Bean
    RecordType deliveryReason() {
        return RecordType.forSetUp(REASON, "Reason", "Reasons why it did not work", "delivery.reason", "name", NAME, Field.choice("advice", "Usually then", "RETRY", "Try again", "RETURN", "Give back to the sender").asRequired().startingWith("RETRY"));
    }

    @Bean
    RecordType deliveryHandover(Cash cash) {
        return new RecordType(HANDOVER, "Cash handover", "Cash handovers", "delivery.handover", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.of("date", "Date", Kind.DATE).asReadOnly(), Field.link("driverId", "Driver", DRIVER).asReadOnly(),
                Field.choice("state", "State", "DONE", "Received", "CANCELLED", "Cancelled").asReadOnly(), Field.of("heldBefore", "Driver had", Kind.MONEY).asReadOnly(), Field.of("amount", "Handed over", Kind.MONEY).asReadOnly(), Field.of("stillHeld", "Still with the driver", Kind.MONEY).asReadOnly(), NOTE.asReadOnly(),
                Field.link("entryId", "Bank deposit entry", Accounting.ENTRY).asReadOnly().hiddenInList(), Field.of("bookedOn", "In the books since", Kind.DATE).asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-date").printed(r -> "Cash receipt", r -> null, "state", "entryId", "bookedOn").lockedWhen(r -> Optional.of("A receipt stays as it is. Cancel it when it is wrong."))
                .beforeArchive(r -> { throw Problem.conflict("Money papers stay in the list. Cancel it when it is wrong."); })
                .action(new Action("cancel", "Cancel handover", CASH, true, r -> r.is("state", "DONE") && r.link("entryId") == null && r.get("bookedOn") == null, cash::undo));
    }

    @Bean
    ModuleManifest deliveryManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(DRIVE, "Drive: see and finish your own stops", false, Staff.OWN), new Permission(Hubs.WORK, "Scan and sort parcels at a hub", false, Staff.NOTHING), new Permission(PLAN, "Plan routes and give jobs to drivers", false, Staff.NOTHING), new Permission(CASH, "Take cash from drivers, and correct it", false, Staff.NOTHING),
                new Permission(REPORTS, "See delivery reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change delivery settings", false, Staff.NOTHING), new Permission(DriverPay.PAY, "See what drivers earn", false, Staff.SECRET),
                new Permission(CourierAccounts.POST, "Post courier deposits, payouts and claims", false, Staff.SECRET)));
        for (var key : List.of(JOB, ROUTE, MERCHANT, PAYOUT, CLAIM, PAY_RATE, HANDOVER, CHECK, HUB_TRIP, BAG, HUB, AREA, VEHICLE, DRIVER, COURIER, REASON)) types.stream().filter(t -> t.key().equals(key)).flatMap(t -> t.permissions().stream())
                .forEach(p -> all.add(p.forStaff(List.of(JOB + ".view", ROUTE + ".view").contains(p.key()) ? Staff.OWN : key.equals(PAY_RATE) ? Staff.SECRET : Staff.NOTHING)));
        return new ModuleManifest("delivery", "Delivery", List.of("contacts"), all);
    }
}
