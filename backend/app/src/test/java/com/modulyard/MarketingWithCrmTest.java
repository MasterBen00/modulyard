package com.modulyard;

import static com.modulyard.MarketingDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** What marketing does more when CRM is in the app too. */
class MarketingWithCrmTest extends IntegrationTest {

    private static final String LEADS = "SELECT count(*) FROM crm.lead WHERE email = ?";

    @Test
    void aFormAnswerBecomesOneLeadWithItsSource() {
        var d = new MarketingDesk(signUp("With CRM")).start();
        var email = newEmail();
        var campaign = d.campaign(Map.of());
        var form = d.form(Map.of("makeLead", true, "campaignId", campaign));
        var address = OPEN + "form/" + d.code(FORM, form);
        for (int i = 0; i < 2; i++) new Browser().post(address, Map.of("name", "Rima Das", "email", email, "message", "Call me")).ok();
        assertThat(everything().sql(LEADS).param(email).query(Long.class).single()).isEqualTo(1);
        assertThat(everything().sql("SELECT s.name FROM crm.lead l JOIN crm.source s ON s.id = l.source_id WHERE l.email = ? AND l.owner_id IS NOT NULL").param(email).query(String.class).single()).isEqualTo("Website");
        assertThat(d.view(campaign).get("leads").asInt()).isEqualTo(1);
        assertThat(d.view(campaign).get("answers").asInt()).isEqualTo(2);

        // Without the module nothing breaks, and no lead is made.
        everything().sql("UPDATE platform.company SET modules_off = '{crm}' WHERE id = ?::uuid").param(d.owner.companyId()).update();
        var other = newEmail();
        new Browser().post(address, Map.of("name", "Later", "email", other)).ok();
        assertThat(everything().sql(LEADS).param(other).query(Long.class).single()).isZero();
        d.owner.post("/api/records/" + FORM, Map.of("name", "New", "title", "New", "makeLead", true)).is(422);
    }

    @Test
    void wonDealsCountForTheLastCampaign() {
        var d = new MarketingDesk(signUp("Deals")).start();
        everything().sql("UPDATE platform.company SET modules_off = '{accounting}' WHERE id = ?::uuid").param(d.owner.companyId()).update();
        var email = newEmail();
        String first = d.campaign(Map.of("name", "First")), second = d.campaign(Map.of("name", "Second"));
        for (var campaign : new String[] {first, second}) new Browser().post(OPEN + "form/" + d.code(FORM, d.form(Map.of("campaignId", campaign))), Map.of("name", "Buyer", "email", email)).ok();
        var contact = everything().sql("SELECT id::text FROM contacts.contact WHERE email = ?").param(email).query(String.class).single();
        d.owner.post("/api/m/crm/start").ok();
        var deal = Fill.add(d.owner, "crm.deal", Map.of("name", "Order", "contactId", contact, "value", 900, "expectedOn", "2030-01-01", "nextStep", "Sign", "personId", contact));
        var reason = everything().sql("SELECT id::text FROM crm.reason WHERE company_id = ?::uuid AND kind = 'WON' LIMIT 1").param(d.owner.companyId()).query(String.class).single();
        d.owner.post("/api/m/crm/deals/" + deal + "/close", Map.of("won", true, "reasonId", reason)).ok();
        assertThat(Books.number(d.view(first).get("income"))).isEqualByComparingTo("0");
        assertThat(Books.number(d.view(second).get("income"))).isEqualByComparingTo("900");

        // The first one was used a week earlier.
        everything().sql("UPDATE marketing.entry SET created_at = created_at - interval '7 days' WHERE campaign_id = ?::uuid").param(first).update();
        var rows = d.owner.get("/api/reports/marketing.credit").ok().body().get("result").get("rows");
        assertThat(rows).hasSize(3);
        var row = rows.valueStream().filter(r -> r.get("values").get(0).asString().equals("First")).findFirst().orElseThrow().get("values");
        assertThat(java.util.stream.IntStream.range(1, 5).mapToObj(i -> Books.number(row.get(i)).intValue())).containsExactly(0, 900, 450, 300);
        var settings = (tools.jackson.databind.node.ObjectNode) d.owner.get("/api/m/marketing/settings").ok().body().get("settings");
        d.owner.put("/api/m/marketing/settings", settings.deepCopy().put("credit", "SECOND")).is(422);
        d.owner.put("/api/m/marketing/settings", settings.put("credit", "FIRST").put("creditDays", 5)).ok();
        assertThat(Books.number(d.view(first).get("income"))).isEqualByComparingTo("0");
        assertThat(Books.number(d.view(second).get("income"))).isEqualByComparingTo("900");
        d.owner.put("/api/m/marketing/settings", settings.put("creditDays", 20)).ok();
        assertThat(Books.number(d.view(first).get("income"))).isEqualByComparingTo("900");
    }
}
