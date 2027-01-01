package com.modulyard.school.internal;

import static com.modulyard.school.School.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The register, notes about absence and behaviour, and homework. */
@Component
class Teach {

    static final String WORK = "school.teach.work", ALL = "school.teach.all";
    private static final Set<String> STATES = Set.of("HERE", "LATE", "ABSENT", "EXCUSED");

    /** @param state null when nobody marked this student yet; @param excuse the reason their family gave; @param health something a teacher must know */
    record Pupil(UUID enrolment, UUID student, String name, String knownAs, Integer roll, boolean photo, String state, Integer minutes, String note, String excuse, boolean asked, String health, boolean birthday) {}
    record Mark(UUID enrolment, String state, Integer minutes, String note) {}
    record Answer(UUID enrolment, UUID student, String name, String text, String state, String comment, java.time.OffsetDateTime at) {}
    record Judged(UUID enrolment, String state, String comment) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Settings settings;
    private final Timetable timetable;
    private final Students students;
    private final Notifications notifications;

    private final com.modulyard.platform.connections.Texting texting;

    Teach(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Settings settings, Timetable timetable, Students students, Notifications notifications, com.modulyard.platform.connections.Texting texting) {
        this.texting = texting;
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.settings = settings;
        this.timetable = timetable;
        this.students = students;
        this.notifications = notifications;
    }

    // ---- who may do what

    /** Teachers work in the subjects they teach and in the class they lead. */
    boolean mayCourse(UUID course) {
        if (Actor.current().can(ALL)) return true;
        return Actor.current().can(WORK) && db.fetchOne("SELECT 1 FROM school.course c JOIN school.class k ON k.id = c.class_id WHERE c.id = ?::uuid AND (c.teacher_id = ?::uuid OR k.teacher_id = ?::uuid) LIMIT 1", course, Actor.current().userId(), Actor.current().userId()) != null;
    }
    /** Somebody who gives a lesson of another teacher on this day may take the register too. */
    boolean mayClass(UUID klass, LocalDate date) {
        if (Actor.current().can(ALL)) return true;
        var me = Actor.current().userId();
        return Actor.current().can(WORK) && db.fetchOne("SELECT 1 FROM school.class k WHERE k.id = ?::uuid AND (k.teacher_id = ?::uuid OR EXISTS (SELECT 1 FROM school.course c WHERE c.class_id = k.id AND c.teacher_id = ?::uuid AND c.archived_at IS NULL) OR EXISTS (SELECT 1 FROM school.cover x JOIN school.slot s ON s.id = x.slot_id WHERE s.class_id = k.id AND x.teacher_id = ?::uuid AND x.date = ?::date)) LIMIT 1", klass, me, me, me, date) != null;
    }
    void needCourse(UUID course) { if (course != null && !mayCourse(course)) throw Problem.notAllowed("You do not teach this."); }
    void needClass(UUID klass, LocalDate date) { if (!mayClass(klass, date)) throw Problem.notAllowed("You do not teach this class."); }

    // ---- the register

