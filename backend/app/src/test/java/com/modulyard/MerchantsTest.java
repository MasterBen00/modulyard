package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MerchantsTest extends IntegrationTest {

    private static final String PAYOUT = "delivery.payout";

    @Test
    void aShopSendsParcelsAndGetsItsCash() {
        var d = new DeliveryDesk(signUp("Merchant courier"));
        var o = d.owner;
        var shop = Fill.add(o, "contacts.contact", Map.of("name", "Sari shop", "kind", "ORGANISATION", "customer", true));
        var area = Fill.add(o, DeliveryDesk.AREA, Map.of("name", "Banani", "places", List.of("Banani"), "charges", List.of(Map.of("charge", 99))));
        var merchant = Fill.add(o, "delivery.merchant", Map.of("contactId", shop, "cashPercent", 1, "returnPercent", 50, "charges", List.of(Map.of("areaId", area, "upToKg", 1, "charge", 60), Map.of("areaId", area, "charge", 80))));

        var email = newEmail();
        Fill.add(o, "contacts.portal_person", Map.of("active", true, "name", "Sam", "email", email, "contactId", shop));
        var base = "/api/open/portal/" + o.companyId();
        var guest = new Browser();
        guest.post(base + "/code", Map.of("email", email)).ok();
        var code = everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your code: %' ORDER BY id DESC LIMIT 1").param(email).query(String.class).single().replaceAll("\\D", "");
        guest.post(base + "/enter", Map.of("email", email, "code", code)).ok();
        java.util.function.BiFunction<String, Map<String, String>, Answer> act = (key, values) -> guest.post(base + "/act", Map.of("contact", shop, "part", "parcels", "item", merchant, "act", key, "values", values));
        act.apply("one", Map.of("recipient", "Rima", "address", "House 1, Banani", "cashDue", "1000", "weight", "0.5")).ok();
        var wrong = act.apply("many", Map.of("rows", "Name,Address,Cash\nOne,Banani 2,5\nTwo,,x"));
        assertThat(wrong.is(422).body().toString()).contains("Row 3", "No parcel was added");
        assertThat(act.apply("many", Map.of("rows", "Name\tPhone\tAddress\tCash\tWeight\tOrder number\nJoy\t01711111111\tBanani 3\t2,000\t4\tA-7\nEva\t\tBanani 4\t\t\tA-8")).ok().body().toString()).contains("2 parcels were added");
        assertThat(guest.get(base).ok().body().toString()).contains("Your order A-7", "Waiting for the parcel").doesNotContain("No parcel");

        var jobs = everything().sql("SELECT id::text FROM delivery.job WHERE merchant_id = ?::uuid ORDER BY number").param(merchant).query(String.class).list();
        assertThat(jobs).hasSize(3);
        assertThat(d.values("delivery.job", jobs.get(0)).get("charge").asDouble()).isEqualTo(60);
        assertThat(d.values("delivery.job", jobs.get(1)).get("charge").asDouble()).isEqualTo(80);
        assertThat(o.get("/api/delivery/labels?merchant=" + merchant).ok().body()).hasSize(3);
        o.post("/api/records/" + PAYOUT, Map.of("merchantId", merchant)).is(422);

        var route = d.route(d.driver("Rana", o), jobs.get(0), jobs.get(1));
        DeliveryDesk.send(o, "START", "routeId", route).ok();
        DeliveryDesk.send(o, "DONE", "stopId", d.stop(route, jobs.get(0)), "cash", 1000).ok();
        DeliveryDesk.send(o, "FAILED", "stopId", d.stop(route, jobs.get(1)), "reasonId", d.reason).ok();
        DeliveryDesk.send(o, "END", "routeId", route).ok();
        d.step("delivery.job", jobs.get(1), "return").ok();
        var payout = Fill.add(o, PAYOUT, Map.of("merchantId", merchant, "untilDate", d.today().toString()));
        var p = d.values(PAYOUT, payout);
        // 60 and one percent of 1,000, and half of 80 for the one that came back.
        assertThat(p.get("lines")).hasSize(2);
        assertThat(p.get("charges").asDouble()).isEqualTo(110);
        assertThat(p.get("net").asDouble()).isEqualTo(890);
        o.post("/api/records/" + PAYOUT, Map.of("merchantId", merchant)).is(422);
        d.step(PAYOUT, payout, "refresh").ok();
        assertThat(guest.get(base).ok().body().toString()).doesNotContain("Payout MPO");
        assertThat(row(o).get(6).asDouble()).isEqualTo(1000);
        d.step(PAYOUT, payout, "paid").ok();
        assertThat(guest.get(base).ok().body().toString()).contains("Payout MPO", "890");
        assertThat(row(o).get(6).asDouble()).isZero();
        o.post("/api/records/" + PAYOUT, Map.of("merchantId", merchant)).is(422);
    }

    @Test
    void aDraftIsMadeOnTheDayItIsDue() {
        var d = new DeliveryDesk(signUp("Payday"));
        var shop = Fill.add(d.owner, "contacts.contact", Map.of("name", "Shoe shop", "kind", "ORGANISATION", "customer", true));
        var merchant = Fill.add(d.owner, "delivery.merchant", Map.of("contactId", shop, "payEvery", 7));
        var job = d.job("merchantId", merchant, "charge", 50, "cashDue", 300);
        var route = d.route(d.driver("Rana", d.owner), job);
        DeliveryDesk.send(d.owner, "START", "routeId", route).ok();
        DeliveryDesk.send(d.owner, "DONE", "stopId", d.stop(route, job), "cash", 300).ok();
        d.owner.daily();
        assertThat(payouts(d)).isZero();
        everything().sql("ALTER TABLE delivery.job DISABLE TRIGGER USER; UPDATE delivery.job SET done_at = done_at - interval '9 days', updated_at = updated_at - interval '9 days' WHERE id = '" + job + "'; ALTER TABLE delivery.job ENABLE TRIGGER USER; UPDATE delivery.merchant SET created_at = created_at - interval '9 days' WHERE id = '" + merchant + "'").update();
        d.owner.daily();
        d.owner.daily();
        assertThat(payouts(d)).isEqualTo(1);
    }

    private static long payouts(DeliveryDesk d) { return everything().sql("SELECT count(*) FROM delivery.payout WHERE company_id = ? AND state = 'DRAFT' AND net = 250").param(d.owner.companyId()).query(Long.class).single(); }
    private static tools.jackson.databind.JsonNode row(Browser o) { return o.get("/api/reports/delivery.merchants?from=" + LocalDate.now().minusDays(5) + "&to=" + LocalDate.now().plusDays(5)).ok().body().get("result").get("rows").get(0).get("values"); }
}
