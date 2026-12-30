package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;
import static com.modulyard.gym.internal.Members.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Programmes, the plan of each member, what they did, and what comes next. */
@Component
class Training {

    static final String WORK = "gym.train.work", EVERY = "gym.train.all";
    /** What somebody could lift once, estimated from up to 12 repetitions with the formula of Epley. For lines called l. */
    static final String ONCE = "CASE WHEN l.weight > 0 AND l.reps BETWEEN 1 AND 12 AND NOT l.warm_up THEN CASE WHEN l.reps = 1 THEN l.weight ELSE l.weight * (1 + l.reps / 30.0) END END";

    /** One set of one exercise. */
    record Set(BigDecimal weight, Integer reps, Integer seconds, BigDecimal distance) {}
    /** @param weight what we suggest for today; @param why why it is more than last time, or null; @param best the best single set so far */
    record Task(UUID exercise, String name, String kind, String muscle, UUID photo, String video, String about, String mistakes, String instead, int sets, String reps, Integer rest, String note, BigDecimal weight, String why, List<Set> last, LocalDate lastOn, BigDecimal best) {}
    /** @param next the day that comes next; @param week which week of the plan it is */
    record Session(UUID plan, String name, String about, LocalDate endsOn, int week, int weeks, List<String> days, String next, String day, List<Task> tasks) {}
    record Did(UUID exercise, BigDecimal weight, Integer reps, Integer seconds, BigDecimal distance, boolean warmUp) {}
    record Log(UUID request, String day, LocalDate date, Integer minutes, Integer feeling, String text, List<Did> sets) {}
    record Saved(UUID id, String bests, List<String> goals) {}
    record Point(LocalDate date, BigDecimal weight, Integer reps, BigDecimal once, Integer seconds, BigDecimal distance, BigDecimal volume) {}
    record Used(UUID exercise, String name, String kind, int times, LocalDate last) {}
    record Muscle(String muscle, int sets) {}
    record Place(int place, UUID member, String name, BigDecimal score, Integer percent) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Members members;
    private final Settings settings;

