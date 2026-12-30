package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Groups for coaching centres. Planning a class puts each session lesson of the course on the next free day of its timetable, and everybody in it gets a place. */
@Configuration
class Classes {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<ClassDates> dates;
    private final Company.Current companies;

    Classes(DSLContext db, ObjectProvider<Records> records, ObjectProvider<ClassDates> dates, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.dates = dates;
        this.companies = companies;
    }

    @Bean
    RecordType learningClass() {
        return new RecordType(CLASS, "Class", "Classes", "learning.class", "name", Field.text("name", "Name, such as Evening group 3").asRequired().searchable(), Field.link("courseId", "Course", COURSE).asRequired(), Field.link("trainerId", "Trainer", Field.MEMBER),
                Field.choice("state", "State", "DRAFT", "Draft", "PLANNED", "Planned", "CANCELLED", "Cancelled").asReadOnly(), Field.of("startsOn", "Starts on or after", Kind.DATE).asRequired().startingWith("TODAY"), Field.of("endsOn", "Last day", Kind.DATE).asReadOnly(),
                Field.choice("kind", "Kind", "CLASSROOM", "Classroom", "ONLINE", "Online").asRequired().startingWith("CLASSROOM").hiddenInList(), Field.text("place", "Place").hiddenInList(), Field.text("link", "Address to join online").hiddenInList(), Field.of("places", "Places", Kind.WHOLE_NUMBER).asRequired().startingWith("20"),
                Field.lines("times", "Timetable", "learning.class_time", Field.choice("day", "Day", "MONDAY", "Monday", "TUESDAY", "Tuesday", "WEDNESDAY", "Wednesday", "THURSDAY", "Thursday", "FRIDAY", "Friday", "SATURDAY", "Saturday", "SUNDAY", "Sunday").asRequired(), Field.text("starts", "Time, such as 18:30").asRequired(), Field.of("minutes", "Minutes", Kind.WHOLE_NUMBER).asRequired().startingWith("60")),
                Field.lines("breaks", "No class from and until", "learning.class_break", Field.of("fromOn", "From", Kind.DATE).asRequired(), Field.of("untilOn", "Until", Kind.DATE).asRequired()),
                Field.lines("learners", "Who is in it", "learning.class_learner", Field.link("enrolmentId", "Learner", ENROLMENT).asRequired()), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-startsOn").beforeSave(this::check).afterSave(this::saved)
                .lockedWhen(r -> r.is("state", "CANCELLED") ? Optional.of("This class was cancelled.") : Optional.empty())
                .beforeArchive(r -> { if (!coming(r.id()).isEmpty()) throw Problem.conflict("Cancel this class first, so everybody is told."); })
                .action(new Action("plan", "Plan the dates", CLASS + ".edit", true, r -> r.is("state", "DRAFT"), this::plan))
                .action(new Action("cancel", "Cancel class", CLASS + ".edit", true, r -> r.is("state", "PLANNED"), this::cancel));
    }

    private void check(Draft d) {
        if (d.isNew()) d.set("state", "DRAFT");
        boolean planned = !d.isNew() && d.before().is("state", "PLANNED");
        if (planned) for (var name : List.of("courseId", "startsOn", "kind", "place", "link", "trainerId", "places")) if (!java.util.Objects.equals(d.get(name), d.before().get(name))) d.problem(name, "The dates are planned already. Change the sessions themselves.");
        if (planned && !times(d.lines("times")).equals(times(d.before().lines("times")))) d.problem("times", "The dates are planned already. Change the sessions themselves.");
        if (!(d.get("places") instanceof Integer places) || places < 1 || places > 1000) d.problem("places", "Enter between 1 and 1,000 places.");
        else if (d.lines("learners").size() > places) d.problem("learners", "There are only " + places + " places.");
        if ("CLASSROOM".equals(d.text("kind")) && d.text("place") == null) d.problem("place", "Say where it is.");
        if ("ONLINE".equals(d.text("kind")) && d.text("link") == null) d.problem("link", "Enter the address where people can join.");
        if (d.text("link") != null && !Content.isLink(d.text("link"))) d.problem("link", "Enter a complete address, such as https://meet.example.com/abc.");
        for (int i = 0; i < d.lines("times").size(); i++) {
            var line = d.lines("times").get(i);
            if (line.get("starts") instanceof String s && !s.matches("([01][0-9]|2[0-3]):[0-5][0-9]")) d.problem("times." + i + ".starts", "Enter a time such as 18:30.");
            if (line.get("minutes") instanceof Integer m && (m < 5 || m > 1440)) d.problem("times." + i + ".minutes", "Enter between 5 and 1440 minutes.");
        }
        for (int i = 0; i < d.lines("breaks").size(); i++) if (d.lines("breaks").get(i).get("fromOn") instanceof LocalDate from && d.lines("breaks").get(i).get("untilOn") instanceof LocalDate until && until.isBefore(from)) d.problem("breaks." + i + ".untilOn", "This is before the first day.");
        var seen = new HashSet<Object>();
        for (int i = 0; i < d.lines("learners").size(); i++) {
            var id = d.lines("learners").get(i).get("enrolmentId");
            if (id == null) continue;
            if (!seen.add(id)) d.problem("learners." + i + ".enrolmentId", "This person is listed twice.");
            else if (d.link("courseId") != null && db.fetchOne("SELECT 1 FROM learning.enrolment WHERE id = ?::uuid AND course_id = ?::uuid LIMIT 1", id, d.link("courseId")) == null) d.problem("learners." + i + ".enrolmentId", "This person learns in another course.");
        }
    }

    private static List<String> times(List<Map<String, Object>> lines) { return lines.stream().map(l -> l.get("day") + " " + l.get("starts") + " " + l.get("minutes")).toList(); }

    private List<UUID> coming(UUID group) { return db.fetch("SELECT id FROM learning.session WHERE class_id = ?::uuid AND state = 'PLANNED' AND starts_at > now() ORDER BY id", group).getValues(0, UUID.class); }

    /** People who joined later get the dates that are still to come, and whoever left gives them back. */
    private void saved(Rec r) {
        if (r.is("state", "PLANNED")) seats(r);
    }

    private void seats(Rec r) {
        var wanted = r.lines("learners").stream().map(l -> (UUID) l.get("enrolmentId")).collect(Collectors.toSet());
        var sessions = coming(r.id());
        // Only people of this class leave with it. Others may have chosen one of its dates themselves.
        var before = Set.copyOf(db.fetch("SELECT DISTINCT p.enrolment_id FROM learning.session_place p JOIN learning.session s ON s.id = p.session_id WHERE s.class_id = ?::uuid AND p.by_class", r.id()).getValues(0, UUID.class));
        for (var id : before.stream().filter(e -> !wanted.contains(e)).sorted(Comparator.comparing(UUID::toString)).toList()) for (var s : sessions) dates.getObject().unseat(id, s);
        for (var id : wanted.stream().sorted(Comparator.comparing(UUID::toString)).toList()) {
            if (db.fetchOne("SELECT 1 FROM learning.enrolment WHERE id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL LIMIT 1", id) == null) continue;
            for (var s : sessions) dates.getObject().seat(id, s);
            db.execute("UPDATE learning.session_place SET by_class = true WHERE enrolment_id = ?::uuid AND session_id = ANY(?::uuid[])", id, (Object) sessions.toArray(UUID[]::new));
        }
    }

    private void plan(Rec r) {
        var topics = dates.getObject().topics(r.link("courseId"));
        if (topics.isEmpty()) throw Problem.conflict("This course has no session lessons. Add them to the course and publish it.");
        var times = r.lines("times").stream().sorted(Comparator.comparing(l -> (String) l.get("starts"))).toList();
        if (times.isEmpty()) throw Problem.conflict("Fill in the timetable first.");
        var day = r.date("startsOn").isBefore(companies.get().today()) ? companies.get().today() : r.date("startsOn");
        var now = java.time.ZonedDateTime.now(companies.get().timeZone()).toLocalDateTime();
        var last = day.plusYears(3);
        LocalDate end = null;
        int next = 0;
        for (; next < topics.size() && day.isBefore(last); day = day.plusDays(1)) {
            var on = day;
            if (r.lines("breaks").stream().anyMatch(b -> !on.isBefore((LocalDate) b.get("fromOn")) && !on.isAfter((LocalDate) b.get("untilOn")))) continue;
            for (var t : times) {
                if (next == topics.size() || DayOfWeek.valueOf((String) t.get("day")) != day.getDayOfWeek() || !day.atTime(java.time.LocalTime.parse((String) t.get("starts"))).isAfter(now)) continue;
                dates.getObject().plan(r.link("courseId"), new ClassDates.Plan(topics.get(next++).lesson(), r.text("kind"), day, (String) t.get("starts"), (Integer) t.get("minutes"), r.text("place"), r.text("link"), (Integer) r.get("places")), r.link("trainerId"), r.id());
                end = day;
            }
        }
        if (next < topics.size()) throw Problem.conflict("The breaks leave no room for all " + topics.size() + " lessons.");
        records.getObject().set(CLASS, r.id(), Map.of("state", "PLANNED", "endsOn", end), topics.size() + " dates planned");
        seats(r);
    }

    private void cancel(Rec r) {
        for (var id : coming(r.id())) dates.getObject().cancel(records.getObject().lock(SESSION, id));
        records.getObject().set(CLASS, r.id(), Map.of("state", "CANCELLED"), "cancelled");
    }
}
