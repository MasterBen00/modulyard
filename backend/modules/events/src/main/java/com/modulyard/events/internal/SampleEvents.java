package com.modulyard.events.internal;

import static com.modulyard.events.Events.*;
import static com.modulyard.events.internal.Seats.with;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A concert with seats, a conference and a tasting, with invented people. */
@Component
class SampleEvents implements SampleData.Part {

    private static final String[] PEOPLE = {"Ines Carter", "Jonas Bell", "Amira Haddad", "Tom Fletcher", "Lucia Romano", "Erik Sund", "Grace Obi", "Peter Novak"};

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Box box;
    private final Visitors visitors;
    private final com.modulyard.accounting.RunningBills bills;
    private final Door door;

    SampleEvents(Records records, DSLContext db, Company.Current companies, Settings settings, Box box, Visitors visitors, com.modulyard.accounting.RunningBills bills, Door door) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.box = box;
        this.visitors = visitors;
        this.bills = bills;
        this.door = door;
    }

    @Override public int order() { return 106; }

    private OffsetDateTime at(LocalDate day, int hour) { return day.atTime(hour, 0).atZone(companies.get().timeZone()).toOffsetDateTime(); }
    private Rec sell(UUID event, int person, String kind, int places, List<String> seats, boolean paid) {
        var e = records.get(EVENT, event);
        var id = Box.kinds(e).stream().filter(k -> k.name().equals(kind)).findFirst().orElseThrow().id();
        var email = PEOPLE[person].toLowerCase().replace(' ', '.') + "@example.com";
        var b = box.create(new Box.Order(event, List.of(new Box.Pick(id, places, seats)), new Box.Buyer(PEOPLE[person], email, null), null, List.of()), "ONLINE", visitors.customer(PEOPLE[person], email, null, "bought tickets"), "RESERVED", paid ? null : OffsetDateTime.now().plusDays(1), true);
        if (!paid) return b;
        if (b.number("total").signum() == 0) box.confirm(b, "registered");
        else bills.pay(BOOKING, b, new com.modulyard.accounting.RunningBills.Pay(b.number("total"), db.fetchSingle("SELECT id FROM accounting.account WHERE kind = 'BANK' AND archived_at IS NULL ORDER BY code LIMIT 1").get(0, UUID.class), "CARD", null, null, null));
        return box.get(BOOKING, b.id());
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM events.event LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = companies.get().today();
        settings.save(new Settings.Values(true, "Concerts, talks and evenings with good food. All of them in the middle of town.", "Please send the money to our account at Example Bank.", 15, 24, true, true, null));
        var hall = records.create(HALL, with("name", "Old Mill Theatre", "address", "4 Mill Lane\nRiverside", "directions", "Two minutes from the station. The entrance for wheelchairs is on the river side.", "areas", List.of(
                with("name", "Stalls", "kind", "SEATS", "seatRows", 8, "seats", 14, "letters", true, "missing", "A1, A14", "wheelchair", "H1, H14"), with("name", "Balcony", "kind", "SEATS", "seatRows", 3, "seats", 10, "letters", false), with("name", "Standing", "kind", "FREE", "places", 40))));

        var concert = records.create(EVENT, with("name", "River Lights: an evening of piano and strings", "category", "Concert", "startsAt", at(today.plusDays(12), 19), "endsAt", at(today.plusDays(12), 22), "doorsAt", at(today.plusDays(12), 18), "hallId", hall,
                "about", "Five musicians play from sunset until night, from quiet piano pieces to a loud end. With a break of twenty minutes.", "listed", true, "mostPerBooking", 8, "fee", new BigDecimal("1.50"), "payLater", true, "payDays", 5, "cancelDays", 3, "rules", "Please come before the first piece starts. Late guests can go in during the break.",
                "kinds", List.of(with("name", "Stalls", "about", "Seat downstairs", "area", "Stalls", "price", new BigDecimal("32")), with("name", "Stalls, under 18", "area", "Stalls", "price", new BigDecimal("16")), with("name", "Balcony", "about", "The best sound", "area", "Balcony", "price", new BigDecimal("24")), with("name", "Standing", "area", "Standing", "price", new BigDecimal("14"))),
                "programme", List.of(with("at", at(today.plusDays(12), 19), "title", "First half", "who", "Lindgren Trio"), with("at", at(today.plusDays(12), 20), "title", "Second half", "who", "All five")),
                "crew", List.of(with("name", "Maya Reed", "job", "Door", "fromAt", at(today.plusDays(12), 17), "untilAt", at(today.plusDays(12), 23)), with("name", "Omar Diaz", "job", "Sound", "fromAt", at(today.plusDays(12), 14), "untilAt", at(today.plusDays(12), 23))),
                "costs", List.of(with("text", "Musicians", "planned", new BigDecimal("1200")), with("text", "Hall", "planned", new BigDecimal("450"), "actual", new BigDecimal("450")), with("text", "Riverside Savings Bank, sponsor", "income", true, "planned", new BigDecimal("800")))));
        records.act(EVENT, concert, "open");
        records.create(CODE, with("name", "RIVER10", "eventId", concert, "percent", BigDecimal.TEN, "amount", BigDecimal.ZERO, "most", 50));
        sell(concert, 0, "Stalls", 2, List.of("D7", "D8"), true);
        sell(concert, 1, "Stalls", 4, List.of("C5", "C6", "C7", "C8"), true);
        sell(concert, 2, "Balcony", 2, null, true);
        sell(concert, 3, "Standing", 3, null, true);
        sell(concert, 4, "Stalls", 2, null, false);

        var talk = records.create(EVENT, with("name", "Small Shops Day", "category", "Conference", "startsAt", at(today.plusDays(33), 9), "endsAt", at(today.plusDays(33), 17), "place", "Harbour House, 12 Quay Street", "about", "One day for people who run a shop: talks in the morning, and tables to ask questions in the afternoon. Lunch is included.", "listed", true, "mostPeople", 80, "mostPerBooking", 5, "payDays", 7, "fee", BigDecimal.ZERO,
                "kinds", List.of(with("name", "Early ticket", "price", new BigDecimal("45"), "places", 20, "untilOn", today.plusDays(14)), with("name", "Ticket", "price", new BigDecimal("60")), with("name", "Speaker", "price", BigDecimal.ZERO, "hidden", true)),
                "questions", List.of(with("text", "What do you eat?", "kind", "CHOICE", "choices", "Everything, Vegetarian, Vegan", "each", true, "needed", true), with("text", "What would you like to learn?", "kind", "TEXT")),
                "programme", List.of(with("at", at(today.plusDays(33), 9), "title", "Prices that people understand", "who", "Hana Lee", "room", "Main room"), with("at", at(today.plusDays(33), 11), "title", "A window that sells", "who", "Paul Marsh", "room", "Main room"), with("at", at(today.plusDays(33), 14), "title", "Tables: ask anything", "room", "Library"))));
        records.act(EVENT, talk, "open");
        sell(talk, 5, "Early ticket", 1, null, true);
        sell(talk, 6, "Early ticket", 2, null, true);

        var tasting = records.create(EVENT, with("name", "Cheese and cider tasting", "category", "Food", "startsAt", at(today, 0), "endsAt", at(today.plusDays(1), 0), "place", "Our shop", "about", "Six cheeses, six ciders, and the people who make them.", "listed", true, "mostPeople", 6, "mostPerBooking", 4, "payDays", 7, "fee", BigDecimal.ZERO, "salesUntil", at(today, 23),
                "kinds", List.of(with("name", "Place at the table", "price", new BigDecimal("18")))));
        records.act(EVENT, tasting, "open");
        var in = sell(tasting, 7, "Place at the table", 2, null, true);
        sell(tasting, 0, "Place at the table", 4, null, true);
        door.scan(records.get(EVENT, tasting), new Door.Scan(box.tickets(in.id()).getFirst().text("code"), null, false));
        var kind = Box.kinds(records.get(EVENT, tasting)).getFirst();
        records.make(WAITING, with("name", PEOPLE[4], "email", "lucia.romano@example.com", "eventId", tasting, "kindId", kind.id().toString(), "kind", kind.name(), "places", 1, "state", "WAITING"));
        records.create(EVENT, with("name", "Open rehearsal", "category", "Concert", "startsAt", at(today.plusDays(20), 18), "endsAt", at(today.plusDays(20), 20), "hallId", hall, "listed", true, "mostPerBooking", 10, "payDays", 7, "fee", BigDecimal.ZERO, "kinds", List.of(with("name", "Free place", "area", "Standing", "price", BigDecimal.ZERO))));
    }
}
