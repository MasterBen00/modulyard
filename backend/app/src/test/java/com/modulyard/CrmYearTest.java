package com.modulyard;

import static com.modulyard.CrmDesk.DEAL;
import static com.modulyard.CrmDesk.number;
import static com.modulyard.CrmDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Today;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** A sales team for a year: leads become deals, deals move on, are won or lost, and the reports count all of them. */
class CrmYearTest extends IntegrationTest {

    private record Deal(String id, int value) {}

    @Test
    void leadsBecomeDealsAndDealsAreWon() throws Exception {
        var owner = signUp("A year of deals");
        var random = new Random(7);
        var open = new ArrayList<Deal>();
        int[] won = {0, 0}, lost = {0, 0}, leads = {0, 0};
        CrmDesk c;
        try (var ignored = Today.pretend(LocalDate.of(2025, 1, 1))) {
            c = new CrmDesk(owner);
        }
        Mornings.live(owner, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31), 4, day -> {
            if (day.getDayOfMonth() == 1 && day.getMonthValue() > 1) {
                // What was closed in the month that is over.
                var reasons = c.report("reasons", "from=" + day.minusMonths(1) + "&to=" + day.minusDays(1)).get("rows");
                BigDecimal sum = BigDecimal.ZERO;
                int deals = 0;
                for (var row : reasons) if (row.hasNonNull("link")) {
                    sum = sum.add(number(row.get("values").get(4)));
                    deals++;
                }
                assertThat(deals).isEqualTo(won[0] + lost[0]);
                assertThat(sum).isEqualByComparingTo("" + (won[1] + lost[1]));
                won[0] = won[1] = lost[0] = lost[1] = 0;
            }
            var lead = c.lead("name", "Lead of " + day, "email", newEmail());
            leads[0]++;
            if (random.nextInt(100) < 60) {
                var id = c.convert(lead).ok().body().get("dealId").asString();
                int value = (1 + random.nextInt(50)) * 100;
                c.edit(DEAL, id, "value", value, "expectedOn", day.plusDays(random.nextInt(60)).toString(), "nextStep", "Call").ok();
                open.add(new Deal(id, value));
                leads[1]++;
            }
            for (var deal : List.copyOf(open)) {
                int luck = random.nextInt(100);
                if (luck < 15) c.move(deal.id, "Talking").ok();
                else if (luck < 30) {
                    boolean good = luck < 24;
                    c.close(deal.id, good, good ? "Best price" : "Too expensive").ok();
                    var sums = good ? won : lost;
                    sums[0]++;
                    sums[1] += deal.value;
                    open.remove(deal);
                }
            }
            if (open.isEmpty()) return;
            var pipeline = c.report("pipeline", "").get("rows");
            var total = pipeline.get(pipeline.size() - 1).get("values");
            assertThat(number(total.get(1))).isEqualByComparingTo("" + open.size());
            assertThat(number(total.get(2))).isEqualByComparingTo("" + open.stream().mapToInt(Deal::value).sum());
            var forecast = c.report("forecast", "").get("rows");
            assertThat(number(forecast.get(forecast.size() - 1).get("values").get(5))).isEqualByComparingTo(number(total.get(2)));
            assertThat(number(forecast.get(forecast.size() - 1).get("values").get(7))).isEqualByComparingTo(number(total.get(3)));
        });
        assertThat(c.count("SELECT count(*) FROM crm.lead WHERE company_id = ? AND state = 'CONVERTED'", owner.companyId())).isEqualTo(leads[1]);
        assertThat(c.count("SELECT count(*) FROM crm.lead WHERE company_id = ?", owner.companyId())).isEqualTo(leads[0]);
        assertThat(with("open", open.size())).containsEntry("open", c.count("SELECT count(*) FROM crm.deal WHERE company_id = ? AND state = 'OPEN'", owner.companyId()));
    }
}
