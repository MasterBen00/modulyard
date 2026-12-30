package com.modulyard.garage.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.repairs.RepairDesk;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Which car stands on which lift, and when there is room for one more. */
@Component
class Planner {

    /** Times on a lift that are not needed any more: the repair was called off, or was ready sooner. */
    private static final String TIDY = "DELETE FROM garage.slot s USING repairs.job j WHERE j.id = s.job_id AND (j.state = 'CANCELLED' OR j.archived_at IS NOT NULL OR j.state IN ('READY', 'RETURNED') AND s.starts_at > now())";

    /** @param id null for a new one */
    record Put(UUID id, UUID job, UUID bay, OffsetDateTime startsAt, OffsetDateTime endsAt, UUID person, boolean waits, String note) {}
    record Day(LocalDate day, List<OffsetDateTime> times) {}
    record Load(LocalDate day, boolean open, int planned, int room) {}
    private record Taken(UUID bay, OffsetDateTime from, OffsetDateTime to, boolean online) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final RepairDesk desk;

    Planner(DSLContext db, Company.Current companies, Settings settings, RepairDesk desk) {
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.desk = desk;
    }

    OffsetDateTime at(LocalDate day, java.time.LocalTime time) { return day.atTime(time).atZone(companies.get().timeZone()).toOffsetDateTime(); }
    static boolean open(Settings.Values s, LocalDate day) { return s.days().contains(day.getDayOfWeek().getValue()) && !s.closed().contains(day); }
    void tidy() { db.execute(TIDY); }

    /** As long as the chosen work takes, and never longer than one day: then the car stays on the lift until the evening. */
    int minutes(List<UUID> faults) {
        var s = settings.get();
        int sum = faults.isEmpty() ? 0 : db.fetchSingle("SELECT coalesce(sum(minutes), 0)::int FROM repairs.fault WHERE id = ANY(?::uuid[])", (Object) faults.toArray(UUID[]::new)).get(0, Integer.class);
        return (int) Math.min(Math.max(sum, s.leastMinutes()), Duration.between(s.opens(), s.closes()).toMinutes());
    }

    UUID put(Put p, boolean online) {
        if (p.bay() == null) throw Problem.invalidField("bay", "Choose where.");
        if (p.startsAt() == null) throw Problem.invalidField("startsAt", "Choose when.");
        if (p.endsAt() == null || !p.endsAt().isAfter(p.startsAt())) throw Problem.invalidField("endsAt", "Choose a time after the start.");
        if (Duration.between(p.startsAt(), p.endsAt()).toDays() > 30) throw Problem.invalidField("endsAt", "Use at most 30 days.");
        // One planner at a time on this lift, so two people get a clear answer instead of an error.
        var bay = db.fetchOne("SELECT name, out_of_use FROM garage.bay WHERE id = ?::uuid AND archived_at IS NULL FOR UPDATE", p.bay());
        if (bay == null) throw Problem.notFound();
        if (bay.get(1, Boolean.class)) throw Problem.invalidField("bay", bay.get(0) + " is out of use.");
        var job = db.fetchOne("SELECT number, state FROM repairs.job WHERE id = ?::uuid AND archived_at IS NULL", p.job());
        if (job == null) throw Problem.notFound();
        if (List.of("READY", "RETURNED", "CANCELLED").contains(job.get(1, String.class))) throw Problem.conflict("Repair " + job.get(0) + " is done already.");
        tidy();
        var other = db.fetchOne("SELECT j.number, s.starts_at FROM garage.slot s JOIN repairs.job j ON j.id = s.job_id WHERE s.bay_id = ?::uuid AND s.id IS DISTINCT FROM ?::uuid AND tstzrange(s.starts_at, s.ends_at) && tstzrange(?::timestamptz, ?::timestamptz) ORDER BY s.starts_at LIMIT 1", p.bay(), p.id(), p.startsAt(), p.endsAt());
        if (other != null) throw Problem.invalidField("startsAt", other.get(0) + " is on " + bay.get(0) + " at that time, from " + companies.get().moment(other.get(1, OffsetDateTime.class)) + ".");
        var note = Settings.blank(p.note());
        if (note != null && note.length() > 500) throw Problem.invalidField("note", "Use at most 500 characters.");
        UUID id;
        if (p.id() == null) id = db.fetchSingle("INSERT INTO garage.slot (company_id, bay_id, job_id, starts_at, ends_at, person_id, waits, note, online) VALUES (?::uuid, ?::uuid, ?::uuid, ?::timestamptz, ?::timestamptz, ?::uuid, ?, ?, ?) RETURNING id", Actor.current().requireCompany(), p.bay(), p.job(), p.startsAt(), p.endsAt(), p.person(), p.waits(), note, online).get(0, UUID.class);
        else {
            id = p.id();
            if (db.execute("UPDATE garage.slot SET bay_id = ?::uuid, starts_at = ?::timestamptz, ends_at = ?::timestamptz, person_id = ?::uuid, waits = ?, note = ? WHERE id = ?::uuid AND job_id = ?::uuid", p.bay(), p.startsAt(), p.endsAt(), p.person(), p.waits(), note, id, p.job()) == 0) throw Problem.notFound();
        }
        desk.comesAt(p.job(), db.fetchSingle("SELECT min(starts_at) FROM garage.slot WHERE job_id = ?::uuid", p.job()).get(0, OffsetDateTime.class));
        return id;
    }
    void remove(UUID slot) { if (db.execute("DELETE FROM garage.slot WHERE id = ?::uuid", slot) == 0) throw Problem.notFound(); }

