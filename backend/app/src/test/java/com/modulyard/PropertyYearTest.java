package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A house with three homes for a year: rent every month, somebody who pays late, and somebody who moves out. */
class PropertyYearTest extends IntegrationTest {

    @Test
    void aHouseIsLetForAYear() {
        var owner = signUp("A year as a landlord");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var p = new PropertyDesk(owner);
            var bank = y.books.account("1020");
            var ids = new String[3];
            var who = new String[] {p.person("Ann"), p.person("Ben"), p.person("Cem")};
            var homes = new String[] {p.a, p.b, p.c};
            var debts = new int[3];
            var rent = new int[] {1000, 1200, 800};
            for (int i = 0; i < 3; i++) {
                ids[i] = p.lease(homes[i], who[i], "startsOn", y.first, "rent", rent[i], "deposit", 2 * rent[i]);
                p.post(ids[i], "deposit/receive", "amount", 2 * rent[i], "accountId", bank).ok();
                y.move("1020", "PROPERTY_DEPOSITS", 2 * rent[i]);
            }
            y.live(day -> {
                if (y.day(1)) {
                    for (int i = 0; i < 3; i++) if (ids[i] != null) {
                        assertThat(owner.post("/api/property/bills", Map.of("post", true, "picks", List.of(PropertyDesk.with("contact", who[i], "lease", ids[i], "unit", homes[i])))).ok().body().get("count").asInt()).isEqualTo(1);
                        y.move("1100", "4000", rent[i]);
                        debts[i] += rent[i];
                        assertThat(BusinessYear.money(p.money(ids[i]).get("owed"))).isEqualByComparingTo(new BigDecimal(debts[i]));
                    }
                }
                for (int i = 0; i < 3; i++) if (ids[i] != null && debts[i] > 0 && y.chance(25)) {
                    // All of it, or only a part.
                    int much = y.chance(70) ? debts[i] : debts[i] / 2;
                    p.post(ids[i], "payments", "amount", much, "accountId", bank).ok();
                    y.move("1020", "1100", much);
                    debts[i] -= much;
                }
            }, day -> {
                if (day.getMonthValue() != 9) return;
                // Cem leaves, and a part of the deposit stays for what is not paid.
                p.post(ids[2], "end", "last", day, "reason", "Moves away").ok();
                int kept = Math.min(debts[2], 1600);
                if (kept > 0) {
                    p.post(ids[2], "deposit/keep", "amount", kept, "reason", "Rent that was not paid").ok();
                    y.move("PROPERTY_DEPOSITS", "1100", kept);
                }
                p.post(ids[2], "deposit/return", "amount", 1600 - kept, "accountId", bank).ok();
                y.move("PROPERTY_DEPOSITS", "1020", 1600 - kept);
                ids[2] = null;
            });
        }
    }
}
