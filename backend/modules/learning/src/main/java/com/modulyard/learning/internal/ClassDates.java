package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.Learning.ENROLMENT;
import static com.modulyard.learning.Learning.SESSION;

import com.modulyard.learning.internal.Progress.Enrolment;
import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Dates of classroom and online sessions, who has a place, and who came. */
@Component
class ClassDates {

    record Plan(UUID lesson, String kind, LocalDate date, String starts, Integer minutes, String place, String link, Integer places) {}
    /** @param link only for somebody with a place; @param mine BOOKED, CAME, MISSED or null */
    record Choice(UUID id, String kind, String when, int minutes, String place, String link, int free, String mine, boolean past) {}
    record Person(UUID enrolment, String learner, String state) {}
    record People(List<Person> people, List<Person> others, boolean started) {}
    record Topic(UUID lesson, String title) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Courses courses;
    private final Progress progress;
    private final Messages messages;
    private final History history;
    private final Access access;
    private final ObjectProvider<Records> records;

    ClassDates(DSLContext db, Company.Current companies, Courses courses, Progress progress, Messages messages, History history, Access access, ObjectProvider<Records> records) {
        this.db = db;
        this.companies = companies;
        this.courses = courses;
        this.progress = progress;
        this.messages = messages;
        this.history = history;
        this.access = access;
        this.records = records;
    }

    // ---- planning

    /** The session lessons that learners can have now, in any version somebody still follows. */
    List<Topic> topics(UUID course) {
        var found = new java.util.LinkedHashMap<UUID, Topic>();
        for (var id : db.fetch("SELECT v.id FROM learning.course_version v JOIN learning.course c ON c.id = v.course_id WHERE v.course_id = ?::uuid AND (v.number = c.live_number OR EXISTS (SELECT 1 FROM learning.enrolment e WHERE e.version_id = v.id AND e.state = 'ACTIVE')) ORDER BY v.number DESC", course).getValues(0, UUID.class))
            for (var l : courses.version(id).content().lessons()) if (l.kind().equals("SESSION")) found.putIfAbsent(l.key(), new Topic(l.key(), l.title()));
        return List.copyOf(found.values());
    }

    UUID plan(UUID course, Plan p) { return plan(course, p, null, null); }

    /** @param trainer and group empty for a date of its own */
    UUID plan(UUID course, Plan p, UUID trainer, UUID group) {
        access.edit(COURSE, course);
        var topic = topics(course).stream().filter(t -> t.lesson().equals(p.lesson())).findFirst().orElseThrow(() -> Problem.invalidField("lesson", "Choose a session lesson of this course."));
        var values = new HashMap<String, Object>(Map.of("courseId", course, "topic", topic.title(), "kind", p.kind() == null ? "CLASSROOM" : p.kind(), "places", p.places() == null ? 0 : p.places(), "minutes", p.minutes() == null ? 0 : p.minutes(), "name", topic.title()));
        values.put("date", p.date());
        values.put("starts", p.starts());
        values.put("place", p.place());
        values.put("link", p.link());
        values.put("ownerId", db.fetchSingle("SELECT owner_id FROM learning.course WHERE id = ?::uuid", course).get(0, UUID.class));
        values.put("trainerId", trainer);
        values.put("classId", group);
        var id = records.getObject().make(SESSION, values);
        db.execute("UPDATE learning.session SET lesson = ?::uuid WHERE id = ?::uuid", topic.lesson(), id);
        return id;
    }

