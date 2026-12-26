package com.modulyard.inventory.internal;

import static com.modulyard.inventory.Inventory.DELIVERY;
import static com.modulyard.inventory.Inventory.RECEIPT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Receiving and picking on a phone that loses its connection: everything needed at once, and one call for what was done. */
@RestController
@RequestMapping("/api/inventory/offline")
class OfflineStock {

    private static final int MOST = 100, MOST_LOTS = 5_000;

    record Place(String place, String item, String lot, BigDecimal quantity, String unit) {}
    /** @param done what is received or picked so far */
    record Line(UUID itemId, String itemName, UUID unitId, String unitName, BigDecimal quantity, BigDecimal done, List<String> lots) {}
    record Doc(UUID id, String type, String number, String who, String order, String date, boolean mayFinish, List<Line> lines, List<Place> places) {}
    record Phone(List<Doc> docs, List<StockController.Code> codes) {}
    /** @param before what the phone knew before, to notice the work of somebody else */
    record Did(UUID itemId, BigDecimal before, BigDecimal done, List<String> lots) {}
    record Work(List<Did> lines, Boolean finish) {}

    private final DSLContext db;
    private final Records records;
    private final StockController stock;

    OfflineStock(DSLContext db, Records records, StockController stock) {
        this.db = db;
        this.records = records;
        this.stock = stock;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Phone all() {
        Actor.current().require(InventoryTypes.SEE);
        var docs = new ArrayList<Doc>();
        for (var one : List.of(List.of(RECEIPT, "WAITING"), List.of(DELIVERY, "READY"))) {
            var type = one.get(0);
            if (!Actor.current().can(type + ".edit")) continue;
            var found = records.find(type, new Records.Query(null, List.of(new Records.Filter("state", "is", one.get(1))), "date", false, 0, MOST));
            for (var row : found.rows()) docs.add(doc(type, records.get(type, row.id())));
        }
        var items = new LinkedHashSet<UUID>();
        for (var d : docs) for (var l : d.lines()) items.add(l.itemId());
        var known = new HashMap<UUID, StockController.Scanned>();
        var codes = new ArrayList<>(stock.codesOf(List.copyOf(items), known));
        // A number that two items share says nothing by itself.
        for (var r : db.fetch("""
                SELECT min(b.number), (array_agg(b.item_id))[1] FROM inventory.lot b WHERE b.item_id = ANY(?::uuid[]) AND EXISTS (SELECT 1 FROM inventory.stock s WHERE s.lot_id = b.id AND s.quantity > 0)
                 GROUP BY lower(b.number) HAVING count(*) = 1 LIMIT ?""", items.toArray(UUID[]::new), MOST_LOTS)) {
            var i = known.get(r.get(1, UUID.class));
            codes.add(new StockController.Code(r.get(0, String.class), new StockController.Scanned("LOT", i.item(), i.itemName(), i.unit(), i.unitName(), BigDecimal.ONE, r.get(0, String.class), i.tracking(), null, null)));
        }
        return new Phone(docs, codes);
    }

    private Doc doc(String type, Rec r) {
        var lines = new ArrayList<Line>();
        for (var l : r.lines("lines")) {
            var item = (UUID) l.get("itemId");
            var unit = (UUID) l.get("unitId");
            var names = db.fetchSingle("SELECT (SELECT name FROM catalogue.item WHERE id = ?::uuid), (SELECT name FROM catalogue.unit WHERE id = ?::uuid)", item, unit);
            lines.add(new Line(item, names.get(0, String.class), unit, names.get(1, String.class), (BigDecimal) l.get("quantity"), done(type, l), lots(l)));
        }
        var places = !type.equals(DELIVERY) ? List.<Place>of() : db.fetch("""
                SELECT p.name, i.name, b.number, v.quantity, u.name FROM inventory.reservation v JOIN inventory.stock s ON s.id = v.stock_id JOIN inventory.location p ON p.id = s.location_id JOIN catalogue.item i ON i.id = s.item_id
                  JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN inventory.lot b ON b.id = s.lot_id WHERE v.delivery_id = ?::uuid ORDER BY p.name, i.name, b.number""", r.id())
                .map(p -> new Place(p.get(0, String.class), p.get(1, String.class), p.get(2, String.class), p.get(3, BigDecimal.class), p.get(4, String.class)));
        var contact = r.link("contactId");
        var who = contact == null ? null : db.fetchSingle("SELECT (SELECT name FROM contacts.contact WHERE id = ?::uuid)", contact).get(0, String.class);
        return new Doc(r.id(), type, r.text("number"), who, r.text("orderNumber"), String.valueOf(r.date("date")), Actor.current().can(type + ".post"), lines, places);
    }

    private static String field(String type) { return type.equals(RECEIPT) ? "received" : "picked"; }

    private static BigDecimal done(String type, Map<String, Object> line) { return line.get(field(type)) instanceof BigDecimal b ? b : BigDecimal.ZERO; }

    private static List<String> lots(Map<String, Object> line) {
        return line.get("lots") instanceof java.util.Collection<?> c ? c.stream().map(String::valueOf).toList() : line.get("lots") instanceof Object[] a ? java.util.Arrays.stream(a).map(String::valueOf).toList() : List.of();
    }

    /** Safe to send again when the answer got lost. */
    @PostMapping("/{type}/{id}")
    @Transactional
    public void did(@PathVariable String type, @PathVariable UUID id, @RequestBody Work work) {
        if (!type.equals(RECEIPT) && !type.equals(DELIVERY)) throw Problem.notFound();
        Actor.current().require(type + ".edit");
        records.get(type, id);
        var doc = records.lock(type, id);
        boolean finish = Boolean.TRUE.equals(work.finish());
        if (work.lines() == null) throw Problem.invalid("Nothing was sent.");
        for (var l : work.lines()) if (l.itemId() == null || l.done() == null || l.done().signum() < 0) throw Problem.invalid("A line is not complete.");
        var state = doc.text("state");
        if (state.equals("DONE") && finish && sums(type, doc.lines("lines")).equals(sums(work.lines()))) return;
        if (state.equals("DONE") || state.equals("CANCELLED") || doc.archived()) throw Problem.conflict(state.equals("DONE") ? "Somebody else finished this in the meantime. Compare it with what you did." : "This was cancelled in the meantime.");
        var lines = new ArrayList<Map<String, Object>>();
        var now = doc.lines("lines");
        boolean same = now.size() == work.lines().size();
        for (int i = 0; same && i < now.size(); i++) same = now.get(i).get("itemId").equals(work.lines().get(i).itemId());
        if (!same) throw Problem.conflict("The list of goods was changed in the meantime. Leave this out, and do it again with the new list.");
        for (int i = 0; i < now.size(); i++) {
            var line = new HashMap<>(now.get(i));
            var mine = work.lines().get(i);
            var theirs = done(type, line);
            if (theirs.compareTo(mine.before() == null ? BigDecimal.ZERO : mine.before()) != 0 && theirs.compareTo(mine.done()) != 0) throw Problem.conflict("Somebody else worked on this in the meantime. Leave this out, and look at what is there now.");
            line.put(field(type), mine.done());
            line.put("lots", mine.lots() == null ? List.of() : mine.lots());
            lines.add(line);
        }
        records.change(type, id, doc.version(), Map.of("lines", lines));
        if (finish) records.act(type, id, type.equals(RECEIPT) ? "receive" : "deliver");
    }

    private static Map<UUID, BigDecimal> sums(String type, List<Map<String, Object>> lines) {
        var all = new HashMap<UUID, BigDecimal>();
        for (var l : lines) if (done(type, l).signum() > 0) all.merge((UUID) l.get("itemId"), done(type, l).stripTrailingZeros(), (a, b) -> a.add(b).stripTrailingZeros());
        return all;
    }

    private static Map<UUID, BigDecimal> sums(List<Did> lines) {
        var all = new HashMap<UUID, BigDecimal>();
        for (var l : lines) if (l.done().signum() > 0) all.merge(l.itemId(), l.done().stripTrailingZeros(), (a, b) -> a.add(b).stripTrailingZeros());
        return all;
    }
}
