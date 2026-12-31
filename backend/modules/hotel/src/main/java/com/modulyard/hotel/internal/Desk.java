package com.modulyard.hotel.internal;

import static com.modulyard.hotel.Hotel.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** The work around the stays: cleaning, closing the day, rooms out of order, and calendars of other booking sites. */
@Component
class Desk implements Jobs.Handler<Desk.Look> {

    static final String CLEAN = "hotel.cleaning.work";
    /** @param why DEPARTURE, STAY, ARRIVAL or DIRTY; @param next when the next guest comes today */
    record Task(UUID room, String name, String type, String floor, String clean, String why, String state, UUID member, String person, String note, int minutes, boolean arriving, String comesAt, boolean doNotDisturb, int people, LocalDate leaves, OffsetDateTime startedAt, OffsetDateTime doneAt) {}
    record Look(UUID company, UUID calendar, UUID ask) {}
    record Open(UUID id, String number, String guest, String room, String type, BigDecimal fee) {}
    /** @param coming booked for this day but not here; @param staying should have left by this day */
    record Closing(LocalDate date, boolean closed, List<Open> coming, List<Open> staying, int inHouse, int rooms, BigDecimal toCharge) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Stock stock;
    private final Stays stays;
    private final Settings settings;
    private final Company.Current companies;
    private final Notifications notifications;
    private final Jobs jobs;
    private final OutsideWeb web;
    private final TransactionTemplate transaction;

    Desk(DSLContext db, ObjectProvider<Records> records, Stock stock, Stays stays, Settings settings, Company.Current companies, Notifications notifications, Jobs jobs, OutsideWeb web, TransactionTemplate transaction) {
        this.db = db;
        this.records = records;
        this.stock = stock;
        this.stays = stays;
        this.settings = settings;
        this.companies = companies;
        this.notifications = notifications;
        this.jobs = jobs;
        this.web = web;
        this.transaction = transaction;
    }

    // ---- rooms out of order

    void checkBlock(Draft d) {
        d.setIfEmpty("reason", "REPAIR");
        d.setIfEmpty("lastDay", d.get("firstDay"));
        if (d.get("firstDay") != null && d.date("lastDay").isBefore(d.date("firstDay"))) d.problem("lastDay", "This is before the first day.");
    }
    void savedBlock(Rec b) {
        stock.give(null, b.id());
        if (!b.archived()) stock.take(b.link("roomId"), null, b.id(), b.date("firstDay"), b.date("lastDay").plusDays(1));
    }
    void removeBlock(Rec b) { stock.give(null, b.id()); }
    @EventListener
    void restored(RecordChanged c) { if (c.type().equals(BLOCK) && c.action().equals("restored")) savedBlock(Actor.withModuleRights(() -> records.getObject().get(BLOCK, c.id()))); }

    // ---- cleaning

