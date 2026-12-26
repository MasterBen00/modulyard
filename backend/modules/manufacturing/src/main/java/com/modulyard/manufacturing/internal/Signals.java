package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.CENTRE;
import static com.modulyard.manufacturing.Manufacturing.STOP;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Machines tell with an API key whether they run and what their counter shows. A stop is written down by itself. Pieces are only counted: a
 * person still reports them, as a machine does not know which ones are good.
 */
@RestController
@RequestMapping("/api/m/manufacturing/machines")
class Signals {

    private static final int MOST = 500, KEEP_DAYS = 400;
    private static final List<String> WHY = List.of("BROKEN", "SETUP", "MATERIAL", "PEOPLE", "POWER", "CARE", "OTHER");

    /**
     * @param state   RUNNING or STOPPED, or empty when only the counter is sent
     * @param counter all pieces since the counter began. When it is lower than before, it began again at 0
     * @param why     one of the reasons of a machine stop, or any words of the machine, such as an error code
     * @param at      when it happened, or empty for now
     */
    record Signal(String state, BigDecimal counter, String why, OffsetDateTime at) {}
    record Batch(List<Signal> signals) {}
    record Taken(int used, int late) {}
    record View(UUID id, String name, Boolean running, OffsetDateTime lastAt, OffsetDateTime stoppedAt, UUID stop, String why, BigDecimal madeToday) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;

