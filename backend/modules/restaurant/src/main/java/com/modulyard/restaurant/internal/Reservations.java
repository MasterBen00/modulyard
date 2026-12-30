package com.modulyard.restaurant.internal;

import static com.modulyard.restaurant.Restaurant.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Texting;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Reservations from the first call until the guests leave. A table is never promised to two parties. */
@Component
class Reservations {

    static final String OVERRIDE = "restaurant.reservations.override", MONEY = "restaurant.money.record";
    static final List<String> OPEN = List.of("BOOKED", "CONFIRMED", "SEATED"), COMING = List.of("BOOKED", "CONFIRMED");

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Tables tables;
    private final Settings settings;
    private final Numbers numbers;
    private final OpenLinks links;
    private final Jobs jobs;
    private final RunningBills bills;
    private final Company.Current companies;
    private final String webUrl;

    Reservations(DSLContext db, ObjectProvider<Records> records, Tables tables, Settings settings, Numbers numbers, OpenLinks links, Jobs jobs, RunningBills bills, Company.Current companies, Texting texting, @Value("${modulyard.web-url}") String webUrl) {
        this.texting = texting;
        this.db = db;
        this.records = records;
        this.tables = tables;
        this.settings = settings;
        this.numbers = numbers;
        this.links = links;
        this.jobs = jobs;
        this.bills = bills;
        this.companies = companies;
        this.webUrl = webUrl;
    }

    private final Texting texting;

    static OffsetDateTime now() { return OffsetDateTime.now(ZoneOffset.UTC); }
    static boolean isTime(String text) { return text != null && text.matches("([01][0-9]|2[0-3]):[0-5][0-9]"); }

    // ---- saving

