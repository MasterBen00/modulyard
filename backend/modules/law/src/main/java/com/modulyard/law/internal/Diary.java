package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;
import static com.modulyard.law.Law.RULE;
import static com.modulyard.law.internal.Access.*;
import static com.modulyard.law.internal.LawTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.DayOfWeek;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class Diary {
    record DateForm(String kind, String name, LocalDate dueOn, LocalTime atTime, String court, String place, String people,
                    UUID ruleId, LocalDate startsOn, Integer warningDays, boolean critical, boolean shared) {}
    record Week(LocalDate from, LocalDate to, List<Map<String, Object>> dates) {}
    private static final String FIELDS = """
            d.id, d.matter_id AS "matterId", d.kind, d.number, d.name, d.due_on AS "dueOn", d.at_time AS "atTime",
            d.court, d.place, d.people, d.state, d.critical, d.confirmed_at AS "confirmedAt", d.reason, d.shared,
            d.starts_on AS "startsOn", d.warning_on AS "warningOn", d.added_by AS "addedBy"
            """;

    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Access access;
    private final Numbers numbers;
    private final History history;

    Diary(DSLContext db, Company.Current companies, Settings settings, Access access, Numbers numbers, History history) {
        this.db = db; this.companies = companies; this.settings = settings; this.access = access; this.numbers = numbers; this.history = history;
    }

    UUID add(UUID matter, DateForm form) {
        var m = access.matter(matter, WORK, true);
        active(m);
        if (!"DEADLINE".equals(form.kind()) && !"HEARING".equals(form.kind())) throw Problem.invalidField("kind", "Choose a deadline or a hearing.");
        boolean hearing = form.kind().equals("HEARING");
        if (hearing && form.ruleId() != null) throw Problem.invalidField("ruleId", "Choose the hearing date.");
        if (form.ruleId() != null) Actor.current().require(RULE + ".view");
        var rule = form.ruleId() == null ? null : db.fetchOptional("SELECT name, days, working, warning_days, critical FROM law.deadline_rule WHERE id = ?::uuid AND archived_at IS NULL", form.ruleId())
                .orElseThrow(() -> Problem.invalidField("ruleId", "Choose a deadline rule."));
        var day = form.dueOn();
        var name = text("name", form.name() == null && rule != null ? rule.get("name", String.class) : form.name(), 240, true);
        var today = companies.get().today();
        int warning = form.warningDays() == null ? rule == null ? 3 : rule.get("warning_days", Integer.class) : form.warningDays();
        if (warning < 0 || warning > 90) throw Problem.invalidField("warningDays", "Enter a number from 0 to 90.");
        if (rule != null) {
            checkDay("startsOn", form.startsOn());
            day = after(form.startsOn(), rule.get("days", Integer.class), rule.get("working", Boolean.class), settings.get());
        }
        checkDay("dueOn", day);
        if (hearing && form.atTime() == null) throw Problem.invalidField("atTime", "Enter the hearing time.");
        var court = text("court", form.court() == null ? m.get("court", String.class) : form.court(), 240, hearing);
        var place = text("place", form.place(), 240, hearing);
        var people = text("people", form.people(), 1000, false);
        var id = db.fetchSingle("""
                INSERT INTO law.diary (company_id, matter_id, kind, number, name, due_on, at_time, court, place, people,
                    rule_id, starts_on, warning_on, critical, shared, added_by)
                VALUES (platform.current_company(), ?::uuid, ?, ?, ?, ?::date, ?::time, ?, ?, ?, ?::uuid, ?::date, ?::date, ?, ?, ?::uuid) RETURNING id
                """, matter, form.kind(), hearing ? numbers.next("HRG", today) : null, name, day, form.atTime(), court, place, people, form.ruleId(),
                form.startsOn(), day.minusDays(warning), form.critical() || rule != null && rule.get("critical", Boolean.class), form.shared(), person()).get(0, UUID.class);
        history.add(MATTER, matter, hearing ? "hearing added" : "deadline added");
        return id;
    }

    private static void checkDay(String field, LocalDate day) {
        if (day == null || day.getYear() < 1900 || day.getYear() > 9999) throw Problem.invalidField(field, "Choose a valid date.");
    }

    static LocalDate after(LocalDate start, int days, boolean working, Settings.Values values) {
        if (!working) return start.plusDays(days);
        var cursor = start;
        for (int left = days; left > 0;) {
            cursor = cursor.plusDays(1);
            if (values.workDays().contains(cursor.getDayOfWeek().getValue()) && !values.holidays().contains(cursor)) left--;
        }
        return cursor;
    }

    void step(UUID matter, UUID id, String step, String reason) {
        access.matter(matter, "confirm".equals(step) ? CONFIRM : WORK, true);
        var row = db.fetchOptional("SELECT state, critical, added_by, confirmed_by FROM law.diary WHERE matter_id = ?::uuid AND id = ?::uuid FOR UPDATE", matter, id)
                .orElseThrow(Problem::notFound);
        if (!"OPEN".equals(row.get(0, String.class))) throw Problem.conflict("This date has already been finished or withdrawn.");
        var who = person();
        if ("confirm".equals(step)) {
            if (!row.get(1, Boolean.class) || row.get(3) != null) throw Problem.conflict("This date does not need confirmation.");
            if (who.equals(row.get(2, UUID.class))) throw Problem.notAllowed("A second person must confirm this date.");
            db.execute("UPDATE law.diary SET confirmed_by = ?::uuid, confirmed_at = now() WHERE id = ?::uuid", who, id);
        } else {
            if (!List.of("done", "withdraw").contains(step)) throw Problem.notFound();
            if ("done".equals(step) && row.get(1, Boolean.class) && row.get(3) == null) throw Problem.conflict("Ask a second person to confirm this date first.");
            var words = text("reason", reason, 2000, true);
            db.execute("UPDATE law.diary SET state = ?, ended_by = ?::uuid, ended_at = now(), reason = ? WHERE id = ?::uuid", step.equals("done") ? "DONE" : "WITHDRAWN", who, words, id);
        }
        history.add(MATTER, matter, "date " + switch (step) { case "confirm" -> "confirmed"; case "done" -> "done"; default -> "withdrawn"; });
    }

    List<Map<String, Object>> forMatter(UUID matter) {
        return db.fetch("SELECT " + FIELDS + " FROM law.diary d WHERE d.matter_id = ?::uuid ORDER BY d.due_on, d.at_time, d.id", matter).map(Rows::plain);
    }

    Week week(LocalDate day) {
        var actor = Actor.current();
        var scope = com.modulyard.platform.records.RecordScope.forOwner("m", actor.require(VIEW), actor.userId());
        var date = day == null ? companies.get().today() : day;
        checkDay("day", date);
        var from = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var to = from.plusDays(6);
        var params = new java.util.ArrayList<Object>(List.of(from, to));
        params.addAll(scope.parameters());
        return new Week(from, to, db.fetch("SELECT " + FIELDS + """
                , m.name AS matter, m.number AS "matterNumber" FROM law.diary d JOIN law.matter m ON m.id = d.matter_id
                WHERE m.archived_at IS NULL AND d.state <> 'WITHDRAWN' AND d.due_on BETWEEN ?::date AND ?::date
                """ + scope.sql() + " ORDER BY d.due_on, d.at_time, d.id", params.toArray()).map(Rows::plain));
    }
}
