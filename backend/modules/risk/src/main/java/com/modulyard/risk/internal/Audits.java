package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Paper;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;

/** Internal audits. Once the report is made, its questions, answers and findings stay as they were. */
@Component
class Audits {

    static final String REPORT = "risk.audits.report";
    static final Map<String, String> KINDS = Map.of("MAJOR", "Serious", "MINOR", "Minor", "IDEA", "Could be better", "GOOD", "Good example");

    record FindingLine(UUID id, String number, String title, String kind, String requirement, int open, int closed) {}
    record View(UUID inspectionId, String inspection, String inspectionState, BigDecimal score, List<FindingLine> findings, boolean canWork, boolean canReport, String waiting) {}
    private record Ready(String body, String page) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Paper paper;
    private final Proofs proofs;
    private final People people;

    Audits(DSLContext db, TransactionTemplate transaction, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Paper paper, Proofs proofs, People people) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.paper = paper;
        this.proofs = proofs;
        this.people = people;
    }

    void check(Draft d) {
        d.setIfEmpty("kind", "INTERNAL");
        if (d.text("kind").equals("INTERNAL")) d.set("contactId", null);
        else if (d.link("contactId") == null) d.problem("contactId", "Choose who this audit is with.");
        if (d.get("startsOn") != null && d.get("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        if (d.get("assigneeId") != null) d.set("ownerId", d.get("assigneeId"));
        if (!d.isNew()) {
            if (!d.before().is("state", "PLANNED") && !java.util.Objects.equals(d.get("checklistId"), d.before().get("checklistId"))) d.problem("checklistId", "The audit has started, so its questions stay the same.");
            return;
        }
        d.set("state", "PLANNED");
        if (d.problems().isEmpty() && d.get("name") != null) d.set("number", numbers.next("AUD", companies.get().today()));
    }

    void saved(Rec r) {
        if (r.is("state", "PLANNED") && r.get("assigneeId") != null && people.first(r.id(), "GIVEN " + r.get("assigneeId"), LocalDate.EPOCH)) people.tell(List.of(r.link("assigneeId")), "Audit for you: " + r.text("name") + ", from " + companies.get().date(r.date("startsOn")), AUDIT, r.id());
    }

    void start(Rec r) {
        records.getObject().set(AUDIT, r.id(), Map.of("state", "RUNNING"), "started");
        if (r.get("checklistId") == null) return;
        var values = Duties.with("name", r.text("name"), "checklistId", r.link("checklistId"), "auditId", r.id(), "dueOn", r.get("endsOn") == null ? r.date("startsOn") : r.date("endsOn"), "assigneeId", r.get("assigneeId") == null ? Actor.current().userId() : r.link("assigneeId"));
        Actor.withModuleRights(() -> records.getObject().make(INSPECTION, values));
    }

    void checkFinding(Draft d) {
        if (d.get("auditId") == null) return;
        if (!d.isNew() && !d.before().link("auditId").equals(d.get("auditId"))) d.problem("auditId", "A finding stays with its audit.");
        var audit = db.fetchOne("SELECT state FROM risk.audit WHERE id = ?::uuid FOR SHARE", d.link("auditId"));
        if (audit != null && !audit.get(0).equals("RUNNING")) d.problem("auditId", audit.get(0).equals("PLANNED") ? "Start the audit first." : "The report of this audit is made, so its findings stay as they were.");
        if (d.isNew() && d.problems().isEmpty() && d.get("title") != null) d.set("number", numbers.next("FND", companies.get().today()));
    }

    boolean reported(Rec finding) { return db.fetchOne("SELECT 1 FROM risk.audit WHERE id = ?::uuid AND state = 'REPORTED' LIMIT 1", finding.link("auditId")) != null; }

    private org.jooq.Record inspection(UUID audit) { return db.fetchOne("SELECT id, number, state, score FROM risk.inspection WHERE audit_id = ?::uuid AND state <> 'CANCELLED'", audit); }

    private List<FindingLine> findings(UUID audit) {
        return db.resultQuery("""
                SELECT f.id, f.number, f.title, f.kind, q.name, (SELECT count(*) FROM risk.action a WHERE a.finding_id = f.id AND a.state IN ('OPEN', 'DONE') AND a.archived_at IS NULL), (SELECT count(*) FROM risk.action a WHERE a.finding_id = f.id AND a.state = 'CLOSED')
                  FROM risk.finding f LEFT JOIN risk.requirement q ON q.id = f.requirement_id WHERE f.audit_id = ?::uuid AND f.archived_at IS NULL ORDER BY array_position(ARRAY['MAJOR', 'MINOR', 'IDEA', 'GOOD'], f.kind), f.number""", audit)
                .fetch(f -> new FindingLine(f.get(0, UUID.class), f.get(1, String.class), f.get(2, String.class), f.get(3, String.class), f.get(4, String.class), f.get(5, Integer.class), f.get(6, Integer.class)));
    }

    View view(Rec r) {
        var i = inspection(r.id());
        boolean running = r.is("state", "RUNNING") && !r.archived();
        return new View(i == null ? null : i.get(0, UUID.class), i == null ? null : i.get(1, String.class), i == null ? null : i.get(2, String.class), i == null ? null : i.get(3, BigDecimal.class), findings(r.id()), running && Actor.current().can(FINDING + ".create"), running && Actor.current().can(REPORT), running ? waiting(i) : null);
    }

    private static String waiting(org.jooq.Record inspection) { return inspection != null && inspection.get(2).equals("OPEN") ? "Finish the questions of inspection " + inspection.get(1) + " first." : null; }

    /** Makes the report as a PDF that stays as it is. Not inside a transaction, as making it takes a while. */
    void report(UUID id, String conclusion) {
        Actor.current().require(REPORT);
        if (conclusion == null || conclusion.isBlank()) throw Problem.invalidField("conclusion", "Write the conclusion first.");
        var ready = transaction.execute(t -> ready(id, conclusion.strip(), false));
        var number = transaction.execute(t -> records.getObject().get(AUDIT, id)).text("number");
        proofs.keep(new Proofs.File(UUID.randomUUID(), number + ".pdf", "application/pdf", paper.pdf(ready.page())), file -> {
            // Someone may have added a finding while the paper was made.
            if (!ready(id, conclusion.strip(), true).body().equals(ready.body())) throw Problem.conflict("Something changed while the report was made. Make it again.");
            proofs.add(file, AUDIT, id, null, "Report", null);
            records.getObject().set(AUDIT, id, Map.of("state", "REPORTED", "conclusion", conclusion.strip(), "reportedAt", OffsetDateTime.now(), "reportedById", Proofs.me()), "reported");
        });
    }

    private Ready ready(UUID id, String conclusion, boolean lock) {
        var r = lock ? records.getObject().lock(AUDIT, id) : records.getObject().get(AUDIT, id);
        if (!r.is("state", "RUNNING") || r.archived()) throw Problem.conflict(r.is("state", "PLANNED") ? "Start the audit first." : "The report is made already.");
        var i = inspection(id);
        if (waiting(i) != null) throw Problem.conflict(waiting(i));
        var c = companies.get();
        var b = new StringBuilder("<p>").append(c.date(r.date("startsOn"))).append(r.get("endsOn") == null ? "" : " to " + c.date(r.date("endsOn"))).append(r.labels().get("assigneeId") == null ? "" : ", by " + safe(r.labels().get("assigneeId"))).append("</p>");
        if (r.get("scope") != null) b.append("<h2>What was looked at</h2><p>").append(lines(r.text("scope"))).append("</p>");
        b.append("<h2>Conclusion</h2><p>").append(lines(conclusion)).append("</p><h2>Findings</h2>");
        var findings = db.fetch("SELECT f.number, f.title, f.kind, f.detail, q.name FROM risk.finding f LEFT JOIN risk.requirement q ON q.id = f.requirement_id WHERE f.audit_id = ?::uuid AND f.archived_at IS NULL ORDER BY array_position(ARRAY['MAJOR', 'MINOR', 'IDEA', 'GOOD'], f.kind), f.number", id);
        if (findings.isEmpty()) b.append("<p>Nothing was found.</p>");
        else {
            b.append("<table><thead><tr><th>Number</th><th>Finding</th><th>Kind</th></tr></thead><tbody>");
            for (var f : findings) b.append("<tr><td>").append(safe(f.get(0))).append("</td><td><b>").append(safe(f.get(1))).append("</b>").append(f.get(3) == null ? "" : "<br>" + lines(f.get(3, String.class))).append(f.get(4) == null ? "" : "<br>Requirement: " + safe(f.get(4))).append("</td><td>").append(KINDS.get(f.get(2, String.class))).append("</td></tr>");
            b.append("</tbody></table>");
        }
        if (i != null) {
            b.append("<h2>Questions, ").append(safe(i.get(1))).append(i.get(3) == null ? "" : ", " + i.get(3, BigDecimal.class).stripTrailingZeros().toPlainString() + "% good").append("</h2><table><thead><tr><th>Question</th><th>Answer</th><th>Note</th></tr></thead><tbody>");
            for (var q : db.fetch("SELECT text, kind, answer, number, unit, note FROM risk.inspection_answer WHERE inspection_id = ?::uuid ORDER BY position", i.get(0))) {
                var answer = "SKIP".equals(q.get(2)) ? "Does not apply" : "BAD".equals(q.get(2)) ? "Not good" : "GOOD".equals(q.get(2)) ? "Good" : "";
                var number = q.get(3) == null ? "" : " (" + q.get(3, BigDecimal.class).toPlainString() + (q.get(4) == null ? "" : " " + safe(q.get(4))) + ")";
                b.append("<tr><td>").append(safe(q.get(0))).append("</td><td>").append(answer).append(number).append("</td><td>").append(q.get(5) == null ? "" : lines(q.get(5, String.class))).append("</td></tr>");
            }
            b.append("</tbody></table>");
        }
        return new Ready(b.toString(), paper.page("Audit report", r.text("number") + ", " + r.text("name"), b.toString()));
    }

    private static String safe(Object text) { return HtmlUtils.htmlEscape(String.valueOf(text)); }
    private static String lines(String text) { return safe(text).replace("\n", "<br>"); }
}
