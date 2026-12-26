package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** How likely a risk is and how bad, before and with the controls, and every score it ever had. */
@Component
class Ratings {

    record Review(Integer chanceNow, Integer effectNow, String note) {}
    record Rating(int chance, int effect, int chanceNow, int effectNow, String level, String note, String person, OffsetDateTime at) {}
    /** @param proof the newest paper or picture that shows the control is used, or null; @param lastDone when its duty was done last */
    record ControlView(UUID id, String name, String kind, String works, String assignee, UUID proofId, String proof, OffsetDateTime proofAt, String proofBy, LocalDate lastDone, int late) {}
    record View(int before, String beforeLevel, int now, String level, List<ControlView> controls, List<Rating> ratings, boolean canReview) {}
    record Cell(int chance, int effect, String level, int count) {}
    record Map5(List<Cell> cells, int mediumFrom, int highFrom, int extremeFrom) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Settings settings;
    private final People people;
    private final Access access;

    Ratings(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Settings settings, People people, Access access) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.settings = settings;
        this.people = people;
        this.access = access;
    }

    void check(Draft d) {
        d.setIfEmpty("chanceNow", d.get("chance"));
        d.setIfEmpty("effectNow", d.get("effect"));
        d.setIfEmpty("answer", "REDUCE");
        d.setIfEmpty("reviewEvery", 6);
        int months = (Integer) d.get("reviewEvery");
        if (months < 1 || months > 60) d.problem("reviewEvery", "Enter between 1 and 60 months.");
        for (var f : List.of("chance", "effect", "chanceNow", "effectNow")) if (d.get(f) instanceof Integer n && (n < 1 || n > 5)) d.problem(f, "Enter 1 to 5.");
        if (!d.problems().isEmpty() || d.get("chance") == null || d.get("effect") == null) return;
        limits(d.values(), d::problem);
        var seen = new HashSet<Object>();
        var controls = d.lines("controls");
        for (int i = 0; i < controls.size(); i++) if (!seen.add(controls.get(i).get("controlId"))) d.problem("controls." + i + ".controlId", "This is in the list already.");
        if (!d.problems().isEmpty()) return;
        int score = (Integer) d.get("chanceNow") * (Integer) d.get("effectNow");
        d.set("score", score);
        d.set("level", settings.get().level(score));
        d.setIfEmpty("reviewOn", companies.get().today().plusMonths(months));
        if (d.isNew() && d.get("name") != null) d.set("number", numbers.next("RSK", companies.get().today()));
    }

    private static void limits(Map<String, Object> v, java.util.function.BiConsumer<String, String> problem) {
        boolean lower = false;
        for (var f : List.of("chance", "effect")) {
            int before = (Integer) v.get(f), now = (Integer) v.get(f + "Now");
            if (now > before) problem.accept(f + "Now", "Controls cannot make it worse. Raise the number before the controls instead.");
            lower |= now < before;
        }
        if (lower && !(v.get("controls") instanceof List<?> l && !l.isEmpty())) problem.accept("controls", "Say which controls make it lower.");
    }

    void saved(Rec r) {
        var last = db.fetchOne("SELECT chance, effect, chance_now, effect_now FROM risk.rating WHERE risk_id = ?::uuid ORDER BY rated_at DESC, id DESC LIMIT 1", r.id());
        if (last != null && last.get(0).equals(r.get("chance")) && last.get(1).equals(r.get("effect")) && last.get(2).equals(r.get("chanceNow")) && last.get(3).equals(r.get("effectNow"))) return;
        rate(r.id(), null);
    }

    private void rate(UUID risk, String note) {
        db.execute("INSERT INTO risk.rating (company_id, risk_id, chance, effect, chance_now, effect_now, level, note, rated_by) SELECT company_id, id, chance, effect, chance_now, effect_now, level, ?, ?::uuid FROM risk.risk WHERE id = ?::uuid", note, Actor.current().userId(), risk);
    }

    /** Someone looked at it again. This is written down also when nothing changed. @param r locked */
    void review(Rec r, Review v) {
        access.edit(RISK, r);
        if (v.note() == null || v.note().isBlank()) throw Problem.invalidField("note", "Say what you looked at.");
        for (var e : Duties.with("chanceNow", v.chanceNow(), "effectNow", v.effectNow()).entrySet()) if (!(e.getValue() instanceof Integer n) || n < 1 || n > 5) throw Problem.invalidField(e.getKey(), "Enter 1 to 5.");
        var values = new java.util.HashMap<>(r.values());
        values.put("chanceNow", v.chanceNow());
        values.put("effectNow", v.effectNow());
        limits(values, (field, message) -> { throw Problem.invalidField(field.equals("controls") ? "chanceNow" : field, message); });
        int score = v.chanceNow() * v.effectNow();
        // Without the usual line that a changed score leaves, as this one says more.
        db.execute("UPDATE risk.risk SET chance_now = ?, effect_now = ?, score = ?, level = ? WHERE id = ?::uuid", v.chanceNow(), v.effectNow(), score, settings.get().level(score), r.id());
        rate(r.id(), v.note().strip());
        records.getObject().set(RISK, r.id(), Map.of("reviewOn", companies.get().today().plusMonths((Integer) r.get("reviewEvery"))), "reviewed, now " + v.chanceNow() + " × " + v.effectNow() + " = " + score);
    }

    View view(Rec r) {
        int before = (Integer) r.get("chance") * (Integer) r.get("effect");
        var controls = db.resultQuery("""
                SELECT c.id, c.name, c.kind, c.works, u.name, p.id, p.name, p.added_at, p.person,
                       (SELECT max((t.done_at AT TIME ZONE ?)::date) FROM risk.task t JOIN risk.duty d ON d.id = t.duty_id WHERE d.control_id = c.id AND t.state = 'DONE'),
                       (SELECT count(*) FROM risk.task t JOIN risk.duty d ON d.id = t.duty_id WHERE d.control_id = c.id AND t.state = 'OPEN' AND t.due_on < ?::date)
                  FROM risk.risk_control l JOIN risk.control c ON c.id = l.control_id LEFT JOIN platform.app_user u ON u.id = c.assignee_id
                  LEFT JOIN LATERAL (SELECT f.id, f.name, f.added_at, a.name AS person FROM risk.proof f JOIN platform.app_user a ON a.id = f.added_by
                       WHERE (f.record_type = 'risk.control' AND f.record_id = c.id)
                          OR (f.record_type = 'risk.task' AND f.record_id IN (SELECT t.id FROM risk.task t JOIN risk.duty d ON d.id = t.duty_id WHERE d.control_id = c.id))
                          OR (f.record_type = 'risk.inspection' AND f.record_id IN (SELECT i.id FROM risk.inspection i JOIN risk.task t ON t.id = i.task_id JOIN risk.duty d ON d.id = t.duty_id WHERE d.control_id = c.id))
                       ORDER BY f.added_at DESC, f.id DESC LIMIT 1) p ON true
                 WHERE l.parent_id = ?::uuid ORDER BY l.position""", companies.get().timeZone().getId(), companies.get().today(), r.id())
                .fetch(c -> new ControlView(c.get(0, UUID.class), c.get(1, String.class), c.get(2, String.class), c.get(3, String.class), c.get(4, String.class), c.get(5, UUID.class), c.get(6, String.class), c.get(7, OffsetDateTime.class), c.get(8, String.class), c.get(9, LocalDate.class), c.get(10, Integer.class)));
        var ratings = db.resultQuery("SELECT t.chance, t.effect, t.chance_now, t.effect_now, t.level, t.note, u.name, t.rated_at FROM risk.rating t LEFT JOIN platform.app_user u ON u.id = t.rated_by WHERE t.risk_id = ?::uuid ORDER BY t.rated_at DESC, t.id DESC LIMIT 50", r.id())
                .fetch(t -> new Rating(t.get(0, Integer.class), t.get(1, Integer.class), t.get(2, Integer.class), t.get(3, Integer.class), t.get(4, String.class), t.get(5, String.class), t.get(6, String.class), t.get(7, OffsetDateTime.class)));
        return new View(before, settings.get().level(before), (Integer) r.get("score"), r.text("level"), controls, ratings, !r.archived() && Actor.current().can(RISK + ".edit"));
    }

    /** All 25 squares with the number of risks this person may see. */
    Map5 map(boolean beforeControls) {
        var limit = access.limit(RISK + ".view");
        var suffix = beforeControls ? "" : "_now";
        var counts = db.fetch("SELECT t.chance" + suffix + ", t.effect" + suffix + ", count(*) FROM risk.risk t WHERE t.archived_at IS NULL" + limit.sql() + " GROUP BY 1, 2", limit.values().toArray());
        var s = settings.get();
        var cells = new java.util.ArrayList<Cell>();
        for (int effect = 5; effect >= 1; effect--) for (int chance = 1; chance <= 5; chance++) {
            int c = chance, e = effect;
            cells.add(new Cell(c, e, s.level(c * e), counts.stream().filter(r -> r.get(0).equals(c) && r.get(1).equals(e)).mapToInt(r -> r.get(2, Integer.class)).sum()));
        }
        return new Map5(cells, s.mediumFrom(), s.highFrom(), s.extremeFrom());
    }

    void daily(LocalDate today) {
        for (var r : db.fetch("SELECT id, name, assignee_id, review_on FROM risk.risk WHERE archived_at IS NULL AND review_on <= ?::date ORDER BY id", today))
            if (people.first(r.get(0, UUID.class), "REVIEW", r.get(3, LocalDate.class))) people.remind(r.get(2) == null ? people.holders(RISK + ".create") : List.of(r.get(2, UUID.class)), "Look at this risk again: " + r.get(1), RISK, r.get(0, UUID.class));
        for (var r : db.fetch("SELECT id, name, assignee_id, review_on FROM risk.requirement WHERE archived_at IS NULL AND assignee_id IS NOT NULL AND review_on <= ?::date ORDER BY id", today))
            if (people.first(r.get(0, UUID.class), "REVIEW", r.get(3, LocalDate.class))) people.remind(List.of(r.get(2, UUID.class)), "See whether we still meet this: " + r.get(1), REQUIREMENT, r.get(0, UUID.class));
    }
}
