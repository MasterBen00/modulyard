package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class WholesaleExceptionsTest extends IntegrationTest {
    private static final String QUEUE = "/api/morning/focus?keys=inventory.short_picks,sales.held";

    @Test
    void scopesApplyBeforeCountingAndFollowUpsAreIdempotent() throws Exception {
        var owner = signUp("Wholesale exceptions");
        new Books(owner);
        var stock = new Stockroom(owner);
        role(owner, "Seller", Map.of("sales.order.view", "TEAM"));
        role(owner, "Store keeper", Map.of("inventory.delivery.view", "BRANCH"));
        role(owner, "Accountant", Map.of("sales.order.view", "ALL", "inventory.delivery.view", "ALL"));
        role(owner, "Own stock", Map.of("inventory.delivery.view", "OWN"));
        var seller = addMember(owner, "Seller");
        var keeper = addMember(owner, "Store keeper");
        var accountant = addMember(owner, "Accountant");
        var ownStock = addMember(owner, "Own stock");
        var branch = Fill.add(owner, "organisation.branch", Map.of("name", "Main branch"));
        var team = Fill.add(owner, "organisation.department", Map.of("name", "Wholesale sales"));
        place(owner, seller, Map.of("departmentId", team));
        place(owner, accountant, Map.of("departmentId", team, "branchId", branch));
        place(owner, keeper, Map.of("branchId", branch));

        var s = new SalesDesk(owner, Map.of("creditLimit", 100));
        var visibleOrder = order(owner, s, accountant, "Your team");
        var hiddenOrder = order(owner, s, owner, "Another team");
        var item = stock.item("Box", 10);
        var visibleDelivery = delivery(stock, item, accountant);
        var ownDelivery = delivery(stock, item, ownStock);

        assertThat(seller.get(QUEUE).ok().body().toString()).contains(visibleOrder).doesNotContain(hiddenOrder, visibleDelivery);
        assertThat(keeper.get(QUEUE).ok().body().toString()).contains(visibleDelivery).doesNotContain(ownDelivery, visibleOrder);
        assertThat(ownStock.get(QUEUE).ok().body().toString()).contains(ownDelivery).doesNotContain(visibleDelivery);
        assertThat(accountant.get(QUEUE).ok().body().toString()).contains(visibleOrder, hiddenOrder, visibleDelivery, ownDelivery);
        assertThat(seller.get("/api/morning").ok().body().toString()).doesNotContain("sales.held");

        var due = LocalDate.now().plusDays(1).toString();
        var path = "/api/morning/focus/sales.held/" + visibleOrder + "/task";
        var assignment = Map.of("assigneeId", accountant.me().get("userId").asString(), "dueOn", due);
        seller.post(path, Map.of("assigneeId", keeper.me().get("userId").asString(), "dueOn", due)).is(422);
        seller.post("/api/morning/focus/sales.held/" + hiddenOrder + "/task", assignment).is(404);
        try (var people = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var answer : people.invokeAll(List.<Callable<Answer>>of(() -> seller.post(path, assignment), () -> seller.post(path, assignment)))) {
                answer.get().ok();
            }
        }
        var tasks = accountant.get("/api/records/sales.order/" + visibleOrder + "/tasks").ok().body();
        assertThat(tasks.size()).isEqualTo(1);
        assertThat(accountant.get(QUEUE).ok().body().toString()).contains(tasks.get(0).get("id").asString(), due);
        s.act("sales.order", visibleOrder, "cancel").ok();
        assertThat(accountant.get(QUEUE).ok().body().toString()).doesNotContain(visibleOrder);
        assertThat(accountant.get("/api/records/sales.order/" + visibleOrder + "/tasks").ok().body().size()).isEqualTo(1);
    }

    private static void role(Browser owner, String name, Map<String, String> permissions) {
        owner.post("/api/roles", Map.of("name", name, "permissions", permissions)).ok();
    }

    private static void place(Browser owner, Browser person, Map<String, Object> place) {
        for (var member : owner.get("/api/members").ok().body().get("members")) {
            if (!member.get("email").asString().equals(person.email)) continue;
            var values = new java.util.HashMap<>(place);
            values.put("active", true);
            values.put("roleIds", member.get("roleIds"));
            owner.put("/api/members/" + member.get("id").asString(), values).ok();
            return;
        }
        throw new AssertionError("Member not found");
    }

    private static String order(Browser owner, SalesDesk desk, Browser responsible, String title) {
        var id = desk.order(Map.of("billing", "ORDER", "ownerId", responsible.me().get("userId").asString()), SalesDesk.work(title, 200));
        assertThat(desk.text("sales.order", id, "state")).isEqualTo("HELD");
        return id;
    }

    private static String delivery(Stockroom stock, String item, Browser responsible) {
        return stock.add(Stockroom.DELIVERY, Map.of("contactId", stock.contact, "warehouseId", stock.main,
                "ownerId", responsible.me().get("userId").asString(), "lines", List.of(Stockroom.line(item, 3, "picked", 1))));
    }
}
