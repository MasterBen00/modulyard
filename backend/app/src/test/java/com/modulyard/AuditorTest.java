package com.modulyard;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The ready-made Auditor role sees the books and what they come from, and nothing about people. */
class AuditorTest extends IntegrationTest {

    @Test
    void anAuditorSeesReportsOfTheBooksButNotOfPeople() {
        var owner = signUp("Auditor");
        var auditor = addMember(owner, "Auditor");
        var time = "?from=" + LocalDate.now().minusDays(30) + "&to=" + LocalDate.now();
        for (var name : List.of("inventory.abc", "purchasing.supplier_score", "purchasing.savings", "pos.activity")) auditor.get("/api/reports/" + name + time).ok();
        for (var name : List.of("hr.headcount")) {
            owner.get("/api/reports/" + name + time).ok();
            auditor.get("/api/reports/" + name + time).is(403);
        }
    }
}
