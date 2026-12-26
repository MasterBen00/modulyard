package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Arriving and leaving: from the web page, from devices, typed in, and corrected. */
@Component
class Clock implements Decisions.Handler {

    /** Longer than this between arriving and leaving means that one of the two was forgotten. */
    static final Duration LONGEST = Duration.ofHours(18);
    private static final Duration NEAR_START = Duration.ofHours(2);
    private static final Duration NEAR_SHIFT = Duration.ofHours(8);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    record Session(UUID id, LocalDate day, Instant from, Instant to, String source) {
        boolean open() { return from != null && to == null; }
        boolean typed() { return source.equals("HAND") || source.equals("CORRECTION"); }
    }
    private record Event(Instant at, boolean in) {}
    private record Pair(Instant from, Instant to) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final People people;
    private final Planning planning;
    private final Decisions decisions;

    Clock(DSLContext db, ObjectProvider<Records> records, Company.Current companies, People people, Planning planning, Decisions decisions) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.people = people;
        this.planning = planning;
        this.decisions = decisions;
    }

    List<Session> sessions(UUID employee, LocalDate from, LocalDate to) {
        return db.resultQuery("SELECT id, day, started_at, ended_at, source FROM hr.attendance WHERE employee_id = ?::uuid AND archived_at IS NULL AND day BETWEEN ?::date AND ?::date ORDER BY coalesce(started_at, ended_at)", employee, from, to)
                .fetch(r -> new Session(r.get(0, UUID.class), r.get(1, LocalDate.class), instant(r.get(2, OffsetDateTime.class)), instant(r.get(3, OffsetDateTime.class)), r.get(4, String.class)));
    }

    static Instant instant(OffsetDateTime at) { return at == null ? null : at.toInstant(); }

    /** The one the person is in now, or null. */
    Session open(UUID employee, Instant now) {
        var day = LocalDate.ofInstant(now, ZoneOffset.UTC);
        return sessions(employee, day.minusDays(2), day.plusDays(1)).stream().filter(s -> s.open() && !s.from().isAfter(now) && s.from().plus(LONGEST).isAfter(now)).reduce((a, b) -> b).orElse(null);
    }

    // ---- button and devices

    boolean known(String key) { return db.fetchOne("SELECT 1 FROM hr.punch WHERE key = ? LIMIT 1", key) != null; }

    /**
     * @param direction IN, OUT, or null when the device does not know
     * @param key the same key is taken once, so sending it again is harmless
     * @return "saved", "known" when it came before, or "ignored" when it adds nothing, such as a card swiped twice
     */
    String punch(Person someone, Instant at, String direction, String source, String device, String key) {
        var person = people.lock(someone.id());
        if (known(key)) return "known";
        if (at.isAfter(Instant.now().plus(Duration.ofMinutes(5)))) throw Problem.invalidField("at", "This time is in the future.");
        var local = LocalDate.ofInstant(at, ZoneOffset.UTC);
        var book = planning.book(List.of(person.id()), local.minusDays(2), local.plusDays(2));
        var near = sessions(person.id(), local.minusDays(2), local.plusDays(2));
        var day = day(book, person, near, at, direction);
        if (!book.employed(person, day)) throw Problem.invalid(person.name() + " did not work here on " + companies.get().date(day) + ".");
        boolean twice = near.stream().anyMatch(s -> close(s.from(), at) && !"OUT".equals(direction) || close(s.to(), at) && !"IN".equals(direction) || source.equals("DEVICE") && direction == null && (close(s.from(), at) || close(s.to(), at)));
        UUID session = twice ? null : place(person, book.zone(person.id(), day), day, near, at, direction, source);
        db.execute("INSERT INTO hr.punch (company_id, employee_id, at, direction, source, device, key, attendance_id) VALUES (?::uuid, ?::uuid, ?::timestamptz, ?, ?, ?, ?, ?::uuid)",
                Actor.current().requireCompany(), person.id(), at.atOffset(ZoneOffset.UTC), direction, source, device, key, session);
        return session == null ? "ignored" : "saved";
    }

    private static boolean close(Instant one, Instant other) { return one != null && Duration.between(one, other).abs().compareTo(Duration.ofMinutes(1)) < 0; }

    /** The working day this belongs to. A night shift belongs to the day it starts. */
    private LocalDate day(Planning.Book book, Person person, List<Session> near, Instant at, String direction) {
        var open = "IN".equals(direction) ? null : near.stream().filter(s -> s.open() && !s.typed() && s.from().isBefore(at) && s.from().plus(LONGEST).isAfter(at)).reduce((a, b) -> b).orElse(null);
        if (open != null && "OUT".equals(direction)) return open.day();
        var date = LocalDate.ofInstant(at, book.zone(person.id(), LocalDate.ofInstant(at, ZoneOffset.UTC)));
        LocalDate starts = null, nearest = null;
        Duration toStart = NEAR_START, toShift = NEAR_SHIFT;
        for (var day = date.minusDays(1); !day.isAfter(date.plusDays(1)); day = day.plusDays(1)) {
            var plan = book.day(person.id(), day);
            // On their first day, the evening before is nobody's shift.
            if (plan.shift() == null || !book.employed(person, day)) continue;
            var from = plan.shift().startsAt(day, plan.zone());
            var to = plan.shift().endsAt(day, plan.zone());
            var before = Duration.between(at, from);
            if (before.abs().compareTo(toStart) <= 0) { starts = day; toStart = before.abs(); }
            var away = at.isBefore(from) ? before : at.isAfter(to) ? Duration.between(to, at) : Duration.ZERO;
            if (away.compareTo(toShift) <= 0) { nearest = day; toShift = away; }
        }
        if (open != null) {
            var plan = book.day(person.id(), open.day());
            boolean leaving = plan.shift() != null && Duration.between(plan.shift().endsAt(open.day(), plan.zone()), at).abs().compareTo(toStart) <= 0;
            if (starts == null || leaving) return open.day();
        }
        return starts != null ? starts : nearest != null ? nearest : date;
    }

    /** Puts one moment between the others of its day and pairs them again, so it does not matter in which order they arrive. */
    private UUID place(Person person, ZoneId zone, LocalDate day, List<Session> near, Instant at, String direction, String source) {
        var own = near.stream().filter(s -> s.day().equals(day) && !s.typed()).toList();
        var typed = near.stream().filter(Session::typed).toList();
        var events = new ArrayList<Event>();
        for (var s : own) {
            if (s.from() != null) events.add(new Event(s.from(), true));
            if (s.to() != null) events.add(new Event(s.to(), false));
        }
        boolean last = events.stream().noneMatch(e -> e.at().isAfter(at));
        events.sort(Comparator.comparing(Event::at));
        boolean in = direction == null ? events.isEmpty() || !events.getLast().in() : direction.equals("IN");
        events.add(new Event(at, in));
        events.sort(Comparator.comparing(Event::at));
        if (direction == null && !last) for (int i = 0; i < events.size(); i++) events.set(i, new Event(events.get(i).at(), i % 2 == 0));
        var pairs = new ArrayList<Pair>();
        Instant from = null;
        for (var event : events) {
            if (event.in()) {
                if (from != null) pairs.add(new Pair(from, null));
                from = event.at();
            } else {
                pairs.add(new Pair(from, event.at()));
                from = null;
            }
        }
        if (from != null) pairs.add(new Pair(from, null));
        // What somebody typed or corrected stays; the device's moment is kept beside it.
        for (var pair : pairs) for (var s : typed) if (meets(pair.from(), pair.to(), s.from(), s.to())) return null;
        UUID result = null;
        for (int i = 0; i < pairs.size(); i++) {
            var pair = pairs.get(i);
            var values = new HashMap<String, Object>();
            values.put("startedAt", moment(pair.from()));
            values.put("endedAt", moment(pair.to()));
            values.put("fromTime", local(pair.from(), zone));
            values.put("toTime", local(pair.to(), zone));
            UUID id;
            if (i < own.size()) {
                id = own.get(i).id();
                if (!Objects.equals(own.get(i).from(), pair.from()) || !Objects.equals(own.get(i).to(), pair.to())) records.getObject().set(ATTENDANCE, id, values, "clock");
            } else {
                id = db.fetchSingle("INSERT INTO hr.attendance (company_id, name, employee_id, day, from_time, to_time, started_at, ended_at, source, owner_id, created_by) VALUES (?::uuid, ?, ?::uuid, ?::date, ?, ?, ?::timestamptz, ?::timestamptz, ?, ?::uuid, ?::uuid) RETURNING id",
                        Actor.current().requireCompany(), name(person, day), person.id(), day, values.get("fromTime"), values.get("toTime"), values.get("startedAt"), values.get("endedAt"), source, person.userId(), Actor.current().userId()).get(0, UUID.class);
            }
            if (at.equals(pair.from()) || at.equals(pair.to())) result = id;
        }
        for (int i = pairs.size(); i < own.size(); i++) db.execute("UPDATE hr.attendance SET archived_at = now(), version = version + 1 WHERE id = ?::uuid", own.get(i).id());
        return result;
    }

    private String name(Person person, LocalDate day) { return person.name() + ", " + companies.get().date(day); }
    private static OffsetDateTime moment(Instant at) { return at == null ? null : at.atOffset(ZoneOffset.UTC); }
    private static String local(Instant at, ZoneId zone) { return at == null ? null : TIME.format(at.atZone(zone)); }

    /** A missing arrival or leaving is one moment long. */
    private static boolean meets(Instant from, Instant to, Instant otherFrom, Instant otherTo) {
        var a = from == null ? to : from;
        var b = to == null ? from : to;
        var c = otherFrom == null ? otherTo : otherFrom;
        var d = otherTo == null ? otherFrom : otherTo;
        return a.isBefore(d) && c.isBefore(b) || a.equals(c) || a.equals(b) && !a.isBefore(c) && a.isBefore(d) || c.equals(d) && !c.isBefore(a) && c.isBefore(b);
    }

    // ---- typed in or imported

    void check(Draft draft) {
        var person = people.lock(draft.link("employeeId"));
        Planning.time(draft, "fromTime");
        Planning.time(draft, "toTime");
        if (draft.get("day") == null) return;
        var day = draft.date("day");
        var from = draft.text("fromTime");
        var to = draft.text("toTime");
        if (from == null && to == null) draft.problem("fromTime", "Enter when the person arrived or left.");
        if (from != null && from.equals(to)) draft.problem("toTime", "This is the same as the arrival.");
        if (day.isAfter(companies.get().today())) draft.problem("day", "This day is still to come.");
        var book = planning.book(List.of(person.id()), day, day);
        if (!book.employed(person, day)) draft.problem("day", person.name() + " did not work here on that day.");
        if (!draft.isNew() && !draft.before().get("employeeId").equals(draft.get("employeeId"))) draft.problem("employeeId", "Archive this line and add one for the other person.");
        if (!draft.problems().isEmpty()) return;
        draft.set("name", name(person, day));
        draft.set("ownerId", person.userId());
        boolean same = !draft.isNew() && List.of("day", "fromTime", "toTime").stream().allMatch(f -> Objects.equals(draft.get(f), draft.before().get(f)));
        if (same) return;
        draft.set("source", "HAND");
        var plan = book.day(person.id(), day);
        var started = from == null ? null : place(LocalTime.parse(from), plan);
        var ended = to == null ? null : place(LocalTime.parse(to), plan);
        // Leaving is the first such time after arriving, so it can be on the next day.
        if (started != null && ended != null) {
            ended = LocalDate.ofInstant(started, plan.zone()).atTime(LocalTime.parse(to)).atZone(plan.zone()).toInstant();
            if (!ended.isAfter(started)) ended = LocalDate.ofInstant(started, plan.zone()).plusDays(1).atTime(LocalTime.parse(to)).atZone(plan.zone()).toInstant();
        }
        draft.set("startedAt", moment(started));
        draft.set("endedAt", moment(ended));
        for (var other : sessions(person.id(), day.minusDays(1), day.plusDays(1))) {
            if (!draft.isNew() && other.id().equals(draft.before().id()) || !meets(started, ended, other.from(), other.to())) continue;
            draft.problem("fromTime", "There is already attendance then, from " + Objects.requireNonNullElse(local(other.from(), plan.zone()), "?") + " to " + Objects.requireNonNullElse(local(other.to(), plan.zone()), "?") + ".");
        }
    }

    /** For a shift over midnight, "00:30" is on the next day. */
    private static Instant place(LocalTime time, Planning.Plan plan) {
        var same = plan.date().atTime(time).atZone(plan.zone()).toInstant();
        var shift = plan.shift();
        if (shift == null || shift.ends().isAfter(shift.starts())) return same;
        var next = plan.date().plusDays(1).atTime(time).atZone(plan.zone()).toInstant();
        var early = Duration.between(same, shift.startsAt(plan.date(), plan.zone()));
        var late = Duration.between(shift.endsAt(plan.date(), plan.zone()), next);
        return early.compareTo(late) > 0 ? next : same;
    }

    // ---- corrections

    void checkCorrection(Draft draft) {
        var person = people.lock(draft.link("employeeId"));
        Planning.time(draft, "fromTime");
        Planning.time(draft, "toTime");
        var line = draft.link("attendanceId");
        if (line != null) {
            var row = db.fetchOne("SELECT day FROM hr.attendance WHERE id = ?::uuid AND employee_id = ?::uuid AND archived_at IS NULL", line, person.id());
            if (row == null) throw Problem.invalidField("attendanceId", "This attendance is not there any more.");
            draft.set("day", row.get(0, LocalDate.class));
            if (db.fetchOne("SELECT 1 FROM hr.correction WHERE attendance_id = ?::uuid AND state = 'WAITING' LIMIT 1", line) != null) draft.problem("day", "A correction of this is already waiting.");
        }
        if (draft.get("day") == null) return;
        if (draft.date("day").isAfter(companies.get().today())) draft.problem("day", "This day is still to come.");
        if (!person.employedOn(draft.date("day"))) draft.problem("day", person.name() + " did not work here on that day.");
        if (draft.yes("remove") && line == null) draft.problem("remove", "Choose which attendance to take away.");
        if (!draft.yes("remove") && draft.get("fromTime") == null && draft.get("toTime") == null) draft.problem("fromTime", "Enter when you arrived or left.");
        if (draft.get("fromTime") != null && draft.get("fromTime").equals(draft.get("toTime"))) draft.problem("toTime", "This is the same as the arrival.");
        draft.set("state", "WAITING");
        draft.set("ownerId", person.userId());
        draft.set("name", person.name() + ", " + companies.get().date(draft.date("day")) + ", " + (draft.yes("remove") ? "take away" : Objects.requireNonNullElse(draft.text("fromTime"), "?") + " to " + Objects.requireNonNullElse(draft.text("toTime"), "?")));
    }

    void correctionSaved(Rec correction) {
        if (correction.version() == 1) decisions.ask(CORRECTION, correction.id(), people.get(correction.link("employeeId")), "Attendance of " + correction.text("name"), null);
    }

    @Override public String type() { return CORRECTION; }

    /** Uses the same checks as typing it in. The old times stay in the attendance's history. */
    @Override
    public void approved(Rec correction, Person person) {
        Actor.withModuleRights(() -> {
            var store = records.getObject();
            var line = correction.link("attendanceId");
            if (line != null && correction.yes("remove")) {
                store.archive(ATTENDANCE, line, true);
                return null;
            }
            var values = new HashMap<String, Object>();
            values.put("day", correction.get("day"));
            values.put("fromTime", correction.get("fromTime"));
            values.put("toTime", correction.get("toTime"));
            if (line == null) {
                values.put("employeeId", person.id());
                line = store.make(ATTENDANCE, values);
            } else {
                var before = store.get(ATTENDANCE, line);
                if (before.archived()) throw Problem.conflict("This attendance was taken away meanwhile. Refuse the correction.");
                store.change(ATTENDANCE, line, before.version(), values);
            }
            store.set(ATTENDANCE, line, Map.of("source", "CORRECTION"), "corrected");
            return null;
        });
    }
}
