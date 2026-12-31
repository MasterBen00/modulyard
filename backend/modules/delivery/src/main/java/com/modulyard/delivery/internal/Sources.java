package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.JOB;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.CashOnDelivery;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.RecordScope;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Jobs for papers of other modules: stock deliveries, stock transfers, sales orders and returns.
 * Those modules may not be there, so they are known only by the names of their records and fields.
 */
@Component
class Sources {

    static final String STOCK = "inventory.delivery", TRANSFER = "inventory.transfer", ORDER = "sales.order", RETURN = "sales.return";
    private static final List<String> TYPES = List.of(STOCK, TRANSFER, ORDER, RETURN);

    /** What the person fills in themselves. Everything may be left out. */
    record Ask(LocalDate date, Integer parcels, BigDecimal weight, BigDecimal cashDue) {}
    record Known(UUID id, String number, String state, LocalDate date, String driver, String shipment, List<String> proof) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<RecordType> types;
    private final Settings settings;
    private final JobRules rules;
    private final Company.Current companies;
    private final ObjectProvider<CashOnDelivery> cash;

    Sources(DSLContext db, ObjectProvider<Records> records, ObjectProvider<RecordType> types, Settings settings, JobRules rules, Company.Current companies, ObjectProvider<CashOnDelivery> cash) {
        this.cash = cash;
        this.db = db;
        this.records = records;
        this.types = types;
        this.settings = settings;
        this.rules = rules;
        this.companies = companies;
    }

    private boolean here(String type) { return TYPES.contains(type) && types.stream().anyMatch(t -> t.key().equals(type)); }

    private boolean on(String module) { return db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND ? = ANY(modules_off) LIMIT 1", module) == null; }

    List<Known> jobs(String type, UUID id) {
        if (!here(type)) throw Problem.notFound();
        records.getObject().get(type, id);
        var actor = Actor.current();
        var jobScope = RecordScope.forOwner("j", actor.require(JOB + ".view"), actor.userId());
        var shipments = type.equals(ORDER) && here(STOCK) ? shipments(id) : Map.<UUID, String>of();
        var params = new ArrayList<Object>(List.of(type, id, STOCK, shipments.keySet().toArray(UUID[]::new)));
        params.addAll(jobScope.parameters());
        return db.resultQuery("""
                SELECT j.id, j.number, j.state, j.date, d.name, j.source_id,
                       ARRAY(SELECT DISTINCT p.kind FROM delivery.proof p JOIN delivery.attempt a ON a.id = p.attempt_id
                             WHERE p.job_id = j.id AND a.result = 'DONE' ORDER BY p.kind)
                  FROM delivery.job j LEFT JOIN delivery.driver d ON d.id = j.driver_id
                 WHERE ((j.source_type = ? AND j.source_id = ?::uuid) OR (j.source_type = ? AND j.source_id = ANY(?::uuid[])))
                   AND j.archived_at IS NULL
                """ + jobScope.sql() + " ORDER BY j.date, j.id", params.toArray()).fetch(r -> new Known(r.get(0, UUID.class), r.get(1, String.class),
                r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, String.class), shipments.get(r.get(5, UUID.class)), Arrays.asList(r.get(6, String[].class))));
    }

    private Map<UUID, String> shipments(UUID order) {
        var actor = Actor.current();
        var allowed = actor.scopeOf(STOCK + ".view").orElse(null);
        if (allowed == null) return Map.of();
        var scope = RecordScope.forOwner("d", allowed, actor.userId());
        var params = new ArrayList<Object>(List.of(order, ORDER, STOCK));
        params.addAll(scope.parameters());
        return db.fetch("""
                SELECT DISTINCT d.id, d.number FROM accounting.order_link l JOIN inventory.delivery d ON d.id = l.document_id
                 WHERE l.order_id = ?::uuid AND l.order_type = ? AND l.document_type = ? AND l.way = 'MOVED'
                   AND l.state <> 'CANCELLED' AND d.archived_at IS NULL
                """ + scope.sql(), params.toArray()).intoMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
    }

    /** For a person who may see the paper and add jobs. */
    UUID make(String type, UUID id, Ask ask) {
        if (!here(type)) throw Problem.notFound();
        Actor.current().require(JOB + ".create");
        records.getObject().get(type, id);
        return Actor.withModuleRights(() -> {
            var source = records.getObject().lock(type, id);
            var known = live(type, id);
            if (known != null) throw Problem.conflict("There is a job for this already: " + known.get(1) + ".");
            if (List.of("CANCELLED", "DRAFT", "HELD").contains(String.valueOf(source.get("state")))) throw Problem.conflict("This is not ready to deliver: " + (source.is("state", "CANCELLED") ? "it was cancelled." : "it is not confirmed yet."));
            return save(type, source, ask);
        });
    }

