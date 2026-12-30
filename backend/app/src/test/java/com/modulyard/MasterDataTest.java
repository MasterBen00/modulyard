package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class MasterDataTest extends IntegrationTest {
    @Test
    void twoSitesCannotSpendTheSameSharedCredit() throws Exception {
        var owner = signUp("Customer sites");
        new Books(owner);
        var account = Fill.add(owner, "contacts.contact", Map.of("name", "Central account", "kind", "ORGANISATION",
                "customer", true, "creditLimit", 100, "sharedCredit", true));
        var one = new SalesDesk(owner, Map.of("parentId", account));
        var two = new SalesDesk(owner, Map.of("parentId", account));
        var first = one.draft(SalesDesk.ORDER, Map.of(), List.of(SalesDesk.work("Site service one", 60)));
        var second = two.draft(SalesDesk.ORDER, Map.of(), List.of(SalesDesk.work("Site service two", 60)));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var run : pool.invokeAll(List.<Callable<Answer>>of(() -> one.act(SalesDesk.ORDER, first, "confirm"),
                    () -> two.act(SalesDesk.ORDER, second, "confirm")))) run.get().ok();
        }
        assertThat(List.of(one.text(SalesDesk.ORDER, first, "state"), two.text(SalesDesk.ORDER, second, "state")))
                .containsExactlyInAnyOrder("CONFIRMED", "HELD");
        var held = one.text(SalesDesk.ORDER, first, "state").equals("HELD") ? first : second;
        assertThat(one.text(SalesDesk.ORDER, held, "holdReason")).contains("shared limit");
        assertThat(one.text(SalesDesk.ORDER, first, "contactId")).isEqualTo(one.customer);
        assertThat(two.text(SalesDesk.ORDER, second, "contactId")).isEqualTo(two.customer);
        var standalone = new SalesDesk(owner);
        standalone.order(Map.of(), SalesDesk.work("Independent order", 200));
    }

    @Test
    void aFutureItemNeedsAnotherReviewerAndItsEffectiveReleaseBeforePricing() {
        var owner = signUp("Product launch");
        new Books(owner);
        var stock = new Stockroom(owner);
        var today = LocalDate.now(ZoneId.of(owner.me().get("company").get("timeZone").asString()));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "New service", "kind", "SERVICE", "state", "DRAFT",
                "unitId", stock.unit, "launchOn", today.plusDays(1), "salesPrice", 125));
        var sales = new SalesDesk(owner);
        var line = SalesDesk.work("Book service", 125, "itemId", item);
        owner.post("/api/records/sales.order", Map.of("contactId", sales.customer, "lines", List.of(line))).is(422);
        owner.post("/api/catalogue/price", Map.of("item", item)).is(422);
        sales.act("catalogue.item", item, "approve_launch").is(403);
        owner.post("/api/roles", Map.of("name", "Launch reviewer", "permissions", Map.of(
                "catalogue.item.view", "ALL", "catalogue.item.approve_launch", "ALL"))).ok();
        var reviewer = addMember(owner, "Launch reviewer");
        reviewer.post("/api/records/catalogue.item/" + item + "/actions/approve_launch").ok();
        owner.daily();
        assertThat(sales.text("catalogue.item", item, "state")).isEqualTo("DRAFT");
        owner.post("/api/catalogue/price", Map.of("item", item)).is(422);
        everything().sql("UPDATE catalogue.item SET launch_on = ? WHERE id = ?::uuid").params(today.minusDays(1), item).update();
        owner.daily();
        var active = sales.get("catalogue.item", item);
        assertThat(active.get("state").asString()).isEqualTo("ACTIVE");
        assertThat(active.get("launchedAt").isNull()).isFalse();
        assertThat(Books.number(owner.post("/api/catalogue/price", Map.of("item", item)).ok().body().get("amount"))).isEqualByComparingTo("125");
        sales.order(Map.of(), line);
    }
}
