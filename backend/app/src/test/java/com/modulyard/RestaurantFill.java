package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.RentalDesk.with;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class RestaurantFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var r = new RestaurantDesk(owner);
        r.settings();
        add(owner, "restaurant.service", with("name", "Brunch", "opens", "10:00", "lastSeating", "12:00", "days", List.of(Map.of("weekday", "SUNDAY"))));
        add(owner, "restaurant.closed_day", with("name", "Holiday", "startsOn", RestaurantDesk.day(50)));
        add(owner, "restaurant.table_rule", with("tableId", r.two, "least", 1, "walkIns", true));
        add(owner, "restaurant.guest", with("contactId", r.guest, "allergies", "Nuts"));
        add(owner, "restaurant.waiting", with("name", "Bo", "people", 2));
        var item = add(owner, "catalogue.item", with("name", "Restaurant soup", "kind", "SERVICE", "state", "ACTIVE", "salesPrice", 100, "unitId", add(owner, "catalogue.unit", Map.of("name", "Restaurant piece", "symbol", "rp", "decimals", 0))));
        var dish = add(owner, "restaurant.dish", with("itemId", item, "online", true, "allergens", List.of(Map.of("allergen", "CELERY"))));
        var menu = add(owner, "restaurant.set_menu", with("name", "Menu", "price", 50, "dishes", List.of(with("course", "MAIN", "dish", "Soup", "dishId", dish))));
        var event = add(owner, "restaurant.event", with("name", "Party", "contactId", r.guest, "kind", "HERE", "date", RestaurantDesk.day(20), "time", "18:00", "people", 10, "menus", List.of(Map.of("menuId", menu)), "extras", List.of(Map.of("text", "Cake", "quantity", 1, "price", 30)),
                "team", List.of(Map.of("memberId", owner.me().get("userId").asString(), "job", "Host"))));
        r.act("restaurant.event", event, "agree").ok();
        var bill = "/api/accounting/running/restaurant.event/" + event;
        owner.post(bill + "/payments", with("amount", 10, "accountId", RestaurantDesk.account(owner), "method", "CASH")).ok();
        owner.post(bill + "/invoice").ok();
        add(owner, "restaurant.prep_item", with("name", "Rolls", "unit", "pieces", "monday", 5, "tuesday", 5, "wednesday", 5, "thursday", 5, "friday", 5, "saturday", 5, "sunday", 5));
        owner.get("/api/restaurant/kitchen").ok();
        add(owner, "restaurant.waste", with("what", "Bread", "quantity", 1, "reason", "OLD", "cost", 3));
        add(owner, "restaurant.safety_check", with("pointId", add(owner, "restaurant.safety_point", with("name", "Fridge", "kind", "TEMPERATURE", "high", 5)), "reading", 3));
        add(owner, "restaurant.tip_share", with("startsOn", RestaurantDesk.day(-7), "endsOn", RestaurantDesk.day(-1), "extra", 90, "parts", List.of(Map.of("person", "Sam", "hours", 10))));
        var walk = owner.post("/api/restaurant/walk-ins", with("people", 2)).ok().body().get("id").asString();
        r.act(RestaurantDesk.RESERVATION, walk, "finish").ok();
        r.book(3, "19:00", 4);
        // An opinion comes from the page a guest gets by email.
        var visit = r.book(4, "19:00", 2);
        IntegrationTest.everything().sql("UPDATE restaurant.reservation SET state = 'DONE', feedback_asked_at = now() WHERE id = ?::uuid").param(visit).update();
        var key = IntegrationTest.everything().sql("SELECT feedback_key::text FROM restaurant.reservation WHERE id = ?::uuid").param(visit).query(String.class).single();
        owner.post("/api/open/restaurant/" + owner.me().get("companyId").asString() + "/feedback/" + key, with("food", 5, "service", 4)).ok();
    }
}
