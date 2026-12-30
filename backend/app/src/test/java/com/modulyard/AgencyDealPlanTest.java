package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class AgencyDealPlanTest extends IntegrationTest {

    @Test
    void aSharedPlanOnlyAllowsItsCustomerCommitmentsToBeAcknowledged() {
        var owner = signUp("Agency plans");
        var crm = new CrmDesk(owner);
        var deal = crm.deal("New site", "note", "Internal margin estimate");
        var other = crm.deal("Other deal");
        var base = "/api/m/crm/deals/" + deal + "/plan";
        var agency = owner.post(base, Map.of("title", "Send designs", "dueOn", "2027-01-30", "side", "AGENCY")).ok().body().get("commitments").get(0).get("id").asString();
        var customer = owner.post(base, Map.of("title", "Agree delivery scope", "dueOn", "2027-02-01", "side", "CUSTOMER")).ok().body().get("commitments").get(1).get("id").asString();
        var foreign = owner.post("/api/m/crm/deals/" + other + "/plan", Map.of("title", "Other work", "dueOn", "2027-01-30", "side", "CUSTOMER")).ok().body().get("commitments").get(0).get("id").asString();
        owner.post("/api/roles", Map.of("name", "Read deals", "permissions", Map.of("crm.deal.view", "ALL", "crm.deal.edit", "OWN"))).ok();
        var viewer = addMember(owner, "Read deals");
        viewer.get(base).ok();
        viewer.post(base + "/share").is(403);
        var path = shared(owner, base);
        var visitor = new Browser();
        assertThat(visitor.get(path).ok().body().toString()).contains("Send designs", "Agree delivery scope").doesNotContain("Internal margin", "Other work");
        visitor.post(path + "/" + agency + "/acknowledge", Map.of("name", "Client")).is(404);
        visitor.post(path + "/" + foreign + "/acknowledge", Map.of("name", "Client")).is(404);
        var ack = path + "/" + customer + "/acknowledge";
        visitor.post(ack, Map.of("name", "")).is(422);
        var acknowledged = visitor.post(ack, Map.of("name", "Client")).ok().body();
        assertThat(acknowledged.get("commitments").get(1).get("doneAt").isNull()).isFalse();
        assertThat(acknowledged.get("commitments").get(1).get("acknowledgedBy").asString()).isEqualTo("Client");
        assertThat(visitor.post(ack, Map.of("name", "Someone else")).ok().body()).isEqualTo(acknowledged);
        owner.post(base + "/" + agency + "/complete").ok();
        var rotated = shared(owner, base);
        visitor.get(path).is(404);
        everything().sql("UPDATE crm.deal_plan_link SET expires_at = now() - interval '1 second' WHERE deal_id = ?::uuid").param(deal).update();
        visitor.get(rotated).is(404);
        var current = shared(owner, base);
        owner.delete(base + "/share").ok();
        visitor.get(current).is(404);
    }

    private String shared(Browser owner, String base) {
        var url = owner.post(base + "/share").ok().body().get("url").asString();
        return "/api/open/crm/deal-plan/" + url.substring(url.lastIndexOf('/') + 1);
    }
}
