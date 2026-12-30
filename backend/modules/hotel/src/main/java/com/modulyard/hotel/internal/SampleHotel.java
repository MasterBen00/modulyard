package com.modulyard.hotel.internal;

import static com.modulyard.hotel.Hotel.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small hotel with twelve rooms, some of them full, a wedding next month and a bathroom that is being repaired. */
@Component
class SampleHotel implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Stays stays;

    SampleHotel(Records records, DSLContext db, Company.Current companies, Settings settings, Stays stays) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.stays = stays;
    }

    @Override public int order() { return 99; }

    private UUID contact(String name) {
        var found = db.fetchOne("SELECT id FROM contacts.contact WHERE name = ? AND archived_at IS NULL LIMIT 1", name);
        return found != null ? found.get(0, UUID.class) : records.create(Contacts.CONTACT, with("name", name, "kind", "PERSON", "customer", true, "email", name.toLowerCase().replace(' ', '.') + "@example.com"));
    }
    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM hotel.room LIMIT 1") != null) return;
        var today = companies.get().today();
        settings.save(new Settings.Values(true, "A quiet house near the river, with a garden and a good breakfast.", null, "Please do not smoke in the rooms. The garden is quiet from 22:00.", "14:00", "11:00", 365, 5, List.of("FRIDAY", "SATURDAY"), "City tax", BigDecimal.valueOf(100), 7, false, false, true, true, 365, 2, false));
        var single = records.create(ROOM_TYPE, with("name", "Single room", "about", "Small and calm, on the garden side.", "beds", "1 bed", "size", 14, "things", "Shower\nDesk\nFast internet", "people", 1, "most", 1, "place", 1, "online", true));
        var twice = records.create(ROOM_TYPE, with("name", "Double room", "about", "Our classic room with a large bed.", "beds", "1 large bed", "size", 22, "things", "Shower\nTelevision\nCoffee and tea\nFast internet", "people", 2, "most", 3, "adultPrice", 1200, "childPrice", 600, "place", 2, "online", true));
        var family = records.create(ROOM_TYPE, with("name", "Family room", "about", "Two rooms with a door between them.", "beds", "1 large bed and 2 beds", "size", 38, "things", "Bath\nTelevision\nFridge\nFast internet", "people", 2, "most", 5, "adultPrice", 1500, "childPrice", 700, "cleanMinutes", 45, "place", 3, "online", true));
        var rooms = new HashMap<String, UUID>();
        for (var n : List.of("101", "102", "103", "104", "201", "202", "203", "204", "205", "301", "302", "303")) rooms.put(n, records.create(ROOM, with("name", n, "floor", "Floor " + n.charAt(0), "typeId", n.equals("101") || n.equals("102") ? single : n.startsWith("3") ? family : twice, "stepFree", n.startsWith("1"))));
        var flexible = records.create(PLAN, with("name", "Flexible, with breakfast", "about", "Cancel free of charge until two days before.", "board", "BREAKFAST", "boardAdult", 450, "boardChild", 250, "freeDays", 2, "place", 1, "online", true,
                "prices", List.of(with("typeId", single, "price", 4200, "weekend", 4600), with("typeId", twice, "price", 6500, "weekend", 7400), with("typeId", family, "price", 9800, "weekend", 11200)), "longer", List.of(with("nights", 7, "percent", 10))));
        records.create(PLAN, with("name", "Early and sure", "about", "Pay now, come later. It cannot be cancelled free of charge.", "baseId", flexible, "changePercent", -15, "leastAhead", 14, "depositPercent", 100, "fee", "ALL", "place", 2, "online", true));
        records.create(SEASON, with("name", "New year", "firstDay", today.withDayOfYear(1).plusYears(1).minusDays(3), "lastDay", today.withDayOfYear(1).plusYears(1).plusDays(1), "percent", 40));
        var parking = records.create(EXTRA, with("name", "Parking", "price", 300, "per", "NIGHT", "online", true));
        records.create(EXTRA, with("name", "Airport pick-up", "price", 2500, "per", "STAY", "online", true));
        var here = new Object[][] {{"Nadia Karim", twice, "103", 2, 3, 2}, {"Jonas Berg", single, "101", 1, 1, 1}, {"Mina Sato", family, "301", 3, 2, 3}, {"Paul Weber", twice, "201", 2, 0, 2}};
        for (var h : here) {
            var id = records.create(RESERVATION, with("contactId", contact((String) h[0]), "typeId", h[1], "roomId", rooms.get((String) h[2]), "adults", h[5], "arrival", today, "departure", today.plusDays(Math.max((Integer) h[4], 1)), "comesAt", "16:00", "extras", h[2].equals("103") ? List.of(with("extraId", parking)) : List.of()));
            if (!h[2].equals("201")) stays.arrive(records.get(RESERVATION, id), null, true);
        }
        records.create(RESERVATION, with("contactId", contact("Lena Costa"), "typeId", twice, "adults", 2, "arrival", today.plusDays(1), "departure", today.plusDays(4), "wishes", "A high floor, please"));
        records.create(RESERVATION, with("contactId", contact("Omar Faruk"), "typeId", family, "adults", 2, "children", 2, "arrival", today.plusDays(3), "departure", today.plusDays(10)));
        records.create(RESERVATION, with("contactId", contact("Ada Rahman"), "typeId", twice, "adults", 2, "arrival", today.plusDays(20), "departure", today.plusDays(22), "offerUntil", today.plusDays(7)));
        records.create(GROUP, with("name", "Wedding of Lena and Omar", "contactId", contact("Lena Costa"), "arrival", today.plusDays(30), "departure", today.plusDays(32), "pays", "ROOM", "planId", flexible, "releaseOn", today.plusDays(16), "rooms", List.of(with("typeId", twice, "rooms", 4, "people", 2, "price", 5800), with("typeId", family, "rooms", 1, "people", 4))));
        records.create(BLOCK, with("name", "New bathroom", "roomId", rooms.get("205"), "firstDay", today, "lastDay", today.plusDays(4), "reason", "REPAIR"));
        db.execute("UPDATE hotel.room SET clean = 'DIRTY' WHERE name IN ('102', '202', '204')");
        records.create(REQUEST, with("kind", "WAKE_UP", "roomId", rooms.get("101"), "time", "06:30", "date", today.plusDays(1)));
        records.create(FOUND, with("name", "Blue scarf", "roomId", rooms.get("204"), "keptAt", "Front desk, shelf 2", "date", today.minusDays(3)));
    }
}