    // ---- room for one more

    private List<Taken> taken(LocalDate from, LocalDate to) {
        tidy();
        return db.fetch("SELECT bay_id, starts_at, ends_at, online FROM garage.slot WHERE starts_at < ?::timestamptz AND ends_at > ?::timestamptz", at(to.plusDays(1), java.time.LocalTime.MIN), at(from, java.time.LocalTime.MIN)).map(r -> new Taken(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, OffsetDateTime.class), r.get(3, Boolean.class)));
    }
    private List<UUID> bays(boolean online) { return db.fetch("SELECT id FROM garage.bay WHERE archived_at IS NULL AND NOT out_of_use AND (online OR NOT ?) ORDER BY place, name", online).getValues(0, UUID.class); }
    private static boolean free(List<Taken> taken, UUID bay, OffsetDateTime from, OffsetDateTime to) { return taken.stream().noneMatch(t -> t.bay().equals(bay) && t.from().isBefore(to) && t.to().isAfter(from)); }

    /** The times people can choose online, for two weeks. */
    List<Day> times(LocalDate from, int minutes) {
        var s = settings.get();
        var now = OffsetDateTime.now();
        var today = companies.get().today();
        var first = from == null || from.isBefore(today) ? today : from;
        var last = first.plusDays(13).isAfter(today.plusDays(s.aheadDays())) ? today.plusDays(s.aheadDays()) : first.plusDays(13);
        var days = new ArrayList<Day>();
        if (last.isBefore(first)) return days;
        var taken = taken(first, last);
        var bays = bays(true);
        for (var day = first; !day.isAfter(last); day = day.plusDays(1)) {
            if (!open(s, day)) continue;
            OffsetDateTime opens = at(day, s.opens()), closes = at(day, s.closes());
            if (s.onlineADay() != null && taken.stream().filter(t -> t.online() && !t.from().isBefore(opens) && t.from().isBefore(closes)).count() >= s.onlineADay()) continue;
            var times = new ArrayList<OffsetDateTime>();
            for (var t = opens; !t.plusMinutes(minutes).isAfter(closes); t = t.plusMinutes(30)) {
                var start = t;
                if (start.isAfter(now.plusHours(s.leadHours())) && bays.stream().anyMatch(b -> free(taken, b, start, start.plusMinutes(minutes)))) times.add(start);
            }
            if (!times.isEmpty()) days.add(new Day(day, times));
        }
        return days;
    }
    /** @return a lift that is free then, or null when somebody was faster */
    UUID bayFor(OffsetDateTime start, int minutes) {
        // Everybody who books online waits here for a moment, so the last free time goes to one person.
        db.fetch("SELECT id FROM garage.bay WHERE archived_at IS NULL ORDER BY id FOR UPDATE");
        var day = start.atZoneSameInstant(companies.get().timeZone()).toLocalDate();
        if (times(day, minutes).stream().noneMatch(d -> d.day().equals(day) && d.times().stream().anyMatch(t -> t.isEqual(start)))) return null;
        var taken = taken(day, day);
        return bays(true).stream().filter(b -> free(taken, b, start, start.plusMinutes(minutes))).findFirst().orElse(null);
    }
    /** How full the next days are, in minutes. */
    List<Load> load(LocalDate from, int days) {
        var s = settings.get();
        var last = from.plusDays(days - 1L);
        var taken = taken(from, last);
        int room = (int) Duration.between(s.opens(), s.closes()).toMinutes() * bays(false).size();
        var all = new ArrayList<Load>();
        for (var day = from; !day.isAfter(last); day = day.plusDays(1)) {
            OffsetDateTime opens = at(day, s.opens()), closes = at(day, s.closes());
            long planned = 0;
            for (var t : taken) {
                var a = t.from().isAfter(opens) ? t.from() : opens;
                var b = t.to().isBefore(closes) ? t.to() : closes;
                if (b.isAfter(a)) planned += Duration.between(a, b).toMinutes();
            }
            all.add(new Load(day, open(s, day), (int) planned, open(s, day) ? room : 0));
        }
        return all;
    }
}