    List<Task> cleaning(LocalDate date) {
        var today = companies.get().today();
        var minutes = new HashMap<UUID, Integer>();
        db.fetch("SELECT id, clean_minutes FROM hotel.room_type").forEach(r -> minutes.put(r.get(0, UUID.class), r.get(1, Integer.class)));
        Map<UUID, org.jooq.Record> rows = new HashMap<>();
        db.fetch("SELECT c.room_id, c.state, c.member_id, u.name, c.note, c.started_at, c.done_at FROM hotel.cleaning c LEFT JOIN platform.app_user u ON u.id = c.member_id WHERE c.date = ?::date", date).forEach(r -> rows.put(r.get(0, UUID.class), r));
        Map<UUID, List<org.jooq.Record>> people = new HashMap<>();
        db.fetch("SELECT room_id, state, arrival, departure, adults + children, do_not_disturb, comes_at FROM hotel.reservation WHERE room_id IS NOT NULL AND archived_at IS NULL AND state IN ('BOOKED', 'IN_HOUSE', 'OUT') AND arrival <= ?::date AND departure >= ?::date ORDER BY arrival", date, date)
                .forEach(r -> people.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(r));
        var blocked = db.fetch("SELECT room_id FROM hotel.block WHERE archived_at IS NULL AND ?::date BETWEEN first_day AND last_day", date).getValues(0, UUID.class);
        var all = new ArrayList<Task>();
        for (var room : stock.rooms()) {
            if (blocked.contains(room.id())) continue;
            String why = null, comes = null;
            boolean arriving = false, quiet = false;
            int count = 0;
            LocalDate leaves = null;
            for (var s : people.getOrDefault(room.id(), List.of())) {
                boolean leaving = s.get(3, LocalDate.class).equals(date), coming = s.get(1).equals("BOOKED") && s.get(2, LocalDate.class).equals(date);
                if (coming) { arriving = true; comes = s.get(6, String.class); }
                if (leaving && !s.get(1).equals("BOOKED") || s.get(1).equals("OUT") && !coming) why = "DEPARTURE";
                else if (!coming && why == null && s.get(2, LocalDate.class).isBefore(date) && !s.get(1).equals("OUT")) why = "STAY";
                if (s.get(1).equals("IN_HOUSE")) { quiet = s.get(5, Boolean.class); count = s.get(4, Integer.class); leaves = s.get(3, LocalDate.class); }
            }
            if (why == null && date.equals(today) && !room.clean().equals("CHECKED") && (room.clean().equals("DIRTY") || settings.get().inspect() && arriving)) why = arriving ? "ARRIVAL" : "DIRTY";
            var row = rows.get(room.id());
            if (why == null && row == null) continue;
            int time = why != null && why.equals("STAY") ? Math.max(minutes.get(room.type()) / 2, 1) : minutes.get(room.type());
            all.add(new Task(room.id(), room.name(), room.typeName(), room.floor(), room.clean(), why == null ? "DIRTY" : why, row == null ? "OPEN" : row.get(1, String.class), row == null ? null : row.get(2, UUID.class), row == null ? null : row.get(3, String.class), row == null ? null : row.get(4, String.class), time, arriving, comes, quiet, count, leaves,
                    row == null ? null : row.get(5, OffsetDateTime.class), row == null ? null : row.get(6, OffsetDateTime.class)));
        }
        // Rooms for guests of today come first, then rooms that guests left.
        return all.stream().sorted(Comparator.comparing((Task t) -> !t.arriving()).thenComparing(t -> List.of("ARRIVAL", "DEPARTURE", "DIRTY", "STAY").indexOf(t.why()))).toList();
    }

    private void row(UUID room, LocalDate date) { db.execute("INSERT INTO hotel.cleaning (company_id, room_id, date) SELECT company_id, id, ?::date FROM hotel.room WHERE id = ?::uuid AND archived_at IS NULL ON CONFLICT (company_id, room_id, date) DO NOTHING", date, room); }

