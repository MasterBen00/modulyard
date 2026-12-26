package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small yard: cameras and tents, or loaders and trolleys, with a few rentals around today. */
@Component
class SampleRental implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;

    SampleRental(Records records, DSLContext db, Company.Current companies, Settings settings) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
    }

    @Override public int order() { return 97; }

    private UUID contact(String name) {
        var found = db.fetchOne("SELECT id FROM contacts.contact WHERE name = ? LIMIT 1", name);
        return found != null ? found.get(0, UUID.class) : records.create(Contacts.CONTACT, Map.of("name", name, "kind", "PERSON", "customer", true));
    }
    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM rental.item LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        int size = wholesale ? 50 : 1;
        var today = companies.get().today();
        settings.save(new Settings.Values("Please bring everything back clean and complete.\nTell us at once when something breaks.\nYou may not rent it out to others.", "RECALCULATE", 7, "09:00", false, null));
        var season = records.create(SEASON, Map.of("name", wholesale ? "Winter season" : "Summer", "startsOn", today.withMonth(wholesale ? 11 : 6).withDayOfMonth(1), "endsOn", today.withMonth(wholesale ? 12 : 8).withDayOfMonth(31), "everyYear", true));
        var big = records.create(RATE, Map.of("name", wholesale ? "Forklifts" : "Cameras", "prices", List.of(Map.of("per", "HOUR", "price", 12 * size), Map.of("per", "DAY", "price", 60 * size), Map.of("per", "WEEK", "price", 300 * size), Map.of("per", "DAY", "price", 75 * size, "seasonId", season))));
        var small = records.create(RATE, Map.of("name", "Small things", "prices", List.of(Map.of("per", "DAY", "price", 8 * size), Map.of("per", "WEEK", "price", 35 * size))));
        var licence = records.create(DOCUMENT_KIND, Map.of("name", wholesale ? "Driving licence" : "Proof of address", "about", "The name and the date have to be readable."));
        var a = records.create(ITEM, with("name", wholesale ? "Trolley" : "Tripod", "kind", "COUNTED", "rateId", small, "stock", 12, "deposit", 20 * size, "worth", 90 * size, "prepareMinutes", 30));
        var b = records.create(ITEM, with("name", wholesale ? "Forklift" : "Film camera", "kind", "UNIT", "rateId", big, "deposit", 200 * size, "worth", 2400 * size, "prepareMinutes", 120, "graceMinutes", 60, "latePer", "HOUR", "latePrice", 15 * size, "lateMostDay", 75 * size, "lateMost", 300 * size,
                "checks", List.of(Map.of("text", wholesale ? "Forks and brakes work" : "Lens is clean and without scratches", "moment", "BOTH"), Map.of("text", wholesale ? "Battery is full" : "Battery and charger are in the bag", "moment", "BOTH")), "documents", List.of(Map.of("kindId", licence)),
                "about", wholesale ? "Lifts 1.5 tonnes up to 3 metres." : "Full frame, with a 35 mm lens."));
        var c = records.create(ITEM, with("name", wholesale ? "Loading set" : "Interview set", "kind", "KIT", "rateId", big, "deposit", 250 * size, "parts", List.of(Map.of("partId", b, "quantity", 1, "included", true), Map.of("partId", a, "quantity", 2, "included", true))));
        var units = new ArrayList<UUID>();
        for (int i = 1; i <= 4; i++) units.add(records.create(UNIT, Map.of("name", (wholesale ? "FL-" : "CAM-") + "0" + i, "itemId", b, "serial", "SN" + (48210 + i * 37), "state", i == 4 ? "REPAIR" : "READY")));
        records.create(BLOCK, Map.of("name", "Yearly service", "itemId", b, "unitId", units.get(2), "startsOn", today.plusDays(9), "endsOn", today.plusDays(11)));
        var first = contact(wholesale ? "Karim Traders" : "Oak and Ash Cafe");
        var second = contact(wholesale ? "Meghna Stores" : "Northside Gym");
        records.act(CUSTOMER_DOCUMENT, records.create(CUSTOMER_DOCUMENT, Map.of("contactId", first, "kindId", licence, "validUntil", today.plusMonths(14))), "accept");
        records.create(CUSTOMER_DOCUMENT, Map.of("contactId", second, "kindId", licence, "validUntil", today.plusMonths(3)));
        records.act(CONTRACT, records.create(CONTRACT, Map.of("contactId", first, "startDate", today, "startTime", "09:00", "endDate", today.plusDays(3), "endTime", "17:00", "lines", List.of(Map.of("itemId", b, "quantity", 1), Map.of("itemId", a, "quantity", 2)))), "reserve");
        records.act(CONTRACT, records.create(CONTRACT, Map.of("contactId", second, "startDate", today.plusDays(4), "endDate", today.plusDays(6), "lines", List.of(Map.of("itemId", c, "quantity", 1)))), "reserve");
        records.create(CONTRACT, Map.of("contactId", second, "startDate", today.plusDays(12), "endDate", today.plusDays(19), "note", "Wants a price for a whole week.", "lines", List.of(Map.of("itemId", a, "quantity", 6))));
    }
}
