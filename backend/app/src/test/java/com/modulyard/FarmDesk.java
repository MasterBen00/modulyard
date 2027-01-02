package com.modulyard;

import static com.modulyard.Fill.with;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps on a farm that several tests take: a field, a crop with seed and spray in the stock, cows with cards and hens that are counted. */
class FarmDesk {

    static final String FIELD = "farm.field", CROP = "farm.crop", PRODUCT = "farm.product", PLANTING = "farm.planting", TASK = "farm.task", HARVEST = "farm.harvest", HERD = "farm.herd", ANIMAL = "farm.animal", TREATMENT = "farm.treatment", GATHERED = "farm.gathered", ITEM = "catalogue.item";
    static final ZoneId ZONE = ZoneId.of("Asia/Dhaka");
    final IntegrationTest.Browser owner;
    final String store, unit, seed, spray, feed, wheat, milk, eggs, supplier, field, crop, label, medicine, cows, hens;

    FarmDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        Books.account(owner);
        store = Fill.add(owner, "inventory.warehouse", with("name", "Barn store " + System.nanoTime()));
        supplier = Fill.add(owner, "contacts.contact", with("name", "Seed trader", "kind", "ORGANISATION", "supplier", true));
        unit = Fill.add(owner, "catalogue.unit", with("name", "Kilo " + System.nanoTime(), "symbol", "kg", "decimals", 2));
        settings();
        seed = item("Wheat seed", 2, null);
        spray = item("Fungus stop", 10, null);
        feed = item("Hay", 0.5, null);
        wheat = item("Wheat", 1, "BATCH");
        milk = item("Milk", 0.4, "BATCH");
        eggs = item("Eggs", 0.1, null);
        receive(seed, 1000, 2);
        receive(spray, 100, 10);
        receive(feed, 1000, 0.5);
        field = Fill.add(owner, FIELD, with("name", "North", "kind", "FIELD", "area", 10, "owned", "OWN"));
        crop = Fill.add(owner, CROP, with("name", "Wheat", "variety", "Early", "itemId", wheat, "family", "Grass", "restYears", 1, "days", 20, "expected", 100, "keepsDays", 90, "about", "Milled by hand",
                "steps", List.of(with("day", 0, "kind", "SOW", "text", "Sow the wheat", "itemId", seed, "perArea", 10), with("day", 5, "kind", "WEED", "text", "Weed it"))));
        label = Fill.add(owner, PRODUCT, with("name", "Fungus stop", "kind", "SPRAY", "itemId", spray, "substance", "Sulphur", "approval", "A-1", "mostPerArea", 2, "mostTimes", 2, "harvestDays", 7, "enterHours", 24));
        medicine = Fill.add(owner, PRODUCT, with("name", "Udder tubes", "kind", "MEDICINE", "milkDays", 4, "meatDays", 10, "dose", "1 tube"));
        cows = Fill.add(owner, HERD, with("name", "Cows", "species", "CATTLE", "purpose", "MILK", "eachAnimal", true, "itemId", milk, "feedId", feed, "feedDay", 10, "fieldId", field));
        hens = Fill.add(owner, HERD, with("name", "Hens", "species", "POULTRY", "purpose", "EGGS", "eachAnimal", false, "heads", 50, "itemId", eggs, "feedId", feed));
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(ZONE).plusDays(ahead); }
    static String at(int ahead) { return ahead == 0 ? java.time.OffsetDateTime.now().toString() : day(ahead).atTime(8, 0).atZone(ZONE).toOffsetDateTime().toString(); }

    void settings(Object... more) {
        var v = with("areaUnit", "HA", "weightUnit", "KG", "warehouse", store, "hourCost", 20, "pageOpen", true, "note", "Come and see us", "showField", true, "readyDays", 7, "dueDays", 14);
        v.putAll(with(more));
        owner.put("/api/farm/settings", v).ok();
    }
    String item(String name, Object cost, String tracking) {
        var id = Fill.add(owner, ITEM, with("name", name, "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "cost", cost));
        if (tracking != null) Fill.add(owner, "inventory.item_rule", with("itemId", id, "tracking", tracking, "issueFirst", "EXPIRING"));
        return id;
    }
    void receive(String item, Object quantity, Object cost) {
        var receipt = Fill.add(owner, "inventory.receipt", with("contactId", supplier, "warehouseId", store, "date", day(-60).toString(), "lines", List.of(with("itemId", item, "quantity", quantity, "unitCost", cost))));
        act("inventory.receipt", receipt, "receive").ok();
    }
    String planting(int sowIn, Object area) { return Fill.add(owner, PLANTING, with("fieldId", field, "cropId", crop, "area", area, "sowOn", day(sowIn).toString())); }
    /** Sown so many days ago. */
    String growing(int ago, Object area) {
        var p = planting(-ago, area);
        owner.post("/api/farm/plantings/" + p + "/sow", with("day", day(-ago).toString())).ok();
        return p;
    }
    IntegrationTest.Answer work(String kind, String planting, String herd, int day, Object... more) {
        var done = with("at", at(day));
        done.putAll(with(more));
        return owner.post("/api/farm/work", with("title", "Some " + kind.toLowerCase(), "kind", kind, "planting", planting, "herd", herd, "done", done));
    }
    static List<Map<String, Object>> used(String item, Object quantity) { return List.of(with("item", item, "quantity", quantity)); }
    IntegrationTest.Answer harvest(String planting, int day, Object quantity, Object... more) {
        var h = with("day", day(day).toString(), "quantity", quantity);
        h.putAll(with(more));
        return owner.post("/api/farm/plantings/" + planting + "/harvest", h);
    }
    IntegrationTest.Answer gather(String herd, int day, Object quantity, Object... more) {
        var g = with("day", day(day).toString(), "quantity", quantity);
        g.putAll(with(more));
        return owner.post("/api/farm/herds/" + herd + "/gather", g);
    }
    String animal(String tag, String sex, Object... more) {
        var a = with("tag", tag, "herdId", cows, "sex", sex, "breed", "Red", "bornOn", day(-900).toString(), "origin", "BORN");
        a.putAll(with(more));
        return Fill.add(owner, ANIMAL, a);
    }
    IntegrationTest.Answer event(String animal, String kind, int day, Object... more) {
        var e = with("kind", kind, "day", day(day).toString());
        e.putAll(with(more));
        return owner.post("/api/farm/animals/" + animal + "/events", e);
    }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    JsonNode rows(String type) { return owner.post("/api/records/" + type + "/find", Map.of()).ok().body().get("rows"); }
    JsonNode get(String path) { return owner.get("/api/farm/" + path).ok().body(); }
}