    void clean(UUID room, LocalDate date, String state) {
        if (!List.of("OPEN", "STARTED", "DONE", "CHECKED", "NOT_NOW").contains(state)) throw Problem.invalidField("state", "Choose one of the steps.");
        row(room, date);
        if (db.execute("""
                UPDATE hotel.cleaning SET state = ?, started_at = CASE WHEN ? = 'OPEN' THEN NULL WHEN ? = 'STARTED' THEN now() ELSE started_at END, done_at = CASE WHEN ? = 'DONE' THEN now() WHEN ? IN ('OPEN', 'STARTED', 'NOT_NOW') THEN NULL ELSE coalesce(done_at, now()) END,
                       done_by = CASE WHEN ? = 'DONE' THEN ?::uuid ELSE done_by END, member_id = coalesce(member_id, ?::uuid) WHERE room_id = ?::uuid AND date = ?::date""", state, state, state, state, state, state, Actor.current().userId(), Actor.current().userId(), room, date) == 0) throw Problem.notFound();
        // Tomorrow's list does not change how a room is today.
        if (!date.isAfter(companies.get().today())) {
            var is = switch (state) { case "DONE" -> "CLEAN"; case "CHECKED" -> "CHECKED"; case "OPEN", "STARTED" -> "DIRTY"; default -> null; };
            if (is != null) db.execute("UPDATE hotel.room SET clean = ? WHERE id = ?::uuid", is, room);
        }
    }
    void cleaner(UUID room, LocalDate date, UUID member, String note) {
        if (member != null && db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", member) == null) throw Problem.invalidField("member", "Choose somebody who works here.");
        row(room, date);
        db.execute("UPDATE hotel.cleaning SET member_id = ?::uuid, note = ? WHERE room_id = ?::uuid AND date = ?::date", member, note == null || note.isBlank() ? null : note.strip().substring(0, Math.min(note.strip().length(), 500)), room, date);
    }
    /** Gives every open room to somebody: about the same minutes for each, and rooms that are beside each other to the same person. */
    int share(LocalDate date, List<UUID> members) {
        if (members == null || members.isEmpty()) throw Problem.invalidField("members", "Choose who cleans.");
        var open = cleaning(date).stream().filter(t -> t.state().equals("OPEN")).sorted(Comparator.comparing((Task t) -> t.floor() == null ? "" : t.floor()).thenComparing(t -> t.name().length()).thenComparing(Task::name)).toList();
        int total = open.stream().mapToInt(Task::minutes).sum(), used = 0;
        var each = new HashMap<UUID, Integer>();
        for (var t : open) {
            var who = members.get(Math.min((int) ((long) used * members.size() / Math.max(total, 1)), members.size() - 1));
            cleaner(t.room(), date, who, t.note());
            each.merge(who, 1, Integer::sum);
            used += t.minutes();
        }
        each.forEach((who, n) -> notifications.send(Notifications.Kind.ALERT, List.of(who), "You have " + n + (n == 1 ? " room" : " rooms") + " to clean on " + companies.get().date(date) + ".", null, null));
        return open.size();
    }

    // ---- the end of the day

    private List<Open> open(String where, LocalDate date) {
        return db.resultQuery("SELECT r.id, r.number, coalesce(r.guest, c.name), m.name, t.name FROM hotel.reservation r JOIN contacts.contact c ON c.id = r.contact_id JOIN hotel.room_type t ON t.id = r.type_id LEFT JOIN hotel.room m ON m.id = r.room_id WHERE r.archived_at IS NULL AND " + where + " ORDER BY r.arrival, r.id LIMIT 500", date)
                .fetch(r -> new Open(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), stays.fee(Actor.withModuleRights(() -> records.getObject().get(RESERVATION, r.get(0, UUID.class))))));
    }
    Closing closing(LocalDate date) {
        var n = db.fetchSingle("""
                SELECT count(*), coalesce(sum(x.room + x.board) FILTER (WHERE NOT EXISTS (SELECT 1 FROM accounting.running_bill b JOIN accounting.running_charge c ON c.bill_id = b.id WHERE b.record_type = 'hotel.reservation' AND b.record_id = r.id AND c.charge_key = 'stay:night:' || x.date)), 0)
                  FROM hotel.reservation r LEFT JOIN hotel.night x ON x.reservation_id = r.id AND x.date = ?::date WHERE r.state = 'IN_HOUSE' AND r.archived_at IS NULL AND r.departure > ?::date""", date, date);
        return new Closing(date, db.fetchOne("SELECT 1 FROM hotel.closed_day WHERE date = ?::date LIMIT 1", date) != null, open("r.state = 'BOOKED' AND r.arrival <= ?::date", date), open("r.state = 'IN_HOUSE' AND r.departure <= ?::date", date), n.get(0, Integer.class),
                db.fetchSingle("SELECT count(*) FROM hotel.room WHERE archived_at IS NULL").get(0, Integer.class), n.get(1, BigDecimal.class));
    }

