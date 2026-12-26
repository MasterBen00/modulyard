package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PortalBuyingTest extends IntegrationTest {

    @Test
    void aSupplierEntersPricesAndSaysWhatIsOnItsWay() {
        var owner = signUp("Portal buyer");
        String supplier = Fill.add(owner, "contacts.contact", Map.of("name", "Paint maker", "kind", "ORGANISATION", "supplier", true));
        var desk = new PurchasingDesk(owner, supplier);
        var base = "/api/open/portal/" + owner.companyId();
        var email = newEmail();
        Fill.add(owner, "contacts.portal_person", Map.of("active", true, "name", "Sam", "email", email, "contactId", supplier));
        String ask = Fill.add(owner, "purchasing.quote_request", Map.of("lines", List.of(Map.of("description", "Paint", "quantity", 10), Map.of("description", "Brush", "quantity", 2)), "suppliers", List.of(Map.of("contactId", supplier))));
        desk.act("purchasing.quote_request", ask, "send").ok();
        String order = desk.order(Map.of("description", "Ladder", "quantity", 1, "price", 80));

        var guest = new Browser();
        guest.post(base + "/code", Map.of("email", email)).ok();
        var code = everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your code: %' ORDER BY id DESC LIMIT 1").param(email).query(String.class).single().replaceAll("\\D", "");
        guest.post(base + "/enter", Map.of("email", email, "code", code)).ok();
        var parts = guest.get(base).ok().body().get("parts");
        assertThat(parts.findValuesAsString("key")).contains("requests", "purchase_orders");
        var request = parts.get(0).get("items").get(0);
        var act = request.get("acts").get(0);
        String quote = request.get("id").asString();
        guest.post(base + "/act", Map.of("contact", supplier, "part", "requests", "item", quote, "act", "price", "values", Map.of("days", "3"))).is(422);
        guest.post(base + "/act", Map.of("contact", supplier, "part", "requests", "item", quote, "act", "price", "values", Map.of(act.get("asks").get(0).get("key").asString(), "abc"))).is(422);
        guest.post(base + "/act", Map.of("contact", supplier, "part", "requests", "item", quote, "act", "price", "values", Map.of(act.get("asks").get(0).get("key").asString(), "12.5", "days", "3"))).ok();
        var priced = desk.get("purchasing.supplier_quote", quote).get("values");
        assertThat(new BigDecimal(priced.get("net").asString())).isEqualByComparingTo("125");
        assertThat(priced.get("state").asString()).isEqualTo("RECEIVED");

        var arrives = LocalDate.now().plusDays(5).toString();
        guest.post(base + "/act", Map.of("contact", supplier, "part", "purchase_orders", "item", order, "act", "ship", "values", Map.of("date", arrives, "note", "Courier 77"))).ok();
        assertThat(desk.text("purchasing.order", order, "expectedOn")).isEqualTo(arrives);
        guest.post(base + "/act", Map.of("contact", supplier, "part", "purchase_orders", "item", order, "act", "bill", "values", Map.of("number", "B-1"))).is(422);
    }
}
