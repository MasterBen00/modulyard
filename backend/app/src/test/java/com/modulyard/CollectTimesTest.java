package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Customers choose when they collect an order, and only so many come at once. */
class CollectTimesTest extends IntegrationTest {

    private static final Pattern TIME = Pattern.compile("<option value=\"(20[^\"]+)\">([0-9:]+)</option>");

    private static List<String> times(WebsiteDesk.Shopper s) { return TIME.matcher(s.see("/checkout/delivery").is(200).text()).results().map(m -> m.group(1).replace("&#43;", "+")).toList(); }

    private static Map<String, Object> place(Object... more) {
        var all = new HashMap<String, Object>(Map.of("name", "At the shop", "kind", "COLLECT", "place", "1 Main Road", "times", true, "opens", "11:00", "closes", "12:00", "stepMinutes", 30, "most", 1, "leadMinutes", 0, "daysAhead", 1));
        for (int i = 0; i < more.length; i += 2) all.put((String) more[i], more[i + 1]);
        return all;
    }

    @Test
    void eachTimeIsGivenToAsManyCustomersAsTheShopCanServe() {
        var d = new WebsiteDesk(signUp("Collects"), port, json);
        var item = d.work("Pizza", 10);
        d.product(item);
        d.owner.post("/api/records/website.delivery_way", Map.of("values", place("closes", "10:00"))).is(422);
        d.owner.post("/api/records/website.delivery_way", Map.of("values", place("closedOn", List.of("Someday")))).is(422);
        var way = d.add("website.delivery_way", place());

        var first = d.shopper().takes(item, 1).says(newEmail(), "kind", "COLLECT");
        // With one place it is chosen already, but the time is not.
        first.see("/checkout/pay").is(303);
        var free = times(first);
        assertThat(free.size()).isBetween(3, 6);
        String last = free.getLast();
        first.press("/checkout/delivery", "way", way).is(422);
        first.press("/checkout/delivery", "way", way, "at-" + way, "2020-01-01T11:00Z").is(409);
        first.press("/checkout/delivery", "way", way, "at-" + way, last).is(303);

        var second = d.shopper().takes(item, 1).says(newEmail(), "kind", "COLLECT");
        second.press("/checkout/delivery", "way", way, "at-" + way, last).is(303);
        String seen = second.see("/checkout/pay").is(200).field("seen");

        var code = first.done("CASH");
        assertThat(first.see(code).is(200).plain()).contains("Collect at At the shop, ");
        assertThat(times(second)).doesNotContain(last).hasSize(free.size() - 1);
        // The second one was a moment too late.
        assertThat(second.press("/checkout/pay", "pay", "CASH", "seen", seen).is(409).plain()).contains("not free any more").contains("When do you come?");
        second.press("/checkout/delivery", "way", way, "at-" + way, times(second).getLast()).is(303);
        second.done("CASH");

        var till = new PosDesk(d.owner);
        till.open(0);
        var waiting = d.owner.get("/api/pos/collect").ok().body();
        assertThat(waiting.size()).isEqualTo(2);
        assertThat(waiting.get(0).get("comes").asString()).isLessThan(waiting.get(1).get("comes").asString());

        // A cancelled order gives its time back.
        var order = waiting.get(1).get("id").asString();
        assertThat(d.get(WebsiteDesk.ORDER, order).get("wayId").asString()).isEqualTo(way);
        d.act(WebsiteDesk.ORDER, order, "cancel").ok();
        assertThat(times(d.shopper().takes(item, 1).says(newEmail(), "kind", "COLLECT"))).contains(last);

        var day = LocalDate.now().getDayOfWeek();
        d.edit("website.delivery_way", way, "closedOn", List.of(day.name(), day.plus(1).name(), day.minus(1).name(), day.plus(2).name())).ok();
        assertThat(d.shopper().takes(item, 1).says(newEmail(), "kind", "COLLECT").see("/checkout/delivery").is(200).plain()).contains("no free time");
    }

    @Test
    void anOnlineOrderKeepsThePriceTheCustomerSaw() {
        var d = new WebsiteDesk(signUp("Seen prices"), port, json);
        var item = d.work("Cake", 100);
        d.product(item);
        d.add("sales.offer", Map.of("name", "Half price for staff orders", "kind", "PERCENT", "percent", 50, "startsOn", "2026-01-01"));
        d.add("website.delivery_way", place());
        var buyer = d.shopper().takes(item, 1).says(newEmail(), "kind", "COLLECT");
        var way = d.owner.post("/api/records/website.delivery_way/find", Map.of()).ok().body().get("rows").get(0).get("id").asString();
        buyer.press("/checkout/delivery", "way", way, "at-" + way, times(buyer).getLast()).is(303);
        buyer.done("CASH");
        var order = d.owner.post("/api/records/sales.order/find", Map.of()).ok().body().get("rows").get(0).get("values");
        assertThat(order.get("total").asDouble()).isEqualTo(100);
    }

    @Test
    void whatTheFormFillsInCountsForTheApiToo() {
        var d = new WebsiteDesk(signUp("Starts"), port, json);
        var type = "accounting.close_step";
        var step = new HashMap<String, Object>(Map.of("name", "Count the cash", "assigneeId", d.owner.me().get("userId").asString(), "dueDay", 5));
        assertThat(d.get(type, d.add(type, step)).get("needed").asBoolean()).isTrue();
        step.put("needed", false);
        step.put("name", "Look at the post");
        assertThat(d.get(type, d.add(type, step)).get("needed").asBoolean()).isFalse();
    }
}
