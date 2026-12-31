package com.modulyard.hotel.internal;

import static com.modulyard.hotel.Hotel.*;

import com.modulyard.accounting.RunningBillType;
import com.modulyard.accounting.RunningBills;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
class HotelTypes {

    static final String REPORTS = "hotel.reports.see", SETTINGS = "hotel.settings.manage", CLOSE = "hotel.day.close";
    static final String[] WEEKDAYS = {"MONDAY", "Monday", "TUESDAY", "Tuesday", "WEDNESDAY", "Wednesday", "THURSDAY", "Thursday", "FRIDAY", "Friday", "SATURDAY", "Saturday", "SUNDAY", "Sunday"};
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = lng("note", "Note for us");

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field decimal(String name, String title) { return Field.of(name, title, Kind.DECIMAL); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field moment(String name, String title) { return Field.of(name, title, Kind.MOMENT).asReadOnly().hiddenInList(); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field file(String name, String title) { return Field.of(name, title, Kind.FILE).hiddenInList(); }
    private static void between(Draft d, String field, int least, int most) { if (d.get(field) instanceof Integer n && (n < least || n > most)) d.problem(field, "Use " + least + " to " + most + "."); }
    private static void notBelowZero(Draft d, String... fields) { for (var f : fields) if (d.number(f) != null && d.number(f).signum() < 0) d.problem(f, "This cannot be below zero."); }

    @Bean static ModuleTables hotelTables() { return new ModuleTables("hotel", List.of("contacts", "catalogue", "accounting")); }
    @Bean
    static PersonalData hotelPersonalData() {
        return new PersonalData(Place.of("Registration cards of the hotel", "hotel.guest_card").delete(),
                Place.of("Hotel reservations", "hotel.reservation").erase("guest", "wishes", "note", "car", "comes_at").busyWhen("t.state IN ('OFFER', 'BOOKED', 'IN_HOUSE')", "There is a hotel reservation that is not finished."),
                Place.of("Groups in the hotel", "hotel.stay_group").erase("note").busyWhen("t.state IN ('OPEN', 'SURE')", "There is a group in the hotel that is not finished."));
    }
    @Bean NumberSeries hotelStayNumbers() { return new NumberSeries("STAY", "Hotel reservations"); }
    @Bean NumberSeries hotelGroupNumbers() { return new NumberSeries("GROUP", "Hotel groups"); }

    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }

    @Bean
    RecordType hotelReservation(Stays rules, Access access) {
        Predicate<Rec> coming = r -> Stays.COMING.contains(r.text("state"));
        return new RecordType(RESERVATION, "Hotel reservation", "Hotel reservations", "hotel.reservation", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.link("contactId", "Who booked", Contacts.CONTACT).asRequired(), Field.text("guest", "Guest, when it is somebody else").searchable(), date("arrival", "Arrival").asRequired().startingWith("TODAY"), date("departure", "Departure").asRequired(),
                whole("nights", "Nights").asReadOnly(), Field.link("typeId", "Room type", ROOM_TYPE).asRequired(), Field.link("roomId", "Room. Can wait until they arrive", ROOM), whole("adults", "Adults").asRequired().startingWith("2"), whole("children", "Children").hiddenInList(),
                Field.choice("state", "State", "OFFER", "Offer", "BOOKED", "Booked", "IN_HOUSE", "In the hotel", "OUT", "Left", "NO_SHOW", "Did not come", "CANCELLED", "Cancelled").asReadOnly(),
                Field.link("planId", "Price plan. Left empty, the first that fits", PLAN).hiddenInList(), money("nightPrice", "Agreed price of a night, instead of the plan's").hiddenInList(),
                Field.lines("extras", "Extras", "hotel.reservation_extra", Field.link("extraId", "Extra", EXTRA).asRequired(), decimal("quantity", "How many").startingWith("1"), money("price", "Price for one, empty for the usual one")),
                Field.choice("channel", "Booked", "PHONE", "By phone or here", "EMAIL", "By message", "ONLINE", "On our site", "AGENT", "Through an agent or site", "WALK_IN", "Walked in").startingWith("PHONE"), Field.link("agentId", "Agent or booking site", Contacts.CONTACT).hiddenInList(),
                Field.text("agentRef", "Their number").searchable().hiddenInList(), decimal("commission", "Commission, % of the room").hiddenInList(), Field.link("groupId", "Group", GROUP).hiddenInList(), date("offerUntil", "Only an offer, until").hiddenInList(),
                money("roomTotal", "Rooms").asReadOnly().hiddenInList(), money("extraTotal", "Meals and extras").asReadOnly().hiddenInList(), money("taxTotal", "Tax of the town").asReadOnly().hiddenInList(), money("total", "Total").asReadOnly(), money("deposit", "Deposit. Left empty, as the plan says").hiddenInList(),
                date("freeUntil", "Free to cancel until").asReadOnly().hiddenInList(), money("cancelFee", "Costs of cancelling").asReadOnly().hiddenInList(), Field.text("comesAt", "Comes at, such as 18:00").hiddenInList(), Field.text("car", "Number plate").hiddenInList(), lng("wishes", "What they asked for"), NOTE,
                yes("doNotDisturb", "Do not disturb").hiddenInList(), yes("outside", "Go around the rules of price, size and free rooms").hiddenInList(), moment("inAt", "Checked in at"), moment("outAt", "Checked out at"), moment("registeredAt", "Checked in online at"), moment("cancelledAt", "Cancelled at"), Field.text("cancelReason", "Why it was cancelled").asReadOnly().hiddenInList())
                .sortedBy("-arrival").beforeSave(rules::check).afterSave(rules::saved).lockedWhen(Stays::locked)
                .beforeArchive(r -> { if (Stays.OPEN.contains(r.text("state"))) throw Problem.conflict("Cancel this reservation first."); })
                .printed(r -> r.is("state", "OFFER") ? "Offer" : "Reservation", r -> null, "note", "channel", "agentId", "agentRef", "commission", "outside", "doNotDisturb", "inAt", "outAt", "registeredAt", "cancelledAt", "car", "roomId")
                .action(step(RESERVATION, "book", "They accepted", true, access, r -> r.is("state", "OFFER"), rules::book))
                .action(step(RESERVATION, "cancel", "Cancel reservation", true, access, coming, rules::cancel))
                .action(step(RESERVATION, "no_show", "Did not come", true, access, r -> r.is("state", "BOOKED") && !r.date("arrival").isAfter(java.time.LocalDate.now().plusDays(1)), rules::noShow))
                .action(step(RESERVATION, "undo_arrive", "Take back the check-in", true, access, r -> r.is("state", "IN_HOUSE"), rules::undoArrive))
                .action(step(RESERVATION, "undo_leave", "Take back the check-out", true, access, r -> r.is("state", "OUT"), rules::undoLeave))
                .action(step(RESERVATION, "back", "Put back to booked", true, access, r -> r.is("state", "NO_SHOW") || r.is("state", "CANCELLED"), rules::back))
                .action(new Action("charge_fee", "Charge the costs", Stays.MONEY, true, Stays::feeOpen, rules::chargeFee));
    }

    private static String words(Company.Current companies, BigDecimal amount) { return amount == null ? null : companies.get().currencyCode() + " " + companies.get().money(amount); }

    /** First the deposit, and once it is paid the rest. */
    static Function<Rec, BigDecimal> first(RunningBills bills) {
        return r -> r.number("deposit") == null || r.number("deposit").signum() == 0 || bills.paid(RESERVATION, r.id()).compareTo(r.number("deposit")) >= 0 ? null : r.number("deposit").subtract(bills.paid(RESERVATION, r.id()));
    }
    @Bean RunningBillType hotelStayBill(org.springframework.beans.factory.ObjectProvider<Stays> stays) { return new RunningBillType(RESERVATION, "Stay", Stays.MONEY, RESERVATION + ".edit", Stays.MONEY, r -> stays.getObject().worth(r), null, null); }
    @Bean RunningBillType hotelGroupBill(org.springframework.beans.factory.ObjectProvider<Stays> stays) { return new RunningBillType(GROUP, "Group", Stays.MONEY, GROUP + ".edit", Stays.MONEY, r -> stays.getObject().groupWorth(r), null, null); }
    @Bean
    OpenDocument openHotelReservation(Stays rules, RunningBills bills, TransactionTemplate transaction, Company.Current companies) {
        var most = first(bills);
        return new OpenDocument(RESERVATION, r -> List.of(), List.of(new OpenDocument.Answer("accept", "Accept the offer", true, r -> r.is("state", "OFFER"), g -> rules.book(g.record())),
                new OpenDocument.Answer("cancel", "Cancel the reservation", false, r -> Stays.COMING.contains(r.text("state")), g -> rules.cancel(g.record(), "By the guest" + (g.note() == null || g.note().isBlank() ? "" : ": " + g.note())))),
                new OpenDocument.Pay(r -> Stays.OPEN.contains(r.text("state")) && !r.is("state", "OFFER") ? words(companies, bills.payable(RESERVATION, r, most.apply(r))) : null, (r, back) -> bills.start(transaction.execute(t -> bills.ask(RESERVATION, r, most.apply(r), back)))));
    }

    @Bean
    RecordType hotelGroup(Groups rules, Access access) {
        return new RecordType(GROUP, "Hotel group", "Hotel groups", "hotel.stay_group", "name", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "Name, such as Wedding of Ada").asRequired().searchable(), Field.link("contactId", "Who booked", Contacts.CONTACT).asRequired(),
                date("arrival", "Arrival").asRequired(), date("departure", "Departure").asRequired(), Field.choice("state", "State", "OPEN", "Not sure yet", "SURE", "Sure", "OVER", "Over", "CANCELLED", "Cancelled").asReadOnly(),
                Field.choice("pays", "Whoever booked pays", "NOTHING", "Nothing, each guest pays", "ROOM", "Rooms and meals", "ALL", "Everything of the stay").startingWith("NOTHING"), Field.link("planId", "Price plan", PLAN).hiddenInList(), date("releaseOn", "Rooms without a name are free again on").hiddenInList(),
                Field.lines("rooms", "Rooms that are kept", "hotel.group_rooms", Field.link("typeId", "Room type", ROOM_TYPE).asRequired(), whole("rooms", "Rooms").asRequired(), whole("people", "People in each"), money("price", "Agreed price of a night")), NOTE)
                .sortedBy("-arrival").beforeSave(rules::check).afterSave(rules::saved).lockedWhen(Groups::locked).beforeArchive(r -> { if (r.is("state", "OPEN") || r.is("state", "SURE")) throw Problem.conflict("Cancel or finish this group first."); })
                .action(step(GROUP, "sure", "They are sure", true, access, r -> r.is("state", "OPEN"), rules::sure))
                .action(step(GROUP, "make", "Make the reservations", true, access, r -> (r.is("state", "OPEN") || r.is("state", "SURE")) && !r.lines("rooms").isEmpty(), rules::make))
                .action(step(GROUP, "over", "It is over", true, access, r -> r.is("state", "SURE"), rules::over))
                .action(step(GROUP, "cancel", "Cancel the group", true, access, r -> r.is("state", "OPEN") || r.is("state", "SURE"), rules::cancel));
    }

