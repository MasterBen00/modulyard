package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.RentalDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RentalRecoveryTest extends IntegrationTest {
    @Test
    void aReopenedQuoteUsesTheLatestConfirmedMoveForTheUnit() {
        var owner = signUp("Recovery follow-up");
        var r = new RentalDesk(owner);
        var depot = Fill.add(owner, "organisation.branch", Map.of("name", "Depot"));
        var pickup = Fill.add(owner, "organisation.branch", Map.of("name", "First pickup"));
        var second = Fill.add(owner, "organisation.branch", Map.of("name", "Second pickup"));
        var item = Fill.add(owner, ITEM, with("name", "Studio camera", "rateId", r.rate));
        var unit = Fill.add(owner, UNIT, with("name", "Studio kit 1", "itemId", item, "branchId", depot));
        var id = r.quote(1, 2, List.of(line(item, 1)), "branchId", pickup);
        var path = "/api/rental/contracts/" + id + "/recovery";
        var first = owner.get(path).ok().body();
        owner.post(path, with("kind", "TRANSFER", "unit", unit, "version", first.get("version").asInt())).ok();
        r.act(BLOCK, owner.get(path + "/moves").ok().body().get(0).get("id").asString(), "arrive").ok();
        r.act(CONTRACT, id, "again").ok();
        var reopened = owner.get("/api/records/" + CONTRACT + "/" + id).ok().body().get("record");
        owner.put("/api/records/" + CONTRACT + "/" + id, with("version", reopened.get("version").asInt(),
                "values", with("branchId", second))).ok();
        var rerouted = owner.get(path).ok().body();
        owner.post(path, with("kind", "TRANSFER", "unit", unit, "version", rerouted.get("version").asInt())).ok();
        r.out(id).is(409);
        var moves = owner.get(path + "/moves").ok().body();
        assertThat(moves).hasSize(2);
        r.act(BLOCK, moves.get(1).get("id").asString(), "arrive").ok();
        r.out(id).ok();
    }

    @Test
    void comparesAndReservesAnAvailableUnitAsOneTransaction() {
        var owner = signUp("Shortage recovery");
        var r = new RentalDesk(owner);
        var pickup = Fill.add(owner, "organisation.branch", Map.of("name", "Pickup"));
        var remote = Fill.add(owner, "organisation.branch", Map.of("name", "Remote"));
        var rate = Fill.add(owner, RATE, Map.of("name", "Backup rate", "prices", List.of(Map.of("per", "DAY", "price", 80))));
        var item = Fill.add(owner, ITEM, with("name", "Studio camera", "rateId", r.rate, "recoveryGroup", "Studio bodies"));
        var alternate = Fill.add(owner, ITEM, with("name", "Backup camera", "rateId", rate, "recoveryGroup", "studio bodies", "deposit", 90));
        var transfer = Fill.add(owner, UNIT, with("name", "Remote camera", "itemId", item, "branchId", remote));
        var substitute = Fill.add(owner, UNIT, with("name", "Backup unit", "itemId", alternate, "branchId", pickup));
        var inRepair = Fill.add(owner, UNIT, with("name", "On repair", "itemId", item, "branchId", remote, "state", "REPAIR"));
        Fill.add(owner, "rental.route", with("fromId", remote, "toId", pickup, "price", 99, "transferCost", 25));
        var supplier = Fill.add(owner, "contacts.contact", with("name", "Equipment provider", "kind", "ORGANISATION", "supplier", true));
        var hired = Fill.add(owner, "rental.hired_in", with("supplierId", supplier, "itemId", item, "quantity", 2,
                "startsOn", day(1), "endsOn", day(3), "cost", 120));
        r.act("rental.hired_in", hired, "agree").ok();
        var id = r.quote(1, 2, List.of(line(item, 1)), "branchId", pickup);
        var path = "/api/rental/contracts/" + id + "/recovery";
        var comparison = owner.get(path).ok().body();
        var options = comparison.get("options");
        var move = option(options, "TRANSFER");
        assertThat(move.get("unit").asString()).isEqualTo(transfer);
        assertThat(move.get("unit").asString()).isNotEqualTo(inRepair);
        assertThat(amount(move, "directCost")).isEqualByComparingTo("25");
        assertThat(amount(move, "rent").subtract(amount(move, "afterDirectCost"))).isEqualByComparingTo("25");
        assertThat(option(options, "SUBSTITUTE").get("unit").asString()).isEqualTo(substitute);
        assertThat(option(options, "SUPPLIER").get("supplierHire").asString()).isEqualTo(hired);
        assertThat(amount(option(options, "SUPPLIER"), "directCost")).isEqualByComparingTo("60");
        var staff = addMember(owner, "Staff");
        staff.get(path).is(403);
        staff.post(path, with("kind", "TRANSFER", "unit", transfer, "version", comparison.get("version").asInt())).is(403);

        var choice = with("kind", "TRANSFER", "unit", transfer, "version", comparison.get("version").asInt());
        owner.post(path, choice).ok();
        owner.post(path, choice).is(409);
        assertThat(r.state(id)).isEqualTo("RESERVED");
        assertThat(r.view(id).get("lines").get(0).get("unit").asString()).isEqualTo(transfer);
        var moves = owner.get(path + "/moves").ok().body();
        assertThat(moves).hasSize(1);
        assertThat(moves.get(0).get("arrived").asBoolean()).isFalse();
        r.out(id).is(409);
        var duplicate = r.quote(1, 2, List.of(with("itemId", item, "quantity", 1, "unitId", transfer)), "branchId", pickup);
        r.act(CONTRACT, duplicate, "reserve").is(409);

        var block = moves.get(0).get("id").asString();
        r.act(BLOCK, block, "end").is(409);
        r.act(BLOCK, block, "arrive").ok();
        assertThat(owner.get(path + "/moves").ok().body().get(0).get("arrived").asBoolean()).isTrue();
        assertThat(r.values(UNIT, transfer).get("branchId").asString()).isEqualTo(pickup);
        r.out(id).ok();
        r.back(id, r.pieces(id)).ok();

        var otherQuote = r.quote(2, 3, List.of(line(item, 1)), "branchId", pickup);
        var revise = "/api/rental/contracts/" + otherQuote + "/recovery";
        var choices = owner.get(revise).ok().body();
        owner.post(revise, with("kind", "SUBSTITUTE", "unit", substitute, "version", choices.get("version").asInt())).ok();
        assertThat(r.state(otherQuote)).isEqualTo("QUOTE");
        assertThat(amount(r.values(CONTRACT, otherQuote), "deposit")).isEqualByComparingTo("90");
        assertThat(r.view(otherQuote).get("lines").get(0).get("unit").asString()).isEqualTo(substitute);
        r.act(CONTRACT, otherQuote, "reserve").ok();
    }

    private static JsonNode option(JsonNode options, String kind) {
        for (var option : options) if (option.get("kind").asString().equals(kind)) return option;
        throw new AssertionError("Missing " + kind + " in " + options);
    }

    private static BigDecimal amount(JsonNode node, String field) {
        return new BigDecimal(node.get(field).asString());
    }
}
