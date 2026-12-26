package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.BLOCK;
import static com.modulyard.rental.Rental.HIRED_IN;
import static com.modulyard.rental.Rental.ITEM;
import static com.modulyard.rental.Rental.UNIT;
import static com.modulyard.rental.Rental.UPKEEP;

import com.modulyard.platform.Actor;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Items from another company. They join our own for some days, and are blocked before and after them, so all other rules stay the same. */
@Configuration
class HiredIn {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Items> items;
    private final Company.Current companies;
    private final Numbers numbers;

    HiredIn(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Items> items, Company.Current companies, Numbers numbers) {
        this.db = db;
        this.records = records;
        this.items = items;
        this.companies = companies;
        this.numbers = numbers;
    }

    @Bean static NumberSeries hiredInNumbers() { return new NumberSeries("HIN", "Items hired from others"); }

    @Bean
    RecordType rentalHiredIn() {
        return new RecordType(HIRED_IN, "Hire from another company", "Hired from others", "rental.hired_in", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("supplierId", "From", "contacts.contact").choosingFrom("supplier=true").asRequired(),
                Field.link("itemId", "Item", ITEM).choosingFrom("kind!=KIT").asRequired(), Field.of("quantity", "Pieces", Kind.WHOLE_NUMBER).asRequired().startingWith("1"), Field.of("startsOn", "Here from", Kind.DATE).asRequired(), Field.of("endsOn", "Last day here", Kind.DATE).asRequired(),
                Field.of("cost", "What it costs us in total", Kind.MONEY), Field.text("reference", "Their number").searchable().hiddenInList(), Field.choice("state", "State", "DRAFT", "Draft", "AGREED", "Agreed", "RETURNED", "Given back", "CANCELLED", "Cancelled").asReadOnly().startingWith("DRAFT"),
                Field.of("returnedOn", "Given back on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-startsOn").beforeSave(this::check).afterSave(this::saved)
                .lockedWhen(r -> List.of("RETURNED", "CANCELLED").contains(r.text("state")) ? Optional.of("This is finished.") : Optional.empty())
                .beforeArchive(r -> { if (r.is("state", "AGREED")) throw Problem.conflict("Give it back or cancel it first."); })
                .action(new Action("agree", "It is agreed", HIRED_IN + ".edit", true, r -> r.is("state", "DRAFT"), this::agree))
                .action(new Action("return", "Given back", HIRED_IN + ".edit", true, r -> r.is("state", "AGREED"), r -> leave(r, "RETURNED")))
                .action(new Action("cancel", "Cancel", HIRED_IN + ".edit", true, r -> List.of("DRAFT", "AGREED").contains(r.text("state")), r -> leave(r, "CANCELLED")));
    }

    private LocalDate today() { return companies.get().today(); }

    private void check(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("HIN", today()));
        LocalDate from = d.date("startsOn"), until = d.date("endsOn");
        if (from != null && until != null && until.isBefore(from)) d.problem("endsOn", "Choose a day on or after the first.");
        if (d.number("cost") != null && d.number("cost").signum() < 0) d.problem("cost", "This cannot be below zero.");
        if (d.get("quantity") instanceof Number n && (n.intValue() < 1 || n.intValue() > 1000)) d.problem("quantity", "Enter 1 to 1,000.");
        if (d.link("itemId") != null && items.getObject().get(d.link("itemId")).kit()) d.problem("itemId", "Choose what is in the kit instead.");
        if (d.isNew() && until != null && until.isBefore(today())) d.problem("endsOn", "This day has passed.");
        var before = d.before();
        if (before == null || !before.is("state", "AGREED")) return;
        for (var f : List.of("itemId", "supplierId", "quantity", "startsOn")) if (!java.util.Objects.equals(before.get(f), d.get(f))) d.problem(f, "This is agreed. Cancel it and make a new one to change this.");
    }

    /** They stay longer or shorter: the days after move with it. The block itself refuses when a customer has them then. */
    private void saved(Rec r) {
        if (!r.is("state", "AGREED")) return;
        Actor.withModuleRights(() -> {
            cost(r);
            return null;
        });
        var next = r.date("endsOn").plusDays(1);
        for (var block : made(r, "after_blocks")) if (!records.getObject().get(BLOCK, block).date("startsOn").equals(next)) records.getObject().set(BLOCK, block, Map.of("startsOn", next), "the hired items stay until " + r.date("endsOn"));
    }

    /** What we pay is a cost of the item, so its profit is right. */
    private void cost(Rec r) {
        var all = records.getObject();
        var id = db.fetchSingle("SELECT cost_id FROM rental.hired_in WHERE id = ?::uuid", r.id()).get(0, UUID.class);
        boolean any = r.number("cost") != null && r.number("cost").signum() > 0;
        if (id == null && any) db.execute("UPDATE rental.hired_in SET cost_id = ?::uuid WHERE id = ?::uuid", all.make(UPKEEP, Map.of("name", "Hired from another company, " + r.text("number"), "itemId", r.link("itemId"), "date", r.date("startsOn"), "amount", r.number("cost"))), r.id());
        else if (id != null && !any) dropCost(r);
        else if (id != null && all.get(UPKEEP, id).number("amount").compareTo(r.number("cost")) != 0) all.set(UPKEEP, id, Map.of("amount", r.number("cost")), "the cost changed");
    }

