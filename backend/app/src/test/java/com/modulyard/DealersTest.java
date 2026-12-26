package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Dealers with their stock and claims. */
class DealersTest extends IntegrationTest {

    private static final String DEALER = "sales.dealer", STOCK = "sales.dealer_stock", CLAIM = "sales.dealer_claim";

    @Test
    void dealersReportStockAndClaimMoneyBack() {
        var owner = signUp("Maker");
        var books = new Books(owner);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc", "decimals", 0));
        var lamp = Fill.add(owner, "catalogue.item", Map.of("kind", "SERVICE", "unitId", unit, "name", "Lamp", "state", "ACTIVE", "salesPrice", 50));
        var today = LocalDate.now();
        var big = Fill.add(owner, DEALER, Map.of("contactId", customer(owner, "Big house"), "level", "DISTRIBUTOR"));
        var small = Fill.add(owner, DEALER, Map.of("contactId", customer(owner, "Corner shop"), "level", "RETAILER", "aboveId", big, "reportEvery", 7, "daysWanted", 30));
        assertThat(owner.post("/api/records/" + DEALER, Map.of("contactId", customer(owner, "Wrong way"), "level", "DISTRIBUTOR", "aboveId", small)).status()).isEqualTo(422);
        var version = owner.get("/api/records/" + DEALER + "/" + big).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/" + DEALER + "/" + big, Map.of("version", version, "values", Map.of("aboveId", small, "level", "RETAILER"))).is(422);

        var first = Fill.add(owner, STOCK, Map.of("dealerId", small, "date", today.minusDays(11).toString(), "lines", List.of(Map.of("itemId", lamp, "quantity", 40))));
        assertThat(books.get(STOCK, first).get("lines").get(0).get("sold").isNull()).isTrue();
        var second = Fill.add(owner, STOCK, Map.of("dealerId", small, "date", today.minusDays(1).toString(), "lines", List.of(Map.of("itemId", lamp, "quantity", 30, "received", 10))));
        assertThat(books.get(STOCK, second).get("lines").get(0).get("sold").asDouble()).isEqualTo(20);
        owner.post("/api/records/" + STOCK, Map.of("dealerId", small, "date", today.minusDays(5).toString(), "lines", List.of(Map.of("itemId", lamp, "quantity", 1)))).is(422);
        // 20 in 10 days, and 30 are left: 15 days, while 30 are wanted.
        var row = owner.get("/api/reports/sales.dealer_stock?dealer=" + small).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.get(4).asDouble()).isEqualTo(2);
        assertThat(row.get(5).asDouble()).isEqualTo(15);
        assertThat(row.get(6).asString()).isEqualTo("Runs low");

        // The price went down: everything they still have gets the difference, but we accept only part.
        var claim = Fill.add(owner, CLAIM, Map.of("dealerId", small, "kind", "PRICE_DROP"));
        books.act(CLAIM, claim, "fill").ok();
        books.act(CLAIM, claim, "accept").is(422);
        var line = books.get(CLAIM, claim).get("lines").get(0);
        assertThat(line.get("quantity").asDouble()).isEqualTo(30);
        version = owner.get("/api/records/" + CLAIM + "/" + claim).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/" + CLAIM + "/" + claim, Map.of("version", version, "values", Map.of("lines", List.of(Map.of("id", line.get("id").asString(), "itemId", lamp, "quantity", 30, "each", 5, "agreed", 20))))).ok();
        books.act(CLAIM, claim, "accept").ok();
        var done = books.get(CLAIM, claim);
        assertThat(done.get("asked").asDouble()).isEqualTo(150);
        assertThat(done.get("agreed").asDouble()).isEqualTo(100);
        var credit = books.get("accounting.invoice", done.get("creditId").asString());
        assertThat(credit.get("kind").asString()).isEqualTo("CREDIT");
        assertThat(credit.get("net").asDouble()).isEqualTo(100);
        assertThat(books.act(CLAIM, claim, "refuse").status()).isEqualTo(409);

        var other = Fill.add(owner, CLAIM, Map.of("dealerId", big, "kind", "OTHER", "lines", List.of(Map.of("description", "Sign", "quantity", 1, "each", 9))));
        books.act(CLAIM, other, "refuse").is(422);
        var rows = owner.get("/api/reports/sales.dealers").ok().body().get("result").get("rows");
        assertThat(rows.get(0).get("values").get(0).asString()).isEqualTo("Big house");
        assertThat(rows.get(1).get("values").get(4).asDouble()).isEqualTo(100);
        owner.daily();
    }

    @Test
    void aDealerDoesItInThePortal() {
        var owner = signUp("Portal maker");
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc", "decimals", 0));
        var lamp = Fill.add(owner, "catalogue.item", Map.of("kind", "SERVICE", "unitId", unit, "name", "Lamp", "state", "ACTIVE"));
        var shop = customer(owner, "Corner shop");
        var dealer = Fill.add(owner, DEALER, Map.of("contactId", shop, "level", "DEALER"));
        Fill.add(owner, STOCK, Map.of("dealerId", dealer, "date", LocalDate.now().minusDays(9).toString(), "lines", List.of(Map.of("itemId", lamp, "quantity", 40))));
        var email = newEmail();
        Fill.add(owner, "contacts.portal_person", Map.of("active", true, "name", "Sam", "email", email, "contactId", shop));
        var base = "/api/open/portal/" + owner.companyId();
        var guest = new Browser();
        guest.post(base + "/code", Map.of("email", email)).ok();
        var code = everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your code: %' ORDER BY id DESC LIMIT 1").param(email).query(String.class).single().replaceAll("\\D", "");
        guest.post(base + "/enter", Map.of("email", email, "code", code)).ok();
        java.util.function.BiFunction<String, Map<String, String>, Answer> act = (key, values) -> guest.post(base + "/act", Map.of("contact", shop, "part", "dealer", "item", dealer, "act", key, "values", values));
        act.apply("stock", Map.of(lamp, "many")).is(422);
        act.apply("stock", Map.of()).is(422);
        act.apply("stock", Map.of(lamp, "31")).ok();
        // Once a day is enough.
        assertThat(act.apply("stock", Map.of(lamp, "30")).status()).isGreaterThanOrEqualTo(400);
        act.apply("claim", Map.of("what", "Two came broken", "amount", "80")).ok();
        assertThat(guest.get(base).ok().body().toString()).contains("Claim DCL-", "We look at it");
        var row = owner.get("/api/reports/sales.dealer_stock?dealer=" + dealer).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.get(3).asDouble()).isEqualTo(31);
        assertThat(row.get(4).asDouble()).isEqualTo(1);
    }

    private static String customer(Browser owner, String name) { return Fill.add(owner, "contacts.contact", Map.of("name", name, "kind", "ORGANISATION", "customer", true)); }
}
