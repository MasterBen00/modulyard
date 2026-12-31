package com.modulyard.farm.internal;

import static com.modulyard.farm.Farm.*;
import static com.modulyard.farm.internal.Settings.blank;
import static com.modulyard.farm.internal.Settings.with;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.farm.internal.Costs.Subject;
import com.modulyard.inventory.Workshop.Doc;
import com.modulyard.inventory.Workshop.Need;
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
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The diary of the farm: what is to do, who did it, with what, and how long everybody waits after a spray. */
@Component
class Work {

    /** @param lot one batch, or null for the oldest */
    record Used(UUID item, BigDecimal quantity, String lot) {}
    record Done(OffsetDateTime at, UUID person, BigDecimal hours, BigDecimal otherCost, String weather, String result, List<Used> lines) {}
    record New(String title, String kind, UUID planting, UUID field, UUID herd, Done done) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Settings settings;
    private final Costs costs;
    private final ItemLookup items;

    Work(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Settings settings, Costs costs, ItemLookup items) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.settings = settings;
        this.costs = costs;
        this.items = items;
    }

    void check(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("FWK", companies.get().today()));
        d.setIfEmpty("state", "PLANNED");
        d.setIfEmpty("dueOn", companies.get().today());
        if (d.link("plantingId") != null) {
            if (d.link("herdId") != null) d.problem("herdId", "Choose the planting or the animals, not both.");
            d.set("fieldId", db.fetchSingle("SELECT field_id FROM farm.planting WHERE id = ?::uuid", d.link("plantingId")).get(0, UUID.class));
        }
        if (d.get("againDays") instanceof Integer n && n < 1) d.problem("againDays", "Use 1 or more.");
        if (d.number("hours") != null && d.number("hours").signum() < 0) d.problem("hours", "Use 0 or more.");
        if (d.number("otherCost") != null && d.number("otherCost").signum() < 0) d.problem("otherCost", "Use 0 or more.");
        int i = 0;
        for (var l : d.lines("lines")) {
            if (l.get("quantity") instanceof BigDecimal n && n.signum() <= 0) d.problem("lines." + i + ".quantity", "Enter more than zero.");
            if (l.get("itemId") instanceof UUID item && !items.get(item).stocked()) d.problem("lines." + i + ".itemId", "Choose something that is counted in stock.");
            i++;
        }
        if (d.text("kind") != null && d.text("kind").equals("SPRAY") && d.link("plantingId") == null && d.link("fieldId") != null) {
            var growing = db.fetch("SELECT id FROM farm.planting WHERE field_id = ?::uuid AND state IN ('GROWING', 'HARVEST') AND archived_at IS NULL", d.link("fieldId"));
            if (growing.size() == 1) d.set("plantingId", growing.getFirst().get(0, UUID.class));
            else if (growing.size() > 1) d.problem("plantingId", "Several things grow here. Choose which one was sprayed.");
        }
    }

    UUID write(New n) {
        var at = n.done() == null || n.done().at() == null ? OffsetDateTime.now() : n.done().at();
        var id = records.getObject().create(TASK, with("title", n.title(), "kind", n.kind(), "plantingId", n.planting(), "fieldId", n.field(), "herdId", n.herd(), "dueOn", at.atZoneSameInstant(companies.get().timeZone()).toLocalDate()));
        done(id, n.done());
        return id;
    }

    void done(UUID id, Done done) {
        db.execute("SELECT 1 FROM farm.task WHERE id = ?::uuid FOR UPDATE", id);
        var t = records.getObject().get(TASK, id);
        if (!t.is("state", "PLANNED")) throw Problem.conflict("This is done already, or cancelled.");
        var wrong = new HashMap<String, String>();
        var at = done.at() == null ? OffsetDateTime.now() : done.at();
        if (at.isAfter(OffsetDateTime.now().plusMinutes(5))) wrong.put("at", "Choose a time until now.");
        if (done.hours() != null && (done.hours().signum() < 0 || done.hours().compareTo(new BigDecimal(1000)) > 0)) wrong.put("hours", "Use 0 to 1000.");
        if (done.otherCost() != null && done.otherCost().signum() < 0) wrong.put("otherCost", "Use 0 or more.");
        var lines = done.lines() == null ? List.<Used>of() : done.lines();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).item() == null) wrong.put("lines." + i + ".item", "Choose the goods.");
            else if (!items.get(lines.get(i).item()).stocked()) wrong.put("lines." + i + ".item", "Choose something that is counted in stock.");
            if (lines.get(i).quantity() == null || lines.get(i).quantity().signum() <= 0) wrong.put("lines." + i + ".quantity", "Enter more than zero.");
        }
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        var planting = t.link("plantingId");
        if (planting != null) {
            db.execute("SELECT 1 FROM farm.planting WHERE id = ?::uuid FOR UPDATE", planting);
            if (!Fields.OPEN.contains(db.fetchSingle("SELECT state FROM farm.planting WHERE id = ?::uuid", planting).get(0, String.class))) throw Problem.conflict("This planting is finished.");
        }
        var day = at.atZoneSameInstant(companies.get().timeZone()).toLocalDate();
        var values = with("state", "DONE", "doneAt", at, "personId", done.person() != null ? done.person() : t.link("personId") != null ? t.link("personId") : Actor.current().userId(), "hours", done.hours(), "otherCost", done.otherCost(), "weather", blank(done.weather()), "result", blank(done.result()));
        var saved = new ArrayList<Map<String, Object>>();
        for (var l : lines) saved.add(with("itemId", l.item(), "quantity", l.quantity(), "lot", blank(l.lot())));
        values.put("lines", saved);
        if (planting != null || t.link("fieldId") != null) for (var l : lines) label(t, planting, l, at, day);
        var subject = planting != null ? Subject.planting(planting) : t.link("herdId") != null ? Subject.herd(t.link("herdId")) : t.link("fieldId") != null ? Subject.field(t.link("fieldId")) : null;
        if (subject == null && !lines.isEmpty()) throw Problem.conflict("Choose the planting, the field or the animals these goods are for.");
        var doc = new Doc(TASK, id, t.text("number"), day);
        if (subject != null) {
            var needs = lines.stream().map(l -> new Need(UUID.randomUUID(), l.item(), l.quantity(), blank(l.lot()) == null ? List.<String>of() : List.of(l.lot().strip()))).toList();
            costs.use(doc, settings.warehouse(), subject, id, t.text("title"), needs);
            if (done.hours() != null && done.hours().signum() > 0) costs.add(subject, id, day, "WORK", t.text("title"), null, done.hours(), null, done.hours().multiply(settings.get().hourCost()).setScale(costs.decimals(), RoundingMode.HALF_UP), BigDecimal.ZERO);
            if (done.otherCost() != null && done.otherCost().signum() > 0) costs.add(subject, id, day, "OTHER", t.text("title"), null, null, null, done.otherCost(), BigDecimal.ZERO);
            // A field with nothing on it brings no goods back into the stock.
            if (subject.field() != null) costs.close(doc, subject, "Work on a field, " + t.text("number"));
        }
        records.getObject().set(TASK, id, values, "done");
        if (t.get("againDays") instanceof Integer again) {
            var next = with("title", t.text("title"), "kind", t.text("kind"), "plantingId", planting, "fieldId", t.link("fieldId"), "herdId", t.link("herdId"), "personId", t.link("personId"), "againDays", again, "dueOn", day.plusDays(again), "note", t.text("note"),
                    "lines", t.lines("lines").stream().map(l -> with("itemId", l.get("itemId"), "quantity", l.get("quantity"))).toList());
            Actor.withModuleRights(() -> records.getObject().make(TASK, next));
        }
    }

    /** Follows the label: how much, how often, and how long to stay out and to wait with the harvest. */
    private void label(Rec task, UUID planting, Used used, OffsetDateTime at, LocalDate day) {
        var p = db.fetchOne("SELECT id, name, most_per_area, most_times, harvest_days, enter_hours, approved_until, kind FROM farm.product WHERE item_id = ?::uuid AND archived_at IS NULL", used.item());
        if (p == null) return;
        var name = p.get(1, String.class);
        if (p.get(7, String.class).equals("MEDICINE")) throw Problem.conflict(name + " is a medicine for animals.");
        if (p.get(6) != null && p.get(6, LocalDate.class).isBefore(day)) throw Problem.conflict(name + " was allowed only until " + companies.get().date(p.get(6, LocalDate.class)) + ".");
        var field = task.link("fieldId");
        var area = db.fetchSingle(planting == null ? "SELECT area FROM farm.field WHERE id = ?::uuid" : "SELECT area FROM farm.planting WHERE id = ?::uuid", planting == null ? field : planting).get(0, BigDecimal.class);
        if (p.get(2) != null && used.quantity().compareTo(p.get(2, BigDecimal.class).multiply(area)) > 0)
            throw Problem.conflict("This is more " + name + " than allowed. At most " + companies.get().number(p.get(2, BigDecimal.class).multiply(area)) + " for " + companies.get().number(area) + " " + Settings.area(settings.get()) + ".");
        if (planting != null) {
            if (p.get(3) != null && db.fetchSingle("SELECT count(DISTINCT t.id)::int FROM farm.task t JOIN farm.task_line l ON l.parent_id = t.id WHERE t.planting_id = ?::uuid AND t.state = 'DONE' AND l.item_id = ?::uuid", planting, used.item()).get(0, Integer.class) >= p.get(3, Integer.class))
                throw Problem.conflict(name + " was used " + (p.get(3, Integer.class) == 1 ? "once" : p.get(3) + " times") + " on this planting. That is as often as allowed.");
            if (p.get(4, Integer.class) > 0) {
                var until = day.plusDays(p.get(4, Integer.class));
                var before = db.fetchSingle("SELECT harvest_from FROM farm.planting WHERE id = ?::uuid", planting).get(0, LocalDate.class);
                if (before == null || until.isAfter(before)) records.getObject().set(PLANTING, planting, with("harvestFrom", until, "waitReason", name + " was used on " + companies.get().date(day) + "."), "waits after " + name);
            }
        }
        if (field != null && p.get(5, Integer.class) > 0) {
            var until = at.plusHours(p.get(5, Integer.class));
            if (db.fetchOne("SELECT 1 FROM farm.field WHERE id = ?::uuid AND enter_from >= ?::timestamptz LIMIT 1", field, until) == null) records.getObject().set(FIELD, field, with("enterFrom", until), "closed after " + name);
        }
    }

    void cancel(Rec t) { records.getObject().set(TASK, t.id(), with("state", "CANCELLED"), "cancelled"); }
}
