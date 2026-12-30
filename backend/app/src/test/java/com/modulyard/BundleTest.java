package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Bundles go from step to step, and whoever did a step is paid by the piece. */
class BundleTest extends IntegrationTest {

    @Test
    void bundlesArePaidByThePiece() {
        var owner = signUp("Garments");
        new Books(owner);
        var w = new Workshop(owner);
        String cloth = w.item("Cotton", 2), shirt = w.item("Polo", 9);
        w.receive(Stockroom.line(cloth, 100, "cost", 2));
        var sew = new HashMap<String, Object>(Workshop.step("Sew", w.saw, 0, 5));
        sew.put("pieceRate", 0.5);
        var list = w.list(shirt, List.of(Stockroom.line(cloth, 1)), List.of(sew, Workshop.step("Iron", w.saw, 0, 0)));
        assertThat(owner.get("/api/manufacturing/lists/" + list + "/tasks").ok().body().get(0).get("rate").asDouble()).isEqualTo(0.5);
        var order = w.order(shirt, 50);
        var bundles = "/api/manufacturing/orders/" + order + "/bundles";
        owner.post(bundles, Map.of("size", 0)).is(422);
        assertThat(owner.post(bundles, Map.of("size", 20)).ok().body().get("bundles").asInt()).isEqualTo(3);
        owner.post(bundles, Map.of("size", 20)).is(409);
        owner.delete(bundles).ok();
        owner.post(bundles, Map.of("size", 20)).ok();

        var staff = addMember(owner, "Staff");
        var all = owner.get(bundles).ok().body();
        assertThat(all.get(2).get("quantity").asDouble()).isEqualTo(10);
        var first = staff.get("/api/manufacturing/bundles?code=" + all.get(0).get("code").asString().toLowerCase()).ok().body();
        staff.get("/api/manufacturing/bundles?code=NOTHING").is(404);
        var done = "/api/manufacturing/bundles/" + first.get("id").asString() + "/done";
        var step = first.get("next").asString();
        staff.post(done, Map.of("work", step, "lost", 2)).is(422);
        staff.post(done, Map.of("work", step, "good", 5)).is(422);
        staff.post(done, Map.of("work", step, "person", owner.me().get("userId").asString())).is(403);
        var after = staff.post(done, Map.of("work", step, "lost", 2, "note", "Oil")).ok().body();
        assertThat(after.get("pieces").asDouble()).isEqualTo(18);
        // The same ticket scanned a second time does not pay again.
        staff.post(done, Map.of("work", step)).is(409);
        assertThat(staff.get("/api/manufacturing/bundles/mine").ok().body().get("todayPay").asDouble()).isEqualTo(9);
        assertThat(staff.post(done, Map.of("work", after.get("next").asString())).ok().body().get("next").isNull()).isTrue();
        assertThat(w.stock(shirt).get("level").get("onHand").asDouble()).isEqualTo(18);
        owner.delete(bundles).is(409);

        // The pay is the labour cost, and minutes on the clock do not come on top.
        w.time(order, 1, 60).ok();
        assertThat(w.cost(order).get("labour").asDouble()).isEqualTo(9);
        var rows = owner.get("/api/reports/manufacturing.pieces").ok().body().get("result").get("rows");
        assertThat(rows.size()).isEqualTo(3);
        staff.get("/api/reports/manufacturing.pieces").is(403);
        // Pieces reported without a ticket cannot get into a bundle afterwards.
        var other = w.order(shirt, 10);
        w.report(other, 1, 4, 0).ok();
        assertThat(owner.post("/api/manufacturing/orders/" + other + "/bundles", Map.of("size", 6)).ok().body().get("bundles").asInt()).isEqualTo(1);
    }

