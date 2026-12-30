package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ContactsTest extends IntegrationTest {

    private static final String CONTACTS = "/api/records/contacts.contact";

    private static String add(Browser owner, String name, Map<String, Object> more) {
        var values = new HashMap<>(more);
        values.putIfAbsent("kind", "ORGANISATION");
        values.put("name", name);
        return owner.post(CONTACTS, values).ok().body().get("id").asString();
    }

    private static JsonNode values(Browser owner, String id) {
        return owner.get(CONTACTS + "/" + id).ok().body().get("record").get("values");
    }

    private static JsonNode found(Browser owner, String field, String operator, Object value) {
        return owner.post(CONTACTS + "/find", Map.of("filters", List.of(Map.of("field", field, "operator", operator, "value", value)))).ok().body().get("rows");
    }

    @Test
    void oneContactCanHaveSeveralRolesTagsAndAddresses() {
        var owner = signUp("Contacts");
        var shop = add(owner, "Karim Traders", Map.of("customer", true, "supplier", true, "tags", List.of("vip", "Dhaka", "vip"), "currencyCode", "usd",
                "addresses", List.of(Map.of("purpose", "BILLING", "line1", "1 Road", "countryCode", "bd"), Map.of("purpose", "DELIVERY", "line1", "2 Road"))));
        add(owner, "Nadia", Map.of("kind", "PERSON", "organisationId", shop));
        var saved = values(owner, shop);
        assertThat(saved.get("tags").valueStream().map(JsonNode::asString)).containsExactly("vip", "Dhaka");
        assertThat(saved.get("currencyCode").asString()).isEqualTo("USD");
        assertThat(saved.get("addresses").get(0).get("countryCode").asString()).isEqualTo("BD");
        assertThat(found(owner, "tags", "is", "vip")).hasSize(1);
        assertThat(found(owner, "tags", "is", "vi")).isEmpty();
        assertThat(found(owner, "tags", "contains", "dhak")).hasSize(1);
        var linked = owner.get(CONTACTS + "/" + shop + "/linked").ok().body();
        assertThat(linked.get(0).get("field").asString()).isEqualTo("Works at");
        assertThat(linked.get(0).get("latest").get(0).get("label").asString()).isEqualTo("Nadia");
    }

    @Test
    void mistakesAreExplained() {
        var owner = signUp("Strict contacts");
        var fields = owner.post(CONTACTS, Map.of("name", "A", "kind", "ORGANISATION", "blocked", true, "currencyCode", "taka", "paymentDays", -1, "creditLimit", -5)).is(422).body().get("fields");
        assertThat(fields.propertyNames()).contains("blockReason", "currencyCode", "paymentDays", "creditLimit");
        var id = add(owner, "B", Map.of("kind", "PERSON"));
        owner.put(CONTACTS + "/" + id, Map.of("version", 1, "values", Map.of("organisationId", id))).is(422);
    }

    @Test
    void duplicatesAreFoundAndMergedWithoutLosingAnything() {
        var owner = signUp("Merging");
        owner.post("/api/custom-fields", Map.of("recordType", "organisation.branch", "title", "Landlord", "kind", "LINK", "linkTo", "contacts.contact")).ok();
        var keep = add(owner, "Rahman Stores", Map.of("customer", true, "phone", "+880 1711-000001", "tags", List.of("a")));
        var other = add(owner, "Rahman Store", Map.of("supplier", true, "phone", "01711000001", "email", "r@example.test", "tags", List.of("b"), "blocked", true, "blockReason", "Unpaid", "paymentDays", 25));
        add(owner, "Someone else", Map.of());
        var worker = add(owner, "Worker", Map.of("kind", "PERSON", "organisationId", other));
        var site = add(owner, "Warehouse shop", Map.of("parentId", other));
        var branch = owner.post("/api/records/organisation.branch", Map.of("name", "Rented", "custom.landlord", other)).ok().body().get("id").asString();

        var matches = owner.get("/api/contacts/" + keep + "/duplicates").ok().body();
        assertThat(matches).hasSize(1);
        assertThat(matches.get(0).get("why").asString()).isEqualTo("Same phone");

        var reviewPath = "/api/contacts/" + keep + "/merge-review/" + other;
        var review = owner.get(reviewPath).ok().body();
        assertThat(review.get("keep").get("name").asString()).isEqualTo("Rahman Stores");
        assertThat(review.get("other").get("childSites").asInt()).isEqualTo(1);
        assertThat(review.get("differentCreditTerms").asBoolean()).isTrue();
        var version = review.get("other").get("version").asInt();
        owner.put(CONTACTS + "/" + other, Map.of("version", version, "values", Map.of("paymentDays", 30))).ok();
        var merge = "/api/contacts/" + keep + "/merge";
        owner.post(merge, Map.of("other", other, "keepVersion", review.get("keep").get("version").asInt(), "otherVersion", version)).is(409);
        assertThat(values(owner, site).get("parentId").asString()).isEqualTo(other);
        review = owner.get(reviewPath).ok().body();
        owner.post(merge, Map.of("other", other, "keepVersion", review.get("keep").get("version").asInt(), "otherVersion", review.get("other").get("version").asInt())).ok();
        var joined = values(owner, keep);
        assertThat(joined.get("customer").asBoolean() && joined.get("supplier").asBoolean() && joined.get("blocked").asBoolean()).isTrue();
        assertThat(joined.get("email").asString()).isEqualTo("r@example.test");
        assertThat(joined.get("tags")).hasSize(2);
        assertThat(joined.get("channels").get(0).get("value").asString()).isEqualTo("01711000001");
        assertThat(values(owner, worker).get("organisationId").asString()).isEqualTo(keep);
        assertThat(values(owner, site).get("parentId").asString()).isEqualTo(keep);
        assertThat(owner.get("/api/records/organisation.branch/" + branch).ok().body().get("record").get("values").get("custom.landlord").asString()).isEqualTo(keep);
        assertThat(values(owner, other).get("mergedIntoId").asString()).isEqualTo(keep);
        assertThat(owner.get(CONTACTS + "/" + other + "/history").ok().body().valueStream().map(e -> e.get("action").asString())).contains("created", "merged into Rahman Stores", "archived");
        owner.post("/api/contacts/" + keep + "/merge", Map.of("other", other)).is(422);
    }

    @Test
    void mergingNeedsAccessToEveryContactOfTheSameCompany() {
        var owner = signUp("Careful merging");
        var a = add(owner, "A", Map.of());
        var b = add(owner, "B", Map.of());
        owner.post("/api/roles", Map.of("name", "Own contacts", "permissions", Map.of("contacts.contact.view", "OWN", "contacts.contact.edit", "OWN", "contacts.contact.archive", "OWN"))).ok();
        var scoped = addMember(owner, "Own contacts");
        scoped.post("/api/contacts/" + a + "/merge", Map.of("other", b)).is(403);
        scoped.get("/api/contacts/" + a + "/merge-review/" + b).is(403);
        var stranger = signUp("Stranger");
        stranger.post("/api/contacts/" + add(stranger, "Mine", Map.of()) + "/merge", Map.of("other", b)).is(404);
        stranger.get("/api/contacts/" + a + "/duplicates").is(404);
        stranger.get("/api/contacts/" + a + "/merge-review/" + b).is(404);
    }

    @Test
    void theTimelineShowsAllThatHappenedAndOnlyWhatMayBeSeen() {
        var owner = signUp("Timeline");
        var id = Fill.add(owner, "contacts.contact", Map.of("name", "Acme", "kind", "ORGANISATION", "customer", true));
        var at = "/api/records/contacts.contact/" + id;
        owner.post(at + "/comments", Map.of("text", "Called them", "mentions", List.of())).ok();
        owner.post(at + "/tasks", Map.of("title", "Send the offer")).ok();
        owner.upload("/api/files/of/contacts.contact/" + id, "a.txt", "text".getBytes()).ok();
        Fill.add(owner, "contacts.contact", Map.of("name", "Ann of Acme", "kind", "PERSON", "organisationId", id));
        var all = owner.get(at + "/timeline").ok().body();
        assertThat(all.valueStream().map(m -> m.get("kind").asString())).contains("CHANGE", "COMMENT", "TASK", "FILE", "RECORD");
        assertThat(all.toString()).contains("Called them", "Send the offer", "a.txt", "Ann of Acme");
        signUp("Stranger").get(at + "/timeline").is(404);
    }

    @Test
    void aFileFieldHoldsAFileOfTheRecord() {
        var owner = signUp("Filefield");
        owner.post("/api/custom-fields", Map.of("recordType", "contacts.contact", "title", "Signed form", "kind", "FILE", "required", true)).is(422);
        var field = owner.post("/api/custom-fields", Map.of("recordType", "contacts.contact", "title", "Signed form", "kind", "FILE")).ok().body().get("name").asString();
        var id = Fill.add(owner, "contacts.contact", Map.of("name", "Acme", "kind", "ORGANISATION"));
        var file = owner.upload("/api/files/of/contacts.contact/" + id, "a.txt", "text".getBytes()).ok().body().get("id").asString();
        owner.put("/api/records/contacts.contact/" + id, Map.of("version", 1, "values", Map.of(field, "nonsense"))).is(422);
        owner.put("/api/records/contacts.contact/" + id, Map.of("version", 1, "values", Map.of(field, file))).ok();
        assertThat(owner.get("/api/records/contacts.contact/" + id).ok().body().get("record").get("values").get(field).asString()).isEqualTo(file);
    }

    @Test
    void listsShowTheNewestPicture() {
        var owner = signUp("Pictures");
        var id = Fill.add(owner, "contacts.contact", Map.of("name", "Acme", "kind", "ORGANISATION"));
        var png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");
        owner.upload("/api/files/of/contacts.contact/" + id, "one.png", png).ok();
        var two = owner.upload("/api/files/of/contacts.contact/" + id, "two.png", png).ok().body().get("id").asString();
        owner.upload("/api/files/of/contacts.contact/" + id, "a.txt", "text".getBytes()).ok();
        assertThat(owner.post("/api/files/pictures/contacts.contact", Map.of("ids", List.of(id))).ok().body().get(id).asString()).isEqualTo(two);
        assertThat(signUp("Stranger").post("/api/files/pictures/contacts.contact", Map.of("ids", List.of(id))).ok().body()).isEmpty();
    }

    @Test
    void aSecondPersonChecksABankAccountBeforeItIsUsed() {
        var owner = signUp("Bank accounts");
        var supplier = add(owner, "Ink Ltd", Map.of("supplier", true));
        var all = new HashMap<String, Object>();
        for (var p : List.of("view", "create", "edit", "approve")) all.put("contacts.bank_account." + p, "ALL");
        all.put("contacts.contact.view", "ALL");
        owner.post("/api/roles", Map.of("name", "Payer", "permissions", all)).ok();
        var one = addMember(owner, "Payer");
        var two = addMember(owner, "Payer");
        addMember(owner, "Staff").post("/api/records/contacts.bank_account/find", Map.of()).is(403);
        var type = "/api/records/contacts.bank_account";
        var values = new HashMap<String, Object>(Map.of("contactId", supplier, "accountName", "Ink Ltd", "accountNumber", "GB82 WEST 1234 5698 7654 33", "bank", "West"));
        assertThat(one.post(type, values).is(422).body().get("fields").get("accountNumber").asString()).contains("IBAN");
        values.put("accountNumber", "GB82 WEST 1234 5698 7654 32");
        var first = one.post(type, values).ok().body().get("id").asString();
        assertThat(one.get(type + "/" + first).ok().body().get("record").get("values").get("accountNumber").asString()).isEqualTo("GB82WEST12345698765432");
        one.post(type + "/" + first + "/actions/approve").is(403);
        two.post(type + "/" + first + "/actions/approve").is(409);
        // Writing down the check makes that person the last one who changed it.
        one.put(type + "/" + first, Map.of("version", 1, "values", Map.of("checkedHow", "Called them"))).ok();
        two.post(type + "/" + first + "/actions/approve").ok();
        one.put(type + "/" + first, Map.of("version", 3, "values", Map.of("accountNumber", "99999999"))).is(422);
        values.put("accountNumber", "0012345678");
        values.put("checkedHow", "Visited them");
        var next = two.post(type, values).ok().body().get("id").asString();
        assertThat(one.get(type + "/" + first).body().get("record").get("values").get("state").asString()).isEqualTo("APPROVED");
        one.post(type + "/" + next + "/actions/approve").ok();
        assertThat(one.get(type + "/" + first).body().get("record").get("values").get("state").asString()).isEqualTo("OLD");
    }

    @Test
    void aContactShowsItsGroupItsPeopleAndWhoStandsBehindIt() {
        var owner = signUp("Groups");
        var top = add(owner, "Holding", Map.of("kind", "ORGANISATION"));
        var branch = add(owner, "Branch", Map.of("kind", "ORGANISATION", "parentId", top));
        var shop = add(owner, "Shop", Map.of("kind", "ORGANISATION", "parentId", branch));
        var rita = add(owner, "Rita", Map.of("kind", "PERSON", "organisationId", shop, "jobTitle", "Buyer"));
        owner.post(CONTACTS, Map.of("name", "Someone", "kind", "PERSON", "parentId", top)).is(422);
        var version = owner.get(CONTACTS + "/" + top).ok().body().get("record").get("version").asInt();
        owner.put(CONTACTS + "/" + top, Map.of("version", version, "values", Map.of("parentId", shop))).is(422);
        owner.post("/api/records/contacts.relation", Map.of("contactId", rita, "kind", "owner", "otherId", rita)).is(422);
        owner.post("/api/records/contacts.relation", Map.of("contactId", rita, "kind", "guarantor", "otherId", shop)).ok();
        owner.post("/api/records/contacts.relation", Map.of("contactId", top, "kind", "agent", "otherId", shop, "until", "2020-01-01")).ok();
        var seen = new java.util.ArrayList<String>();
        for (var c : owner.get("/api/contacts/" + shop + "/connections").ok().body()) seen.add(c.get("name").asString() + ": " + c.get("how").asString());
        assertThat(seen).containsExactly("Branch: This is part of it", "Holding: Higher in the group", "Rita: Buyer", "Rita: Guarantor of this");
        // Joining the two ends of a group must not make a circle.
        owner.post("/api/contacts/" + top + "/merge", Map.of("other", shop)).ok();
        assertThat(values(owner, top).get("parentId").isNull()).isTrue();
        assertThat(owner.get("/api/contacts/" + top + "/connections").ok().body().toString()).contains("Branch", "Rita");
        signUp("Other").get("/api/contacts/" + top + "/connections").is(404);
    }
}
