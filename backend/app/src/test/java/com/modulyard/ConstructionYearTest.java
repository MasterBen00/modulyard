package com.modulyard;

import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A builder puts up four walls in a year: day sheets, a measurement at the end of each month, bills that hold back a part, and the rest when a wall is done. */
class ConstructionYearTest extends IntegrationTest {

    @Test
    void wallsAreMeasuredAndBilled() {
        var owner = signUp("A year of walls");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var b = new BuildDesk(owner);
            var held = Fill.add(owner, "accounting.account", with("code", "1290", "name", "Held back by clients", "kind", "CURRENT_ASSET"));
            owner.put("/api/projects/held-accounts", with("clientHeldAccountId", held)).ok();
            var project = new String[1];
            var bills = new ArrayList<String>();
            var done = new int[1];
            var kept = new BigDecimal[] {BigDecimal.ZERO};
            y.live(day -> {
                if (y.day(1) && day.getMonthValue() % 3 == 1) {
                    project[0] = b.won("MEASURED");
                    kept[0] = BigDecimal.ZERO;
                }
                if (y.chance(50)) {
                    int metres = y.some(1, 6);
                    b.act(BuildDesk.SHEET, b.sheet(project[0], 0, "done", List.of(with("workItemId", b.item(project[0], "1.1"), "quantity", metres))), "approve").ok();
                    done[0] += metres;
                }
                if (y.day(5)) for (var bill : List.copyOf(bills)) if (y.chance(70)) {
                    y.paid(bill, y.open(bill));
                    bills.remove(bill);
                }
            }, day -> {
                if (done[0] > 0) {
                    b.act("projects.measurement", owner.post("/api/construction/projects/" + project[0] + "/measure").ok().body().get("id").asString(), "approve").ok();
                    // 63.60 for each square metre, and a twentieth of it waits until the wall is done.
                    var all = new BigDecimal("63.60").multiply(new BigDecimal(done[0]));
                    var later = all.multiply(new BigDecimal("0.05")).setScale(2, java.math.RoundingMode.HALF_UP);
                    var bill = owner.post("/api/projects/" + project[0] + "/bill-measured").ok().body().get("id").asString();
                    y.invoice(bill, all.subtract(later));
                    y.move("1100", "4000", all);
                    y.move("1290", "1100", later);
                    kept[0] = kept[0].add(later);
                    bills.add(bill);
                    done[0] = 0;
                }
                if (day.getMonthValue() % 3 == 0 && kept[0].signum() > 0) {
                    assertThat(BusinessYear.money(owner.get("/api/projects/" + project[0] + "/work").ok().body().get("held").get("held"))).isEqualByComparingTo(kept[0]);
                    var bill = owner.post("/api/projects/" + project[0] + "/release-held", with()).ok().body().get("id").asString();
                    y.invoice(bill, kept[0]);
                    y.move("1100", "1290", kept[0]);
                    bills.add(bill);
                }
            });
        }
    }
}
