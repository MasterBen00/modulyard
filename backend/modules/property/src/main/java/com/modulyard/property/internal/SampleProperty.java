package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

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

/** A small apartment building with shops below, tenants, a shared cost, meters and a visitor. */
@Component
class SampleProperty implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;

    SampleProperty(Records records, DSLContext db, Company.Current companies) {
        this.records = records;
        this.db = db;
        this.companies = companies;
    }

    @Override public int order() { return 98; }

    private UUID contact(String name) {
        var found = db.fetchOne("SELECT id FROM contacts.contact WHERE name = ? LIMIT 1", name);
        return found != null ? found.get(0, UUID.class) : records.create(Contacts.CONTACT, Map.of("name", name, "kind", "PERSON", "customer", true, "email", name.toLowerCase(java.util.Locale.ROOT).replace(' ', '.') + "@people.example"));
    }
    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM property.property LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        int size = wholesale ? 25 : 1;
        var today = companies.get().today();
        var month = today.withDayOfMonth(1);
        var home = records.create(PROPERTY, Map.of("name", wholesale ? "Shapla Garden" : "Maple Court", "kind", "MIXED", "address", wholesale ? "Road 11, Banani" : "14 Mill Lane", "city", wholesale ? "Dhaka" : "Bristol"));
        var tower = records.create(BUILDING, Map.of("name", wholesale ? "Building A" : "Main house", "propertyId", home, "floors", 4));
        var owner = contact(wholesale ? "Farida Rahman" : "Helen Brooks");
        var second = contact(wholesale ? "Imran Rahman" : "George Brooks");
        var units = new ArrayList<UUID>();
        for (int i = 0; i < 8; i++) {
            boolean shop = i < 2;
            units.add(records.create(UNIT, with("name", shop ? "Shop " + (i + 1) : "Flat " + (i / 2) + (i % 2 == 0 ? "A" : "B"), "propertyId", home, "buildingId", tower, "floor", shop ? "Ground" : String.valueOf(i / 2), "kind", shop ? "SHOP" : "HOME", "size", shop ? 38 : i % 2 == 0 ? 72 : 64, "rooms", shop ? 1 : i % 2 == 0 ? 3 : 2, "rent", (shop ? 900 : i % 2 == 0 ? 1100 : 950) * size,
                    "owners", i == 7 ? List.of(Map.of("contactId", owner, "share", 50), Map.of("contactId", second, "share", 50)) : List.of(Map.of("contactId", owner, "share", 100)), "about", shop ? "On the street, with a store room." : "Bright, with a balcony.")));
        }
        records.create(UNIT, Map.of("name", "Parking 1", "propertyId", home, "kind", "PARKING", "rent", 60 * size));
        records.create(UNIT, Map.of("name", "Roof garden", "propertyId", home, "buildingId", tower, "kind", "SHARED"));
        var names = wholesale ? List.of("Karim Traders", "Nadia Karim", "Tareq Hasan", "Sumaiya Akter", "Jahid Alam", "Rumana Haque") : List.of("Oak and Ash Cafe", "Alex Turner", "Priya Nair", "Daniel Okafor", "Marta Silva", "Lewis Grant");
        var leases = new ArrayList<UUID>();
        for (int i = 0; i < names.size(); i++) {
            int unit = i == 0 ? 0 : i + 1;
            var lease = records.create(LEASE, with("contactId", contact(names.get(i)), "unitId", units.get(unit), "startsOn", month.minusMonths(4 + i * 3), "endsOn", i == 1 ? month.plusMonths(1).plusDays(14) : i == 4 ? null : month.plusMonths(6 + i).minusDays(1), "billFrom", month.minusMonths(1), "firstOfMonth", true, "rent", (i == 0 ? 900 : unit % 2 == 0 ? 1100 : 950) * size,
                    "increase", 5, "deposit", 2000 * size, "noticeDays", 60, "paysShared", true, "fees", List.of(Map.of("text", "Service charge", "amount", 45 * size))));
            records.act(LEASE, lease, "start");
            leases.add(lease);
        }
        var people = records.create(RULE, Map.of("name", "By size", "by", "SIZE", "emptyPays", true));
        records.create(RULE, Map.of("name", "The same for all", "by", "UNIT", "emptyPays", true));
        records.act(COST, records.create(COST, Map.of("name", "Lift service", "propertyId", home, "buildingId", tower, "fromDate", month.minusMonths(1), "toDate", month.minusDays(1), "amount", 480 * size, "ruleId", people, "receipt", "LS-2291")), "approve");
        records.create(COST, Map.of("name", "Cleaning of the stairs", "propertyId", home, "buildingId", tower, "fromDate", month.minusMonths(1), "toDate", month.minusDays(1), "amount", 260 * size, "ruleId", people));
        var power = records.create(TARIFF, Map.of("name", "Electricity for homes", "kind", "ELECTRICITY", "measure", "kWh", "fixed", 5 * size, "steps", List.of(with("upTo", 100, "price", wholesale ? 5.26 : 0.24), with("upTo", null, "price", wholesale ? 7.2 : 0.29))));
        for (int i = 2; i < 5; i++) {
            var meter = records.create(METER, Map.of("name", "EL-10" + i, "propertyId", home, "unitId", units.get(i), "tariffId", power, "startValue", 1200 + i * 310, "startDate", month.minusMonths(1)));
            records.create(READING, Map.of("meterId", meter, "date", month, "value", 1200 + i * 310 + 90 + i * 23));
        }
        records.create(REPAIR, with("name", "The kitchen tap drips", "unitId", units.get(3), "contactId", contact(names.get(2)), "urgent", "NORMAL", "reportedOn", today.minusDays(1)));
        records.create(REPAIR, with("name", "No light on the stairs", "propertyId", home, "urgent", "HIGH", "reportedOn", today, "plannedOn", today.plusDays(1)));
        records.create(CHECKLIST, Map.of("name", "Home", "points", List.of(Map.of("room", "Kitchen", "text", "Stove and sink"), Map.of("room", "Bathroom", "text", "Taps and drains"), Map.of("room", "All rooms", "text", "Walls and floors"), Map.of("room", "Hall", "text", "Keys, all sets"))));
        records.create(ENQUIRY, with("name", wholesale ? "Shila Begum" : "Emma Reid", "phone", wholesale ? "+8801700000011" : "+441170000011", "unitId", units.get(1), "wants", "A small shop for flowers.", "visitOn", today.plusDays(2), "state", "VISIT"));
        records.act(VISITOR, records.create(VISITOR, with("name", "Parcel service", "unitId", units.get(2), "why", "A delivery", "expectedOn", today)), "approve");
        records.create(VISITOR, with("name", wholesale ? "Rafiq Mia" : "Ben Carter", "unitId", units.get(4), "why", "Friend", "expectedOn", today));
        records.create(PARCEL, with("name", "Post office", "unitId", units.get(3), "addressee", names.get(2), "place", "Shelf 2"));
        records.create(PASS, with("name", wholesale ? "DHAKA METRO-GA 11-2233" : "AB12 CDE", "unitId", units.get(3), "contactId", contact(names.get(2)), "about", "Blue Toyota", "space", "P1"));
        records.create(FOUND, with("name", "Black umbrella", "propertyId", home, "foundAt", "In the lift", "place", "Front desk"));
        var hall = records.create(HALL, with("name", "Community room", "propertyId", home, "opens", "09:00", "closes", "22:00", "people", 40, "price", 50 * size, "per", "BOOKING", "about", "Leave it clean. Music until 21:00."));
        records.create(HALL_BOOKING, with("hallId", hall, "unitId", units.get(3), "contactId", contact(names.get(2)), "date", today.plusDays(9), "starts", "17:00", "ends", "21:00", "people", 20, "note", "A birthday"));
        records.create(DUTY, with("name", "Lift service", "propertyId", home, "kind", "LIFT", "every", 1, "unit", "MONTH", "nextOn", today.plusDays(6)));
        records.create(DUTY, with("name", "Run the generator for 10 minutes", "propertyId", home, "kind", "GENERATOR", "every", 1, "unit", "WEEK", "nextOn", today.plusDays(1)));
        records.create(NOTICE, Map.of("name", "The lift is checked on Monday", "propertyId", home, "audience", "ALL", "body", "The lift will not work on Monday from 9 to 12. Please use the stairs."));
    }
}
