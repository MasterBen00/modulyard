package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** An office works for its clients by the hour and for a fixed price. Hours are sent, approved, sometimes corrected, and billed when the month ends. */
class ProjectsYearTest extends IntegrationTest {

    private static final class Work {
        String id;
        BigDecimal open = BigDecimal.ZERO, billed = BigDecimal.ZERO;
    }

    @Test
    void anOfficeBillsItsHours() {
        var owner = signUp("A year of projects");
        try (var y = new BusinessYear(owner).everyDays(2)) {
            y.capital(1000);
            var p = new ProjectsDesk(owner);
            owner.put("/api/projects/settings", Map.of("weekHours", 40, "approveOwn", false, "rate", 90, "costRate", 40)).ok();
            var all = new ArrayList<Work>();
            for (var name : List.of("House", "Bridge", "Garden")) {
                var w = new Work();
                w.id = p.project(name, Map.of("startsOn", y.first));
                all.add(w);
            }
            var fixed = p.project("Website", Map.of("startsOn", y.first, "billing", "FIXED", "price", 12000));
            var bills = new ArrayList<String>();
            y.live(day -> {
                for (var w : all) if (y.weekday() && y.chance(50)) {
                    var hours = new BigDecimal(y.some(1, 32)).divide(new BigDecimal(4));
                    var time = Fill.add(owner, ProjectsDesk.TIME, Map.of("projectId", w.id, "date", day, "hours", hours));
                    p.act(ProjectsDesk.TIME, time, "send").ok();
                    p.act(ProjectsDesk.TIME, time, "approve").ok();
                    if (y.chance(15)) {
                        var right = hours.add(BigDecimal.ONE);
                        var correction = owner.post("/api/projects/time/" + time + "/correct", Map.of("hours", right, "note", "Forgot an hour")).ok().body().get("id").asString();
                        // It counts only when it is approved as well.
                        assertThat(BusinessYear.money(p.ready(w.id).get("amount"))).isEqualByComparingTo(w.open.add(hours.multiply(new BigDecimal(90))));
                        p.act(ProjectsDesk.TIME, correction, "approve").ok();
                        hours = right;
                    }
                    w.open = w.open.add(hours.multiply(new BigDecimal(90)));
                }
                if (y.day(5)) for (var bill : List.copyOf(bills)) if (y.chance(70)) {
                    y.paid(bill, y.open(bill));
                    bills.remove(bill);
                }
            }, day -> {
                for (var w : all) {
                    assertThat(BusinessYear.money(p.ready(w.id).get("amount"))).isEqualByComparingTo(w.open);
                    if (w.open.signum() == 0) continue;
                    var bill = p.billed(w.id);
                    y.invoice(bill, w.open);
                    y.move("1100", "4000", w.open);
                    w.billed = w.billed.add(w.open);
                    w.open = BigDecimal.ZERO;
                    bills.add(bill);
                    if (y.chance(15)) {
                        // The client says it is too much, and gets a tenth back.
                        p.act(ProjectsDesk.INVOICE, bill, "credit").ok();
                        var note = p.find(owner, ProjectsDesk.INVOICE, "state", "DRAFT").get(0).get("id").asString();
                        var line = p.get(ProjectsDesk.INVOICE, note).get("lines").get(0);
                        var back = BusinessYear.money(y.open(bill).movePointLeft(1));
                        p.change(ProjectsDesk.INVOICE, note, Map.of("lines", List.of(Map.of("id", line.get("id").asString(), "description", "A tenth back", "quantity", 1, "price", back, "costCentreId", line.get("costCentreId").asString())))).ok();
                        y.invoice(note, back);
                        y.move("4000", "1100", back);
                        w.billed = w.billed.subtract(back);
                    }
                    assertThat(BusinessYear.money(p.money(w.id).get("income"))).isEqualByComparingTo(w.billed);
                }
                if (day.getMonthValue() % 3 == 0) {
                    var bill = owner.post("/api/projects/" + fixed + "/bill", Map.of("amount", 3000)).ok().body().get("id").asString();
                    y.invoice(bill, 3000);
                    y.move("1100", "4000", 3000);
                    bills.add(bill);
                }
            });
            owner.post("/api/projects/" + fixed + "/bill", Map.of("amount", 1)).is(409);
        }
    }
}
