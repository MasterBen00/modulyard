package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small front desk: two people, two rooms, some equipment, and a few weeks of bookings. */
@Component
class SampleBookings implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final BookingMoney money;

    SampleBookings(Records records, DSLContext db, Company.Current companies, Settings settings, BookingMoney money) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.money = money;
    }

    @Override public int order() { return 96; }

    private UUID contact(String name) {
        var found = db.fetchOne("SELECT id FROM contacts.contact WHERE name = ? LIMIT 1", name);
        return found != null ? found.get(0, UUID.class) : records.create(Contacts.CONTACT, Map.of("name", name, "kind", "PERSON", "customer", true, "email", name.toLowerCase(java.util.Locale.ROOT).replace(' ', '.') + "@people.example"));
    }

    private static Map<String, Object> need(String need, UUID resource) { return Map.of("need", need, "resourceId", resource); }

    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM bookings.service LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        int size = wholesale ? 25 : 1;
        var today = companies.get().today();
        var weekend = wholesale ? List.of(DayOfWeek.FRIDAY) : List.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        var hours = new ArrayList<Map<String, Object>>();
        for (var d : DayOfWeek.values()) if (!weekend.contains(d)) hours.add(Map.of("weekday", d.name(), "opens", "09:00", "closes", "17:30"));
        var usual = records.create(SCHEDULE, Map.of("name", "Office hours", "hours", hours, "breaks", List.of(Map.of("name", "Lunch", "starts", "13:00", "ends", "14:00")),
                "specials", List.of(Map.of("date", working(today.plusDays(20), weekend), "name", "Stock count, open in the morning only", "opens", "09:00", "closes", "12:00"))));
        var rooms = records.create(SCHEDULE, Map.of("name", "Building hours", "hours", hours.stream().map(h -> Map.of("weekday", h.get("weekday"), "opens", "08:00", "closes", "20:00")).toList()));
        var one = resource(wholesale ? "Rahim Uddin" : "Priya Shah", "PERSON", usual);
        var two = resource(wholesale ? "Salma Begum" : "Tom Reed", "PERSON", usual);
        var room = resource(wholesale ? "Show room" : "Meeting room", "ROOM", rooms);
        var hall = resource(wholesale ? "Warehouse gate" : "Studio", "ROOM", rooms);
        var tool = resource(wholesale ? "Forklift" : "Projector", "THING", rooms);
        records.create(DAY_OFF, Map.of("name", "Yearly leave", "startsOn", today.plusDays(24), "endsOn", today.plusDays(30), "resourceId", two));
        records.create(DAY_OFF, Map.of("name", wholesale ? "Company picnic" : "Company day out", "startsOn", working(today.plusDays(33), weekend)));
        var rule = records.create(CANCEL_RULE, Map.of("name", "One day before", "freeHours", 24, "late", "ALLOW", "keepPercent", 50, "mostMoves", 3));

        var design = db.fetchOne("SELECT id FROM catalogue.item WHERE code = 'DESIGN'");
        var talk = new HashMap<String, Object>(Map.of("name", wholesale ? "Product demonstration" : "Design consultation", "kind", "ONE", "minutes", 60, "cleanMinutes", 15, "depositPercent", 25, "noticeHours", 12, "windowDays", 60, "cancelRuleId", rule, "online", true,
                "about", wholesale ? "See and taste our newest snacks and drinks with one of our people." : "An hour with a designer about your logo, website or shop front."));
        if (wholesale) talk.put("price", 500);
        else if (design != null) talk.put("itemId", design.get(0, UUID.class));
        else talk.put("price", 60);
        talk.put("needs", List.of(need(wholesale ? "Guide" : "Designer", one), need(wholesale ? "Guide" : "Designer", two), need("Room", room)));
        var first = records.create(SERVICE, talk);
        var second = records.create(SERVICE, with("name", wholesale ? "Warehouse visit" : "Meeting room", "kind", "GROUP", "capacity", wholesale ? 12 : 8, "minutes", wholesale ? 90 : 60, "prepareMinutes", 10, "cleanMinutes", 10, "price", wholesale ? 0 : 20, "windowDays", 90, "online", true, "cancelRuleId", rule,
                "about", wholesale ? "Walk through our warehouse and see how your orders are packed." : "A quiet room for up to 8 people, with a screen and coffee.", "needs", wholesale ? List.of(need("Guide", two), need("Guide", one), need("Place", hall)) : List.of(need("Room", room))));
        var third = records.create(SERVICE, with("name", wholesale ? "Safe lifting class" : "Drawing class", "kind", "CLASS", "capacity", 10, "minutes", 90, "prepareMinutes", 15, "cleanMinutes", 15, "price", 12 * size, "perPerson", true, "online", true, "cancelRuleId", rule,
                "about", wholesale ? "Learn to load and lift without hurting your back." : "Draw from life with a small group. Paper and pencils are here for you.", "needs", List.of(need("Teacher", two), need("Place", hall), need("Equipment", tool))));
        settings.save(new Settings.Values(null, true, wholesale ? "Visit Harbour Wholesale" : "Book a time at Bright Studio", wholesale ? "See our goods and our warehouse. We are happy to show you around." : "Choose what you need and pick a time. You get an email with everything.", "Please ring the bell when you arrive.", 10, 24, 12, null, false));

        var a = contact(wholesale ? "Karim Traders" : "Oak and Ash Cafe");
        var b = contact(wholesale ? "Meghna Stores" : "Northside Gym");
        var c = contact(wholesale ? "Nadia Karim" : "Alex Turner");
        var past = new ArrayList<LocalDate>();
        for (var d = today.minusDays(1); past.size() < 8; d = d.minusDays(1)) if (!weekend.contains(d.getDayOfWeek())) past.add(d);
        var cash = db.fetchOne("SELECT id FROM accounting.account WHERE code = '1000' AND kind = 'BANK'");
        var customers = List.of(a, b, c);
        for (int i = 0; i < past.size(); i++) {
            var id = booking(first, customers.get(i % 3), past.get(i), i % 2 == 0 ? "10:00" : "14:30", 1);
            if (i != 5) records.act(BOOKING, id, "arrive");
            records.act(BOOKING, id, i == 5 ? "no_show" : "finish");
            if (i == 7 && cash != null) {
                money.pay(records.lock(BOOKING, id), new BookingMoney.Pay(records.get(BOOKING, id).number("price"), cash.get(0, UUID.class), "CASH", null, past.get(i)));
                money.bill(records.lock(BOOKING, id));
            }
        }
        var next = new ArrayList<LocalDate>();
        for (var d = today.plusDays(1); next.size() < 6; d = d.plusDays(1)) if (!weekend.contains(d.getDayOfWeek())) next.add(d);
        var soon = booking(first, a, next.get(0), "10:00", 1);
        if (cash != null) money.pay(records.lock(BOOKING, soon), new BookingMoney.Pay(records.get(BOOKING, soon).number("deposit"), cash.get(0, UUID.class), "CASH", null, null));
        booking(first, c, next.get(1), "15:00", 1);
        booking(second, b, next.get(0), "14:30", 4);
        booking(second, c, next.get(2), "11:00", 2);
        var full = session(third, next.get(3), "15:00", 4);
        session(third, next.get(5), "15:00", 10);
        records.create(BOOKING, Map.of("serviceId", third, "sessionId", full, "contactId", a, "people", 3));
        records.create(BOOKING, Map.of("serviceId", third, "sessionId", full, "contactId", c, "people", 1));
        records.create(WAITING, Map.of("serviceId", third, "sessionId", full, "contactId", b, "people", 1));
    }

    private static LocalDate working(LocalDate day, List<DayOfWeek> weekend) {
        while (weekend.contains(day.getDayOfWeek())) day = day.plusDays(1);
        return day;
    }

    private UUID resource(String name, String kind, UUID schedule) { return records.create(RESOURCE, Map.of("name", name, "kind", kind, "scheduleId", schedule)); }

    private UUID booking(UUID service, UUID contact, LocalDate date, String time, int people) { return records.create(BOOKING, Map.of("serviceId", service, "contactId", contact, "date", date, "time", time, "people", people)); }

    private UUID session(UUID service, LocalDate date, String time, int places) { return records.create(SESSION, Map.of("serviceId", service, "date", date, "time", time, "capacity", places)); }
}