    Signals(DSLContext db, Records records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    /** Several at once, for a machine or gateway that kept them while there was no connection. */
    @PostMapping("/{centre}/signals")
    @Transactional
    public Taken send(@PathVariable UUID centre, @RequestBody Batch batch) {
        Actor.current().require(STOP + ".create");
        records.get(CENTRE, centre);
        if (batch.signals() == null || batch.signals().isEmpty() || batch.signals().size() > MOST) throw Problem.invalid("Send 1 to " + MOST + " signals.");
        db.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "machine " + centre);
        var now = OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS);
        var all = batch.signals().stream().map(s -> check(s, now)).sorted(Comparator.comparing(Signal::at)).toList();
        var last = db.fetchOne("SELECT at FROM manufacturing.machine_signal WHERE centre_id = ?::uuid ORDER BY at DESC LIMIT 1", centre);
        var at = last == null ? null : last.get(0, OffsetDateTime.class);
        var before = db.fetchOne("SELECT counter FROM manufacturing.machine_signal WHERE centre_id = ?::uuid AND counter IS NOT NULL ORDER BY at DESC LIMIT 1", centre);
        var counter = before == null ? null : before.get(0, BigDecimal.class);
        // With two steps at once nobody can tell whose pieces they are.
        var doing = db.fetch("SELECT id FROM manufacturing.work_order WHERE centre_id = ?::uuid AND state = 'DOING' LIMIT 2", centre).getValues(0, UUID.class);
        var work = doing.size() == 1 ? doing.getFirst() : null;
        int used = 0;
        for (var s : all) {
            // Sent again, or older than what we know.
            if (at != null && !s.at().isAfter(at)) continue;
            // The first value only says where the counter stands.
            var made = s.counter() == null || counter == null ? BigDecimal.ZERO : s.counter().compareTo(counter) < 0 ? s.counter() : s.counter().subtract(counter);
            var running = s.state() == null ? null : s.state().equals("RUNNING");
            db.execute("INSERT INTO manufacturing.machine_signal (company_id, centre_id, at, running, counter, made, work_order_id) VALUES (?::uuid, ?::uuid, ?::timestamptz, ?::boolean, ?::numeric, ?::numeric, ?::uuid)",
                    Actor.current().requireCompany(), centre, s.at(), running, s.counter(), made, made.signum() == 0 ? null : work);
            if (running != null) stop(centre, running, s);
            if (s.counter() != null) counter = s.counter();
            at = s.at();
            used++;
        }
        return new Taken(used, all.size() - used);
    }

    private static Signal check(Signal s, OffsetDateTime now) {
        if (s == null) throw Problem.invalid("A signal is empty.");
        var state = s.state() == null || s.state().isBlank() ? null : s.state().strip().toUpperCase(Locale.ROOT);
        if (state != null && !state.equals("RUNNING") && !state.equals("STOPPED")) throw Problem.invalidField("state", "Use RUNNING or STOPPED.");
        if (state == null && s.counter() == null) throw Problem.invalidField("state", "Send a state or a counter.");
        if (s.counter() != null && (s.counter().signum() < 0 || s.counter().precision() - s.counter().scale() > 15 || s.counter().scale() > 6)) throw Problem.invalidField("counter", "This is not a counter.");
        if (s.at() != null && s.at().isAfter(now.plusMinutes(5))) throw Problem.invalidField("at", "This time has not come yet. Check the clock of the machine.");
        if (s.at() != null && s.at().isBefore(now.minusDays(KEEP_DAYS))) throw Problem.invalidField("at", "This is too long ago.");
        // As exact as the database keeps it. Otherwise a signal that is sent again looks newer than the one that was kept.
        return new Signal(state, s.counter(), s.why() == null || s.why().isBlank() ? null : s.why().strip(), s.at() == null || s.at().isAfter(now) ? now : s.at().truncatedTo(ChronoUnit.MICROS));
    }

    private void stop(UUID centre, boolean running, Signal s) {
        var open = db.fetchOne("SELECT id, started_at FROM manufacturing.stop WHERE centre_id = ?::uuid AND ended_at IS NULL AND archived_at IS NULL LIMIT 1", centre);
        if (running) {
            if (open == null) return;
            var from = open.get(1, OffsetDateTime.class);
            Actor.withModuleRights(() -> { records.set(STOP, open.get(0, UUID.class), Map.of("endedAt", s.at().isBefore(from) ? from : s.at()), "the machine runs again"); return null; });
            return;
        }
        if (open != null) return;
        // Somebody may have written down a stop by hand that ended after this one began.
        var ended = db.fetchOne("SELECT max(ended_at) FROM manufacturing.stop WHERE centre_id = ?::uuid AND archived_at IS NULL", centre).get(0, OffsetDateTime.class);
        var values = new HashMap<String, Object>(Map.of("centreId", centre, "startedAt", ended != null && ended.isAfter(s.at()) ? ended : s.at()));
        var known = s.why() != null && WHY.contains(s.why().toUpperCase(Locale.ROOT));
        values.put("why", known ? s.why().toUpperCase(Locale.ROOT) : "OTHER");
        values.put("note", known ? null : s.why() == null ? "Told by the machine. Choose why it stopped." : "The machine says: " + s.why().substring(0, Math.min(500, s.why().length())));
        records.create(STOP, values);
    }

    /** Every work centre that ever sent something. */
    @GetMapping
    @Transactional(readOnly = true)
    public List<View> all() {
        Actor.current().require(STOP + ".view");
        return db.fetch("""
                SELECT c.id, c.name, (SELECT g.running FROM manufacturing.machine_signal g WHERE g.centre_id = c.id AND g.running IS NOT NULL ORDER BY g.at DESC LIMIT 1), l.at, s.started_at, s.id, coalesce(CASE WHEN s.why = 'OTHER' THEN s.note END, s.why),
                       (SELECT coalesce(sum(g.made), 0) FROM manufacturing.machine_signal g WHERE g.centre_id = c.id AND g.at >= ?::date::timestamp AT TIME ZONE ?)
                  FROM manufacturing.work_centre c CROSS JOIN LATERAL (SELECT g.at FROM manufacturing.machine_signal g WHERE g.centre_id = c.id ORDER BY g.at DESC LIMIT 1) l
                  LEFT JOIN LATERAL (SELECT * FROM manufacturing.stop s WHERE s.centre_id = c.id AND s.ended_at IS NULL AND s.archived_at IS NULL LIMIT 1) s ON true
                 WHERE c.archived_at IS NULL ORDER BY c.name""", companies.get().today(), companies.get().timeZone().getId()).map(r -> new View(r.get(0, UUID.class), r.get(1, String.class), r.get(5) != null ? Boolean.FALSE : r.get(2, Boolean.class), r.get(3, OffsetDateTime.class),
                r.get(4, OffsetDateTime.class), r.get(5, UUID.class), r.get(6, String.class), r.get(7, BigDecimal.class)));
    }

    @Configuration
    static class Cleaning {
        /** The stops stay. Only the single signals go, but never the last counter of a machine. */
        @Bean
        Daily machineSignalCleaning(DSLContext db) {
            return today -> db.execute("DELETE FROM manufacturing.machine_signal g WHERE g.at < ?::date - ?::integer AND EXISTS (SELECT 1 FROM manufacturing.machine_signal n WHERE n.centre_id = g.centre_id AND n.at > g.at AND n.counter IS NOT NULL)", today, KEEP_DAYS);
        }
    }
}
