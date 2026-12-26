package com.modulyard;

import static com.modulyard.SubscriptionsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** On its own, as an app without the reports module leaves out every test that names its addresses. */
class SubscriptionsReportsTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static JsonNode report(SubscriptionsDesk d, String key, String questions) { return d.owner.get("/api/reports/subscriptions." + key + "?" + questions).ok().body().get("result"); }

    private static List<String> row(JsonNode report, int row) {
        var found = new ArrayList<String>();
        report.get("rows").get(row).get("values").forEach(v -> found.add(v.isNull() ? "" : v.isNumber() || v.asString().matches("-?[\\d.]+") ? new BigDecimal(v.asString()).stripTrailingZeros().toPlainString() : v.asString()));
        return found;
    }

    @Test
    void theMovementsExplainTheWholeChange() {
        var d = new SubscriptionsDesk(signUp("Movements"));
        var small = d.fixed("Small", 100);
        var big = d.fixed("Big", 300);
        String ann = d.customer("Ann", null), bob = d.customer("Bob", null);
        var one = d.start(small, "2026-01-05", "contactId", ann);
        d.start(small, "2026-01-20", "contactId", ann);
        var three = d.start(big, "2026-01-10", "contactId", bob);
        on("2026-02-12", () -> d.change(one, "planId", big).ok());
        on("2026-02-15", () -> d.ask(three, "pause", "now", true).ok());
        on("2026-03-02", () -> d.act(three, "resume").ok());
        on("2026-03-08", () -> d.change(one, "planId", small).ok());

        var report = report(d, "income", "from=2026-01-01&to=2026-03-31");
        assertThat(report.get("problem").isNull()).isTrue();
        // At the start, new, returned, growth, reduction, lost, at the end. Ann's second one is growth, as she is not new.
        assertThat(row(report, 0)).containsExactly("January 2026", "0", "400", "0", "100", "0", "0", "500");
        assertThat(row(report, 1)).containsExactly("February 2026", "500", "0", "0", "200", "0", "-300", "400");
        assertThat(row(report, 2)).containsExactly("March 2026", "400", "0", "300", "0", "-200", "0", "500");
        assertThat(row(report, 3)).containsExactly("Total", "0", "400", "300", "300", "-200", "-300", "500");
        assertThat(everything().sql("SELECT sum(monthly) FROM subscriptions.subscription WHERE company_id = ?").param(d.owner.companyId()).query(BigDecimal.class).single()).isEqualByComparingTo("500");

        // Both started in January. In February only Ann paid, in March both again.
        var groups = report(d, "groups", "from=2026-01-01&to=2026-03-31&what=CUSTOMERS");
        assertThat(row(groups, 0).subList(0, 6)).containsExactly("January 2026", "2", "500", "50", "100", "");
        assertThat(row(report(d, "groups", "from=2026-01-01&to=2026-03-31&what=INCOME"), 0).subList(3, 5)).containsExactly("80", "100");
        assertThat(row(report(d, "plans", ""), 0).subList(0, 2)).containsExactly("Big", "1");
        new Browser().get("/api/reports/subscriptions.income").is(401);
        addMember(d.owner, "Staff").get("/api/reports/subscriptions.income").is(403);
    }

    @Test
    void usageAndWhatNeedsAttention() {
        var d = new SubscriptionsDesk(signUp("Watch"));
        var plan = d.plan("Cloud");
        d.price(plan, "kind", "USAGE", "basePrice", 10, "unit", "GB", "unitPrice", 1);
        var id = d.start(plan, "2026-01-01");
        on("2026-01-03", () -> {
            d.use(id, "a", "GB", 5, "2026-01-02T10:00:00Z").ok();
            d.use(id, "b", "GB", 6, "2026-01-02T10:00:00Z").ok();
        });
        assertThat(row(report(d, "usage", "from=2026-01-01&to=2026-01-31"), 0).subList(2, 5)).containsExactly("GB", "11", "11");
        // Nobody ran the morning since January.
        assertThat(notBilled(d)).contains(d.text(id, "number"));
        d.morning("2026-02-01", worker);
        d.morning(java.time.LocalDate.now().toString(), worker);
        assertThat(notBilled(d)).doesNotContain(d.text(id, "number"));
    }

    private static String notBilled(SubscriptionsDesk d) {
        return d.owner.get("/api/morning").ok().body().valueStream().filter(w -> w.get("key").asString().equals("subscriptions.not_billed")).findFirst().map(w -> w.get("findings").toString()).orElse("");
    }

    @Test
    void whyTheyLeaveAndWhatMayCome() {
        var d = new SubscriptionsDesk(signUp("Forecast"));
        var plan = d.fixed("Small", 100);
        var one = d.start(plan, "2026-01-05");
        var two = d.start(plan, "2026-01-05");
        on("2026-02-12", () -> {
            d.ask(one, "cancel", "now", true, "why", "NONSENSE").is(422);
            d.ask(one, "cancel", "now", true, "why", "PRICE").ok();
        });
        assertThat(row(report(d, "leaving", "from=2026-02-01&to=2026-02-28"), 0).subList(0, 4)).containsExactly("Too expensive", "1", "100", "100");
        on("2026-03-06", () -> {
            // January lost nothing and won 200, February lost half. On average that is a quarter lost and 100 won.
            var report = report(d, "forecast", "");
            assertThat(row(report, 0).subList(1, 4)).containsExactly("100", "100", "100");
            assertThat(row(report, 1).subList(1, 4)).containsExactly("100", "75", "175");
            d.ask(two, "cancel", "now", false, "why", "UNUSED").ok();
            assertThat(row(report(d, "forecast", ""), 1).get(1)).isEqualTo("0");
        });
    }
}