    /** Puts the night on every bill and keeps the figures of the day. Doing it twice changes nothing. */
    void close(LocalDate date, boolean noShows) {
        if (date.isAfter(companies.get().today())) throw Problem.invalidField("date", "This day has not come yet.");
        if (noShows) for (var id : db.fetch("SELECT id FROM hotel.reservation WHERE state = 'BOOKED' AND arrival <= ?::date AND archived_at IS NULL ORDER BY id", date).getValues(0, UUID.class)) stays.noShow(records.getObject().lock(RESERVATION, id));
        for (var id : db.fetch("SELECT id FROM hotel.reservation WHERE state = 'IN_HOUSE' AND arrival <= ?::date AND archived_at IS NULL ORDER BY id", date).getValues(0, UUID.class)) {
            var r = records.getObject().lock(RESERVATION, id);
            var until = stays.chargedUntil();
            stays.charge(r, until.isAfter(date) ? until : date.plusDays(1));
        }
        db.execute("""
                INSERT INTO hotel.closed_day (company_id, date, rooms, blocked, sold, guests, came, went, room_income, closed_by)
                SELECT platform.current_company(), d.day, (SELECT count(*) FROM hotel.room WHERE created_at::date <= d.day AND (archived_at IS NULL OR archived_at::date > d.day)),
                       (SELECT count(DISTINCT room_id) FROM hotel.block WHERE archived_at IS NULL AND d.day BETWEEN first_day AND last_day), count(r.id), coalesce(sum(r.adults + r.children), 0),
                       (SELECT count(*) FROM hotel.reservation a WHERE a.arrival = d.day AND a.state IN ('IN_HOUSE', 'OUT') AND a.archived_at IS NULL), (SELECT count(*) FROM hotel.reservation a WHERE a.departure = d.day AND a.state = 'OUT' AND a.archived_at IS NULL), coalesce(sum(x.room), 0), ?::uuid
                  FROM (SELECT ?::date AS day) d LEFT JOIN hotel.reservation r ON r.state IN ('IN_HOUSE', 'OUT') AND r.archived_at IS NULL AND r.arrival <= d.day AND r.departure > d.day LEFT JOIN hotel.night x ON x.reservation_id = r.id AND x.date = d.day GROUP BY d.day
                ON CONFLICT (company_id, date) DO UPDATE SET rooms = excluded.rooms, blocked = excluded.blocked, sold = excluded.sold, guests = excluded.guests, came = excluded.came, went = excluded.went, room_income = excluded.room_income, closed_at = now(), closed_by = excluded.closed_by""", Actor.current().userId(), date);
        // Rooms with guests are used again tomorrow morning.
        if (date.isBefore(companies.get().today())) db.execute("UPDATE hotel.room SET clean = 'DIRTY' WHERE clean <> 'DIRTY' AND id IN (SELECT room_id FROM hotel.reservation WHERE state = 'IN_HOUSE' AND archived_at IS NULL AND arrival <= ?::date) AND id NOT IN (SELECT room_id FROM hotel.cleaning WHERE date > ?::date AND state IN ('DONE', 'CHECKED'))", date, date);
    }

    void daily(LocalDate today) {
        if (settings.get().autoClose() && db.fetchOne("SELECT 1 FROM hotel.room LIMIT 1") != null) close(today.minusDays(1), false);
        for (var id : db.fetch("SELECT id FROM hotel.calendar WHERE address IS NOT NULL AND archived_at IS NULL").getValues(0, UUID.class)) ask(id, OffsetDateTime.now());
    }

    // ---- calendars of other booking sites

    void checkCalendar(Draft d) {
        var a = d.text("address");
        if (a != null && !a.matches("(?i)(https|http|webcal)://\\S{3,2000}")) d.problem("address", "Enter the whole address, starting with https://.");
        else if (a != null && a.toLowerCase().startsWith("webcal:")) d.set("address", "https" + a.substring(6));
    }
    /** Only the newest question is answered, so there is never more than one row of them for a calendar. */
    void ask(UUID calendar, OffsetDateTime when) {
        var ask = UUID.randomUUID();
        db.execute("UPDATE hotel.calendar SET ask = ?::uuid WHERE id = ?::uuid", ask, calendar);
        jobs.addAt(kind(), new Look(Actor.current().requireCompany(), calendar, ask), when);
    }
    @Override public String kind() { return "hotel.calendar"; }
    @Override public Class<Look> payloadType() { return Look.class; }