    private org.jooq.Record live(String type, UUID id) { return db.fetchOne("SELECT id, number FROM delivery.job WHERE source_type = ? AND source_id = ?::uuid AND state NOT IN ('CANCELLED', 'RETURNED') AND archived_at IS NULL", type, id); }

    private UUID save(String type, Rec s, Ask ask) {
        var today = companies.get().today();
        var values = new HashMap<String, Object>(Map.of("kind", type.equals(RETURN) ? "COLLECT" : type.equals(TRANSFER) ? "TRANSFER" : "DELIVER", "sourceNumber", s.text("number")));
        var date = type.equals(ORDER) ? s.date("promisedOn") : type.equals(STOCK) ? s.date("expectedOn") : null;
        values.put("date", ask.date() != null ? ask.date() : date == null || date.isBefore(today) ? today : date);
        values.put("parcels", ask.parcels() == null ? 1 : ask.parcels());
        values.put("weight", ask.weight());
        values.put("cashDue", ask.cashDue() != null ? ask.cashDue() : List.of(ORDER, STOCK).contains(type) ? cash.stream().map(c -> c.due(type, s.id())).reduce(BigDecimal.ZERO, BigDecimal::add) : BigDecimal.ZERO);
        values.put("goods", s.lines("lines").stream().map(l -> (l.get("quantity") instanceof BigDecimal q ? companies.get().number(q) + " × " : "") + (l.get("description") != null ? l.get("description") : l.getOrDefault("itemIdLabel", "goods"))).limit(40).collect(Collectors.joining("\n")));
        if (type.equals(TRANSFER)) {
            values.put("recipient", s.labels().get("toId"));
            var warehouse = records.getObject().get("inventory.warehouse", records.getObject().get("inventory.location", s.link("toId")).link("warehouseId"));
            values.put("address", warehouse.get("address") == null ? s.labels().get("toId") : warehouse.text("address"));
        } else {
            values.put("contactId", s.link("contactId"));
            if (s.get("address") != null) values.put("address", s.text("address"));
            if (type.equals(ORDER)) values.put("goodsValue", s.number("total"));
            if (!values.containsKey("address") && JobRules.address(records.getObject().get(Contacts.CONTACT, s.link("contactId"))) == null) throw Problem.invalid("There is no address on this paper or on the contact. Add one first.");
        }
        var id = records.getObject().make(JOB, values);
        db.execute("UPDATE delivery.job SET source_type = ?, source_id = ?::uuid WHERE id = ?::uuid", type, s.id(), id);
        return id;
    }

    /** Only when the company switched it on. A paper without an address gives no job, as it must not stop the other module. */
    @EventListener
    void changed(RecordChanged change) {
        if (!TYPES.contains(change.type()) || change.created()) return;
        if (change.type().equals(STOCK) && change.action().equals("split for another warehouse") && on("delivery") && live(STOCK, change.id()) != null) {
            throw Problem.conflict("Cancel the dispatch job for this delivery before splitting its quantities.");
        }
        var cancelled = List.of("cancelled", "archived").contains(change.action());
        if (!cancelled && (!settings.get().autoJobs() || !change.type().equals(here(STOCK) && on("inventory") ? STOCK : ORDER))) return;
        if (!on("delivery")) return;
        Actor.withModuleRights(() -> {
            var s = records.getObject().get(change.type(), change.id());
            var known = live(change.type(), s.id());
            if (known != null) {
                if (!cancelled || !s.is("state", "CANCELLED")) return null;
                var job = records.getObject().lock(JOB, known.get(0, UUID.class));
                // Once the driver has it, people have to decide.
                if (List.of("NEW", "PLANNED").contains(job.text("state")) && rules.withDriver(job.id()) == null) rules.cancel(job, "Cancelled, because " + s.text("number") + " was cancelled.");
                return null;
            }
            boolean ready = change.type().equals(STOCK) ? s.is("state", "DONE") && s.is("kind", "CUSTOMER") : s.is("state", "CONFIRMED");
            if (cancelled || !ready || db.fetchOne("SELECT 1 FROM delivery.job WHERE source_type = ? AND source_id = ?::uuid LIMIT 1", change.type(), s.id()) != null) return null;
            if (s.get("address") == null && JobRules.address(records.getObject().get(Contacts.CONTACT, s.link("contactId"))) == null) return null;
            // Two at the same moment: the second one waits here and then finds the first.
            records.getObject().lock(change.type(), s.id());
            if (live(change.type(), s.id()) == null) save(change.type(), s, new Ask(null, null, null, null));
            return null;
        });
    }
}
