package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** New customers who start a subscription by themselves. */
class SignUpTest extends IntegrationTest {

    private String link(Browser owner, String email) {
        var text = everything().sql("SELECT payload->>'text' FROM platform.job WHERE company_id = ? AND payload->>'to' = ? AND payload->>'text' LIKE '%/open/subscribe/confirm/%' ORDER BY id DESC LIMIT 1").param(owner.companyId()).param(email).query(String.class).single();
        return "/api/open/subscribe/confirm/" + text.replaceAll("(?s).*/open/subscribe/confirm/(\\S+).*", "$1");
    }

    private int subscriptions(Browser owner) { return owner.post("/api/records/subscriptions.subscription/find", Map.of()).ok().body().get("rows").size(); }

    @Test
    void aPlanStartsOnlyAfterTheEmailIsConfirmed() {
        var d = new SubscriptionsDesk(signUp("Open plans"));
        var owner = d.owner;
        var plan = d.fixed("Garden box", 40);
        d.fixed("Only for us", 10, "online", false);
        var at = "/api/open/subscribe/" + owner.companyId();
        var visitor = new Browser();
        visitor.get(at).is(404);
        d.settings("signUp", true).ok();
        var page = visitor.get(at).ok().body();
        assertThat(page.get("plans").findValuesAsString("name")).containsExactly("Garden box");
        assertThat(page.get("plans").get(0).get("price").asString()).contains("40");

        visitor.post(at, Map.of("plan", plan, "name", "", "email", "no", "people", 0)).is(422);
        var email = newEmail();
        visitor.post(at, Map.of("plan", plan, "name", "Noor Example", "email", email)).ok();
        assertThat(subscriptions(owner)).isZero();
        var confirm = link(owner, email);
        assertThat(visitor.get(confirm).ok().body().get("started").asBoolean()).isFalse();
        // A new price afterwards does not change what they agreed to.
        d.price(plan, "basePrice", 90);
        var address = visitor.post(confirm).ok().body().get("address").asString();
        visitor.post(confirm).ok();
        assertThat(subscriptions(owner)).isEqualTo(1);
        var mine = visitor.get("/api" + address).ok().body();
        assertThat(mine.get("state").asString()).isEqualTo("ACTIVE");
        assertThat(mine.get("bills").get(0).toString()).contains("40");

        // The same address again uses the same contact, and a plan that was withdrawn cannot start.
        visitor.post(at, Map.of("plan", plan, "name", "Somebody", "email", email)).ok();
        var second = link(owner, email);
        d.settings("signUp", false).ok();
        visitor.post(second).is(404);
        assertThat(owner.post("/api/records/contacts.contact/find", Map.of("filters", List.of(Map.of("field", "email", "operator", "is", "value", email)))).ok().body().get("rows").size()).isEqualTo(1);
    }
}
