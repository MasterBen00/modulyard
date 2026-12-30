package com.modulyard.bookings.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Knows who and what is free, and why not. Everything that takes a place goes through here. */
@Component
class Places {

    /** @param needs what is booked together: the name of each need, and who or what can fill it */
    record Service(UUID id, String name, String kind, int capacity, int minutes, int prepare, int clean, int step, UUID item, BigDecimal price, boolean perPerson, BigDecimal depositPercent,
            int noticeHours, int windowDays, UUID cancelRule, boolean online, UUID branch, String about, boolean archived, ZoneId zone, Map<String, List<UUID>> needs) {
        boolean isClass() { return kind.equals("CLASS"); }
        Set<UUID> all() { return needs.values().stream().flatMap(List::stream).collect(Collectors.toCollection(LinkedHashSet::new)); }
    }
    /** A clock time that was agreed, and the moments it stands for. */
    record Slot(LocalDate date, String time, int minutes, ZoneId zone, Instant from, Instant to) {}
    /** @param text for staff; @param neutral for customers, without anything about others; @param resource who or what it is about, or null */
    record Reason(String code, String text, String neutral, UUID resource) {}
    /** Leaves out what is being changed itself. */
    record Except(UUID booking, UUID session, UUID hold) {
        static final Except NOTHING = new Except(null, null, null);
        static Except booking(UUID id) { return new Except(id, null, null); }
    }
    record Open(Instant from, Instant to) {}
    record Taken(Instant from, Instant to, Instant start, Instant end, UUID booking, UUID session, UUID hold, String label) {}
    /** @param hours without the breaks taken out; @param open what is left; @param closed why there are no hours at all, or null */
    record Day(List<Open> hours, List<Open> open, List<Pause> breaks, Reason closed) {}
    record Pause(String name, Open time) {}
    record Resource(UUID id, String name, String kind, UUID branch, UUID user, UUID schedule, boolean archived, ZoneId zone) {}

    private static final String TAKEN_TEXT = "This time is already taken.", CLOSED_TEXT = "We are not open for this then.";
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

    private final DSLContext db;
    private final Company.Current companies;

    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.Busy> busy;

    Places(DSLContext db, Company.Current companies, org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.Busy> busy) {
        this.busy = busy;
        this.db = db;
        this.companies = companies;
    }

    // ---- clock times and moments

    /** A branch keeps its own time zone. Without one it is the company's. */
    ZoneId zone(UUID branch) {
        return ZoneId.of(db.fetchSingle("SELECT coalesce((SELECT time_zone FROM bookings.branch_zone WHERE branch_id = ?::uuid), (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))", branch).get(0, String.class));
    }

    private static Instant moment(LocalDate date, String time, ZoneId zone) {
        return (time.equals("24:00") ? date.plusDays(1).atStartOfDay(zone) : ZonedDateTime.of(date, LocalTime.parse(time), zone)).toInstant();
    }

    /** Null when the clocks jump over this time on that day. A time that comes twice is the first one. */
    static Slot slot(LocalDate date, String time, int minutes, ZoneId zone) {
        var start = ZonedDateTime.of(date, LocalTime.parse(time), zone);
        if (!start.toLocalTime().equals(LocalTime.parse(time))) return null;
        return new Slot(date, time, minutes, zone, start.toInstant(), start.toInstant().plusSeconds(minutes * 60L));
    }

    static boolean isTime(String text) { return text != null && text.matches("([01][0-9]|2[0-3]):[0-5][0-9]"); }

    static String clock(Instant moment, ZoneId zone) { return moment.atZone(zone).format(CLOCK); }

    static Instant instant(Object moment) { return ((OffsetDateTime) moment).toInstant(); }

    // ---- services and resources

