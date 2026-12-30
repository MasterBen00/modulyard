package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
import static com.modulyard.charity.internal.Settings.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Volunteers and the times they help. */
@Component
class People {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Letters letters;

    People(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Letters letters) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.letters = letters;
    }

    private Rec get(String type, UUID id) { return Actor.withModuleRights(() -> records.getObject().get(type, id)); }
    Rec shift(UUID id) { return Actor.withModuleRights(() -> records.getObject().lock(SHIFT, id)); }
    static OffsetDateTime at(Rec r, String field) { return (OffsetDateTime) r.get(field); }
    private LocalDate day(OffsetDateTime at) { return at.atZoneSameInstant(companies.get().timeZone()).toLocalDate(); }

    void check(Draft d) {
        if (d.text("email") != null && db.fetchOne("SELECT 1 FROM charity.volunteer WHERE lower(email) = lower(?) AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("email"), d.isNew() ? null : d.before().id()) != null) d.problem("email", "Somebody helps with this address already.");
    }
    void activate(Rec v) {
        records.getObject().set(VOLUNTEER, v.id(), with("state", "ACTIVE", "agreedOn", v.get("agreedOn") == null ? companies.get().today() : v.get("agreedOn")), "can help now");
        letters.welcome(v.id(), true);
    }
    void stop(Rec v) {
        records.getObject().set(VOLUNTEER, v.id(), Map.of("state", "ENDED"), "does not help any more");
        for (var s : db.fetch("SELECT s.id, s.shift_id FROM charity.signup s JOIN charity.shift h ON h.id = s.shift_id WHERE s.volunteer_id = ?::uuid AND s.state = 'COMING' AND h.starts_at > now() ORDER BY s.shift_id", v.id())) leave(shift(s.get(1, UUID.class)), v.id(), false);
    }

    void checkShift(Draft d) {
        OffsetDateTime from = (OffsetDateTime) d.get("startsAt"), to = (OffsetDateTime) d.get("endsAt");
        if (from != null && to != null && !to.isAfter(from)) d.problem("endsAt", "This is before it starts.");
        else if (from != null && to != null && Duration.between(from, to).toHours() > 72) d.problem("endsAt", "Use at most three days for one time.");
        if (!d.isNew() && d.get("needed") != null && (Integer) d.get("needed") < (Integer) d.before().get("coming")) d.problem("needed", d.before().get("coming") + " people come already.");
    }
    void shiftSaved(Rec s) {
        var told = letters.when(s) + "|" + s.text("place");
        var before = db.fetchSingle("SELECT note_told FROM charity.shift WHERE id = ?::uuid", s.id()).get(0, String.class);
        if (told.equals(before)) return;
        db.execute("UPDATE charity.shift SET note_told = ?, reminded_at = NULL WHERE id = ?::uuid", told, s.id());
        if (before != null && at(s, "startsAt").isAfter(OffsetDateTime.now())) coming(s.id()).forEach(v -> letters.moved(v, s));
    }
    private java.util.List<UUID> coming(UUID shift) { return db.fetch("SELECT volunteer_id FROM charity.signup WHERE shift_id = ?::uuid AND state = 'COMING' ORDER BY id", shift).getValues(0, UUID.class); }
    void callOff(Rec s) {
        var people = coming(s.id());
        records.getObject().set(SHIFT, s.id(), Map.of("state", "CANCELLED"), "called off");
        if (at(s, "startsAt").isAfter(OffsetDateTime.now())) people.forEach(v -> letters.calledOff(v, s));
        for (var id : db.fetch("SELECT id FROM charity.signup WHERE shift_id = ?::uuid AND state = 'COMING'", s.id()).getValues(0, UUID.class)) records.getObject().set(SIGNUP, id, Map.of("state", "CANCELLED"), "called off");
        recount(s.id());
    }
    private void recount(UUID shift) {
        records.getObject().set(SHIFT, shift, Map.of("coming", db.fetchSingle("SELECT count(*)::int FROM charity.signup WHERE shift_id = ?::uuid AND state <> 'CANCELLED' AND state <> 'MISSED'", shift).get(0)), "counted who comes");
    }

    /** Why somebody cannot take this time, or null. The shift is locked, so the last place goes to one person. */
    String refuse(Rec s, Rec v) {
        if (!v.is("state", "ACTIVE")) return "We get in touch with you first. After that you can choose when you help.";
        if (!s.is("state", "OPEN")) return "This does not take place.";
        if (s.yes("onlyChecked") && (v.date("checkedUntil") == null || v.date("checkedUntil").isBefore(day(at(s, "endsAt"))))) return "This needs a background check that is valid on that day.";
        if (db.fetchOne("SELECT 1 FROM charity.signup WHERE shift_id = ?::uuid AND volunteer_id = ?::uuid AND state <> 'CANCELLED' LIMIT 1", s.id(), v.id()) != null) return "You are on the list already.";
        if (db.fetchOne("SELECT 1 FROM charity.signup g JOIN charity.shift h ON h.id = g.shift_id WHERE g.volunteer_id = ?::uuid AND g.state = 'COMING' AND h.starts_at < ?::timestamptz AND h.ends_at > ?::timestamptz LIMIT 1", v.id(), at(s, "endsAt"), at(s, "startsAt")) != null) return "This is at the same time as another one.";
        return null;
    }
    void join(Rec s, UUID volunteer, boolean byUs) {
        // Two times of one person are checked one after the other.
        var v = Actor.withModuleRights(() -> records.getObject().lock(VOLUNTEER, volunteer));
        var no = refuse(s, v);
        if (no != null) throw Problem.conflict(byUs ? v.text("name") + ": " + no : no);
        if (!byUs && !at(s, "startsAt").isAfter(OffsetDateTime.now())) throw Problem.conflict("This has started already.");
        if ((Integer) s.get("coming") >= (Integer) s.get("needed")) throw Problem.conflict("Enough people come already.");
        Actor.withModuleRights(() -> records.getObject().make(SIGNUP, with("name", v.text("name"), "shiftId", s.id(), "volunteerId", volunteer, "state", "COMING")));
        recount(s.id());
        letters.joined(volunteer, s);
    }
    void leave(Rec s, UUID volunteer, boolean tell) {
        var g = db.fetchOne("SELECT id, name FROM charity.signup WHERE shift_id = ?::uuid AND volunteer_id = ?::uuid AND state = 'COMING'", s.id(), volunteer);
        if (g == null) throw Problem.notFound();
        records.getObject().set(SIGNUP, g.get(0, UUID.class), Map.of("state", "CANCELLED"), "cannot come");
        recount(s.id());
        if (tell) letters.left(s, g.get(1, String.class));
    }
    /** @param hours how long somebody really helped, or null for the planned time */
    void came(Rec s, UUID signup, boolean came, BigDecimal hours) {
        var g = get(SIGNUP, signup);
        if (!g.link("shiftId").equals(s.id()) || g.is("state", "CANCELLED")) throw Problem.notFound();
        if (at(s, "startsAt").isAfter(OffsetDateTime.now().plusHours(1))) throw Problem.conflict("This is still to come.");
        var planned = new BigDecimal(Duration.between(at(s, "startsAt"), at(s, "endsAt")).toMinutes()).divide(new BigDecimal(60), 2, java.math.RoundingMode.HALF_UP);
        var real = !came ? null : hours == null ? planned : hours;
        if (real != null && (real.signum() < 0 || real.compareTo(new BigDecimal(100)) > 0 || real.stripTrailingZeros().scale() > 2)) throw Problem.invalidField("hours", "Use 0 to 100 hours.");
        records.getObject().set(SIGNUP, signup, with("state", came ? "CAME" : "MISSED", "hours", real), came ? "came" : "did not come");
        recount(s.id());
        var sum = db.fetchSingle("SELECT coalesce(sum(g.hours), 0), max(h.starts_at) FROM charity.signup g JOIN charity.shift h ON h.id = g.shift_id WHERE g.volunteer_id = ?::uuid AND g.state = 'CAME'", g.link("volunteerId"));
        records.getObject().set(VOLUNTEER, g.link("volunteerId"), with("hours", sum.get(0), "lastOn", sum.get(1) == null ? null : day(sum.get(1, OffsetDateTime.class))), "added up the hours");
    }

    void daily(LocalDate today) {
        for (var id : db.fetch("UPDATE charity.shift SET reminded_at = now() WHERE state = 'OPEN' AND archived_at IS NULL AND reminded_at IS NULL AND (starts_at AT TIME ZONE ?)::date = ?::date + 1 RETURNING id", companies.get().timeZone().getId(), today).getValues(0, UUID.class)) {
            var s = get(SHIFT, id);
            coming(id).forEach(v -> letters.tomorrow(v, s));
        }
    }
}
