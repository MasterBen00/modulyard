package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.ASSET;
import static com.modulyard.assets.Assets.REQUEST;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Values that go up and down, such as a temperature, and a warning when one leaves its normal range. A sensor sends them with an API key. */
@Configuration
class Conditions implements Daily {

    static final String CONDITION = "assets.condition";
    /** Values closer together than this are looked at, but only one of them is kept. */
    private static final Duration CLOSE = Duration.ofSeconds(55);
    private static final int KEPT_DAYS = 400;

    private final DSLContext db;
    private final Company.Current companies;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Holding> holding;

    Conditions(DSLContext db, Company.Current companies, ObjectProvider<Records> records, ObjectProvider<Holding> holding) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.holding = holding;
    }

    @Bean
    RecordType assetsCondition() {
        return RecordType.forSetUp(CONDITION, "Condition", "Conditions", "assets.condition", "name", Field.text("name", "What is measured, such as Temperature").asRequired().searchable(), Field.link("assetId", "Asset", ASSET).asRequired(),
                Field.text("unit", "Unit, such as °C or bar").asRequired(), Field.of("low", "Normal from", Kind.DECIMAL), Field.of("high", "Normal up to", Kind.DECIMAL),
                Field.of("inARow", "Warn after so many values in a row outside", Kind.WHOLE_NUMBER).asRequired().startingWith("1").hiddenInList(), Field.of("silentHours", "Warn when nothing came for so many hours", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.of("breakdown", "Report a breakdown when it leaves the normal range", Kind.YES_NO).startingWith("true").hiddenInList(),
                Field.choice("state", "State", "NONE", "No value yet", "NORMAL", "Normal", "LOW", "Too low", "HIGH", "Too high").asReadOnly(), Field.of("lastValue", "Last value", Kind.DECIMAL).asReadOnly(), Field.of("lastAt", "Measured at", Kind.MOMENT).asReadOnly(),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(this::check);
    }

    private void check(Draft d) {
        if (d.isNew()) holding.getObject().ours(d);
        else if (!d.before().link("assetId").equals(d.get("assetId"))) d.problem("assetId", "Add a new condition for another asset instead.");
        BigDecimal low = d.number("low"), high = d.number("high");
        if (low == null && high == null) d.problem("low", "Enter at least one end of the normal range.");
        if (low != null && high != null && low.compareTo(high) >= 0) d.problem("high", "Enter more than the lower end.");
        if (d.get("inARow") instanceof Number n && (n.intValue() < 1 || n.intValue() > 20)) d.problem("inARow", "Enter 1 to 20.");
        if (d.get("silentHours") instanceof Number n && (n.intValue() < 1 || n.intValue() > 8760)) d.problem("silentHours", "Enter 1 to 8,760.");
        if (d.isNew()) d.set("state", "NONE");
    }

    /** @param at now when it is empty */
    record Value(BigDecimal value, OffsetDateTime at) {}
    /** @param breakdown the breakdown this value reported, or null */
    record Result(String state, UUID breakdown) {}
    record Point(OffsetDateTime at, BigDecimal value, BigDecimal lowest, BigDecimal highest) {}

    private Result take(UUID id, Value v) {
        var c = db.fetchOne("SELECT c.low, c.high, c.in_a_row, c.state, c.outside, c.last_at, c.breakdown, c.name, c.unit, c.asset_id, a.state FROM assets.condition c JOIN assets.asset a ON a.id = c.asset_id WHERE c.id = ?::uuid AND c.archived_at IS NULL FOR UPDATE OF c", id);
        if (c == null) throw Problem.notFound();
        if (c.get(10, String.class).equals("DISPOSED")) throw Problem.conflict("This asset was sold or disposed.");
        if (v.value() == null) throw Problem.invalidField("value", "Enter what was measured.");
        if (v.value().precision() - v.value().scale() > 15 || v.value().stripTrailingZeros().scale() > 6) throw Problem.invalidField("value", "This number is too long.");
        var now = OffsetDateTime.now();
        var at = v.at() == null ? now : v.at();
        if (at.isAfter(now.plusMinutes(5))) throw Problem.invalidField("at", "This is in the future. Check the clock of the sensor.");
        if (at.isBefore(now.minusDays(30))) throw Problem.invalidField("at", "This is more than 30 days ago.");
        var last = c.get(5, OffsetDateTime.class);
        var company = Actor.current().requireCompany();
        var state = c.get(3, String.class);
        // A sensor that was offline sends its old values later. They belong in the picture, but say nothing about now.
        boolean newest = last == null || at.isAfter(last);
        BigDecimal low = c.get(0, BigDecimal.class), high = c.get(1, BigDecimal.class);
        var side = low != null && v.value().compareTo(low) < 0 ? "LOW" : high != null && v.value().compareTo(high) > 0 ? "HIGH" : "NORMAL";
        int outside = side.equals("NORMAL") ? 0 : c.get(4, Integer.class) + 1;
        var next = !newest ? state : side.equals("NORMAL") || outside >= c.get(2, Integer.class) ? side : state;
        boolean kept = !next.equals(state) || db.fetchOne("SELECT 1 FROM assets.condition_value WHERE condition_id = ?::uuid AND at > ?::timestamptz AND at < ?::timestamptz LIMIT 1", id, at.minus(CLOSE), at.plus(CLOSE)) == null;
        if (kept) db.execute("INSERT INTO assets.condition_value (company_id, condition_id, at, value) VALUES (?::uuid, ?::uuid, ?::timestamptz, ?) ON CONFLICT DO NOTHING", company, id, at, v.value());
        if (!newest) return new Result(state, null);
        db.execute("UPDATE assets.condition SET last_value = ?, last_at = ?::timestamptz, outside = ?, since = CASE WHEN state = ? THEN since ELSE ?::timestamptz END, state = ? WHERE id = ?::uuid", v.value(), at, Math.min(outside, 1000), next, at, next, id);
        // Going straight from too low to too high is one trouble, not two.
        if (next.equals(state) || next.equals("NORMAL") || List.of("LOW", "HIGH").contains(state) || !c.get(6, Boolean.class)) return new Result(next, null);
        var values = new HashMap<String, Object>();
        var number = companies.get();
        values.put("title", c.get(7) + (next.equals("LOW") ? " too low: " : " too high: ") + number.number(v.value()) + " " + c.get(8));
        values.put("assetId", c.get(9, UUID.class));
        values.put("priority", "HIGH");
        values.put("detail", "Normal is " + (low == null ? "up to " + number.number(high) : high == null ? "from " + number.number(low) : number.number(low) + " to " + number.number(high)) + " " + c.get(8) + ".");
        return new Result(next, records.getObject().make(REQUEST, values));
    }

    @Override
    public void run(LocalDate today) {
        db.execute("DELETE FROM assets.condition_value WHERE at < now() - make_interval(days => ?)", KEPT_DAYS);
    }

    @RestController
    @RequestMapping("/api")
    static class Web {

        private final Conditions conditions;
        private final Records records;
        private final DSLContext db;

        Web(Conditions conditions, Records records, DSLContext db) {
            this.conditions = conditions;
            this.records = records;
            this.db = db;
        }

        record Row(UUID id, String name, String unit, String state, BigDecimal lastValue, OffsetDateTime lastAt, boolean silent) {}

        @GetMapping("/assets/{asset}/conditions")
        @Transactional(readOnly = true)
        public List<Row> of(@PathVariable UUID asset) {
            Actor.current().require(CONDITION + ".view");
            return db.resultQuery("SELECT id, name, unit, state, last_value, last_at, coalesce(silent_hours IS NOT NULL AND coalesce(last_at, created_at) < now() - make_interval(hours => silent_hours), false) FROM assets.condition WHERE asset_id = ?::uuid AND archived_at IS NULL ORDER BY name, id", records.get(ASSET, asset).id())
                    .fetch(r -> new Row(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, OffsetDateTime.class), r.get(6, Boolean.class)));
        }

        /** For a person and for a sensor. */
        @PostMapping("/m/assets/conditions/{id}/values")
        @Transactional
        public Result add(@PathVariable UUID id, @RequestBody Value body) {
            Actor.current().require(Meters.READ);
            return conditions.take(records.get(CONDITION, id).id(), body);
        }

        /** At most about 200 points, each with its average, lowest and highest value. */
        @GetMapping("/m/assets/conditions/{id}/values")
        @Transactional(readOnly = true)
        public List<Point> values(@PathVariable UUID id, @RequestParam(defaultValue = "7") int days) {
            records.get(CONDITION, id);
            if (days < 1 || days > KEPT_DAYS) throw Problem.invalid("Choose 1 to " + KEPT_DAYS + " days.");
            return new ArrayList<>(db.resultQuery("SELECT date_bin(make_interval(secs => ?), at, now()) AS t, avg(value), min(value), max(value), max(at) FROM assets.condition_value WHERE condition_id = ?::uuid AND at > now() - make_interval(days => ?) GROUP BY t ORDER BY t", days * 86400.0 / 200, id, days)
                    .fetch(r -> new Point(r.get(4, OffsetDateTime.class), r.get(1, BigDecimal.class).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros(), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class))));
        }
    }
}
