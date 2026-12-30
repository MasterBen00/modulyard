package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.*;

import com.modulyard.bookings.Bookings;
import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.ItemLookup;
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
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class BookingsTypes {

    static final String REPORTS = "bookings.reports.view", SETTINGS = "bookings.settings.manage";
    private static final String BRANCH = "organisation.branch";
    private static final String[] WEEKDAYS = {"MONDAY", "Monday", "TUESDAY", "Tuesday", "WEDNESDAY", "Wednesday", "THURSDAY", "Thursday", "FRIDAY", "Friday", "SATURDAY", "Saturday", "SUNDAY", "Sunday"};

    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList();

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.OldData bookingsOldData() {
        return new com.modulyard.platform.OldData(com.modulyard.platform.OldData.Place.of("bookings.visit_form", "Forms that customers filled in before a visit", "bookings.visit_form", "sent_at"));
    }

    @Bean
    static com.modulyard.platform.PersonalData bookingsPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Forms before a visit", "bookings.visit_form").where("t.booking_id IN (SELECT id FROM bookings.booking WHERE contact_id = who.contact)").delete(),
                com.modulyard.platform.PersonalData.Place.of("Bookings", "bookings.booking").erase("customer_note", "note", "cancel_reason").busyWhen("t.state IN ('BOOKED', 'ARRIVED')", "There is a booking that is not finished."),
                com.modulyard.platform.PersonalData.Place.of("Passes", "bookings.pass").erase("note"),
                com.modulyard.platform.PersonalData.Place.of("Waiting list", "bookings.waiting").erase("name = 'Erased person'", "note"));
    }

    @Bean
    static ModuleTables bookingsTables() {
        return new ModuleTables("bookings", List.of("contacts", "catalogue", "accounting"));
    }

    @Bean NumberSeries bookingsNumbers() { return new NumberSeries("BKG", "Bookings"); }

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }

    @Bean
    RecordType bookingsBooking(BookingRules rules, BookingSteps steps, Access access, Passes passes) {
        var type = new RecordType(BOOKING, "Booking", "Bookings", "bookings.booking", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.link("serviceId", "Service", SERVICE).asRequired(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(),
                Field.of("date", "Date", Kind.DATE), Field.text("time", "Time, such as 14:30"), Field.link("sessionId", "Class date, for a class", SESSION).choosingFrom("state=PLANNED").hiddenInList(),
                Field.choice("state", "State", "BOOKED", "Booked", "ARRIVED", "Checked in", "DONE", "Finished", "NO_SHOW", "Did not come", "CANCELLED", "Cancelled").asReadOnly(),
                whole("people", "People"), whole("minutes", "Minutes").hiddenInList(),
                Field.lines("resources", "Who and what is booked. Left empty, the first free ones are chosen", "bookings.booking_resource", Field.link("resourceId", "Person, room or thing", RESOURCE).asRequired()),
                Field.of("price", "Price, with tax", Kind.MONEY), Field.of("deposit", "Deposit", Kind.MONEY).hiddenInList(), Field.of("outsideHours", "Book outside working hours", Kind.YES_NO).hiddenInList(),
                Field.of("customerNote", "Message from the customer", Kind.LONG_TEXT).hiddenInList(), NOTE,
                Field.choice("channel", "Booked", "DESK", "By our staff", "ONLINE", "Online", "WALK_IN", "Walked in").asReadOnly().hiddenInList(), Field.text("bookedAs", "Name typed online").asReadOnly().searchable().hiddenInList(),
                Field.text("timeZone", "Time zone").asReadOnly().hiddenInList(), Field.of("startsAt", "Starts", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("endsAt", "Ends", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.link("branchId", "Branch", BRANCH).asReadOnly().hiddenInList(), Field.text("series", "Series").asReadOnly().hiddenInList(), Field.text("visit", "Visit").asReadOnly().hiddenInList(), whole("moves", "Moved by the customer").asReadOnly().hiddenInList(),
                Field.of("arrivedAt", "Checked in at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("calledAt", "Called in at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("finishedAt", "Finished at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("cancelledAt", "Cancelled at", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.text("meetingLink", "Video call").asReadOnly().hiddenInList(), Field.text("cancelReason", "Why it was cancelled").asReadOnly().hiddenInList(), Field.of("late", "Cancelled late", Kind.YES_NO).asReadOnly().hiddenInList(), Field.of("kept", "Deposit kept", Kind.MONEY).asReadOnly().hiddenInList(),
                Field.of("noShowFee", "Agreed to pay when they do not come", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("agreedAt", "Agreed at", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.of("feeWaivedAt", "No-show fee waived at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.link("invoiceId", "Invoice", Accounting.INVOICE).asReadOnly().hiddenInList(), Field.link("passId", "Paid with pass", Bookings.PASS).asReadOnly().hiddenInList());
        return type.sortedBy("-date").beforeSave(passes::checkBooking).beforeSave(rules::check).afterSave(rules::saved).afterSave(passes::changed).beforeArchive(rules::archive).lockedWhen(BookingRules::locked)
                .printed(r -> "Booking", r -> null, "state", "note", "channel", "bookedAs", "series", "visit", "moves", "startsAt", "endsAt", "arrivedAt", "calledAt", "finishedAt", "cancelledAt", "late", "kept", "noShowFee", "agreedAt", "feeWaivedAt", "outsideHours", "invoiceId", "minutes", "sessionId", "passId")
                .action(step("arrive", "Check in", false, access, r -> r.is("state", "BOOKED"), steps::arrive))
                .action(step("call", "Call in", false, access, r -> r.is("state", "ARRIVED"), steps::call))
                .action(step("finish", "Finish", false, access, r -> BookingRules.ACTIVE.contains(r.text("state")) && BookingSteps.started(r), steps::finish))
                .action(step("use_pass", "Use a pass", false, access, passes::fits, passes::use))
                .action(step("drop_pass", "Take the pass off", true, access, r -> r.get("passId") != null && !r.is("state", "CANCELLED"), passes::drop))
                .action(step("no_show", "Did not come", true, access, r -> r.is("state", "BOOKED") && BookingSteps.started(r), steps::noShow))
                .action(step("waive_fee", "Let them off the no-show fee", true, access, r -> r.is("state", "NO_SHOW") && BookingMoney.collectableFee(r).signum() > 0 && r.get("invoiceId") == null, steps::waive))
                .action(step("cancel", "Cancel booking", true, access, r -> BookingRules.ACTIVE.contains(r.text("state")), steps::cancel))
                .action(step("back", "Put back to booked", true, access, r -> List.of("ARRIVED", "DONE", "NO_SHOW").contains(r.text("state")), steps::back));
    }

    private static Action step(String key, String title, boolean confirm, Access access, java.util.function.Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, BOOKING + ".edit", confirm, when, r -> { access.edit(BOOKING, r); run.accept(r); });
    }

    @Bean
    RecordType bookingsSession(BookingRules rules, BookingSteps steps, Access access) {
        return new RecordType(SESSION, "Class date", "Class dates", "bookings.session", "name",
                Field.text("name", "Name").asReadOnly().searchable(), Field.link("serviceId", "Class", SERVICE).choosingFrom("kind=CLASS").asRequired().hiddenInList(), Field.of("date", "Date", Kind.DATE).asRequired(), Field.text("time", "Time, such as 18:00").asRequired(),
                whole("minutes", "Minutes").hiddenInList(), whole("capacity", "Places"), whole("booked", "Taken").asReadOnly(), Field.choice("state", "State", "PLANNED", "Planned", "CANCELLED", "Cancelled").asReadOnly(),
                Field.lines("resources", "Who and what is booked. Left empty, the first free ones are chosen", "bookings.session_resource", Field.link("resourceId", "Person, room or thing", RESOURCE).asRequired()),
                Field.of("outsideHours", "Plan outside working hours", Kind.YES_NO).hiddenInList(), NOTE,
                Field.text("timeZone", "Time zone").asReadOnly().hiddenInList(), Field.of("startsAt", "Starts", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("endsAt", "Ends", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.link("branchId", "Branch", BRANCH).asReadOnly().hiddenInList(), Field.text("series", "Series").asReadOnly().hiddenInList(), Field.text("meetingLink", "Video call").asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(rules::checkSession).afterSave(rules::savedSession).beforeArchive(rules::archiveSession)
                .lockedWhen(r -> r.is("state", "CANCELLED") ? java.util.Optional.of("This class was cancelled. Plan a new one instead.") : java.util.Optional.empty())
                .action(new Action("cancel", "Cancel class", SESSION + ".edit", true, r -> r.is("state", "PLANNED"), r -> { access.edit(SESSION, r); steps.cancelSession(r); }));
    }

    @Bean
    RecordType bookingsService(ItemLookup items, Settings settings) {
        return RecordType.forSetUp(SERVICE, "Service", "Services", "bookings.service", "name", NAME,
                Field.choice("kind", "Kind", "ONE", "For one person", "GROUP", "For a group that comes together", "CLASS", "Class on fixed dates").asRequired().startingWith("ONE"), whole("capacity", "Most people").startingWith("1"),
                whole("minutes", "Minutes").asRequired().startingWith("60"), whole("prepareMinutes", "Minutes to prepare before").startingWith("0").hiddenInList(), whole("cleanMinutes", "Minutes to clean up after").startingWith("0").hiddenInList(),
                whole("stepMinutes", "A start every so many minutes").startingWith("30").hiddenInList(),
                Field.link("itemId", "Catalogue item, for its price and tax", Catalogue.ITEM).choosingFrom("kind=SERVICE").hiddenInList(), Field.of("price", "Price, with tax. Empty for the item's price", Kind.MONEY), Field.of("perPerson", "The price is for each person", Kind.YES_NO).hiddenInList(),
                Field.of("depositPercent", "Deposit % of the price", Kind.DECIMAL).hiddenInList(), whole("noticeHours", "Book at least so many hours ahead").startingWith("0").hiddenInList(), whole("windowDays", "Book at most so many days ahead").startingWith("60").hiddenInList(),
                Field.link("cancelRuleId", "Cancellation rule", CANCEL_RULE).hiddenInList(), Field.of("online", "Customers can book it online", Kind.YES_NO), Field.of("video", "Held as a video call", Kind.YES_NO).hiddenInList(), Field.link("branchId", "Branch, for its time zone", BRANCH).hiddenInList(),
                Field.of("about", "About it, for customers", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("needs", "Who and what it needs. One of each need is booked; lines with the same need are choices", "bookings.service_need", Field.text("need", "Need, such as Teacher or Room").asRequired(), Field.link("resourceId", "Person, room or thing", RESOURCE).asRequired()),
                Field.lines("questions", "Questions for the customer before the visit", "bookings.service_question", Field.text("question", "Question").asRequired(), Field.choice("kind", "Answer", "TEXT", "Text", "YES_NO", "Yes or no", "CHOICE", "One of these").startingWith("TEXT"), Field.text("choices", "Choices, with commas between"), Field.of("needed", "Must be answered", Kind.YES_NO)),
                Field.of("agreement", "What the customer agrees to before the visit", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(d -> checkService(d, items))
                .beforeSave(d -> { if (d.yes("video") && settings.get().meetingUrl() == null) d.problem("video", "First enter the address of your meeting server in the booking settings."); }).beforeSave(VisitForms::check);
    }

    private static void between(Draft d, String field, Integer usual, int least, int most) {
        if (usual != null) d.setIfEmpty(field, usual);
        if (d.get(field) instanceof Integer n && (n < least || n > most)) d.problem(field, "Enter between " + least + " and " + most + ".");
    }

    private static void checkService(Draft d, ItemLookup items) {
        d.setIfEmpty("kind", "ONE");
        if ("ONE".equals(d.text("kind"))) d.set("capacity", 1);
        between(d, "capacity", 1, 1, 10_000);
        between(d, "minutes", null, 5, 1440);
        between(d, "prepareMinutes", 0, 0, 1440);
        between(d, "cleanMinutes", 0, 0, 1440);
        between(d, "stepMinutes", 30, 5, 1440);
        between(d, "noticeHours", 0, 0, 8760);
        between(d, "windowDays", 60, 1, 730);
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "This cannot be below zero.");
        percent(d, "depositPercent");
        if (d.get("itemId") != null && items.get(d.link("itemId")).stocked()) d.problem("itemId", "Choose an item that is a service.");
        if (!d.isNew() && !d.before().is("kind", d.text("kind")) && ("CLASS".equals(d.text("kind")) || d.before().is("kind", "CLASS"))) d.problem("kind", "Make a new service instead. A class works with fixed dates.");
        var seen = new HashSet<Object>();
        var needs = d.lines("needs");
        for (int i = 0; i < needs.size(); i++) {
            var line = needs.get(i);
            if (line.get("need") instanceof String need && !seen.add(List.of(need, String.valueOf(line.get("resourceId"))))) d.problem("needs." + i + ".resourceId", "This is here twice.");
        }
        if (needs.stream().map(l -> l.get("need")).distinct().count() > 6) d.problem("needs", "Use at most 6 different needs.");
        if (needs.isEmpty()) d.problem("needs", "Add at least one person, room or thing.");
    }

    private static void percent(Draft d, String field) {
        var n = d.number(field);
        if (n != null && (n.signum() < 0 || n.compareTo(BigDecimal.valueOf(100)) > 0)) d.problem(field, "Enter between 0 and 100.");
    }

    @Bean
    RecordType bookingsResource() {
        return RecordType.forSetUp(RESOURCE, "Person, room or thing", "People, rooms and equipment", "bookings.resource", "name", NAME, Field.choice("kind", "Kind", "PERSON", "Person", "ROOM", "Room", "THING", "Equipment").asRequired(),
                Field.link("scheduleId", "Working hours", SCHEDULE).asRequired(), Field.link("userId", "Signs in as", Field.MEMBER).hiddenInList(), Field.link("branchId", "Branch", BRANCH), Field.of("percent", "Changes the price by %, such as 20 for a senior. Not for classes", Kind.DECIMAL).hiddenInList(), NOTE)
                .beforeSave(d -> { if (d.number("percent") != null && (d.number("percent").intValue() < -100 || d.number("percent").compareTo(java.math.BigDecimal.valueOf(500)) > 0)) d.problem("percent", "Enter -100 to 500."); if (d.get("userId") != null && !"PERSON".equals(d.text("kind"))) d.problem("userId", "Only a person can sign in."); });
    }

    @Bean
    RecordType bookingsSchedule() {
        return RecordType.forSetUp(SCHEDULE, "Working hours", "Working hours", "bookings.schedule", "name", NAME, NOTE,
                Field.lines("hours", "Open", "bookings.schedule_hours", Field.choice("weekday", "Day", WEEKDAYS).asRequired(), Field.text("opens", "From, such as 09:00").asRequired(), Field.text("closes", "To, such as 17:00").asRequired()),
                Field.lines("breaks", "Breaks", "bookings.schedule_break", Field.text("name", "Name").asRequired(), Field.choice("weekday", "Day, empty for every day", WEEKDAYS), Field.text("starts", "From").asRequired(), Field.text("ends", "To").asRequired()),
                Field.lines("specials", "Other hours on one date. Without times it is closed", "bookings.special_date", Field.of("date", "Date", Kind.DATE).asRequired(), Field.text("name", "Why").asRequired(), Field.text("opens", "From"), Field.text("closes", "To")))
                .beforeSave(BookingsTypes::checkSchedule);
    }

    private static void checkSchedule(Draft d) {
        times(d, "hours", "opens", "closes");
        times(d, "breaks", "starts", "ends");
        times(d, "specials", "opens", "closes");
        var hours = d.lines("hours");
        for (int i = 0; i < hours.size(); i++) for (int j = 0; j < i; j++) {
            var a = hours.get(i);
            var b = hours.get(j);
            if (a.get("weekday") != null && a.get("weekday").equals(b.get("weekday")) && a.get("opens") instanceof String from && a.get("closes") instanceof String to && b.get("opens") instanceof String start && b.get("closes") instanceof String end
                    && from.compareTo(end) < 0 && start.compareTo(to) < 0) d.problem("hours." + i + ".opens", "These hours overlap with another line of this day.");
        }
    }

    private static void times(Draft d, String lines, String from, String to) {
        var all = d.lines(lines);
        for (int i = 0; i < all.size(); i++) {
            var start = (String) all.get(i).get(from);
            var end = (String) all.get(i).get(to);
            if (start == null && end == null) continue;
            if (!Places.isTime(start)) d.problem(lines + "." + i + "." + from, "Enter a time such as 09:00.");
            if (!Places.isTime(end) && !"24:00".equals(end)) d.problem(lines + "." + i + "." + to, "Enter a time such as 17:00, or 24:00 for midnight.");
            else if (start != null && end.compareTo(start) <= 0) d.problem(lines + "." + i + "." + to, "This is not after the start. For a night, use one line until 24:00 and one from 00:00 the next day.");
        }
    }

    @Bean
    RecordType bookingsDayOff() {
        return RecordType.forSetUp(DAY_OFF, "Day off", "Holidays and days off", "bookings.day_off", "name", NAME, Field.of("startsOn", "First day", Kind.DATE).asRequired().startingWith("TODAY"), Field.of("endsOn", "Last day", Kind.DATE),
                Field.link("resourceId", "Only for", RESOURCE), Field.link("branchId", "Only for branch", BRANCH).hiddenInList())
                .sortedBy("-startsOn").beforeSave(d -> {
                    d.setIfEmpty("endsOn", d.get("startsOn"));
                    if (d.get("startsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
                });
    }

    @Bean
    RecordType bookingsCancelRule() {
        return RecordType.forSetUp(CANCEL_RULE, "Cancellation rule", "Cancellation rules", "bookings.cancel_rule", "name", NAME, whole("freeHours", "Free until so many hours before").startingWith("24"),
                Field.choice("late", "After that", "ALLOW", "Customers can still cancel online", "ASK", "Customers have to contact us").asRequired().startingWith("ALLOW"),
                Field.of("keepPercent", "Part of the paid deposit we keep then, %", Kind.DECIMAL).startingWith("100"), whole("mostMoves", "How often customers can move it online"), Field.of("noShowFee", "To pay by who does not come, if they agreed to it when they booked online", Kind.MONEY))
                .beforeSave(d -> {
                    d.setIfEmpty("late", "ALLOW");
                    between(d, "freeHours", 24, 0, 8760);
                    between(d, "mostMoves", null, 0, 1000);
                    d.setIfEmpty("keepPercent", BigDecimal.valueOf(100));
                    percent(d, "keepPercent");
                    if (d.number("noShowFee") != null && d.number("noShowFee").signum() <= 0) d.problem("noShowFee", "Enter an amount above zero, or leave it empty.");
                });
    }

    @Bean
    RecordType bookingsWaiting(WaitingList list) {
        return new RecordType(WAITING, "Waiting list entry", "Waiting list", "bookings.waiting", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("serviceId", "Service", SERVICE).asRequired().hiddenInList(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired().hiddenInList(),
                Field.link("sessionId", "Class date, for a class", SESSION).choosingFrom("state=PLANNED").hiddenInList(), Field.of("fromDate", "From", Kind.DATE), Field.of("toDate", "Until", Kind.DATE), whole("people", "People"),
                Field.choice("state", "State", "WAITING", "Waiting", "OFFERED", "Has an offer", "BOOKED", "Booked", "CLOSED", "Closed").asReadOnly(), Field.link("bookingId", "Became", BOOKING).asReadOnly().hiddenInList(), NOTE)
                .sortedBy("createdAt").beforeSave(list::check)
                .lockedWhen(r -> r.is("state", "WAITING") ? java.util.Optional.empty() : java.util.Optional.of("This has an answer already. Add it to the list again to change it."))
                .action(new Action("close", "Take off the list", WAITING + ".edit", false, r -> r.is("state", "WAITING"), list::close))
                .action(new Action("again", "Wait again", WAITING + ".edit", false, r -> r.is("state", "CLOSED"), list::again));
    }

    static final String PRICE_RULE = "bookings.price_rule";

    @Bean
    RecordType bookingsPriceRule() {
        return RecordType.forSetUp(PRICE_RULE, "Price by time", "Prices by time", "bookings.price_rule", "name", Field.text("name", "Name, such as Weekend").asRequired().searchable(), Field.link("serviceId", "Service, empty for all", SERVICE),
                Field.of("percent", "Change in %, such as 20 for dearer or -10 for cheaper", Kind.DECIMAL).asRequired(), Field.lines("days", "Days of the week, empty for every day", "bookings.price_rule_day", Field.choice("weekday", "Day", WEEKDAYS).asRequired()),
                Field.text("fromTime", "When it starts at or after, such as 09:00"), Field.text("toTime", "And before, such as 12:00"), Field.of("fromDay", "From this date", Kind.DATE).hiddenInList(), Field.of("toDay", "Until this date", Kind.DATE).hiddenInList(),
                whole("fullFrom", "When at least this % of the day is taken").hiddenInList(), whole("daysMost", "When booked at most so many days ahead").hiddenInList(), whole("daysLeast", "When booked at least so many days ahead").hiddenInList(),
                Field.of("active", "In use", Kind.YES_NO).startingWith("true"))
                .beforeSave(d -> {
                    if (d.number("percent") != null && (d.number("percent").signum() == 0 || d.number("percent").compareTo(new BigDecimal(-100)) < 0 || d.number("percent").compareTo(new BigDecimal(500)) > 0)) d.problem("percent", "Use between -100 and 500, and not 0.");
                    for (var f : List.of("fromTime", "toTime")) if (d.text(f) != null && !d.text(f).matches("([01][0-9]|2[0-3]):[0-5][0-9]")) d.problem(f, "Write a time like 09:00.");
                    if (d.problems().isEmpty() && d.text("fromTime") != null && d.text("toTime") != null && d.text("fromTime").compareTo(d.text("toTime")) >= 0) d.problem("toTime", "This is not after the first time.");
                    if (d.get("fullFrom") instanceof Number n && (n.intValue() < 1 || n.intValue() > 100)) d.problem("fullFrom", "Use between 1 and 100.");
                    for (var f : List.of("daysMost", "daysLeast")) if (d.get(f) instanceof Number n && (n.intValue() < 0 || n.intValue() > 730)) d.problem(f, "Use between 0 and 730.");
                    if (d.get("daysMost") instanceof Number most && d.get("daysLeast") instanceof Number least && most.intValue() < least.intValue()) d.problem("daysMost", "This is less than the other number, so it never happens.");
                    if (d.get("fromDay") != null && d.get("toDay") != null && d.date("toDay").isBefore(d.date("fromDay"))) d.problem("toDay", "This is before the first date.");
                });
    }

    @Bean
    ModuleManifest bookingsManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(BookingRules.OVERRIDE, "Go around notice times and working hours, and cancel without keeping a deposit", false, Staff.NOTHING),
                new Permission(BookingMoney.PAY, "Record payments and refunds of bookings", false, Staff.NOTHING), new Permission(BookingMoney.BILL, "Start invoices for bookings", false, Staff.NOTHING),
                new Permission(REPORTS, "See booking reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change booking settings", false, Staff.NOTHING)));
        for (var key : List.of(BOOKING, SESSION, WAITING, SERVICE, RESOURCE, SCHEDULE, DAY_OFF, CANCEL_RULE, PRICE_RULE, Bookings.PASS, Bookings.PASS_TYPE)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("bookings", "Bookings", List.of("contacts", "catalogue", "accounting"), all);
    }
}
