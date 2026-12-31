package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What meters show. Reading one may be what makes work due. */
@Component
class Meters {

    static final String READ = "assets.reading.create";

    /** @param reset RESTARTED when the meter was replaced or put to zero, MISTAKE when the last reading was wrong, or null */
    record Read(LocalDate date, BigDecimal value, String reset, String reason) {}
    record Line(UUID id, LocalDate date, BigDecimal value, BigDecimal total, String reset, String reason, String person) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final History history;
    private final Holding holding;
    private final Plans plans;

    Meters(DSLContext db, Company.Current companies, History history, Holding holding, Plans plans) {
        this.db = db;
        this.companies = companies;
        this.history = history;
        this.holding = holding;
        this.plans = plans;
    }

    void check(Draft d) {
        if (d.isNew()) holding.ours(d);
        else if (!d.before().link("assetId").equals(d.get("assetId"))) d.problem("assetId", "Add a new meter for another asset instead.");
    }

    void archive(Rec r) {
        if (db.fetchOne("SELECT 1 FROM assets.plan WHERE meter_id = ?::uuid AND archived_at IS NULL UNION ALL SELECT 1 FROM assets.asset WHERE meter_id = ?::uuid AND state <> 'DISPOSED' LIMIT 1", r.id(), r.id()) != null)
            throw Problem.conflict("A maintenance plan or the depreciation of the asset uses this meter.");
    }

    /** Gives the numbers of the work orders this made due. */
    List<String> read(UUID meter, Read r) {
        var m = db.fetchOne("SELECT m.reading, m.total, m.read_on, m.unit, a.state FROM assets.meter m JOIN assets.asset a ON a.id = m.asset_id WHERE m.id = ?::uuid AND m.archived_at IS NULL FOR UPDATE OF m", meter);
        if (m == null) throw Problem.notFound();
        if (m.get(4, String.class).equals("DISPOSED")) throw Problem.conflict("This asset was sold or disposed.");
        var today = companies.get().today();
        var date = r.date() == null ? today : r.date();
        if (r.value() == null || r.value().signum() < 0) throw Problem.invalidField("value", "Enter what the meter shows.");
        if (r.value().precision() - r.value().scale() > 15 || r.value().stripTrailingZeros().scale() > 6) throw Problem.invalidField("value", "This number is too long.");
        if (date.isAfter(today)) throw Problem.invalidField("date", "Choose today or earlier.");
        BigDecimal last = m.get(0, BigDecimal.class), total = m.get(1, BigDecimal.class);
        var before = m.get(2, LocalDate.class);
        if (before != null && date.isBefore(before)) throw Problem.invalidField("date", "There is a later reading already, of " + companies.get().date(before) + ".");
        if (r.reset() != null && !List.of("RESTARTED", "MISTAKE").contains(r.reset())) throw Problem.invalidField("reset", "Choose one from the list.");
        if (r.reset() != null && before == null) throw Problem.invalidField("reset", "There is nothing to reset yet.");
        if (r.reset() != null && (r.reason() == null || r.reason().isBlank())) throw Problem.invalidField("reason", "Say why, so others understand the jump.");
        if (r.reset() == null && before != null && r.value().compareTo(last) < 0)
            throw Problem.invalidField("value", "The last reading was " + companies.get().number(last) + " " + m.get(3) + ". A meter cannot go back. Was it replaced, or was that reading wrong? Then record a reset.");
        // After a restart the use goes on from the total. After a mistake the difference is taken back.
        var next = before == null ? r.value() : "RESTARTED".equals(r.reset()) ? total : total.add(r.value()).subtract(last).max(BigDecimal.ZERO);
        db.execute("INSERT INTO assets.meter_reading (company_id, meter_id, read_on, value, total, reset, reason, created_by, created_at) VALUES (?::uuid, ?::uuid, ?::date, ?, ?, ?, ?, ?::uuid, clock_timestamp())",
                Actor.current().requireCompany(), meter, date, r.value(), next, r.reset(), r.reset() == null ? null : r.reason().strip(), Actor.current().userId());
        db.execute("UPDATE assets.meter SET version = version + 1, updated_at = now() WHERE id = ?::uuid", meter);
        history.add(METER, meter, (r.reset() == null ? "read: " : r.reset().equals("MISTAKE") ? "corrected to " : "started again at ") + companies.get().number(r.value()) + " " + m.get(3));
        return plans.makeDue(today, meter);
    }

    List<Line> readings(UUID meter) {
        return db.resultQuery("SELECT r.id, r.read_on, r.value, r.total, r.reset, r.reason, u.name FROM assets.meter_reading r LEFT JOIN platform.app_user u ON u.id = r.created_by WHERE r.meter_id = ?::uuid ORDER BY r.read_on DESC, r.created_at DESC, r.id DESC LIMIT 100", meter)
                .fetch(r -> new Line(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class)));
    }
}
