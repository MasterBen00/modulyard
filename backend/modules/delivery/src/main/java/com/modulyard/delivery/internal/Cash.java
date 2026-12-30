package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.HANDOVER;
import static com.modulyard.delivery.Delivery.JOB;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Money that drivers collect at the door. Lines are only ever added, always with the driver locked,
 * so what was collected is what was handed over plus what the driver still has.
 */
@Component
class Cash {

    record Entry(UUID id, String kind, BigDecimal amount, UUID job, String jobNumber, UUID handover, String handoverNumber, String why, Instant at) {}
    /** @param since when the oldest money that is still held was collected, or null */
    record Purse(UUID driver, String name, BigDecimal collected, BigDecimal handedOver, BigDecimal held, Instant since) {}

    /** Money is handed over oldest first, so the oldest that is left was collected when the running total passed what was handed over. */
    private static final String PURSES = """
            SELECT d.id, d.name, coalesce(c.collected, 0), coalesce(c.handed, 0),
                   (SELECT min(x.at) FROM (SELECT e.at, sum(e.amount) OVER (ORDER BY e.at, e.id) AS total FROM delivery.cash_entry e WHERE e.driver_id = d.id AND e.kind = 'COLLECTED') x WHERE x.total > coalesce(c.handed, 0))
              FROM delivery.driver d LEFT JOIN (SELECT driver_id, sum(amount) FILTER (WHERE kind = 'COLLECTED') AS collected, sum(amount) FILTER (WHERE kind = 'HANDED_OVER') AS handed FROM delivery.cash_entry GROUP BY driver_id) c ON c.driver_id = d.id\s""";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Numbers numbers;
    private final Company.Current companies;
    private final JobRules jobs;

    Cash(DSLContext db, ObjectProvider<Records> records, Numbers numbers, Company.Current companies, JobRules jobs) {
        this.db = db;
        this.records = records;
        this.numbers = numbers;
        this.companies = companies;
        this.jobs = jobs;
    }

    private static Purse purse(org.jooq.Record r) {
        BigDecimal in = r.get(2, BigDecimal.class), out = r.get(3, BigDecimal.class), held = in.subtract(out);
        return new Purse(r.get(0, UUID.class), r.get(1, String.class), in, out, held, held.signum() > 0 ? Clock.instant(r.get(4, OffsetDateTime.class)) : null);
    }

    /** Everybody who has or had money. */
    List<Purse> all() { return db.fetch(PURSES + "WHERE c.driver_id IS NOT NULL ORDER BY coalesce(c.collected, 0) - coalesce(c.handed, 0) DESC, d.name").map(Cash::purse); }

    Purse of(UUID driver) {
        var row = db.fetchOne(PURSES + "WHERE d.id = ?::uuid", driver);
        if (row == null) throw Problem.notFound();
        return purse(row);
    }