    List<Pupil> register(UUID klass, LocalDate date, UUID period) {
        return db.fetch("""
                SELECT e.id, s.id, s.name, s.known_as, e.roll, s.photo IS NOT NULL, a.state, a.minutes, a.note, b.reason, b.state = 'ASKED', s.health, coalesce(to_char(s.born, 'MMDD') = to_char(?::date, 'MMDD'), false)
                  FROM school.enrolment e JOIN school.student s ON s.id = e.student_id LEFT JOIN school.attendance a ON a.enrolment_id = e.id AND a.date = ?::date AND a.period_id IS NOT DISTINCT FROM ?::uuid
                  LEFT JOIN LATERAL (SELECT reason, state FROM school.absence x WHERE x.student_id = s.id AND x.archived_at IS NULL AND x.state <> 'REFUSED' AND ?::date BETWEEN x.first_day AND x.last_day ORDER BY x.state = 'FINE' DESC, x.id LIMIT 1) b ON true
                 WHERE e.class_id = ?::uuid AND e.archived_at IS NULL AND e.starts_on <= ?::date AND (e.state = 'ACTIVE' OR e.ends_on >= ?::date) ORDER BY e.roll NULLS LAST, s.name""", date, date, period, date, klass, date, date)
                .map(r -> new Pupil(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, Boolean.class), r.get(6, String.class), r.get(7, Integer.class), r.get(8, String.class), r.get(9, String.class), Boolean.TRUE.equals(r.get(10, Boolean.class)), r.get(11, String.class), r.get(12, Boolean.class)));
    }

    void mark(UUID klass, LocalDate date, UUID period, List<Mark> marks) {
        if (klass == null || date == null || marks == null) throw Problem.invalid("Choose a class and a day.");
        needClass(klass, date);
        if (date.isAfter(companies.get().today())) throw Problem.conflict("This day has not come yet.");
        var closed = timetable.closed(date);
        if (closed != null) throw Problem.conflict("There is no school on this day: " + closed + ".");
        var by = settings.get();
        if (by.byLesson() && (period == null || db.fetchOne("SELECT 1 FROM school.slot WHERE class_id = ?::uuid AND day = ? AND period_id = ?::uuid LIMIT 1", klass, date.getDayOfWeek().name(), period) == null)) throw Problem.conflict("Choose one of the lessons of this day.");
        if (!by.byLesson() && period != null) throw Problem.conflict("The register is taken once a day here.");
        var all = register(klass, date, period).stream().collect(Collectors.toMap(Pupil::enrolment, p -> p));
        for (var m : marks) {
            var p = all.get(m.enrolment());
            if (p == null) throw Problem.conflict("A student is not in this class any more. Please open the page again.");
            if (m.state() == null || !STATES.contains(m.state())) throw Problem.invalidField("state", "Choose here, late or absent.");
            if (m.minutes() != null && (m.minutes() < 1 || m.minutes() > 600)) throw Problem.invalidField("minutes", "Use 1 to 600 minutes.");
            // A note that is excused already counts, whoever takes the register.
            var state = m.state().equals("ABSENT") && p.excuse() != null && !p.asked() ? "EXCUSED" : m.state();
            db.execute("""
                    INSERT INTO school.attendance (company_id, enrolment_id, date, period_id, state, minutes, note, by_id) VALUES (?::uuid, ?::uuid, ?::date, ?::uuid, ?, ?::int, ?, ?::uuid)
                    ON CONFLICT (company_id, enrolment_id, date, period_id) DO UPDATE SET state = excluded.state, minutes = excluded.minutes, note = excluded.note, by_id = excluded.by_id, at = now() WHERE (school.attendance.state, school.attendance.minutes, school.attendance.note) IS DISTINCT FROM (excluded.state, excluded.minutes, excluded.note)""",
                    Actor.current().requireCompany(), m.enrolment(), date, period, state, state.equals("LATE") ? m.minutes() : null, note(m.note()), Actor.current().userId());
            if (state.equals("ABSENT") && p.excuse() == null && by.tellAbsent() && date.equals(companies.get().today())) tell(m.enrolment(), p, date);
        }
    }
    private static String note(String s) { var t = Timetable.blank(s); return t != null && t.length() > 500 ? t.substring(0, 500) : t; }

    /** Once a day at most, also when the register is taken in every lesson. */
    private void tell(UUID enrolment, Pupil p, LocalDate date) {
        if (db.fetchOne("SELECT 1 FROM school.attendance WHERE enrolment_id = ?::uuid AND date = ?::date AND told_at IS NOT NULL LIMIT 1", enrolment, date) != null) return;
        db.execute("UPDATE school.attendance SET told_at = now() WHERE enrolment_id = ?::uuid AND date = ?::date", enrolment, date);
        for (var g : family(p.student())) {
            if (settings.get().texts()) texting.send(g.phone(), p.name() + " is not at school today, and we do not know why. Please call us. " + companies.get().name(), "absent " + enrolment + " " + date + " " + g.id());
            students.mail(g.email(), p.name() + " is not at school", "Hello " + g.name() + ",\n\n" + p.name() + " is not at school today, " + companies.get().date(date) + ", and we do not know why. Please tell us the reason here, or call us:\n" + students.page(g.id(), null));
        }
    }
    record Relative(UUID id, String name, String email, String phone) {}
    List<Relative> family(UUID student) {
        return db.fetch("SELECT c.id, c.name, c.email, c.phone FROM school.guardian g JOIN contacts.contact c ON c.id = g.contact_id WHERE g.parent_id = ?::uuid AND g.news AND (c.email IS NOT NULL OR c.phone IS NOT NULL) AND c.archived_at IS NULL ORDER BY g.position", student).map(r -> new Relative(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
    }

    // ---- notes about absence

    void checkAbsence(Draft d) {
        d.setIfEmpty("lastDay", d.get("firstDay"));
        if (d.get("firstDay") != null && d.date("lastDay").isBefore(d.date("firstDay"))) d.problem("lastDay", "This is before the first day.");
        else if (d.get("firstDay") != null && d.date("firstDay").plusDays(366).isBefore(d.date("lastDay"))) d.problem("lastDay", "Use one year at most.");
        // What the school writes down itself is excused. A family asks.
        d.setIfEmpty("state", d.yes("online") ? "ASKED" : "FINE");
        if (d.link("studentId") != null && d.get("firstDay") != null) d.set("name", db.fetchSingle("SELECT name FROM school.student WHERE id = ?::uuid", d.link("studentId")).get(0) + ", " + companies.get().date(d.date("firstDay")));
    }
    /** Days that were marked before the note came are corrected, in both directions. */
    void savedAbsence(Rec a) {
        boolean fine = a.is("state", "FINE") && !a.archived();
        db.execute("UPDATE school.attendance t SET state = ? FROM school.enrolment e WHERE e.id = t.enrolment_id AND e.student_id = ?::uuid AND t.date BETWEEN ?::date AND ?::date AND t.state = ?", fine ? "EXCUSED" : "ABSENT", a.link("studentId"), a.date("firstDay"), a.date("lastDay"), fine ? "ABSENT" : "EXCUSED");
    }
    void decide(Rec a, boolean fine) { records.getObject().set(ABSENCE, a.id(), Students.with("state", fine ? "FINE" : "REFUSED"), fine ? "excused" : "not excused"); }
    void asked(UUID absence, UUID student, String text) {
        var t = db.fetchOne("SELECT k.teacher_id FROM school.enrolment e JOIN school.class k ON k.id = e.class_id WHERE e.student_id = ?::uuid AND e.state = 'ACTIVE' AND e.archived_at IS NULL AND k.teacher_id IS NOT NULL ORDER BY e.starts_on DESC LIMIT 1", student);
        if (t != null) notifications.send(Notifications.Kind.ALERT, List.of(t.get(0, UUID.class)), text, ABSENCE, absence);
    }

    // ---- behaviour

    void doneBehaviour(Rec b) { records.getObject().set(BEHAVIOUR, b.id(), Map.of("done", true), "done"); }
    void tellBehaviour(Rec b) {
        var all = family(b.link("studentId"));
        if (all.isEmpty()) throw Problem.conflict("Nobody in this family has an email address and wants our messages.");
        var name = db.fetchSingle("SELECT name FROM school.student WHERE id = ?::uuid", b.link("studentId")).get(0, String.class);
        for (var g : all) students.mail(g.email(), name + ": " + b.text("name"), "Hello " + g.name() + ",\n\nabout " + name + ", on " + companies.get().date(b.date("date")) + ": " + b.text("name") + (b.text("text") == null ? "." : ".\n\n" + b.text("text")) + "\n\nMore is on your page:\n" + students.page(g.id(), null));
        records.getObject().set(BEHAVIOUR, b.id(), Map.of("share", true), "sent to the family");
    }

    // ---- homework

    void checkHomework(Draft d) {
        needCourse(d.link("courseId"));
        if (!d.isNew()) needCourse(d.before().link("courseId"));
        d.setIfEmpty("givenOn", companies.get().today());
        if (d.get("dueOn") != null && d.date("dueOn").isBefore(d.date("givenOn"))) d.problem("dueOn", "This is before the day it is given.");
        if (!d.isNew() && d.link("courseId") != null && !d.link("courseId").equals(d.before().link("courseId")) && db.fetchOne("SELECT 1 FROM school.hand_in WHERE homework_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("courseId", "Students answered already.");
    }
    List<Answer> answers(Rec h) {
        return db.fetch("SELECT e.id, s.id, s.name, i.text, i.state, i.comment, i.at FROM school.course c JOIN school.enrolment e ON e.class_id = c.class_id AND e.archived_at IS NULL AND e.state = 'ACTIVE' JOIN school.student s ON s.id = e.student_id LEFT JOIN school.hand_in i ON i.enrolment_id = e.id AND i.homework_id = ?::uuid WHERE c.id = ?::uuid ORDER BY e.roll NULLS LAST, s.name", h.id(), h.link("courseId"))
                .map(r -> new Answer(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, java.time.OffsetDateTime.class)));
    }
    void judge(Rec h, List<Judged> all) {
        if (all == null) throw Problem.invalid("There is nothing to save.");
        needCourse(h.link("courseId"));
        var known = answers(h).stream().map(Answer::enrolment).collect(Collectors.toSet());
        for (var j : all) {
            if (!known.contains(j.enrolment())) throw Problem.notFound();
            if (j.state() == null) { db.execute("DELETE FROM school.hand_in WHERE homework_id = ?::uuid AND enrolment_id = ?::uuid AND text IS NULL", h.id(), j.enrolment()); continue; }
            if (!Set.of("IN", "GOOD", "AGAIN", "MISSING").contains(j.state())) throw Problem.invalidField("state", "Choose one of the answers.");
            db.execute("INSERT INTO school.hand_in (company_id, homework_id, enrolment_id, state, comment) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?) ON CONFLICT (company_id, homework_id, enrolment_id) DO UPDATE SET state = excluded.state, comment = excluded.comment", Actor.current().requireCompany(), h.id(), j.enrolment(), j.state(), note(j.comment()));
        }
    }
    /** What a student or the family writes. After it was accepted, nothing changes any more. */
    void handIn(UUID homework, UUID enrolment, String text) {
        if (text == null || text.isBlank()) throw Problem.invalidField("text", "Write your answer.");
        if (text.length() > 20000) throw Problem.invalidField("text", "Use up to 20,000 characters.");
        if (db.fetchOne("SELECT 1 FROM school.homework h JOIN school.course c ON c.id = h.course_id JOIN school.enrolment e ON e.class_id = c.class_id WHERE h.id = ?::uuid AND e.id = ?::uuid AND h.answer AND h.archived_at IS NULL LIMIT 1", homework, enrolment) == null) throw Problem.notFound();
        if (db.execute("INSERT INTO school.hand_in (company_id, homework_id, enrolment_id, text, at) VALUES (?::uuid, ?::uuid, ?::uuid, ?, now()) ON CONFLICT (company_id, homework_id, enrolment_id) DO UPDATE SET text = excluded.text, at = now(), state = 'IN' WHERE school.hand_in.state <> 'GOOD'", Actor.current().requireCompany(), homework, enrolment, text.strip()) == 0) throw Problem.conflict("Your teacher has accepted this already.");
    }
}
