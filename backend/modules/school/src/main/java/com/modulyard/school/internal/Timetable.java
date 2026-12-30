package com.modulyard.school.internal;

import static com.modulyard.school.School.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Which class has which lesson when, and who gives it when the teacher is away. The database refuses a teacher or a room that is in two places. */
@Component
class Timetable {

    record Period(UUID id, String name, String starts, String ends, boolean lesson) {}
    record Lesson(UUID slot, String day, UUID period, UUID course, UUID klass, String className, String subject, String code, String colour, UUID teacher, String teacherName, String room, boolean split) {}
    /** @param away the usual teacher is not here; @param cover who gives it instead */
    record Today(Lesson lesson, String starts, String ends, boolean away, UUID cover, String coverName, boolean cancelled, String note) {}
    record Free(UUID id, String name, boolean sameSubject, int covers) {}
    record Filled(int placed, List<String> left) {}

    private static final String LESSON = """
            SELECT s.id, s.day, s.period_id, s.course_id, s.class_id, k.name, j.name, j.code, j.colour, s.teacher_id, u.name, coalesce(s.room, k.room), s.split
              FROM school.slot s JOIN school.course c ON c.id = s.course_id JOIN school.class k ON k.id = s.class_id JOIN school.subject j ON j.id = c.subject_id JOIN school.period p ON p.id = s.period_id LEFT JOIN platform.app_user u ON u.id = s.teacher_id WHERE\s""";
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Notifications notifications;

    Timetable(DSLContext db, Company.Current companies, Settings settings, Notifications notifications) {
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.notifications = notifications;
    }

