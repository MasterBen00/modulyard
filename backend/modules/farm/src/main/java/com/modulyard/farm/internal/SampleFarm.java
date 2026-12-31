package com.modulyard.farm.internal;

import static com.modulyard.farm.Farm.*;
import static com.modulyard.farm.internal.Settings.with;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.contacts.Contacts;
import com.modulyard.inventory.Inventory;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small farm with vegetables, cows and hens, in the middle of its season. */
@Component
class SampleFarm implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Fields fields;
    private final Work work;
    private final Herds herds;
    private final Goods stock;

    SampleFarm(Records records, DSLContext db, Company.Current companies, Settings settings, Fields fields, Work work, Herds herds, Goods stock) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.fields = fields;
        this.work = work;
        this.herds = herds;
        this.stock = stock;
    }

    @Override public int order() { return 109; }

    private static BigDecimal n(String number) { return new BigDecimal(number); }
    /** At this hour, or now when that hour of today has not come yet: work that is done cannot lie in the future. */
    private OffsetDateTime at(LocalDate day, int hour) {
        var at = day.atTime(hour, 0).atZone(companies.get().timeZone()).toOffsetDateTime();
        var now = OffsetDateTime.now();
        return at.isAfter(now) ? now : at;
    }
    private void did(String title, String kind, UUID planting, UUID field, UUID herd, LocalDate day, String hours, String weather, String result, Work.Used... used) { work.write(new Work.New(title, kind, planting, field, herd, new Work.Done(at(day, 7), null, n(hours), null, weather, result, List.of(used)))); }
    private UUID planting(UUID field, UUID crop, String area, LocalDate sown) {
        var id = records.create(PLANTING, with("fieldId", field, "cropId", crop, "area", n(area), "sowOn", sown));
        if (!sown.isAfter(companies.get().today())) fields.sow(records.get(PLANTING, id), sown);
        return id;
    }
    /** The work the crop asks for is done up to today. */
    private void catchUp(UUID planting) {
        var today = companies.get().today();
        for (var t : db.fetch("SELECT id, due_on FROM farm.task WHERE planting_id = ?::uuid AND state = 'PLANNED' AND due_on < ?::date ORDER BY due_on, number", planting, today)) {
            var lines = records.get(TASK, t.get(0, UUID.class)).lines("lines").stream().map(l -> new Work.Used((UUID) l.get("itemId"), (BigDecimal) l.get("quantity"), null)).toList();
            work.done(t.get(0, UUID.class), new Work.Done(at(t.get(1, LocalDate.class), 8), null, n("3"), null, "Dry, little wind", null, lines));
        }
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM farm.field LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null || db.fetchOne("SELECT 1 FROM inventory.warehouse WHERE archived_at IS NULL LIMIT 1") == null) return;
        var today = companies.get().today();
        settings.save(new Settings.Values("HA", "KG", null, n("16"), true, "We grow for people nearby. Come and see us on Saturdays.", true, 7, 21));

        var kilo = records.create(Catalogue.UNIT, with("name", "Kilogram, farm", "symbol", "kg", "decimals", 2));
        var litre = records.create(Catalogue.UNIT, with("name", "Litre, farm", "symbol", "l", "decimals", 2));
        var egg = records.create(Catalogue.UNIT, with("name", "Egg", "symbol", "egg", "decimals", 0));
        var made = records.create(Catalogue.CATEGORY, with("name", "From our farm"));
        var needed = records.create(Catalogue.CATEGORY, with("name", "Farm supplies"));
        // Name, unit, price, cost, first stock.
        Object[][] list = {{"Tomatoes, vine", kilo, "3.90", "1.20", null}, {"Potatoes, waxy", kilo, "1.40", "0.45", null}, {"Carrots", kilo, "1.80", "0.55", null}, {"Raw milk", litre, "1.10", "0.42", null}, {"Fresh eggs", egg, "0.35", "0.14", null},
                {"Tomato seed", kilo, "0", "900", "0.5"}, {"Seed potatoes", kilo, "0", "0.90", "9000"}, {"Carrot seed", kilo, "0", "85", "20"}, {"Compost", kilo, "0", "0.04", "40000"}, {"Copper spray", litre, "0", "14", "60"}, {"Dairy feed", kilo, "0", "0.38", "9000"}, {"Layer feed", kilo, "0", "0.42", "3000"}};
        var item = new HashMap<String, UUID>();
        var goods = new ArrayList<Goods.Line>();
        for (var g : list) {
            boolean ours = g[4] == null;
            var id = records.create(Catalogue.ITEM, with("name", g[0], "kind", "GOODS", "state", "ACTIVE", "unitId", g[1], "categoryId", ours ? made : needed, "salesPrice", n((String) g[2]), "cost", n((String) g[3])));
            item.put((String) g[0], id);
            if (ours) records.create(Inventory.ITEM_RULE, with("itemId", id, "tracking", "BATCH", "issueFirst", "EXPIRING")); else goods.add(new Goods.Line(id, null, n((String) g[4]), n((String) g[3])));
        }
        var supplier = records.create(Contacts.CONTACT, with("name", "Hillside Farm Supplies", "kind", "ORGANISATION", "supplier", true, "email", "orders@hillsidefarm.example.test"));
        Actor.withModuleRights(() -> {
            var order = stock.start(new Goods.Order(Goods.Way.RECEIVE, supplier, today.minusDays(150), null, "Farm", "First supplies for the farm", null, false, goods));
            stock.finish(order.type(), order.id());
            return null;
        });

        records.create(PRODUCT, with("name", "Copper spray", "kind", "SPRAY", "itemId", item.get("Copper spray"), "substance", "Copper hydroxide", "approval", "EX-1204", "approvedUntil", today.plusDays(45), "organic", true, "mostPerArea", 4, "mostTimes", 5, "harvestDays", 7, "enterHours", 24));
        records.create(PRODUCT, with("name", "Compost", "kind", "FERTILISER", "itemId", item.get("Compost"), "organic", true));
        var mastitis = records.create(PRODUCT, with("name", "Udder tubes", "kind", "MEDICINE", "substance", "Cefapirin", "approval", "EX-V-77", "milkDays", 5, "meatDays", 10, "dose", "1 tube in each quarter"));
        var worms = records.create(PRODUCT, with("name", "Worm drench", "kind", "MEDICINE", "substance", "Fenbendazole", "approval", "EX-V-31", "milkDays", 7, "meatDays", 14, "dose", "10 ml for each 100 kg"));

        var tomato = records.create(CROP, with("name", "Tomato", "variety", "Roma", "itemId", item.get("Tomatoes, vine"), "family", "Nightshade", "restYears", 3, "days", 80, "expected", 40_000, "keepsDays", 10, "spacing", "50 cm apart, rows of 1 m", "about", "Picked ripe by hand, and in the shop the same day.",
                "steps", List.of(with("day", -7, "kind", "FERTILISE", "text", "Work compost into the soil", "itemId", item.get("Compost"), "perArea", 20_000), with("day", 0, "kind", "SOW", "text", "Plant the seedlings", "itemId", item.get("Tomato seed"), "perArea", n("0.2")), with("day", 21, "kind", "PRUNE", "text", "Tie up and take out side shoots"), with("day", 35, "kind", "SPRAY", "text", "Protect against blight", "itemId", item.get("Copper spray"), "perArea", 3))));
        var potato = records.create(CROP, with("name", "Potato", "variety", "Charlotte", "itemId", item.get("Potatoes, waxy"), "family", "Nightshade", "restYears", 3, "days", 110, "expected", 30_000, "keepsDays", 120, "spacing", "30 cm apart, 10 cm deep",
                "steps", List.of(with("day", 0, "kind", "SOW", "text", "Plant the seed potatoes", "itemId", item.get("Seed potatoes"), "perArea", 2_500), with("day", 25, "kind", "SOIL", "text", "Earth up the rows"), with("day", 60, "kind", "LOOK", "text", "Look for beetles and blight"))));
        var carrot = records.create(CROP, with("name", "Carrot", "variety", "Nantes", "itemId", item.get("Carrots"), "family", "Carrot family", "restYears", 2, "days", 90, "expected", 35_000, "keepsDays", 60, "steps", List.of(with("day", 0, "kind", "SOW", "text", "Sow in rows", "itemId", item.get("Carrot seed"), "perArea", 2), with("day", 18, "kind", "WEED", "text", "Weed between the rows"))));

        var landlord = records.create(Contacts.CONTACT, with("name", "Oakley Estate", "kind", "ORGANISATION", "supplier", true));
        var glass = records.create(FIELD, with("name", "Greenhouse", "kind", "GREENHOUSE", "area", n("0.4"), "soil", "LOAM", "ph", n("6.4"), "watered", true, "owned", "OWN", "organicSince", today.minusYears(3), "place", 1));
        var south = records.create(FIELD, with("name", "South field", "kind", "FIELD", "area", n("3"), "soil", "SAND", "ph", n("6.1"), "testedOn", today.minusDays(200), "watered", true, "owned", "OWN", "place", 2));
        var river = records.create(FIELD, with("name", "River field", "kind", "FIELD", "area", n("2.5"), "soil", "SILT", "owned", "RENTED", "landlordId", landlord, "rent", 900, "rentUntil", today.plusDays(70), "place", 3));
        var meadow = records.create(FIELD, with("name", "Long meadow", "kind", "PASTURE", "area", n("8"), "soil", "CLAY", "owned", "OWN", "place", 4));
        var barn = records.create(FIELD, with("name", "Hen house", "kind", "BARN", "area", n("0.05"), "owned", "OWN", "place", 5));

        var tomatoes = planting(glass, tomato, "0.3", today.minusDays(84));
        catchUp(tomatoes);
        for (int d : new int[] {4, 2, 1}) fields.harvest(tomatoes, new Fields.Harvest(today.minusDays(d), n(d == 4 ? "620" : d == 2 ? "840" : "790"), n("25"), "First class", null, null, false));
        var potatoes = planting(south, potato, "1.8", today.minusDays(105));
        catchUp(potatoes);
        var carrots = planting(south, carrot, "1", today.minusDays(30));
        catchUp(carrots);
        did("Spray against leaf spot", "SPRAY", carrots, null, null, today, "1.5", "14 °C, wind 6 km/h", "Leaf spot on the lower rows", new Work.Used(item.get("Copper spray"), n("3"), null));
        planting(river, potato, "2", today.plusDays(12));
        records.create(TASK, with("title", "Look at the pump and the hoses", "kind", "REPAIR", "fieldId", river, "dueOn", today));

        var cows = records.create(HERD, with("name", "Dairy cows", "species", "CATTLE", "purpose", "MILK", "eachAnimal", true, "most", 12, "fieldId", meadow, "itemId", item.get("Raw milk"), "feedId", item.get("Dairy feed"), "feedDay", 6));
        var calves = records.create(HERD, with("name", "Calves", "species", "CATTLE", "purpose", "BREEDING", "eachAnimal", true, "fieldId", meadow));
        var hens = records.create(HERD, with("name", "Laying hens", "species", "POULTRY", "purpose", "EGGS", "eachAnimal", false, "heads", 180, "fieldId", barn, "itemId", item.get("Fresh eggs"), "feedId", item.get("Layer feed"), "feedDay", n("0.12")));
        var bull = records.create(ANIMAL, with("tag", "UK 100 007", "name", "Bruno", "herdId", cows, "sex", "MALE", "breed", "Holstein", "bornOn", today.minusYears(4), "origin", "BOUGHT", "cameOn", today.minusYears(2)));
        var tags = new ArrayList<UUID>();
        String[] names = {"Bella", "Daisy", "Luna", "Molly", "Rosie", "Stella"};
        for (int i = 0; i < names.length; i++) tags.add(records.create(ANIMAL, with("tag", "UK 100 0" + (12 + i), "name", names[i], "herdId", cows, "sex", "FEMALE", "breed", "Holstein", "bornOn", today.minusYears(3).minusDays(40L * i), "origin", "BORN")));
        for (int i = 0; i < tags.size(); i++) {
            herds.event(tags.get(i), new Herds.Event("WEIGHT", today.minusDays(60), BigDecimal.valueOf(590 + 8L * i), null));
            herds.event(tags.get(i), new Herds.Event("WEIGHT", today.minusDays(5), BigDecimal.valueOf(612 + 9L * i), null));
        }
        herds.event(tags.get(0), new Herds.Event("BRED", today.minusDays(272), null, "UK 100 007"));
        herds.event(tags.get(0), new Herds.Event("PREGNANT", today.minusDays(230), null, "Seen by the vet"));
        herds.event(tags.get(1), new Herds.Event("BRED", today.minusDays(40), null, "UK 100 007"));
        herds.event(tags.get(2), new Herds.Event("BRED", today.minusDays(330), null, "UK 100 007"));
        var young = herds.birth(tags.get(2), new Herds.Birth(today.minusDays(47), List.of(new Herds.Young("UK 100 031", "Poppy", "FEMALE")), 0, "Without help"));
        herds.move(young, calves, today.minusDays(40));
        herds.event(young.getFirst(), new Herds.Event("WEIGHT", today.minusDays(3), n("74"), null));
        records.create(TREATMENT, with("animalId", tags.get(3), "productId", mastitis, "givenOn", today.minusDays(1), "days", 2, "reason", "Hot udder, front left", "givenBy", "Dr Hana Weiss"));
        records.create(TREATMENT, with("herdId", calves, "productId", worms, "givenOn", today.minusDays(20), "days", 1, "reason", "Worms in the sample"));

        for (int d = 12; d >= 1; d--) {
            var day = today.minusDays(d);
            did("Feed the cows", "FEED", null, null, cows, day, "1", null, null, new Work.Used(item.get("Dairy feed"), n("42"), null));
            herds.gather(cows, new Herds.Gather(day, BigDecimal.valueOf(148 + (d * 7) % 11), d == 1 ? n("24") : BigDecimal.ZERO, null, null, true));
            did("Feed the hens", "FEED", null, null, hens, day, "0.5", null, null, new Work.Used(item.get("Layer feed"), n("21.6"), null));
            herds.gather(hens, new Herds.Gather(day, BigDecimal.valueOf(151 + (d * 5) % 13), BigDecimal.valueOf(d % 3), null, null, true));
        }
        records.create(TASK, with("title", "Feed the cows", "kind", "FEED", "herdId", cows, "dueOn", today, "againDays", 1, "lines", List.of(with("itemId", item.get("Dairy feed"), "quantity", 42))));
        records.create(TASK, with("title", "Clean the hen house", "kind", "CLEAN", "herdId", hens, "dueOn", today.plusDays(1), "againDays", 14));
    }
}
