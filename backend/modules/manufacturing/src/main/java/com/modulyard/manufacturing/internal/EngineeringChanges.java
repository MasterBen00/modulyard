package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.CHANGE;
import static com.modulyard.manufacturing.Manufacturing.LIST;
import static com.modulyard.manufacturing.Manufacturing.ORDER;

import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Approvable;
import com.modulyard.platform.ApprovalDecided;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** A new version of a material list with a reason, an approval, and a list of what it touches. The approval takes the version into use. */
@Configuration
class EngineeringChanges {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final MaterialLists lists;
    private final Approvals approvals;
    private final Numbers numbers;
    private final Company.Current companies;
    private final ObjectProvider<Goods> goods;

    EngineeringChanges(DSLContext db, ObjectProvider<Records> records, MaterialLists lists, Approvals approvals, Numbers numbers, Company.Current companies, ObjectProvider<Goods> goods) {
        this.goods = goods;
        this.db = db;
        this.records = records;
        this.lists = lists;
        this.approvals = approvals;
        this.numbers = numbers;
        this.companies = companies;
    }

    @Bean static NumberSeries engineeringChangeNumbers() { return new NumberSeries("ECN", "Engineering changes"); }
    @Bean static Approvable approveEngineeringChanges() { return new Approvable(CHANGE, "Engineering changes"); }

