package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** One report of several companies of the same person. */
class AccountingTogetherTest extends IntegrationTest {

    private static JsonNode row(JsonNode result, String name) {
        for (var r : result.get("rows")) if (r.get("values").toString().contains(name)) return r.get("values");
        throw new AssertionError(name + " is not in " + result);
    }

    private static void sell(Browser owner, int amount) {
        var books = new Books(owner);
        books.post("accounting.entry", Map.of("date", java.time.LocalDate.now().minusDays(1).toString(), "lines", java.util.List.of(
                Map.of("accountId", books.account("1010"), "debit", amount), Map.of("accountId", books.account("4000"), "credit", amount))));
    }

    @Test
    void companiesStandSideBySideInOneCurrency() {
        var owner = signUp("Owner");
        var first = owner.companyId();
        sell(owner, 100);
        owner.post("/api/companies", Map.of("companyName", "Two Ltd", "countryCode", "GB", "currencyCode", "GBP")).ok();
        var second = owner.companyId();
        assertThat(second).isNotEqualTo(first);
        sell(owner, 10);

        var both = "/api/reports/accounting.trial_balance?companies=" + second + "," + first;
        assertThat(owner.get(both).is(422).body().get("fields").get("rates").asString()).contains("in GBP");
        var made = owner.get(both + "&rates=" + first + ":0.5").ok().body().get("result");
        var columns = made.get("columns");
        assertThat(columns.get(columns.size() - 1).get("title").asString()).isEqualTo("Together");
        assertThat(columns.get(columns.size() - 3).get("title").asString()).isEqualTo("Two Ltd");
        var sales = row(made, "4000");
        assertThat(sales.get(sales.size() - 3).asDouble()).isEqualTo(10);
        assertThat(sales.get(sales.size() - 2).asDouble()).isEqualTo(50);
        assertThat(sales.get(sales.size() - 1).asDouble()).isEqualTo(60);
        assertThat(owner.get(both + "&column=Nothing&rates=" + first + ":0.5").status()).isEqualTo(422);

        // Nobody sees a company they are not in.
        var stranger = signUp("Stranger");
        stranger.get("/api/reports/accounting.trial_balance?companies=" + stranger.companyId() + "," + first + "&rates=" + first + ":1").is(404);
    }
}
