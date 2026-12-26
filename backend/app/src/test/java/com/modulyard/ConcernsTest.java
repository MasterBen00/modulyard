package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConcernsTest extends IntegrationTest {

    @Test
    void somebodyUnknownReportsAndGetsAnAnswer() {
        var owner = signUp("Private reports");
        var manager = addMember(owner, "Manager");
        var road = "/api/open/concerns/" + owner.get("/api/risk/concerns/page").ok().body().get("address").asString().replace("/concerns/", "");
        // The manager reports, signed in or not: it makes no difference.
        manager.get(road).is(404);
        owner.put("/api/risk/concerns/page", Map.of("active", true, "intro", "We listen.")).ok();
        assertThat(new Browser().get(road).ok().body().get("intro").asString()).isEqualTo("We listen.");
        manager.post(road, Map.of("subject", "FRAUD", "text", " ")).is(422);
        var sent = manager.post(road, Map.of("subject", "FRAUD", "text", "Money goes missing on Fridays")).ok().body();
        var code = sent.get("code").asString();
        assertThat(code).matches("([A-Z2-9]{4}-){3}[A-Z2-9]{4}");

        // Nothing that is kept leads back to the sender or gives away the code.
        var me = manager.me().get("userId").asString();
        for (var table : List.of("risk.concern", "platform.record_history", "platform.notification", "platform.job"))
            assertThat(everything().sql("SELECT count(*) FROM " + table + " t WHERE t.company_id = (SELECT company_id FROM risk.concern WHERE number = ? AND text LIKE 'Money goes%') AND (t::text LIKE ? OR t::text LIKE ?)")
                    .param(sent.get("number").asString()).param(table.equals("risk.concern") ? "%" + me + "%" : "%" + code + "%").param("%" + code.replace("-", "") + "%").query(Integer.class).single()).as(table).isZero();

        var found = owner.post("/api/records/risk.concern/find", Map.of()).ok().body().get("rows").get(0);
        var id = found.get("id").asString();
        manager.get("/api/records/risk.concern/" + id).is(403);
        manager.get("/api/risk/concerns/" + id).is(403);
        assertThat(owner.get("/api/notifications").ok().body().toString()).contains("A private report came in").doesNotContain("Fridays");
        assertThat(manager.get("/api/notifications").ok().body().toString()).doesNotContain("private report");
        owner.post("/api/records/risk.concern", Map.of("subject", "OTHER", "text", "x")).is(403);

        owner.post("/api/risk/concerns/" + id + "/answers", Map.of("text", "Which shop?")).ok();
        var outside = new Browser();
        outside.post(road + "/follow", Map.of("code", "AAAA-BBBB-CCCC-DDDD")).is(422);
        var seen = outside.post(road + "/follow", Map.of("code", code.toLowerCase().replace("-", " "))).ok().body();
        assertThat(seen.get("state").asString()).isEqualTo("WORKING");
        assertThat(seen.get("messages").get(0).get("text").asString()).isEqualTo("Which shop?");
        assertThat(seen.get("messages").get(0).get("person").isNull()).isTrue();
        outside.post(road + "/more", Map.of("code", code, "text", "The one in town")).ok();
        assertThat(owner.get("/api/risk/concerns/" + id).ok().body().get("messages")).hasSize(2);

        owner.post("/api/records/risk.concern/" + id + "/actions/close").is(409);
        var version = owner.get("/api/records/risk.concern/" + id).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/risk.concern/" + id, Map.of("version", version, "values", Map.of("outcome", "We changed how we count."))).ok();
        assertThat(outside.post(road + "/follow", Map.of("code", code)).ok().body().get("outcome").isNull()).isTrue();
        owner.post("/api/records/risk.concern/" + id + "/actions/close").ok();
        assertThat(outside.post(road + "/follow", Map.of("code", code)).ok().body().get("outcome").asString()).isEqualTo("We changed how we count.");
        outside.post(road + "/more", Map.of("code", code, "text", "More")).is(409);
        // The code opens nothing in another company.
        var other = signUp("Other reports");
        other.put("/api/risk/concerns/page", Map.of("active", true)).ok();
        outside.post("/api/open" + other.get("/api/risk/concerns/page").ok().body().get("address").asString() + "/follow", Map.of("code", code)).is(422);
    }
}
