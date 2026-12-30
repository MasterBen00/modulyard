package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.property.internal.Charges.Step;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** A lease from draft to the last day, and the rent that follows from it. */
@Component
class Leases {

    static final List<String> LIVE = List.of("ACTIVE", "NOTICE");
    private static final Map<Integer, String> EACH = Map.of(1, "month", 3, "quarter", 6, "half year", 12, "year");

    /** @param endsOn a new last day, or null when it goes on without an end; @param open whether it goes on without an end; @param rent a new rent, or null */
    record Change(LocalDate endsOn, boolean open, BigDecimal rent, LocalDate from, String reason, List<Fee> fees) {}
    /** @param amount zero ends it */
    record Fee(String text, BigDecimal amount, UUID taxGroupId) {}
    record FeeRate(LocalDate from, String text, BigDecimal amount, UUID tax, String reason, String person) {}
    record Rent(LocalDate from, BigDecimal rent, String kind, String reason, String person) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Charges charges;
    private final Numbers numbers;
    private final Settings settings;
    private final Company.Current companies;

    Leases(DSLContext db, ObjectProvider<Records> records, Charges charges, Numbers numbers, Settings settings, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.charges = charges;
        this.numbers = numbers;
        this.settings = settings;
        this.companies = companies;
    }

    void check(Draft d) {
        d.setIfEmpty("months", "1");
        d.setIfEmpty("billFrom", d.date("startsOn"));
        for (var f : List.of("increase", "deposit")) d.setIfEmpty(f, BigDecimal.ZERO);
        d.setIfEmpty("noticeDays", 30);
        d.setIfEmpty("salesFree", BigDecimal.ZERO);
        if (d.number("salesFree").signum() < 0) d.problem("salesFree", "This cannot be below zero.");
        if (d.number("salesPercent") != null && (d.number("salesPercent").signum() <= 0 || d.number("salesPercent").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("salesPercent", "Enter more than 0 and at most 100.");
        for (var f : List.of("rent", "deposit", "increase")) if (d.number(f) != null && d.number(f).signum() < 0) d.problem(f, "This cannot be below zero.");
        if (d.number("increase") != null && d.number("increase").compareTo(BigDecimal.valueOf(100)) > 0) d.problem("increase", "Enter at most 100.");
        int notice = ((Number) d.get("noticeDays")).intValue();
        if (notice < 0 || notice > 730) d.problem("noticeDays", "Enter 0 to 730 days.");
        if (d.date("startsOn") != null) {
            if (d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "The end has to be after the start.");
            if (d.date("billFrom").isBefore(d.date("startsOn"))) d.set("billFrom", d.date("startsOn"));
        }
        for (int i = 0; i < d.lines("fees").size(); i++) if (d.lines("fees").get(i).get("amount") instanceof BigDecimal a && a.signum() <= 0) d.problem("fees." + i + ".amount", "Enter an amount above zero.");
        var names = new java.util.HashSet<String>();
        for (int i = 0; i < d.lines("fees").size(); i++) if (d.lines("fees").get(i).get("text") instanceof String t && !names.add(t.strip())) d.problem("fees." + i + ".text", "This is there twice. Use another name, or add the amounts up.");
        if (d.link("unitId") != null && db.fetchOne("SELECT 1 FROM property.unit WHERE id = ?::uuid AND kind = 'SHARED' LIMIT 1", d.link("unitId")) != null) d.problem("unitId", "This is a shared area.");
        if (d.link("unitId") != null && divided(d.link("unitId"))) d.problem("unitId", "This room is let by the bed. Choose one of its beds.");
        if (d.isNew()) {
            d.set("state", "DRAFT");
            if (d.problems().isEmpty()) d.set("number", numbers.next("LEASE", companies.get().today()));
        }
    }

    private boolean divided(UUID unit) { return db.fetchSingle("SELECT property.divided(?::uuid)", unit).get(0, Boolean.class); }

    void start(Rec r) {
        // Nobody can add beds to the room at the same moment.
        db.fetch("SELECT 1 FROM property.unit WHERE id = ?::uuid FOR UPDATE", r.link("unitId"));
        if (divided(r.link("unitId"))) throw Problem.conflict("This room is let by the bed. Choose one of its beds.");
        var contact = db.fetchSingle("SELECT name, blocked FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        if (contact.get(1, Boolean.class)) throw Problem.conflict(contact.get(0, String.class) + " is blocked.");
        free(r, r.date("endsOn"));
        db.execute("INSERT INTO property.lease_rent (company_id, lease_id, from_date, rent, kind, made_by) VALUES (?::uuid, ?::uuid, ?::date, ?, 'START', ?::uuid)", Actor.current().requireCompany(), r.id(), r.date("billFrom"), r.number("rent"), Actor.current().userId());
        for (var f : r.lines("fees")) addFee(r.id(), r.date("billFrom"), (String) f.get("text"), (BigDecimal) f.get("amount"), (UUID) f.get("taxGroupId"), null);
        guarded(() -> records.getObject().set(LEASE, r.id(), Map.of("state", "ACTIVE"), "started"));
        // Whoever signs lives there, unless they are on the list already.
        if (db.fetchOne("SELECT 1 FROM property.resident WHERE unit_id = ?::uuid AND contact_id = ?::uuid AND ends_on IS NULL AND archived_at IS NULL LIMIT 1", r.link("unitId"), r.link("contactId")) == null)
            Actor.withModuleRights(() -> records.getObject().make(RESIDENT, Map.of("unitId", r.link("unitId"), "contactId", r.link("contactId"), "role", "TENANT", "people", 1, "startsOn", r.date("startsOn"))));
        charge(r.id(), "The lease was changed");
    }

    private void free(Rec r, LocalDate last) {
        var other = db.fetchOne("""
                SELECT l.number, c.name, coalesce(l.last_on, l.ends_on) FROM property.lease l JOIN contacts.contact c ON c.id = l.contact_id WHERE l.unit_id = ?::uuid AND l.id <> ?::uuid AND l.state IN ('ACTIVE', 'NOTICE', 'ENDED')
                   AND daterange(l.starts_on, coalesce(l.last_on, l.ends_on), '[]') && daterange(?::date, ?::date, '[]') ORDER BY l.starts_on LIMIT 1""", r.link("unitId"), r.id(), r.date("startsOn"), last);
        if (other != null) throw Problem.conflict("This unit belongs to " + other.get(1) + " (" + other.get(0) + ")" + (other.get(2) == null ? " without an end." : " until " + companies.get().date(other.get(2, LocalDate.class)) + "."));
    }

    /** The database has the last word when two people start a lease at once. */
    private static void guarded(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof SQLException s && "23P01".equals(s.getSQLState())) throw Problem.conflict("This unit has another lease on these days.");
            throw e;
        }
    }

    void cancel(Rec r) { records.getObject().set(LEASE, r.id(), Map.of("state", "CANCELLED"), "cancelled"); }

    /** Someone moves out. Without an own last day, the agreed notice time counts. */
    LocalDate notice(Rec r, LocalDate day, LocalDate last) {
        if (!r.is("state", "ACTIVE")) throw Problem.conflict(r.is("state", "NOTICE") ? "Notice was given already." : "This lease is not running.");
        var given = day == null ? companies.get().today() : day;
        if (given.isBefore(r.date("startsOn"))) throw Problem.invalidField("day", "This is before the lease.");
        var until = last != null ? last : given.plusDays(((Number) r.get("noticeDays")).longValue());
        if (until.isBefore(given)) throw Problem.invalidField("last", "This is before the notice.");
        if (r.date("endsOn") != null && until.isAfter(r.date("endsOn"))) until = r.date("endsOn");
        records.getObject().set(LEASE, r.id(), Map.of("state", "NOTICE", "noticeOn", given, "lastOn", until), "notice for " + companies.get().date(until));
        charge(r.id(), "Notice was given");
        return until;
    }

    void withdraw(Rec r) {
        free(r, r.date("endsOn"));
        var values = new HashMap<String, Object>(Map.of("state", "ACTIVE"));
        values.put("noticeOn", null);
        values.put("lastOn", null);
        guarded(() -> records.getObject().set(LEASE, r.id(), values, "notice withdrawn"));
        charge(r.id(), "Notice was withdrawn");
    }

    /** The keys are back. Rent that was charged for later days is taken back. */
    void end(Rec r, LocalDate last, String reason) {
        if (!LIVE.contains(r.text("state"))) throw Problem.conflict("This lease is not running.");
        var day = last != null ? last : r.date("lastOn") != null ? r.date("lastOn") : companies.get().today();
        if (day.isBefore(r.date("startsOn"))) throw Problem.invalidField("last", "This is before the lease.");
        if (day.isAfter(companies.get().today())) throw Problem.invalidField("last", "This is still to come. Give notice for that day instead.");
        if (reason == null || reason.isBlank()) throw Problem.invalidField("reason", "Write down why.");
        var agreed = r.date("lastOn") != null ? r.date("lastOn") : r.date("endsOn");
        // Somebody who stays longer than agreed pays for it, but not when another lease starts there.
        if (agreed != null && day.isAfter(agreed)) free(r, day);
        guarded(() -> records.getObject().set(LEASE, r.id(), Map.of("state", "ENDED", "lastOn", day, "endReason", reason.strip()), "ended"));
        db.fetch("SELECT id FROM property.resident WHERE unit_id = ?::uuid AND contact_id = ?::uuid AND ends_on IS NULL AND starts_on <= ?::date AND archived_at IS NULL", r.link("unitId"), r.link("contactId"), day).getValues(0, UUID.class)
                .forEach(id -> records.getObject().set(RESIDENT, id, Map.of("endsOn", day), "moved out"));
        charge(r.id(), "The lease ended on " + companies.get().date(day));
    }

    void change(Rec r, Change c) {
        if (!LIVE.contains(r.text("state"))) throw Problem.conflict(r.is("state", "DRAFT") ? "Change the draft itself." : "This lease is not running.");
        if (c.reason() == null || c.reason().isBlank() || c.reason().length() > 2000) throw Problem.invalidField("reason", "Write down why.");
        boolean end = c.open() ? r.date("endsOn") != null : c.endsOn() != null && !c.endsOn().equals(r.date("endsOn"));
        var fees = c.fees() == null ? List.<Fee>of() : c.fees();
        if (!end && c.rent() == null && fees.isEmpty()) throw Problem.invalid("Change the end, the rent or a fee.");
        if (end) {
            if (r.is("state", "NOTICE")) throw Problem.invalidField("endsOn", "Notice was given. Withdraw it first.");
            var last = c.open() ? null : c.endsOn();
            if (last != null && last.isBefore(r.date("startsOn"))) throw Problem.invalidField("endsOn", "The end has to be after the start.");
            free(r, last);
            var values = new HashMap<String, Object>();
            values.put("endsOn", last);
            guarded(() -> records.getObject().set(LEASE, r.id(), values, (last == null ? "now without an end" : "now until " + companies.get().date(last)) + ": " + c.reason().strip()));
        }
        if (c.rent() != null) {
            if (c.rent().signum() < 0) throw Problem.invalidField("rent", "This cannot be below zero.");
            if (c.from() == null || c.from().isBefore(r.date("billFrom"))) throw Problem.invalidField("from", "Choose a day in the lease.");
            var next = db.fetchOne("SELECT max(from_date) FROM property.lease_rent WHERE lease_id = ?::uuid HAVING max(from_date) >= ?::date", r.id(), c.from());
            if (next != null) throw Problem.invalidField("from", "The rent changes on " + companies.get().date(next.get(0, LocalDate.class)) + " already. Choose a later day.");
            db.execute("INSERT INTO property.lease_rent (company_id, lease_id, from_date, rent, kind, reason, made_by) VALUES (?::uuid, ?::uuid, ?::date, ?, 'AGREED', ?, ?::uuid)", Actor.current().requireCompany(), r.id(), c.from(), c.rent(), c.reason().strip(), Actor.current().userId());
            records.getObject().set(LEASE, r.id(), Map.of("rent", c.rent()), "rent " + companies.get().money(c.rent()) + " from " + companies.get().date(c.from()) + ": " + c.reason().strip());
        }
        if (!fees.isEmpty()) fees(r, c, fees);
        charge(r.id(), c.reason().strip());
    }

    private void fees(Rec r, Change c, List<Fee> fees) {
        if (c.from() == null || c.from().isBefore(r.date("billFrom"))) throw Problem.invalidField("from", "Choose a day in the lease.");
        var lines = new LinkedHashMap<String, Map<String, Object>>();
        for (var f : r.lines("fees")) lines.put((String) f.get("text"), new HashMap<>(Map.of("text", f.get("text"), "amount", f.get("amount"))));
        for (var f : r.lines("fees")) lines.get((String) f.get("text")).put("taxGroupId", f.get("taxGroupId"));
        for (int i = 0; i < fees.size(); i++) {
            var f = fees.get(i);
            if (f.text() == null || f.text().isBlank() || f.text().length() > 200) throw Problem.invalidField("fees." + i + ".text", "Write what it is for.");
            var text = f.text().strip();
            var old = lines.get(text);
            if (f.amount() == null || f.amount().signum() < 0 || f.amount().signum() == 0 && old == null) throw Problem.invalidField("fees." + i + ".amount", "Enter an amount above zero.");
            if (f.amount().stripTrailingZeros().scale() > decimals()) throw Problem.invalidField("fees." + i + ".amount", "This has too many decimals.");
            var next = db.fetchOne("SELECT max(from_date) FROM property.fee_rate WHERE lease_id = ?::uuid AND text = ? HAVING max(from_date) >= ?::date", r.id(), text, c.from());
            if (next != null) throw Problem.invalidField("from", text + " changes on " + companies.get().date(next.get(0, LocalDate.class)) + " already. Choose a later day.");
            // The tax of a fee stays, as a period can have only one.
            var tax = old != null ? (UUID) old.get("taxGroupId") : f.taxGroupId();
            if (tax != null && db.fetchOne("SELECT 1 FROM catalogue.tax_group WHERE id = ?::uuid LIMIT 1", tax) == null) throw Problem.invalidField("fees." + i + ".taxGroupId", "Choose a tax.");
            addFee(r.id(), c.from(), text, f.amount(), tax, c.reason().strip());
            if (f.amount().signum() == 0) lines.remove(text);
            else {
                var line = new HashMap<String, Object>(Map.of("text", text, "amount", f.amount()));
                line.put("taxGroupId", tax);
                lines.put(text, line);
            }
        }
        records.getObject().set(LEASE, r.id(), Map.of("fees", List.copyOf(lines.values())), "fees changed from " + companies.get().date(c.from()) + ": " + c.reason().strip());
    }

    private void addFee(UUID lease, LocalDate from, String text, BigDecimal amount, UUID tax, String reason) {
        db.execute("INSERT INTO property.fee_rate (company_id, lease_id, from_date, text, amount, tax_group_id, reason, made_by) VALUES (?::uuid, ?::uuid, ?::date, ?, ?, ?::uuid, ?, ?::uuid)", Actor.current().requireCompany(), lease, from, text.strip(), amount, tax, reason, Actor.current().userId());
    }

    List<FeeRate> feeRates(UUID lease) {
        return db.resultQuery("SELECT f.from_date, f.text, f.amount, f.tax_group_id, f.reason, u.name FROM property.fee_rate f LEFT JOIN platform.app_user u ON u.id = f.made_by WHERE f.lease_id = ?::uuid ORDER BY f.from_date, f.id", lease)
                .fetch(f -> new FeeRate(f.get(0, LocalDate.class), f.get(1, String.class), f.get(2, BigDecimal.class), f.get(3, UUID.class), f.get(4, String.class), f.get(5, String.class)));
    }

    List<Rent> rents(UUID lease) {
        return db.resultQuery("SELECT r.from_date, r.rent, r.kind, r.reason, u.name FROM property.lease_rent r LEFT JOIN platform.app_user u ON u.id = r.made_by WHERE r.lease_id = ?::uuid ORDER BY r.from_date", lease)
                .fetch(r -> new Rent(r.get(0, LocalDate.class), r.get(1, BigDecimal.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class)));
    }

    /** Adds the increase of each year that has begun, or begins before this day. */
    private void increase(Rec r, LocalDate until) {
        var percent = r.number("increase");
        if (percent.signum() == 0) return;
        var last = r.date("lastOn") != null ? r.date("lastOn") : r.date("endsOn");
        for (int year = 1; ; year++) {
            var day = r.date("startsOn").plusYears(year);
            if (day.isAfter(until) || last != null && day.isAfter(last)) return;
            var rents = rents(r.id());
            // An agreement from that day on, or a later one, counts instead.
            if (!day.isAfter(rents.getFirst().from()) || rents.stream().anyMatch(x -> !x.from().isBefore(day))) continue;
            var rent = round(rents.getLast().rent().multiply(BigDecimal.ONE.add(percent.movePointLeft(2))));
            db.execute("INSERT INTO property.lease_rent (company_id, lease_id, from_date, rent, kind) VALUES (?::uuid, ?::uuid, ?::date, ?, 'YEARLY')", Actor.current().requireCompany(), r.id(), day, rent);
            records.getObject().set(LEASE, r.id(), Map.of("rent", rent), "yearly increase from " + companies.get().date(day));
        }
    }

    private int decimals() { return Company.decimals(companies.get().currencyCode()); }
    private BigDecimal round(BigDecimal amount) { return amount.setScale(decimals(), RoundingMode.HALF_UP); }

    private record Wanted(String kind, String text, BigDecimal whole, UUID tax) {}

    /**
     * Charges every period that has begun or begins soon, and corrects those that were charged when the lease was different. Running it again changes nothing.
     *
     * @param why the reason written on corrections
     */
    void charge(UUID lease, String why) {
        var r = records.getObject().lock(LEASE, lease);
        if (!List.of("ACTIVE", "NOTICE", "ENDED").contains(r.text("state"))) return;
        var horizon = companies.get().today().plusDays(settings.get().daysAhead());
        increase(r, horizon);
        var rents = rents(lease);
        var feeRates = feeRates(lease);
        var last = r.date("lastOn") != null ? r.date("lastOn") : r.date("endsOn");
        int months = Integer.parseInt(r.text("months"));
        var property = db.fetchSingle("SELECT property_id FROM property.unit WHERE id = ?::uuid", r.link("unitId")).get(0, UUID.class);
        record Key(String kind, String text, LocalDate from) {}
        record Sum(BigDecimal amount, LocalDate to, UUID tax) {}
        var have = new java.util.LinkedHashMap<Key, Sum>();
        for (var c : db.fetch("SELECT kind, text, from_date, sum(amount), max(to_date), min(tax_group_id::text)::uuid FROM property.charge WHERE lease_id = ?::uuid AND kind IN ('RENT', 'FEE') GROUP BY kind, text, from_date ORDER BY from_date, kind DESC, text", lease))
            have.put(new Key(c.get(0, String.class), c.get(1, String.class), c.get(2, LocalDate.class)), new Sum(c.get(3, BigDecimal.class), c.get(4, LocalDate.class), c.get(5, UUID.class)));
        // Periods that were charged ahead stay in view, whatever the setting is now.
        var until = have.keySet().stream().map(Key::from).filter(d -> d.isAfter(horizon)).max(LocalDate::compareTo).orElse(horizon);
        for (var p : Periods.of(r.date("startsOn"), months, r.yes("firstOfMonth"), r.date("billFrom"), last, until)) {
            var rent = rents.stream().filter(x -> !x.from().isAfter(p.from())).reduce((a, b) -> b).orElse(rents.getFirst()).rent();
            var wanted = new ArrayList<Wanted>();
            if (rent.signum() > 0 || have.containsKey(new Key("RENT", "Rent", p.from()))) wanted.add(new Wanted("RENT", "Rent", rent, r.link("taxGroupId")));
            var fees = new LinkedHashMap<String, FeeRate>();
            for (var f : feeRates) if (!f.from().isAfter(p.from())) fees.put(f.text(), f);
            for (var f : fees.values()) if (f.amount().signum() > 0 || have.containsKey(new Key("FEE", f.text(), p.from()))) wanted.add(new Wanted("FEE", f.text(), f.amount(), f.tax()));
            for (var w : wanted) {
                var amount = round(p.part(w.whole(), decimals()));
                var steps = new ArrayList<Step>(List.of(new Step(w.text() + " for a " + EACH.get(months), w.whole())));
                if (p.days() != p.of()) steps.add(new Step(p.days() + " of " + p.of() + " days", amount));
                var sum = have.remove(new Key(w.kind(), w.text(), p.from()));
                if (sum == null) charges.add(new Charges.New(property, r.link("unitId"), lease, r.link("contactId"), w.kind(), w.text(), p.from(), p.to(), amount, steps, null, w.tax(), null, null, false));
                else if (sum.amount().compareTo(amount) != 0) {
                    steps.add(new Step("Charged before", sum.amount().negate()));
                    charges.add(new Charges.New(property, r.link("unitId"), lease, r.link("contactId"), w.kind(), w.text(), p.from(), p.to(), amount.subtract(sum.amount()), steps, why, sum.tax(), null, null, true));
                }
            }
        }
        // What is left was charged for days that are no longer in the lease.
        for (var e : have.entrySet()) if (e.getValue().amount().signum() != 0) {
            var k = e.getKey();
            charges.add(new Charges.New(property, r.link("unitId"), lease, r.link("contactId"), k.kind(), k.text(), k.from(), e.getValue().to(), e.getValue().amount().negate(), List.of(new Step("Charged before", e.getValue().amount().negate())), why, e.getValue().tax(), null, null, true));
        }
    }

    /** All leases that run. An ended one gets its last correction when it ends. */
    void chargeAll() {
        for (var id : db.fetch("SELECT id FROM property.lease WHERE state IN ('ACTIVE', 'NOTICE') AND archived_at IS NULL ORDER BY id").getValues(0, UUID.class)) charge(id, "The lease was changed");
    }
}
