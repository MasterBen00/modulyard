package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A course bought at the till, and taken back there. */
class SoldCoursesTillTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void theTillGivesACourseAndTakesItBack() {
        var d = new LearningDesk(signUp("Till courses"));
        var owner = d.owner;
        new Books(owner);
        var p = new PosDesk(owner).open(500);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Seat", "symbol", "s", "decimals", 0));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Knots course", "kind", "SERVICE", "unitId", unit, "state", "ACTIVE"));
        Fill.add(owner, "learning.offer", Map.of("name", "Knots", "itemId", item, "active", true, "courses", List.of(Map.of("courseId", d.course("Knots", LearningDesk.content(false, LearningDesk.page("Read")))))));
        var person = Fill.add(owner, "contacts.contact", Map.of("name", "Till Buyer", "kind", "PERSON", "customer", true, "email", "till-buyer@example.test"));

        var sale = p.receipt(p.send(p.sale(80, List.of(PosDesk.line(item, 1, 80)), List.of(PosDesk.pay(p.cash, 80)), "contactId", person)).ok().body().get("id").asString());
        worker.runWaiting();
        assertThat(state(owner)).isEqualTo("ACTIVE");
        p.send(p.sale(-80, List.of(p.back(sale, 0, 1)), List.of(PosDesk.pay(p.cash, -80)), "contactId", person, "approvalId", p.approval())).ok();
        worker.runWaiting();
        assertThat(state(owner)).isEqualTo("STOPPED");
        assertThat(owner.post("/api/records/learning.purchase/find", Map.of()).ok().body().get("rows").findValuesAsString("state")).containsExactly("ENDED");
    }

    private String state(Browser owner) { return String.join(",", owner.post("/api/records/learning.enrolment/find", Map.of()).ok().body().get("rows").findValuesAsString("state")); }
}
