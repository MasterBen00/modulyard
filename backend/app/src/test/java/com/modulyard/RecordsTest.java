package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RecordsTest extends IntegrationTest {

    private static final String BRANCHES = "/api/records/organisation.branch";

    private static String add(Browser browser, Map<String, Object> values) {
        return browser.post(BRANCHES, values).ok().body().get("id").asString();
    }

    private static JsonNode find(Browser browser, Map<String, Object> query) {
        return browser.post(BRANCHES + "/find", query).ok().body();
    }

    private static List<String> names(JsonNode page) {
        return page.get("rows").valueStream().map(r -> r.get("values").get("name").asString()).toList();
    }

    @Test
    void recordsCanBeAddedFoundChangedAndArchived() {
        var owner = signUp("Records");
        var id = add(owner, Map.of("name", "Uttara"));
        add(owner, Map.of("name", "Banani 100%"));
        assertThat(names(find(owner, Map.of()))).containsExactly("Banani 100%", "Uttara");
        assertThat(names(find(owner, Map.of("sort", "-name")))).containsExactly("Uttara", "Banani 100%");
        assertThat(names(find(owner, Map.of("search", "TTAR")))).containsExactly("Uttara");
        assertThat(names(find(owner, Map.of("search", "0%")))).containsExactly("Banani 100%");
        assertThat(names(find(owner, Map.of("search", "_")))).isEmpty();

        owner.put(BRANCHES + "/" + id, Map.of("version", 1, "values", Map.of("name", "Uttara North"))).ok();
        owner.put(BRANCHES + "/" + id, Map.of("version", 1, "values", Map.of("name", "Too late"))).is(409);
        owner.put(BRANCHES + "/" + id, Map.of("version", 2, "name", "Not under values")).is(422);
        owner.post(BRANCHES + "/" + id + "/archive").ok();
        assertThat(find(owner, Map.of()).get("total").asInt()).isEqualTo(1);
        assertThat(names(find(owner, Map.of("archived", true)))).containsExactly("Uttara North");

        var history = owner.get(BRANCHES + "/" + id + "/history").ok().body();
        assertThat(history.valueStream().map(e -> e.get("action").asString())).containsExactly("archived", "changed", "created");
        assertThat(history.get(1).get("changes").get("Name").get("from").asString()).isEqualTo("Uttara");
    }

    @Test
    void badInputIsExplainedAndNeverReachesTheSql() {
        var owner = signUp("Strict");
        assertThat(owner.post(BRANCHES, Map.of()).is(422).body().get("fields").has("name")).isTrue();
        owner.post(BRANCHES, Map.of("name", "A", "companyId", UUID.randomUUID())).is(422);
        owner.post(BRANCHES + "/find", Map.of("sort", "name; DROP TABLE platform.branch")).is(422);
        owner.post(BRANCHES + "/find", Map.of("filters", List.of(Map.of("field", "x' OR 1=1", "operator", "is", "value", "1")))).is(422);
        owner.post(BRANCHES + "/find", Map.of("filters", List.of(Map.of("field", "name", "operator", "or 1=1", "value", "1")))).is(422);
        assertThat(names(find(owner, Map.of("search", "' OR ''='")))).isEmpty();
        owner.get("/api/records/no.such_type/" + UUID.randomUUID()).is(404);
    }

    @Test
    void valuesThatCannotBeAreExplained() {
        var owner = signUp("Odd values");
        add(owner, Map.of("name", "Nor\u0000th\u0000"));
        assertThat(names(find(owner, Map.of()))).containsExactly("North");
        assertThat(owner.post(BRANCHES, Map.of("name", "\u0000")).is(422).body().get("fields").has("name")).isTrue();
        owner.post(BRANCHES + "/find", Map.of("search", "\u0000")).is(422);
        // One digit too many or too few in the year.
        for (var day : List.of("9999-12-31", "0226-01-01", "+20226-01-01")) {
            assertThat(owner.post("/api/records/accounting.invoice", Map.of("date", day)).is(422).body().get("fields").has("date")).isTrue();
            owner.get("/api/projects/week?from=" + day.replace("+", "%2B")).is(422);
        }
        // A link to nothing is said at the field, before the rules of the module look for what is behind it.
        var fields = owner.post("/api/records/accounting.receipt", Map.of("contactId", UUID.randomUUID(), "accountId", UUID.randomUUID(), "amount", 5)).is(422).body().get("fields");
        assertThat(fields.get("contactId").asString()).isEqualTo("Choose one from the list.");
        assertThat(fields.get("accountId").asString()).isEqualTo("Choose one from the list.");
        assertThat(owner.post(BRANCHES, Map.of("name", List.of("North"))).is(422).body().get("fields").has("name")).isTrue();
        assertThat(owner.post("/api/records/accounting.invoice", Map.of("lines", "x")).is(422).body().get("fields").has("lines")).isTrue();
        // The right record of the wrong kind.
        var contact = Fill.add(owner, "contacts.contact", Map.of("name", "Ada", "kind", "PERSON", "customer", true));
        assertThat(owner.post("/api/records/accounting.receipt", Map.of("contactId", contact, "accountId", contact, "amount", 5)).is(422).body().get("fields").has("accountId")).isTrue();
        // What cannot be empty goes back to what a new record starts with, instead of an error of the database.
        var invoice = Fill.add(owner, "accounting.invoice", Map.of("contactId", contact, "lines", List.of(Map.of("description", "Work", "quantity", 1, "price", 10))));
        var before = owner.get("/api/records/accounting.invoice/" + invoice).ok().body().get("record");
        var empty = new java.util.HashMap<String, Object>();
        for (var field : List.of("taxIncluded", "kind")) empty.put(field, null);
        owner.put("/api/records/accounting.invoice/" + invoice, Map.of("version", before.get("version").asInt(), "values", empty)).ok();
        assertThat(owner.get("/api/records/accounting.invoice/" + invoice).ok().body().get("record").get("values").get("taxIncluded").asBoolean()).isFalse();
    }

    @Test
    void customFieldsCanBeFilledFilteredAndSorted() {
        var owner = signUp("Custom");
        owner.post("/api/custom-fields", Map.of("recordType", "organisation.branch", "title", "Floor area", "kind", "DECIMAL")).ok();
        owner.post("/api/custom-fields", Map.of("recordType", "organisation.branch", "title", "Opened on", "kind", "DATE", "required", true)).ok();
        owner.post("/api/custom-fields", Map.of("recordType", "organisation.branch", "title", "Size", "kind", "CHOICE", "choices", List.of("Only one"))).is(422);
        owner.post(BRANCHES, Map.of("name", "No date")).is(422);
        for (var type : owner.get("/api/records").ok().body()) assertThat(type.toString().contains("custom.floor_area")).as(type.get("key").asString()).isEqualTo(type.get("key").asString().equals("organisation.branch"));
        var small = add(owner, Map.of("name", "Small", "custom.floor_area", "95.5", "custom.opened_on", "2025-01-31"));
        add(owner, Map.of("name", "Large", "custom.floor_area", 1200, "custom.opened_on", "2024-06-01"));
        assertThat(names(find(owner, Map.of("sort", "-custom.floor_area")))).containsExactly("Large", "Small");
        assertThat(names(find(owner, Map.of("filters", List.of(Map.of("field", "custom.opened_on", "operator", "more", "value", "2024-12-31")))))).containsExactly("Small");

        owner.put(BRANCHES + "/" + small, Map.of("version", 1, "values", Map.of("name", "Tiny"))).ok();
        var saved = owner.get(BRANCHES + "/" + small).ok().body().get("record").get("values");
        assertThat(saved.get("custom.floor_area").asString()).isEqualTo("95.5");

        // Another company does not see the field at all.
        var other = signUp("Plain");
        other.post(BRANCHES, Map.of("name", "X", "custom.floor_area", 1)).is(422);
    }

    @Test
    void ownRecordsOnlyMeansOwnRecordsOnly() {
        var owner = signUp("Scoped");
        owner.post("/api/roles", Map.of("name", "Own only", "permissions", Map.of("organisation.branch.view", "OWN",
                "organisation.branch.create", "ALL", "organisation.branch.edit", "OWN"))).ok();
        var person = addMember(owner, "Own only");
        var hidden = add(owner, Map.of("name", "Boss"));
        var mine = add(person, Map.of("name", "Mine"));
        assertThat(names(find(person, Map.of()))).containsExactly("Mine");
        assertThat(find(person, Map.of()).get("total").asInt()).isEqualTo(1);
        person.get(BRANCHES + "/" + hidden).is(404);
        person.get(BRANCHES + "/" + hidden + "/history").is(404);
        person.put(BRANCHES + "/" + hidden, Map.of("version", 1, "values", Map.of("name", "Taken"))).is(404);
        person.post(BRANCHES + "/" + mine + "/archive").is(403);
        assertThat(names(find(owner, Map.of()))).containsExactly("Boss", "Mine");
    }

    @Test
    void bulkChangesAreAllOrNothing() {
        var owner = signUp("Bulk");
        var a = add(owner, Map.of("name", "A"));
        var b = add(owner, Map.of("name", "B"));
        owner.post(BRANCHES + "/bulk", Map.of("ids", List.of(a, UUID.randomUUID()), "archived", true)).is(404);
        assertThat(names(find(owner, Map.of()))).containsExactly("A", "B");
        owner.post(BRANCHES + "/bulk", Map.of("ids", List.of(a, b), "archived", true)).ok();
        assertThat(names(find(owner, Map.of()))).isEmpty();
    }

    @Test
    void anotherCompanysRecordIsNotFound() {
        var id = add(signUp("Private"), Map.of("name", "Secret"));
        var stranger = signUp("Stranger");
        stranger.get(BRANCHES + "/" + id).is(404);
        stranger.post(BRANCHES + "/" + id + "/archive").is(404);
        stranger.post(BRANCHES, Map.of("name", "Mine", "ownerId", UUID.randomUUID())).is(422);
    }

    @Test
    void aNameThatIsTakenIsExplainedAtTheField() {
        var owner = signUp("Twice");
        owner.post("/api/records/organisation.department", Map.of("name", "Sales")).ok();
        assertThat(owner.post("/api/records/organisation.department", Map.of("name", "Sales")).is(422).body().get("fields").get("name").asString()).contains("already has this");
        var other = owner.post("/api/records/organisation.department", Map.of("name", "Stock")).ok().body().get("id").asString();
        owner.put("/api/records/organisation.department/" + other, Map.of("version", 1, "values", Map.of("name", "Sales"))).is(422);
    }

    @Test
    void oldDataIsThrownAwayOnlyByARule() {
        var owner = signUp("Tidy");
        var me = owner.me().get("userId").asString();
        for (int months : new int[] {1, 5, 14}) everything().sql("INSERT INTO platform.notification (company_id, user_id, text, created_at, read_at) VALUES (?::uuid, ?::uuid, ?, now() - make_interval(months => ?), now())").params(owner.companyId(), me, "old " + months, months).update();
        everything().sql("INSERT INTO platform.notification (company_id, user_id, text, created_at) VALUES (?::uuid, ?::uuid, 'unread', now() - interval '3 years')").params(owner.companyId(), me).update();
        var rule = Fill.add(owner, "organisation.keep_rule", Map.of("what", "platform.notification", "months", 6));
        var saved = owner.get("/api/records/organisation.keep_rule/" + rule).ok().body().get("record");
        assertThat(saved.get("values").get("found").asInt()).isEqualTo(1);
        owner.post("/api/records/organisation.keep_rule", Map.of("what", "platform.notification", "months", 3)).is(422);
        java.util.function.Supplier<Integer> left = () -> everything().sql("SELECT count(*) FROM platform.notification WHERE company_id = ?::uuid AND (text LIKE 'old%' OR text = 'unread')").param(owner.companyId()).query(Integer.class).single();
        owner.daily();
        assertThat(left.get()).isEqualTo(4);
        owner.put("/api/records/organisation.keep_rule/" + rule, Map.of("version", saved.get("version").asInt(), "values", Map.of("active", true))).ok();
        owner.daily();
        assertThat(left.get()).isEqualTo(3);
        assertThat(owner.get("/api/records/organisation.keep_rule/" + rule).ok().body().get("record").get("values").get("removed").asInt()).isEqualTo(1);
    }

    @Test
    void aCompanyMakesItsOwnKindOfRecord() {
        var owner = signUp("Own kinds");
        var staff = addMember(owner, "Staff");
        String car = owner.post("/api/own-types", Map.of("title", "Vehicle", "pluralTitle", "Vehicles", "icon", "car", "everyone", true)).ok().body().get("key").asString();
        String secret = owner.post("/api/own-types", Map.of("title", "Key", "pluralTitle", "Keys", "icon", "key-round", "everyone", false)).ok().body().get("key").asString();
        assertThat(car).isEqualTo("own.vehicle");
        owner.post("/api/custom-fields", Map.of("recordType", car, "title", "Seats", "kind", "WHOLE_NUMBER", "required", true)).ok();
        owner.post("/api/custom-fields", Map.of("recordType", secret, "title", "Car", "kind", "LINK", "linkTo", car)).ok();

        staff.post("/api/records/" + car, Map.of("name", "Van")).is(422);
        String van = staff.post("/api/records/" + car, Map.of("name", "Van", "custom.seats", 3)).ok().body().get("id").asString();
        staff.post("/api/records/" + secret, Map.of("name", "K1")).is(403);
        String key = owner.post("/api/records/" + secret, Map.of("name", "K1", "custom.car", van)).ok().body().get("id").asString();
        owner.post("/api/records/" + secret, Map.of("name", "K2", "custom.car", key)).is(422);
        assertThat(owner.get("/api/records/" + secret + "/" + key).ok().body().findValue("labels").get("custom.car").asString()).isEqualTo("Van");
        // Both kinds live in one table, and never mix.
        assertThat(owner.post("/api/records/" + car + "/find", Map.of("page", 0, "size", 50)).ok().body().get("total").asInt()).isEqualTo(1);
        owner.get("/api/records/" + car + "/" + key).is(404);
        assertThat(owner.get("/api/roles").ok().body().toString()).contains("own.vehicle.archive");
        assertThat(signUp("Others").get("/api/records").ok().body().toString()).doesNotContain("own.vehicle");
        staff.post("/api/own-types", Map.of("title", "X", "pluralTitle", "Xs", "icon", "box")).is(403);

        owner.delete("/api/own-types/" + car).ok();
        assertThat(owner.get("/api/records").ok().body().toString()).doesNotContain("\"key\":\"own.vehicle\"");
        assertThat(owner.get("/api/records/" + secret + "/" + key).ok().body().findValue("labels").get("custom.car").asString()).as("still named").isEqualTo("Van");
        owner.post("/api/own-types/" + car + "/restore", Map.of()).ok();
        staff.get("/api/records/" + car + "/" + van).ok();
    }
}
