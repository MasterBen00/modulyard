package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PortalSalesTest extends IntegrationTest {

    /** Reads the code from the email that waits to be sent. */
    static String code(String email) {
        return everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your code: %' ORDER BY id DESC LIMIT 1").param(email).query(String.class).single().replaceAll("\\D", "");
    }

    Browser enter(Browser owner, String email) {
        var guest = new Browser();
        var base = "/api/open/portal/" + owner.companyId();
        guest.post(base + "/code", Map.of("email", email)).ok();
        guest.post(base + "/enter", Map.of("email", email, "code", code(email))).ok();
        return guest;
    }

    @Test
    void aCustomerSignsInSeesOnlyTheirPapersAndOrdersAgain() {
        var owner = signUp("Portal shop");
        var desk = new SalesDesk(owner);
        var base = "/api/open/portal/" + owner.companyId();
        var email = newEmail();
        String order = desk.order(Map.of(), SalesDesk.work("Garden bench", 120));
        String quote = desk.draft("sales.quote", Map.of(), List.of(SalesDesk.work("Garden table", 300)));
        String person = Fill.add(owner, "contacts.portal_person", Map.of("active", true, "name", "Pia", "email", email.toUpperCase(), "contactId", desk.customer));
        owner.post("/api/records/contacts.portal_person", Map.of("name", "Pia", "email", email, "contactId", desk.customer)).is(422);

        // Nobody finds out who has access, and a wrong code opens nothing.
        var guest = new Browser();
        guest.post(base + "/code", Map.of("email", "nobody@example.test")).ok();
        guest.post(base + "/enter", Map.of("email", "nobody@example.test", "code", "123456")).is(422);
        assertThat(guest.get(base).ok().body().get("name").isNull()).isTrue();
        guest.post(base + "/open", Map.of("contact", desk.customer, "part", "orders", "item", order)).is(404);

        guest = enter(owner, email);
        // A code works once.
        new Browser().post(base + "/enter", Map.of("email", email, "code", code(email))).is(422);
        var view = guest.get(base).ok().body();
        assertThat(view.get("name").asString()).isEqualTo("Pia");
        // The draft quote is not theirs to see yet.
        assertThat(view.get("parts").findValuesAsString("key")).contains("orders").doesNotContain("quotes");
        desk.act("sales.quote", quote, "finish").ok();
        assertThat(guest.get(base).ok().body().get("parts").get(0).get("items").get(0).get("waiting").asBoolean()).isTrue();
        String url = guest.post(base + "/open", Map.of("contact", desk.customer, "part", "quotes", "item", quote)).ok().body().get("url").asString();
        var page = new Browser().get("/api/open/" + url.substring(url.lastIndexOf('/') + 1)).ok().body();
        assertThat(page.get("answers").findValuesAsString("key")).contains("accept");

        guest.post(base + "/act", Map.of("contact", desk.customer, "part", "orders", "item", order, "act", "again", "values", Map.of("note", "In green please"))).ok();
        assertThat(desk.find("sales.quote", "state", "DRAFT")).hasSize(1);
        guest.post(base + "/act", Map.of("contact", desk.customer, "part", "orders", "item", order, "act", "return")).is(409);
        // Another customer's papers stay closed.
        String other = Fill.add(owner, "contacts.contact", Map.of("name", "Other", "kind", "PERSON", "customer", true));
        guest.post(base + "/open", Map.of("contact", other, "part", "orders", "item", order)).is(404);

        // Access that is taken away ends at once.
        int version = owner.get("/api/records/contacts.portal_person/" + person).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/contacts.portal_person/" + person, Map.of("version", version, "values", Map.of("active", false))).ok();
        assertThat(guest.get(base).ok().body().get("name").isNull()).isTrue();
    }
}
