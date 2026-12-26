package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Saved reports on pages outside the app. */
class OutsideChartsTest extends IntegrationTest {

    private static String signed(JsonNode chart, String who, long until) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(chart.get("secret").asString().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "?for=" + who + "&until=" + until + "&sign=" + HexFormat.of().formatHex(mac.doFinal((who + "." + until).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    private static String contact(Browser owner, String name) { return Fill.add(owner, "contacts.contact", Map.of("name", name, "kind", "ORGANISATION", "customer", true)); }
    private static void person(Browser owner, String name, String contact) { Fill.add(owner, "contacts.portal_person", Map.of("name", name, "email", newEmail(), "contactId", contact, "active", true)); }
    private static String at(JsonNode chart) { return "/api/open/charts/" + chart.get("address").asString().replaceAll(".*/", ""); }

    @Test
    void aChartShowsOnlyWhatItsAddressIsFor() {
        var owner = signUp("Chart sharers");
        String one = contact(owner, "First customer"), two = contact(owner, "Second customer");
        person(owner, "Ann", one);
        person(owner, "Bob", two);
        var report = owner.post("/api/saved-reports", Map.of("name", "People", "shared", true, "definition", Map.of("source", "contacts.portal_person", "columns", List.of("name")))).ok().body().get("id").asString();
        var path = "/api/saved-reports/" + report + "/outside";
        owner.post(path, Map.of("title", "x".repeat(200))).is(422);
        owner.post(path, Map.of("title", "All", "inPortal", true)).is(422);
        owner.post(path, Map.of("title", "All")).ok();
        var charts = owner.post(path, Map.of("title", "Mine", "per", "contactId", "inPortal", true)).ok().body().get("charts");
        JsonNode all = charts.get(0), mine = charts.get(1);
        assertThat(all.get("secret").isNull()).isTrue();

        var anybody = new Browser();
        var seen = anybody.get(at(all)).ok().body();
        assertThat(seen.get("title").asString()).isEqualTo("All");
        assertThat(seen.get("result").get("rows").toString()).contains("Ann", "Bob");
        assertThat(seen.get("result").get("rows").valueStream().allMatch(r -> r.get("link").isNull())).isTrue();

        long later = Instant.now().plusSeconds(600).getEpochSecond();
        anybody.get(at(mine)).is(403);
        assertThat(anybody.get(at(mine) + signed(mine, one, later)).ok().body().get("result").get("rows").toString()).contains("Ann").doesNotContain("Bob");
        anybody.get(at(mine) + signed(mine, one, later).replace(one, two)).is(403);
        anybody.get(at(mine) + signed(mine, one, Instant.now().minusSeconds(5).getEpochSecond())).is(403);
        anybody.get("/api/open/charts/wrong").is(404);

        signUp("Others").get(path).is(404);
        addMember(owner, "Staff").get(path).is(403);
        owner.delete(path + "/" + all.get("id").asString()).ok();
        anybody.get(at(all)).is(404);
    }

    @Test
    void customersFindTheirChartOnTheirPage() {
        var owner = signUp("Portal charts");
        var one = contact(owner, "First customer");
        var email = newEmail();
        Fill.add(owner, "contacts.portal_person", Map.of("name", "Ann", "email", email, "contactId", one, "active", true));
        var report = owner.post("/api/saved-reports", Map.of("name", "People", "shared", false, "definition", Map.of("source", "contacts.portal_person", "columns", List.of("name")))).ok().body().get("id").asString();
        owner.post("/api/saved-reports/" + report + "/outside", Map.of("title", "Your people", "per", "contactId", "inPortal", true)).ok();
        var base = "/api/open/portal/" + owner.companyId();
        var ann = new Browser();
        assertThat(ann.get(base).ok().body().get("charts").size()).isZero();
        ann.post(base + "/code", Map.of("email", email)).ok();
        var code = everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your code: %' ORDER BY id DESC LIMIT 1").param(email).query(String.class).single().replaceAll("\\D", "");
        ann.post(base + "/enter", Map.of("email", email, "code", code)).ok();
        var chart = ann.get(base).ok().body().get("charts").get(0);
        assertThat(chart.get("title").asString()).isEqualTo("Your people");
        assertThat(new Browser().get(chart.get("address").asString().replace("/open/chart/", "/api/open/charts/")).ok().body().get("result").get("rows").toString()).contains("Ann");
    }
}
