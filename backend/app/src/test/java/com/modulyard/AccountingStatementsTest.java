package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Statements a company lays out itself. */
class AccountingStatementsTest extends IntegrationTest {

    private static final String LAYOUT = "accounting.statement_layout";

    private static void entry(Books books, String date, String debit, String credit, int amount) {
        books.post("accounting.entry", Map.of("date", date, "lines", List.of(Map.of("accountId", books.account(debit), "debit", amount), Map.of("accountId", books.account(credit), "credit", amount))));
    }

    private static BigDecimal at(JsonNode result, String row, int column) {
        for (var r : result.get("rows")) if (r.get("values").get(0).asString().equals(row) && r.get("values").size() > column) return Books.number(r.get("values").get(column));
        throw new AssertionError(row + " is not in " + result);
    }

    @Test
    void theUsualLinesAndMonthsBesideEachOther() {
        var books = new Books(signUp("Owner"));
        entry(books, "2026-01-10", "1020", "4000", 1000);
        entry(books, "2026-02-10", "1020", "4000", 500);
        entry(books, "2026-02-12", "6500", "1020", 200);
        var layout = books.add(LAYOUT, Map.of("name", "Ours", "covers", "PERIOD"));
        books.act(LAYOUT, layout, "fill").ok();
        assertThat(books.act(LAYOUT, layout, "fill").status()).isEqualTo(409);
        var made = books.report("own_statement", "layout=" + layout + "&from=2026-01-01&to=2026-02-28&beside=MONTHS");
        assertThat(made.get("columns").size()).isEqualTo(4);
        assertThat(at(made, "Gross profit", 1)).isEqualByComparingTo("1000");
        assertThat(at(made, "Net profit", 2)).isEqualByComparingTo("300");
        assertThat(at(made, "Net profit", 3)).isEqualByComparingTo("1300");
        assertThat(at(made, "Gross profit in % of sales", 3)).isEqualByComparingTo("100");

        var day = books.add(LAYOUT, Map.of("name", "What there is", "covers", "DAY"));
        books.act(LAYOUT, day, "fill").ok();
        var there = books.report("own_statement", "layout=" + day + "&from=2026-02-01&to=2026-02-28&beside=BEFORE");
        assertThat(at(there, "Total owned", 1)).isEqualByComparingTo("1300");
        assertThat(at(there, "Total owned", 2)).isEqualByComparingTo("1000");
        assertThat(at(there, "Total owed and owners", 1)).isEqualByComparingTo("1300");
    }

    @Test
    void ownLinesByAccountCodeAndWhatIsLeftOut() {
        var books = new Books(signUp("Owner"));
        entry(books, "2026-01-10", "1020", "4000", 1000);
        entry(books, "2026-01-12", "6500", "1020", 250);
        var lines = List.of(Map.of("title", "Turnover", "does", "ACCOUNTS", "mark", "Turnover", "fromCode", "40", "toCode", "49"), Map.of("title", "A third of it", "does", "SUM", "formula", "round(turnover / 3, 2)"));
        var layout = books.add(LAYOUT, Map.of("name", "Bank's form", "covers", "PERIOD", "lines", lines));
        assertThat(books.get(LAYOUT, layout).get("lines").get(0).get("counted").asString()).isEqualTo("IN");
        var made = books.report("own_statement", "layout=" + layout + "&from=2026-01-01&to=2026-01-31");
        assertThat(at(made, "Turnover", 1)).isEqualByComparingTo("1000");
        assertThat(at(made, "A third of it", 1)).isEqualByComparingTo("333.33");
        assertThat(made.get("note").asString()).contains("Not on this statement: 6500");

        // A sum can only use lines above it, and nothing but arithmetic.
        for (var formula : List.of("later + 1", "turnover +", "drop(1)")) {
            var bad = books.owner.post("/api/records/" + LAYOUT, Map.of("name", "Bad", "covers", "PERIOD", "lines", List.of(lines.get(0), Map.of("title", "Wrong", "does", "SUM", "formula", formula))));
            assertThat(bad.is(422).body().get("fields").has("lines.1.formula")).as(formula).isTrue();
        }
    }
}
