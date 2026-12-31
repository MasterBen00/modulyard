package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Calls, meetings, emails and notes, and the one timeline that shows them with everything else. */
@Component
class Activities {

    /**
     * @param kind CALL, MEETING, EMAIL, NOTE, COMMENT, TASK or STAGE
     * @param at for sorting; @param time "14:30", or null when only the day is known
     * @param activity the id when it is an activity, and task when it is a task
     */
    /** @param mayFinish the person may mark this planned activity as done; a role can cover only their own */
    record Moment(String kind, String title, String text, String person, OffsetDateTime at, LocalDate date, String time, Integer minutes, String place, boolean done, UUID activity, UUID task, boolean mayFinish) {}
    record Timeline(List<Moment> planned, List<Moment> past, boolean more) {}

    private static final int MOST = 100;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Notifications notifications;
    private final Company.Current companies;

    private final Scores scores;

    Activities(DSLContext db, ObjectProvider<Records> records, Notifications notifications, Company.Current companies, Scores scores) {
        this.scores = scores;
        this.db = db;
        this.records = records;
        this.notifications = notifications;
        this.companies = companies;
    }

    void check(Draft draft) {
        var today = companies.get().today();
        draft.setIfEmpty("date", today);
        if (draft.yes("done") && draft.date("date").isAfter(today)) draft.problem("done", "This day is still to come, so it is not done yet.");
        if (draft.get("time") != null) {
            var time = draft.text("time").matches("\\d:\\d\\d") ? "0" + draft.text("time") : draft.text("time");
            if (time.matches("([01]\\d|2[0-3]):[0-5]\\d")) draft.set("time", time);
            else draft.problem("time", "Write the time like 14:30.");
        }
        var minutes = (Integer) draft.get("minutes");
        if (minutes != null && (minutes < 1 || minutes > 1440)) draft.problem("minutes", "Use between 1 and 1440.");
        if (draft.get("contactId") == null && draft.get("dealId") != null) {
            var deal = db.fetchOne("SELECT coalesce(person_id, contact_id) FROM crm.deal WHERE id = ?::uuid", draft.link("dealId"));
            if (deal != null) draft.set("contactId", deal.get(0, UUID.class));
        }
        if (draft.get("leadId") == null && draft.get("dealId") == null && draft.get("contactId") == null) draft.problem("dealId", "Choose the deal, lead or contact this is about.");
    }

    void saved(Rec activity) {
        if (activity.link("leadId") != null) scores.count(activity.link("leadId"), null);
        if (activity.version() == 1 && !activity.yes("done") && activity.link("ownerId") != null) notifications.send(Notifications.Kind.ALERT, List.of(activity.link("ownerId")), "Planned for you: " + activity.text("name"), ACTIVITY, activity.id());
    }

    void done(Rec activity) {
        var today = companies.get().today();
        var values = new java.util.HashMap<String, Object>(java.util.Map.of("done", true));
        if (activity.date("date").isAfter(today)) values.put("date", today);
        records.getObject().set(ACTIVITY, activity.id(), values, "done");
        if (activity.link("leadId") != null) scores.count(activity.link("leadId"), null);
    }

    /** What happened with a lead or deal, and what is planned. A deal also shows its lead's part. */
    Timeline timeline(String type, UUID id) {
        if (!type.equals(LEAD) && !type.equals(DEAL)) throw Problem.notFound();
        var record = records.getObject().get(type, id);
        var actor = Actor.current();
        var zone = companies.get().timeZone().getId();
        var lead = type.equals(LEAD) ? id : record.link("leadId");
        // Comments and tasks of the lead are for people who may open the lead.
        if (lead != null && type.equals(DEAL) && !canOpen(lead)) lead = null;
        var deal = type.equals(DEAL) ? id : null;
        var all = db.resultQuery("""
                WITH mine AS (SELECT ?::uuid AS lead, ?::uuid AS deal, ?::text AS zone, ?::uuid AS me),
                     parts AS (
                SELECT a.kind, coalesce(CASE WHEN e.user_id = m.me OR e.share <> 'NOTHING' THEN e.subject END, a.name) AS title, coalesce(CASE WHEN e.user_id = m.me OR e.share = 'ALL' THEN e.text END, a.note) AS text, u.name AS person, CASE WHEN a.time IS NULL AND a.done AND (a.created_at AT TIME ZONE m.zone)::date = a.date THEN a.created_at ELSE (a.date + coalesce(a.time, '00:00')::time) AT TIME ZONE m.zone END AS at,
                       a.date AS date, a.time AS time, a.minutes, a.place, a.done, a.id AS activity, NULL::uuid AS task
                  FROM crm.activity a CROSS JOIN mine m LEFT JOIN crm.own_email e ON e.activity_id = a.id LEFT JOIN platform.app_user u ON u.id = a.owner_id WHERE ? AND a.archived_at IS NULL AND (a.deal_id = m.deal OR a.lead_id = m.lead)
                UNION ALL
                SELECT 'COMMENT', NULL, c.text, coalesce(u.name, c.guest), c.created_at, NULL, NULL, NULL, NULL, true, NULL, NULL
                  FROM platform.record_comment c CROSS JOIN mine m LEFT JOIN platform.app_user u ON u.id = c.user_id WHERE c.deleted_at IS NULL AND (c.record_type = 'crm.deal' AND c.record_id = m.deal OR c.record_type = 'crm.lead' AND c.record_id = m.lead)
                UNION ALL
                SELECT 'TASK', k.title, NULL, u.name, coalesce(k.done_at, k.due_on::timestamp AT TIME ZONE m.zone, k.created_at), k.due_on, NULL, NULL, NULL, k.done_at IS NOT NULL, NULL, k.id
                  FROM platform.record_task k CROSS JOIN mine m JOIN platform.app_user u ON u.id = k.assignee_id WHERE k.record_type = 'crm.deal' AND k.record_id = m.deal OR k.record_type = 'crm.lead' AND k.record_id = m.lead
                UNION ALL
                SELECT 'STAGE', s.label, NULL, u.name, v.entered_at, NULL, NULL, NULL, NULL, true, NULL, NULL
                  FROM crm.stage_visit v CROSS JOIN mine m JOIN crm.stage s ON s.id = v.stage_id LEFT JOIN platform.app_user u ON u.id = v.user_id WHERE v.deal_id = m.deal)
                SELECT * FROM (SELECT *, row_number() OVER (PARTITION BY done ORDER BY CASE WHEN done THEN at END DESC, at) AS nth FROM parts) p WHERE nth <= ? ORDER BY nth""", lead, deal, zone, actor.userId(), actor.can(ACTIVITY + ".view"), MOST + 1)
                .fetch(r -> new Moment(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, LocalDate.class), r.get(6, String.class), r.get(7, Integer.class), r.get(8, String.class),
                        r.get(9, Boolean.class), r.get(10, UUID.class), r.get(11, UUID.class), !r.get(9, Boolean.class) && r.get(10) != null && actor.can(ACTIVITY + ".edit") && records.getObject().reaches(ACTIVITY, r.get(10, UUID.class), ".edit")));
        var planned = new ArrayList<Moment>();
        var past = new ArrayList<Moment>();
        for (var moment : all) (moment.done() ? past : planned).add(moment);
        return new Timeline(planned.stream().limit(MOST).toList(), past.stream().limit(MOST).toList(), planned.size() > MOST || past.size() > MOST);
    }

    private boolean canOpen(UUID lead) {
        try {
            records.getObject().get(LEAD, lead);
            return true;
        } catch (Problem hidden) {
            return false;
        }
    }
}