    Service service(UUID id) {
        var r = db.fetchOne("SELECT name, kind, capacity, minutes, prepare_minutes, clean_minutes, step_minutes, item_id, price, per_person, deposit_percent, notice_hours, window_days, cancel_rule_id, online, branch_id, about, archived_at IS NOT NULL FROM bookings.service WHERE id = ?::uuid", id);
        if (r == null) throw Problem.notFound();
        var needs = new LinkedHashMap<String, List<UUID>>();
        for (var n : db.fetch("SELECT n.need, n.resource_id FROM bookings.service_need n JOIN bookings.resource x ON x.id = n.resource_id WHERE n.parent_id = ?::uuid AND x.archived_at IS NULL ORDER BY n.position", id)) {
            needs.computeIfAbsent(n.get(0, String.class), k -> new ArrayList<>()).add(n.get(1, UUID.class));
        }
        var branch = r.get(15, UUID.class);
        return new Service(id, r.get(0, String.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, UUID.class), r.get(8, BigDecimal.class),
                r.get(9, Boolean.class), r.get(10, BigDecimal.class), r.get(11, Integer.class), r.get(12, Integer.class), r.get(13, UUID.class), r.get(14, Boolean.class), branch, r.get(16, String.class), r.get(17, Boolean.class), zone(branch), needs);
    }

    /** Everyone else who wants one of these waits until this transaction ends. Always in the same order, so nobody waits in a circle. */
    @Transactional
    public void lock(Collection<UUID> resources) {
        var ids = resources.toArray(UUID[]::new);
        var locked = db.fetch("""
                SELECT x.id FROM bookings.resource x WHERE x.id = ANY(?::uuid[])
                    OR x.user_id IN (SELECT user_id FROM bookings.resource WHERE id = ANY(?::uuid[]))
                ORDER BY x.id FOR NO KEY UPDATE""", ids, ids).getValues(0, UUID.class);
        db.execute("DELETE FROM bookings.taken t USING bookings.hold h WHERE h.id = t.hold_id AND h.ends_at <= clock_timestamp() AND t.resource_id = ANY(?::uuid[])", (Object) locked.toArray(UUID[]::new));
    }

    /** The days and what is taken for some resources, read once so that many times can be checked. */
    final class Plan {
        final Map<UUID, Resource> resources = new LinkedHashMap<>();
        private final Map<UUID, List<Taken>> taken = new HashMap<>();
        private final Map<UUID, List<Taken>> elsewhere = new HashMap<>();
        private final Map<UUID, Map<LocalDate, Day>> days = new HashMap<>();
        /** By person, not by resource. */
        private final Map<UUID, List<Open>> away = new HashMap<>();

        List<Taken> taken(UUID resource) { return taken.getOrDefault(resource, List.of()); }

        Day day(UUID resource, LocalDate date) { return days.get(resource).getOrDefault(date, new Day(List.of(), List.of(), List.of(), new Reason("CLOSED", "Closed.", CLOSED_TEXT, resource))); }

        /** Why this one cannot do it, or null when it can. */
        Reason problem(UUID id, Slot slot, int prepare, int clean, boolean anyHours) {
            var r = resources.get(id);
            if (r == null || r.archived()) return new Reason("ARCHIVED", (r == null ? "This" : r.name()) + " is not in use any more.", TAKEN_TEXT, id);
            var hours = anyHours ? null : hours(r, slot);
            if (hours != null) return hours;
            var clash = clash(r, slot, prepare, clean);
            return clash != null || anyHours ? clash : away(r, slot);
        }

