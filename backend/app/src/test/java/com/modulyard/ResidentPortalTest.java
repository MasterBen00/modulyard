package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ResidentPortalTest extends IntegrationTest {

    @Test
    void aTenantAndAnOwnerSeeTheirOwn() {
        var d = new PropertyDesk(signUp("Quiet court"));
        var tenant = d.person("Tina Tenant");
        d.lease(d.a, tenant);
        var hall = Fill.add(d.owner, "property.hall", Map.of("name", "Party room", "propertyId", d.house, "opens", "10:00", "closes", "22:00", "price", 25));
        var guest = Fill.add(d.owner, "property.visitor", Map.of("name", "Gus Guest", "unitId", d.a, "why", "Delivery"));
        var other = Fill.add(d.owner, "property.visitor", Map.of("name", "Olga Other", "unitId", d.b));
        Fill.add(d.owner, "property.parcel", Map.of("name", "Big box", "unitId", d.a));

        var tina = enter(d.owner, tenant, d.email(tenant));
        var seen = tina.get(base(d.owner)).ok().body().toString();
        assertThat(seen).contains("Gus Guest", "May they come in?", "Big box", "Ask for Party room").doesNotContain("Olga Other", "What I own");
        act(d.owner, tina, tenant, guest, "let", Map.of()).ok();
        assertThat(d.values("property.visitor", guest).get("approvedBy").asString()).isEqualTo("Portal person");
        assertThat(act(d.owner, tina, tenant, other, "let", Map.of()).status()).isGreaterThanOrEqualTo(400);
        act(d.owner, tina, tenant, d.a, "repair", Map.of("name", "The tap drips", "photo", "bm90IGEgcGljdHVyZSBhdCBhbGw=")).is(422);
        act(d.owner, tina, tenant, d.a, "repair", Map.of("name", "The tap drips", "photo", "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")).ok();
        var repair = everything().sql("SELECT id::text FROM property.repair WHERE company_id = ?::uuid").param(d.owner.companyId()).query(String.class).single();
        assertThat(d.owner.get("/api/files/of/property.repair/" + repair).ok().body().toString()).contains("photo.png");
        act(d.owner, tina, tenant, d.a, "visitor", Map.of("name", "Vera", "day", "2020-01-01")).is(422);
        act(d.owner, tina, tenant, d.a, "visitor", Map.of("name", "Vera")).ok();
        var tomorrow = PropertyDesk.TODAY.plusDays(1).toString();
        assertThat(act(d.owner, tina, tenant, d.a, "hall " + hall, Map.of("day", "2020-01-01", "starts", "18:00", "ends", "20:00")).is(422).body().get("fields").has("day")).isTrue();
        act(d.owner, tina, tenant, d.a, "hall " + hall, Map.of("day", tomorrow, "starts", "18:00", "ends", "20:00", "people", "12")).ok();
        assertThat(tina.get(base(d.owner)).ok().body().toString()).contains("The tap drips", "Visitor: Vera", "Party room, ", "25.00");

        var lora = enter(d.owner, d.landlord, d.email(d.landlord));
        assertThat(lora.get(base(d.owner)).ok().body().toString()).contains("What I own", "a month", "Not rented", "The tap drips").doesNotContain("Vera", "Gus Guest", "Tina");
        assertThat(act(d.owner, lora, d.landlord, guest, "refuse", Map.of()).status()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void anOwnerVotesWithoutTheOffice() {
        var d = new PropertyDesk(signUp("Owners online"));
        var lora = enter(d.owner, d.landlord, d.email(d.landlord));
        var id = Fill.add(d.owner, "property.meeting", Map.of("name", "Yearly meeting", "propertyId", d.house, "meetsAt", java.time.OffsetDateTime.now().plusDays(1).toString(), "quorum", 10,
                "topics", java.util.List.of(Map.of("name", "Paint the stairs", "needs", "HALF"), Map.of("name", "A new lift", "needs", "HALF"))));
        assertThat(lora.get(base(d.owner)).ok().body().toString()).doesNotContain("Yearly meeting");
        d.act("property.meeting", id, "call").ok();
        var road = "/api/property/meetings/" + id;
        var topics = d.owner.get(road).ok().body().get("topics");
        String paint = topics.get(0).get("id").asString(), lift = topics.get(1).get("id").asString();
        assertThat(lora.get(base(d.owner)).ok().body().toString()).contains("Yearly meeting", "Please vote", "Paint the stairs");
        vote(d, lora, id, Map.of(paint, "MAYBE")).is(422);
        vote(d, lora, id, Map.of()).is(422);
        vote(d, lora, id, Map.of(paint, "NO", lift, "YES")).ok();
        vote(d, lora, id, Map.of(paint, "YES")).ok();
        var view = d.owner.get(road).ok().body();
        assertThat(view.get("topics").get(0).get("yes").asDouble()).isPositive();
        assertThat(view.get("topics").get(1).get("yes").asDouble()).isZero();
        everything().sql("UPDATE property.meeting SET meets_at = now() - interval '1 hour' WHERE id = ?::uuid").param(id).update();
        d.owner.post(road + "/close", Map.of("minutes", "We talked.")).ok();
        assertThat(lora.get(base(d.owner)).ok().body().toString()).contains("Paint the stairs: passed", "A new lift: did not pass", "We talked.");
        assertThat(vote(d, lora, id, Map.of(paint, "NO")).status()).isEqualTo(409);
    }

    private static Answer vote(PropertyDesk d, Browser who, String meeting, Map<String, String> votes) { return who.post(base(d.owner) + "/act", Map.of("contact", d.landlord, "part", "meetings", "item", meeting, "act", "vote", "values", votes)); }

    private static String base(Browser owner) { return "/api/open/portal/" + owner.companyId(); }
    private static Answer act(Browser owner, Browser who, String contact, String item, String act, Map<String, String> values) { return who.post(base(owner) + "/act", Map.of("contact", contact, "part", "home", "item", item, "act", act, "values", values)); }

    private Browser enter(Browser owner, String contact, String email) {
        Fill.add(owner, "contacts.portal_person", Map.of("active", true, "name", "Portal person", "email", email, "contactId", contact));
        var guest = new Browser();
        guest.post(base(owner) + "/code", Map.of("email", email)).ok();
        var code = everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your code: %' ORDER BY id DESC LIMIT 1").param(email).query(String.class).single().replaceAll("\\D", "");
        guest.post(base(owner) + "/enter", Map.of("email", email, "code", code)).ok();
        return guest;
    }
}
