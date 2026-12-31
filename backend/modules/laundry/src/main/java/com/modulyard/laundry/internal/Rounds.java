package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;
import static com.modulyard.laundry.internal.LaundryStore.*;
import static com.modulyard.laundry.internal.LaundryTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
class Rounds {

    record Window(UUID id, String name, LocalDate day, String starts, String ends, int free) {}
    record Round(UUID requestId, LocalDate day, String driver) {}
    record Visit(UUID requestId, UUID windowId, LocalDate day, UUID ticketId, String name, String address, String phone, String email, String kind, boolean weekly) {}
    record Assign(UUID roundId) {}
    record Finish(String state, Integer bags, String signature, String note) {}

    private final DSLContext db;
    private final LaundryStore store;
    private final LaundrySettings settings;
    private final Numbers numbers;
    private final Counter counter;
    private final Floor floor;

    Rounds(DSLContext db, LaundryStore store, LaundrySettings settings, Numbers numbers, Counter counter, Floor floor) {
        this.db = db;
        this.store = store;
        this.settings = settings;
        this.numbers = numbers;
        this.counter = counter;
        this.floor = floor;
    }

    private static final String WINDOWS = """
            SELECT w.id,w.name,w.weekday,w.starts_at,w.ends_at,w.capacity FROM laundry.window w
             WHERE w.archived_at IS NULL
            """;

    List<Window> windows(LocalDate from, boolean openPage) {
        var today = store.today();
        if (from == null) from = today;
        if (from.isBefore(today) || from.isAfter(today.plusDays(42))) throw Problem.invalidField("from", "Choose a date in the next six weeks.");
        var plan = settings.get();
        var rows = db.fetch(WINDOWS + " ORDER BY w.starts_at,w.id");
        var time = LocalTime.now(store.companyDetails().timeZone());
        var result = new ArrayList<Window>();
        for (var day = from; !day.isAfter(from.plusDays(6)); day = day.plusDays(1)) {
            if (!plan.open(day)) continue;
            for (var r : rows) {
                if (r.get(2, Integer.class) != day.getDayOfWeek().getValue() || openPage && day.equals(today) && !time.isBefore(LocalTime.parse(r.get(3, String.class)))) continue;
                var window = window(r, day);
                if (window.free() > 0) result.add(window);
            }
        }
        return result;
    }

    private Window window(org.jooq.Record r, LocalDate day) {
        var id = r.get(0, UUID.class);
        var used = db.fetchSingle("SELECT count(*) FROM laundry.stop WHERE window_id = ?::uuid AND on_date = ?::date AND state <> 'CANCELLED'", id, day).get(0, Integer.class);
        return new Window(id, r.get(1, String.class), day, r.get(3, String.class), r.get(4, String.class), Math.max(0, r.get(5, Integer.class) - used));
    }

    UUID round(Round r) {
        Actor.current().require(COUNTER);
        store.gate();
        var old = store.request(ROUND, r.requestId());
        if (old != null) return store.get(ROUND, old).id();
        var day = future(r.day(), 42);
        var id = store.make(ROUND, "number", numbers.next("LRT", day), "onDate", day, "driver", required("driver", r.driver(), 100));
        store.remember(ROUND, id, r.requestId());
        return id;
    }

