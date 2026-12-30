package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SecurityCsvExportTest extends IntegrationTest {

    @Test
    void csvColumnTitlesAreSpreadsheetText() {
        var owner = signUp("Export headings");
        var field = owner.post("/api/custom-fields", Map.of(
                "recordType", "organisation.branch", "title", "=Summary", "kind", "TEXT"))
                .ok().body().get("name").asString();

        var csv = owner.download("POST", "/api/records/organisation.branch/export",
                Map.of("fields", List.of(field), "excel", false));

        assertThat(csv.statusCode()).isEqualTo(200);
        assertThat(new String(csv.body(), StandardCharsets.UTF_8).lines().findFirst().orElseThrow()).contains("'=Summary");
    }

    @Test
    void csvKeepsFormulasAsTextAndPhoneNumbersAsTheyAre() {
        var owner = signUp("Export values");
        for (var name : List.of("+1+cmd()", "+880 1711-000000")) owner.post("/api/records/organisation.branch", Map.of("name", name)).ok();

        var csv = owner.download("POST", "/api/records/organisation.branch/export",
                Map.of("fields", List.of("name"), "excel", false));

        assertThat(csv.statusCode()).isEqualTo(200);
        assertThat(new String(csv.body(), StandardCharsets.UTF_8)).contains("'+1+cmd()", "+880 1711-000000").doesNotContain("'+880");
    }
}