    /** Reads the calendar, and reads it again after an hour. */
    @Override
    public void run(Look look) {
        try (var ignored = Actor.enter(Actor.system(look.company()))) {
            var address = transaction.execute(t -> { var r = db.fetchOne("SELECT address FROM hotel.calendar WHERE id = ?::uuid AND ask = ?::uuid AND archived_at IS NULL", look.calendar(), look.ask()); return r == null ? null : r.get(0, String.class); });
            if (address == null) return;
            String trouble = null;
            List<Busy> busy = null;
            try {
                busy = read(new String(web.get(address, Map.of("Accept", "text/calendar"), 5_000_000).body(), StandardCharsets.UTF_8));
            } catch (Exception e) {
                trouble = e.getMessage() == null ? "The calendar could not be read." : e.getMessage().substring(0, Math.min(e.getMessage().length(), 500));
            }
            var got = busy;
            var why = trouble;
            transaction.executeWithoutResult(t -> {
                if (db.fetchOne("SELECT 1 FROM hotel.calendar WHERE id = ?::uuid AND ask = ?::uuid FOR UPDATE", look.calendar(), look.ask()) == null) return;
                var problem = got == null ? why : apply(look.calendar(), got);
                db.execute("UPDATE hotel.calendar SET trouble = ?, read_at = CASE WHEN ? THEN now() ELSE read_at END WHERE id = ?::uuid", problem, got != null, look.calendar());
                ask(look.calendar(), OffsetDateTime.now().plusHours(1));
            });
        }
    }
    record Busy(String key, String name, LocalDate first, LocalDate end) {}

    /** The few lines of a calendar file that say when a room is taken. */
    static List<Busy> read(String file) {
        if (!file.contains("BEGIN:VCALENDAR")) throw new IllegalArgumentException("This address does not give a calendar.");
        var all = new ArrayList<Busy>();
        String key = null, name = null;
        LocalDate first = null, end = null;
        boolean inside = false, cancelled = false;
        for (var line : file.replaceAll("\r?\n[ \t]", "").split("\r?\n")) {
            if (line.equals("BEGIN:VEVENT")) { inside = true; cancelled = false; key = name = null; first = end = null; continue; }
            if (!inside) continue;
            if (line.equals("END:VEVENT")) {
                inside = false;
                if (first != null && !cancelled) all.add(new Busy(key == null ? first + "/" + end : key, name == null || name.isBlank() ? "Taken" : name, first, end == null || !end.isAfter(first) ? first.plusDays(1) : end));
                continue;
            }
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            var field = line.substring(0, colon).split(";")[0].toUpperCase();
            var value = line.substring(colon + 1).strip();
            switch (field) {
                case "UID" -> key = value;
                case "SUMMARY" -> name = value.replace("\\,", ",").replace("\\;", ";").replace("\\n", " ");
                case "STATUS" -> cancelled = value.equalsIgnoreCase("CANCELLED");
                case "DTSTART" -> first = day(value);
                case "DTEND" -> end = day(value);
                default -> { }
            }
        }
        return all;
    }
    private static LocalDate day(String value) { return value.length() < 8 ? null : LocalDate.parse(value.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE); }

