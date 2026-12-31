package com.modulyard;

import static com.modulyard.FarmDesk.*;
import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class FarmTest extends IntegrationTest {

    private static BigDecimal n(JsonNode node) { return new BigDecimal(node.asString()); }
    private static List<String> all(JsonNode list, String field) { return StreamSupport.stream(list.spliterator(), false).map(x -> x.get(field).asString()).toList(); }
    @Test
    void plantingGetsTheWorkOfItsCropAndMovesWithTheSowing() {
        var f = new FarmDesk(signUp("Farm"));
        var p = f.planting(-3, 4);
        var v = f.values(PLANTING, p);
        assertThat(v.get("title").asString()).isEqualTo("Wheat, North");
        assertThat(n(v.get("expected"))).isEqualByComparingTo("400");
        assertThat(v.get("readyOn").asString()).isEqualTo(day(17).toString());
        var tasks = f.get("plantings/" + p).get("tasks");
        assertThat(all(tasks, "title")).containsExactly("Sow the wheat", "Weed it");
        assertThat(n(tasks.get(0).get("goods").get(0).get("quantity"))).isEqualByComparingTo("40");

        f.harvest(p, 0, 1).is(409);
        f.owner.post("/api/farm/plantings/" + p + "/sow", with("day", day(1).toString())).is(422);
        f.owner.post("/api/farm/plantings/" + p + "/sow", with("day", day(-1).toString())).ok();
        v = f.values(PLANTING, p);
        assertThat(v.get("state").asString()).isEqualTo("GROWING");
        assertThat(v.get("readyOn").asString()).isEqualTo(day(19).toString());
        assertThat(all(f.get("plantings/" + p).get("tasks"), "dueOn")).containsExactly(day(-3).toString(), day(4).toString());

        // Only what is free can be planted, and a finished field is free again.
        var answer = f.owner.post("/api/records/" + PLANTING, with("fieldId", f.field, "cropId", f.crop, "area", 7, "sowOn", day(2).toString()));
        answer.is(422);
        assertThat(said(answer)).contains("Only 6 ha of this field are free");
        var rest = Fill.add(f.owner, PLANTING, with("fieldId", f.field, "cropId", f.crop, "sowOn", day(2).toString()));
        assertThat(n(f.values(PLANTING, rest).get("area"))).isEqualByComparingTo("6");
        f.act(PLANTING, rest, "cancel").ok();
        assertThat(all(f.get("plantings/" + rest).get("tasks"), "state")).containsOnly("CANCELLED");
        assertThat(f.get("map").get("places").get(0).get("plantings")).hasSize(1);
    }

    @Test
    void aHarvestCarriesItsCostIntoTheStock() {
        var f = new FarmDesk(signUp("Farm"));
        var p = f.growing(25, 5);
        // 50 kg of seed for 100, two hours for 40, and a machine for 30.
        f.work("SOW", p, null, -25, "hours", 2, "otherCost", 30, "lines", used(f.seed, 50)).ok();
        var first = f.harvest(p, -1, 250, "lost", 10, "grade", "First").ok().body().get("id").asString();
        // Half of the 500 that were expected carries half of the goods.
        assertThat(n(f.values(HARVEST, first).get("value"))).isEqualByComparingTo("50");
        var last = f.harvest(p, 0, 100, "last", true).ok().body().get("id").asString();
        assertThat(n(f.values(HARVEST, last).get("value"))).isEqualByComparingTo("50");
        var page = f.get("plantings/" + p);
        assertThat(page.get("bar").get("state").asString()).isEqualTo("DONE");
        assertThat(n(page.get("total"))).isEqualByComparingTo("170");
        assertThat(n(page.get("each"))).isEqualByComparingTo("0.4857");
        assertThat(n(page.get("bar").get("harvested"))).isEqualByComparingTo("350");
        f.harvest(p, 0, 1).is(409);

        // The batch in the stock leads back to the field.
        var lot = f.rows("inventory.lot");
        assertThat(lot).hasSize(2);
        var origin = f.get("lots/" + lot.get(0).get("id").asString());
        assertThat(origin.get(0).get("field").asString()).isEqualTo("North");
        assertThat(all(origin.get(0).get("tasks"), "kind")).containsExactly("SOW");
    }

    @Test
    void aLostCropBecomesACost() {
        var f = new FarmDesk(signUp("Farm"));
        var p = f.growing(10, 5);
        f.work("SOW", p, null, -10, "lines", used(f.seed, 50)).ok();
        f.owner.post("/api/farm/plantings/" + p + "/finish", with("state", "DONE", "day", day(0).toString())).is(409);
        f.owner.post("/api/farm/plantings/" + p + "/finish", with("state", "FAILED", "day", day(0).toString())).is(422);
        f.owner.post("/api/farm/plantings/" + p + "/finish", with("state", "FAILED", "day", day(0).toString(), "why", "Hail")).ok();
        assertThat(f.values(PLANTING, p).get("why").asString()).isEqualTo("Hail");
        var accounts = f.owner.post("/api/records/accounting.account/find", with("search", "Crops and animals")).ok().body().get("rows");
        assertThat(accounts).hasSize(1);
        f.work("WEED", p, null, 0).is(409);
    }

    @Test
    void aSprayClosesTheFieldAndTheHarvest() {
        var f = new FarmDesk(signUp("Farm"));
        var p = f.growing(25, 5);
        assertThat(f.get("hints/" + f.spray + "?planting=" + p).get("text").asString()).isEqualTo("At most 10 kg here. No harvest for 7 days. Nobody goes in for 24 hours. At most 2 times on one planting.");
        var tooMuch = f.work("SPRAY", p, null, 0, "lines", used(f.spray, 11));
        tooMuch.is(409);
        assertThat(said(tooMuch)).contains("more Fungus stop than allowed");
        f.work("SPRAY", p, null, -10, "lines", used(f.spray, 10)).ok();
        f.work("SPRAY", p, null, 0, "weather", "Calm", "lines", used(f.spray, 5)).ok();
        f.work("SPRAY", p, null, 0, "lines", used(f.spray, 5)).is(409);
        var no = f.harvest(p, 0, 10);
        no.is(409);
        assertThat(said(no)).contains("Fungus stop was used on");
        assertThat(f.values(PLANTING, p).get("harvestFrom").asString()).isEqualTo(day(7).toString());
        assertThat(all(f.get("today").get("closed"), "name")).containsExactly("North");
        // A medicine for animals does not go on a field.
        var tubes = f.item("Tubes", 1, null);
        f.receive(tubes, 5, 1);
        Fill.add(f.owner, PRODUCT, with("name", "Tubes", "kind", "MEDICINE", "itemId", tubes));
        f.work("SPRAY", p, null, 0, "lines", used(tubes, 1)).is(409);
        // More than there is cannot be used.
        f.work("FERTILISE", p, null, 0, "lines", used(f.seed, 5000)).is(409);
    }

    @Test
    void workComesAgainAndIsLockedWhenDone() {
        var f = new FarmDesk(signUp("Farm"));
        var t = Fill.add(f.owner, TASK, with("title", "Feed", "kind", "FEED", "herdId", f.cows, "dueOn", day(-1).toString(), "againDays", 2, "lines", List.of(with("itemId", f.feed, "quantity", 20))));
        assertThat(f.get("today").get("tasks").get(0).get("late").asBoolean()).isTrue();
        f.owner.post("/api/farm/work/" + t + "/done", with("at", at(0), "hours", 1, "lines", used(f.feed, 18))).ok();
        f.owner.post("/api/farm/work/" + t + "/done", with("at", at(0))).is(409);
        f.owner.post("/api/farm/work", with("title", "Later", "kind", "FEED", "done", with("at", day(2).atTime(8, 0).atZone(ZONE).toOffsetDateTime().toString()))).is(422);
        var tasks = f.get("herds/" + f.cows).get("tasks");
        assertThat(all(tasks, "state")).containsExactly("PLANNED", "DONE");
        assertThat(tasks.get(0).get("dueOn").asString()).isEqualTo(day(2).toString());
        assertThat(n(tasks.get(0).get("goods").get(0).get("quantity"))).isEqualByComparingTo("20");
        assertThat(n(f.get("herds/" + f.cows).get("cost"))).isEqualByComparingTo("29");
        // Milk takes the value of the feed along, at most what the item usually costs.
        var g = f.gather(f.cows, 0, 10).ok().body().get("id").asString();
        assertThat(n(f.values(GATHERED, g).get("value"))).isEqualByComparingTo("4");
    }

    @Test
    void animalsAreBornMovedWeighedAndSold() {
        var f = new FarmDesk(signUp("Farm"));
        var bull = f.animal("B-1", "MALE");
        var cow = f.animal("C-1", "FEMALE");
        f.owner.post("/api/records/" + ANIMAL, with("values", with("tag", "c-1", "herdId", f.cows, "sex", "FEMALE", "origin", "BORN"))).is(422);
        f.event(bull, "BRED", -1).is(409);
        f.event(cow, "PREGNANT", 0).is(409);
        f.event(cow, "BRED", -280, "text", "B-1").ok();
        f.event(cow, "PREGNANT", -200).ok();
        assertThat(f.values(ANIMAL, cow).get("dueOn").asString()).isEqualTo(day(3).toString());
        assertThat(all(f.get("today").get("births"), "tag")).containsExactly("C-1");
        var calf = f.owner.post("/api/farm/animals/" + cow + "/birth", with("day", day(0).toString(), "young", List.of(with("tag", "C-2", "sex", "FEMALE")), "dead", 1)).ok().body().get(0).asString();
        var page = f.get("animals/" + calf);
        assertThat(page.get("mother").get("name").asString()).isEqualTo("C-1");
        assertThat(page.get("father").get("name").asString()).isEqualTo("B-1");
        assertThat(all(f.get("animals/" + cow).get("young"), "tag")).containsExactly("C-2");
        assertThat(f.values(HERD, f.cows).get("heads").asInt()).isEqualTo(3);

        f.event(cow, "WEIGHT", -10, "number", 500).ok();
        f.event(cow, "WEIGHT", 0, "number", 510).ok();
        assertThat(n(f.get("animals/" + cow).get("gain"))).isEqualByComparingTo("1");

        var young = Fill.add(f.owner, HERD, with("name", "Young", "species", "CATTLE", "purpose", "BREEDING", "eachAnimal", true, "most", 1));
        f.owner.post("/api/farm/move", with("animals", List.of(calf), "herd", f.hens, "day", day(0).toString())).is(422);
        f.owner.post("/api/farm/move", with("animals", List.of(calf, cow), "herd", young, "day", day(0).toString())).is(409);
        f.owner.post("/api/farm/move", with("animals", List.of(calf), "herd", young, "day", day(0).toString())).ok();
        assertThat(f.values(HERD, f.cows).get("heads").asInt()).isEqualTo(2);
        assertThat(f.values(HERD, young).get("heads").asInt()).isEqualTo(1);

        f.owner.post("/api/farm/animals/" + bull + "/leave", with("state", "SOLD", "day", day(0).toString(), "contact", f.supplier, "price", 900)).ok();
        assertThat(f.values(HERD, f.cows).get("heads").asInt()).isEqualTo(1);
        f.event(bull, "WEIGHT", 0, "number", 700).is(409);
    }

    @Test
    void medicineKeepsMilkAndMeatBack() {
        var f = new FarmDesk(signUp("Farm"));
        var cow = f.animal("C-1", "FEMALE");
        var id = Fill.add(f.owner, TREATMENT, with("animalId", cow, "productId", f.medicine, "givenOn", day(-1).toString(), "days", 2, "reason", "Hot udder"));
        var t = f.values(TREATMENT, id);
        assertThat(t.get("milkFrom").asString()).isEqualTo(day(4).toString());
        assertThat(t.get("meatFrom").asString()).isEqualTo(day(10).toString());
        assertThat(t.get("dose").asString()).isEqualTo("1 tube");
        var no = f.gather(f.cows, 0, 20);
        no.is(422);
        assertThat(said(no)).contains("C-1");
        f.gather(f.cows, 0, 20, "thrown", 5, "apart", true).ok();
        f.owner.post("/api/farm/animals/" + cow + "/leave", with("state", "SLAUGHTERED", "day", day(0).toString())).is(409);
        f.owner.delete("/api/records/" + TREATMENT + "/" + id);
        assertThat(f.rows(TREATMENT)).hasSize(1);
        // A spray is no medicine.
        f.owner.post("/api/records/" + TREATMENT, with("values", with("animalId", cow, "productId", f.label, "givenOn", day(0).toString(), "reason", "No"))).is(422);

        Fill.add(f.owner, TREATMENT, with("herdId", f.hens, "productId", f.medicine, "givenOn", day(0).toString(), "reason", "Mites"));
        f.gather(f.hens, 0, 30).is(422);
        f.gather(f.hens, 0, 0, "thrown", 30).ok();
        // Counted groups change by a count, by new animals and by those that leave.
        f.owner.post("/api/farm/herds/" + f.hens + "/change", with("kind", "CAME", "day", day(0).toString(), "number", 10)).ok();
        f.owner.post("/api/farm/herds/" + f.hens + "/leave", with("state", "DEAD", "day", day(0).toString(), "heads", 61)).is(422);
        f.owner.post("/api/farm/herds/" + f.hens + "/leave", with("state", "DEAD", "day", day(0).toString(), "heads", 3, "why", "Fox")).ok();
        assertThat(f.values(HERD, f.hens).get("heads").asInt()).isEqualTo(57);
    }

    @Test
    void anybodyCanSeeWhereABoxComesFromAndNothingMore() {
        var f = new FarmDesk(signUp("Farm"));
        var p = f.growing(25, 5);
        f.work("SPRAY", p, null, -12, "lines", used(f.spray, 5)).ok();
        var h = f.harvest(p, 0, 10, "note", "Secret note").ok().body().get("id").asString();
        var address = f.get("harvests/" + h + "/label").get("page").asString();
        var open = "/api/open/farm/" + f.owner.companyId() + "/" + address.substring(address.lastIndexOf('/') + 1);
        var guest = new Browser();
        var answer = guest.get(open).ok();
        assertThat(answer.body().get("crop").asString()).isEqualTo("Wheat");
        assertThat(answer.body().get("field").asString()).isEqualTo("North");
        assertThat(answer.body().get("waited").asBoolean()).isTrue();
        assertThat(all(answer.body().get("steps"), "kind")).containsExactly("SPRAY");
        assertThat(said(answer)).doesNotContain("Secret").doesNotContain("Fungus").doesNotContain("value");
        guest.get(open + "/photo").is(404);
        f.settings("showField", false);
        assertThat(guest.get(open).ok().body().get("field").isNull()).isTrue();
        f.settings("pageOpen", false);
        guest.get(open).is(404);
    }

    @Test
    void whoOnlyReadsTheFarmSeesWhatTheirRoleLetsThem() {
        var f = new FarmDesk(signUp("Farm"));
        f.growing(25, 5);
        Fill.add(f.owner, TASK, with("title", "Feed", "kind", "FEED", "herdId", f.cows, "dueOn", day(0).toString()));
        f.owner.post("/api/roles", with("name", "Books", "permissions", with("farm.field.view", "ALL", "farm.task.view", "ALL"))).ok();
        var books = addMember(f.owner, "Books");
        var today = books.get("/api/farm/today").ok().body();
        assertThat(all(today.get("tasks"), "title")).contains("Feed");
        assertThat(today.get("herds")).isEmpty();
        assertThat(books.get("/api/farm/map").ok().body().get("places").get(0).get("plantings")).isEmpty();
        f.owner.post("/api/roles", with("name", "Other", "permissions", with("contacts.contact.view", "ALL"))).ok();
        addMember(f.owner, "Other").get("/api/farm/today").is(403);
    }

    @Test
    void aHelperWritesWorkButSeesNoMoney() {
        var f = new FarmDesk(signUp("Farm"));
        var p = f.growing(25, 5);
        f.owner.post("/api/roles", with("name", "Helper", "permissions", with("farm.diary.write", "ALL", "farm.harvest.bring_in", "ALL", "farm.planting.view", "ALL", "farm.task.view", "ALL", "farm.field.view", "ALL", "farm.crop.view", "ALL", "farm.harvest.view", "ALL", "catalogue.item.view", "ALL"))).ok();
        var helper = addMember(f.owner, "Helper");
        helper.post("/api/farm/work", with("title", "Weed", "kind", "WEED", "planting", p, "done", with("at", at(0), "hours", 3, "lines", used(f.seed, 1)))).ok();
        helper.post("/api/farm/plantings/" + p + "/harvest", with("day", day(0).toString(), "quantity", 5)).ok();
        var page = helper.get("/api/farm/plantings/" + p).ok().body();
        assertThat(page.get("total").isNull()).isTrue();
        assertThat(page.get("costs")).isEmpty();
        helper.post("/api/farm/herds/" + f.cows + "/gather", with("day", day(0).toString(), "quantity", 5)).is(403);
        helper.get("/api/farm/settings").is(403);
        assertThat(helper.get("/api/records/" + HARVEST + "/" + page.get("harvests").get(0).get("id").asString()).ok().body().get("record").get("values").get("value")).isNull();
    }
}