    @Bean
    RecordType hotelRoomType(DSLContext db) {
        return RecordType.forSetUp(ROOM_TYPE, "Room type", "Room types", "hotel.room_type", "name", Field.text("name", "Name, such as Double room").asRequired().searchable(), lng("about", "What guests read about it"), Field.text("beds", "Beds, such as 1 large bed"), decimal("size", "Size, m²").hiddenInList(),
                lng("things", "What is in the room, one on each line"), whole("people", "People in the price").asRequired().startingWith("2"), whole("most", "Most people").asRequired().startingWith("2"), money("adultPrice", "One more adult, each night").hiddenInList(), money("childPrice", "One child, each night").hiddenInList(),
                whole("cleanMinutes", "Minutes to clean it after a guest").startingWith("30").hiddenInList(), Field.link("itemId", "Item, for its tax and account", Catalogue.ITEM).hiddenInList(), file("photo", "Photo"), file("photoTwo", "Second photo"), file("photoThree", "Third photo"), whole("place", "Place in the list").startingWith("0").hiddenInList(), yes("online", "Can be booked online").startingWith("true"))
                .beforeSave(d -> {
                    d.setIfEmpty("adultPrice", BigDecimal.ZERO);
                    d.setIfEmpty("childPrice", BigDecimal.ZERO);
                    d.setIfEmpty("cleanMinutes", 30);
                    d.setIfEmpty("place", 0);
                    between(d, "people", 1, 100);
                    between(d, "most", 1, 100);
                    between(d, "cleanMinutes", 0, 600);
                    notBelowZero(d, "adultPrice", "childPrice");
                    if (d.number("size") != null && d.number("size").signum() <= 0) d.problem("size", "Enter a size above zero.");
                    if (d.get("people") instanceof Integer a && d.get("most") instanceof Integer b && b < a) d.problem("most", "This is less than the people in the price.");
                })
                .beforeArchive(r -> {
                    if (db.fetchOne("SELECT 1 FROM hotel.room WHERE type_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("There are rooms of this type. Change or archive them first.");
                    if (db.fetchOne("SELECT 1 FROM hotel.reservation WHERE type_id = ?::uuid AND state IN ('OFFER', 'BOOKED', 'IN_HOUSE') AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("There are reservations for this type.");
                });
    }
    @Bean
    RecordType hotelRoom(DSLContext db) {
        return RecordType.forSetUp(ROOM, "Hotel room", "Hotel rooms", "hotel.room", "name", Field.text("name", "Number or name").asRequired().searchable(), Field.link("typeId", "Room type", ROOM_TYPE).asRequired(), Field.text("floor", "Floor or house"), Field.choice("clean", "Is", "DIRTY", "To clean", "CLEAN", "Clean", "CHECKED", "Clean and checked").asReadOnly(),
                Field.link("nextToId", "Door to room", ROOM).hiddenInList(), yes("stepFree", "Without steps").hiddenInList(), yes("smoking", "Smoking allowed").hiddenInList(), NOTE)
                .beforeSave(d -> {
                    d.setIfEmpty("clean", "CLEAN");
                    var id = d.isNew() ? null : d.before().id();
                    if (d.text("name") != null && db.fetchOne("SELECT 1 FROM hotel.room WHERE lower(name) = lower(?) AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("name"), id) != null) d.problem("name", "There is a room with this name.");
                    if (id != null && id.equals(d.link("nextToId"))) d.problem("nextToId", "Choose another room.");
                })
                .beforeArchive(r -> { if (db.fetchOne("SELECT 1 FROM hotel.reservation WHERE room_id = ?::uuid AND state IN ('OFFER', 'BOOKED', 'IN_HOUSE') AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("Guests have this room. Move them first."); });
    }

    @Bean
    RecordType hotelPlan(DSLContext db) {
        return RecordType.forSetUp(PLAN, "Price plan", "Price plans", "hotel.plan", "name", Field.text("name", "Name, such as With breakfast").asRequired().searchable(), lng("about", "What guests read about it"),
                Field.lines("prices", "Prices of a night, with tax", "hotel.plan_price", Field.link("typeId", "Room type", ROOM_TYPE).asRequired(), money("price", "A night").asRequired(), money("weekend", "A night of the weekend, when it is different")),
                Field.link("baseId", "Or follow the prices of another plan", PLAN), decimal("changePercent", "And change them by, %, such as -10"),
                Field.choice("board", "Meals", "NONE", "Only the room", "BREAKFAST", "Breakfast", "HALF", "Breakfast and dinner", "FULL", "All meals", "ALL", "All meals and drinks").startingWith("NONE"), money("boardAdult", "Meals for an adult, each day").hiddenInList(), money("boardChild", "Meals for a child, each day").hiddenInList(), Field.link("boardItemId", "Item of the meals, for their tax", Catalogue.ITEM).hiddenInList(),
                Field.lines("longer", "Less for a longer stay", "hotel.plan_longer", whole("nights", "From so many nights").asRequired(), decimal("percent", "Less, %").asRequired()),
                whole("leastNights", "Fewest nights").hiddenInList(), whole("mostNights", "Most nights").hiddenInList(), whole("leastAhead", "Booked at least so many days before").hiddenInList(), whole("mostAhead", "Booked at most so many days before").hiddenInList(), date("fromDay", "Nights from").hiddenInList(), date("toDay", "Nights until").hiddenInList(),
                whole("freeDays", "Free to cancel until so many days before. Empty: never free"), Field.choice("fee", "Cancelling later costs", "FIRST", "The first night", "HALF", "Half of the stay", "ALL", "The whole stay").startingWith("FIRST"), decimal("depositPercent", "Deposit, % of the total"),
                Field.text("code", "Only with this code").hiddenInList(), whole("place", "Place in the list").startingWith("0").hiddenInList(), yes("online", "Can be booked online").startingWith("true"))
                .beforeSave(d -> {
                    d.setIfEmpty("board", "NONE");
                    d.setIfEmpty("fee", "FIRST");
                    d.setIfEmpty("boardAdult", BigDecimal.ZERO);
                    d.setIfEmpty("boardChild", BigDecimal.ZERO);
                    d.setIfEmpty("place", 0);
                    notBelowZero(d, "boardAdult", "boardChild");
                    for (var f : List.of("leastNights", "mostNights", "freeDays")) between(d, f, f.equals("freeDays") ? 0 : 1, 365);
                    between(d, "leastAhead", 0, 1000);
                    between(d, "mostAhead", 0, 1000);
                    if (d.number("depositPercent") != null && (d.number("depositPercent").signum() < 0 || d.number("depositPercent").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("depositPercent", "Use 0 to 100.");
                    if (d.number("changePercent") != null && (d.number("changePercent").compareTo(BigDecimal.valueOf(-100)) < 0 || d.number("changePercent").compareTo(BigDecimal.valueOf(1000)) > 0)) d.problem("changePercent", "Use -100 to 1,000.");
                    if (d.get("fromDay") != null && d.get("toDay") != null && d.date("toDay").isBefore(d.date("fromDay"))) d.problem("toDay", "This is before the first day.");
                    if (d.lines("prices").isEmpty() && d.link("baseId") == null) d.problem("prices", "Enter prices, or choose a plan to follow.");
                    var types = d.lines("prices").stream().map(l -> l.get("typeId")).filter(java.util.Objects::nonNull).toList();
                    if (types.size() != java.util.Set.copyOf(types).size()) d.problem("prices", "A room type is here twice.");
                    for (var l : d.lines("prices")) for (var f : List.of("price", "weekend")) if (l.get(f) instanceof BigDecimal x && x.signum() < 0) d.problem("prices", "A price cannot be below zero.");
                    for (var l : d.lines("longer")) if (l.get("nights") instanceof Integer n && (n < 2 || n > 365) || l.get("percent") instanceof BigDecimal p && (p.signum() <= 0 || p.compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("longer", "Use 2 to 365 nights, and 1 to 100%.");
                    var id = d.isNew() ? null : d.before().id();
                    var next = d.link("baseId");
                    for (int i = 0; next != null && i < 10; i++) {
                        if (next.equals(id)) { d.problem("baseId", "These plans follow each other in a circle."); break; }
                        next = db.fetchSingle("SELECT base_id FROM hotel.plan WHERE id = ?::uuid", next).get(0, java.util.UUID.class);
                    }
                });
    }
    @Bean
    RecordType hotelSeason() {
        return RecordType.forSetUp(SEASON, "Other price or rule", "Seasons and rules", "hotel.season", "name", Field.text("name", "Name, such as High season").asRequired().searchable(), date("firstDay", "First night").asRequired(), date("lastDay", "Last night").asRequired(),
                Field.lines("days", "Only on these days, empty for every day", "hotel.season_day", Field.choice("weekday", "Day", WEEKDAYS).asRequired()), Field.link("typeId", "Only this room type", ROOM_TYPE), Field.link("planId", "Only this price plan", PLAN),
                decimal("percent", "Price changes by, %, such as 25 or -15"), money("price", "Or the price of a night is"), whole("leastNights", "Fewest nights for guests who arrive then"), yes("closed", "Nothing is sold"), yes("noArrival", "Nobody arrives"), yes("noDeparture", "Nobody leaves"))
                .sortedBy("-firstDay").beforeSave(d -> {
                    if (d.get("firstDay") != null && d.get("lastDay") != null && d.date("lastDay").isBefore(d.date("firstDay"))) d.problem("lastDay", "This is before the first night.");
                    between(d, "leastNights", 1, 365);
                    notBelowZero(d, "price");
                    if (d.number("percent") != null && (d.number("percent").compareTo(BigDecimal.valueOf(-100)) < 0 || d.number("percent").compareTo(BigDecimal.valueOf(1000)) > 0)) d.problem("percent", "Use -100 to 1,000.");
                    if (d.get("percent") == null && d.get("price") == null && d.get("leastNights") == null && !d.yes("closed") && !d.yes("noArrival") && !d.yes("noDeparture")) d.problem("percent", "Say what is different on these days.");
                });
    }
    @Bean
    RecordType hotelExtra() {
        return RecordType.forSetUp(EXTRA, "Hotel extra", "Hotel extras", "hotel.extra", "name", Field.text("name", "Name, such as Parking").asRequired().searchable(), lng("about", "What guests read about it"), money("price", "Price, with tax").asRequired(),
                Field.choice("per", "For", "STAY", "The whole stay", "NIGHT", "Each night", "PERSON", "Each person", "PERSON_NIGHT", "Each person and night").startingWith("STAY"), Field.link("itemId", "Item, for its tax and account", Catalogue.ITEM).hiddenInList(), yes("online", "Can be booked online").startingWith("true"))
                .beforeSave(d -> { d.setIfEmpty("per", "STAY"); notBelowZero(d, "price"); });
    }

    @Bean
    RecordType hotelBlock(Desk desk) {
        return new RecordType(BLOCK, "Room out of order", "Rooms out of order", "hotel.block", "name", Field.text("name", "Why, such as New bathroom").asRequired().searchable(), Field.link("roomId", "Room", ROOM).asRequired(), date("firstDay", "First night").asRequired().startingWith("TODAY"), date("lastDay", "Last night. Left empty, only the first"),
                Field.choice("reason", "Kind", "REPAIR", "Repair", "OWN_USE", "Our own use", "CLOSED", "Closed", "CALENDAR", "Taken on another site").startingWith("REPAIR"), Field.link("calendarId", "From calendar", CALENDAR).asReadOnly().hiddenInList(), Field.text("outsideKey", "Their key").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-firstDay").beforeSave(desk::checkBlock).afterSave(desk::savedBlock).beforeArchive(desk::removeBlock);
    }
    @Bean
    RecordType hotelCalendar(Desk desk) {
        return RecordType.forSetUp(CALENDAR, "Calendar of another site", "Calendars of other sites", "hotel.calendar", "name", Field.text("name", "Name of the site").asRequired().searchable(), Field.link("roomId", "Room", ROOM).asRequired(), Field.text("address", "Address of their calendar, ending in .ics").hiddenInList(),
                Field.of("readAt", "Read at", Kind.MOMENT).asReadOnly(), Field.text("trouble", "Trouble").asReadOnly())
                .beforeSave(desk::checkCalendar).afterSave(c -> { if (c.text("address") != null) desk.ask(c.id(), java.time.OffsetDateTime.now()); });
    }
    @Bean
    RecordType hotelCard(DSLContext db) {
        return new RecordType(CARD, "Registration card", "Registration cards", "hotel.guest_card", "name", Field.text("name", "Full name").asRequired().searchable(), Field.link("reservationId", "Reservation", RESERVATION).asRequired(), date("born", "Date of birth").hiddenInList(), Field.text("nationality", "Nationality"),
                Field.choice("document", "Document", "PASSPORT", "Passport", "ID", "Identity card", "LICENCE", "Driving licence", "OTHER", "Something else").hiddenInList(), Field.text("documentNumber", "Its number").hiddenInList(), date("documentEnds", "It ends on").hiddenInList(), lng("address", "Address"),
                Field.choice("purpose", "Here for", "HOLIDAY", "Holiday", "WORK", "Work", "OTHER", "Something else").hiddenInList(), yes("checked", "We saw the document"), Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly().hiddenInList(), moment("signedAt", "Confirmed at"), yes("online", "Filled in online").asReadOnly().hiddenInList())
                .beforeSave(d -> {
                    if (d.get("born") != null && d.date("born").isAfter(java.time.LocalDate.now())) d.problem("born", "This day has not come yet.");
                    if (d.link("reservationId") == null || !d.isNew()) return;
                    // The first card is of the person who booked, unless the reservation says somebody else.
                    var r = db.fetchSingle("SELECT contact_id, guest, (SELECT count(*) FROM hotel.guest_card g WHERE g.reservation_id = r.id) FROM hotel.reservation r WHERE id = ?::uuid", d.link("reservationId"));
                    if (r.get(1) == null && r.get(2, Integer.class) == 0) d.set("contactId", r.get(0));
                }).printed(r -> "Registration card", r -> "Signature:\n\n\n______________________________", "online", "checked", "contactId");
    }
    @Bean
    RecordType hotelRequest(Desk desk, Access access) {
        return new RecordType(REQUEST, "Guest request", "Guest requests", "hotel.request", "name", Field.text("name", "What. Left empty, as the kind says").searchable(), Field.choice("kind", "Kind", "WAKE_UP", "Wake-up call", "TAXI", "Taxi", "THING", "Bring something", "CLEANING", "Clean", "REPAIR", "Something is broken", "COMPLAINT", "Complaint", "OTHER", "Something else").asRequired(),
                Field.link("reservationId", "Reservation", RESERVATION), Field.link("roomId", "Room", ROOM), date("date", "Day").startingWith("TODAY"), Field.text("time", "Time, such as 07:30"), Field.link("memberId", "Who does it", Field.MEMBER), Field.choice("state", "State", "OPEN", "Open", "DONE", "Done").asReadOnly(), moment("doneAt", "Done at"), NOTE)
                .sortedBy("-date").beforeSave(desk::checkRequest).action(step(REQUEST, "done", "Done", false, access, r -> r.is("state", "OPEN"), desk::done));
    }
    @Bean
    RecordType hotelFound(Company.Current companies) {
        return new RecordType(FOUND, "Found thing", "Lost and found", "hotel.found", "name", Field.text("name", "What was found").asRequired().searchable(), date("date", "Found on").startingWith("TODAY"), Field.link("roomId", "Room", ROOM), Field.link("reservationId", "Reservation", RESERVATION).hiddenInList(), Field.text("keptAt", "Where it is now"), file("photo", "Photo"),
                Field.choice("state", "State", "KEPT", "We keep it", "ASKED", "We asked the guest", "RETURNED", "Given back", "GIVEN_AWAY", "Given away or thrown away").startingWith("KEPT"), date("keepUntil", "Keep it until. Left empty, 90 days"), NOTE)
                .sortedBy("-date").beforeSave(d -> { d.setIfEmpty("date", companies.get().today()); d.setIfEmpty("state", "KEPT"); d.setIfEmpty("keepUntil", d.date("date").plusDays(90)); });
    }

    @Bean
    ModuleManifest hotelManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(Desk.CLEAN, "Clean rooms and say when they are ready", false), new Permission(CLOSE, "Close the day of the hotel", false, Staff.NOTHING), new Permission(Stays.OVERRIDE, "Sell more rooms than are free, and go around the rules of prices", false, Staff.NOTHING),
                new Permission(Stays.MONEY, "Record payments and invoices of the hotel", false, Staff.NOTHING), new Permission(REPORTS, "See hotel reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change hotel settings", false, Staff.NOTHING)));
        for (var key : List.of(RESERVATION, GROUP, CARD, REQUEST, FOUND, BLOCK, ROOM_TYPE, ROOM, PLAN, SEASON, EXTRA, CALENDAR)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("hotel", "Hotel", List.of("contacts", "catalogue", "accounting"), all);
    }
}
