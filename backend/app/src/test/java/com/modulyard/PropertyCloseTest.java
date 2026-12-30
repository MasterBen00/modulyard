package com.modulyard;

import static com.modulyard.PropertyDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PropertyCloseTest extends IntegrationTest {
    @Test
    void reconcilesACompletedMonthAndFreezesTheReviewedOwnerPayout() {
        var owner = signUp("Building month");
        var p = new PropertyDesk(owner);
        var books = new Books(owner);
        var cash = books.account("1000");
        var from = MONTH.minusMonths(1);
        var date = from.plusDays(14);
        var tenant = p.person("Rent payer");
        var other = Fill.add(owner, BUILDING, with("name", "Other building", "propertyId", p.house));
        var otherUnit = owner.get("/api/records/" + UNIT + "/" + p.b).ok().body().get("record");
        owner.put("/api/records/" + UNIT + "/" + p.b, with("version", otherUnit.get("version").asInt(),
                "values", with("buildingId", other))).ok();
        var extra = owner.get("/api/records/" + UNIT + "/" + p.c).ok().body().get("record");
        owner.put("/api/records/" + UNIT + "/" + p.c, with("version", extra.get("version").asInt(),
                "values", with("buildingId", other))).ok();
        var lease = p.lease(p.a, tenant, "startsOn", from, "endsOn", MONTH.minusDays(1), "deposit", 500);
        var cost = p.cost(p.rule("SIZE"));
        p.act(COST, cost, "approve").ok();
        p.act(COST, cost, "share").ok();
        var invoice = p.post(lease, "invoice").ok().body().get("id").asString();
        var draft = owner.get("/api/records/accounting.invoice/" + invoice).ok().body().get("record");
        owner.put("/api/records/accounting.invoice/" + invoice, with("version", draft.get("version").asInt(),
                "values", with("date", date, "dueOn", date.plusDays(7)))).ok();
        books.act("accounting.invoice", invoice, "post").ok();
        p.post(lease, "payments", "amount", 420, "date", date, "accountId", cash).ok();
        p.post(lease, "deposit/receive", "amount", 300, "date", from.minusDays(1), "accountId", cash).ok();
        p.post(lease, "deposit/receive", "amount", 200, "date", date, "accountId", cash).ok();
        p.post(lease, "deposit/return", "amount", 40, "date", date, "accountId", cash).ok();

        var path = "/api/property/buildings/" + p.block + "/close";
        var preview = owner.get(path + "?month=" + from + "&feePercent=10").ok().body().get("snapshot");
        var rent = preview.get("rent").get(0);
        assertThat(rent.get("invoice").asString()).isEqualTo(invoice);
        assertThat(amount(rent, "billed")).isEqualByComparingTo("1000");
        assertThat(amount(rent, "collected")).isEqualByComparingTo("400");
        assertThat(amount(rent, "unpaid")).isEqualByComparingTo("600");
        var deposit = preview.get("deposits").get(0);
        assertThat(amount(deposit, "opening")).isEqualByComparingTo("300");
        assertThat(amount(deposit, "closing")).isEqualByComparingTo("460");
        assertThat(amount(preview.get("costs").get(0), "split")).isEqualByComparingTo("50");
        assertThat(amount(preview.get("payouts").get(0), "payable")).isEqualByComparingTo("360");
        assertThat(owner.get("/api/property/buildings/" + other + "/close?month=" + from).ok().body()
                .get("snapshot").get("rent")).isEmpty();

        owner.post("/api/roles", Map.of("name", "Payout reviewer", "permissions", Map.of(
                "property.building.view", "ALL", "property.close.view", "ALL", "property.close.approve", "ALL"))).ok();
        var reviewer = addMember(owner, "Payout reviewer");
        addMember(owner, "Staff").get(path).is(403);
        var request = with("month", from, "feePercent", 10);
        var prepared = owner.post(path, request).ok().body();
        var approval = with("month", from, "preparedAt", prepared.get("preparedAt").asString());
        assertThat(owner.post(path, request).ok().body().get("preparedAt")).isEqualTo(prepared.get("preparedAt"));
        owner.post(path + "/approve", approval).is(409);
        reviewer.post(path, request).is(403);
        p.post(lease, "deposit/receive", "amount", 10, "date", date, "accountId", cash).ok();
        reviewer.post(path + "/approve", approval).is(409);
        var updated = owner.post(path, request).ok().body();
        approval.put("preparedAt", updated.get("preparedAt").asString());
        var approved = reviewer.post(path + "/approve", approval).ok().body();
        assertThat(approved.get("approvedBy").asString()).isEqualTo("Payout reviewer person");
        assertThat(amount(approved.get("snapshot").get("deposits").get(0), "closing")).isEqualByComparingTo("470");
        assertThat(reviewer.post(path + "/approve", approval).ok().body()).isEqualTo(approved);
        p.post(lease, "deposit/receive", "amount", 10, "date", date, "accountId", cash).ok();
        assertThat(owner.post(path, request).ok().body().get("snapshot")).isEqualTo(approved.get("snapshot"));
    }
}