    void check(Draft d) {
        if (d.get("starts") == null || !d.text("starts").matches("([01][0-9]|2[0-3]):[0-5][0-9]")) d.problem("starts", "Enter a time such as 14:30.");
        if (!(d.get("minutes") instanceof Integer m) || m < 5 || m > 1440) d.problem("minutes", "Enter between 5 and 1440 minutes.");
        if (!(d.get("places") instanceof Integer p) || p < 1 || p > 10_000) d.problem("places", "Enter between 1 and 10,000 places.");
        else if (d.get("taken") instanceof Integer t && p < t) d.problem("places", t + " places are taken already.");
        if (d.get("link") != null && !Content.isLink(d.text("link"))) d.problem("link", "Enter a complete address, such as https://meet.example.com/abc.");
        if ("ONLINE".equals(d.text("kind")) && d.get("link") == null) d.problem("link", "Enter the address where people can join.");
        if ("CLASSROOM".equals(d.text("kind")) && d.get("place") == null) d.problem("place", "Say where it is.");
        if (d.get("date") == null) d.problem("date", "Choose a date.");
        if (!d.problems().isEmpty()) return;
        var starts = d.date("date").atTime(LocalTime.parse(d.text("starts"))).atZone(companies.get().timeZone()).toOffsetDateTime();
        boolean moved = d.isNew() || !starts.toInstant().equals(((OffsetDateTime) d.before().get("startsAt")).toInstant());
        if (moved && starts.isBefore(OffsetDateTime.now())) d.problem("date", "This moment has already passed.");
        d.set("startsAt", starts);
        if (d.get("trainerId") != null) {
            var other = db.fetchOne("""
                    SELECT name FROM learning.session WHERE trainer_id = ?::uuid AND state = 'PLANNED' AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND starts_at < ?::timestamptz + make_interval(mins => ?) AND starts_at + make_interval(mins => minutes) > ?::timestamptz
                     ORDER BY starts_at LIMIT 1""", d.link("trainerId"), d.isNew() ? null : d.before().id(), starts, d.get("minutes"), starts);
            if (other != null) d.problem("trainerId", "The trainer is busy then: " + other.get(0) + ".");
        }
        d.set("name", d.text("topic") + ", " + companies.get().date(d.date("date")) + " " + d.text("starts"));
        if (!d.isNew() && (moved || List.of("place", "link", "kind").stream().anyMatch(f -> !java.util.Objects.equals(d.before().get(f), d.get(f))))) tell(d.before().id(), "Session changed", "The session “" + d.text("topic") + "” has changed. It is now on " + companies.get().date(d.date("date")) + ", " + d.text("starts") + where(d.text("kind"), d.text("place"), d.text("link")) + ".");
    }

    private static String where(String kind, String place, String link) { return kind.equals("ONLINE") ? ", online at " + link : ", at " + place; }

    private void tell(UUID session, String subject, String text) {
        for (var e : db.fetch("SELECT enrolment_id FROM learning.session_place WHERE session_id = ?::uuid AND state = 'BOOKED' ORDER BY enrolment_id", session).getValues(0, UUID.class)) messages.session(progress.get(e), subject, text);
    }

    void cancel(Rec s) {
        if (db.fetchOne("SELECT 1 FROM learning.session_place WHERE session_id = ?::uuid AND state = 'CAME' LIMIT 1", s.id()) != null) throw Problem.conflict("People already came to this session, so it cannot be cancelled.");
        tell(s.id(), "Session cancelled", "The session “" + s.text("topic") + "” on " + companies.get().date(s.date("date")) + ", " + s.text("starts") + " is cancelled. Please choose another date.");
        records.getObject().set(SESSION, s.id(), Map.of("state", "CANCELLED"), "cancelled");
    }

    // ---- places

    List<Choice> choices(Enrolment e, UUID lesson) {
        return db.fetch("""
                SELECT s.id, s.kind, s.date, s.starts, s.minutes, s.place, s.link, s.places - s.taken, p.state, s.starts_at < now()
                  FROM learning.session s LEFT JOIN learning.session_place p ON p.session_id = s.id AND p.enrolment_id = ?::uuid
                 WHERE s.course_id = ?::uuid AND s.lesson = ?::uuid AND s.state = 'PLANNED' AND s.archived_at IS NULL AND (s.starts_at > now() OR p.id IS NOT NULL) ORDER BY s.starts_at, s.id""", e.id(), e.course(), lesson)
                .map(r -> new Choice(r.get(0, UUID.class), r.get(1, String.class), companies.get().date(r.get(2, LocalDate.class)) + ", " + r.get(3), r.get(4, Integer.class), r.get(5, String.class), r.get(8) == null ? null : r.get(6, String.class), r.get(7, Integer.class), r.get(8, String.class), r.get(9, Boolean.class)));
    }

