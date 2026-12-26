package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Rules of the company that people read and confirm. What each person confirmed is kept word for word. */
@RestController
@RequestMapping("/api/documents/policies")
class Policies {

    static final String MANAGE = POLICY + ".edit";

    record Paper(UUID id, int round, String name, String text, UUID documentId, LocalDate dueOn, OffsetDateTime confirmedAt) {}
    record Confirm(int round) {}

    private final DSLContext db;
    private final Notifications notifications;
    private final Company.Current companies;

    Policies(DSLContext db, Notifications notifications, Company.Current companies) {
        this.db = db;
        this.notifications = notifications;
        this.companies = companies;
    }

    /** What this person has to read, and what they confirmed. They read it here, so they need no right to see the list of policies. */
    @GetMapping
    @Transactional(readOnly = true)
    public List<Paper> mine() {
        Actor.current().requireCompany();
        return db.fetch("""
                SELECT p.id, g.round, p.name, coalesce(g.text, p.text), p.document_id, g.due_on, g.confirmed_at FROM documents.policy_reading g JOIN documents.policy p ON p.id = g.policy_id
                 WHERE g.person_id = ?::uuid AND (g.confirmed_at IS NOT NULL OR p.state = 'ACTIVE' AND p.archived_at IS NULL AND g.round = p.round) ORDER BY g.confirmed_at DESC NULLS FIRST, g.due_on, p.name LIMIT 200""", Actor.current().userId())
                .map(r -> new Paper(r.get(0, UUID.class), r.get(1, Integer.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, LocalDate.class), r.get(6, OffsetDateTime.class)));
    }

    @PostMapping("/{id}/confirm")
    @Transactional
    public void confirm(@PathVariable UUID id, @RequestBody Confirm said) {
        Actor.current().requireCompany();
        var policy = db.fetchOne("SELECT round, text, state FROM documents.policy WHERE id = ?::uuid AND archived_at IS NULL FOR SHARE", id);
        if (policy == null || !policy.get(2).equals("ACTIVE")) throw Problem.notFound();
        // The person confirms what was on their screen. If a new version came meanwhile, they have to read that one.
        if (policy.get(0, Integer.class) != said.round()) throw Problem.conflict("This has changed since you opened it. Read it again.");
        if (db.execute("UPDATE documents.policy_reading SET confirmed_at = now(), text = ? WHERE policy_id = ?::uuid AND round = ? AND person_id = ?::uuid AND confirmed_at IS NULL", policy.get(1), id, said.round(), Actor.current().userId()) == 0
                && db.fetchOne("SELECT 1 FROM documents.policy_reading WHERE policy_id = ?::uuid AND round = ? AND person_id = ?::uuid LIMIT 1", id, said.round(), Actor.current().userId()) == null) throw Problem.notFound();
    }

    /** Asks everybody it is for who was not asked yet. */
    void ask(UUID policy, LocalDate today) {
        var asked = db.fetch("""
                INSERT INTO documents.policy_reading (company_id, policy_id, round, person_id, due_on)
                SELECT p.company_id, p.id, p.round, m.user_id, ?::date + p.days FROM documents.policy p JOIN platform.membership m ON m.company_id = p.company_id AND m.active
                 WHERE p.id = ?::uuid AND (p.role_id IS NULL OR EXISTS (SELECT 1 FROM platform.membership_role r WHERE r.membership_id = m.id AND r.role_id = p.role_id))
                ON CONFLICT DO NOTHING RETURNING person_id""", today, policy).map(r -> r.get(0, UUID.class));
        if (asked.isEmpty()) return;
        var name = db.fetchOne("SELECT name FROM documents.policy WHERE id = ?::uuid", policy).get(0, String.class);
        notifications.send(Notifications.Kind.TASK, asked, "Read and confirm: " + name, "documents.reading", policy);
    }

    @Configuration
    static class Types {

        private final ObjectProvider<Records> records;
        private final ObjectProvider<Policies> policies;
        private final Company.Current companies;
        private final DSLContext db;

        Types(ObjectProvider<Records> records, ObjectProvider<Policies> policies, Company.Current companies, DSLContext db) {
            this.records = records;
            this.policies = policies;
            this.companies = companies;
            this.db = db;
        }

        private void publish(Rec r) {
            var round = r.get("round") instanceof Integer n ? n + 1 : 1;
            var today = companies.get().today();
            records.getObject().set(POLICY, r.id(), Map.of("state", "ACTIVE", "round", round, "validFrom", today), "sent to everybody to read");
            policies.getObject().ask(r.id(), today);
        }

