package com.modulyard;

import static com.modulyard.SubscriptionsDesk.on;
import static com.modulyard.SubscriptionsDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Goods that go to a customer again and again, as deliveries of the stock module. */
class BoxTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void boxesGoOutOnTheirDays() {
        var owner = signUp("Coffee club");
        var d = new SubscriptionsDesk(owner);
        var stock = new Stockroom(owner);
        String beans = stock.item("Beans", 5), mug = stock.item("Mug", 2);
        d.edit(SubscriptionsDesk.PLAN, d.fixed("Nothing yet", 10), "goods", List.of(with("itemId", beans, "quantity", 1))).is(422);
        var plan = d.fixed("Monthly beans", 300, "boxEvery", 2, "boxUnit", "WEEK", "boxLead", 2, "goods", List.of(with("itemId", beans, "quantity", 2)));
        var email = newEmail();
        var id = d.start(plan, "2026-03-02", "contactId", d.customer("Drinker", email));
        d.morning("2026-03-02", worker);
        var first = boxes(owner, id);
        assertThat(first.get("nextOn").asString()).isEqualTo("2026-03-16");
        assertThat(first.get("boxes").size()).isEqualTo(1);
        var delivery = first.get("boxes").get(0).get("documentId").asString();
        assertThat(d.record("inventory.delivery", delivery).get("values").get("orderNumber").asString()).isEqualTo(d.text(id, "number"));
        // A morning that runs twice sends nothing twice.
        d.morning("2026-03-02", worker);
        assertThat(boxes(owner, id).get("boxes").size()).isEqualTo(1);
        stock.receive(Stockroom.line(beans, 50, "cost", 5));
        on("2026-03-03", () -> owner.post("/api/records/inventory.delivery/" + delivery + "/actions/deliver").ok());
        assertThat(boxes(owner, id).get("boxes").get(0).get("state").asString()).isEqualTo("SENT");
        assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your box is on its way%'").param(email).query(Integer.class).single()).isEqualTo(1);

        // The customer skips one, then wants the next on a Friday.
        var link = "/api/open" + owner.post("/api/m/subscriptions/" + id + "/link").ok().body().get("url").asString().split("/open", 2)[1] + "/boxes";
        var guest = new Browser();
        on("2026-03-05", () -> {
            guest.post(link + "/skip", Map.of("on", "2026-03-20")).is(409);
            assertThat(guest.post(link + "/skip", Map.of("on", "2026-03-16")).ok().body().get("nextOn").asString()).isEqualTo("2026-03-30");
            guest.post(link + "/skip", Map.of("on", "2026-03-16")).is(409);
            guest.post(link + "/move", Map.of("to", "2026-03-06")).is(422);
            var moved = guest.post(link + "/move", Map.of("to", "2026-03-20")).ok().body();
            assertThat(moved.get("following").asString()).isEqualTo("2026-04-03");
            guest.post(link + "/address", Map.of("sendTo", "At the office")).ok();
        });
        d.edit(SubscriptionsDesk.SUBSCRIPTION, id, "goods", List.of(with("itemId", beans, "quantity", 1), with("itemId", mug, "quantity", 1))).ok();
        d.morning("2026-03-17", worker);
        assertThat(boxes(owner, id).get("boxes").size()).isEqualTo(1);
        // Two days before its day it is made ready.
        d.morning("2026-03-18", worker);
        var second = boxes(owner, id);
        assertThat(second.get("nextOn").asString()).isEqualTo("2026-04-03");
        var next = d.record("inventory.delivery", second.get("boxes").get(0).get("documentId").asString()).get("values");
        assertThat(next.get("lines").size()).isEqualTo(2);
        assertThat(next.get("address").asString()).isEqualTo("At the office");
        assertThat(next.get("date").asString()).isEqualTo("2026-03-20");

        on("2026-03-18", () -> {
            var rows = owner.get("/api/reports/subscriptions.boxes?to=2026-04-20").ok().body().get("result").get("rows");
            assertThat(rows.size()).isEqualTo(2);
        });
        d.settings("customerChange", false).ok();
        on("2026-03-18", () -> guest.post(link + "/skip", Map.of("on", "2026-04-03")).is(409));
    }

    private static JsonNode boxes(Browser owner, String id) { return owner.get("/api/m/subscriptions/" + id + "/boxes").ok().body(); }

    @Test
    void aPausedSubscriptionGetsNoBox() {
        var owner = signUp("Paused boxes");
        var d = new SubscriptionsDesk(owner);
        var tea = new Stockroom(owner).item("Tea", 5);
        var plan = d.plan("Tea for all", "boxEvery", 1, "goods", List.of(with("itemId", tea, "quantity", 2)));
        d.price(plan, "kind", "PERSON", "unitPrice", 50);
        var id = d.start(plan, "2026-01-31", "people", 3);
        d.morning("2026-01-31", worker);
        assertThat(boxes(owner, id).get("nextOn").asString()).isEqualTo("2026-02-28");
        // Everybody gets theirs.
        assertThat(boxes(owner, id).get("goods").get(0).get("quantity").asInt()).isEqualTo(6);
        on("2026-02-10", () -> d.ask(id, "pause", "now", true).ok());
        d.morning("2026-03-20", worker);
        assertThat(boxes(owner, id).get("boxes").size()).isEqualTo(1);
        assertThat(boxes(owner, id).get("waits").isNull()).isFalse();
        on("2026-03-20", () -> d.act(id, "resume").ok());
        // The first month was never paid, and nothing leaves before it is.
        d.morning("2026-03-21", worker);
        assertThat(boxes(owner, id).get("boxes").size()).isEqualTo(1);
        on("2026-03-21", () -> { for (var bill : d.overview(id).get("bills")) if (bill.get("balance").asDouble() > 0 && "INVOICE".equals(bill.get("document").asString())) d.pay(bill); });
        d.morning("2026-03-21", worker);
        assertThat(boxes(owner, id).get("boxes").size()).isEqualTo(2);
        assertThat(boxes(owner, id).get("nextOn").asString()).isEqualTo("2026-04-21");
    }
}
