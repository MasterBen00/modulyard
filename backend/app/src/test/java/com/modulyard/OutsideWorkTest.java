package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Another company does one step. Materials go along, pieces come back, and its price is a part of what they cost. */
class OutsideWorkTest extends IntegrationTest {

    @Test
    void aStepDoneByAnotherCompany() {
        var owner = signUp("Outside work");
        new Books(owner);
        var w = new Workshop(owner);
        String wood = w.item("Board", 5), paint = w.item("Paint", 2), shelf = w.item("Shelf", 20);
        w.receive(Stockroom.line(wood, 20, "cost", 5));
        w.receive(Stockroom.line(paint, 20, "cost", 2));
        var painter = w.add("contacts.contact", Map.of("name", "Paint shop", "kind", "ORGANISATION", "supplier", true));
        w.draft(shelf, List.of(Stockroom.line(wood, 1)), List.of(Map.of("name", "Paint", "price", 3))).is(422);
        var list = w.list(shelf, List.of(Stockroom.line(wood, 1, "step", 1), Stockroom.line(paint, 1, "step", 2)), List.of(Workshop.step("Saw", w.saw, 0, 0), Map.of("name", "Paint", "supplierId", painter, "price", 3)));
        assertThat(owner.get("/api/manufacturing/lists/" + list + "/cost?quantity=10").ok().body().get("total").asDouble()).isEqualTo(100);

        var order = w.order(shelf, 10);
        var url = "/api/manufacturing/orders/" + order;
        var steps = owner.get(url).ok().body().get("steps");
        String saw = steps.get(0).get("id").asString(), outside = steps.get(1).get("id").asString();
        owner.post("/api/manufacturing/work/" + outside + "/start").is(409);
        owner.post("/api/manufacturing/work/" + outside + "/send", Map.of()).is(409);
        owner.post("/api/manufacturing/work/" + saw + "/report", Map.of("good", 10)).ok();
        owner.post("/api/manufacturing/work/" + outside + "/report", Map.of("good", 10)).is(409);
        owner.post("/api/manufacturing/work/" + outside + "/send", Map.of("quantity", 11)).is(422);
        var first = owner.post("/api/manufacturing/work/" + outside + "/send", Map.of("quantity", 6)).ok().body().get("id").asString();
        var second = owner.post("/api/manufacturing/work/" + outside + "/send", Map.of()).ok().body().get("id").asString();
        assertThat(w.get("manufacturing.outside", second).get("values").get("quantity").asDouble()).isEqualTo(4);
        assertThat(w.get("manufacturing.outside", first).get("values").get("materials").asString()).startsWith("Paint: 6");
        owner.post("/api/manufacturing/work/" + outside + "/send", Map.of()).is(409);
        w.act(Workshop.ORDER, order, "finish").is(409);

        var there = "/api/manufacturing/outside/";
        assertThat(owner.get(there + first).ok().body().get("open").asDouble()).isEqualTo(6);
        owner.post(there + first + "/back", Map.of("good", 7)).is(422);
        owner.post(there + first + "/back", Map.of("good", 2)).ok();
        owner.post(there + first + "/back", Map.of("good", 4)).ok();
        owner.post(there + first + "/back", Map.of("good", 1)).is(409);
        owner.post(there + second + "/back", Map.of("good", 3, "lost", 1, "note", "Fell off the van")).ok();
        assertThat(w.get("manufacturing.outside", first).get("values").get("state").asString()).isEqualTo("BACK");

        var cost = owner.get(url + "/cost").ok().body();
        assertThat(cost.get("outside").asDouble()).isEqualTo(27);
        w.act(Workshop.ORDER, order, "finish").ok();
        cost = owner.get(url + "/cost").ok().body();
        assertThat(cost.get("unfinished").asDouble()).isZero();
        // Nine good ones took 70 of materials and 27 of painting, and the lost one takes its tenth.
        assertThat(cost.get("finished").asDouble() + cost.get("scrap").asDouble()).isEqualTo(97);

        var bill = owner.post(there + first + "/bill").ok().body().get("id").asString();
        owner.post(there + first + "/bill").is(409);
        assertThat(owner.get(there + first).ok().body().get("bills").size()).isEqualTo(1);
        assertThat(w.get("accounting.bill", bill).get("values").get("total").asDouble()).isEqualTo(18);
        assertThat(owner.get("/api/reports/manufacturing.outside").ok().body().get("result").get("rows").size()).isEqualTo(1);

    }
}
