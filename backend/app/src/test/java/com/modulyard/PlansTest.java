package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What an operator allows each company, and a company on hold. */
class PlansTest extends IntegrationTest {

    static Map<String, Object> plan(String name, Object people, Object storage, List<String> off, boolean forNew) {
        var values = new java.util.HashMap<String, Object>(Map.of("name", name, "about", "", "modulesOff", off, "forNew", forNew));
        values.put("people", people);
        values.put("storageMb", storage);
        return values;
    }

    private static JsonNode company(Browser operator, String id) {
        for (var c : operator.get("/api/operator").ok().body().get("companies")) if (c.get("id").asString().equals(id)) return c;
        throw new AssertionError("Not listed");
    }

    @Test
    void aPlanLimitsPeopleAndFilesAndAHoldStopsChanges() {
        var operator = operator();
        assertThat(operator.me().get("operator").asBoolean()).isTrue();
        var owner = signUp("Tenant");
        owner.get("/api/operator").is(404);
        owner.put("/api/operator/companies/" + owner.companyId(), Map.of("held", false)).is(404);
        assertThat(owner.get("/api/company/plan").ok().body().get("name").isNull()).isTrue();
        var staff = addMember(owner, "Staff");

        var name = "Small " + System.nanoTime();
        var id = operator.post("/api/operator/plans", plan(name, 3, 1, List.of(), false)).ok().body().get("id").asString();
        operator.post("/api/operator/plans", plan(name, 3, 1, List.of(), false)).is(422);
        operator.post("/api/operator/plans", plan(name + " x", 3, 1, List.of("platform"), false)).is(422);
        operator.put("/api/operator/companies/" + owner.companyId(), Map.of("planId", id, "held", false)).ok();
        operator.delete("/api/operator/plans/" + id).is(409);
        assertThat(company(operator, owner.companyId().toString()).get("people").asInt()).isEqualTo(2);

        // Two people are in, and one more invitation fits. Sending that one again takes no second place.
        var invite = Map.of("email", newEmail(), "roleId", owner.roleId("Staff"));
        owner.post("/api/invitations", invite).ok();
        owner.post("/api/invitations", invite).ok();
        assertThat(owner.post("/api/invitations", Map.of("email", newEmail(), "roleId", owner.roleId("Staff"))).is(409).body().toString()).contains("is for 3 people");
        var branch = owner.post("/api/records/organisation.branch", Map.of("name", "Main")).ok().body().get("id").asString();
        var text = "a".repeat(700_000).getBytes(StandardCharsets.UTF_8);
        owner.upload("/api/files/of/organisation.branch/" + branch, "one.txt", text).ok();
        assertThat(owner.upload("/api/files/of/organisation.branch/" + branch, "two.txt", text).is(422).body().toString()).contains("room for 1 MB");
        var mine = owner.get("/api/company/plan").ok().body();
        assertThat(mine.get("usedPeople").asInt()).isEqualTo(3);
        assertThat(mine.get("usedBytes").asInt()).isEqualTo(700_000);

        operator.put("/api/operator/companies/" + owner.companyId(), Map.of("planId", id, "held", true, "heldText", "Please call us.")).ok();
        assertThat(owner.me().get("held").asBoolean()).isTrue();
        owner.post("/api/records/organisation.branch/find", Map.of()).ok();
        assertThat(owner.post("/api/records/organisation.branch", Map.of("name", "Second")).is(403).body().toString()).contains("on hold");
        assertThat(owner.get("/api/company/plan").ok().body().get("heldText").asString()).isEqualTo("Please call us.");
        owner.get("/api/company/data").is(200);
        // Signing out is still possible, and so is a company of one's own.
        staff.post("/api/auth/sign-out", Map.of()).is(200);
        operator.put("/api/operator/companies/" + owner.companyId(), Map.of("held", false)).ok();
        owner.post("/api/records/organisation.branch", Map.of("name", "Second")).ok();
        operator.delete("/api/operator/plans/" + id).ok();
    }

    /** Otherwise somebody on hold goes on working in a copy made before. */
    @Test
    void copiesFollowTheirCompany() {
        var operator = operator();
        var owner = signUp("With a copy");
        var real = owner.companyId().toString();
        var copy = owner.post("/api/trials", Map.of("name", "Other prices")).ok().body().get("id").asString();
        operator.put("/api/operator/companies/" + copy, Map.of("held", true)).is(404);
        operator.put("/api/operator/companies/" + real, Map.of("held", true, "heldText", "Please call us.")).ok();
        owner.post("/api/companies/choose", Map.of("companyId", copy)).ok();
        owner.post("/api/records/organisation.branch", Map.of("name", "In the copy")).is(403);
        assertThat(owner.get("/api/company/plan").ok().body().get("heldText").asString()).isEqualTo("Please call us.");
        operator.put("/api/operator/companies/" + real, Map.of("held", false)).ok();
        owner.post("/api/records/organisation.branch", Map.of("name", "In the copy")).ok();
    }

    @Test
    void aNewCompanyStartsWithThePlanForNewOnes() {
        var operator = operator();
        var id = operator.post("/api/operator/plans", plan("Free " + System.nanoTime(), 1, null, List.of(), true)).ok().body().get("id").asString();
        try {
            var owner = signUp("New one");
            assertThat(company(operator, owner.companyId().toString()).get("planId").asString()).isEqualTo(id);
            owner.post("/api/invitations", Map.of("email", newEmail(), "roleId", owner.roleId("Staff"))).is(409);
        } finally {
            everything().sql("UPDATE platform.company SET plan_id = NULL WHERE plan_id = ?::uuid").param(id).update();
            everything().sql("DELETE FROM platform.plan WHERE id = ?::uuid").param(id).update();
        }
    }
}
