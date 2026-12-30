package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.LawDesk.*;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
class LawFill implements Fill {
    @Override public void fill(IntegrationTest.Browser owner) {
        var law = new LawDesk(owner);
        var first = law.open("Review the delivery agreement", law.client);
        var second = law.open("Prepare a lease renewal", law.client("Hill Design", IntegrationTest.newEmail()));
        var person = law.details(first).get("personId").asString();
        owner.put("/api/law/settings/rate", with("hourly", 900, "matterId", first)).ok();
        owner.put("/api/law/settings/goal", with("personId", person, "weeklyMinutes", 1200)).ok();
        owner.post(path(first) + "/parties", with("name", "Hana Malik", "role", "WITNESS", "formerNames", List.of("Hana Noor"))).ok();
        owner.post(path(first) + "/dates", with("name", "Reply due", "kind", "DEADLINE", "ruleId", law.rule(), "startsOn", day(0))).ok();
        owner.post(path(first) + "/letters", with("templateId", law.template(), "shared", true)).ok();
        law.time(first, 17, key()).ok();
        law.issue(first, law.bill(first, "0"));
        law.trust(first, "RECEIPT", "1500");
        owner.post(path(second) + "/timer").ok();
        owner.post("/api/law/reconciliation", with("monthEnd", day(0).withDayOfMonth(1).minusDays(1), "statement", 0)).ok();
    }
}