    @Test
    void piecePayGetsOnThePayslip() {
        var owner = signUp("Paid garments");
        var p = new PayrollDesk(owner);
        var w = new Workshop(owner);
        String cloth = w.item("Cotton", 2), shirt = w.item("Polo", 9);
        w.receive(Stockroom.line(cloth, 100, "cost", 2));
        var sew = new HashMap<String, Object>(Workshop.step("Sew", w.saw, 0, 0));
        sew.put("pieceRate", 0.5);
        w.list(shirt, List.of(Stockroom.line(cloth, 1)), List.of(sew));
        var order = w.order(shirt, 50);
        var bundles = "/api/manufacturing/orders/" + order + "/bundles";
        owner.post(bundles, Map.of("size", 20)).ok();
        var staff = addMember(owner, "Staff");
        var person = p.hr.person("Sewer", staff);
        p.contract(person, "MONTHLY", "1000", "2025-01-01", null);
        var today = java.time.LocalDate.now();
        var run = p.run(today.withDayOfMonth(1).toString());
        var plain = net(p, run, person);
        sewn(staff, owner.get(bundles).ok().body().get(0).get("code").asString());
        p.workOut(run).ok();
        assertThat(net(p, run, person)).as("not switched on").isEqualByComparingTo(plain);

        p.settings("piecesFrom", today.toString());
        p.workOut(run).ok();
        p.workOut(run).ok();
        assertThat(net(p, run, person)).as("20 pieces, once").isEqualByComparingTo(plain.add(java.math.BigDecimal.TEN));
        // Another bundle on the same day, after the run was worked out: the next run pays only that one.
        p.approve(run);
        sewn(staff, owner.get(bundles).ok().body().get(1).get("code").asString());
        var extra = p.run(today.withDayOfMonth(1).plusMonths(1).toString());
        var amounts = everything().sql("SELECT amount FROM payroll.input WHERE company_id = ? AND pieces ORDER BY id").param(owner.companyId()).query(java.math.BigDecimal.class).list();
        assertThat(amounts).hasSize(2).allSatisfy(a -> assertThat(a).isEqualByComparingTo("10"));
        assertThat(p.warnings(extra, "STOP")).isEmpty();
    }

    private static void sewn(Browser staff, String code) {
        var b = staff.get("/api/manufacturing/bundles?code=" + code).ok().body();
        staff.post("/api/manufacturing/bundles/" + b.get("id").asString() + "/done", Map.of("work", b.get("next").asString())).ok();
    }
    private static java.math.BigDecimal net(PayrollDesk p, String run, String person) { return PayrollDesk.n(p.slip(run, person).get("sums").get("net")); }

    @Test
    void allSizesOnOnePage() {
        var owner = signUp("Sizes");
        var w = new Workshop(owner);
        owner.get("/api/manufacturing/grid/" + w.item("Plain", 1)).is(409);
        var options = List.of(Map.of("name", "Colour", "choices", List.of("Red, dark", "Red")), Map.of("name", "Size", "choices", List.of("S", "M")));
        var shirt = w.add("catalogue.item", Map.of("name", "Tee", "kind", "GOODS", "unitId", w.unit, "state", "ACTIVE", "options", options));
        owner.post("/api/catalogue/items/" + shirt + "/variants").ok();
        var grid = owner.get("/api/manufacturing/grid/" + shirt).ok().body();
        assertThat(grid.get("variants").size()).isEqualTo(4);
        var names = new java.util.HashSet<String>();
        for (var v : grid.get("variants")) names.add(v.get("choices").get(0).asString() + "/" + v.get("choices").get(1).asString());
        assertThat(names).containsExactlyInAnyOrder("Red, dark/S", "Red, dark/M", "Red/S", "Red/M");
        var one = grid.get("variants").get(0).get("id").asString();
        w.receive(Stockroom.line(one, 5, "cost", 1));
        w.run(Stockroom.DELIVERY, Map.of("contactId", w.contact, "warehouseId", w.main, "lines", List.of(Stockroom.line(one, 3))), "deliver");
        assertThat(owner.get("/api/manufacturing/grid/" + shirt).ok().body().get("variants").get(0).get("sold").asDouble()).isEqualTo(3);
    }
}