    private void dropCost(Rec r) {
        var id = db.fetchSingle("SELECT cost_id FROM rental.hired_in WHERE id = ?::uuid", r.id()).get(0, UUID.class);
        if (id == null) return;
        records.getObject().archive(UPKEEP, id, true);
        db.execute("UPDATE rental.hired_in SET cost_id = NULL WHERE id = ?::uuid", r.id());
    }

    private List<UUID> made(Rec r, String column) { return List.of(db.fetchSingle("SELECT " + column + " FROM rental.hired_in WHERE id = ?::uuid", r.id()).get(0, UUID[].class)); }

    private void agree(Rec r) {
        if (r.date("endsOn").isBefore(today())) throw Problem.conflict("These days have passed.");
        Actor.withModuleRights(() -> {
            var all = records.getObject();
            var item = items.getObject().get(r.link("itemId"));
            int pieces = ((Number) r.get("quantity")).intValue();
            var units = new ArrayList<UUID>();
            if (item.unit()) for (int i = 1; i <= pieces; i++) units.add(all.make(UNIT, Map.of("name", r.text("number") + (pieces == 1 ? "" : "-" + i), "itemId", item.id(), "state", "READY", "paid", java.math.BigDecimal.ZERO, "note", "Belongs to " + r.labels().get("supplierId") + ".")));
            else all.set(ITEM, item.id(), Map.of("stock", db.fetchSingle("SELECT stock FROM rental.item WHERE id = ?::uuid FOR NO KEY UPDATE", item.id()).get(0, Integer.class) + pieces), pieces + " hired from another company, " + r.text("number"));
            var before = new ArrayList<UUID>();
            var after = new ArrayList<UUID>();
            for (var unit : item.unit() ? units : java.util.Collections.<UUID>singletonList(null)) {
                if (r.date("startsOn").isAfter(today())) before.add(block(r, "Not here yet, ", unit, pieces, today(), r.date("startsOn").minusDays(1)));
                after.add(block(r, "Goes back, ", unit, pieces, r.date("endsOn").plusDays(1), null));
            }
            db.execute("UPDATE rental.hired_in SET units = ?::uuid[], blocks = ?::uuid[], after_blocks = ?::uuid[] WHERE id = ?::uuid", (Object) units.toArray(UUID[]::new), (Object) before.toArray(UUID[]::new), (Object) after.toArray(UUID[]::new), r.id());
            all.set(HIRED_IN, r.id(), Map.of("state", "AGREED"), "agreed");
            return null;
        });
    }

    private UUID block(Rec r, String why, UUID unit, int pieces, LocalDate from, LocalDate until) {
        var values = new HashMap<String, Object>(Map.of("name", why + r.text("number"), "itemId", r.link("itemId"), "quantity", unit == null ? pieces : 1, "startsOn", from));
        values.put("unitId", unit);
        values.put("endsOn", until);
        return records.getObject().make(BLOCK, values);
    }

    private void leave(Rec r, String state) {
        Actor.withModuleRights(() -> {
            var all = records.getObject();
            if (state.equals("CANCELLED")) dropCost(r);
            if (r.is("state", "AGREED")) {
                var units = made(r, "units");
                for (var unit : units) if (db.fetchOne("SELECT 1 FROM rental.taken WHERE unit_id = ?::uuid AND contract_id IS NOT NULL AND (upper(during) > now() OR EXISTS (SELECT 1 FROM rental.hire h WHERE h.line_id = taken.line_id AND h.out_at IS NOT NULL AND h.back_at IS NULL)) LIMIT 1", unit) != null)
                    throw Problem.conflict("A customer has or gets one of these. Take it back or swap it first.");
                for (var column : List.of("blocks", "after_blocks")) for (var block : made(r, column)) if (all.get(BLOCK, block).is("state", "PLANNED")) all.set(BLOCK, block, Map.of("state", "ENDED"), "ended");
                for (var unit : units) all.set(UNIT, unit, Map.of("state", "RETIRED"), "back to its owner");
                if (units.isEmpty()) {
                    var item = r.link("itemId");
                    int left = db.fetchSingle("SELECT stock FROM rental.item WHERE id = ?::uuid FOR NO KEY UPDATE", item).get(0, Integer.class) - ((Number) r.get("quantity")).intValue();
                    if (db.fetchSingle("SELECT rental.most_taken(?::uuid, tstzrange(now(), NULL), NULL)", item).get(0, Long.class) > left) throw Problem.conflict("Customers have or get so many that these are still needed.");
                    all.set(ITEM, item, Map.of("stock", left), "back to their owner, " + r.text("number"));
                }
            }
            all.set(HIRED_IN, r.id(), state.equals("RETURNED") ? Map.of("state", state, "returnedOn", today()) : Map.of("state", state), state.equals("RETURNED") ? "given back" : "cancelled");
            return null;
        });
    }
}
