package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A law office for a year: time is written down in steps of six minutes, bills go out each month, and money of the clients is kept apart. */
class LawYearTest extends IntegrationTest {

    private static final class Matter {
        String id;
        int open;
        BigDecimal trust = BigDecimal.ZERO;
    }

    @Test
    void hoursBillsAndMoneyOfClients() {
        var owner = signUp("A year of law");
        try (var y = new BusinessYear(owner).everyDays(3)) {
            y.capital(1000);
            var g = new LawDesk(owner);
            var partner = addMember(owner, "Owner");
            var all = new ArrayList<Matter>();
            for (var name : List.of("Lease", "Merger", "Will")) {
                var m = new Matter();
                m.id = g.open(name, g.client(name + " client", newEmail()));
                all.add(m);
            }
            var bills = new ArrayList<String>();
            y.live(day -> {
                for (var m : all) if (y.chance(50)) {
                    int minutes = y.some(5, 120);
                    g.time(m.id, minutes, LawDesk.key()).ok();
                    // 1200 an hour are 120 for each six minutes begun.
                    m.open += (minutes + 5) / 6 * 120;
                }
                if (y.day(5)) for (var bill : List.copyOf(bills)) if (y.chance(70)) {
                    y.paid(bill, y.open(bill));
                    bills.remove(bill);
                }
                if (y.day(13)) for (var m : all) if (y.chance(30)) {
                    g.trust(m.id, "RECEIPT", "1000");
                    m.trust = m.trust.add(new BigDecimal(1000));
                        y.move("LAW_TRUST_BANK", "LAW_CLIENT_MONEY", 1000);
                    if (y.chance(50)) {
                        var out = g.trust(m.id, "PAYMENT", "300");
                        partner.post(LawDesk.path(m.id) + "/trust/" + out, Map.of("approve", true)).ok();
                        m.trust = m.trust.subtract(new BigDecimal(300));
                            y.move("LAW_CLIENT_MONEY", "LAW_TRUST_BANK", 300);
                    }
                }
            }, day -> {
                for (var m : all) {
                    assertThat(BusinessYear.money(g.details(m.id).get("trustBalance"))).isEqualByComparingTo(m.trust);
                    if (m.open == 0) continue;
                    int less = y.chance(20) ? 60 : 0;
                    var invoice = g.issue(m.id, g.bill(m.id, "-" + less));
                    assertThat(BusinessYear.money(y.books.get("accounting.invoice", invoice).get("total"))).isEqualByComparingTo(new BigDecimal(m.open - less));
                    y.move("1100", "4000", m.open - less);
                    bills.add(invoice);
                    m.open = 0;
                }
            });
        }
    }
}
