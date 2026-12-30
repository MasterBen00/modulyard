package com.modulyard.farm.internal;

import static com.modulyard.farm.Farm.*;
import static com.modulyard.farm.internal.Settings.blank;
import static com.modulyard.farm.internal.Settings.with;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.farm.internal.Costs.Subject;
import com.modulyard.inventory.Workshop.Doc;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Fields, crops, what grows where, and the harvest. */
@Component
class Fields {

    /** @param lost what was thrown away; @param last nothing more comes from this planting */
    record Harvest(LocalDate day, BigDecimal quantity, BigDecimal lost, String grade, UUID person, String note, boolean last) {}
    static final List<String> OPEN = List.of("PLANNED", "GROWING", "HARVEST");

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Settings settings;
    private final Costs costs;
    private final ItemLookup items;

    Fields(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Settings settings, Costs costs, ItemLookup items) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.settings = settings;
        this.costs = costs;
        this.items = items;
    }

    private static boolean moved(Draft d, String field) { return d.isNew() || !Objects.equals(d.get(field), d.before().get(field)); }
    void goods(Draft d, String field) { if (d.link(field) != null && moved(d, field) && !items.get(d.link(field)).stocked()) d.problem(field, "Choose something that is counted in stock."); }

    // ---- set up

    void checkField(Draft d) {
        if (d.number("area") != null && d.number("area").signum() <= 0) d.problem("area", "Enter more than zero.");
        if ((d.number("latitude") == null) != (d.number("longitude") == null)) d.problem("longitude", "Give both, or none.");
        if (d.number("latitude") != null && d.number("latitude").abs().compareTo(new BigDecimal(90)) > 0) d.problem("latitude", "Use -90 to 90.");
        if (d.number("longitude") != null && d.number("longitude").abs().compareTo(new BigDecimal(180)) > 0) d.problem("longitude", "Use -180 to 180.");
        if (d.number("ph") != null && (d.number("ph").signum() < 0 || d.number("ph").compareTo(new BigDecimal(14)) > 0)) d.problem("ph", "Use 0 to 14.");
        if (d.number("rent") != null && d.number("rent").signum() < 0) d.problem("rent", "Use 0 or more.");
        if (!d.isNew() && d.number("area") != null && moved(d, "area")) {
            var used = busiest(d.before().id(), LocalDate.of(1900, 1, 1), LocalDate.of(2900, 1, 1), null);
            if (used.compareTo(d.number("area")) > 0) d.problem("area", "Plantings need " + companies.get().number(used) + " of it.");
        }
    }
    void archiveField(Rec r) {
        if (db.fetchOne("SELECT 1 FROM farm.planting WHERE field_id = ?::uuid AND state = ANY(?::text[]) AND archived_at IS NULL LIMIT 1", r.id(), OPEN.toArray(String[]::new)) != null) throw Problem.conflict("Something grows here, or is planned. Finish that first.");
        if (db.fetchOne("SELECT 1 FROM farm.herd WHERE field_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("Animals stand here. Move them first.");
    }
    void checkCrop(Draft d) {
        goods(d, "itemId");
        if (d.get("restYears") instanceof Integer n && (n < 0 || n > 20)) d.problem("restYears", "Use 0 to 20.");
        if (d.get("days") instanceof Integer n && n < 1) d.problem("days", "Use 1 or more.");
        if (d.number("expected") != null && d.number("expected").signum() <= 0) d.problem("expected", "Enter more than zero.");
        if (d.get("keepsDays") instanceof Integer n && n < 1) d.problem("keepsDays", "Use 1 or more.");
        d.set("family", blank(d.text("family")));
        int i = 0;
        for (var l : d.lines("steps")) {
            if (l.get("day") instanceof Integer n && (n < -400 || n > 4000)) d.problem("steps." + i + ".day", "Use -400 to 4000.");
            if (l.get("perArea") instanceof BigDecimal n && n.signum() <= 0) d.problem("steps." + i + ".perArea", "Enter more than zero.");
            if ((l.get("itemId") == null) != (l.get("perArea") == null)) d.problem("steps." + i + ".perArea", "Give both the goods and how much, or none.");
            else if (l.get("itemId") instanceof UUID item && !items.get(item).stocked()) d.problem("steps." + i + ".itemId", "Choose something that is counted in stock.");
            i++;
        }
    }
    void checkProduct(Draft d) {
        goods(d, "itemId");
        for (var f : List.of("harvestDays", "enterHours", "milkDays", "meatDays")) if (d.get(f) instanceof Integer n && (n < 0 || n > 720)) d.problem(f, "Use 0 to 720.");
        if (d.number("mostPerArea") != null && d.number("mostPerArea").signum() <= 0) d.problem("mostPerArea", "Enter more than zero.");
        if (d.get("mostTimes") instanceof Integer n && n < 1) d.problem("mostTimes", "Use 1 or more.");
        if (d.link("itemId") != null && db.fetchOne("SELECT 1 FROM farm.product WHERE item_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("itemId"), d.isNew() ? null : d.before().id()) != null) d.problem("itemId", "Another one uses these goods already.");
    }

    // ---- plantings

    /** The most of a field that is taken on any one day of this time. */
    BigDecimal busiest(UUID field, LocalDate from, LocalDate to, UUID but) {
        return db.fetchSingle("""
                WITH p AS (SELECT p.area, coalesce(p.sown_on, p.sow_on) AS a, greatest(coalesce(p.ready_on, coalesce(p.sown_on, p.sow_on) + 90), CASE WHEN p.state IN ('GROWING', 'HARVEST') THEN ?::date END) AS b FROM farm.planting p
                            WHERE p.field_id = ?::uuid AND p.archived_at IS NULL AND p.state = ANY(?::text[]) AND p.id IS DISTINCT FROM ?::uuid)
                SELECT coalesce(max(s), 0) FROM (SELECT (SELECT sum(q.area) FROM p q WHERE q.a <= x.day AND q.b >= x.day) AS s FROM (SELECT greatest(a, ?::date) AS day FROM p WHERE a <= ?::date AND b >= ?::date) x) y""",
                companies.get().today(), field, OPEN.toArray(String[]::new), but, from, to, from).get(0, BigDecimal.class);
    }

    /** The same family grew here not long ago. Diseases stay in the soil. */
    String rotation(UUID field, UUID crop, LocalDate day, UUID but) {
        var r = db.fetchOne("""
                SELECT o.name, extract(year FROM coalesce(p.finished_on, p.ready_on, p.sow_on))::int, c.rest_years FROM farm.crop c JOIN farm.crop o ON lower(o.family) = lower(c.family) JOIN farm.planting p ON p.crop_id = o.id
                 WHERE c.id = ?::uuid AND c.rest_years > 0 AND p.field_id = ?::uuid AND p.id IS DISTINCT FROM ?::uuid AND p.archived_at IS NULL AND p.state <> 'CANCELLED' AND coalesce(p.sown_on, p.sow_on) < ?::date
                   AND coalesce(p.finished_on, p.ready_on, p.sow_on) > (?::date - make_interval(years => c.rest_years))::date ORDER BY 2 DESC LIMIT 1""", crop, field, but, day, day);
        return r == null ? null : r.get(0, String.class) + " grew here in " + r.get(1) + ". Plants of this family should wait " + (r.get(2, Integer.class) == 1 ? "a year." : r.get(2) + " years.");
    }

    void checkPlanting(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("PLT", companies.get().today()));
        d.setIfEmpty("state", "PLANNED");
        if (d.link("fieldId") == null || d.link("cropId") == null || d.date("sowOn") == null) return;
        var id = d.isNew() ? null : d.before().id();
        var field = db.fetchSingle("SELECT name, area, kind FROM farm.field WHERE id = ?::uuid FOR UPDATE", d.link("fieldId"));
        var crop = db.fetchSingle("SELECT name, days, expected FROM farm.crop WHERE id = ?::uuid", d.link("cropId"));
        if (!d.isNew() && !d.text("state").equals("PLANNED")) for (var f : List.of("fieldId", "cropId", "area")) if (moved(d, f)) d.problem(f, "It was sown already.");
        d.set("title", crop.get(0, String.class) + ", " + field.get(0, String.class));
        boolean ours = d.number("area") == null;
        var start = d.date("sownOn") != null ? d.date("sownOn") : d.date("sowOn");
        if (crop.get(1) != null && (d.date("readyOn") == null || !d.isNew() && !moved(d, "readyOn") && (moved(d, "sowOn") || moved(d, "sownOn") || moved(d, "cropId")))) d.set("readyOn", start.plusDays(crop.get(1, Integer.class)));
        if (d.date("readyOn") != null && d.date("readyOn").isBefore(start)) d.problem("readyOn", "Choose a day after sowing.");
        var end = d.date("readyOn") == null ? start.plusDays(90) : d.date("readyOn");
        var free = field.get(1, BigDecimal.class).subtract(busiest(d.link("fieldId"), start, end, id));
        if (ours) d.set("area", free.signum() > 0 ? free : field.get(1, BigDecimal.class));
        if (d.number("area").signum() <= 0) d.problem("area", "Enter more than zero.");
        else if (OPEN.contains(d.text("state")) && (d.isNew() || moved(d, "area") || moved(d, "sowOn") || moved(d, "readyOn") || moved(d, "fieldId")) && d.number("area").compareTo(free) > 0)
            d.problem("area", free.signum() <= 0 ? "The whole field is taken in this time." : "Only " + companies.get().number(free) + " " + Settings.area(settings.get()) + " of this field are free in this time.");
        if (crop.get(2) != null && (d.number("expected") == null || !d.isNew() && !moved(d, "expected") && (moved(d, "area") || moved(d, "cropId")))) d.set("expected", crop.get(2, BigDecimal.class).multiply(d.number("area")).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros());
        if (d.number("expected") != null && d.number("expected").signum() < 0) d.problem("expected", "Use 0 or more.");
    }

    /** A new planting gets the usual work of its crop, on the right days. */
    void saved(Rec r) {
        if (!r.is("state", "PLANNED") || db.fetchOne("SELECT 1 FROM farm.task WHERE planting_id = ?::uuid LIMIT 1", r.id()) != null) return;
        plan(r, r.date("sowOn"));
    }
    private void plan(Rec r, LocalDate start) {
        for (var s : db.fetch("SELECT s.day, s.kind, s.text, s.item_id, s.per_area FROM farm.crop_step s WHERE s.parent_id = ?::uuid ORDER BY s.day, s.position", r.link("cropId"))) {
            var lines = s.get(3) == null ? List.<java.util.Map<String, Object>>of() : List.of(with("itemId", s.get(3, UUID.class), "quantity", s.get(4, BigDecimal.class).multiply(r.number("area")).setScale(3, RoundingMode.HALF_UP).max(new BigDecimal("0.001"))));
            var values = with("title", s.get(2, String.class), "kind", s.get(1, String.class), "plantingId", r.id(), "dueOn", start.plusDays(s.get(0, Integer.class)), "lines", lines);
            Actor.withModuleRights(() -> records.getObject().make(TASK, values));
        }
    }

    /** It is in the ground. The work that follows moves along with the real day. */
    void sow(Rec planting, LocalDate day) {
        var today = companies.get().today();
        if (day == null || day.isAfter(today)) throw Problem.invalidField("day", "Choose a day until today.");
        if (!planting.is("state", "PLANNED")) throw Problem.conflict("It was sown already, or cancelled.");
        long shift = java.time.temporal.ChronoUnit.DAYS.between(planting.date("sowOn"), day);
        var values = with("state", "GROWING", "sownOn", day);
        if (planting.date("readyOn") != null) values.put("readyOn", planting.date("readyOn").plusDays(shift));
        records.getObject().set(PLANTING, planting.id(), values, "sown");
        if (shift != 0) for (var t : db.fetch("SELECT id, due_on FROM farm.task WHERE planting_id = ?::uuid AND state = 'PLANNED' AND archived_at IS NULL AND kind <> 'SOW' ORDER BY id", planting.id()))
            records.getObject().set(TASK, t.get(0, UUID.class), with("dueOn", t.get(1, LocalDate.class).plusDays(shift)), "moved with the sowing");
    }

    UUID harvest(UUID id, Harvest h) {
        db.execute("SELECT 1 FROM farm.planting WHERE id = ?::uuid FOR UPDATE", id);
        var p = records.getObject().get(PLANTING, id);
        var today = companies.get().today();
        var wrong = new java.util.HashMap<String, String>();
        if (!p.is("state", "GROWING") && !p.is("state", "HARVEST")) throw Problem.conflict(p.is("state", "PLANNED") ? "Say first that it was sown." : "This planting is finished.");
        var start = p.date("sownOn");
        if (h.day() == null || h.day().isAfter(today) || h.day().isBefore(start)) wrong.put("day", "Choose a day after sowing, until today.");
        else if (p.date("harvestFrom") != null && h.day().isBefore(p.date("harvestFrom"))) throw Problem.conflict("Wait until " + companies.get().date(p.date("harvestFrom")) + ". " + p.text("waitReason"));
        if (h.quantity() == null || h.quantity().signum() <= 0) wrong.put("quantity", "Enter more than zero.");
        if (h.lost() != null && h.lost().signum() < 0) wrong.put("lost", "Use 0 or more.");
        if (h.grade() != null && h.grade().length() > 100) wrong.put("grade", "Use at most 100 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        var crop = db.fetchSingle("SELECT item_id, keeps_days, name FROM farm.crop WHERE id = ?::uuid", p.link("cropId"));
        var item = crop.get(0, UUID.class);
        if (costs.tracking(item).equals("SERIAL")) throw Problem.conflict("A crop cannot have serial numbers. Give the item batches, or nothing.");
        var number = numbers.next("HRV", h.day());
        var subject = Subject.planting(id);
        var best = crop.get(1) == null ? null : h.day().plusDays(crop.get(1, Integer.class));
        var made = Actor.withModuleRights(() -> records.getObject().make(HARVEST, with("number", number, "plantingId", id, "itemId", item, "day", h.day(), "quantity", h.quantity(), "lost", h.lost() == null ? BigDecimal.ZERO : h.lost(), "grade", blank(h.grade()), "lot", number, "bestBefore", best, "personId", h.person() == null ? Actor.current().userId() : h.person(), "note", blank(h.note()))));
        // Each part of the harvest carries its share of the cost so far. The last one carries the rest.
        var there = costs.inWork(subject);
        var toCome = p.number("expected") == null ? h.quantity() : p.number("expected").subtract(p.number("harvested")).max(h.quantity());
        var value = costs.make(new Doc(HARVEST, made, number, h.day()), settings.warehouse(), subject, item, h.quantity(), number, best, h.last() ? there : there.multiply(h.quantity()).divide(toCome, 6, RoundingMode.HALF_UP), "Harvest " + number);
        if (value.signum() > 0) records.getObject().set(HARVEST, made, with("value", value), "value set");
        records.getObject().set(PLANTING, id, with("state", "HARVEST", "harvested", p.number("harvested").add(h.quantity())), "harvested " + companies.get().number(h.quantity()));
        if (h.last()) finish(records.getObject().get(PLANTING, id), h.day(), "DONE", null);
        return made;
    }

    void finish(Rec p, LocalDate day, String state, String why) {
        costs.close(new Doc(PLANTING, p.id(), p.text("number"), companies.get().today()), Subject.planting(p.id()), (state.equals("FAILED") ? "Lost crop " : "Rest of the cost of ") + p.text("number"));
        records.getObject().set(PLANTING, p.id(), with("state", state, "finishedOn", day, "why", blank(why)), state.equals("FAILED") ? "lost" : "finished");
        drop(p.id());
    }
    void cancel(Rec p) {
        if (costs.inWork(Subject.planting(p.id())).signum() != 0) throw Problem.conflict("Goods were used for it already. Say that it was sown, and then that it was lost.");
        records.getObject().set(PLANTING, p.id(), with("state", "CANCELLED"), "cancelled");
        drop(p.id());
    }
    /** Nobody waits for the rest of the work any more. */
    private void drop(UUID planting) {
        for (var t : db.fetch("SELECT id FROM farm.task WHERE planting_id = ?::uuid AND state = 'PLANNED' AND archived_at IS NULL ORDER BY id", planting)) records.getObject().set(TASK, t.get(0, UUID.class), with("state", "CANCELLED"), "not needed any more");
    }
}