        private Reason hours(Resource r, Slot slot) {
            var from = slot.from().atZone(r.zone()).toLocalDate();
            var to = slot.to().minusNanos(1).atZone(r.zone()).toLocalDate();
            var open = new ArrayList<Open>();
            for (var d = from; !d.isAfter(to); d = d.plusDays(1)) open.addAll(day(r.id(), d).open());
            if (covered(open, slot)) return null;
            for (var d = from; !d.isAfter(to); d = d.plusDays(1)) {
                var day = day(r.id(), d);
                if (day.closed() != null) return day.closed();
                for (var b : day.breaks()) if (b.time().from().isBefore(slot.to()) && b.time().to().isAfter(slot.from())) {
                    return new Reason("BREAK", r.name() + " has a break, " + b.name() + ", from " + clock(b.time().from(), r.zone()) + " to " + clock(b.time().to(), r.zone()) + ".", CLOSED_TEXT, r.id());
                }
            }
            return new Reason("HOURS", r.name() + " works " + day(r.id(), from).hours().stream().map(o -> clock(o.from(), r.zone()) + " to " + (o.to().atZone(r.zone()).toLocalTime().equals(LocalTime.MIDNIGHT) ? "24:00" : clock(o.to(), r.zone()))).collect(Collectors.joining(" and "))
                    + " that day.", CLOSED_TEXT, r.id());
        }

        /** What other modules and the person's own calendar say. Staff can still book then, in the way they book outside the hours. */
        private Reason away(Resource r, Slot slot) {
            return away.getOrDefault(r.user(), List.of()).stream().filter(o -> o.from().isBefore(slot.to()) && o.to().isAfter(slot.from())).findFirst()
                    .map(o -> new Reason("AWAY", r.name() + " has something else then. Look in their calendar, or book outside the hours.", TAKEN_TEXT, r.id())).orElse(null);
        }

        private Reason clash(Resource r, Slot slot, int prepare, int clean) {
            var from = slot.from().minusSeconds(prepare * 60L);
            var to = slot.to().plusSeconds(clean * 60L);
            Taken near = null;
            var occupied = java.util.stream.Stream.concat(taken(r.id()).stream(), elsewhere.getOrDefault(r.id(), List.of()).stream());
            for (var t : (Iterable<Taken>) occupied::iterator) if (t.from().isBefore(to) && t.to().isAfter(from)) {
                if (t.start().isBefore(slot.to()) && t.end().isAfter(slot.from())) {
                    var when = " from " + clock(t.start(), r.zone()) + " to " + clock(t.end(), r.zone()) + ".";
                    return new Reason(t.hold() == null ? "TAKEN" : "HOLD", r.name() + (t.hold() == null ? " is booked for " + t.label() + when : " is kept for someone who is booking now," + when), TAKEN_TEXT, r.id());
                }
                near = t;
            }
            if (near == null) return null;
            boolean before = !near.end().isAfter(slot.from());
            long ours = before ? prepare : clean, theirs = before ? (near.to().getEpochSecond() - near.end().getEpochSecond()) / 60 : (near.start().getEpochSecond() - near.from().getEpochSecond()) / 60;
            return new Reason("PREPARE", r.name() + " needs " + (ours + theirs) + " minutes to clean up and prepare " + (before ? "after " : "before ") + (near.label() == null ? "a time that is kept for someone" : near.label())
                    + (before ? ", which ends at " + clock(near.end(), r.zone()) : ", which starts at " + clock(near.start(), r.zone())) + ".", TAKEN_TEXT, r.id());
        }

        /**
         * One for every need that is not in the wanted ones yet. Keeps the order they are listed in.
         * @return null when it is not possible
         */
        List<UUID> choose(Service service, Slot slot, Collection<UUID> wanted, boolean anyHours) {
            var used = new LinkedHashSet<UUID>();
            for (var id : wanted) {
                if (problem(id, slot, service.prepare(), service.clean(), anyHours) != null) return null;
                if (!used.contains(id) && !anotherPerson(id, used)) return null;
                used.add(id);
            }
            var left = new ArrayList<List<UUID>>();
            var given = new ArrayList<>(used);
            for (var need : service.needs().values()) {
                var match = given.stream().filter(need::contains).findFirst();
                if (match.isPresent()) given.remove(match.get());
                else left.add(need.stream().filter(id -> problem(id, slot, service.prepare(), service.clean(), anyHours) == null).toList());
            }
            return fill(left, 0, used) ? List.copyOf(used) : null;
        }

