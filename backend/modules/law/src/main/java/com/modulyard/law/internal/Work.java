package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;
import static com.modulyard.law.internal.Access.*;
import static com.modulyard.law.internal.LawTypes.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Component;

@Component
class Work {
    record Entry(UUID key, LocalDate date, String name, Integer minutes, BigDecimal amount, UUID receiptId) {}
    record Timer(UUID matterId, OffsetDateTime startedAt) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Access access;
    private final History history;
    Work(DSLContext db, Company.Current companies, Settings settings, Access access, History history) {
        this.db = db; this.companies = companies; this.settings = settings; this.access = access; this.history = history;
    }

    Timer start(UUID matter) {
        var m = access.matter(matter, TIME, true);
        active(m);
        var who = person();
        db.execute("INSERT INTO law.timer VALUES (platform.current_company(), ?::uuid, ?::uuid, clock_timestamp()) ON CONFLICT DO NOTHING", who, matter);
        var timer = timer(matter);
        if (timer == null) throw Problem.conflict("Stop your other timer first.");
        return timer;
    }

    Timer timer(UUID matter) {
        var row = db.fetchOne("SELECT started_at FROM law.timer WHERE person_id = ?::uuid AND matter_id = ?::uuid", person(), matter);
        return row == null ? null : new Timer(matter, row.get(0, OffsetDateTime.class));
    }

    UUID stop(UUID matter, Entry form) {
        var m = access.matter(matter, TIME, true);
        var key = key(form.key());
        if (known(matter, key, "TIME")) return key;
        var row = db.fetchOne("SELECT started_at, clock_timestamp() FROM law.timer WHERE person_id = ?::uuid AND matter_id = ?::uuid FOR UPDATE", person(), matter);
        if (row == null) throw Problem.conflict("There is no running timer on this matter.");
        var start = row.get(0, OffsetDateTime.class);
        int minutes = Math.toIntExact(Math.max(1, (Duration.between(start, row.get(1, OffsetDateTime.class)).toSeconds() + 59) / 60));
        save(m, key, "TIME", start.atZoneSameInstant(companies.get().timeZone()).toLocalDate(), form.name(), minutes, null, null);
        db.execute("DELETE FROM law.timer WHERE person_id = ?::uuid AND matter_id = ?::uuid", person(), matter);
        return key;
    }

    void discard(UUID matter) {
        access.matter(matter, TIME, true);
        db.execute("DELETE FROM law.timer WHERE person_id = ?::uuid AND matter_id = ?::uuid", person(), matter);
    }

    UUID add(UUID matter, String kind, Entry form) {
        if (!"TIME".equals(kind) && !"EXPENSE".equals(kind)) throw Problem.notFound();
        var m = access.matter(matter, TIME, true);
        var key = key(form.key());
        if (known(matter, key, kind)) return key;
        active(m);
        save(m, key, kind, form.date(), form.name(), form.minutes(), form.amount(), form.receiptId());
        return key;
    }

    static UUID key(UUID key) {
        if (key == null) throw Problem.invalidField("key", "Reload and try again.");
        return key;
    }

    private boolean known(UUID matter, UUID key, String kind) {
        return db.fetchOne("SELECT 1 FROM law.work WHERE matter_id = ?::uuid AND id = ?::uuid AND person_id = ?::uuid AND kind = ? LIMIT 1", matter, key, person(), kind) != null;
    }

    private void save(Record matter, UUID key, String kind, LocalDate day, String description, Integer minutes, BigDecimal expense, UUID receipt) {
        var today = companies.get().today();
        if (day == null || day.isAfter(today) || day.getYear() < 1900) throw Problem.invalidField("date", "Choose today or an earlier date.");
        var name = text("name", description, 500, true);
        boolean time = kind.equals("TIME");
        var id = matter.get("id", UUID.class);
        if (time && (minutes == null || minutes <= 0 || minutes > 1440)) throw Problem.invalidField("minutes", "Enter from 1 to 1,440 minutes. Split longer work into entries.");
        if (!time && (receipt == null || db.fetchOne("SELECT 1 FROM law.document WHERE matter_id = ?::uuid AND id = ?::uuid AND kind = 'RECEIPT' LIMIT 1", id, receipt) == null))
            throw Problem.invalidField("receiptId", "Attach a receipt from this matter.");
        int step = settings.get().step();
        int actual = time ? minutes : 0;
        int rounded = (actual + step - 1) / step * step;
        var rate = time ? settings.rate(matter, person()) : BigDecimal.ZERO;
        var amount = time ? settings.round(rate.multiply(BigDecimal.valueOf(rounded)).divide(BigDecimal.valueOf(60), 8, RoundingMode.HALF_UP)) : settings.money("amount", expense, false);
        if (db.execute("""
                INSERT INTO law.work (id, company_id, matter_id, person_id, date, name, minutes, charged_minutes, hourly, amount, kind, receipt_id)
                VALUES (?::uuid, platform.current_company(), ?::uuid, ?::uuid, ?::date, ?, ?, ?, ?, ?, ?, ?::uuid) ON CONFLICT DO NOTHING
                """, key, id, person(), day, name, actual, rounded, rate, amount, kind, time ? null : receipt) == 0)
            throw Problem.conflict("This entry key has already been used.");
        history.add(MATTER, id, time ? "time recorded" : "expense recorded");
    }

    List<Map<String, Object>> list(UUID matter) {
        return db.fetch("""
                SELECT w.id, w.kind, w.date, w.name, u.name AS person, w.minutes, w.charged_minutes AS "chargedMinutes", w.hourly::text AS hourly, w.amount::text AS amount,
                       w.receipt_id AS "receiptId", w.bill_id AS "billId"
                FROM law.work w JOIN platform.app_user u ON u.id = w.person_id WHERE w.matter_id = ?::uuid ORDER BY w.date DESC, w.id LIMIT 500
                """, matter).map(Rows::plain);
    }
}
