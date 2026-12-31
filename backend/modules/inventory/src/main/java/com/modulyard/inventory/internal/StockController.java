package com.modulyard.inventory.internal;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.inventory.Inventory;
import com.modulyard.inventory.Stock;
import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.records.RecordScope;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Stock settings, what the panel beside an item shows, and what a scanned code means. */
@RestController
@RequestMapping("/api/inventory")
class StockController {

    record Settings(String costMethod, boolean allowNegative, boolean started) {}
    record Change(String costMethod, boolean allowNegative) {}
    record Expected(int version, LocalDate expectedOn) {}
    record AtWarehouse(UUID id, String name, Stock.Level level) {}
    /** @param quantity in the item's own unit; @param promised how much of it is reserved, for deliveries */
    record Waiting(String type, UUID id, String title, String contact, LocalDate date, BigDecimal quantity, BigDecimal promised) {}
    /** @param cost what one costs, and value, only for people who may see it */
    record ItemStock(String unit, Stock.Level level, List<AtWarehouse> warehouses, List<Waiting> outgoing, List<Waiting> incoming, BigDecimal cost, BigDecimal value) {}
    record Scanned(String kind, UUID item, String itemName, UUID unit, String unitName, BigDecimal quantity, String lot, String tracking, UUID location, String locationName) {}
    record Code(String code, Scanned scanned) {}

    private final DSLContext db;
    private final Stock stock;
    private final StockBook book;
    private final ItemLookup items;
    private final History history;
    private final Records records;
    private final Recalls recalls;
    private final StockDocuments documents;

    StockController(DSLContext db, Stock stock, StockBook book, ItemLookup items, History history, Records records, Recalls recalls, StockDocuments documents) {
        this.db = db;
        this.stock = stock;
        this.book = book;
        this.items = items;
        this.history = history;
        this.records = records;
        this.recalls = recalls;
        this.documents = documents;
    }

    @PostMapping("/transfers/{id}/expected")
    @Transactional
    public void expected(@PathVariable UUID id, @RequestBody Expected change) {
        var actor = Actor.current();
        var scope = RecordScope.forOwner("t", actor.require(Inventory.TRANSFER + ".edit"), actor.userId());
        var args = new ArrayList<Object>(List.of(id));
        args.addAll(scope.parameters());
        if (db.fetchOne("SELECT 1 FROM inventory.transfer t WHERE t.id = ?::uuid" + scope.sql() + " LIMIT 1", args.toArray()) == null)
            throw Problem.notAllowed("You do not have permission to change this transfer.");
        var transfer = records.lock(Inventory.TRANSFER, id);
        if (!transfer.is("state", "SENT") || transfer.archived() || transfer.version() != change.version())
            throw Problem.conflict("Reload the transfer before changing its arrival date.");
        if (change.expectedOn() == null || change.expectedOn().isBefore(transfer.date("date")))
            throw Problem.invalidField("expectedOn", "Choose an arrival on or after the transfer date.");
        if (!change.expectedOn().equals(transfer.date("expectedOn")))
            records.set(Inventory.TRANSFER, id, Map.of("expectedOn", change.expectedOn()), "expected arrival changed");
    }

    /** @param promised and picked in the item's own unit */
    record ShareRow(UUID id, String order, String contact, LocalDate date, boolean urgent, BigDecimal quantity, BigDecimal promised, BigDecimal picked) {}
    /** @param free what can be divided: free stock and what these deliveries have now */
    record SharePlace(UUID id, String name, BigDecimal free, List<ShareRow> rows) {}
    record Sharing(String name, String unit, int decimals, List<SharePlace> places) {}
    record ShareAsk(UUID warehouse, List<StockDocuments.Share> shares) {}

