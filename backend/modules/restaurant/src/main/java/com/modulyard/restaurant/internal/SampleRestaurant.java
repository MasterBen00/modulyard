package com.modulyard.restaurant.internal;

import static com.modulyard.restaurant.Restaurant.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import com.modulyard.pos.Pos;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small restaurant with an evening that is half full, a party next week, and a kitchen that writes things down. */
@Component
class SampleRestaurant implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;

    SampleRestaurant(Records records, DSLContext db, Company.Current companies, Settings settings) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
    }

    @Override public int order() { return 98; }

    private UUID contact(String name, String email) {
        var found = db.fetchOne("SELECT id FROM contacts.contact WHERE name = ? AND archived_at IS NULL LIMIT 1", name);
        return found != null ? found.get(0, UUID.class) : records.create(Contacts.CONTACT, with("name", name, "kind", "PERSON", "customer", true, "email", email));
    }
    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM restaurant.service LIMIT 1") != null) return;
        var today = companies.get().today();
        settings.save(new Settings.Values(true, true, "Warm food, open kitchen, and a terrace when the sun shines.", 8, 60, 60, 15, 7, BigDecimal.valueOf(500), 24, true, true, false));
        var tables = new ArrayList<UUID>();
        for (var r : db.fetch("SELECT id FROM pos.dining_table WHERE archived_at IS NULL ORDER BY place, name").getValues(0, UUID.class)) tables.add(r);
        if (tables.size() < 8) for (int i = tables.size() + 1, n = tables.size(); i <= 10; i++, n++) tables.add(records.create(Pos.TABLE, with("name", "R" + i, "area", n < 7 ? "Inside" : "Terrace", "seats", List.of(2, 2, 4, 4, 4, 6, 8, 2, 4, 4).get(n), "place", 100 + i)));
        records.create(TABLE_RULE, with("tableId", tables.getFirst(), "least", 1, "online", false, "walkIns", true, "about", "Beside the door"));
        records.create(TABLE_GROUP, with("name", "Long table", "tables", List.of(Map.of("tableId", tables.get(2)), Map.of("tableId", tables.get(3))), "least", 5, "seats", 8, "online", true));
        records.create(SERVICE, with("name", "Lunch", "opens", "12:00", "lastSeating", "14:30", "stepMinutes", 30, "minutes", 75, "pace", 16, "online", true));
        records.create(SERVICE, with("name", "Dinner", "opens", "18:00", "lastSeating", "21:30", "stepMinutes", 15, "minutes", 120, "pace", 14, "coversGoal", 40, "online", true, "turns", List.of(Map.of("people", 2, "minutes", 90), Map.of("people", 4, "minutes", 120), Map.of("people", 8, "minutes", 150))));
        records.create(CLOSED_DAY, with("name", "Staff outing", "startsOn", today.plusDays(24), "endsOn", today.plusDays(24)));
        var unit = db.fetchSingle("SELECT id FROM catalogue.unit WHERE archived_at IS NULL ORDER BY created_at, id LIMIT 1").get(0, UUID.class);
        var dishes = new HashMap<String, UUID>();
        for (var d : List.of(new Object[] {"Tomato soup", "Starters", "VEGAN", 220, 60, 180, List.of("CELERY")}, new Object[] {"Fish cakes", "Starters", "FISH", 340, 130, 310, List.of("FISH", "GLUTEN", "EGGS")}, new Object[] {"Grilled chicken with rice", "Main courses", "MEAT", 620, 230, 740, List.of("MUSTARD")},
                new Object[] {"Vegetable curry", "Main courses", "VEGAN", 480, 140, 560, List.of("MUSTARD", "NUTS")}, new Object[] {"Beef burger", "Main courses", "MEAT", 580, 310, 890, List.of("GLUTEN", "MILK", "SESAME")}, new Object[] {"Lemon tart", "Desserts", "VEGETARIAN", 290, 80, 420, List.of("GLUTEN", "EGGS", "MILK")}, new Object[] {"Mango sorbet", "Desserts", "VEGAN", 240, 60, 190, List.of()})) {
            var item = records.create(Catalogue.ITEM, with("name", d[0], "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", d[3], "cost", d[4]));
            dishes.put((String) d[0], records.create(DISH, with("itemId", item, "part", d[1], "diet", d[2], "calories", d[5], "halal", !d[0].equals("Beef burger"), "online", true, "checkedOn", today.minusDays(40), "place", dishes.size(), "allergens", ((List<?>) d[6]).stream().map(x -> with("allergen", x, "traces", false)).toList())));
        }
        var ada = contact("Ada Rahman", "ada.guest@example.com");
        var omar = contact("Omar Faruk", "omar.guest@example.com");
        var lena = contact("Lena Costa", "lena.guest@example.com");
        records.create(GUEST, with("contactId", ada, "important", true, "allergies", "Nuts", "likes", "A quiet corner, sparkling water", "tableId", tables.get(4), "birthday", today.withYear(1988)));
        for (var r : List.of(new Object[] {ada, 1, "19:00", 2, "ANNIVERSARY", "Flowers on the table"}, new Object[] {omar, 1, "19:30", 6, "FAMILY", null}, new Object[] {lena, 2, "20:00", 4, null, null}, new Object[] {omar, 5, "12:30", 3, "BUSINESS", "A quiet place"})) {
            var day = today.plusDays((Integer) r[1]);
            records.create(RESERVATION, with("contactId", r[0], "date", day, "time", r[2], "people", r[3], "occasion", r[4], "wishes", r[5], "outside", true));
        }
        var menu = records.create(SET_MENU, with("name", "Family menu", "price", 1200, "least", 10, "about", "Three courses, served on the table.", "dishes", List.of(with("course", "STARTER", "dish", "Tomato soup", "dishId", dishes.get("Tomato soup"), "eachMakes", 1), with("course", "MAIN", "dish", "Grilled chicken with rice", "dishId", dishes.get("Grilled chicken with rice"), "eachMakes", 1), with("course", "DESSERT", "dish", "Lemon tart", "dishId", dishes.get("Lemon tart"), "eachMakes", 1))));
        records.create(EVENT, with("name", "Birthday of Lena", "contactId", lena, "kind", "HERE", "date", today.plusDays(12), "time", "18:30", "people", 24, "depositPercent", 25, "menus", List.of(with("menuId", menu)), "extras", List.of(with("text", "Cake", "quantity", 1, "price", 2500), with("text", "Drinks for the evening", "quantity", 24, "price", 350)), "plan", "18:30 Welcome\n19:15 Dinner\n21:00 Cake"));
        records.create(PREP_ITEM, with("name", "Tomato soup", "station", "Hot kitchen", "unit", "litres", "monday", 4, "tuesday", 4, "wednesday", 4, "thursday", 5, "friday", 8, "saturday", 8, "sunday", 6, "keepsDays", 3, "minutes", 45));
        records.create(PREP_ITEM, with("name", "Bread rolls", "station", "Cold kitchen", "unit", "pieces", "monday", 10, "tuesday", 10, "wednesday", 10, "thursday", 10, "friday", 20, "saturday", 20, "sunday", 20, "eachGuest", 1.5, "keepsDays", 1, "minutes", 30));
        var fridge = records.create(SAFETY_POINT, with("name", "Fridge 1", "kind", "TEMPERATURE", "low", 0, "high", 5, "times", 2, "whatToDo", "Move the food to fridge 2 and call the technician."));
        records.create(SAFETY_POINT, with("name", "Hands and surfaces clean", "kind", "YES_NO", "times", 1));
        records.create(SAFETY_CHECK, with("pointId", fridge, "date", today, "reading", 3.5));
        records.create(WASTE, with("what", "Lettuce", "quantity", 2, "unit", "kg", "reason", "OLD", "cost", 180, "date", today));
    }
}
