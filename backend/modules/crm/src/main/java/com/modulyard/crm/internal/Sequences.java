package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.DEAL;
import static com.modulyard.crm.Crm.LEAD;
import static com.modulyard.crm.Crm.SEQUENCE;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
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
import org.springframework.web.bind.annotation.RestController;

/** Emails that go out one after the other, some days apart. A reply, a closed deal or "no more emails" ends them. */
@Configuration
class Sequences implements Daily {

    private static final int MOST_A_MORNING = 1000;

    record FollowUp(UUID id, String name, String state, String reason, int sent, int steps, LocalDate nextOn, String person, OffsetDateTime startedAt) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Emails> emails;
    private final Access access;
    private final Company.Current companies;
    private final Notifications notifications;

    Sequences(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Emails> emails, Access access, Company.Current companies, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.emails = emails;
        this.access = access;
        this.companies = companies;
        this.notifications = notifications;
    }

    @Bean
    RecordType crmSequence() {
        return RecordType.forSetUp(SEQUENCE, "Follow-up sequence", "Follow-up sequences", "crm.sequence", "name", Field.text("name", "Name").asRequired().searchable(),
                Field.lines("steps", "Emails, one after the other", "crm.sequence_step", Field.of("afterDays", "Days after the one before", Kind.WHOLE_NUMBER).asRequired(), Field.text("subject", "Subject").asRequired(),
                        Field.of("text", "Text. You can use {first_name}, {organisation}, {deal} and {me}", Kind.LONG_TEXT).asRequired())).beforeSave(this::check);
    }

