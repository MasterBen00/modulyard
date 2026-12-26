package com.modulyard;

import static com.modulyard.WebsiteDesk.block;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.json.JsonMapper;

/** A page of the website that shows what other parts of the app sell. */
class SiteOffersTest extends IntegrationTest {

    @LocalServerPort int port;
    @Autowired JsonMapper json;

    private static Map<String, Object> offers(String look, String title) {
        var b = new HashMap<>(block("OFFERS", title, null));
        b.put("look", look);
        return b;
    }

    @Test
    void plansServicesAndThingsToRentAreOnThePage() {
        var d = new WebsiteDesk(signUp("All kinds"), port, json);
        var owner = d.owner;
        var plans = new SubscriptionsDesk(owner);
        plans.fixed("Tool club", 25);
        var bookings = new BookingsDesk(owner);
        bookings.service("name", "Repair hour");
        var rate = Fill.add(owner, "rental.rate", Map.of("name", "Small things", "prices", List.of(Map.of("per", "DAY", "price", 12), Map.of("per", "WEEK", "price", 50))));
        Fill.add(owner, "rental.item", new HashMap<>(Map.of("name", "Hedge trimmer", "kind", "UNIT", "rateId", rate, "online", true)));
        var page = d.page("What we do", "what-we-do", Map.of(), offers("PLANS", "Clubs"), offers("BOOKINGS", "Visits"), offers("RENTALS", "To rent"));
        var body = Map.of("title", "x", "blocks", List.of(offers("PLANS", "Clubs"), offers("BOOKINGS", "Visits"), offers("RENTALS", "To rent")));
        java.util.function.Supplier<String> html = () -> owner.post(WebsiteDesk.API + "/pages/" + page + "/preview", body).ok().body().get("html").asString();
        assertThat(html.get()).doesNotContain("Tool club", "Hedge trimmer", "Clubs");

        plans.settings("signUp", true).ok();
        bookings.page();
        owner.put("/api/rental/settings", Map.of("early", "RECALCULATE", "quoteDays", 7, "opens", "09:00", "online", true)).ok();
        assertThat(html.get()).contains("Tool club", "each month", "/open/subscribe/" + owner.companyId() + "?plan=", "Repair hour", "/open/bookings/page/", "Hedge trimmer", "12.00 a day", "/rent/" + owner.companyId());
    }
}