        @Bean
        RecordType documentsPolicy() {
            return RecordType.forSetUp(POLICY, "Policy", "Policies", "documents.policy", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("state", "State", "DRAFT", "Draft", "ACTIVE", "Active", "ENDED", "Ended").asReadOnly(),
                    Field.of("round", "Version", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("validFrom", "Since", Kind.DATE).asReadOnly(), Field.of("text", "What everybody has to know", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.link("documentId", "Full document", DOCUMENT).hiddenInList(),
                    Field.link("roleId", "Only for people with this role", Field.ROLE).hiddenInList(), Field.of("days", "Days to read it", Kind.WHOLE_NUMBER).startingWith("14").hiddenInList())
                    .beforeSave(d -> {
                        d.setIfEmpty("state", "DRAFT");
                        d.setIfEmpty("round", 0);
                        d.setIfEmpty("days", 14);
                        if (d.get("days") instanceof Integer n && (n < 1 || n > 365)) d.problem("days", "Use 1 to 365 days.");
                    })
                    // While people read it, the words stay as they are.
                    .lockedWhen(r -> r.is("state", "ACTIVE") ? java.util.Optional.of("People are reading this. Choose Change first, and send it again when you are done.") : java.util.Optional.empty())
                    .action(new Action("publish", "Send to everybody to read", MANAGE, true, r -> !r.is("state", "ACTIVE"), this::publish))
                    .action(new Action("change", "Change", MANAGE, false, r -> r.is("state", "ACTIVE"), r -> records.getObject().set(POLICY, r.id(), Map.of("state", "DRAFT"), "opened to change")))
                    .action(new Action("end", "No longer counts", MANAGE, true, r -> r.is("state", "ACTIVE"), r -> records.getObject().set(POLICY, r.id(), Map.of("state", "ENDED"), "ended")));
        }

        /** People who join later are asked the next morning. */
        @Bean
        Daily policiesMorning(Notifications notifications) {
            return today -> {
                db.fetch("SELECT id FROM documents.policy WHERE state = 'ACTIVE' AND archived_at IS NULL ORDER BY id").forEach(r -> policies.getObject().ask(r.get(0, UUID.class), today));
                for (var r : db.fetch("""
                        SELECT p.id, p.name, g.person_id FROM documents.policy_reading g JOIN documents.policy p ON p.id = g.policy_id AND p.round = g.round JOIN platform.membership m ON m.company_id = g.company_id AND m.user_id = g.person_id AND m.active
                         WHERE p.state = 'ACTIVE' AND p.archived_at IS NULL AND g.confirmed_at IS NULL AND ?::date IN (g.due_on - 2, g.due_on + 1, g.due_on + 8)""", today))
                    notifications.remind(Notifications.Kind.REMINDER, List.of(r.get(2, UUID.class)), "Still to read and confirm: " + r.get(1), "documents.reading", r.get(0, UUID.class));
            };
        }

        @Bean
        Report policyReport() {
            return new Report("documents.policies", "Who read the policies", "Everybody who has to read the policies that count now.", MANAGE, List.of(Field.link("policy", "Policy", POLICY), Field.choice("only", "Show", "OPEN", "Only who did not confirm")), a -> {
                var sheet = sheet(text("Policy"), text("Person"), number("Version"), date("Until"), date("Confirmed on"), text("State"));
                var today = companies.get().today();
                for (var r : db.fetch("""
                        SELECT p.id, p.name, u.name, g.round, g.due_on, (g.confirmed_at AT TIME ZONE ?)::date FROM documents.policy p JOIN documents.policy_reading g ON g.policy_id = p.id AND g.round = p.round JOIN platform.app_user u ON u.id = g.person_id
                          JOIN platform.membership m ON m.company_id = g.company_id AND m.user_id = g.person_id AND m.active
                         WHERE p.state = 'ACTIVE' AND p.archived_at IS NULL AND (?::uuid IS NULL OR p.id = ?::uuid) AND (?::text IS NULL OR g.confirmed_at IS NULL) ORDER BY p.name, p.id, u.name""", companies.get().timeZone().getId(), a.link("policy"), a.link("policy"), a.text("only"))) {
                    var on = r.get(5, LocalDate.class);
                    sheet.row(0, "/r/" + POLICY + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), on, on != null ? "Confirmed" : r.get(4, LocalDate.class).isBefore(today) ? "Late" : "Waiting");
                }
                return sheet.done();
            });
        }
    }
}