    List<Entry> entries(UUID driver, int most) {
        return db.resultQuery("""
                SELECT e.id, e.kind, e.amount, e.job_id, j.number, e.handover_id, h.number, e.why, e.at FROM delivery.cash_entry e LEFT JOIN delivery.job j ON j.id = e.job_id LEFT JOIN delivery.handover h ON h.id = e.handover_id
                 WHERE e.driver_id = ?::uuid ORDER BY e.at DESC, e.id DESC LIMIT ?""", driver, most)
                .fetch(r -> new Entry(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, String.class), r.get(7, String.class), Clock.instant(r.get(8, OffsetDateTime.class))));
    }

    private void lock(UUID driver) { if (db.fetchOne("SELECT 1 FROM delivery.driver WHERE id = ?::uuid FOR UPDATE", driver) == null) throw Problem.notFound(); }

    private void add(UUID driver, String kind, BigDecimal amount, UUID job, UUID handover, String why, Instant at) {
        db.execute("INSERT INTO delivery.cash_entry (company_id, driver_id, kind, amount, job_id, handover_id, why, at, user_id) VALUES (?::uuid, ?::uuid, ?, ?, ?::uuid, ?::uuid, ?, ?::timestamptz, ?::uuid)",
                Actor.current().requireCompany(), driver, kind, amount, job, handover, why, Clock.utc(at), Actor.current().userId());
    }

    /** The driver is locked already. The amount is also kept on the job, by the caller. */
    void collected(UUID driver, UUID job, BigDecimal amount, Instant at) { if (amount.signum() != 0) add(driver, "COLLECTED", amount, job, null, null, at); }

    void check(BigDecimal amount, String field) {
        var currency = companies.get().currencyCode();
        if (amount == null) throw Problem.invalidField(field, "Enter an amount.");
        if (amount.stripTrailingZeros().scale() > Company.decimals(currency)) throw Problem.invalidField(field, "Use at most " + Company.decimals(currency) + " decimals.");
        if (amount.precision() - amount.scale() > 13) throw Problem.invalidField(field, "This number is too large.");
    }

    /** @param key made by the screen, so a second click gives the same handover */
    UUID handOver(UUID driver, BigDecimal amount, String note, UUID key) {
        if (driver == null) throw Problem.invalidField("driver", "Choose a driver.");
        if (key == null) throw Problem.invalid("Send a key with the handover, so it cannot be saved twice.");
        lock(driver);
        var known = db.fetchOne("SELECT id FROM delivery.handover WHERE request_key = ?::uuid", key);
        if (known != null) return known.get(0, UUID.class);
        check(amount, "amount");
        var purse = of(driver);
        if (amount.signum() <= 0) throw Problem.invalidField("amount", "Enter more than zero.");
        if (amount.compareTo(purse.held()) > 0) throw Problem.invalidField("amount", purse.name() + " has only " + companies.get().money(purse.held()) + ". If more was collected, correct the job first.");
        if (note != null && note.length() > 500) throw Problem.invalidField("note", "Use at most 500 characters.");
        var today = companies.get().today();
        var values = new HashMap<String, Object>(Map.of("number", numbers.next("HND", today), "driverId", driver, "date", today, "state", "DONE", "heldBefore", purse.held(), "amount", amount, "stillHeld", purse.held().subtract(amount)));
        values.put("note", note);
        var id = records.getObject().make(HANDOVER, values);
        db.execute("UPDATE delivery.handover SET request_key = ?::uuid WHERE id = ?::uuid", key, id);
        add(driver, "HANDED_OVER", amount, null, id, null, Instant.now());
        return id;
    }

    /** The driver has the money again, at least on paper. */
    void undo(Rec handover) {
        lock(handover.link("driverId"));
        if (!db.fetchSingle("SELECT state FROM delivery.handover WHERE id = ?::uuid", handover.id()).get(0, String.class).equals("DONE")) throw Problem.conflict("This was cancelled already.");
        add(handover.link("driverId"), "HANDED_OVER", handover.number("amount").negate(), null, handover.id(), "Handover cancelled", Instant.now());
        records.getObject().set(HANDOVER, handover.id(), Map.of("state", "CANCELLED"), "cancelled");
    }

    /** The driver typed a wrong amount. The first line stays, and another one brings it to the right amount. */
    void correct(UUID job, BigDecimal right, String why) {
        check(right, "amount");
        if (right.signum() < 0) throw Problem.invalidField("amount", "This cannot be below zero.");
        if (why == null || why.isBlank()) throw Problem.invalidField("why", "Say what went wrong, so others understand it later.");
        if (why.length() > 500) throw Problem.invalidField("why", "Use at most 500 characters.");
        var row = db.fetchOne("SELECT driver_id FROM delivery.attempt WHERE job_id = ?::uuid AND result = 'DONE'", job);
        if (row == null) throw Problem.conflict("Only a finished job has money to correct.");
        var driver = row.get(0, UUID.class);
        lock(driver);
        var r = records.getObject().lock(JOB, job);
        var banked = db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM delivery.deposit_allocation WHERE job_id = ?::uuid", job).get(0, BigDecimal.class);
        if (right.compareTo(banked) < 0) throw Problem.conflict("This correction would reduce cash below the amount already posted to the bank.");
        var more = right.subtract(r.number("cashCollected"));
        if (more.signum() == 0) throw Problem.invalidField("amount", "This is the amount that is there already.");
        var purse = of(driver);
        if (purse.held().add(more).signum() < 0) throw Problem.conflict(purse.name() + " has handed over " + companies.get().money(purse.handedOver()) + " already, so there would be less than nothing left. Cancel the handover first.");
        add(driver, "COLLECTED", more, job, null, why.strip(), Instant.now());
        records.getObject().set(JOB, job, Map.of("cashCollected", right), "cash corrected");
        jobs.event(job, null, "CASH", "The cash was corrected to " + companies.get().money(right) + ": " + why.strip(), Instant.now());
    }
}
