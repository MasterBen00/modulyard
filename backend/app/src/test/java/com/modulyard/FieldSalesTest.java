package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A seller on the road: the right shops on the right day, and every order once. */
class FieldSalesTest extends IntegrationTest {

    private static final String PHONE = "/api/sales/phone", ORDER = "sales.order";

    @Test
    void aRoundBringsOrdersOnce() {
        var d = new SalesDesk(signUp("Rounds"));
        var goes = addMember(d.owner, "Staff");
        var me = goes.me().get("userId").asString();
        var unit = Fill.add(d.owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc", "decimals", 0));
        var tea = Fill.add(d.owner, "catalogue.item", Map.of("kind", "SERVICE", "unitId", unit, "name", "Tea", "state", "ACTIVE", "salesPrice", 12));
        var shop = Fill.add(d.owner, "contacts.contact", Map.of("name", "Corner shop", "kind", "ORGANISATION", "customer", true, "addresses", List.of(Map.of("purpose", "DELIVERY", "line1", "Lake Road 4", "city", "Dhaka"))));
        var today = LocalDate.parse(goes.get(PHONE).ok().body().get("today").asString());
        var round = new HashMap<String, Object>(Map.of("name", "North", "memberId", me, "weekday", today.getDayOfWeek().toString(), "startsOn", today.toString(), "stops", List.of(Map.of("contactId", shop, "note", "Ask for the cook"))));
        var north = Fill.add(d.owner, "sales.round", round);
        // Every second week, and this week is not one of them.
        round.putAll(Map.of("name", "Other week", "everyWeeks", 2, "startsOn", today.minusWeeks(1).toString()));
        Fill.add(d.owner, "sales.round", round);

        var phone = goes.get(PHONE).ok().body();
        assertThat(phone.get("days")).hasSize(7);
        assertThat(phone.get("days").get(0).get("stops")).hasSize(1);
        assertThat(phone.get("customers").get(0).get("address").asString()).isEqualTo("Lake Road 4, Dhaka");
        assertThat(phone.get("customers").get(0).get("usual")).isEmpty();

        var made = new HashMap<String, Object>(Map.of("key", UUID.randomUUID().toString(), "contactId", shop, "roundId", north, "at", OffsetDateTime.now().toString(), "result", "ORDER", "note", "Before noon", "lines", List.of(Map.of("itemId", tea, "quantity", 5))));
        goes.post(PHONE, made).ok();
        goes.post(PHONE, made).ok();
        var orders = d.owner.post("/api/records/" + ORDER + "/find", Map.of()).ok().body().get("rows");
        assertThat(orders).hasSize(1);
        assertThat(orders.get(0).get("values").get("state").asString()).isEqualTo("DRAFT");
        assertThat(orders.get(0).get("values").get("ownerId").asString()).isEqualTo(me);
        assertThat(Books.number(orders.get(0).get("values").get("total"))).as("the price comes from the price rules").isEqualByComparingTo("60");

        phone = goes.get(PHONE).ok().body();
        assertThat(phone.get("done").get(0).get("order").isNull()).as("a draft has no number yet").isTrue();
        assertThat(Books.number(phone.get("customers").get(0).get("usual").get(0).get("price"))).isEqualByComparingTo("12");
        made.putAll(Map.of("key", UUID.randomUUID().toString(), "lines", List.of()));
        goes.post(PHONE, made).is(422);
        made.put("result", "CLOSED");
        goes.post(PHONE, made).ok();
        d.owner.post(PHONE, made).is(409);

        var row = d.owner.get("/api/reports/sales.rounds?from=" + today.minusDays(3) + "&to=" + today).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.valueStream().skip(1).map(v -> v.isNull() ? "" : Books.number(v).stripTrailingZeros().toPlainString())).containsExactly("1", "2", "2", "1", "50", "60");
        assertThat(d.owner.get(PHONE).ok().body().get("customers")).isEmpty();
    }
}
