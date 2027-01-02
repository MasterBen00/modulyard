package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A module that is not in the company's plan. */
class CrmPlanTest extends IntegrationTest {

    @Test
    void aModuleOutsideThePlanIsClosedAlsoForOwners() {
        var operator = operator();
        var owner = signUp("Tenant");
        var options = "/api/records/" + "crm.lead/options";
        owner.get(options).ok();
        var id = operator.post("/api/operator/plans", PlansTest.plan("No CRM " + System.nanoTime(), null, null, List.of("crm"), false)).ok().body().get("id").asString();
        operator.put("/api/operator/companies/" + owner.companyId(), Map.of("planId", id, "held", false)).ok();
        owner.get(options).is(403);
        assertThat(owner.me().get("modules").toString()).doesNotContain("\"crm\"");
        assertThat(owner.me().get("off").toString()).isEqualTo("[\"crm\"]");
    }
}
