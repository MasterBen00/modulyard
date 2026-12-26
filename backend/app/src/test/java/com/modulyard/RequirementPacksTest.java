package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Sets of requirements that come as a file. */
class RequirementPacksTest extends IntegrationTest {

    private static final String API = "/api/risk/packs";

    private static Map<String, Object> rule(String key, String name, String detail) {
        return Map.of("key", key, "name", name, "source", "LAW", "detail", detail, "duties", List.of(Map.of("key", key + "-duty", "name", "Check " + name, "every", 1, "everyUnit", "YEAR")));
    }
    @SafeVarargs
    private static Map<String, Object> pack(int version, Map<String, Object>... rules) { return Map.of("format", "modulyard-requirements/1", "code", "shop-safety", "name", "Shop safety", "publisher", "Ann Expert", "version", version, "reviewedBy", "Ann Expert", "rules", List.of(rules)); }
    private static JsonNode all(Browser owner, String type) { return owner.post("/api/records/" + type + "/find", Map.of("size", 100)).ok().body().get("rows"); }
    private static JsonNode named(Browser owner, String name) { return all(owner, "risk.requirement").valueStream().filter(r -> r.get("values").get("name").asString().equals(name)).findFirst().orElseThrow(); }

    @Test
    void aNewerVersionKeepsWhatTheCompanyChanged() {
        var owner = signUp("Safe shop");
        var first = pack(1, rule("exits", "Exits", "Keep them free"), rule("ladders", "Ladders", "Look at them"), rule("old", "Old rule", "Gone soon"));
        var done = owner.post(API + "/install", Map.of("pack", first, "duties", true)).ok().body();
        assertThat(done.get("added").asInt()).isEqualTo(3);
        assertThat(done.get("duties").asInt()).isEqualTo(3);
        // The same again does nothing.
        var again = owner.post(API + "/install", Map.of("pack", first, "duties", true)).ok().body();
        assertThat(again.get("added").asInt() + again.get("changed").asInt() + again.get("duties").asInt()).isZero();

        var ladders = named(owner, "Ladders").get("id").asString();
        var version = owner.get("/api/records/risk.requirement/" + ladders).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/risk.requirement/" + ladders, Map.of("version", version, "values", Map.of("detail", "Our own words", "state", "MET"))).ok();

        var second = pack(2, rule("exits", "Exits and doors", "Keep them free"), rule("ladders", "Ladders", "Look at them each year"), rule("lamps", "Lamps", "Test them"));
        assertThat(owner.post(API + "/look", second).ok().body().get("steps").findValuesAsString("state")).containsExactly("CHANGED", "CHANGED", "NEW", "GONE");
        var next = owner.post(API + "/install", Map.of("pack", second, "duties", false)).ok().body();
        assertThat(List.of(next.get("added").asInt(), next.get("changed").asInt(), next.get("gone").asInt(), next.get("duties").asInt())).containsExactly(1, 2, 1, 0);
        named(owner, "Exits and doors");
        named(owner, "Old rule");
        var mine = owner.get("/api/records/risk.requirement/" + ladders).ok().body().get("record").get("values");
        assertThat(mine.get("detail").asString()).isEqualTo("Our own words");
        assertThat(mine.get("state").asString()).isEqualTo("UNKNOWN");
        owner.post(API + "/look", first).is(409);
    }

    @Test
    void aSetIsMadeHereAndUsedByAnotherCompany() {
        var expert = signUp("Expert office");
        Fill.add(expert, "risk.requirement", Map.of("name", "Label the shelves", "source", "COMPANY", "detail", "Big letters"));
        expert.post(API + "/make", Map.of("name", "")).is(422);
        var file = expert.post(API + "/make", Map.of("name", "Shelves", "publisher", "Expert office", "version", 3)).ok().body();
        var other = signUp("Uses the set");
        assertThat(other.post(API + "/install", Map.of("pack", file)).ok().body().get("added").asInt()).isEqualTo(1);
        assertThat(named(other, "Label the shelves").get("values").get("source").asString()).isEqualTo("COMPANY");
        addMember(other, "Staff").get(API).is(403);
    }

    @Test
    void onlyGoodFilesGetIn() {
        var owner = signUp("Careful sets");
        owner.post(API + "/look", Map.of("name", "Something")).is(422);
        owner.post(API + "/look", pack(1, rule("a", "One", "x"), rule("a", "Two", "x"))).is(422);
        var link = new HashMap<>(rule("a", "One", "x"));
        link.put("url", "javascript:alert(1)");
        owner.post(API + "/look", pack(1, link)).is(422);
        var offered = owner.get(API).ok().body().get(0);
        assertThat(offered.get("code").asString()).isEqualTo("eu-gdpr");
        assertThat(offered.get("reviewedBy").isNull()).isTrue();
        assertThat(owner.post(API + "/install", Map.of("pack", offered.get("offered"), "duties", true)).ok().body().get("added").asInt()).isEqualTo(13);
    }
}
