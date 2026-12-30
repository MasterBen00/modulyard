package com.modulyard.events.internal;

import static com.modulyard.events.Events.*;
import static com.modulyard.events.internal.Seats.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Lets people in. A ticket works once, or once each day. */
@Component
class Door {

    /** @param at when it was scanned, for what was kept while there was no connection; @param anyway also when something is left to pay */
    record Scan(String code, OffsetDateTime at, boolean anyway) {}
    /** @param result IN, AGAIN, PAY, UNKNOWN, OTHER, CANCELLED or NOT_SOLD */
    record Result(String result, String code, String name, String kind, String seat, OffsetDateTime before, BigDecimal toPay, String event) {
        static Result of(String result, String code) { return new Result(result, code, null, null, null, null, null, null); }
    }

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Box box;

    Door(DSLContext db, Company.Current companies, Records records, Box box) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.box = box;
    }

    static String place(String area, String seat) { return area == null ? null : seat == null ? area : area + ", " + seat; }
    /** The code itself, or the address of a ticket's page that ends with it. */
    static String clean(String typed) {
        var code = typed == null ? "" : typed.strip().toUpperCase(Locale.ROOT);
        code = code.substring(code.lastIndexOf('/') + 1).replaceAll("[^A-Z0-9]", "");
        return code.length() == 12 ? code.substring(0, 4) + "-" + code.substring(4, 8) + "-" + code.substring(8) : code;
    }

    Result scan(Rec event, Scan s) {
        var code = clean(s.code());
        var found = db.fetchOne("SELECT id FROM events.ticket WHERE code = ? FOR UPDATE", code);
        if (found == null) return Result.of("UNKNOWN", code);
        var t = box.get(TICKET, found.get(0, UUID.class));
        var seat = place(t.text("area"), t.text("seat"));
        if (!t.link("eventId").equals(event.id())) return new Result("OTHER", code, t.text("name"), t.text("kind"), seat, null, null, box.get(EVENT, t.link("eventId")).text("name"));
        if (event.is("state", "CANCELLED")) throw Problem.conflict("This event was called off.");
        if (t.is("state", "CANCELLED") || t.is("state", "HELD")) return new Result(t.is("state", "HELD") ? "NOT_SOLD" : "CANCELLED", code, t.text("name"), t.text("kind"), seat, null, null, null);
        var now = OffsetDateTime.now();
        var at = s.at() == null || s.at().isAfter(now) || s.at().isBefore(now.minusDays(2)) ? now : s.at();
        var day = at.atZoneSameInstant(companies.get().timeZone()).toLocalDate();
        boolean daily = Boolean.TRUE.equals(event.get("daily"));
        var before = db.fetchOne("SELECT at FROM events.entry WHERE ticket_id = ?::uuid" + (daily ? " AND on_date = ?::date" : "") + " ORDER BY at DESC LIMIT 1", daily ? new Object[] {t.id(), day} : new Object[] {t.id()});
        // The same scan sent twice is one person.
        if (before != null && s.at() != null && before.get(0, OffsetDateTime.class).truncatedTo(java.time.temporal.ChronoUnit.MILLIS).isEqual(at.truncatedTo(java.time.temporal.ChronoUnit.MILLIS))) return new Result("IN", code, t.text("name"), t.text("kind"), seat, null, null, null);
        if (before != null) return new Result("AGAIN", code, t.text("name"), t.text("kind"), seat, before.get(0, OffsetDateTime.class), null, null);
        var open = box.toPay(box.get(BOOKING, t.link("bookingId")));
        if (open.signum() > 0 && !s.anyway()) return new Result("PAY", code, t.text("name"), t.text("kind"), seat, null, open, null);
        db.execute("INSERT INTO events.entry (company_id, ticket_id, on_date, at, user_id) VALUES (?::uuid, ?::uuid, ?::date, ?::timestamptz, ?::uuid)", Actor.current().requireCompany(), t.id(), day, at, Actor.current().userId());
        records.set(TICKET, t.id(), with("state", "USED", "cameAt", t.get("cameAt") == null ? at : t.get("cameAt")), "came in");
        return new Result("IN", code, t.text("name"), t.text("kind"), seat, null, open.signum() > 0 ? open : null, null);
    }
    /** Somebody pressed the wrong name. */
    void back(Rec event, String code) {
        var found = db.fetchOne("SELECT id FROM events.ticket WHERE code = ? AND event_id = ?::uuid AND state = 'USED' FOR UPDATE", clean(code), event.id());
        if (found == null) throw Problem.conflict("Nobody went in with this ticket.");
        var id = found.get(0, UUID.class);
        db.execute("DELETE FROM events.entry WHERE id = (SELECT id FROM events.entry WHERE ticket_id = ?::uuid ORDER BY at DESC LIMIT 1)", id);
        if (db.fetchOne("SELECT 1 FROM events.entry WHERE ticket_id = ?::uuid LIMIT 1", id) == null) records.set(TICKET, id, with("state", "VALID", "cameAt", null), "did not come in");
    }
    static final List<String> GOOD = List.of("VALID", "USED");
}