        private boolean fill(List<List<UUID>> needs, int at, Set<UUID> used) {
            if (at == needs.size()) return true;
            for (var id : needs.get(at)) if (anotherPerson(id, used) && used.add(id)) {
                if (fill(needs, at + 1, used)) return true;
                used.remove(id);
            }
            return false;
        }

        private boolean anotherPerson(UUID id, Set<UUID> used) {
            var user = resources.get(id).user();
            return user == null || used.stream().noneMatch(x -> user.equals(resources.get(x).user()));
        }

        /** Every reason why the choice above found nothing. */
        List<Reason> why(Service service, Slot slot, Collection<UUID> wanted, boolean anyHours) {
            var found = new ArrayList<Reason>();
            for (var id : wanted) {
                var problem = problem(id, slot, service.prepare(), service.clean(), anyHours);
                if (problem != null) found.add(problem);
            }
            if (!found.isEmpty()) return found;
            for (var need : service.needs().values()) {
                if (wanted.stream().anyMatch(need::contains)) continue;
                var all = need.stream().map(id -> problem(id, slot, service.prepare(), service.clean(), anyHours)).toList();
                if (!all.contains(null)) found.addAll(all);
            }
            if (found.isEmpty()) found.add(new Reason("TAKEN", "One person, room or thing would be needed twice at the same time.", TAKEN_TEXT, null));
            return found;
        }
    }

    private static boolean covered(List<Open> open, Slot slot) {
        var at = slot.from();
        for (var o : open.stream().sorted(java.util.Comparator.comparing(Open::from)).toList()) {
            if (o.from().isAfter(at)) return false;
            if (o.to().isAfter(at)) at = o.to();
            if (!at.isBefore(slot.to())) return true;
        }
        return false;
    }

