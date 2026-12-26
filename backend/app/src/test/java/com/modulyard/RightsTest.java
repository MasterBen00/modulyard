package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class RightsTest extends IntegrationTest {

    private static final String REPORT = "risk.rights";

    @Test
    void theReportNamesWhoCanDoBoth() {
        var owner = signUp("Two rights");
        owner.post("/api/roles", Map.of("name", "Orders", "permissions", Map.of("purchasing.order.place", "ALL"))).ok();
        owner.post("/api/roles", Map.of("name", "Buyer and payer", "permissions", Map.of("purchasing.order.place", "ALL", "accounting.bill.post", "ALL"))).ok();
        addMember(owner, "Orders");
        assertThat(rows(owner)).isEmpty();
        addMember(owner, "Buyer and payer");
        assertThat(rows(owner)).hasSize(1);
        assertThat(rows(owner).get(0).toString()).contains("place orders", "post bills", "Buyer and payer");
        owner.get("/api/reports/" + REPORT).ok();
    }

    private static tools.jackson.databind.JsonNode rows(Browser owner) { return owner.get("/api/reports/" + REPORT).ok().body().get("result").get("rows"); }
}
