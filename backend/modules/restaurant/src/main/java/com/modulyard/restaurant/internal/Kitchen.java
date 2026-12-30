package com.modulyard.restaurant.internal;

import static com.modulyard.restaurant.Restaurant.*;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The work behind the pass: what to prepare, what was thrown away, whether the food is safe, and how tips are shared. */
@Component
class Kitchen {

    record Task(UUID id, String name, String station, String unit, BigDecimal need, BigDecimal have, BigDecimal make, BigDecimal made, LocalDate useBy, Integer minutes, String how, String person, OffsetDateTime at) {}
    /** @param left how often it still has to be checked today; @param last what was read last */
    record Point(UUID id, String name, String kind, BigDecimal low, BigDecimal high, int left, String last, boolean lastFine, String whatToDo) {}
    record Off(String name, String station, BigDecimal made, String unit, LocalDate useBy) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ItemLookup items;
    private final Company.Current companies;

    Kitchen(DSLContext db, ObjectProvider<Records> records, ItemLookup items, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.items = items;
        this.companies = companies;
    }

    // ---- preparing

    /** Writes the list of a day the first time somebody looks at it, and keeps the amounts of open tasks up to date with the reservations. */
    List<Task> tasks(LocalDate day, boolean write) {
        if (write) {
            int guests = db.fetchSingle("SELECT coalesce(sum(people), 0) FROM restaurant.reservation WHERE date = ?::date AND state IN ('BOOKED', 'CONFIRMED', 'SEATED', 'DONE') AND archived_at IS NULL", day).get(0, Integer.class);
            var column = day.getDayOfWeek().name().toLowerCase(java.util.Locale.ROOT);
            db.execute("INSERT INTO restaurant.prep_task (company_id, prep_item_id, date, need) SELECT company_id, id, ?::date, " + column + " + coalesce(each_guest, 0) * ? FROM restaurant.prep_item WHERE archived_at IS NULL AND " + column + " + coalesce(each_guest, 0) * ? > 0 "
                    + "ON CONFLICT (company_id, prep_item_id, date) DO UPDATE SET need = excluded.need WHERE prep_task.done_at IS NULL AND prep_task.need <> excluded.need", day, guests, guests);
        }
        return db.resultQuery("""
                SELECT t.id, p.name, p.station, p.unit, t.need, t.have, t.made, t.use_by, p.minutes, p.how, u.name, t.done_at FROM restaurant.prep_task t JOIN restaurant.prep_item p ON p.id = t.prep_item_id LEFT JOIN platform.app_user u ON u.id = t.done_by
                 WHERE t.date = ?::date ORDER BY p.station NULLS FIRST, p.name, t.id""", day)
                .fetch(r -> new Task(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(4, BigDecimal.class).subtract(r.get(5, BigDecimal.class)).max(BigDecimal.ZERO),
                        r.get(6, BigDecimal.class), r.get(7, LocalDate.class), r.get(8, Integer.class), r.get(9, String.class), r.get(10, String.class), r.get(11, OffsetDateTime.class)));
    }

    /** @param have what was still there; @param made null while it is not done */
    void prepared(UUID task, BigDecimal have, BigDecimal made) {
        if (have != null && have.signum() < 0) throw Problem.invalidField("have", "This cannot be below zero.");
        if (made != null && made.signum() < 0) throw Problem.invalidField("made", "This cannot be below zero.");
        int n = db.execute("""
                UPDATE restaurant.prep_task t SET have = coalesce(?::numeric, t.have), made = ?::numeric, use_by = CASE WHEN ?::numeric > 0 THEN ?::date + p.keeps_days END, done_by = CASE WHEN ?::numeric IS NULL THEN NULL ELSE ?::uuid END, done_at = CASE WHEN ?::numeric IS NULL THEN NULL ELSE now() END
                  FROM restaurant.prep_item p WHERE p.id = t.prep_item_id AND t.id = ?::uuid""", have, made, made, companies.get().today(), made, Actor.current().userId(), made, task);
        if (n == 0) throw Problem.notFound();
    }

    /** Things made before that have to be used today, or are over already. */
    List<Off> useNow(LocalDate day) {
        return db.resultQuery("SELECT p.name, p.station, t.made, p.unit, t.use_by FROM restaurant.prep_task t JOIN restaurant.prep_item p ON p.id = t.prep_item_id WHERE t.use_by BETWEEN ?::date - 1 AND ?::date AND t.made > 0 AND t.date < ?::date ORDER BY t.use_by, p.name", day, day, day)
                .fetch(r -> new Off(r.get(0, String.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, String.class), r.get(4, LocalDate.class)));
    }