    /** @param locked after {@link #lock}: a hold that ends just now then still counts, as its row is still there */
    @Transactional(readOnly = true)
    public Plan plan(Collection<UUID> ids, LocalDate from, LocalDate to, Except except, boolean locked) {
        var plan = new Plan();
        var all = ids.toArray(UUID[]::new);
        var company = companies.get();
        var schedules = new java.util.HashSet<UUID>();
        for (var r : db.fetch("SELECT x.id, x.name, x.kind, x.branch_id, x.user_id, x.schedule_id, x.archived_at IS NOT NULL, coalesce(z.time_zone, ?) FROM bookings.resource x LEFT JOIN bookings.branch_zone z ON z.branch_id = x.branch_id WHERE x.id = ANY(?::uuid[])", company.timeZone().getId(), all)) {
            var found = new Resource(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, UUID.class), r.get(6, Boolean.class), ZoneId.of(r.get(7, String.class)));
            plan.resources.put(found.id(), found);
            schedules.add(found.schedule());
        }
        for (var t : db.fetch("""
                SELECT x.id, lower(t.during), upper(t.during), t.starts_at, t.ends_at, t.booking_id, t.session_id, t.hold_id, coalesce(b.number, s.name), t.resource_id
                  FROM bookings.taken t LEFT JOIN bookings.booking b ON b.id = t.booking_id LEFT JOIN bookings.session s ON s.id = t.session_id LEFT JOIN bookings.hold h ON h.id = t.hold_id
                  JOIN bookings.resource origin ON origin.id = t.resource_id
                  JOIN bookings.resource x ON x.id = ANY(?::uuid[]) AND (x.id = origin.id OR x.user_id = origin.user_id)
                 WHERE t.during && tstzrange(?::timestamptz, ?::timestamptz) AND (? OR h.id IS NULL OR h.ends_at > clock_timestamp())
                   AND t.booking_id IS DISTINCT FROM ?::uuid AND t.session_id IS DISTINCT FROM ?::uuid AND t.hold_id IS DISTINCT FROM ?::uuid ORDER BY t.starts_at""",
                all, from.minusDays(3).atStartOfDay(java.time.ZoneOffset.UTC).toOffsetDateTime(), to.plusDays(4).atStartOfDay(java.time.ZoneOffset.UTC).toOffsetDateTime(), locked,
                except.booking() == null ? NOBODY : except.booking(), except.session() == null ? NOBODY : except.session(), except.hold() == null ? NOBODY : except.hold())) {
            var resource = t.get(0, UUID.class);
            var occupied = resource.equals(t.get(9, UUID.class)) ? plan.taken : plan.elsewhere;
            occupied.computeIfAbsent(resource, k -> new ArrayList<>()).add(new Taken(t.get(1, OffsetDateTime.class).toInstant(), t.get(2, OffsetDateTime.class).toInstant(), t.get(3, OffsetDateTime.class).toInstant(), t.get(4, OffsetDateTime.class).toInstant(),
                    t.get(5, UUID.class), t.get(6, UUID.class), t.get(7, UUID.class), t.get(8, String.class)));
        }
        days(plan, schedules, from.minusDays(1), to.plusDays(1));
        var people = plan.resources.values().stream().map(Resource::user).filter(java.util.Objects::nonNull).distinct().toList();
        if (!people.isEmpty()) busy.stream().filter(b -> !(b instanceof BookedPeople) && !b.general())
                .flatMap(b -> b.between(people, from.minusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toOffsetDateTime(), to.plusDays(2).atStartOfDay(java.time.ZoneOffset.UTC).toOffsetDateTime()).stream())
                .forEach(s -> plan.away.computeIfAbsent(s.person(), k -> new ArrayList<>()).add(new Open(s.from().toInstant(), s.to().toInstant())));
        return plan;
    }

    private static final UUID NOBODY = new UUID(0, 0);

    private record Hours(String opens, String closes, String name) {}

    private void days(Plan plan, Set<UUID> schedules, LocalDate from, LocalDate to) {
        var ids = schedules.toArray(UUID[]::new);
        var hours = new HashMap<UUID, Map<DayOfWeek, List<Hours>>>();
        var breaks = new HashMap<UUID, Map<DayOfWeek, List<Hours>>>();
        var special = new HashMap<UUID, Map<LocalDate, List<Hours>>>();
        for (var r : db.fetch("SELECT parent_id, weekday, opens, closes FROM bookings.schedule_hours WHERE parent_id = ANY(?::uuid[]) ORDER BY opens", (Object) ids)) {
            hours.computeIfAbsent(r.get(0, UUID.class), k -> new HashMap<>()).computeIfAbsent(DayOfWeek.valueOf(r.get(1, String.class)), k -> new ArrayList<>()).add(new Hours(r.get(2, String.class), r.get(3, String.class), null));
        }
        for (var r : db.fetch("SELECT parent_id, weekday, starts, ends, name FROM bookings.schedule_break WHERE parent_id = ANY(?::uuid[]) ORDER BY starts", (Object) ids)) {
            for (var day : r.get(1) == null ? List.of(DayOfWeek.values()) : List.of(DayOfWeek.valueOf(r.get(1, String.class)))) {
                breaks.computeIfAbsent(r.get(0, UUID.class), k -> new HashMap<>()).computeIfAbsent(day, k -> new ArrayList<>()).add(new Hours(r.get(2, String.class), r.get(3, String.class), r.get(4, String.class)));
            }
        }
        for (var r : db.fetch("SELECT parent_id, date, opens, closes, name FROM bookings.special_date WHERE parent_id = ANY(?::uuid[]) AND date BETWEEN ?::date AND ?::date ORDER BY opens", ids, from, to)) {
            special.computeIfAbsent(r.get(0, UUID.class), k -> new HashMap<>()).computeIfAbsent(r.get(1, LocalDate.class), k -> new ArrayList<>()).add(new Hours(r.get(2, String.class), r.get(3, String.class), r.get(4, String.class)));
        }
        var off = db.fetch("SELECT name, starts_on, ends_on, resource_id, branch_id FROM bookings.day_off WHERE archived_at IS NULL AND ends_on >= ?::date AND starts_on <= ?::date ORDER BY resource_id NULLS LAST, starts_on", from, to);
        for (var x : plan.resources.values()) {
            var found = new HashMap<LocalDate, Day>();
            for (var d = from; !d.isAfter(to); d = d.plusDays(1)) {
                var date = d;
                var free = off.stream().filter(o -> !o.get(1, LocalDate.class).isAfter(date) && !o.get(2, LocalDate.class).isBefore(date) && (o.get(3) == null || o.get(3).equals(x.id())) && (o.get(4) == null || o.get(4).equals(x.branch()))).findFirst().orElse(null);
                if (free != null) {
                    found.put(d, new Day(List.of(), List.of(), List.of(), new Reason("DAY_OFF", x.name() + " is off: " + free.get(0, String.class) + ".", CLOSED_TEXT, x.id())));
                    continue;
                }
                var other = special.getOrDefault(x.schedule(), Map.of()).get(d);
                var usual = other != null ? other.stream().filter(h -> h.opens() != null).toList() : hours.getOrDefault(x.schedule(), Map.of()).getOrDefault(d.getDayOfWeek(), List.of());
                if (usual.isEmpty()) {
                    found.put(d, new Day(List.of(), List.of(), List.of(), new Reason(other != null ? "SPECIAL" : "CLOSED", x.name() + (other != null ? " is closed that day: " + other.getFirst().name() + "." : " does not work on " + d.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + "s."), CLOSED_TEXT, x.id())));
                    continue;
                }
                var open = usual.stream().map(h -> new Open(moment(date, h.opens(), x.zone()), moment(date, h.closes(), x.zone()))).toList();
                // Other hours on one date are complete by themselves, so the usual breaks do not count then.
                var pauses = other != null ? List.<Pause>of() : breaks.getOrDefault(x.schedule(), Map.of()).getOrDefault(d.getDayOfWeek(), List.of()).stream().map(h -> new Pause(h.name(), new Open(moment(date, h.opens(), x.zone()), moment(date, h.closes(), x.zone())))).toList();
                var left = open;
                for (var p : pauses) left = left.stream().flatMap(o -> without(o, p.time())).toList();
                found.put(d, new Day(open, left, pauses, null));
            }
            plan.days.put(x.id(), found);
        }
    }

    private static java.util.stream.Stream<Open> without(Open o, Open cut) {
        if (!cut.from().isBefore(o.to()) || !cut.to().isAfter(o.from())) return java.util.stream.Stream.of(o);
        return java.util.stream.Stream.of(new Open(o.from(), cut.from()), new Open(cut.to(), o.to())).filter(x -> x.from().isBefore(x.to()));
    }

    // ---- rules and free times

    /** The rules that customers always follow, and staff unless they may go around them. Null when all is well. */
    Reason rule(Service service, LocalDate date, Instant start) {
        var now = Instant.now();
        if (start.isBefore(now)) return new Reason("PAST", "This time has passed.", "This time has passed.", null);
        if (start.isBefore(now.plusSeconds(service.noticeHours() * 3600L))) {
            var text = "This needs to be booked at least " + (service.noticeHours() == 1 ? "1 hour" : service.noticeHours() + " hours") + " ahead.";
            return new Reason("NOTICE", text, text, null);
        }
        if (date.isAfter(com.modulyard.platform.Today.in(service.zone()).plusDays(service.windowDays()))) {
            var text = "This can be booked at most " + (service.windowDays() == 1 ? "1 day" : service.windowDays() + " days") + " ahead.";
            return new Reason("WINDOW", text, text, null);
        }
        return null;
    }

    record FreeDay(LocalDate date, List<String> times) {}

    /** @param strict leaves out what the rules do not allow; past times are always left out */
    @Transactional(readOnly = true)
    public List<FreeDay> free(Service service, LocalDate from, int days, int minutes, Collection<UUID> wanted, boolean strict, Except except) {
        var to = from.plusDays(days - 1);
        var ids = service.all();
        ids.addAll(wanted);
        var plan = plan(ids, from, to, except, false);
        var found = new TreeMap<LocalDate, TreeSet<String>>();
        for (var d = from; !d.isAfter(to); d = d.plusDays(1)) found.put(d, new TreeSet<>());
        if (service.needs().isEmpty()) return List.of();
        var now = Instant.now();
        for (var id : service.needs().values().iterator().next()) {
            for (var d = from.minusDays(1); !d.isAfter(to.plusDays(1)); d = d.plusDays(1)) for (var open : plan.day(id, d).open()) {
                for (var at = open.from(); at.isBefore(open.to()); at = at.plusSeconds(service.step() * 60L)) {
                    var local = at.atZone(service.zone());
                    var times = found.get(local.toLocalDate());
                    if (at.isBefore(now) || times == null || times.contains(local.format(CLOCK))) continue;
                    var slot = slot(local.toLocalDate(), local.format(CLOCK), minutes, service.zone());
                    if (slot == null || !slot.from().equals(at) || (strict && rule(service, slot.date(), at) != null)) continue;
                    if (plan.choose(service, slot, wanted, false) != null) times.add(slot.time());
                }
            }
        }
        return found.entrySet().stream().map(e -> new FreeDay(e.getKey(), List.copyOf(e.getValue()))).toList();
    }

    /** Why this time cannot be booked. Empty when it can. */
    @Transactional(readOnly = true)
    public List<Reason> why(Service service, LocalDate date, String time, int minutes, Collection<UUID> wanted, boolean strict, Except except) {
        var slot = slot(date, time, minutes, service.zone());
        if (slot == null) return List.of(skipped());
        var rule = strict ? rule(service, date, slot.from()) : null;
        if (rule != null) return List.of(rule);
        var ids = service.all();
        ids.addAll(wanted);
        var plan = plan(ids, date, date.plusDays(1), except, false);
        return plan.choose(service, slot, wanted, false) == null ? plan.why(service, slot, wanted, false) : List.of();
    }

    static Reason skipped() {
        var text = "This time does not exist on that day, because the clocks go forward.";
        return new Reason("CLOCK", text, text, null);
    }

    /** How much of the open time of a day is taken, in percent. For a class it is how many of its places are. */
    @Transactional(readOnly = true)
    public int full(Service service, LocalDate date, String time, Except except) {
        if (service.isClass()) {
            var s = db.fetchOne("SELECT id, capacity FROM bookings.session WHERE service_id = ?::uuid AND date = ?::date AND time = ? AND state = 'PLANNED' AND archived_at IS NULL LIMIT 1", service.id(), date, time);
            return s == null || s.get(1, Integer.class) == 0 ? 0 : used(s.get(0, UUID.class), except) * 100 / s.get(1, Integer.class);
        }
        if (service.needs().isEmpty()) return 0;
        var plan = plan(service.all(), date, date, except, false);
        long open = 0, gone = 0;
        for (var id : service.all()) for (var o : plan.day(id, date).open()) {
            open += o.to().getEpochSecond() - o.from().getEpochSecond();
            for (var t : plan.taken(id)) gone += Math.max(0, Math.min(o.to().getEpochSecond(), t.to().getEpochSecond()) - Math.max(o.from().getEpochSecond(), t.from().getEpochSecond()));
        }
        return open == 0 ? 0 : (int) Math.min(100, gone * 100 / open);
    }

    // ---- taking and giving back

    /**
     * Changes nothing when it holds the same already, so a new cleaning time counts only for what is booked or moved from now on.
     * @param column booking_id, session_id or hold_id
     */
    void take(String column, UUID id, Collection<UUID> resources, Instant from, Instant to, int prepare, int clean) {
        var now = db.fetch("SELECT resource_id FROM bookings.taken WHERE " + column + " = ?::uuid AND starts_at = ?::timestamptz AND ends_at = ?::timestamptz", id, utc(from), utc(to)).getValues(0, UUID.class);
        if (now.size() == resources.size() && now.containsAll(resources)) return;
        lock(resources);
        giveBack(column, id);
        var bufferedFrom = utc(from.minusSeconds(prepare * 60L));
        var bufferedTo = utc(to.plusSeconds(clean * 60L));
        for (var resource : resources) {
            if (db.fetchOne("""
                    SELECT 1 FROM bookings.resource x JOIN bookings.resource other ON other.user_id = x.user_id AND other.id <> x.id
                      JOIN bookings.taken t ON t.resource_id = other.id
                     WHERE x.id = ?::uuid AND t.during && tstzrange(?::timestamptz, ?::timestamptz) LIMIT 1
                    """, resource, bufferedFrom, bufferedTo) != null)
                throw Problem.conflict("This person is already booked at another location.");
            try {
                db.execute("INSERT INTO bookings.taken (company_id, resource_id, during, starts_at, ends_at, " + column + ") VALUES (?::uuid, ?::uuid, tstzrange(?::timestamptz, ?::timestamptz), ?::timestamptz, ?::timestamptz, ?::uuid)",
                        Actor.current().requireCompany(), resource, bufferedFrom, bufferedTo, utc(from), utc(to), id);
            } catch (RuntimeException e) {
                for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof SQLException s && "23P01".equals(s.getSQLState())) throw Problem.conflict("Someone else just took this time. Choose another one.");
                throw e;
            }
        }
    }

    void giveBack(String column, UUID id) { db.execute("DELETE FROM bookings.taken WHERE " + column + " = ?::uuid", id); }

    static OffsetDateTime utc(Instant moment) { return moment.atOffset(java.time.ZoneOffset.UTC); }

    // ---- places in a class

    record Session(UUID id, UUID service, String name, LocalDate date, String time, int minutes, String zone, Instant from, Instant to, int capacity, String state, UUID branch, boolean archived) {
        boolean planned() { return state.equals("PLANNED") && !archived; }
    }

    Session session(UUID id, boolean lock) {
        var r = db.fetchOne("SELECT service_id, name, date, time, minutes, time_zone, starts_at, ends_at, capacity, state, branch_id, archived_at IS NOT NULL FROM bookings.session WHERE id = ?::uuid" + (lock ? " FOR NO KEY UPDATE" : ""), id);
        if (r == null) throw Problem.notFound();
        return new Session(id, r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, String.class), r.get(6, OffsetDateTime.class).toInstant(), r.get(7, OffsetDateTime.class).toInstant(),
                r.get(8, Integer.class), r.get(9, String.class), r.get(10, UUID.class), r.get(11, Boolean.class));
    }

    /** Places in use now: bookings, and holds that have not ended. */
    int used(UUID session, Except except) {
        return db.fetchSingle("""
                SELECT (SELECT coalesce(sum(people), 0) FROM bookings.booking WHERE session_id = ?::uuid AND state <> 'CANCELLED' AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid)
                     + (SELECT coalesce(sum(people), 0) FROM bookings.hold WHERE session_id = ?::uuid AND ends_at > clock_timestamp() AND id IS DISTINCT FROM ?::uuid)""", session, except.booking(), session, except.hold()).get(0, Integer.class);
    }

    /** Lock the session first. The database refuses a count above the capacity. */
    void count(UUID session, Except except) {
        db.execute("UPDATE bookings.session SET booked = ? WHERE id = ?::uuid", used(session, except), session);
    }
}
