package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class Settings {

    /** @param address where customers write to, or null while email is not set up */
    record All(String address, UUID queueId, String queueName, boolean formOpen, boolean articlesOpen, boolean confirm, boolean survey, int warnPercent, int escalatePercent, boolean chatOpen, boolean communityOpen) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final History history;
    private final Company.Current companies;

    Settings(DSLContext db, ObjectProvider<Records> records, History history, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.history = history;
        this.companies = companies;
    }

    All get() {
        var found = db.resultQuery("""
                SELECT s.address, s.queue_id, q.name, s.form_open, s.articles_open, s.confirm, s.survey, s.warn_percent, s.escalate_percent, s.chat_open, s.community_open
                  FROM helpdesk.settings s LEFT JOIN helpdesk.queue q ON q.id = s.queue_id""").fetchOne(r -> new All(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class),
                r.get(3, Boolean.class), r.get(4, Boolean.class), r.get(5, Boolean.class), r.get(6, Boolean.class), r.get(7, Integer.class), r.get(8, Integer.class), r.get(9, Boolean.class), r.get(10, Boolean.class)));
        return found != null ? found : new All(null, null, null, false, false, true, true, 75, 90, false, false);
    }

    void save(All s) {
        var address = s.address() == null || s.address().isBlank() ? null : s.address().strip().toLowerCase(Locale.ROOT);
        // The part before the @ also has to hold the ticket's token, and mail allows 64 characters there.
        if (address != null && !address.matches("[a-z0-9._-]{1,18}@[a-z0-9-]+(\\.[a-z0-9-]+)+")) throw Problem.invalidField("address", "Use an address like help@example.com, with at most 18 letters before the @.");
        if (s.warnPercent() < 1 || s.warnPercent() > 99) throw Problem.invalidField("warnPercent", "Use between 1 and 99.");
        if (s.escalatePercent() < s.warnPercent() || s.escalatePercent() > 99) throw Problem.invalidField("escalatePercent", "Use between the first warning and 99.");
        if (s.queueId() != null && db.fetchOne("SELECT 1 FROM helpdesk.queue WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", s.queueId()) == null) throw Problem.invalidField("queueId", "Choose one from the list.");
        db.execute("""
                INSERT INTO helpdesk.settings (company_id, address, queue_id, form_open, articles_open, confirm, survey, warn_percent, escalate_percent, chat_open, community_open) VALUES (?::uuid, ?, ?::uuid, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET address = excluded.address, queue_id = excluded.queue_id, form_open = excluded.form_open, articles_open = excluded.articles_open,
                  confirm = excluded.confirm, survey = excluded.survey, warn_percent = excluded.warn_percent, escalate_percent = excluded.escalate_percent, chat_open = excluded.chat_open, community_open = excluded.community_open
                """, Actor.current().requireCompany(), address, s.queueId(), s.formOpen(), s.articlesOpen(), s.confirm(), s.survey(), s.warnPercent(), s.escalatePercent(), s.chatOpen(), s.communityOpen());
        history.add("company", Actor.current().companyId(), "changed help desk settings");
    }

    /** Working hours, targets, a team and a queue to begin with, so the first ticket already has a target. */
    void start() {
        if (db.fetchOne("SELECT 1 FROM helpdesk.queue LIMIT 1") != null) throw Problem.conflict("You already have a queue.");
        var now = get();
        var queue = Actor.withModuleRights(() -> {
            var days = new ArrayList<Map<String, Object>>();
            // Where the weekend is Friday and Saturday, the week starts on Sunday.
            for (var day : companies.get().countryCode().equals("BD") ? List.of("SUNDAY", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY") : List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY")) days.add(Map.of("day", day, "opens", "09:00", "closes", "17:00"));
            var hours = records.getObject().create(WORKING_HOURS, Map.of("name", "Office hours", "days", days));
            var target = records.getObject().create(SERVICE_TARGET, Map.of("name", "Standard", "workingHoursId", hours, "goals", List.of(
                    Map.of("priority", "URGENT", "firstReplyHours", 1, "solutionHours", 8), Map.of("priority", "HIGH", "firstReplyHours", 2, "solutionHours", 16),
                    Map.of("priority", "NORMAL", "firstReplyHours", 4, "solutionHours", 24), Map.of("priority", "LOW", "firstReplyHours", 8, "solutionHours", 40))));
            var me = Actor.current().userId();
            var team = records.getObject().create(TEAM, me == null ? Map.of("name", "Support") : Map.of("name", "Support", "leadId", me, "members", List.of(Map.of("memberId", me))));
            return records.getObject().create(QUEUE, Map.of("name", "Support", "teamId", team, "assignBy", "TURN", "serviceTargetId", target, "inForm", true));
        });
        save(new All(now.address(), queue, null, now.formOpen(), now.articlesOpen(), now.confirm(), now.survey(), now.warnPercent(), now.escalatePercent(), now.chatOpen(), now.communityOpen()));
    }
}