    void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("TABLE", companies.get().today()));
            d.setIfEmpty("state", "BOOKED");
            d.setIfEmpty("channel", "PHONE");
            d.setIfEmpty("date", companies.get().today());
        }
        if (d.text("time") != null && !isTime(d.text("time"))) d.problem("time", "Enter a time such as 19:30.");
        if (d.get("people") instanceof Integer n && (n < 1 || n > 1000)) d.problem("people", "Use 1 to 1,000.");
        if (d.get("chairs") instanceof Integer n && (n < 0 || n > 100)) d.problem("chairs", "Use 0 to 100.");
        if (d.get("minutes") instanceof Integer n && (n < 15 || n > 720)) d.problem("minutes", "Use 15 to 720.");
        if (d.number("deposit") != null && d.number("deposit").signum() < 0) d.problem("deposit", "This cannot be below zero.");
        if (!d.problems().isEmpty() || d.get("date") == null || d.text("time") == null || d.get("people") == null || d.link("contactId") == null) return;
        int people = (Integer) d.get("people");
        var before = d.before();
        boolean moved = before == null || !Objects.equals(before.get("date"), d.get("date")) || !Objects.equals(before.get("time"), d.get("time")) || !Objects.equals(before.get("people"), d.get("people")) || !Objects.equals(before.get("minutes"), d.get("minutes"));
        var day = tables.day(d.date("date"), before == null ? null : before.id());
        var service = day.service(d.text("time"));
        boolean outside = d.yes("outside");
        if (outside && (before == null || !before.yes("outside")) && !Actor.current().can(OVERRIDE)) d.problem("outside", "Your role does not allow this.");
        // A changed party gets the turn time of its new size, unless somebody typed another one.
        if (d.get("minutes") == null || before != null && Objects.equals(before.get("minutes"), d.get("minutes")) && !Objects.equals(before.get("people"), d.get("people"))) d.set("minutes", service == null ? 120 : service.stay(people));
        d.set("serviceId", service == null ? null : service.id());
        // Guests who sit already keep the time they sat down.
        boolean sitting = before != null && before.is("state", "SEATED");
        var from = sitting ? (OffsetDateTime) before.get("startsAt") : tables.at(d.date("date"), d.text("time"));
        var to = sitting && !moved ? (OffsetDateTime) before.get("endsAt") : from.plusMinutes((Integer) d.get("minutes"));
        d.set("startsAt", from);
        d.set("endsAt", to);
        if (moved && !sitting && !"WALK_IN".equals(d.text("channel")) && from.isBefore(now().minusMinutes(5)) && d.get("eventId") == null) d.problem("time", "This time has passed.");
        if (moved && !sitting && !outside && d.get("eventId") == null) {
            if (service == null) d.problem("time", day.services.isEmpty() ? "The restaurant is closed on this day." : "Nobody can sit down at this time. Tick \"Go around the opening times\" to do it anyway.");
            else if (day.shut(from, to)) d.problem("time", "The restaurant is closed for a private event then.");
            else if (!"WALK_IN".equals(d.text("channel")) && day.pace(service, from, people) != null) d.problem("time", day.pace(service, from, people));
        }
        if (!d.problems().isEmpty()) return;
        var chosen = d.lines("tables").stream().map(l -> (UUID) l.get("tableId")).filter(Objects::nonNull).toList();
        if (chosen.size() != java.util.Set.copyOf(chosen).size()) d.problem("tables", "A table is here twice.");
        boolean same = before != null && before.lines("tables").stream().map(l -> l.get("tableId")).toList().equals(chosen);
        var free = moved || chosen.isEmpty() ? day.free(from, to, people, d.text("area"), false, "WALK_IN".equals(d.text("channel"))) : List.<Tables.Option>of();
        // Nobody chose these tables for the new time, so they are chosen again when they do not fit any more.
        if (chosen.isEmpty() || moved && same && before != null && free.stream().noneMatch(o -> java.util.Set.copyOf(o.tables()).equals(java.util.Set.copyOf(chosen)))) {
            if (free.isEmpty()) d.problem("tables", "No table for " + people + " is free from " + d.text("time") + " for " + d.get("minutes") + " minutes. Choose another time, or choose tables yourself.");
            else d.set("tables", free.getFirst().tables().stream().map(t -> (Object) new HashMap<String, Object>(Map.of("tableId", t))).toList());
        } else if (!same) {
            int seats = tables.tables().stream().filter(t -> chosen.contains(t.id())).mapToInt(Tables.Table::seats).sum();
            if (seats < people && !outside) d.problem("tables", "These tables have " + seats + " seats. Add a table, or tick \"Go around the opening times\".");
        }
        var guest = db.fetchOne("SELECT allergies FROM restaurant.guest WHERE contact_id = ?::uuid AND archived_at IS NULL", d.link("contactId"));
        if (d.isNew() && guest != null && d.text("allergies") == null) d.set("allergies", guest.get(0));
        var s = settings.get();
        if (d.isNew() && d.get("deposit") == null && d.get("eventId") == null && !"WALK_IN".equals(d.text("channel")) && s.depositFrom() != null && people >= s.depositFrom()) d.set("deposit", s.depositEach().multiply(BigDecimal.valueOf(people)));
    }

    void saved(Rec r) {
        keep(r);
        if (r.number("deposit") != null && r.number("deposit").signum() > 0) bills.open(RESERVATION, r.id(), r.link("contactId"), r.text("number"), null);
        tell(r);
    }

    /** Writes which tables are taken. The database refuses a table that another party has. */
    private void keep(Rec r) {
        db.execute("DELETE FROM restaurant.taken WHERE reservation_id = ?::uuid", r.id());
        if (!OPEN.contains(r.text("state")) || r.archived()) return;
        var ids = r.lines("tables").stream().map(l -> (UUID) l.get("tableId")).toList();
        var others = db.fetch("SELECT DISTINCT t.name || ' is taken by reservation ' || v.number || ' from ' || v.time FROM restaurant.taken k JOIN pos.dining_table t ON t.id = k.table_id JOIN restaurant.reservation v ON v.id = k.reservation_id WHERE k.table_id = ANY(?::uuid[]) AND k.during && tstzrange(?::timestamptz, ?::timestamptz)",
                ids.toArray(UUID[]::new), r.get("startsAt"), r.get("endsAt")).getValues(0, String.class);
        if (!others.isEmpty()) throw Problem.conflict(String.join(". ", others) + ".");
        try {
            for (var t : ids) db.execute("INSERT INTO restaurant.taken (company_id, reservation_id, table_id, during) VALUES (?::uuid, ?::uuid, ?::uuid, tstzrange(?::timestamptz, ?::timestamptz))", Actor.current().requireCompany(), r.id(), t, r.get("startsAt"), r.get("endsAt"));
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof SQLException s && "23P01".equals(s.getSQLState())) throw Problem.conflict("Somebody else just took this table. Choose another one.");
            throw e;
        }
    }

    private Rec change(Rec r, Map<String, Object> values, String did) {
        records.getObject().set(RESERVATION, r.id(), values, did);
        var fresh = Actor.withModuleRights(() -> records.getObject().get(RESERVATION, r.id()));
        keep(fresh);
        return fresh;
    }
    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    static Optional<String> locked(Rec r) {
        return switch (r.text("state")) {
            case "DONE" -> Optional.of("These guests have left. What happened stays as it was.");
            case "NO_SHOW", "CANCELLED" -> Optional.of("Put it back to booked to change it.");
            default -> Optional.empty();
        };
    }

    // ---- what happens on the day

    static boolean today(Rec r) { return ((OffsetDateTime) r.get("startsAt")).isBefore(now().plusHours(6)); }

    void confirm(Rec r) { change(r, with("state", "CONFIRMED"), "confirmed"); }

    /** They sit down now. Early or late, they get their whole time, as long as nobody else has the table after them. */
    void seat(Rec r) {
        var now = now();
        var end = now.plusMinutes((Integer) r.get("minutes"));
        var next = db.fetchOne("SELECT min(lower(during)) FROM restaurant.taken WHERE table_id = ANY(?::uuid[]) AND reservation_id <> ?::uuid AND lower(during) > ?::timestamptz", r.lines("tables").stream().map(l -> (UUID) l.get("tableId")).toArray(UUID[]::new), r.id(), now).get(0, OffsetDateTime.class);
        if (next != null && next.isBefore(end)) end = next;
        change(r, with("state", "SEATED", "seatedAt", now, "startsAt", now, "endsAt", end), "sat down");
    }

    void finish(Rec r) {
        change(r, with("state", "DONE", "leftAt", now()), "left");
        askFeedback(r);
    }

    void noShow(Rec r) { change(r, with("state", "NO_SHOW"), "did not come"); }

    void back(Rec r) {
        var start = tables.at(r.date("date"), r.text("time"));
        change(r, with("state", "BOOKED", "seatedAt", null, "leftAt", null, "cancelledAt", null, "cancelReason", null, "lateCancel", false, "startsAt", start, "endsAt", start.plusMinutes((Integer) r.get("minutes"))), "put back to booked");
    }

    void cancel(Rec r) { cancel(r, null); }
    void cancel(Rec r, String reason) {
        boolean late = now().isAfter(((OffsetDateTime) r.get("startsAt")).minusHours(settings.get().cancelHours()));
        var fresh = change(r, with("state", "CANCELLED", "cancelledAt", now(), "cancelReason", reason, "lateCancel", late), "cancelled");
        tell(fresh);
    }

    /** The deposit becomes ours: it is charged, and an invoice for it can be made. */
    void keepDeposit(Rec r) {
        bills.charge(RESERVATION, r.id(), RunningBills.Charge.of("kept", (r.is("state", "NO_SHOW") ? "Did not come" : "Cancelled late") + ", table for " + r.get("people") + " on " + companies.get().date(r.date("date")), companies.get().today(), r.number("deposit")));
        records.getObject().set(RESERVATION, r.id(), Map.of(), "deposit kept");
    }
    boolean keepable(Rec r) { return r.number("deposit") != null && r.number("deposit").signum() > 0 && (r.is("state", "NO_SHOW") || r.is("state", "CANCELLED") && r.yes("lateCancel")) && bills.charged(RESERVATION, r.id()).signum() == 0; }

    // ---- messages

    private String email(Rec r) { return db.fetchSingle("SELECT email FROM contacts.contact WHERE id = ?::uuid", r.link("contactId")).get(0, String.class); }
    private String name(Rec r) { return db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", r.link("contactId")).get(0, String.class); }
    private String facts(Rec r) { return "Table for " + r.get("people") + " on " + companies.get().date(r.date("date")) + " at " + r.text("time"); }

    /** Tells guests about a new or moved reservation, and when it is cancelled. Compares with what they were told last. */
    private void tell(Rec r) {
        var to = email(r);
        if (to == null || r.is("channel", "WALK_IN") || r.get("eventId") != null) return;
        var told = (OffsetDateTime) db.fetchSingle("SELECT told_for FROM restaurant.reservation WHERE id = ?::uuid", r.id()).get(0, OffsetDateTime.class);
        var start = (OffsetDateTime) r.get("startsAt");
        if (r.is("state", "CANCELLED")) {
            if (told == null || start.isBefore(now())) return;
            db.execute("UPDATE restaurant.reservation SET told_for = NULL WHERE id = ?::uuid", r.id());
            jobs.add(Email.KIND, new Email(to, "Cancelled: " + facts(r), "Hello " + name(r) + ",\n\nYour reservation is cancelled:\n" + facts(r) + "\n\nWe hope to see you another time.\n\n" + companies.get().name()));
            return;
        }
        if (!COMING.contains(r.text("state")) || start.isBefore(now()) || told != null && told.isEqual(start)) return;
        db.execute("UPDATE restaurant.reservation SET told_for = ?::timestamptz WHERE id = ?::uuid", start, r.id());
        boolean deposit = r.number("deposit") != null && r.number("deposit").signum() > 0;
        links.send(RESERVATION, r.id(), Duration.between(now(), start).plusDays(1), to, (told == null ? "Your table is booked: " : "Your table has moved: ") + facts(r), "Hello " + name(r) + ",\n\n" + facts(r) + ".\nReservation " + r.text("number") + ".\n\n"
                + (deposit ? "We ask for a deposit of " + companies.get().currencyCode() + " " + companies.get().money(r.number("deposit")) + ".\n\n" : "") + "You can see it, confirm it or cancel it here:");
    }

    /** Once, on the day before. */
    void remind(LocalDate today) {
        if (!settings.get().remind()) return;
        for (var id : db.fetch("SELECT id FROM restaurant.reservation WHERE date = ?::date + 1 AND state IN ('BOOKED', 'CONFIRMED') AND (told_for IS NOT NULL OR ? AND channel <> 'WALK_IN' AND event_id IS NULL) AND reminded_at IS NULL AND archived_at IS NULL AND created_at < now() - interval '12 hours' ORDER BY id", today, settings.get().texts()).getValues(0, UUID.class)) {
            var r = records.getObject().lock(RESERVATION, id);
            db.execute("UPDATE restaurant.reservation SET reminded_at = now() WHERE id = ?::uuid", id);
            var to = email(r);
            if (settings.get().texts()) texting.send(db.fetchSingle("SELECT phone FROM contacts.contact WHERE id = ?::uuid", r.link("contactId")).get(0, String.class), "Tomorrow: " + facts(r) + ". Call us if you cannot come. " + companies.get().name(), "table " + id + " " + r.date("date"));
            if (to != null) links.send(RESERVATION, id, Duration.ofDays(3), to, "Tomorrow: " + facts(r), "Hello " + name(r) + ",\n\nWe look forward to seeing you tomorrow.\n" + facts(r) + ".\n\nPlease tell us here whether you are coming:");
        }
    }

    private void askFeedback(Rec r) {
        var to = email(r);
        if (to == null || !settings.get().askFeedback() || r.get("eventId") != null) return;
        var key = db.fetchOne("UPDATE restaurant.reservation SET feedback_asked_at = now() WHERE id = ?::uuid AND feedback_asked_at IS NULL RETURNING feedback_key", r.id());
        if (key != null) jobs.addAt(Email.KIND, new Email(to, "How was it at " + companies.get().name() + "?", "Hello " + name(r) + ",\n\nThank you for your visit. Two clicks tell us how it was:\n\n" + webUrl + "/table/" + Actor.current().requireCompany() + "/feedback/" + key.get(0) + "\n\n" + companies.get().name()), now().plusHours(2));
    }

    // ---- guests without a reservation

    void checkWaiting(Draft d) {
        if (d.isNew()) {
            d.set("state", "WAITING");
            d.set("cameAt", now());
            d.set("date", companies.get().today());
        }
        if (d.get("people") instanceof Integer n && (n < 1 || n > 1000)) d.problem("people", "Use 1 to 1,000.");
        if (d.get("people") instanceof Integer n && d.get("quoted") == null && d.problems().isEmpty()) d.set("quoted", quote(n));
        if (d.get("quoted") instanceof Integer n && (n < 0 || n > 1440)) d.problem("quoted", "Use 0 to 1,440.");
    }

    /** Minutes until a table is likely free: the first gap long enough for a party of this size, with those who wait already before it. */
    Integer quote(int people) {
        var today = companies.get().today();
        var day = tables.day(today, null);
        var start = now();
        int before = db.fetchSingle("SELECT count(*) FROM restaurant.waiting WHERE date = ?::date AND state IN ('WAITING', 'CALLED') AND archived_at IS NULL AND people BETWEEN ? AND ?", today, Math.max(1, people - 2), people + 2).get(0, Integer.class);
        int stay = day.services.stream().mapToInt(s -> s.stay(people)).min().orElse(90);
        for (int wait = 0; wait <= 240; wait += 5) {
            var from = start.plusMinutes(wait);
            if (day.free(from, from.plusMinutes(stay), people, null, false, true).size() > before) return wait;
        }
        return null;
    }

    void call(Rec w) {
        records.getObject().set(WAITING, w.id(), with("state", "CALLED", "calledAt", now()), "called");
        if (settings.get().texts()) texting.send(w.text("phone"), "Your table for " + w.get("people") + " is ready. Please come in. " + companies.get().name(), "waiting " + w.id());
    }
    void leave(Rec w) { records.getObject().set(WAITING, w.id(), with("state", "LEFT", "endedAt", now()), "left without a table"); }

    /** Gives a waiting party a table. @param chosen the tables, or null for the best free ones */
    UUID seatWaiting(Rec w, List<UUID> chosen) {
        if (!List.of("WAITING", "CALLED").contains(w.text("state"))) throw Problem.conflict("This party has a table already, or left.");
        var id = walkIn((Integer) w.get("people"), w.text("name"), w.text("phone"), w.text("area"), chosen, w.text("note"));
        records.getObject().set(WAITING, w.id(), with("state", "SEATED", "endedAt", now(), "reservationId", id), "sat down");
        return id;
    }

    /** A party that sits down now. Without a name they are all the same guest, "Walk-in", so the list of customers stays clean. */
    UUID walkIn(int people, String name, String phone, String area, List<UUID> chosen, String note) {
        var local = now().atZoneSameInstant(companies.get().timeZone());
        var known = phone == null || phone.isBlank() ? null : db.fetchOne("SELECT id FROM contacts.contact WHERE phone = ? AND archived_at IS NULL ORDER BY created_at LIMIT 1", phone.strip());
        var guest = known != null ? known : db.fetchOne("SELECT id FROM contacts.contact WHERE name = 'Walk-in' AND archived_at IS NULL ORDER BY created_at LIMIT 1");
        var contact = guest != null ? guest.get(0, UUID.class) : Actor.withModuleRights(() -> records.getObject().make(com.modulyard.contacts.Contacts.CONTACT, Map.of("name", "Walk-in", "kind", "PERSON", "customer", true)));
        var values = with("contactId", contact, "date", local.toLocalDate(), "time", local.toLocalTime().toString().substring(0, 5), "people", people, "channel", "WALK_IN", "area", area, "outside", true, "bookedAs", name, "note", note);
        if (chosen != null && !chosen.isEmpty()) values.put("tables", chosen.stream().map(t -> new HashMap<String, Object>(Map.of("tableId", t))).toList());
        var id = Actor.withModuleRights(() -> records.getObject().make(RESERVATION, values));
        seat(Actor.withModuleRights(() -> records.getObject().lock(RESERVATION, id)));
        return id;
    }
}
