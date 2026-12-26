package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class TendersTest extends IntegrationTest {

    @Test
    void bidsStaySealedUntilTheClosingTimeAndTheAwardSaysWhy() {
        var owner = signUp("Tenders");
        String a = supplier(owner, "Alpha"), b = supplier(owner, "Beta");
        var base = "/api/records/purchasing.tender";
        owner.post(base, Map.of("name", "Wrong", "closesAt", OffsetDateTime.now().minusDays(1).toString())).is(422);
        owner.post(base, Map.of("name", "Wrong", "closesAt", OffsetDateTime.now().plusDays(1).toString(), "points", List.of(Map.of("name", "Quality", "weight", 70), Map.of("name", "Speed", "weight", 40)))).is(422);
        var id = Fill.add(owner, "purchasing.tender", Map.of("name", "New roof", "closesAt", OffsetDateTime.now().plusDays(1).toString(), "points", List.of(Map.of("name", "Quality", "weight", 40))));
        var road = "/api/purchasing/tenders/" + id;
        owner.post(road + "/bids", Map.of("supplierId", a, "amount", 1000)).is(409);
        act(owner, id, "start").ok();
        owner.post(road + "/bids", Map.of("supplierId", a, "amount", 1200)).ok();
        owner.post(road + "/bids", Map.of("supplierId", a, "amount", 1000, "terms", "In ten days")).ok();
        owner.post(road + "/bids", Map.of("supplierId", b, "amount", 1250)).ok();
        var sealed = owner.get(road).ok().body();
        assertThat(sealed.get("bids")).hasSize(2);
        assertThat(sealed.toString()).doesNotContain("1000", "1250", "ten days");
        act(owner, id, "open").is(409);

        everything().sql("UPDATE purchasing.tender SET closes_at = now() - interval '1 minute' WHERE id = ?::uuid").param(id).update();
        owner.post(road + "/bids", Map.of("supplierId", b, "amount", 900)).is(409);
        act(owner, id, "open").ok();
        var open = owner.get(road).ok().body();
        JsonNode alpha = bid(open, "Alpha"), beta = bid(open, "Beta");
        assertThat(Books.number(alpha.get("amount"))).isEqualByComparingTo("1000");
        assertThat(Books.number(beta.get("pricePoints"))).isEqualByComparingTo("80");
        String quality = open.get("points").get(0).get("id").asString(), one = road + "/bids/" + alpha.get("id").asString(), two = road + "/bids/" + beta.get("id").asString();
        owner.post(road + "/award", Map.of("bid", alpha.get("id").asString())).is(409);
        owner.put(one + "/points", Map.of(quality, 101)).is(422);
        owner.put(one + "/points", Map.of(quality, 50)).ok();
        owner.put(two + "/points", Map.of(quality, 90)).ok();
        open = owner.get(road).ok().body();
        // 60% of 100 and 40% of 50; 60% of 80 and 40% of 90.
        assertThat(Books.number(bid(open, "Alpha").get("total"))).isEqualByComparingTo("80");
        assertThat(Books.number(bid(open, "Beta").get("total"))).isEqualByComparingTo("84");
        assertThat(open.get("bids").get(0).get("supplier").asString()).isEqualTo("Beta");
        owner.post(road + "/award", Map.of("bid", alpha.get("id").asString())).is(422);
        owner.post(road + "/award", Map.of("bid", alpha.get("id").asString(), "reason", "Beta has no licence")).ok();
        assertThat(owner.get(road).ok().body().get("winnerId").asString()).isEqualTo(a);
        owner.post(road + "/award", Map.of("bid", beta.get("id").asString())).is(409);
        signUp("Other tenders").get(road).is(404);
    }

    private static String supplier(Browser owner, String name) { return Fill.add(owner, "contacts.contact", Map.of("name", name, "kind", "ORGANISATION", "supplier", true)); }
    private static Answer act(Browser owner, String id, String action) { return owner.post("/api/records/purchasing.tender/" + id + "/actions/" + action); }
    private static JsonNode bid(JsonNode view, String supplier) {
        for (var b : view.get("bids")) if (b.get("supplier").asString().equals(supplier)) return b;
        throw new AssertionError(supplier);
    }
}