    static void checkPrep(Draft d) {
        d.setIfEmpty("keepsDays", 1);
        for (var f : List.of("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")) {
            d.setIfEmpty(f, BigDecimal.ZERO);
            if (d.number(f).signum() < 0) d.problem(f, "This cannot be below zero.");
        }
        if (d.get("keepsDays") instanceof Integer n && (n < 0 || n > 365)) d.problem("keepsDays", "Use 0 to 365.");
        if (d.get("minutes") instanceof Integer n && (n < 1 || n > 1440)) d.problem("minutes", "Use 1 to 1,440.");
        if (d.number("eachGuest") != null && d.number("eachGuest").signum() <= 0) d.problem("eachGuest", "Enter an amount above zero.");
    }

    // ---- thrown away

    void checkWaste(Draft d) {
        d.setIfEmpty("date", companies.get().today());
        if (d.link("itemId") == null && d.text("what") == null) d.problem("what", "Choose an item, or write down what it was.");
        if (d.number("quantity") != null && d.number("quantity").signum() <= 0) d.problem("quantity", "Enter an amount above zero.");
        if (d.get("date") != null && d.date("date").isAfter(companies.get().today())) d.problem("date", "This day is still to come.");
        if (d.number("cost") != null && d.number("cost").signum() < 0) d.problem("cost", "This cannot be below zero.");
        if (d.link("itemId") != null && d.number("quantity") != null) {
            var item = items.get(d.link("itemId"));
            d.set("name", item.name());
            if (d.get("cost") == null) d.set("cost", dishCost(item).map(c -> c.multiply(d.number("quantity")).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP)).orElse(null));
        } else if (d.text("what") != null) d.set("name", d.text("what"));
    }

    /** The cost of the item, or of what its recipe takes. */
    java.util.Optional<BigDecimal> dishCost(ItemLookup.Info item) {
        if (item.cost() != null && item.cost().signum() > 0) return java.util.Optional.of(item.cost());
        return java.util.Optional.ofNullable(db.fetchSingle("""
                SELECT sum(p.quantity * coalesce((SELECT k.quantity FROM catalogue.item_pack k WHERE k.parent_id = i.id AND k.unit_id = p.unit_id), 1) * (1 + coalesce(p.waste, 0) / 100) * i.cost / r.makes)
                  FROM pos.recipe r JOIN pos.recipe_part p ON p.parent_id = r.id JOIN catalogue.item i ON i.id = p.item_id WHERE r.item_id = ?::uuid AND r.archived_at IS NULL""", item.id()).get(0, BigDecimal.class));
    }

    // ---- food safety

    static void checkPoint(Draft d) {
        d.setIfEmpty("kind", "TEMPERATURE");
        d.setIfEmpty("times", 1);
        d.setIfEmpty("everyDays", 1);
        if ("TEMPERATURE".equals(d.text("kind")) && d.number("low") == null && d.number("high") == null) d.problem("high", "Enter the lowest or the highest temperature that is fine.");
        if (d.number("low") != null && d.number("high") != null && d.number("low").compareTo(d.number("high")) > 0) d.problem("high", "This is below the lowest one.");
        if (d.get("times") instanceof Integer n && (n < 0 || n > 24)) d.problem("times", "Use 0 to 24.");
        if (d.get("everyDays") instanceof Integer n && (n < 1 || n > 366)) d.problem("everyDays", "Use 1 to 366.");
    }

    void checkCheck(Draft d) {
        d.setIfEmpty("date", companies.get().today());
        if (d.link("pointId") == null) return;
        var p = db.fetchSingle("SELECT name, kind, low, high, what_to_do FROM restaurant.safety_point WHERE id = ?::uuid", d.link("pointId"));
        d.set("name", p.get(0, String.class));
        if (p.get(1).equals("TEMPERATURE")) {
            var t = d.number("reading");
            if (t == null) { d.problem("reading", "Enter the temperature."); return; }
            var low = p.get(2, BigDecimal.class);
            var high = p.get(3, BigDecimal.class);
            d.set("fine", (low == null || t.compareTo(low) >= 0) && (high == null || t.compareTo(high) <= 0));
        }
        if (!d.yes("fine") && d.text("action") == null) d.problem("action", "This is not fine. Write down what you did about it." + (p.get(4) == null ? "" : " " + p.get(4)));
    }

    List<Point> points(LocalDate day) {
        return db.resultQuery("""
                SELECT p.id, p.name, p.kind, p.low, p.high, p.what_to_do, p.times, p.every_days, (SELECT count(*) FROM restaurant.safety_check c WHERE c.point_id = p.id AND c.archived_at IS NULL AND c.date = ?::date),
                       (SELECT max(c.date) FROM restaurant.safety_check c WHERE c.point_id = p.id AND c.archived_at IS NULL AND c.date < ?::date), l.reading, l.fine
                  FROM restaurant.safety_point p LEFT JOIN LATERAL (SELECT c.reading, c.fine FROM restaurant.safety_check c WHERE c.point_id = p.id AND c.archived_at IS NULL ORDER BY c.date DESC, c.id DESC LIMIT 1) l ON true WHERE p.archived_at IS NULL ORDER BY p.name, p.id""", day, day)
                .fetch(r -> {
                    var before = r.get(9, LocalDate.class);
                    boolean due = before == null || !before.plusDays(r.get(7, Integer.class)).isAfter(day);
                    var read = r.get(10, BigDecimal.class);
                    var fine = r.get(11, Boolean.class);
                    return new Point(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), due ? Math.max(0, r.get(6, Integer.class) - r.get(8, Integer.class)) : 0,
                            fine == null ? null : read != null ? read.stripTrailingZeros().toPlainString() + " °C" : fine ? "Fine" : "Not fine", !Boolean.FALSE.equals(fine), r.get(5, String.class));
                });
    }

    // ---- tips

    void checkTips(Draft d) {
        if (d.isNew()) d.set("state", "DRAFT");
        if (d.get("startsOn") == null || d.get("endsOn") == null) return;
        if (d.date("endsOn").isBefore(d.date("startsOn"))) { d.problem("endsOn", "This is before the first day."); return; }
        d.set("name", companies.get().date(d.date("startsOn")) + " to " + companies.get().date(d.date("endsOn")));
        d.set("tips", db.fetchSingle("SELECT coalesce(sum(tip), 0) FROM pos.sale WHERE date BETWEEN ?::date AND ?::date", d.date("startsOn"), d.date("endsOn")).get(0, BigDecimal.class));
        d.setIfEmpty("extra", BigDecimal.ZERO);
        d.setIfEmpty("keep", BigDecimal.ZERO);
        var pot = d.number("tips").add(d.number("extra")).subtract(d.number("keep"));
        if (pot.signum() < 0) d.problem("keep", "This is more than there is.");
        var parts = d.lines("parts");
        var weight = BigDecimal.ZERO;
        for (var p : parts) {
            if (p.get("points") == null) p.put("points", BigDecimal.ONE);
            if (p.get("hours") instanceof BigDecimal h && h.signum() > 0 && ((BigDecimal) p.get("points")).signum() > 0) weight = weight.add(h.multiply((BigDecimal) p.get("points")));
            else d.problem("parts", "Hours and points have to be above zero.");
        }
        if (!d.problems().isEmpty() || parts.isEmpty()) return;
        // Rounding never loses a cent: each part is the difference between two rounded running totals.
        int decimals = Company.decimals(companies.get().currencyCode());
        BigDecimal so = BigDecimal.ZERO, given = BigDecimal.ZERO;
        for (var p : parts) {
            so = so.add(((BigDecimal) p.get("hours")).multiply((BigDecimal) p.get("points")));
            var upTo = pot.multiply(so).divide(weight, decimals, RoundingMode.HALF_UP);
            p.put("amount", upTo.subtract(given));
            given = upTo;
        }
    }
    void finalTips(Rec r) {
        if (r.lines("parts").isEmpty()) throw Problem.conflict("Add the people who share the tips first.");
        if (db.fetchOne("SELECT 1 FROM restaurant.tip_share WHERE state = 'FINAL' AND archived_at IS NULL AND id <> ?::uuid AND starts_on <= ?::date AND ends_on >= ?::date LIMIT 1", r.id(), r.date("endsOn"), r.date("startsOn")) != null) throw Problem.conflict("Tips of some of these days are shared already.");
        records.getObject().set(TIP_SHARE, r.id(), new HashMap<>(Map.of("state", "FINAL")), "final");
    }
    void openTips(Rec r) { records.getObject().set(TIP_SHARE, r.id(), new HashMap<>(Map.of("state", "DRAFT")), "opened again"); }
}
