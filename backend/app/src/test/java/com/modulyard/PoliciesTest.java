package com.modulyard;

import static com.modulyard.Fill.add;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PoliciesTest extends IntegrationTest {

    private static final String POLICY = "documents.policy", CONTRACT = "documents.contract";

    private static Answer change(Browser who, String type, String id, Map<String, Object> values) {
        var path = "/api/records/" + type + "/" + id;
        return who.put(path, Map.of("version", who.get(path).ok().body().get("record").get("version").asInt(), "values", values));
    }

    private static Answer act(Browser who, String type, String id, String action) { return who.post("/api/records/" + type + "/" + id + "/actions/" + action); }

    @Test
    void everybodyConfirmsTheWordsTheyRead() {
        var owner = signUp("Policies");
        var staff = addMember(owner, "Staff");
        var id = add(owner, POLICY, Map.of("name", "Passwords", "text", "Never share them."));
        assertThat(staff.get("/api/documents/policies").ok().body()).isEmpty();
        staff.post("/api/documents/policies/" + id + "/confirm", Map.of("round", 0)).is(404);
        act(staff, POLICY, id, "publish").is(403);
        act(owner, POLICY, id, "publish").ok();
        assertThat(staff.get("/api/documents/policies").ok().body().get(0).get("text").asString()).isEqualTo("Never share them.");
        change(owner, POLICY, id, Map.of("text", "Other")).is(422);
        staff.post("/api/documents/policies/" + id + "/confirm", Map.of("round", 1)).ok();
        staff.post("/api/documents/policies/" + id + "/confirm", Map.of("round", 1)).ok();
        assertThat(owner.get("/api/reports/documents.policies").ok().body().get("result").get("rows")).hasSize(2);
        assertThat(owner.get("/api/reports/documents.policies?only=OPEN").ok().body().get("result").get("rows")).hasSize(1);

        // Somebody who joins later is asked too. A new version has to be read again, and the old words stay.
        var late = addMember(owner, "Staff");
        owner.daily();
        assertThat(late.get("/api/documents/policies").ok().body()).hasSize(1);
        act(owner, POLICY, id, "change").ok();
        assertThat(late.get("/api/documents/policies").ok().body()).isEmpty();
        change(owner, POLICY, id, Map.of("text", "Never share or reuse them.")).ok();
        act(owner, POLICY, id, "publish").ok();
        staff.post("/api/documents/policies/" + id + "/confirm", Map.of("round", 1)).is(409);
        var papers = staff.get("/api/documents/policies").ok().body();
        assertThat(papers).hasSize(2);
        assertThat(papers.get(0).get("text").asString()).isEqualTo("Never share or reuse them.");
        assertThat(papers.get(1).get("text").asString()).isEqualTo("Never share them.");

        everything().sql("UPDATE documents.policy_reading SET due_on = current_date - 5 WHERE policy_id = ?::uuid").params(id).update();
        assertThat(owner.get("/api/morning").ok().body().toString()).contains("Passwords: 3");
    }

    @Test
    void contractsGoOnOrEndAndWarnInTime() {
        var owner = signUp("Contracts");
        var staff = addMember(owner, "Staff");
        var today = LocalDate.now();
        staff.get("/api/records/" + CONTRACT + "/00000000-0000-0000-0000-000000000000").is(403);
        owner.post("/api/records/" + CONTRACT, Map.of("name", "X", "party", "Y", "startsOn", today, "renewMonths", 12)).is(422);
        var rent = add(owner, CONTRACT, Map.of("name", "Rent", "party", "Landlord", "startsOn", today.minusYears(3), "endsOn", today.minusMonths(13), "renewMonths", 12, "noticeDays", 90));
        var phone = add(owner, CONTRACT, Map.of("name", "Phones", "party", "Telecom", "startsOn", today.minusYears(1), "endsOn", today.minusDays(1), "renewMonths", 12));
        var soon = add(owner, CONTRACT, Map.of("name", "Cleaning", "party", "Clean Ltd", "startsOn", today.minusYears(1), "endsOn", today.plusDays(70), "noticeDays", 60, "duties", List.of(Map.of("what", "Send the yearly list", "whose", "THEM", "untilOn", today.minusDays(1)))));
        act(owner, CONTRACT, phone, "cancel").ok();
        owner.daily();
        java.util.function.BiFunction<String, String, String> value = (id, name) -> owner.get("/api/records/" + CONTRACT + "/" + id).ok().body().get("record").get("values").get(name).asString();
        assertThat(LocalDate.parse(value.apply(rent, "endsOn"))).isEqualTo(today.minusMonths(13).plusMonths(24));
        assertThat(value.apply(rent, "state")).isEqualTo("ACTIVE");
        assertThat(value.apply(phone, "state")).isEqualTo("ENDED");
        var morning = owner.get("/api/morning").ok().body().toString();
        assertThat(morning).contains("Cleaning with Clean Ltd").contains("Send the yearly list");
        act(owner, CONTRACT, soon, "cancel").ok();
        assertThat(owner.get("/api/morning").ok().body().toString()).doesNotContain("Cleaning with Clean Ltd");
    }
}