    /** Locks the date, so the last place is given once however many people press at the same moment. */
    private void take(Enrolment e, UUID session, boolean alsoPast) {
        var s = db.fetchOne("SELECT course_id, lesson, state, places - taken, starts_at < now() FROM learning.session WHERE id = ?::uuid AND archived_at IS NULL FOR UPDATE", session);
        if (s == null || !s.get(0, UUID.class).equals(e.course())) throw Problem.notFound();
        if (courses.version(e.version()).content().lessons().stream().noneMatch(l -> l.key().equals(s.get(1, UUID.class)))) throw Problem.conflict("This session belongs to another version of the course.");
        if (!e.active()) throw Problem.conflict(e.learner() + " is no longer learning in this course.");
        if (!s.get(2).equals("PLANNED")) throw Problem.conflict("This session is cancelled. Choose another date.");
        if (db.fetchOne("SELECT 1 FROM learning.session_place WHERE session_id = ?::uuid AND enrolment_id = ?::uuid LIMIT 1", session, e.id()) != null) return;
        if (s.get(4, Boolean.class) && !alsoPast) throw Problem.conflict("This session has started already. Choose another date.");
        if (s.get(3, Integer.class) < 1) throw Problem.conflict("This session is full. Choose another date.");
        db.execute("INSERT INTO learning.session_place (company_id, session_id, enrolment_id) VALUES (?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), session, e.id());
        db.execute("UPDATE learning.session SET taken = taken + 1 WHERE id = ?::uuid", session);
    }

    /** For somebody of a class. */
    void seat(UUID enrolment, UUID session) { take(progress.lock(enrolment), session, false); }
    void unseat(UUID enrolment, UUID session) {
        progress.lock(enrolment);
        leave(enrolment, session);
    }

    private void leave(UUID enrolment, UUID session) {
        db.fetch("SELECT 1 FROM learning.session WHERE id = ?::uuid FOR UPDATE", session);
        if (db.execute("DELETE FROM learning.session_place WHERE session_id = ?::uuid AND enrolment_id = ?::uuid AND state = 'BOOKED'", session, enrolment) > 0) db.execute("UPDATE learning.session SET taken = taken - 1 WHERE id = ?::uuid", session);
    }

    /** A learner has one place for each session lesson. Choosing another date gives the old place back. */
    void choose(Who who, UUID enrolment, UUID session) {
        var e = progress.lockMine(who, enrolment);
        var old = db.fetch("""
                SELECT s.id FROM learning.session_place p JOIN learning.session s ON s.id = p.session_id
                 WHERE p.enrolment_id = ?::uuid AND p.state = 'BOOKED' AND s.starts_at > now() AND s.id <> ?::uuid AND s.lesson = (SELECT lesson FROM learning.session WHERE id = ?::uuid) ORDER BY s.id""", enrolment, session, session).getValues(0, UUID.class);
        // Always in the same order, so two people who swap dates never wait for each other.
        java.util.stream.Stream.concat(old.stream(), java.util.stream.Stream.of(session)).map(UUID::toString).sorted().forEach(id -> db.fetch("SELECT 1 FROM learning.session WHERE id = ?::uuid FOR UPDATE", id));
        take(e, session, false);
        old.forEach(id -> leave(enrolment, id));
    }

    void giveBack(Who who, UUID enrolment, UUID session) {
        progress.lockMine(who, enrolment);
        if (db.fetchOne("SELECT 1 FROM learning.session WHERE id = ?::uuid AND starts_at < now() LIMIT 1", session) != null) throw Problem.conflict("This session has started already.");
        leave(enrolment, session);
    }

    // ---- the trainer

    People people(UUID session) {
        access.see(SESSION, session);
        var s = db.fetchSingle("SELECT course_id, lesson, starts_at < now() FROM learning.session WHERE id = ?::uuid", session);
        var people = db.fetch("SELECT e.id, e.learner, p.state FROM learning.session_place p JOIN learning.enrolment e ON e.id = p.enrolment_id WHERE p.session_id = ?::uuid ORDER BY e.learner, e.id", session).map(r -> new Person(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class)));
        // Whoever still needs this lesson, and has no place on any date to come.
        var others = db.fetch("""
                SELECT e.id, e.learner FROM learning.enrolment e WHERE e.course_id = ?::uuid AND e.state = 'ACTIVE' AND e.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM learning.lesson_done d WHERE d.enrolment_id = e.id AND d.lesson = ?::uuid)
                   AND NOT EXISTS (SELECT 1 FROM learning.session_place p JOIN learning.session o ON o.id = p.session_id WHERE p.enrolment_id = e.id AND o.lesson = ?::uuid AND o.state = 'PLANNED' AND (o.id = ?::uuid OR (p.state = 'BOOKED' AND o.starts_at > now())))
                 ORDER BY e.learner, e.id LIMIT 500""", s.get(0, UUID.class), s.get(1, UUID.class), s.get(1, UUID.class), session).map(r -> new Person(r.get(0, UUID.class), r.get(1, String.class), null));
        return new People(people, others, s.get(2, Boolean.class));
    }