    Training(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Members members, Settings settings) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.members = members;
        this.settings = settings;
    }

    /** Trainers write for the members they look after. A system actor works for the member's own page. */
    boolean trains(UUID member) {
        var me = Actor.current();
        if (me.can(EVERY)) return true;
        return me.can(WORK) && me.userId() != null && db.fetchOne("SELECT 1 FROM gym.member WHERE id = ?::uuid AND (trainer_id = ?::uuid OR owner_id = ?::uuid) LIMIT 1", member, me.userId(), me.userId()) != null;
    }

    // ---- programmes and plans

    private static void lines(Draft d) {
        if (d.lines("lines").isEmpty()) d.problem("lines", "Add at least one exercise.");
        for (int i = 0; i < d.lines("lines").size(); i++) {
            var l = d.lines("lines").get(i);
            if (l.get("day") instanceof String s) l.put("day", s.strip());
            if (l.get("sets") instanceof Integer n && (n < 1 || n > 30)) d.problem("lines." + i + ".sets", "Use 1 to 30.");
            if (l.get("rest") instanceof Integer n && (n < 0 || n > 3600)) d.problem("lines." + i + ".rest", "Use 0 to 3600.");
            for (var f : List.of("step", "weight")) if (l.get(f) instanceof BigDecimal n && n.signum() < 0) d.problem("lines." + i + "." + f, "Use 0 or more.");
            if (l.get("reps") instanceof String s && s.length() > 40) d.problem("lines." + i + ".reps", "Use up to 40 characters.");
        }
    }
    void checkProgramme(Draft d) {
        if (d.get("weeks") instanceof Integer n && (n < 1 || n > 104)) d.problem("weeks", "Use 1 to 104.");
        lines(d);
    }
    void checkPlan(Draft d) {
        d.setIfEmpty("startsOn", companies.get().today());
        d.setIfEmpty("state", "ACTIVE");
        var member = d.link("memberId");
        if (member == null) return;
        if (!trains(member) && !Actor.current().everything()) d.problem("memberId", "You can make plans only for members you train.");
        var p = d.link("programmeId") == null ? null : db.fetchSingle("SELECT name, weeks, about FROM gym.programme WHERE id = ?::uuid", d.link("programmeId"));
        if (d.isNew() && p != null && d.lines("lines").isEmpty()) {
            var copy = new ArrayList<Map<String, Object>>();
            for (var l : records.getObject().get(PROGRAMME, d.link("programmeId")).lines("lines")) copy.add(with("day", l.get("day"), "exerciseId", l.get("exerciseId"), "sets", l.get("sets"), "reps", l.get("reps"), "rest", l.get("rest"), "step", l.get("step"), "note", l.get("note")));
            d.set("lines", copy);
            d.setIfEmpty("about", p.get(2));
        }
        if (d.get("endsOn") == null) d.set("endsOn", d.date("startsOn").plusWeeks(p == null ? 8 : p.get(1, Integer.class)).minusDays(1));
        if (d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        if (Members.blank(d.text("name")) == null) d.set("name", (p == null ? "Plan" : p.get(0)) + " for " + members.nameOf(member));
        lines(d);
        if (!d.problems().isEmpty() || !d.text("state").equals("ACTIVE")) return;
        // The plan before this one is finished, because a member follows one at a time.
        for (var old : db.fetch("SELECT id FROM gym.plan WHERE member_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid", member, d.isNew() ? null : d.before().id()).getValues(0, UUID.class)) records.getObject().set(PLAN, old, with("state", "DONE"), "finished, a new plan began");
    }

    /** Which day of the plan comes next: the one after the last workout, or the first. */
    private String next(UUID plan, List<String> days) {
        var last = db.fetchOne("SELECT day FROM gym.workout WHERE plan_id = ?::uuid AND archived_at IS NULL AND day IS NOT NULL ORDER BY date DESC, id DESC LIMIT 1", plan);
        int at = last == null ? -1 : days.indexOf(last.get(0, String.class));
        return days.isEmpty() ? null : days.get((at + 1) % days.size());
    }
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    /** The highest number in a text such as "8-12", or null. */
    static Integer most(String reps) {
        Integer most = null;
        if (reps != null) for (var m = NUMBER.matcher(reps); m.find();) if (m.group().length() < 6) most = Math.max(most == null ? 0 : most, Integer.parseInt(m.group()));
        return most;
    }

    /** What a member does today, with the weights of the last time and what we suggest now. Null without a plan. */
    Session session(UUID member, String asked) {
        var p = db.fetchOne("SELECT id, name, about, starts_on, ends_on FROM gym.plan WHERE member_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", member);
        if (p == null) return null;
        var id = p.get(0, UUID.class);
        var lines = db.fetch("SELECT l.day, l.sets, l.reps, l.weight, l.rest, l.step, l.note, e.id, e.name, e.kind, e.muscle, e.photo, e.video, e.about, e.mistakes, i.name FROM gym.plan_line l JOIN gym.exercise e ON e.id = l.exercise_id LEFT JOIN gym.exercise i ON i.id = e.instead_id WHERE l.parent_id = ?::uuid ORDER BY l.position", id);
        var days = new ArrayList<>(new LinkedHashSet<>(lines.getValues(0, String.class)));
        var next = next(id, days);
        var day = days.contains(asked) ? asked : next;
        var tasks = new ArrayList<Task>();
        for (var l : lines) {
            if (!l.get(0).equals(day)) continue;
            var exercise = l.get(7, UUID.class);
            var kind = l.get(9, String.class);
            var before = db.fetchOne("SELECT w.id, w.date FROM gym.workout w WHERE w.member_id = ?::uuid AND w.archived_at IS NULL AND EXISTS (SELECT 1 FROM gym.workout_line x WHERE x.parent_id = w.id AND x.exercise_id = ?::uuid AND NOT x.warm_up) ORDER BY w.date DESC, w.id DESC LIMIT 1", member, exercise);
            var last = before == null ? List.<Set>of() : db.fetch("SELECT weight, reps, seconds, distance FROM gym.workout_line WHERE parent_id = ?::uuid AND exercise_id = ?::uuid AND NOT warm_up ORDER BY position", before.get(0), exercise).map(r -> new Set(r.get(0, BigDecimal.class), r.get(1, Integer.class), r.get(2, Integer.class), r.get(3, BigDecimal.class)));
            BigDecimal weight = l.get(3, BigDecimal.class);
            String why = null;
            if (kind.equals("WEIGHT") && !last.isEmpty()) {
                var top = last.stream().map(Set::weight).filter(java.util.Objects::nonNull).max(BigDecimal::compareTo).orElse(null);
                if (top != null) weight = top;
                var goal = most(l.get(2, String.class));
                var step = l.get(5, BigDecimal.class);
                // More weight once every set reached the highest number with the same weight.
                if (top != null && goal != null && step != null && step.signum() > 0 && last.size() >= l.get(1, Integer.class) && last.stream().allMatch(s -> s.weight() != null && s.weight().compareTo(top) == 0 && s.reps() != null && s.reps() >= goal)) {
                    weight = top.add(step);
                    why = "All sets reached " + goal + " last time, so it is " + Members.plain(step) + " " + settings.get().weight() + " more today.";
                }
            }
            tasks.add(new Task(exercise, l.get(8, String.class), kind, l.get(10, String.class), l.get(11, UUID.class), l.get(12, String.class), l.get(13, String.class), l.get(14, String.class), l.get(15, String.class), l.get(1, Integer.class), l.get(2, String.class), l.get(4, Integer.class), l.get(6, String.class), weight, why, last, before == null ? null : before.get(1, LocalDate.class), best(member, exercise, kind, null)));
        }
        var from = p.get(3, LocalDate.class);
        var to = p.get(4, LocalDate.class);
        int weeks = (int) Math.max(1, Math.ceilDiv(java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1, 7));
        return new Session(id, p.get(1, String.class), p.get(2, String.class), to, (int) Math.clamp(Math.floorDiv(java.time.temporal.ChronoUnit.DAYS.between(from, companies.get().today()), 7) + 1, 1, weeks), weeks, days, next, day, tasks);
    }

    // ---- workouts

    /** The best single set so far: the most weight they could lift once, the most repetitions, the longest time or distance. */
    private BigDecimal best(UUID member, UUID exercise, String kind, UUID not) {
        var what = switch (kind) { case "WEIGHT" -> ONCE; case "BODY" -> "l.reps"; case "TIME" -> "l.seconds"; default -> "l.distance"; };
        var best = db.fetchSingle("SELECT max(" + what + ") FROM gym.workout_line l JOIN gym.workout w ON w.id = l.parent_id WHERE w.member_id = ?::uuid AND w.archived_at IS NULL AND l.exercise_id = ?::uuid AND NOT l.warm_up AND w.id IS DISTINCT FROM ?::uuid", member, exercise, not).get(0, BigDecimal.class);
        return best == null ? null : best.setScale(1, RoundingMode.HALF_UP);
    }
    private static BigDecimal score(String kind, Map<String, Object> l) {
        return switch (kind) {
            case "WEIGHT" -> l.get("weight") instanceof BigDecimal w && w.signum() > 0 && l.get("reps") instanceof Integer r && r >= 1 && r <= 12 ? (r == 1 ? w : w.multiply(BigDecimal.valueOf(30 + r)).divide(BigDecimal.valueOf(30), 1, RoundingMode.HALF_UP)).setScale(1, RoundingMode.HALF_UP) : null;
            case "BODY" -> l.get("reps") instanceof Integer r ? BigDecimal.valueOf(r) : null;
            case "TIME" -> l.get("seconds") instanceof Integer s ? BigDecimal.valueOf(s) : null;
            default -> (BigDecimal) l.get("distance");
        };
    }

    void checkWorkout(Draft d) {
        d.setIfEmpty("date", companies.get().today());
        var member = d.link("memberId");
        if (member == null) return;
        if (!trains(member) && !Actor.current().everything()) d.problem("memberId", "You can write only for members you train.");
        if (d.date("date").isAfter(companies.get().today())) d.problem("date", "This day has not come yet.");
        if (d.get("minutes") instanceof Integer n && (n < 1 || n > 1440)) d.problem("minutes", "Use 1 to 1440.");
        if (d.lines("lines").isEmpty()) d.problem("lines", "Write down at least one set.");
        BigDecimal volume = BigDecimal.ZERO, distance = BigDecimal.ZERO;
        var kinds = new LinkedHashMap<UUID, String[]>();
        var tops = new LinkedHashMap<UUID, Map<String, Object>>();
        for (int i = 0; i < d.lines("lines").size(); i++) {
            var l = d.lines("lines").get(i);
            if (!(l.get("exerciseId") instanceof UUID e)) continue;
            var x = kinds.computeIfAbsent(e, k -> { var r = db.fetchSingle("SELECT kind, name FROM gym.exercise WHERE id = ?::uuid", k); return new String[] {r.get(0, String.class), r.get(1, String.class)}; });
            var at = "lines." + i + ".";
            if (l.get("reps") instanceof Integer n && (n < 0 || n > 10_000)) d.problem(at + "reps", "Use 0 to 10,000.");
            if (l.get("seconds") instanceof Integer n && n < 0) d.problem(at + "seconds", "Use 0 or more.");
            for (var f : List.of("weight", "distance")) if (l.get(f) instanceof BigDecimal n && (n.signum() < 0 || n.compareTo(BigDecimal.valueOf(100_000)) > 0)) d.problem(at + f, "Use 0 to 100,000.");
            if ((x[0].equals("WEIGHT") || x[0].equals("BODY")) && l.get("reps") == null) d.problem(at + "reps", "How many?");
            if (x[0].equals("TIME") && l.get("seconds") == null) d.problem(at + "seconds", "How long?");
            if (x[0].equals("DISTANCE") && l.get("seconds") == null && l.get("distance") == null) d.problem(at + "distance", "How far, or how long?");
            if (Boolean.TRUE.equals(l.get("warmUp"))) continue;
            if (l.get("weight") instanceof BigDecimal w && l.get("reps") instanceof Integer r) volume = volume.add(w.multiply(BigDecimal.valueOf(r)));
            if (l.get("distance") instanceof BigDecimal n) distance = distance.add(n);
            var s = score(x[0], l);
            if (s != null && s.signum() > 0 && (!tops.containsKey(e) || s.compareTo(score(x[0], tops.get(e))) > 0)) tops.put(e, l);
        }
        if (!d.problems().isEmpty()) return;
        d.set("volume", volume);
        d.set("distance", distance);
        d.set("name", members.nameOf(member) + ", " + companies.get().date(d.date("date")));
        var bests = new ArrayList<String>();
        tops.forEach((e, l) -> {
            var x = kinds.get(e);
            var old = best(member, e, x[0], d.isNew() ? null : d.before().id());
            // The first time is a start and not a record.
            if (old == null || score(x[0], l).compareTo(old) <= 0) return;
            bests.add(x[1] + " " + switch (x[0]) { case "WEIGHT" -> Members.plain((BigDecimal) l.get("weight")) + " " + settings.get().weight() + " x " + l.get("reps"); case "BODY" -> "x " + l.get("reps"); case "TIME" -> l.get("seconds") + " s"; default -> Members.plain((BigDecimal) l.get("distance")) + " km"; });
        });
        d.set("bests", bests.isEmpty() ? null : String.join(", ", bests));
    }
    void savedWorkout(Rec w) { members.goals(w.link("memberId")); }

    /** @param online the member wrote it on their own page */
    Saved log(UUID member, Log log, boolean online) {
        if (!online && !trains(member)) throw Problem.notAllowed("You can write only for members you train.");
        // The phone may send it twice when the network is slow.
        var again = log.request() == null ? null : db.fetchOne("SELECT id, bests FROM gym.workout WHERE member_id = ?::uuid AND request_id = ?::uuid", member, log.request());
        if (again != null) return new Saved(again.get(0, UUID.class), again.get(1, String.class), List.of());
        if (log.sets() == null || log.sets().isEmpty()) throw Problem.conflict("Write down at least one set.");
        if (log.sets().size() > 300) throw Problem.conflict("This is too much for one workout.");
        if (log.feeling() != null && (log.feeling() < 1 || log.feeling() > 5)) throw Problem.invalidField("feeling", "Use 1 to 5.");
        for (var s : log.sets()) if (s.exercise() == null || db.fetchOne("SELECT 1 FROM gym.exercise WHERE id = ?::uuid LIMIT 1", s.exercise()) == null) throw Problem.notFound();
        var plan = db.fetchOne("SELECT id FROM gym.plan WHERE member_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", member);
        var open = db.fetch("SELECT id FROM gym.goal WHERE member_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL", member).getValues(0, UUID.class);
        var id = records.getObject().make(WORKOUT, with("memberId", member, "planId", plan == null || log.day() == null ? null : plan.get(0), "day", Members.cut(log.day(), 100), "date", log.date(), "minutes", log.minutes(), "feeling", log.feeling() == null ? null : log.feeling().toString(), "text", Members.cut(log.text(), 2000), "online", online,
                "lines", log.sets().stream().map(s -> with("exerciseId", s.exercise(), "weight", s.weight(), "reps", s.reps(), "seconds", s.seconds(), "distance", s.distance(), "warmUp", s.warmUp())).toList()));
        db.execute("UPDATE gym.workout SET request_id = ?::uuid WHERE id = ?::uuid", log.request(), id);
        var reached = db.fetch("SELECT id, name FROM gym.goal WHERE member_id = ?::uuid AND state = 'REACHED'", member).stream().filter(g -> open.contains(g.get(0, UUID.class))).map(g -> g.get(1, String.class)).toList();
        return new Saved(id, records.getObject().get(WORKOUT, id).text("bests"), reached);
    }

    // ---- how they get on

    List<Used> used(UUID member) {
        return db.fetch("SELECT e.id, e.name, e.kind, count(DISTINCT w.id)::int, max(w.date) FROM gym.workout w JOIN gym.workout_line l ON l.parent_id = w.id JOIN gym.exercise e ON e.id = l.exercise_id WHERE w.member_id = ?::uuid AND w.archived_at IS NULL GROUP BY e.id ORDER BY 4 DESC, e.name LIMIT 100", member)
                .map(r -> new Used(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, LocalDate.class)));
    }
    /** The best set of each day for one exercise, the oldest first. */
    List<Point> progress(UUID member, UUID exercise) {
        return db.fetch("SELECT * FROM (SELECT DISTINCT ON (w.date) w.date, l.weight, l.reps, round(" + ONCE + ", 1), l.seconds, l.distance, sum(coalesce(l.weight * l.reps, 0)) OVER (PARTITION BY w.date) FROM gym.workout w JOIN gym.workout_line l ON l.parent_id = w.id WHERE w.member_id = ?::uuid AND w.archived_at IS NULL AND l.exercise_id = ?::uuid AND NOT l.warm_up ORDER BY w.date DESC, " + ONCE + " DESC NULLS LAST, l.weight DESC NULLS LAST, l.reps DESC NULLS LAST, l.distance DESC NULLS LAST, l.seconds DESC NULLS LAST LIMIT 200) x ORDER BY 1", member, exercise)
                .map(r -> new Point(r.get(0, LocalDate.class), r.get(1, BigDecimal.class), r.get(2, Integer.class), r.get(3, BigDecimal.class), r.get(4, Integer.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class)));
    }
    /** Working sets for each part of the body in the last four weeks. */
    List<Muscle> muscles(UUID member) {
        return db.fetch("SELECT e.muscle, count(*)::int FROM gym.workout w JOIN gym.workout_line l ON l.parent_id = w.id JOIN gym.exercise e ON e.id = l.exercise_id WHERE w.member_id = ?::uuid AND w.archived_at IS NULL AND NOT l.warm_up AND w.date > ?::date - 28 GROUP BY 1 ORDER BY 2 DESC, 1", member, companies.get().today()).map(r -> new Muscle(r.get(0, String.class), r.get(1, Integer.class)));
    }

    // ---- challenges

    void checkChallenge(Draft d) {
        if (d.get("firstDay") != null && d.get("lastDay") != null && d.date("lastDay").isBefore(d.date("firstDay"))) d.problem("lastDay", "This is before the first day.");
        if (d.get("target") != null && d.number("target").signum() <= 0) d.problem("target", "Use more than 0.");
    }
    void enter(UUID challenge, UUID member) {
        var c = records.getObject().get(CHALLENGE, challenge);
        if (c.archived() || c.date("lastDay").isBefore(companies.get().today())) throw Problem.conflict("This challenge is over.");
        if (db.fetchOne("SELECT 1 FROM gym.member WHERE id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL LIMIT 1", member) == null) throw Problem.notFound();
        db.execute("INSERT INTO gym.entry (company_id, challenge_id, member_id) VALUES (?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), challenge, member);
    }
    void withdraw(UUID challenge, UUID member) { db.execute("DELETE FROM gym.entry WHERE challenge_id = ?::uuid AND member_id = ?::uuid", challenge, member); }

    /** Who is ahead. People with the same score share a place. */
    List<Place> board(Rec c) {
        var score = switch (c.text("kind")) {
            case "VISITS" -> "(SELECT count(*) FROM " + Visits.DAYS + " d WHERE d.member_id = m.id AND d.day BETWEEN c.first_day AND c.last_day)";
            case "WORKOUTS" -> "(SELECT count(*) FROM gym.workout w WHERE w.member_id = m.id AND w.archived_at IS NULL AND w.date BETWEEN c.first_day AND c.last_day)";
            case "VOLUME" -> "(SELECT coalesce(sum(w.volume), 0) FROM gym.workout w WHERE w.member_id = m.id AND w.archived_at IS NULL AND w.date BETWEEN c.first_day AND c.last_day)";
            case "DISTANCE" -> "(SELECT coalesce(sum(w.distance), 0) FROM gym.workout w WHERE w.member_id = m.id AND w.archived_at IS NULL AND w.date BETWEEN c.first_day AND c.last_day)";
            default -> "(SELECT coalesce(sum(w.minutes), 0) FROM gym.workout w WHERE w.member_id = m.id AND w.archived_at IS NULL AND w.date BETWEEN c.first_day AND c.last_day)";
        };
        return db.fetch("SELECT rank() OVER (ORDER BY x.score DESC)::int, x.id, x.name, x.score, CASE WHEN x.target IS NULL THEN NULL ELSE least(100, floor(100 * x.score / x.target))::int END FROM (SELECT m.id, m.name, c.target, " + score + "::numeric AS score FROM gym.challenge c JOIN gym.entry e ON e.challenge_id = c.id JOIN gym.member m ON m.id = e.member_id AND m.archived_at IS NULL WHERE c.id = ?::uuid) x ORDER BY 1, x.name LIMIT 500", c.id())
                .map(r -> new Place(r.get(0, Integer.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, Integer.class)));
    }
}