    /** @return what went wrong, or null */
    String apply(UUID calendar, List<Busy> busy) {
        var today = companies.get().today();
        var c = db.fetchSingle("SELECT room_id, name FROM hotel.calendar WHERE id = ?::uuid", calendar);
        stock.lock();
        var there = new HashMap<String, org.jooq.Record>();
        db.fetch("SELECT outside_key, id, first_day, last_day FROM hotel.block WHERE calendar_id = ?::uuid AND archived_at IS NULL", calendar).forEach(r -> there.put(r.get(0, String.class), r));
        var wrong = new ArrayList<String>();
        var wanted = new HashMap<String, Busy>();
        for (var b : busy) if (b.end().isAfter(today) && b.first().isBefore(today.plusDays(1000))) wanted.putIfAbsent(b.key().substring(0, Math.min(b.key().length(), 500)), b);
        // First what is gone or moved, so its days are free for the others.
        there.forEach((key, r) -> {
            var b = wanted.get(key);
            boolean same = b != null && b.first().equals(r.get(2)) && b.end().minusDays(1).equals(r.get(3));
            if (same) wanted.remove(key);
            else if (b != null || r.get(3, LocalDate.class).compareTo(today) >= 0) records.getObject().archive(BLOCK, r.get(1, UUID.class), true);
        });
        wanted.forEach((key, b) -> {
            var hit = db.fetchOne("SELECT coalesce((SELECT number FROM hotel.reservation WHERE id = k.reservation_id), (SELECT name FROM hotel.block WHERE id = k.block_id)) FROM hotel.taken k WHERE k.room_id = ?::uuid AND k.during && daterange(?::date, ?::date) LIMIT 1", c.get(0), b.first(), b.end());
            if (hit != null) wrong.add(companies.get().date(b.first()) + " is taken twice: here by " + hit.get(0) + ".");
            else records.getObject().make(BLOCK, new HashMap<>(Map.of("name", (c.get(1) + ": " + b.name()).substring(0, Math.min((c.get(1) + ": " + b.name()).length(), 200)), "roomId", c.get(0), "firstDay", b.first(), "lastDay", b.end().minusDays(1), "reason", "CALENDAR", "calendarId", calendar, "outsideKey", key)));
        });
        return wrong.isEmpty() ? null : String.join(" ", wrong.subList(0, Math.min(wrong.size(), 5)));
    }

    /** What another booking site reads: when this room is taken here. It says nothing about guests. */
    String file(UUID key) {
        var c = db.fetchOne("SELECT id, room_id FROM hotel.calendar WHERE out_key = ?::uuid AND archived_at IS NULL", key);
        if (c == null) throw Problem.notFound();
        var out = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Modulyard//Hotel//EN\r\nCALSCALE:GREGORIAN\r\nMETHOD:PUBLISH\r\n");
        var stamp = OffsetDateTime.now(java.time.ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'"));
        // What came from this very calendar is not sent back to it.
        db.fetch("SELECT k.id, lower(k.during), upper(k.during) FROM hotel.taken k LEFT JOIN hotel.block b ON b.id = k.block_id WHERE k.room_id = ?::uuid AND upper(k.during) > ?::date AND b.calendar_id IS DISTINCT FROM ?::uuid ORDER BY 2", c.get(1), companies.get().today(), c.get(0))
                .forEach(r -> out.append("BEGIN:VEVENT\r\nUID:").append(r.get(0)).append("@modulyard\r\nDTSTAMP:").append(stamp).append("\r\nDTSTART;VALUE=DATE:").append(r.get(1, LocalDate.class).format(DateTimeFormatter.BASIC_ISO_DATE)).append("\r\nDTEND;VALUE=DATE:").append(r.get(2, LocalDate.class).format(DateTimeFormatter.BASIC_ISO_DATE)).append("\r\nSUMMARY:Not available\r\nEND:VEVENT\r\n"));
        return out.append("END:VCALENDAR\r\n").toString();
    }

    // ---- requests

    void checkRequest(Draft d) {
        d.setIfEmpty("date", companies.get().today());
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("kind", "OTHER");
        if (d.text("time") != null && !Settings.isTime(d.text("time"))) d.problem("time", "Enter a time such as 07:30.");
        if (d.link("reservationId") != null && d.link("roomId") == null) d.set("roomId", db.fetchSingle("SELECT room_id FROM hotel.reservation WHERE id = ?::uuid", d.link("reservationId")).get(0));
        if (d.text("name") == null) d.set("name", switch (d.text("kind")) { case "WAKE_UP" -> "Wake-up call"; case "TAXI" -> "Taxi"; case "CLEANING" -> "Clean the room"; case "REPAIR" -> "Something is broken"; case "COMPLAINT" -> "Complaint"; default -> "Request"; });
    }
    void done(Rec r) { records.getObject().set(REQUEST, r.id(), new HashMap<>(Map.of("state", "DONE", "doneAt", Stays.now())), "done"); }
}