    UUID visit(Visit v, boolean openPage) {
        if (!openPage) Actor.current().require(COUNTER);
        store.gate();
        if (openPage && settings.bookingKey() == null) throw Problem.notFound();
        var old = store.request(STOP, v.requestId());
        if (old != null) return openPage ? old : store.get(STOP, old).id();
        if (openPage && v.windowId() == null) throw Problem.invalidField("windowId", "Choose a free window.");
        var day = future(v.day(), 48);
        var kind = openPage ? "COLLECT" : required("kind", v.kind(), 20);
        if (!List.of("COLLECT", "DELIVER").contains(kind)) throw Problem.invalidField("kind", "Choose collection or delivery.");
        var address = required("address", v.address(), 600);
        var name = required("name", v.name(), 100);
        var phone = required("phone", v.phone(), 40);
        var email = optional("email", v.email(), 200);
        if (email != null && !email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw Problem.invalidField("email", "Enter a complete email address.");
        boolean collection = kind.equals("COLLECT");
        if (!collection && v.ticketId() == null) throw Problem.invalidField("ticketId", "Choose the order to deliver.");
        var ticket = collection || openPage ? null : store.get(TICKET, v.ticketId()).id();
        if (v.weekly() && !collection) throw Problem.invalidField("weekly", "Only collections can repeat.");
        Window w = null;
        if (collection || v.windowId() != null) {
            var row = db.fetchOne(WINDOWS + " AND w.id = ?::uuid FOR SHARE", v.windowId());
            if (row == null || row.get(2, Integer.class) != day.getDayOfWeek().getValue() || !settings.get().open(day) ||
                    openPage && day.equals(store.today()) && !LocalTime.now(store.companyDetails().timeZone()).isBefore(LocalTime.parse(row.get(3, String.class))))
                throw Problem.invalidField("windowId", "Choose a free window.");
            w = window(row, day);
            if (w.free() == 0) throw Problem.invalidField("windowId", "This window is full.");
        }
        var id = add(day, name, address, phone, email, kind, ticket, w, v.weekly(), null);
        store.remember(STOP, id, v.requestId());
        return id;
    }

    private UUID add(LocalDate day, String name, String address, String phone, String email, String kind, UUID ticket, Window w, boolean weekly, UUID repeatOf) {
        return store.make(STOP, "onDate", day, "name", name, "address", address, "phone", phone, "email", email,
                "kind", kind, "ticketId", ticket, "windowId", w == null ? null : w.id(), "windowName", w == null ? null : w.name() + " " + w.starts() + "–" + w.ends(),
                "weekly", weekly, "repeatOf", repeatOf, "state", "WAITING");
    }

    void assign(UUID id, UUID roundId) {
        Actor.current().require(COUNTER);
        store.gate();
        var stop = store.lock(STOP, id);
        if (!stop.is("state", "WAITING")) throw Problem.conflict("This stop is finished.");
        if (roundId != null && !stop.date("onDate").equals(store.get(ROUND, roundId).date("onDate"))) throw Problem.invalidField("roundId", "Choose a round on the same day.");
        store.set(STOP, id, roundId == null ? "taken off round" : "put on round", "roundId", roundId);
    }

    void cancel(UUID id) {
        Actor.current().require(COUNTER);
        store.gate();
        var stop = store.lock(STOP, id);
        if (stop.is("state", "WAITING")) store.set(STOP, id, "stop cancelled", "state", "CANCELLED", "weekly", false);
        else if (stop.yes("weekly")) store.set(STOP, id, "weekly visits stopped", "weekly", false);
        else throw Problem.conflict("There is nothing to cancel.");
        if (stop.yes("weekly")) {
            var dates = db.fetch("SELECT id FROM laundry.stop WHERE repeat_of = ?::uuid AND on_date >= ?::date AND state = 'WAITING' FOR UPDATE", id, store.today()).getValues(0, UUID.class);
            for (var copy : dates) store.set(STOP, copy, "weekly visits stopped", "state", "CANCELLED");
        }
    }

    void photo(UUID id, MultipartFile file) {
        Actor.current().require(DRIVE);
        store.gate();
        var stop = store.lock(STOP, id);
        driveable(stop);
        if (!stop.is("kind", "DELIVER")) throw Problem.conflict("Use a photo for delivery proof.");
        store.set(STOP, id, "delivery photo added", "photo", floor.addPhoto(STOP, id, file));
    }

    void finish(UUID id, Finish form) {
        Actor.current().require(DRIVE);
        store.gate();
        var stop = store.lock(STOP, id);
        driveable(stop);
        var done = required("state", form.state(), 20);
        if (!List.of("DONE", "MISSED").contains(done)) throw Problem.invalidField("state", "Choose done or missed.");
        var signature = optional("signature", form.signature(), 250);
        var note = done.equals("MISSED") ? required("note", form.note(), 1000) : optional("note", form.note(), 1000);
        if (done.equals("DONE")) {
            if (form.bags() == null || form.bags() < 1 || form.bags() > 500) throw Problem.invalidField("bags", "Count 1 to 500 bags.");
            if (stop.is("kind", "DELIVER")) {
                if (signature == null && stop.get("photo") == null) throw Problem.invalidField("signature", "Ask for a signature or add a delivery photo.");
                counter.handOut(stop.link("ticketId"), List.of(), true, DRIVE);
            }
        }
        store.set(STOP, id, done.equals("DONE") ? "stop done" : "stop missed", "state", done, "bags", done.equals("DONE") ? form.bags() : null,
                "signature", done.equals("DONE") ? signature : null, "note", note, "doneAt", OffsetDateTime.now());
    }

    private void driveable(Rec stop) {
        if (!stop.is("state", "WAITING")) throw Problem.conflict("This stop is already finished.");
        if (stop.link("roundId") == null) throw Problem.conflict("Put this stop on a round first.");
        store.get(ROUND, stop.link("roundId"));
        if (stop.date("onDate").isAfter(store.today())) throw Problem.conflict("This stop is on a future day.");
    }

    Map<String, Object> board(LocalDate day, boolean planned) {
        var actor = Actor.current();
        actor.require(ROUND + ".view");
        actor.require(STOP + ".view");
        if (planned) actor.require(COUNTER);
        else actor.require(DRIVE);
        day = day == null ? store.today() : day;
        return with("day", day,
                "rounds", db.fetch("SELECT id,number,driver FROM laundry.round WHERE on_date = ?::date ORDER BY number LIMIT 200", day).map(Rows::plain),
                "stops", db.fetch("""
                        SELECT s.id,s.round_id AS "roundId",s.name,s.address,s.phone,s.kind,s.state,s.window_name AS "windowName",s.weekly,s.bags,s.photo,t.number AS "orderNumber"
                         FROM laundry.stop s LEFT JOIN laundry.ticket t ON t.id = s.ticket_id WHERE s.on_date = ?::date AND s.state <> 'CANCELLED' AND (? OR s.round_id IS NOT NULL)
                         ORDER BY s.window_name NULLS LAST,s.created_at,s.id LIMIT 500
                        """, day, planned).map(Rows::plain));
    }

    void repeat(LocalDate today) {
        store.gate();
        var plan = settings.get();
        for (var seed : db.fetch("SELECT id,on_date,window_id,name,address,phone,email FROM laundry.stop WHERE weekly AND kind = 'COLLECT' AND state <> 'CANCELLED' ORDER BY created_at,id")) {
            var id = seed.get("id", UUID.class);
            var first = seed.get("on_date", LocalDate.class);
            var from = today.isAfter(first) ? today : first.plusWeeks(1);
            var day = from.plusDays(Math.floorMod(first.getDayOfWeek().getValue() - from.getDayOfWeek().getValue(), 7));
            if (day.isAfter(today.plusDays(7)) || !plan.open(day) || db.fetchOne("SELECT 1 FROM laundry.stop WHERE repeat_of = ?::uuid AND on_date = ?::date LIMIT 1", id, day) != null) continue;
            var row = db.fetchOne(WINDOWS + " AND w.id = ?::uuid FOR SHARE", seed.get("window_id", UUID.class));
            if (row == null || row.get(2, Integer.class) != day.getDayOfWeek().getValue()) continue;
            var w = window(row, day);
            if (w.free() > 0) add(day, seed.get("name", String.class), seed.get("address", String.class), seed.get("phone", String.class), seed.get("email", String.class), "COLLECT", null, w, false, id);
        }
    }

    private LocalDate future(LocalDate day, int ahead) {
        var today = store.today();
        if (day == null || day.isBefore(today) || day.isAfter(today.plusDays(ahead))) throw Problem.invalidField("day", "Choose a date in the next six weeks.");
        return day;
    }
}