    @Bean
    RecordType engineeringChange() {
        return new RecordType(CHANGE, "Engineering change", "Engineering changes", "manufacturing.engineering_change", "name", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "What changes").asRequired().searchable(),
                Field.link("listId", "New version of the material list, a draft", LIST).choosingFrom("state=DRAFT").asRequired(),
                Field.choice("reason", "Reason", "SAFETY", "Safety", "QUALITY", "Quality", "COST", "Cost", "SUPPLY", "A part is hard to get", "CUSTOMER", "The customer asks for it", "OTHER", "Something else").asRequired(),
                Field.of("why", "Why, and what was tested", Kind.LONG_TEXT).asRequired(), Field.of("startsOn", "First day of the new version. Empty for the day it is approved", Kind.DATE).hiddenInList(),
                Field.choice("oldParts", "What happens with the old parts", "USE_UP", "Use them up first", "STOP", "Do not use them any more", "REWORK", "Change them too").asRequired().startingWith("USE_UP").hiddenInList(),
                Field.choice("state", "State", "DRAFT", "Draft", "WAITING", "Waits for approval", "DONE", "In use", "CANCELLED", "Cancelled").asReadOnly().startingWith("DRAFT"), Field.of("decidedOn", "Approved on", Kind.DATE).asReadOnly().hiddenInList())
                .sortedBy("-number").beforeSave(this::check).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of(r.is("state", "WAITING") ? "This waits for an answer. Take it back to change it." : "This is finished."))
                .beforeArchive(r -> { if (r.is("state", "WAITING")) throw Problem.conflict("Take it back first."); })
                .action(new Action("send", "Ask for approval", CHANGE + ".edit", false, r -> r.is("state", "DRAFT"), this::send))
                .action(new Action("back", "Take back", CHANGE + ".edit", false, r -> r.is("state", "WAITING"), r -> close(r, "DRAFT", "taken back")))
                .action(new Action("cancel", "Cancel", CHANGE + ".edit", true, r -> r.is("state", "DRAFT") || r.is("state", "WAITING"), r -> close(r, "CANCELLED", "cancelled")));
    }

    private void check(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("ECN", companies.get().today()));
        if (d.link("listId") == null) return;
        if (!"DRAFT".equals(db.fetchSingle("SELECT state FROM manufacturing.material_list WHERE id = ?::uuid", d.link("listId")).get(0, String.class))) d.problem("listId", "Choose a draft. Make a new version of the list first.");
        if (db.fetchOne("SELECT 1 FROM manufacturing.engineering_change WHERE list_id = ?::uuid AND state <> 'CANCELLED' AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("listId"), d.isNew() ? null : d.before().id()) != null)
            d.problem("listId", "There is a change for this version already.");
        if (d.date("startsOn") != null && d.date("startsOn").isBefore(companies.get().today())) d.problem("startsOn", "This day is over.");
    }

    private void close(Rec r, String state, String what) {
        approvals.drop(CHANGE, r.id());
        records.getObject().set(CHANGE, r.id(), Map.of("state", state), what);
    }

    private void send(Rec r) {
        var list = draft(r);
        db.execute("UPDATE manufacturing.engineering_change SET list_version = ? WHERE id = ?::uuid", list.version(), r.id());
        records.getObject().set(CHANGE, r.id(), Map.of("state", "WAITING"), "sent for approval");
        if (approvals.ask(CHANGE, r.id(), "Engineering change " + r.text("number") + ": " + r.text("name"), new Approvals.Facts(null, null, null, List.of()))) apply(records.getObject().lock(CHANGE, r.id()));
    }

    private Rec draft(Rec change) {
        var list = Actor.withModuleRights(() -> records.getObject().lock(LIST, change.link("listId")));
        if (!list.is("state", "DRAFT") || list.archived()) throw Problem.conflict("The version of the material list is not a draft any more.");
        return list;
    }

    @EventListener
    void decided(ApprovalDecided decided) {
        if (!decided.type().equals(CHANGE)) return;
        var r = records.getObject().lock(CHANGE, decided.id());
        if (!r.is("state", "WAITING")) return;
        if (decided.approved()) apply(r);
        else records.getObject().set(CHANGE, r.id(), Map.of("state", "DRAFT"), "not approved");
    }

    private void apply(Rec r) {
        var list = draft(r);
        // What was approved is what gets into use.
        if (list.version() != db.fetchSingle("SELECT list_version FROM manufacturing.engineering_change WHERE id = ?::uuid", r.id()).get(0, Integer.class)) throw Problem.conflict("The material list was changed after this was sent. Take it back and send it again.");
        var today = companies.get().today();
        var first = r.date("startsOn") == null || r.date("startsOn").isBefore(today) ? today : r.date("startsOn");
        Actor.withModuleRights(() -> {
            records.getObject().set(LIST, list.id(), Map.of("startsOn", first), "first day from " + r.text("number"));
            lists.takeIntoUse(records.getObject().lock(LIST, list.id()));
            return null;
        });
        records.getObject().set(CHANGE, r.id(), Map.of("state", "DONE", "decidedOn", today), "approved, and the new version is taken into use");
    }

    // ---- what it touches

    /** @param before and after for one product, or null when it is not in that version; @param stock what is there and on its way */
    record PartChange(UUID item, String name, String unit, BigDecimal before, BigDecimal after, BigDecimal stock, BigDecimal incoming) {}
    record OpenOrder(UUID id, String number, String state, BigDecimal quantity, LocalDate due) {}
    record Above(UUID list, String name, String product) {}
    record Effect(String product, Integer before, int after, List<PartChange> parts, List<String> stepsGone, List<String> stepsNew, BigDecimal costBefore, BigDecimal costAfter, List<OpenOrder> orders, List<Above> usedIn) {}

    Effect effect(UUID id) {
        var r = records.getObject().get(CHANGE, id);
        var next = db.fetchSingle("SELECT l.id, l.item_id, l.edition, i.name, l.makes FROM manufacturing.material_list l JOIN catalogue.item i ON i.id = l.item_id WHERE l.id = ?::uuid", r.link("listId"));
        // The version before this one that was in use. It stays the right one to compare with after the change is done.
        var old = db.fetchOne("SELECT id, edition FROM manufacturing.material_list WHERE item_id = ?::uuid AND edition < ? AND state <> 'DRAFT' ORDER BY edition DESC LIMIT 1", next.get(1), next.get(2));
        var before = old == null ? Map.<UUID, BigDecimal>of() : each(old.get(0, UUID.class));
        var after = each(next.get(0, UUID.class));
        var all = new TreeSet<>(before.keySet());
        all.addAll(after.keySet());
        var parts = new ArrayList<PartChange>();
        for (var item : all) {
            var a = before.get(item);
            var b = after.get(item);
            if (a != null && b != null && a.compareTo(b) == 0) continue;
            var i = db.fetchSingle("SELECT i.name, u.symbol, (SELECT coalesce(sum(s.quantity), 0) FROM inventory.stock s WHERE s.item_id = i.id) FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.id = ?::uuid", item);
            var incoming = goods.getObject().level(item, null).incoming();
            parts.add(new PartChange(item, i.get(0, String.class), i.get(1, String.class), a, b, i.get(2, BigDecimal.class), incoming));
        }
        parts.sort(java.util.Comparator.comparing(PartChange::name));
        var stepsBefore = old == null ? List.<String>of() : lists.steps(old.get(0, UUID.class)).stream().map(MaterialLists.Step::name).toList();
        var stepsAfter = lists.steps(next.get(0, UUID.class)).stream().map(MaterialLists.Step::name).toList();
        boolean money = Actor.current().can(ManufacturingTypes.COSTS);
        var orders = !Actor.current().can(ORDER + ".view") ? List.<OpenOrder>of() : db.fetch("SELECT id, number, state, quantity, due_on FROM manufacturing.production_order WHERE item_id = ?::uuid AND state IN ('PLANNED', 'RELEASED', 'DOING') AND archived_at IS NULL AND kind = 'MAKE' ORDER BY due_on, id LIMIT 100", next.get(1))
                .map(o -> new OpenOrder(o.get(0, UUID.class), o.get(1, String.class), o.get(2, String.class), o.get(3, BigDecimal.class), o.get(4, LocalDate.class)));
        var usedIn = db.fetch("SELECT l.id, l.name, i.name FROM manufacturing.material_list l JOIN catalogue.item i ON i.id = l.item_id WHERE l.state = 'ACTIVE' AND l.archived_at IS NULL AND EXISTS (SELECT 1 FROM manufacturing.material_line m WHERE m.parent_id = l.id AND m.item_id = ?::uuid) ORDER BY i.name LIMIT 100", next.get(1))
                .map(l -> new Above(l.get(0, UUID.class), l.get(1, String.class), l.get(2, String.class)));
        return new Effect(next.get(3, String.class), old == null ? null : old.get(1, Integer.class), next.get(2, Integer.class), parts, stepsBefore.stream().filter(s -> !stepsAfter.contains(s)).toList(), stepsAfter.stream().filter(s -> !stepsBefore.contains(s)).toList(),
                !money || old == null ? null : one(old.get(0, UUID.class)), money ? one(next.get(0, UUID.class)) : null, orders, usedIn);
    }

    /** What one product costs when a usual lot is made. */
    private BigDecimal one(UUID list) { return lists.cost(list, db.fetchSingle("SELECT makes FROM manufacturing.material_list WHERE id = ?::uuid", list).get(0, BigDecimal.class)).each(); }

    private Map<UUID, BigDecimal> each(UUID list) {
        var makes = db.fetchSingle("SELECT makes FROM manufacturing.material_list WHERE id = ?::uuid", list).get(0, BigDecimal.class);
        var all = new HashMap<UUID, BigDecimal>();
        for (var need : lists.needs(list, makes)) all.merge(need.item(), need.quantity(), BigDecimal::add);
        all.replaceAll((item, quantity) -> quantity.divide(makes, 6, RoundingMode.HALF_UP).stripTrailingZeros());
        return all;
    }

    @RestController
    static class Web {

        private final EngineeringChanges changes;

        Web(EngineeringChanges changes) { this.changes = changes; }

        @GetMapping("/api/manufacturing/changes/{id}/effect")
        @Transactional
        public Effect effect(@PathVariable UUID id) { return changes.effect(id); }
    }
}
