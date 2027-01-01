package com.modulyard.platform;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Tells people about something in the app, and by email and on their phone for the kinds they chose. */
@Component
public class Notifications {

    public enum Kind { MENTION, COMMENT, TASK, REMINDER, ALERT }

    private final DSLContext db;
    private final Jobs jobs;
    private final Push push;
    private final String webUrl;

    Notifications(DSLContext db, Jobs jobs, Push push, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.jobs = jobs;
        this.push = push;
        this.webUrl = webUrl;
    }

    /** Nobody is told about their own action. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void send(Kind kind, Collection<UUID> people, String text, String recordType, UUID recordId) {
        var others = new java.util.HashSet<>(people);
        others.remove(Actor.current().userId());
        others.forEach(person -> deliver(kind, person, text, recordType, recordId));
    }

    /** For something that happened by itself, such as a due date. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void remind(Kind kind, Collection<UUID> people, String text, String recordType, UUID recordId) {
        Set.copyOf(people).forEach(person -> deliver(kind, person, text, recordType, recordId));
    }

    private void deliver(Kind kind, UUID person, String text, String recordType, UUID recordId) {
        var member = db.fetchOne("""
                SELECT u.email, u.email_confirmed_at IS NOT NULL AND ? = ANY(m.email_about), c.name, ? = ANY(m.push_about)
                  FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id JOIN platform.company c ON c.id = m.company_id
                 WHERE m.company_id = ?::uuid AND m.user_id = ?::uuid AND m.active
                """, kind.name(), kind.name(), Actor.current().requireCompany(), person);
        if (member == null) return;
        db.execute("INSERT INTO platform.notification (company_id, user_id, text, record_type, record_id) VALUES (?::uuid, ?::uuid, ?, ?, ?::uuid)",
                Actor.current().companyId(), person, text, recordType, recordId);
        if (member.get(3, Boolean.class)) push.send(person, text, "/r/" + recordType + "/" + recordId);
        if (!member.get(1, Boolean.class)) return;
        var line = text.replaceAll("\\s+", " ");
        jobs.add(Email.KIND, new Email(member.get(0, String.class), line.length() > 120 ? line.substring(0, 117) + "..." : line, """
                %s

                %s/r/%s/%s

                You get this email from %s. Choose which emails you want under "Your account".
                """.formatted(text, webUrl, recordType, recordId, member.get(2, String.class))));
    }

    @Transactional(readOnly = true)
    public List<Kind> emailChoices() {
        var actor = Actor.current();
        return List.of(db.fetchSingle("SELECT email_about FROM platform.membership WHERE company_id = ?::uuid AND user_id = ?::uuid",
                actor.requireCompany(), actor.userId()).get(0, String[].class)).stream().map(Kind::valueOf).toList();
    }

    @Transactional(readOnly = true)
    public List<Kind> pushChoices() {
        var actor = Actor.current();
        return List.of(db.fetchSingle("SELECT push_about FROM platform.membership WHERE company_id = ?::uuid AND user_id = ?::uuid",
                actor.requireCompany(), actor.userId()).get(0, String[].class)).stream().map(Kind::valueOf).toList();
    }

    @Transactional
    public void choosePush(Set<Kind> kinds) {
        if (kinds == null) throw Problem.invalid("Say about what.");
        var actor = Actor.current();
        db.execute("UPDATE platform.membership SET push_about = ?::text[] WHERE company_id = ?::uuid AND user_id = ?::uuid",
                kinds.stream().map(Enum::name).toArray(String[]::new), actor.requireCompany(), actor.userId());
    }

    @Transactional
    public void chooseEmails(Set<Kind> kinds) {
        if (kinds == null) throw Problem.invalid("Say about what.");
        var actor = Actor.current();
        db.execute("UPDATE platform.membership SET email_about = ?::text[] WHERE company_id = ?::uuid AND user_id = ?::uuid",
                kinds.stream().map(Enum::name).toArray(String[]::new), actor.requireCompany(), actor.userId());
    }
}