    private void check(Draft d) {
        var steps = d.lines("steps");
        if (steps.isEmpty()) d.problem("steps", "Add at least one email.");
        if (steps.size() > 20) d.problem("steps", "Use at most 20 emails.");
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            if (step.get("afterDays") instanceof Number n && (n.intValue() < (i == 0 ? 0 : 1) || n.intValue() > 365)) d.problem("steps." + i + ".afterDays", "Enter a number from " + (i == 0 ? 0 : 1) + " to 365.");
            for (var field : List.of("subject", "text")) if (step.get(field) instanceof String s && Emails.unknownWord(s) != null) d.problem("steps." + i + "." + field, Emails.unknownWord(s));
        }
    }

    private static String column(String type) { return type.equals(LEAD) ? "lead_id" : "deal_id"; }

    List<FollowUp> list(String type, UUID id) {
        if (!type.equals(LEAD) && !type.equals(DEAL)) throw Problem.notFound();
        records.getObject().get(type, id);
        return db.resultQuery("SELECT f.id, s.name, f.state, f.reason, f.sent, (SELECT count(*) FROM crm.sequence_step t WHERE t.parent_id = s.id), f.next_on, u.name, f.started_at FROM crm.follow_up f JOIN crm.sequence s ON s.id = f.sequence_id JOIN platform.app_user u ON u.id = f.user_id WHERE f."
                + column(type) + " = ?::uuid ORDER BY f.id DESC LIMIT 5", id).fetch(r -> new FollowUp(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class),
                        r.get(5, Integer.class), r.get(6, LocalDate.class), r.get(7, String.class), r.get(8, OffsetDateTime.class)));
    }

    void start(String type, UUID id, UUID sequence) {
        Actor.current().require(Emails.SEND);
        if (!type.equals(LEAD) && !type.equals(DEAL)) throw Problem.notFound();
        var record = records.getObject().lock(type, id);
        access.edit(type, record);
        if (!open(type, id)) throw Problem.conflict("This is closed already.");
        if (sequence == null) throw Problem.invalidField("sequenceId", "Choose one from the list.");
        if (records.getObject().get(SEQUENCE, sequence).archived()) throw Problem.invalidField("sequenceId", "This one is no longer used. Choose another.");
        var email = emails.getObject().address(type, id);
        if (email == null) throw Problem.invalid("There is no email address yet. Add one first.");
        if (emails.getObject().stopped(email)) throw Problem.invalid("This person asked for no more emails.");
        var today = companies.get().today();
        var made = db.fetchOne("INSERT INTO crm.follow_up (company_id, sequence_id, " + column(type) + ", email, user_id, next_on) SELECT platform.current_company(), ?::uuid, ?::uuid, lower(?), ?::uuid, ?::date + t.after_days FROM crm.sequence_step t WHERE t.parent_id = ?::uuid ORDER BY t.position LIMIT 1 "
                + "ON CONFLICT (company_id, email) WHERE state = 'RUNNING' DO NOTHING RETURNING id, next_on", sequence, id, email, Actor.current().userId(), today, sequence);
        if (made == null) throw Problem.conflict("Follow-up emails to this person are running already.");
        if (!made.get(1, LocalDate.class).isAfter(today)) step(made.get(0, UUID.class), today);
    }

    void stop(UUID id) {
        Actor.current().require(Emails.SEND);
        var f = db.fetchOne("SELECT lead_id, deal_id FROM crm.follow_up WHERE id = ?::uuid", id);
        if (f == null) throw Problem.notFound();
        var type = f.get(0) != null ? LEAD : DEAL;
        access.edit(type, records.getObject().get(type, f.get(0) != null ? f.get(0, UUID.class) : f.get(1, UUID.class)));
        end(id, "STOPPED", "Stopped by hand");
    }

    private void end(UUID id, String state, String reason) {
        db.execute("UPDATE crm.follow_up SET state = ?, reason = ?, next_on = NULL, ended_at = now() WHERE id = ?::uuid AND state = 'RUNNING'", state, reason, id);
    }

    /** Somebody wrote to us, by email or a form on a website. */
    void replied(String email) {
        for (var f : db.fetch("UPDATE crm.follow_up SET state = 'STOPPED', reason = 'They replied', next_on = NULL, ended_at = now() WHERE email = lower(?) AND state = 'RUNNING' RETURNING user_id, lead_id, deal_id", email))
            notifications.remind(Notifications.Kind.ALERT, List.of(f.get(0, UUID.class)), email + " replied, so the follow-up emails ended", f.get(1) != null ? LEAD : DEAL, f.get(1) != null ? f.get(1, UUID.class) : f.get(2, UUID.class));
    }

    private boolean open(String type, UUID id) {
        return db.fetchOne("SELECT 1 FROM " + type + " WHERE id = ?::uuid AND archived_at IS NULL AND state IN ('NEW', 'WORKING', 'OPEN') LIMIT 1", id) != null;
    }

    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("SELECT id FROM crm.follow_up WHERE state = 'RUNNING' AND next_on <= ?::date ORDER BY next_on, id LIMIT ?", today, MOST_A_MORNING).getValues(0, UUID.class)) step(id, today);
    }

    private void step(UUID id, LocalDate today) {
        // The lock waits for a reply that comes in at this moment.
        var f = db.fetchOne("SELECT sequence_id, lead_id, deal_id, email, user_id, sent FROM crm.follow_up WHERE id = ?::uuid AND state = 'RUNNING' FOR UPDATE", id);
        if (f == null) return;
        var type = f.get(1) != null ? LEAD : DEAL;
        var record = f.get(1) != null ? f.get(1, UUID.class) : f.get(2, UUID.class);
        var user = f.get(4, UUID.class);
        var steps = db.fetch("SELECT after_days, subject, text FROM crm.sequence_step WHERE parent_id = ?::uuid ORDER BY position, id", f.get(0));
        int sent = f.get(5, Integer.class);
        if (sent >= steps.size()) end(id, "DONE", null);
        else if (!open(type, record)) end(id, "STOPPED", type.equals(LEAD) ? "The lead was closed" : "The deal was closed");
        else if (db.fetchOne("SELECT 1 FROM platform.membership WHERE user_id = ?::uuid AND company_id = platform.current_company() AND active LIMIT 1", user) == null) end(id, "STOPPED", "The person who started it left");
        else if (!f.get(3, String.class).equalsIgnoreCase(emails.getObject().address(type, record))) end(id, "STOPPED", "The email address changed");
        else if (emails.getObject().stopped(f.get(3, String.class))) end(id, "STOPPED", "They asked for no more emails");
        else {
            var step = steps.get(sent);
            emails.getObject().follow(type, record, step.get(1, String.class), step.get(2, String.class), user);
            if (sent + 1 == steps.size()) db.execute("UPDATE crm.follow_up SET sent = sent + 1, state = 'DONE', next_on = NULL, ended_at = now() WHERE id = ?::uuid", id);
            else db.execute("UPDATE crm.follow_up SET sent = sent + 1, next_on = ?::date + ?::int WHERE id = ?::uuid", today, steps.get(sent + 1).get(0, Integer.class), id);
        }
    }

    @RestController
    static class Web {

        record Start(String type, UUID id, UUID sequenceId) {}

        private final Sequences sequences;

        Web(Sequences sequences) { this.sequences = sequences; }

        @GetMapping("/api/m/crm/follow-ups/{type}/{id}") @Transactional(readOnly = true) public List<FollowUp> followUps(@PathVariable String type, @PathVariable UUID id) { return sequences.list(type, id); }
        @PostMapping("/api/m/crm/follow-ups") @Transactional public void startFollowUp(@RequestBody Start wish) { sequences.start(wish.type() == null ? "" : wish.type(), wish.id(), wish.sequenceId()); }
        @PostMapping("/api/m/crm/follow-ups/{id}/stop") @Transactional public void stopFollowUp(@PathVariable UUID id) { sequences.stop(id); }
    }
}