    void put(UUID session, UUID enrolment) {
        access.edit(SESSION, session);
        access.see(ENROLMENT, enrolment);
        take(progress.lock(enrolment), session, true);
    }

    void remove(UUID session, UUID enrolment) {
        access.edit(SESSION, session);
        progress.lock(enrolment);
        leave(enrolment, session);
    }

    void attendance(UUID session, Map<UUID, String> given) {
        access.edit(SESSION, session);
        if (given == null || !java.util.Set.of("BOOKED", "CAME", "MISSED").containsAll(given.values())) throw Problem.invalid("Say for each person whether they came.");
        var s = db.fetchSingle("SELECT lesson, date, state FROM learning.session WHERE id = ?::uuid", session);
        if (!s.get(2).equals("PLANNED")) throw Problem.conflict("This session is cancelled.");
        if (s.get(1, LocalDate.class).isAfter(companies.get().today())) throw Problem.conflict("This session is still to come. Say who came on the day itself.");
        var lesson = s.get(0, UUID.class);
        // Enrolments first and in one order, as everywhere, so nobody waits for each other.
        var all = given.keySet().stream().sorted(java.util.Comparator.comparing(UUID::toString)).toList();
        for (var id : all) {
            var e = progress.lock(id);
            var state = given.get(id);
            var before = db.fetchOne("SELECT state FROM learning.session_place WHERE session_id = ?::uuid AND enrolment_id = ?::uuid FOR UPDATE", session, id);
            if (before == null) throw Problem.conflict(e.learner() + " has no place in this session any more. Reload the page.");
            if (before.get(0).equals(state)) continue;
            if (e.state().equals("DONE") && before.get(0).equals("CAME")) throw Problem.conflict(e.learner() + " finished the course with this session. Withdraw the certificate if that was wrong.");
            db.execute("UPDATE learning.session_place SET state = ? WHERE session_id = ?::uuid AND enrolment_id = ?::uuid", state, session, id);
            if (!e.active()) continue;
            if (state.equals("CAME")) progress.done(e, lesson);
            else if (db.fetchOne("SELECT 1 FROM learning.session_place p JOIN learning.session o ON o.id = p.session_id WHERE p.enrolment_id = ?::uuid AND o.lesson = ?::uuid AND p.state = 'CAME' LIMIT 1", id, lesson) == null) progress.notDone(e, lesson);
        }
        history.add(SESSION, session, "attendance saved");
    }
}
