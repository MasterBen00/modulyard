package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Decides who is told about a message, and when. Somebody who reads it within a few seconds is not told. Quiet hours move an alert to their end.
 * An alert says who wrote, never what, and does not name a private chat: it can also go out by email.
 */
@Component
class Alerts implements Jobs.Handler<Alerts.Look> {

    static final String KIND = "chat_alerts";
    private static final int SECONDS_TO_READ = 5;
    private static final int MENTIONED = 2;

    record Look(UUID company, UUID channel) {}
    record Quiet(String from, String to, String timeZone) {}

    private final DSLContext db;
    private final Jobs jobs;
    private final Notifications notifications;
    private final Signals signals;
    private final TransactionTemplate transaction;

    Alerts(DSLContext db, Jobs jobs, Notifications notifications, Signals signals, TransactionTemplate transaction) {
        this.db = db;
        this.jobs = jobs;
        this.notifications = notifications;
        this.signals = signals;
        this.transaction = transaction;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Look> payloadType() { return Look.class; }

    /** Plans alerts in the transaction that saves the message. @param only mentions, for a message that was changed */
    void plan(UUID channel, UUID message, UUID root, long seq, boolean onlyMentions) {
        var me = Actor.current().userId();
        var due = db.fetch("""
                WITH wish AS (
                  SELECT x.user_id, max(x.strength) AS strength FROM (
                    SELECT t.user_id, 2 AS strength FROM chat.mention t WHERE t.message_id = ?::uuid
                    UNION ALL SELECT m.user_id, 1 FROM chat.member m WHERE NOT ? AND ?::uuid IS NULL AND m.channel_id = ?::uuid AND m.left_at IS NULL AND m.notify = 'ALL'
                    UNION ALL SELECT r.user_id, 1 FROM chat.thread_reader r WHERE NOT ? AND r.root_id = ?::uuid AND r.following) x
                   WHERE x.user_id IS DISTINCT FROM ?::uuid GROUP BY 1)
                INSERT INTO chat.alert (company_id, user_id, place_id, channel_id, root_id, message_id, seq, strength, due_at)
                SELECT platform.current_company(), w.user_id, coalesce(?::uuid, ?::uuid), ?::uuid, ?::uuid, ?::uuid, ?, w.strength,
                       coalesce(chat.quiet_until(p.quiet_from, p.quiet_to, p.time_zone, now()), now() + make_interval(secs => ?))
                  FROM wish w LEFT JOIN chat.member m ON m.channel_id = ?::uuid AND m.user_id = w.user_id AND m.left_at IS NULL
                  LEFT JOIN chat.person p ON p.company_id = platform.current_company() AND p.user_id = w.user_id
                 WHERE coalesce(m.notify, 'MENTIONS') <> 'NOTHING' AND (m.muted_until IS NULL OR m.muted_until <= now())
                ON CONFLICT (company_id, user_id, place_id) DO UPDATE SET message_id = excluded.message_id, seq = excluded.seq, strength = excluded.strength, due_at = excluded.due_at, sent_at = NULL
                 WHERE alert.seq <= chat.read_to(alert.channel_id, alert.root_id, alert.user_id) OR alert.strength < excluded.strength
                RETURNING due_at""", message, onlyMentions, root, channel, onlyMentions, root, me, root, channel, channel, root, message, seq, SECONDS_TO_READ, channel).getValues(0, OffsetDateTime.class);
        new LinkedHashSet<>(due).forEach(when -> look(channel, when));
    }

    private void look(UUID channel, OffsetDateTime when) {
        jobs.addAt(KIND, new Look(Actor.current().requireCompany(), channel), when);
    }

    /** Works as the app itself: whoever wrote the message may have left since. */
    @Override
    public void run(Look look) {
        try (var ignored = Actor.enter(Actor.system(look.company()))) {
            transaction.executeWithoutResult(s -> send(look.channel()));
        }
    }

    private void send(UUID channel) {
        var due = db.fetch("""
                SELECT a.user_id, a.place_id, a.strength, coalesce((SELECT o.name FROM chat.bot o WHERE o.id = m.bot_id), u.name), c.kind, c.name,
                       chat.may_read(a.channel_id, a.user_id) AND m.deleted_at IS NULL AND a.seq > chat.read_to(a.channel_id, a.root_id, a.user_id)
                         AND coalesce(b.notify, 'MENTIONS') <> 'NOTHING' AND (b.muted_until IS NULL OR b.muted_until <= now()),
                       chat.quiet_until(p.quiet_from, p.quiet_to, p.time_zone, now()), a.root_id IS NOT NULL
                  FROM chat.alert a JOIN chat.message m ON m.company_id = a.company_id AND m.id = a.message_id JOIN platform.app_user u ON u.id = m.user_id
                  JOIN chat.channel c ON c.company_id = a.company_id AND c.id = a.channel_id
                  LEFT JOIN chat.member b ON b.company_id = a.company_id AND b.channel_id = a.channel_id AND b.user_id = a.user_id AND b.left_at IS NULL
                  LEFT JOIN chat.person p ON p.company_id = a.company_id AND p.user_id = a.user_id
                 WHERE a.channel_id = ?::uuid AND a.sent_at IS NULL AND a.due_at <= now() FOR UPDATE OF a SKIP LOCKED""", channel);
        for (var a : due) {
            var person = a.get(0, UUID.class);
            if (!a.get(6, Boolean.class)) {
                // Read already, or not wanted any more. Without the row, the next message can plan a new alert.
                db.execute("DELETE FROM chat.alert WHERE user_id = ?::uuid AND place_id = ?::uuid", person, a.get(1));
                continue;
            }
            var later = a.get(7, OffsetDateTime.class);
            if (later != null) {
                db.execute("UPDATE chat.alert SET due_at = ?::timestamptz WHERE user_id = ?::uuid AND place_id = ?::uuid", later, person, a.get(1));
                look(channel, later);
                continue;
            }
            boolean mentioned = a.get(2, Integer.class) == MENTIONED;
            var where = List.of("PUBLIC", "ANNOUNCEMENT").contains(a.get(4, String.class)) ? "#" + a.get(5, String.class) : a.get(4, String.class).equals("DIRECT") ? null : "a private chat";
            var text = a.get(3, String.class) + (mentioned ? " mentioned you" : a.get(8, Boolean.class) ? " answered in a thread" : where == null ? " wrote to you" : " wrote") + (where == null ? mentioned || a.get(8, Boolean.class) ? " in your chat" : "" : " in " + where);
            notifications.remind(mentioned ? Notifications.Kind.MENTION : Notifications.Kind.COMMENT, List.of(person), text, ChatTypes.CHANNEL, channel);
            db.execute("UPDATE chat.alert SET sent_at = now() WHERE user_id = ?::uuid AND place_id = ?::uuid", person, a.get(1));
            signals.person(Signals.Kind.ALERT, person);
        }
    }

    Quiet quiet() {
        var row = db.fetchOne("SELECT to_char(quiet_from, 'HH24:MI'), to_char(quiet_to, 'HH24:MI'), time_zone FROM chat.person WHERE user_id = ?::uuid", Actor.current().userId());
        return row == null ? new Quiet(null, null, null) : new Quiet(row.get(0, String.class), row.get(1, String.class), row.get(2, String.class));
    }

    @Transactional
    public void keep(Quiet next) {
        var me = ChatTypes.person().userId();
        boolean on = next.from() != null && !next.from().isBlank() && next.to() != null && !next.to().isBlank();
        if (next.timeZone() == null || !ZoneId.getAvailableZoneIds().contains(next.timeZone())) throw Problem.invalidField("timeZone", "Choose a time zone from the list.");
        if (on && time(next.from(), "from").equals(time(next.to(), "to"))) throw Problem.invalidField("to", "Choose an end that differs from the start.");
        db.execute("""
                INSERT INTO chat.person (company_id, user_id, quiet_from, quiet_to, time_zone) VALUES (platform.current_company(), ?::uuid, ?::time, ?::time, ?)
                ON CONFLICT (company_id, user_id) DO UPDATE SET quiet_from = excluded.quiet_from, quiet_to = excluded.quiet_to, time_zone = excluded.time_zone""", me, on ? next.from() : null, on ? next.to() : null, next.timeZone());
        // Alerts that wait follow the new hours.
        db.fetch("""
                UPDATE chat.alert a SET due_at = coalesce(chat.quiet_until(p.quiet_from, p.quiet_to, p.time_zone, now()), now()) FROM chat.person p
                 WHERE a.user_id = ?::uuid AND a.sent_at IS NULL AND p.company_id = a.company_id AND p.user_id = a.user_id RETURNING a.channel_id, a.due_at""", me)
                .forEach(r -> look(r.get(0, UUID.class), r.get(1, OffsetDateTime.class)));
        signals.person(Signals.Kind.LIST, me);
    }

    private static LocalTime time(String text, String field) {
        try {
            return LocalTime.parse(text);
        } catch (java.time.DateTimeException e) {
            throw Problem.invalidField(field, "Enter a time such as 22:00.");
        }
    }
}
