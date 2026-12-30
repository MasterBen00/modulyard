package com.modulyard.events.internal;

import static com.modulyard.events.Events.*;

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
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class EventTypes {

    static final String SELL = "events.desk.sell", DOOR = "events.door.work", MONEY = "events.money.change", REPORTS = "events.reports.see", SETTINGS = "events.settings.manage";
    private static final List<String> BASIS = List.of("contacts", "catalogue", "accounting");

    private static Field text(String name, String title) { return Field.text(name, title); }
    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field moment(String name, String title) { return Field.of(name, title, Kind.MOMENT); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field note() { return lng("note", "Note for us"); }
    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }
    private static Predicate<Rec> in(String... states) { return r -> List.of(states).contains(r.text("state")); }

    @Bean static ModuleTables eventsTables() { return new ModuleTables("events", BASIS); }
    @Bean
    static PersonalData eventsPersonalData() {
        var mine = "t.booking_id IN (SELECT b.id FROM events.booking b WHERE b.contact_id = who.contact)";
        return new PersonalData(Place.of("Bookings of tickets", "events.booking").where("t.contact_id = who.contact").erase("name = 'Erased'", "email", "phone", "stars_text", "note"), Place.of("Tickets", "events.ticket").where(mine).erase("name = 'Erased'", "email"),
                Place.of("Answers to questions of events", "events.answer").where(mine).erase("text = 'Erased'"),
                Place.of("Waiting lists of events", "events.waiting").where("lower(t.email) = (SELECT lower(c.email) FROM contacts.contact c WHERE c.id = who.contact)").erase("name = 'Erased'", "email = 'erased'", "phone"));
    }
    @Bean NumberSeries eventsBookingNumbers() { return new NumberSeries("TIX", "Bookings of tickets"); }
    @Bean
    ModuleManifest eventsManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(SELL, "Sell tickets and take payments", false, Staff.NOTHING), new Permission(DOOR, "Let guests in at the door", false, Staff.NOTHING), new Permission(MONEY, "Give money back, confirm without a payment, and put sales in the books", false, Staff.NOTHING),
                new Permission(REPORTS, "See the reports about events", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings of events", false, Staff.NOTHING)));
        for (var key : List.of(EVENT, HALL)) for (var type : types) if (type.key().equals(key)) all.addAll(type.permissions());
        for (var key : List.of(BOOKING, TICKET, WAITING, CODE)) for (var type : types) if (type.key().equals(key)) for (var p : type.permissions()) all.add(p.forStaff(Staff.NOTHING));
        return new ModuleManifest("events", "Events and tickets", BASIS, all);
    }
    @Bean RunningBillType eventsBookingBill(Box box) { return new RunningBillType(BOOKING, "Tickets", SELL, MONEY, MONEY, r -> r.number("total"), r -> r.is("state", "CANCELLED") ? "This booking was cancelled." : null, box::paid); }

    @Bean
    RecordType eventsHall(Seats rules) {
        return RecordType.forSetUp(HALL, "Hall", "Halls", "events.hall", "name", text("name", "Name").asRequired().searchable(), Field.of("address", "Address", Kind.LONG_TEXT), lng("directions", "How to get there. Guests read this"),
                Field.lines("areas", "Areas", "events.hall_area", text("name", "Name, such as Balcony").asRequired(), Field.choice("kind", "Kind", "SEATS", "Rows with seats", "FREE", "Sit or stand anywhere").asRequired().startingWith("FREE"), whole("places", "Places"), whole("seatRows", "Rows"), whole("seats", "Seats in a row"),
                        yes("letters", "Rows have letters").startingWith("true"), text("missing", "Seats that do not exist, such as A1, A2"), text("wheelchair", "Places for wheelchairs, such as C1")), note()).sortedBy("name").beforeSave(rules::check);
    }
    @Bean
    RecordType eventsEvent(Shows rules, Access access) {
        return new RecordType(EVENT, "Event", "Events", "events.event", "name", text("name", "Name").asRequired().searchable(), Field.choice("state", "State", "DRAFT", "Not on sale", "OPEN", "On sale", "CANCELLED", "Called off").asReadOnly(), text("category", "Kind, such as Concert").searchable(),
                moment("startsAt", "Starts").asRequired(), moment("endsAt", "Ends").asRequired(), moment("doorsAt", "Doors open").hiddenInList(), Field.link("hallId", "Hall", HALL), text("place", "Place, when it is no hall from the list").hiddenInList(), text("onlineLink", "Address to join online, only for guests").hiddenInList(),
                lng("about", "About it"), Field.of("picture", "Picture", Kind.FILE).hiddenInList(), yes("listed", "Show it on our page. Otherwise only with its address").hiddenInList().startingWith("true"),
                Field.lines("kinds", "Kinds of tickets", "events.event_kind", text("name", "Name, such as Adult").asRequired(), text("about", "What is included"), text("area", "Area of the hall"), money("price", "Price, with tax").asRequired().startingWith("0"), whole("places", "At most"), date("fromOn", "Sold from"), date("untilOn", "Sold until"), yes("hidden", "Only with a code that opens it")),
                whole("mostPeople", "People at most, all kinds together").hiddenInList(), whole("mostPerBooking", "Tickets in one booking, at most").hiddenInList().asRequired().startingWith("10"), moment("salesUntil", "Sold until. Left empty, until it starts").hiddenInList(), money("fee", "Fee for each booking").hiddenInList().asRequired().startingWith("0"), Field.link("taxGroupId", "Tax in the prices", Catalogue.TAX_GROUP).hiddenInList(),
                yes("payLater", "People can reserve and pay later").hiddenInList(), whole("payDays", "They have so many days to pay").hiddenInList().asRequired().startingWith("7"), whole("cancelDays", "Guests can cancel until so many days before. Left empty, never").hiddenInList(), yes("daily", "A ticket works once each day").hiddenInList(),
                Field.lines("programme", "Programme", "events.event_programme", moment("at", "When").asRequired(), text("title", "What").asRequired(), text("who", "Who"), text("room", "Where"), text("about", "About it")),
                Field.lines("questions", "Questions to buyers", "events.event_question", text("text", "Question").asRequired(), Field.choice("kind", "Answer", "TEXT", "Text", "YES_NO", "Yes or no", "CHOICE", "One of these").asRequired().startingWith("TEXT"), text("choices", "Answers, with a comma between them"), yes("each", "Ask for each ticket"), yes("needed", "Has to be answered")),
                lng("rules", "Good to know. Guests read this"), Field.lines("crew", "Who works", "events.event_crew", text("name", "Name").asRequired(), text("job", "What"), moment("fromAt", "From"), moment("untilAt", "Until"), text("phone", "Phone")),
                Field.lines("costs", "Budget", "events.event_cost", text("text", "What for").asRequired(), yes("income", "Comes in, such as a sponsor"), money("planned", "Planned").asRequired().startingWith("0"), money("actual", "Really")).sensitive(MONEY), note())
                .sortedBy("-startsAt").beforeSave(rules::check).afterSave(rules::saved).beforeArchive(rules::archive).lockedWhen(r -> r.is("state", "CANCELLED") ? Optional.of("This event was called off.") : Optional.empty())
                .action(step(EVENT, "open", "Put it on sale", true, access, in("DRAFT"), rules::open)).action(step(EVENT, "pause", "Take it off sale", true, access, in("OPEN"), rules::pause)).action(step(EVENT, "callOff", "Call it off", true, access, in("DRAFT", "OPEN"), rules::callOff));
    }
    @Bean
    RecordType eventsCode(Shows rules) {
        return new RecordType(CODE, "Discount code", "Discount codes", "events.code", "name", text("name", "Code").asRequired().searchable(), Field.link("eventId", "Event. Left empty, for all", EVENT), Field.of("percent", "Takes off, in %", Kind.DECIMAL).asRequired().startingWith("0"), money("amount", "And this amount from each ticket").asRequired().startingWith("0"),
                whole("most", "Bookings at most"), date("untilOn", "Valid until"), yes("opens", "Opens kinds of tickets that others do not see"), note()).sortedBy("name").beforeSave(rules::checkCode);
    }
    @Bean
    RecordType eventsBooking(Box box, Access access, Post post) {
        return new RecordType(BOOKING, "Booking", "Bookings", "events.booking", "number", text("number", "Number").asReadOnly().searchable(), Field.link("eventId", "Event", EVENT).asReadOnly(), text("name", "Name").asReadOnly().searchable(), Field.of("email", "Email", Kind.EMAIL).asReadOnly().searchable(), Field.of("phone", "Phone", Kind.PHONE).asReadOnly().hiddenInList(), Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly().hiddenInList(),
                Field.choice("state", "State", "HELD", "Being bought", "RESERVED", "Reserved, not paid", "CONFIRMED", "Sold", "CANCELLED", "Cancelled").asReadOnly(), Field.choice("channel", "Sold", "ONLINE", "Online", "DESK", "By us", "WAITING", "From the waiting list").asReadOnly(), moment("holdUntil", "Kept until").asReadOnly().hiddenInList(), whole("places", "Tickets").asReadOnly(), money("total", "Price").asReadOnly(),
                money("fee", "Fee in it").asReadOnly().hiddenInList(), money("saved", "Saved with the code").asReadOnly().hiddenInList(), Field.link("codeId", "Discount code", CODE).asReadOnly().hiddenInList(), moment("confirmedAt", "Sold at").asReadOnly().hiddenInList(), moment("cancelledAt", "Cancelled at").asReadOnly().hiddenInList(), yes("billed", "In the books").asReadOnly().hiddenInList(),
                whole("stars", "Stars").asReadOnly().hiddenInList(), lng("starsText", "What they said").asReadOnly(), note())
                .sortedBy("-number").createdBySystem().beforeArchive(r -> { if (!r.is("state", "CANCELLED")) throw Problem.conflict("Cancel it first."); })
                .action(new Action("confirm", "Confirm it without a payment", MONEY, true, in("HELD", "RESERVED"), r -> box.confirm(box.hold(r.id()), "confirmed without a payment")))
                .action(step(BOOKING, "send", "Send the tickets again", false, access, r -> r.is("state", "CONFIRMED") && r.text("email") != null, r -> post.tickets(box.get(EVENT, r.link("eventId")), r, box.tickets(r.id()))));
    }
    @Bean
    RecordType eventsTicket(Box box, Access access) {
        return new RecordType(TICKET, "Ticket", "Tickets", "events.ticket", "code", text("code", "Code").asReadOnly().searchable(), text("name", "Name").asReadOnly().searchable(), Field.of("email", "Email", Kind.EMAIL).asReadOnly().hiddenInList().searchable(), Field.link("eventId", "Event", EVENT).asReadOnly(), Field.link("bookingId", "Booking", BOOKING).asReadOnly(), text("kind", "Kind").asReadOnly(), Field.of("kindId", "Line", Kind.TEXT).asReadOnly().hiddenInList(),
                text("area", "Area").asReadOnly(), text("seat", "Seat").asReadOnly(), money("price", "Price").asReadOnly(), Field.choice("state", "State", "HELD", "Not sold yet", "VALID", "Valid", "USED", "Came in", "CANCELLED", "Cancelled").asReadOnly(), moment("cameAt", "Came in at").asReadOnly().hiddenInList())
                .sortedBy("-createdAt").createdBySystem().beforeArchive(r -> { if (!r.is("state", "CANCELLED")) throw Problem.conflict("Cancel it first."); })
                .action(step(TICKET, "cancel", "Cancel this ticket", true, access, in("HELD", "VALID"), r -> { var b = box.hold(r.link("bookingId")); box.cancelTicket(b, box.get(TICKET, r.id()), "cancelled"); box.tidy(r.link("eventId")); }));
    }
    @Bean
    RecordType eventsWaiting(Access access, ObjectProvider<Records> records) {
        return new RecordType(WAITING, "On the waiting list", "Waiting list", "events.waiting", "name", text("name", "Name").asReadOnly().searchable(), Field.of("email", "Email", Kind.EMAIL).asReadOnly().searchable(), Field.of("phone", "Phone", Kind.PHONE).asReadOnly().hiddenInList(), Field.link("eventId", "Event", EVENT).asReadOnly(), text("kind", "Kind of ticket").asReadOnly(), Field.of("kindId", "Line", Kind.TEXT).asReadOnly().hiddenInList(),
                whole("places", "Places").asReadOnly(), Field.choice("state", "State", "WAITING", "Waits", "OFFERED", "Got places", "CANCELLED", "Cancelled").asReadOnly(), Field.link("bookingId", "Booking", BOOKING).asReadOnly().hiddenInList()).sortedBy("createdAt").createdBySystem()
                .action(step(WAITING, "remove", "Take off the list", true, access, in("WAITING"), r -> records.getObject().set(WAITING, r.id(), Map.of("state", "CANCELLED"), "taken off the list")));
    }
}
