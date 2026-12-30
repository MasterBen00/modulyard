package com.modulyard;

import static com.modulyard.Fill.add;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class RiskFill implements Fill {

    static final byte[] PDF = "%PDF-1.4 proof".getBytes();

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var today = LocalDate.now().minusDays(1);
        var me = owner.me().get("userId").asString();
        owner.put("/api/risk/concerns/page", Map.of("active", true)).ok();
        var concerns = "/api/open/concerns/" + owner.get("/api/risk/concerns/page").ok().body().get("address").asString().replace("/concerns/", "");
        var code = owner.post(concerns, Map.of("subject", "SAFETY", "text", "The door is locked")).ok().body().get("code").asString();
        owner.post(concerns + "/more", Map.of("code", code, "text", "Still")).ok();
        var requirement = add(owner, "risk.requirement", Map.of("name", "Filled rule", "source", "COMPANY", "state", "UNKNOWN"));
        owner.post("/api/risk/packs/install", Map.of("pack", owner.get("/api/risk/packs").ok().body().get(0).get("offered"), "duties", true)).ok();
        var room = add(owner, "risk.room", Map.of("name", "Filled room", "auditor", "Ann", "email", "auditor@example.test", "endsOn", today.plusDays(9).toString(), "requirements", List.of(Map.of("requirementId", requirement))));
        IntegrationTest.everything().sql("INSERT INTO risk.room_visit (company_id, room_id) SELECT company_id, id FROM risk.room WHERE id = ?::uuid").param(room).update();
        owner.post("/api/records/risk.room/" + room + "/actions/open").ok();
        var licence = add(owner, "risk.licence", Map.of("name", "Filled licence", "kind", "LICENCE", "validUntil", today.plusDays(9), "steps", List.of(Map.of("text", "Pay"))));
        owner.upload("/api/risk/licences/" + licence + "/renew?validFrom=" + today + "&validUntil=" + today.plusYears(1), "new.pdf", PDF).ok();
        var list = add(owner, "risk.checklist", Map.of("name", "Filled list", "lines", List.of(Map.of("text", "Clean", "kind", "CHECK"))));
        var control = add(owner, "risk.control", Map.of("name", "Filled control", "kind", "PREVENT", "works", "UNKNOWN"));
        add(owner, "risk.duty", Map.of("name", "Filled duty", "assigneeId", me, "every", 1, "everyUnit", "YEAR", "startOn", today.plusDays(1), "countFrom", "FIXED", "daysBefore", 2, "checklistId", list));
        var risk = new HashMap<String, Object>(Map.of("name", "Filled risk", "category", "OTHER", "chance", 2, "effect", 2, "answer", "REDUCE", "controls", List.of(Map.of("controlId", control))));
        add(owner, "risk.risk", risk);
        var incident = add(owner, "risk.incident", Map.of("title", "Filled incident", "kind", "ACCIDENT", "severity", "SMALL", "people", List.of(Map.of("name", "Someone")), "whys", List.of(Map.of("text", "Why"))));
        add(owner, "risk.action", Map.of("title", "Filled action", "kind", "CORRECT", "priority", "LOW", "assigneeId", me, "dueOn", today.plusDays(9), "incidentId", incident));
        var audit = add(owner, "risk.audit", Map.of("name", "Filled audit", "startsOn", today));
        owner.post("/api/records/risk.audit/" + audit + "/actions/start").ok();
        add(owner, "risk.finding", Map.of("title", "Filled finding", "auditId", audit, "kind", "MINOR", "requirementId", requirement));
        add(owner, "risk.paper", Map.of("name", "Filled certificate", "requirements", List.of(Map.of("requirementId", requirement))));
        var plan = add(owner, "risk.plan", Map.of("name", "Filled plan", "kind", "FIRE", "steps", "Leave the house", "contacts", List.of(Map.of("name", "Fire service", "phone", "999"))));
        add(owner, "risk.drill", Map.of("planId", plan, "went", "WELL"));
        add(owner, "risk.substance", Map.of("name", "Filled acid", "place", "Cellar"));
        add(owner, "risk.gear", Map.of("name", "Filled helmet", "personId", me));
        add(owner, "risk.exception", Map.of("name", "Filled exception", "why", "Repairs", "untilOn", today.plusDays(9)));
        // Sales is optional, so the isolation fixture uses an external record reference.
        IntegrationTest.everything().sql("""
                INSERT INTO risk.transaction_hold (company_id, name, record_type, record_id, reason)
                VALUES (?, 'Check inspection scope', 'sales.order', uuidv7()::text, 'Awaiting recorded approval')
                """).param(owner.companyId()).update();
        add(owner, "risk.processing", Map.of("name", "Filled newsletter", "purpose", "News", "people", "Customers", "data", "Email", "basis", "CONSENT"));
        add(owner, "risk.data_request", Map.of("name", "Filled person", "kind", "SEE"));
        add(owner, "risk.breach", Map.of("name", "Filled breach", "noticedAt", java.time.OffsetDateTime.now().minusHours(1).toString(), "what", "A lost phone"));
        add(owner, "risk.reading", Map.of("kind", "WATER", "amount", 5, "unit", "m3"));
        owner.put("/api/risk/settings", Map.of("mediumFrom", 5, "highFrom", 10, "extremeFrom", 15)).ok();
    }
}