    /** Who waits for an item, and how much there is to divide. */
    @GetMapping("/items/{id}/share")
    @Transactional(readOnly = true)
    public Sharing sharing(@PathVariable UUID id) {
        Actor.current().require(Inventory.DELIVERY + ".reserve");
        var item = items.get(id);
        var unit = db.fetchSingle("SELECT symbol, decimals FROM catalogue.unit WHERE id = ?::uuid", item.unit());
        var places = new java.util.ArrayList<SharePlace>();
        for (var w : db.fetch("SELECT id, name FROM inventory.warehouse ORDER BY name")) {
            var rows = db.fetch("""
                    SELECT d.id, d.order_number, c.name, d.date, d.urgent, sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)), sum((SELECT coalesce(sum(r.quantity), 0) FROM inventory.reservation r WHERE r.line_id = l.id)),
                           sum(coalesce(inventory.in_own_unit(l.item_id, l.unit_id, l.picked), 0))
                      FROM inventory.delivery_line l JOIN inventory.delivery d ON d.id = l.parent_id LEFT JOIN contacts.contact c ON c.id = d.contact_id
                     WHERE l.item_id = ?::uuid AND d.warehouse_id = ?::uuid AND d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL GROUP BY d.id, c.name ORDER BY d.urgent DESC, d.date, d.id LIMIT 200""", id, w.get(0, UUID.class))
                    .map(r -> new ShareRow(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, Boolean.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class)));
            if (!rows.isEmpty()) places.add(new SharePlace(w.get(0, UUID.class), w.get(1, String.class), stock.level(id, w.get(0, UUID.class)).available().max(BigDecimal.ZERO).add(rows.stream().map(ShareRow::promised).reduce(BigDecimal.ZERO, BigDecimal::add)), rows));
        }
        return new Sharing(item.name(), unit.get(0, String.class), unit.get(1, Integer.class), places);
    }

    @PutMapping("/items/{id}/share")
    @Transactional
    public void share(@PathVariable UUID id, @RequestBody ShareAsk ask) {
        Actor.current().require(Inventory.DELIVERY + ".reserve");
        if (ask.warehouse() == null || ask.shares() == null || ask.shares().isEmpty() || ask.shares().stream().anyMatch(s -> s.delivery() == null || s.quantity() == null || s.quantity().signum() < 0)) throw Problem.invalid("Enter 0 or more for each delivery.");
        int decimals = db.fetchSingle("SELECT decimals FROM catalogue.unit WHERE id = ?::uuid", items.get(id).unit()).get(0, Integer.class);
        if (ask.shares().stream().anyMatch(s -> s.quantity().stripTrailingZeros().scale() > decimals)) throw Problem.invalid(decimals == 0 ? "Enter whole numbers." : "Enter at most " + decimals + " digits after the point.");
        documents.share(id, ask.warehouse(), ask.shares());
    }

    record WarehouseChange(UUID warehouse, Integer version) {}

    @PutMapping("/deliveries/{id}/warehouse")
    @Transactional
    public void changeDeliveryWarehouse(@PathVariable UUID id, @RequestBody WarehouseChange change) {
        var warehouse = destination(change.warehouse(), change.version());
        documents.changeWarehouse(records.lock(Inventory.DELIVERY, id), warehouse, change.version());
    }

    record SplitAsk(UUID warehouse, Integer version, Map<UUID, BigDecimal> quantities) {}
    record SplitMade(UUID id) {}

    @PostMapping("/deliveries/{id}/split")
    @Transactional
    public SplitMade splitDelivery(@PathVariable UUID id, @RequestBody SplitAsk ask) {
        Actor.current().require(Inventory.DELIVERY + ".create");
        var warehouse = destination(ask.warehouse(), ask.version());
        return new SplitMade(documents.splitDelivery(records.lock(Inventory.DELIVERY, id), warehouse, ask.version(), ask.quantities()));
    }

    private UUID destination(UUID id, Integer version) {
        var actor = Actor.current();
        actor.require(Inventory.DELIVERY + ".edit");
        actor.require(Inventory.DELIVERY + ".reserve");
        if (id == null || version == null) throw Problem.invalid("Choose a warehouse and reload the delivery if it has changed.");
        var warehouse = records.get(Inventory.WAREHOUSE, id);
        if (warehouse.archived()) throw Problem.invalid("This warehouse is archived. Choose another one.");
        return warehouse.id();
    }

    record Message(String message) {}

    @GetMapping("/lots/{id}/recall")
    public Recalls.Overview recall(@PathVariable UUID id) { return recalls.overview(id); }

    @PostMapping("/lots/{id}/hold-made-with-it")
    public java.util.Map<String, Integer> holdAll(@PathVariable UUID id) { return java.util.Map.of("held", recalls.holdAll(id)); }

    @PostMapping("/lots/{id}/tell")
    public java.util.Map<String, Integer> tell(@PathVariable UUID id, @RequestBody Message told) { return java.util.Map.of("sent", recalls.tell(id, told.message())); }

    private boolean started() {
        return db.fetchSingle("SELECT EXISTS (SELECT 1 FROM inventory.move)").get(0, Boolean.class);
    }

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public Settings settings() {
        Actor.current().require(InventoryTypes.SETTINGS);
        var now = book.settings();
        return new Settings(now.fifo() ? "FIFO" : "AVERAGE", now.allowNegative(), started());
    }

    @PutMapping("/settings")
    @Transactional
    public void change(@RequestBody Change change) {
        var actor = Actor.current();
        actor.require(InventoryTypes.SETTINGS);
        if (change.costMethod() == null || !List.of("AVERAGE", "FIFO").contains(change.costMethod())) throw Problem.invalidField("costMethod", "Choose one from the list.");
        if (started() && !change.costMethod().equals(settings().costMethod())) throw Problem.invalidField("costMethod", "Goods have moved already, so this stays as it is.");
        db.execute("INSERT INTO inventory.settings (company_id, cost_method, allow_negative) VALUES (?::uuid, ?, ?) ON CONFLICT (company_id) DO UPDATE SET cost_method = excluded.cost_method, allow_negative = excluded.allow_negative",
                actor.companyId(), change.costMethod(), change.allowNegative());
        history.add("company", actor.companyId(), "changed stock settings");
    }

    @GetMapping("/items/{id}")
    @Transactional(readOnly = true)
    public ItemStock item(@PathVariable UUID id) {
        var actor = Actor.current();
        actor.require(InventoryTypes.SEE);
        var item = items.get(id);
        var unit = db.fetchSingle("SELECT symbol FROM catalogue.unit WHERE id = ?::uuid", item.unit()).get(0, String.class);
        var places = db.fetch("SELECT id, name FROM inventory.warehouse ORDER BY name").map(r -> new AtWarehouse(r.get(0, UUID.class), r.get(1, String.class), stock.level(id, r.get(0, UUID.class))));
        List<Waiting> out = new java.util.ArrayList<>(db.fetch("""
                SELECT d.id, d.order_number, c.name, d.date, sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)), sum((SELECT coalesce(sum(r.quantity), 0) FROM inventory.reservation r WHERE r.line_id = l.id))
                  FROM inventory.delivery_line l JOIN inventory.delivery d ON d.id = l.parent_id JOIN contacts.contact c ON c.id = d.contact_id
                 WHERE l.item_id = ?::uuid AND d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL GROUP BY d.id, c.name ORDER BY d.urgent DESC, d.date, d.id LIMIT 50""", id)
                .map(r -> new Waiting(Inventory.DELIVERY, r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class))));
        // What other modules keep, such as production orders, is known by its number only.
        out.addAll(db.fetch("""
                SELECT r.holder_type, r.holder_id, r.holder_number, min((r.at AT TIME ZONE 'UTC')::date), sum(r.quantity) FROM inventory.reservation r JOIN inventory.stock s ON s.id = r.stock_id
                 WHERE s.item_id = ?::uuid AND r.holder_id IS NOT NULL GROUP BY r.holder_type, r.holder_id, r.holder_number ORDER BY 4, 2 LIMIT 50""", id)
                .map(r -> new Waiting(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class), null, r.get(3, LocalDate.class), r.get(4, BigDecimal.class), r.get(4, BigDecimal.class))));
        var in = db.fetch("""
                SELECT r.id, r.order_number, c.name, r.date, sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)), 'inventory.receipt' FROM inventory.receipt_line l JOIN inventory.receipt r ON r.id = l.parent_id LEFT JOIN contacts.contact c ON c.id = r.contact_id
                 WHERE l.item_id = ?::uuid AND r.state = 'WAITING' AND r.archived_at IS NULL GROUP BY r.id, c.name
                UNION ALL SELECT t.id, t.number, NULL, t.date, sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)), 'inventory.transfer' FROM inventory.transfer_line l JOIN inventory.transfer t ON t.id = l.parent_id
                 WHERE l.item_id = ?::uuid AND t.state = 'SENT' GROUP BY t.id ORDER BY 4, 1 LIMIT 50""", id, id)
                .map(r -> new Waiting(r.get(5, String.class), r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, BigDecimal.class), null));
        boolean seesValue = actor.can(InventoryTypes.REPORTS);
        var worth = seesValue ? db.fetchOne("SELECT quantity, value FROM inventory.item_value WHERE item_id = ?::uuid", id) : null;
        return new ItemStock(unit, stock.level(id, null), places, out, in, worth == null || worth.get(0, BigDecimal.class).signum() <= 0 ? null : worth.get(1, BigDecimal.class).divide(worth.get(0, BigDecimal.class), 4, java.math.RoundingMode.HALF_UP).stripTrailingZeros(),
                worth == null ? null : worth.get(1, BigDecimal.class));
    }

    /** A code may be on a shelf, on an item or pack, or be a batch or serial number. */
    @GetMapping("/scan")
    @Transactional(readOnly = true)
    public Scanned scan(@RequestParam String code) {
        Actor.current().require(InventoryTypes.SEE);
        var place = db.fetchOne("SELECT id, name FROM inventory.location WHERE barcode = ? AND archived_at IS NULL", code.strip());
        if (place != null) return new Scanned("PLACE", null, null, null, null, null, null, null, place.get(0, UUID.class), place.get(1, String.class));
        var pack = items.byBarcode(code.strip());
        if (pack.isPresent()) return item("ITEM", pack.get().item(), pack.get().unit(), pack.get().quantity(), null);
        var byCode = db.fetch("SELECT id, unit_id FROM catalogue.item WHERE lower(code) = lower(?) AND archived_at IS NULL LIMIT 2", code.strip());
        if (byCode.size() == 1) return item("ITEM", byCode.getFirst().get(0, UUID.class), byCode.getFirst().get(1, UUID.class), BigDecimal.ONE, null);
        var lots = db.fetch("SELECT b.item_id, i.unit_id, b.number FROM inventory.lot b JOIN catalogue.item i ON i.id = b.item_id WHERE lower(b.number) = lower(?) LIMIT 2", code.strip());
        if (lots.size() > 1) throw Problem.invalid("Several items have a batch with this number. Scan the item first.");
        if (lots.isEmpty()) throw Problem.invalid("Nothing here has the code " + code.strip() + ".");
        return item("LOT", lots.getFirst().get(0, UUID.class), lots.getFirst().get(1, UUID.class), BigDecimal.ONE, lots.getFirst().get(2, String.class));
    }

    /** Every code that can turn up in this count, so a phone can count where there is no connection. The first match wins, as in {@link #scan}. */
    @GetMapping("/counts/{id}/codes")
    @Transactional(readOnly = true)
    public List<Code> codes(@PathVariable UUID id) {
        Actor.current().require(InventoryTypes.SEE);
        records.get(Inventory.COUNT, id);
        var known = new HashMap<UUID, Scanned>();
        var found = new ArrayList<Code>();
        for (var r : db.fetch("SELECT barcode, id, name FROM inventory.location WHERE barcode IS NOT NULL AND archived_at IS NULL AND id IN (SELECT location_id FROM inventory.stock_count_line WHERE parent_id = ?::uuid)", id))
            found.add(new Code(r.get(0, String.class), new Scanned("PLACE", null, null, null, null, null, null, null, r.get(1, UUID.class), r.get(2, String.class))));
        found.addAll(codesOf(db.fetch("SELECT DISTINCT item_id FROM inventory.stock_count_line WHERE parent_id = ?::uuid", id).getValues(0, UUID.class), known));
        for (var r : db.fetch("SELECT DISTINCT lot, item_id FROM inventory.stock_count_line WHERE lot IS NOT NULL AND parent_id = ?::uuid", id)) {
            var one = known.get(r.get(1, UUID.class));
            found.add(new Code(r.get(0, String.class), new Scanned("LOT", one.item(), one.itemName(), one.unit(), one.unitName(), BigDecimal.ONE, r.get(0, String.class), one.tracking(), null, null)));
        }
        return found;
    }

    /** The barcodes and codes of these items. @param known is filled with each item as it is when its own code is scanned */
    List<Code> codesOf(List<UUID> wanted, java.util.Map<UUID, Scanned> known) {
        var found = new ArrayList<Code>();
        var ids = wanted.toArray(UUID[]::new);
        for (var r : db.fetch("SELECT id, unit_id FROM catalogue.item WHERE id = ANY(?::uuid[])", (Object) ids)) known.put(r.get(0, UUID.class), item("ITEM", r.get(0, UUID.class), r.get(1, UUID.class), BigDecimal.ONE, null));
        for (var r : db.fetch("SELECT b.code, b.item_id, b.unit_id, b.quantity, u.name FROM catalogue.barcode b JOIN catalogue.unit u ON u.id = b.unit_id WHERE b.item_id = ANY(?::uuid[])", (Object) ids)) {
            var one = known.get(r.get(1, UUID.class));
            found.add(new Code(r.get(0, String.class), new Scanned("ITEM", one.item(), one.itemName(), r.get(2, UUID.class), r.get(4, String.class), r.get(3, BigDecimal.class), null, one.tracking(), null, null)));
        }
        for (var r : db.fetch("SELECT code, id FROM catalogue.item WHERE code IS NOT NULL AND id = ANY(?::uuid[])", (Object) ids)) found.add(new Code(r.get(0, String.class), known.get(r.get(1, UUID.class))));
        return found;
    }

    private Scanned item(String kind, UUID item, UUID unit, BigDecimal quantity, String lot) {
        var info = items.get(item);
        if (!info.stocked()) throw Problem.invalid(info.name() + " is not counted in stock.");
        return new Scanned(kind, item, info.name(), unit, db.fetchSingle("SELECT name FROM catalogue.unit WHERE id = ?::uuid", unit).get(0, String.class), quantity, lot, book.tracking(item), null, null);
    }
}