    private static Lesson lesson(org.jooq.Record r) {
        return new Lesson(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class), r.get(9, UUID.class), r.get(10, String.class), r.get(11, String.class), r.get(12, Boolean.class));
    }
    List<Period> periods() { return db.fetch("SELECT id, name, starts, ends, kind = 'LESSON' FROM school.period WHERE archived_at IS NULL ORDER BY starts").map(r -> new Period(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Boolean.class))); }
    List<Lesson> ofClass(UUID klass) { return db.fetch(LESSON + "s.class_id = ?::uuid ORDER BY p.starts, j.name", klass).map(Timetable::lesson); }
    List<Lesson> ofTeacher(UUID teacher, UUID year) { return db.fetch(LESSON + "s.teacher_id = ?::uuid AND s.year_id = ?::uuid ORDER BY p.starts, k.name", teacher, year).map(Timetable::lesson); }

    // ---- subjects of a class

    void checkCourse(Draft d) {
        d.setIfEmpty("lessons", 1);
        d.setIfEmpty("weight", BigDecimal.ONE);
        if (d.get("lessons") instanceof Integer n && (n < 0 || n > 60)) d.problem("lessons", "Use 0 to 60.");
        if (d.number("weight").signum() < 0) d.problem("weight", "This cannot be below zero.");
        if (d.link("classId") == null || d.link("subjectId") == null) return;
        if (!d.isNew() && (!d.before().link("classId").equals(d.link("classId")) || !d.before().link("subjectId").equals(d.link("subjectId"))) && db.fetchOne("SELECT 1 FROM school.exam WHERE course_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("subjectId", "There are marks already. Add another subject instead.");
        d.set("name", db.fetchSingle("SELECT name FROM school.subject WHERE id = ?::uuid", d.link("subjectId")).get(0) + ", " + db.fetchSingle("SELECT k.name || ', ' || y.name FROM school.class k JOIN school.year y ON y.id = k.year_id WHERE k.id = ?::uuid", d.link("classId")).get(0));
    }
    /** Lessons that are on the timetable follow a new teacher or room, if that is free then. */
    void savedCourse(Rec c) {
        for (var s : db.fetch("SELECT id, day, period_id, teacher_id, room, split, class_id, year_id FROM school.slot WHERE course_id = ?::uuid", c.id())) {
            var room = c.text("room");
            if (Objects.equals(s.get(3), c.link("teacherId")) && Objects.equals(s.get(4), room) && s.get(5).equals(c.yes("split")) && s.get(6).equals(c.link("classId"))) continue;
            var year = db.fetchSingle("SELECT year_id FROM school.class WHERE id = ?::uuid", c.link("classId")).get(0, UUID.class);
            var why = clash(s.get(0, UUID.class), c.link("classId"), year, s.get(1, String.class), s.get(2, UUID.class), c.link("teacherId"), room, c.yes("split"));
            if (why != null) throw Problem.conflict(why + " Take this lesson off the timetable first.");
            db.execute("UPDATE school.slot SET teacher_id = ?::uuid, room = ?, split = ?, class_id = ?::uuid, year_id = ?::uuid WHERE id = ?::uuid", c.link("teacherId"), room, c.yes("split"), c.link("classId"), year, s.get(0));
        }
    }

    private String when(String day, UUID period) { return day.charAt(0) + day.substring(1).toLowerCase() + ", lesson " + db.fetchSingle("SELECT name FROM school.period WHERE id = ?::uuid", period).get(0); }
    /** Why this lesson cannot be then, or null. */
    private String clash(UUID self, UUID klass, UUID year, String day, UUID period, UUID teacher, String room, boolean split) {
        for (var o : db.fetch("SELECT s.class_id, s.teacher_id, s.room, s.split, k.name, u.name FROM school.slot s JOIN school.class k ON k.id = s.class_id LEFT JOIN platform.app_user u ON u.id = s.teacher_id WHERE s.year_id = ?::uuid AND s.day = ? AND s.period_id = ?::uuid AND s.id IS DISTINCT FROM ?::uuid", year, day, period, self)) {
            if (o.get(0).equals(klass) && !(split && o.get(3, Boolean.class))) return o.get(4) + " has another lesson on " + when(day, period) + ".";
            if (teacher != null && teacher.equals(o.get(1))) return o.get(5) + " teaches " + o.get(4) + " on " + when(day, period) + ".";
            if (room != null && room.equalsIgnoreCase(o.get(2, String.class))) return "Room " + room + " is taken by " + o.get(4) + " on " + when(day, period) + ".";
        }
        var not = teacher == null ? null : db.fetchOne("SELECT u.name FROM school.not_free n JOIN platform.app_user u ON u.id = n.member_id WHERE n.member_id = ?::uuid AND n.day = ? AND (n.period_id IS NULL OR n.period_id = ?::uuid) AND n.archived_at IS NULL LIMIT 1", teacher, day, period);
        return not == null ? null : not.get(0) + " cannot come on " + when(day, period) + ".";
    }

    /** Lessons that are planned already have to move first, so nobody finds out on the day. */
    void checkNotFree(Draft d) {
        if (d.link("memberId") == null || d.text("day") == null) return;
        var taught = db.fetchOne("SELECT k.name, s.period_id FROM school.slot s JOIN school.class k ON k.id = s.class_id JOIN school.year y ON y.id = s.year_id JOIN school.period p ON p.id = s.period_id WHERE s.teacher_id = ?::uuid AND s.day = ? AND (?::uuid IS NULL OR s.period_id = ?::uuid) AND y.archived_at IS NULL AND y.last_day >= ?::date ORDER BY p.starts LIMIT 1",
                d.link("memberId"), d.text("day"), d.link("periodId"), d.link("periodId"), companies.get().today());
        if (taught != null) d.problem("day", "They teach " + taught.get(0) + " on " + when(d.text("day"), taught.get(1, UUID.class)) + ". Move this lesson first.");
        var day = d.text("day").charAt(0) + d.text("day").substring(1).toLowerCase();
        d.set("name", db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", d.link("memberId")).get(0) + ", " + (d.link("periodId") == null ? day : when(d.text("day"), d.link("periodId"))));
    }

    private void lock(UUID year) { db.execute("SELECT pg_advisory_xact_lock(hashtextextended('school timetable ' || ?, 0))", year.toString()); }
    UUID put(UUID course, String day, UUID period, UUID moved) {
        var c = db.fetchOne("SELECT c.class_id, k.year_id, c.teacher_id, c.room, c.split FROM school.course c JOIN school.class k ON k.id = c.class_id WHERE c.id = ?::uuid AND c.archived_at IS NULL", course);
        if (c == null) throw Problem.notFound();
        if (!settings.get().lessonDays().contains(day)) throw Problem.conflict("There are no lessons on this day.");
        if (db.fetchOne("SELECT 1 FROM school.period WHERE id = ?::uuid AND kind = 'LESSON' AND archived_at IS NULL LIMIT 1", period) == null) throw Problem.conflict("This is a break.");
        lock(c.get(1, UUID.class));
        if (moved != null) db.execute("DELETE FROM school.slot WHERE id = ?::uuid AND course_id = ?::uuid", moved, course);
        var why = clash(null, c.get(0, UUID.class), c.get(1, UUID.class), day, period, c.get(2, UUID.class), c.get(3, String.class), c.get(4, Boolean.class));
        if (why != null) throw Problem.conflict(why);
        return db.fetchSingle("INSERT INTO school.slot (company_id, course_id, class_id, year_id, day, period_id, teacher_id, room, split) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?::uuid, ?::uuid, ?, ?) RETURNING id", Actor.current().requireCompany(), course, c.get(0), c.get(1), day, period, c.get(2), c.get(3), c.get(4)).get(0, UUID.class);
    }
    void take(UUID slot) { if (db.execute("DELETE FROM school.slot WHERE id = ?::uuid", slot) == 0) throw Problem.notFound(); }

    /** Places lessons that are missing, for one class or all of a year. Subjects are spread over the week, and hard ones, whose teachers have many lessons, go first. */
    Filled fill(UUID year, UUID klass) {
        lock(year);
        var days = settings.get().lessonDays();
        var periods = periods().stream().filter(Period::lesson).toList();
        var taken = new HashSet<String>();
        var perDay = new HashMap<String, Integer>();
        for (var s : db.fetch("SELECT class_id, teacher_id, lower(room), day, period_id, course_id, split FROM school.slot WHERE year_id = ?::uuid", year)) {
            var at = s.get(3) + "|" + s.get(4);
            taken.add((s.get(6, Boolean.class) ? "part|" : "class|") + s.get(0) + "|" + at);
            if (s.get(1) != null) taken.add("teacher|" + s.get(1) + "|" + at);
            if (s.get(2) != null) taken.add("room|" + s.get(2) + "|" + at);
            perDay.merge(s.get(5) + "|" + s.get(3), 1, Integer::sum);
        }
        for (var n : db.fetch("SELECT member_id, day, period_id FROM school.not_free WHERE archived_at IS NULL")) for (var p : periods) if (n.get(2) == null || n.get(2).equals(p.id())) taken.add("teacher|" + n.get(0) + "|" + n.get(1) + "|" + p.id());
        var courses = db.fetch("""
                SELECT c.id, c.class_id, c.teacher_id, c.room, c.split, c.lessons - (SELECT count(*) FROM school.slot s WHERE s.course_id = c.id) AS missing, c.name
                  FROM school.course c JOIN school.class k ON k.id = c.class_id WHERE k.year_id = ?::uuid AND k.archived_at IS NULL AND c.archived_at IS NULL AND (?::uuid IS NULL OR c.class_id = ?::uuid)
                 ORDER BY (SELECT sum(o.lessons) FROM school.course o JOIN school.class x ON x.id = o.class_id WHERE o.teacher_id = c.teacher_id AND x.year_id = k.year_id AND o.archived_at IS NULL) DESC NULLS LAST, c.lessons DESC, c.id""", year, klass, klass);
        int placed = 0;
        var left = new ArrayList<String>();
        for (var c : courses) {
            int missing = c.get(5, Integer.class);
            for (; missing > 0; missing--) {
                String best = null;
                int cost = Integer.MAX_VALUE;
                for (var day : days) for (int i = 0; i < periods.size(); i++) {
                    var at = day + "|" + periods.get(i).id();
                    boolean split = c.get(4, Boolean.class);
                    if (taken.contains("class|" + c.get(1) + "|" + at) || !split && taken.contains("part|" + c.get(1) + "|" + at) || c.get(2) != null && taken.contains("teacher|" + c.get(2) + "|" + at) || c.get(3) != null && taken.contains("room|" + c.get(3, String.class).toLowerCase() + "|" + at)) continue;
                    // The same subject twice on a day is much worse than a late lesson. Part lessons like to stand beside each other.
                    int now = perDay.getOrDefault(c.get(0) + "|" + day, 0) * 100 + i * 2 + (split && !taken.contains("part|" + c.get(1) + "|" + at) ? 5 : 0);
                    if (now < cost) { cost = now; best = at; }
                }
                if (best == null) break;
                var at = best.split("\\|");
                put(c.get(0, UUID.class), at[0], UUID.fromString(at[1]), null);
                taken.add((c.get(4, Boolean.class) ? "part|" : "class|") + c.get(1) + "|" + best);
                if (c.get(2) != null) taken.add("teacher|" + c.get(2) + "|" + best);
                if (c.get(3) != null) taken.add("room|" + c.get(3, String.class).toLowerCase() + "|" + best);
                perDay.merge(c.get(0) + "|" + at[0], 1, Integer::sum);
                placed++;
            }
            if (missing > 0) left.add(c.get(6) + ": " + missing);
        }
        return new Filled(placed, left);
    }

    // ---- one day

    /** Why there is no school on this day, or null. */
    String closed(LocalDate date) {
        var holiday = db.fetchOne("SELECT name FROM school.holiday WHERE archived_at IS NULL AND ?::date BETWEEN first_day AND last_day LIMIT 1", date);
        if (holiday != null) return holiday.get(0, String.class);
        if (!settings.get().lessonDays().contains(date.getDayOfWeek().name())) return "No lessons on this day of the week";
        return db.fetchOne("SELECT 1 FROM school.year WHERE archived_at IS NULL AND ?::date BETWEEN first_day AND last_day LIMIT 1", date) == null ? "Outside the school year" : null;
    }
    /** The lessons of a day with every change. @param where about s, x (the cover) and p; empty for all */
    List<Today> day(LocalDate date, String where, Object... values) {
        if (closed(date) != null) return List.of();
        var all = new ArrayList<Object>(List.of(date, date, date.getDayOfWeek().name(), date));
        all.addAll(List.of(values));
        return db.fetch(LESSON.replace(" WHERE ", " LEFT JOIN school.cover x ON x.slot_id = s.id AND x.date = ?::date LEFT JOIN platform.app_user v ON v.id = x.teacher_id WHERE ")
                        .replace("SELECT s.id", "SELECT p.starts, p.ends, EXISTS (SELECT 1 FROM school.away a WHERE a.member_id = s.teacher_id AND a.archived_at IS NULL AND ?::date BETWEEN a.first_day AND a.last_day), x.teacher_id, v.name, coalesce(x.cancelled, false), x.note, s.id").replace("coalesce(s.room, k.room)", "coalesce(x.room, s.room, k.room)") + "s.day = ? AND s.year_id = (SELECT id FROM school.year WHERE archived_at IS NULL AND ?::date BETWEEN first_day AND last_day LIMIT 1) " + where + " ORDER BY p.starts, k.name, j.name", all.toArray())
                .map(r -> new Today(new Lesson(r.get(7, UUID.class), r.get(8, String.class), r.get(9, UUID.class), r.get(10, UUID.class), r.get(11, UUID.class), r.get(12, String.class), r.get(13, String.class), r.get(14, String.class), r.get(15, String.class), r.get(16, UUID.class), r.get(17, String.class), r.get(18, String.class), r.get(19, Boolean.class)),
                        r.get(0, String.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, Boolean.class), r.get(6, String.class)));
    }

    /** Teachers who have no lesson then, those of the same subject first, then those who helped the least this year. */
    List<Free> free(UUID slot, LocalDate date) {
        return db.fetch("""
                SELECT u.id, u.name, EXISTS (SELECT 1 FROM school.course c JOIN school.course o ON o.subject_id = c.subject_id WHERE c.id = s.course_id AND o.teacher_id = u.id AND o.archived_at IS NULL) AS same, (SELECT count(*) FROM school.cover x JOIN school.slot z ON z.id = x.slot_id WHERE x.teacher_id = u.id AND z.year_id = s.year_id)
                  FROM school.slot s CROSS JOIN platform.app_user u WHERE s.id = ?::uuid AND u.id IN (SELECT c.teacher_id FROM school.course c JOIN school.class k ON k.id = c.class_id WHERE k.year_id = s.year_id AND c.archived_at IS NULL) AND u.id IS DISTINCT FROM s.teacher_id
                   AND NOT EXISTS (SELECT 1 FROM school.slot b LEFT JOIN school.cover x ON x.slot_id = b.id AND x.date = ?::date WHERE b.year_id = s.year_id AND b.day = s.day AND b.period_id = s.period_id AND b.id <> s.id AND (x.id IS NULL AND b.teacher_id = u.id OR NOT x.cancelled AND coalesce(x.teacher_id, b.teacher_id) = u.id))
                   AND NOT EXISTS (SELECT 1 FROM school.not_free n WHERE n.member_id = u.id AND n.day = s.day AND (n.period_id IS NULL OR n.period_id = s.period_id) AND n.archived_at IS NULL)
                   AND NOT EXISTS (SELECT 1 FROM school.away a WHERE a.member_id = u.id AND a.archived_at IS NULL AND ?::date BETWEEN a.first_day AND a.last_day) ORDER BY 3 DESC, 4, 2""", slot, date, date).map(r -> new Free(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, Integer.class)));
    }
    void cover(UUID slot, LocalDate date, UUID teacher, boolean cancelled, String room, String note) {
        var s = db.fetchOne("SELECT s.day, k.name, j.name, p.starts FROM school.slot s JOIN school.class k ON k.id = s.class_id JOIN school.course c ON c.id = s.course_id JOIN school.subject j ON j.id = c.subject_id JOIN school.period p ON p.id = s.period_id WHERE s.id = ?::uuid", slot);
        if (s == null) throw Problem.notFound();
        if (!date.getDayOfWeek().name().equals(s.get(0))) throw Problem.conflict("This lesson is on another day.");
        if (teacher != null && !cancelled && free(slot, date).stream().noneMatch(f -> f.id().equals(teacher))) throw Problem.conflict("This teacher is not free then.");
        db.execute("DELETE FROM school.cover WHERE slot_id = ?::uuid AND date = ?::date", slot, date);
        if (teacher == null && !cancelled && blank(room) == null && blank(note) == null) return;
        db.execute("INSERT INTO school.cover (company_id, slot_id, date, teacher_id, cancelled, room, note) VALUES (?::uuid, ?::uuid, ?::date, ?::uuid, ?, ?, ?)", Actor.current().requireCompany(), slot, date, cancelled ? null : teacher, cancelled, blank(room), blank(note));
        if (teacher != null && !cancelled) notifications.send(Notifications.Kind.ALERT, List.of(teacher), "Please give " + s.get(2) + " in " + s.get(1) + " on " + companies.get().date(date) + " at " + s.get(3) + (blank(note) == null ? "" : ". " + note), null, null);
    }
    static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
