package com.modulyard.inventory.internal;

import static com.modulyard.inventory.Inventory.*;

import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.inventory.internal.StockBook.Row;
import com.modulyard.inventory.internal.StockBook.Side;
import com.modulyard.inventory.internal.StockBook.Work;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** What receipts, deliveries, transfers, adjustments and counts do. */
@Component
class StockDocuments {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final StockBook book;
    private final ItemLookup items;
    private final Numbers numbers;
    private final Company.Current companies;
    private final ApplicationEventPublisher events;

    StockDocuments(DSLContext db, ObjectProvider<Records> records, StockBook book, ItemLookup items, Numbers numbers, Company.Current companies, ApplicationEventPublisher events) {
        this.db = db;
        this.records = records;
        this.book = book;
        this.items = items;
        this.numbers = numbers;
        this.companies = companies;
        this.events = events;
    }

    // ---- places

    UUID mainPlace(UUID warehouse) {
        return db.fetchSingle("SELECT id FROM inventory.location WHERE warehouse_id = ?::uuid AND is_main", warehouse).get(0, UUID.class);
    }

    private UUID warehouseOf(UUID location) {
        return db.fetchSingle("SELECT warehouse_id FROM inventory.location WHERE id = ?::uuid", location).get(0, UUID.class);
    }

    private UUID branchOf(UUID warehouse) {
        return db.fetchSingle("SELECT branch_id FROM inventory.warehouse WHERE id = ?::uuid", warehouse).get(0, UUID.class);
    }

    /** A new business has one place to keep things, so nobody has to set that up first. */
    void defaultWarehouse(Draft draft, String field, boolean location) {
        if (draft.get(field) != null) return;
        var only = db.fetch("SELECT id FROM inventory.warehouse WHERE archived_at IS NULL LIMIT 2").getValues(0, UUID.class);
        if (only.size() == 1) draft.set(field, location ? mainPlace(only.getFirst()) : only.getFirst());
    }

    private void checkPlace(Draft draft, String field) {
        if (draft.get(field) != null && db.fetchSingle("SELECT kind <> 'STORAGE' FROM inventory.location WHERE id = ?::uuid", draft.get(field)).get(0, Boolean.class)) {
            draft.problem(field, "Goods only pass through here. Choose another place.");
        }
    }

    // ---- lines

    private static UUID item(Map<String, Object> line) { return (UUID) line.get("itemId"); }

    private BigDecimal ownUnit(Map<String, Object> line, BigDecimal quantity) {
        return quantity.multiply(items.pack(items.get(item(line)), (UUID) line.get("unitId")).quantity());
    }

    /** Always the goods first and a number after, so that two documents never wait for each other. */
    void hold(java.util.Collection<UUID> items) { book.lock(items); }

    private static List<UUID> itemsOf(Rec doc) {
        return doc.lines("lines").stream().map(StockDocuments::item).toList();
    }

    private static List<String> lots(Map<String, Object> line) {
        return line.get("lots") == null ? List.of() : Arrays.stream((String[]) line.get("lots")).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
    }

    private void start(Draft draft) {
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("date", companies.get().today());
        if (draft.lines("lines").isEmpty()) draft.problem("lines", "Add at least one line.");
    }

    private void checkLines(Draft draft, String... amounts) {
        var lines = draft.lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var place = "lines." + i + ".";
            if (item(line) == null) continue;
            var item = items.get(item(line));
            if (!item.stocked()) {
                draft.problem(place + "itemId", "This item is not counted in stock.");
                continue;
            }
            if (line.containsKey("unitId") && line.get("unitId") == null) line.put("unitId", item.unit());
            var digits = db.fetchSingle("SELECT coalesce(decimals, 0) FROM catalogue.unit WHERE id = ?::uuid", item.unit()).get(0, Integer.class);
            for (var name : amounts) {
                var amount = (BigDecimal) line.get(name);
                if (amount == null) continue;
                if (amount.signum() < 0 || (name.equals("quantity") && amount.signum() == 0)) draft.problem(place + name, "Enter an amount above zero.");
                else try {
                    if (ownUnit(line, amount).stripTrailingZeros().scale() > digits) draft.problem(place + name, digits == 0 ? "This is counted in whole numbers." : "Use at most " + digits + " digits after the point.");
                } catch (Problem wrongUnit) {
                    draft.problem(place + "unitId", wrongUnit.getMessage());
                }
            }
            if (line.get("lots") != null && !lots(line).isEmpty() && book.tracking(item.id()).equals("NONE")) draft.problem(place + "lots", "This item has no batches or serial numbers. Set that under Item rules first.");
        }
    }

    // ---- receipts

    void checkReceipt(Draft draft) {
        start(draft);
        draft.setIfEmpty("kind", "SUPPLIER");
        draft.setIfEmpty("state", "WAITING");
        defaultWarehouse(draft, "warehouseId", false);
        checkPlace(draft, "locationId");
        if (draft.get("contactId") == null && !draft.text("kind").equals("OPENING")) draft.problem("contactId", "Choose who it comes from.");
        if (draft.yes("theirs") && !draft.text("kind").equals("SUPPLIER")) draft.problem("theirs", "Only a supplier's goods can stay theirs.");
        if (draft.get("locationId") != null && draft.get("warehouseId") != null && !warehouseOf(draft.link("locationId")).equals(draft.get("warehouseId"))) draft.problem("locationId", "This place is in another warehouse.");
        checkLines(draft, "quantity", "received");
    }

    void receive(Rec asked) {
        var doc = today(RECEIPT, asked);
        var warehouse = doc.link("warehouseId");
        var place = doc.get("locationId") == null ? mainPlace(warehouse) : doc.link("locationId");
        book.lock(itemsOf(doc));
        var number = numbers.next("GRN", doc.date("date"), branchOf(warehouse));
        var work = book.start(RECEIPT, doc.id(), number, doc.date("date"), doc.link("contactId"), itemsOf(doc));
        var side = switch (doc.text("kind")) { case "CUSTOMER_RETURN" -> Side.SOLD; case "OPENING" -> Side.OPENING; default -> Side.RECEIVED; };
        var reason = switch (doc.text("kind")) { case "CUSTOMER_RETURN" -> "Returned by customer"; case "OPENING" -> "Opening stock"; default -> "Received"; };
        var owner = doc.yes("theirs") ? doc.link("contactId") : null;
        var lines = doc.lines("lines");
        boolean any = false;
        var values = new HashMap<UUID, Moved>();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var received = line.get("received") == null ? (BigDecimal) line.get("quantity") : (BigDecimal) line.get("received");
            if (received.signum() == 0) continue;
            any = true;
            var value = BigDecimal.ZERO;
            var quantity = ownUnit(line, received);
            var cost = line.get("cost") == null ? null : received.multiply((BigDecimal) line.get("cost"));
            var lots = lots(line);
            switch (book.tracking(item(line))) {
                case "SERIAL" -> {
                    if (BigDecimal.valueOf(lots.size()).compareTo(quantity) != 0) throw Problem.invalidField("lines." + i + ".lots", "Give " + quantity.stripTrailingZeros().toPlainString() + " different serial numbers. There are " + lots.size() + ".");
                    var left = cost == null ? null : cost.setScale(work.decimals, java.math.RoundingMode.HALF_UP);
                    for (int n = 0; n < lots.size(); n++) {
                        // The last one takes what rounding left over, so together they cost exactly what was paid.
                        var part = left == null ? null : left.divide(BigDecimal.valueOf(lots.size() - n), work.decimals, java.math.RoundingMode.HALF_UP);
                        if (part != null) left = left.subtract(part);
                        value = value.add(book.in(work, item(line), place, lot(item(line), lots.get(n), (LocalDate) line.get("expiresOn")), true, owner, BigDecimal.ONE, part, side, reason));
                    }
                }
                case "BATCH" -> {
                    if (lots.size() != 1) throw Problem.invalidField("lines." + i + ".lots", "Give one batch number. Use another line for another batch.");
                    value = book.in(work, item(line), place, lot(item(line), lots.getFirst(), (LocalDate) line.get("expiresOn")), false, owner, quantity, cost, side, reason);
                }
                default -> value = book.in(work, item(line), place, null, false, owner, quantity, cost, side, reason);
            }
            values.put((UUID) line.get("id"), new Moved(quantity, value));
        }
        if (!any) throw Problem.invalid("Nothing was received. Cancel this receipt instead.");
        var rest = rest(RECEIPT, doc, "received");
        records.getObject().set(RECEIPT, doc.id(), Map.of("number", number, "state", "DONE"), "received");
        book.finish(work, reason + (doc.get("contactId") == null ? "" : ", " + doc.labels().get("contactId")));
        tell(RECEIPT, doc, number, values, rest);
        reserveWaiting(warehouse, itemsOf(doc));
    }

    UUID lot(UUID item, String number, LocalDate expiresOn) {
        return db.fetchSingle("""
                INSERT INTO inventory.lot (company_id, item_id, number, expires_on) VALUES (?::uuid, ?::uuid, ?, ?::date)
                ON CONFLICT (company_id, item_id, lower(number)) DO UPDATE SET expires_on = coalesce(lot.expires_on, excluded.expires_on) RETURNING id
                """, Actor.current().requireCompany(), item, number, expiresOn).get(0, UUID.class);
    }

    private record Rest(UUID id, Map<UUID, UUID> lines) {}
    private record Moved(BigDecimal quantity, BigDecimal value) {}

    private void tell(String type, Rec doc, String number, Map<UUID, Moved> moved, Rest rest) {
        events.publishEvent(new Goods.Done(type, doc.id(), number, doc.date("date"), false, rest.id(), doc.lines("lines").stream().filter(l -> moved.containsKey(l.get("id")) || rest.lines().containsKey(l.get("id"))).map(l -> {
            var done = moved.getOrDefault(l.get("id"), new Moved(BigDecimal.ZERO, BigDecimal.ZERO));
            return new Goods.DoneLine((UUID) l.get("id"), item(l), done.quantity(), done.value(), rest.lines().get(l.get("id")));
        }).toList()));
    }

    /** Makes a new document for what did not come or did not fit, so it is not forgotten. */
    private Rest rest(String type, Rec doc, String doneField) {
        var left = new ArrayList<Map<String, Object>>();
        var from = new ArrayList<UUID>();
        if (!doc.yes("closeRest")) for (var line : doc.lines("lines")) {
            if (line.get(doneField) == null) continue;
            var missing = ((BigDecimal) line.get("quantity")).subtract((BigDecimal) line.get(doneField));
            if (missing.signum() <= 0) continue;
            var copy = new LinkedHashMap<String, Object>();
            for (var name : List.of("itemId", "unitId", "cost")) if (line.containsKey(name)) copy.put(name, line.get(name));
            copy.put("quantity", missing);
            left.add(copy);
            from.add((UUID) line.get("id"));
        }
        if (left.isEmpty()) return new Rest(null, Map.of());
        var values = new HashMap<String, Object>();
        for (var name : List.of("kind", "contactId", "date", "warehouseId", "locationId", "reference", "orderNumber", "theirs", "urgent", "address")) if (doc.values().containsKey(name)) values.put(name, doc.get(name));
        if (doc.get("expectedOn") != null) {
            var next = doc.date("expectedOn").isAfter(doc.date("date")) ? doc.date("expectedOn") : doc.date("date");
            values.put("date", next);
            values.put("expectedOn", next);
        }
        values.put("lines", left);
        values.put("note", "The rest of an earlier " + (type.equals(RECEIPT) ? "receipt" : "delivery"));
        return Actor.withModuleRights(() -> {
            var id = records.getObject().make(type, values);
            var made = records.getObject().get(type, id).lines("lines");
            var lines = new HashMap<UUID, UUID>();
            for (int i = 0; i < from.size(); i++) lines.put(from.get(i), (UUID) made.get(i).get("id"));
            return new Rest(id, lines);
        });
    }

    void cancel(String type, Rec doc) {
        if (type.equals(DELIVERY)) release(doc);
        records.getObject().set(type, doc.id(), Map.of("state", "CANCELLED"), "cancelled");
        events.publishEvent(new Goods.Done(type, doc.id(), doc.text("number"), doc.date("date"), true, null, List.of()));
    }

    // ---- deliveries

    void checkDelivery(Draft draft) {
        start(draft);
        draft.setIfEmpty("kind", "CUSTOMER");
        draft.setIfEmpty("state", "WAITING");
        defaultWarehouse(draft, "warehouseId", false);
        checkLines(draft, "quantity", "picked");
        if (!draft.isNew() && hasReservations(draft.before().id()) && (!sameNeeds(draft.before().lines("lines"), draft.lines("lines")) || !draft.before().get("warehouseId").equals(draft.get("warehouseId")))) {
            draft.problem("lines", "Goods are reserved for this. Release them before you change what is delivered.");
        }
    }

    private static boolean sameNeeds(List<Map<String, Object>> a, List<Map<String, Object>> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            for (var name : List.of("id", "itemId", "unitId")) if (!java.util.Objects.equals(a.get(i).get(name), b.get(i).get(name))) return false;
            if (((BigDecimal) a.get(i).get("quantity")).compareTo((BigDecimal) b.get(i).get("quantity")) != 0 || !lots(a.get(i)).equals(lots(b.get(i)))) return false;
        }
        return true;
    }

    private boolean hasReservations(UUID delivery) {
        return db.fetchSingle("SELECT EXISTS (SELECT 1 FROM inventory.reservation WHERE delivery_id = ?::uuid)", delivery).get(0, Boolean.class);
    }

    void reserve(Rec doc) {
        book.lock(itemsOf(doc));
        boolean all = reserveNow(doc);
        records.getObject().set(DELIVERY, doc.id(), Map.of("state", all ? "READY" : "WAITING", "reserving", !all), all ? "reserved" : "reserved in part");
    }

    /** Change the origin of an untouched delivery and replace its reservations as one transaction. */
    void changeWarehouse(Rec doc, UUID warehouse, int version) {
        requireOpenDelivery(doc);
        var from = doc.link("warehouseId");
        if (warehouse.equals(from)) return;
        requireUntouched(doc, version);
        release(doc);
        records.getObject().change(DELIVERY, doc.id(), version, Map.of("warehouseId", warehouse));
        reserveInFull(records.getObject().lock(DELIVERY, doc.id()));
        if (from != null) reserveWaiting(from, itemsOf(doc));
    }

    private void requireOpenDelivery(Rec doc) {
        if (doc.archived() || !doc.is("kind", "CUSTOMER") || !List.of("WAITING", "READY").contains(doc.text("state"))) {
            throw Problem.conflict("Only an open customer delivery can move to another warehouse.");
        }
    }

    private void requireUntouched(Rec doc, int version) {
        if (doc.version() != version) throw Problem.conflict("Someone else changed this delivery. Reload to see their version.");
        if (doc.lines("lines").stream().anyMatch(line -> line.get("picked") instanceof BigDecimal picked && picked.signum() > 0)
                || db.fetchOne("""
                     SELECT 1 FROM inventory.pick_step p JOIN inventory.pick_round w ON w.id = p.round_id
                      WHERE p.delivery_id = ?::uuid AND w.state = 'OPEN'
                     UNION ALL SELECT 1 FROM inventory.package WHERE delivery_id = ?::uuid AND archived_at IS NULL
                     UNION ALL SELECT 1 FROM inventory.dock_load l JOIN inventory.dock_visit v ON v.id = l.parent_id
                      WHERE l.delivery_id = ?::uuid AND v.archived_at IS NULL AND v.state IN ('PLANNED', 'ARRIVED', 'WORKING')
                     LIMIT 1
                     """, doc.id(), doc.id(), doc.id()) != null) {
            throw Problem.conflict("This delivery is already in picking, packing or loading. Clear that work before moving it.");
        }
    }

    private void reserveInFull(Rec doc) {
        if (!reserveNow(doc)) throw Problem.conflict("The destination warehouse cannot reserve everything on this delivery.");
        records.getObject().set(DELIVERY, doc.id(), Map.of("state", "READY", "reserving", false), "reserved at another warehouse");
    }

    private record Portion(UUID source, BigDecimal quantity, BigDecimal remaining) {}

    /** Move part of an untouched delivery to its own document without posting any stock movement. */
    UUID splitDelivery(Rec doc, UUID warehouse, int version, Map<UUID, BigDecimal> quantities) {
        requireOpenDelivery(doc);
        requireUntouched(doc, version);
        if (warehouse.equals(doc.link("warehouseId"))) throw Problem.invalid("Choose a different warehouse for the new delivery.");
        if (quantities == null || quantities.isEmpty()) throw Problem.invalid("Enter the quantities for the new delivery.");
        var original = new ArrayList<Map<String, Object>>();
        var moved = new ArrayList<Map<String, Object>>();
        var portions = new ArrayList<Portion>();
        for (var line : doc.lines("lines")) {
            var id = (UUID) line.get("id");
            if (!quantities.containsKey(id)) {
                original.add(line);
                continue;
            }
            var move = quantities.get(id);
            var total = (BigDecimal) line.get("quantity");
            if (move == null || move.signum() <= 0 || move.compareTo(total) > 0) throw Problem.invalid("Enter a quantity above zero and no more than the delivery line.");
            move = move.stripTrailingZeros();
            if (move.scale() > 6) throw Problem.invalid("Use at most six decimal places for a split quantity.");
            var left = total.subtract(move);
            var newLine = new LinkedHashMap<>(line);
            newLine.remove("id");
            newLine.put("quantity", move);
            moved.add(newLine);
            portions.add(new Portion(id, ownUnit(line, move), ownUnit(line, left)));
            if (left.signum() > 0) {
                var rest = new LinkedHashMap<>(line);
                rest.put("quantity", left);
                original.add(rest);
            }
        }
        if (moved.size() != quantities.size()) throw Problem.invalid("Some of these lines are no longer part of the delivery.");
        if (original.isEmpty()) throw Problem.invalid("To move everything, change the warehouse of this delivery.");

        release(doc);
        records.getObject().change(DELIVERY, doc.id(), version, Map.of("lines", original));
        records.getObject().set(DELIVERY, doc.id(), Map.of(), "split for another warehouse");
        var values = new HashMap<String, Object>();
        for (var name : List.of("kind", "contactId", "date", "expectedOn", "orderNumber", "reference", "urgent", "address")) {
            if (doc.get(name) != null) values.put(name, doc.get(name));
        }
        values.put("warehouseId", warehouse);
        values.put("lines", moved);
        var newDelivery = Actor.withModuleRights(() -> {
            var id = records.getObject().make(DELIVERY, values);
            return records.getObject().lock(DELIVERY, id);
        });
        reserveInFull(newDelivery);
        reserve(records.getObject().lock(DELIVERY, doc.id()));
        var newLines = newDelivery.lines("lines");
        var splitLines = new ArrayList<Goods.SplitLine>();
        for (int i = 0; i < portions.size(); i++) {
            var portion = portions.get(i);
            splitLines.add(new Goods.SplitLine(portion.source(), (UUID) newLines.get(i).get("id"), portion.quantity(), portion.remaining()));
        }
        events.publishEvent(new Goods.Split(DELIVERY, doc.id(), newDelivery.id(), splitLines));
        if (doc.link("warehouseId") != null) reserveWaiting(doc.link("warehouseId"), itemsOf(doc));
        return newDelivery.id();
    }

    /** Promises free stock to this delivery. Items must be locked. @return whether everything is promised */
    private boolean reserveNow(Rec doc) {
        boolean all = true;
        for (var line : doc.lines("lines")) if (reserveLine(doc, line, ownUnit(line, (BigDecimal) line.get("quantity"))).signum() > 0) all = false;
        return all;
    }

    /** @return what is still missing */
    private BigDecimal reserveLine(Rec doc, Map<String, Object> line, BigDecimal wanted) {
        var has = db.fetchSingle("SELECT coalesce(sum(quantity), 0) FROM inventory.reservation WHERE line_id = ?::uuid", line.get("id")).get(0, BigDecimal.class);
        var need = wanted.subtract(has);
        if (need.signum() <= 0) return BigDecimal.ZERO;
        for (var part : choose(item(line), doc.link("warehouseId"), need, lots(line), false)) {
            db.execute("UPDATE inventory.stock SET reserved = reserved + ? WHERE id = ?::uuid", part.quantity(), part.row().id());
            db.execute("""
                    INSERT INTO inventory.reservation (company_id, delivery_id, line_id, stock_id, quantity) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?)
                    ON CONFLICT (company_id, line_id, stock_id) DO UPDATE SET quantity = reservation.quantity + excluded.quantity
                    """, Actor.current().requireCompany(), doc.id(), line.get("id"), part.row().id(), part.quantity());
            need = need.subtract(part.quantity());
        }
        return need;
    }

    /** @param quantity what should be promised to this delivery, in the item's own unit */
    record Share(UUID delivery, BigDecimal quantity) {}

    /** Divides what is there between deliveries, as a person decided. Goods that are picked already stay where they are. */
    void share(UUID item, UUID warehouse, List<Share> shares) {
        Actor.withModuleRights(() -> {
            var docs = new java.util.LinkedHashMap<Rec, BigDecimal>();
            for (var s : shares.stream().sorted(java.util.Comparator.comparing(Share::delivery)).toList()) {
                var doc = records.getObject().lock(DELIVERY, s.delivery());
                if (!List.of("WAITING", "READY").contains(doc.text("state")) || doc.archived() || !warehouse.equals(doc.link("warehouseId"))) throw Problem.conflict("One of these deliveries was done or changed in the meantime. Look again.");
                if (docs.put(doc, s.quantity()) != null) throw Problem.invalid("A delivery is in the list twice.");
            }
            book.lock(java.util.Set.of(item));
            for (var doc : docs.keySet()) {
                db.execute("UPDATE inventory.stock s SET reserved = s.reserved - r.quantity FROM (SELECT x.stock_id, sum(x.quantity) AS quantity FROM inventory.reservation x JOIN inventory.delivery_line l ON l.id = x.line_id WHERE x.delivery_id = ?::uuid AND l.item_id = ?::uuid GROUP BY x.stock_id) r WHERE s.id = r.stock_id", doc.id(), item);
                db.execute("DELETE FROM inventory.reservation x USING inventory.delivery_line l WHERE l.id = x.line_id AND x.delivery_id = ?::uuid AND l.item_id = ?::uuid", doc.id(), item);
            }
            docs.forEach((doc, quantity) -> {
                var left = quantity;
                var picked = BigDecimal.ZERO;
                for (var line : doc.lines("lines")) {
                    if (!item(line).equals(item)) continue;
                    if (line.get("picked") != null) picked = picked.add(ownUnit(line, (BigDecimal) line.get("picked")));
                    var part = left.min(ownUnit(line, (BigDecimal) line.get("quantity")));
                    if (part.signum() > 0 && reserveLine(doc, line, part).signum() > 0) throw Problem.conflict("There is not so much of this. Look again, somebody may have taken some.");
                    left = left.subtract(part);
                }
                if (left.signum() > 0) throw Problem.invalid("A customer cannot get more than was ordered.");
                if (quantity.compareTo(picked) < 0) throw Problem.conflict("Some of this is picked already for " + java.util.Objects.requireNonNullElse(doc.text("orderNumber"), "a delivery") + ". It keeps at least " + picked.stripTrailingZeros().toPlainString() + ".");
                boolean all = doc.lines("lines").stream().allMatch(l -> ownUnit(l, (BigDecimal) l.get("quantity")).compareTo(db.fetchSingle("SELECT coalesce(sum(quantity), 0) FROM inventory.reservation WHERE line_id = ?::uuid", l.get("id")).get(0, BigDecimal.class)) <= 0);
                records.getObject().set(DELIVERY, doc.id(), Map.of("state", all ? "READY" : "WAITING", "reserving", !all), "stock shared out");
            });
            return null;
        });
    }

    record Part(Row row, BigDecimal quantity) {}

    /** Picks from free stock in the right order, up to the amount needed. */
    List<Part> choose(UUID item, UUID place, BigDecimal need, List<String> lots, boolean withExpired) {
        return choose(item, place, need, lots, withExpired, null);
    }

    private List<Part> choose(UUID item, UUID place, BigDecimal need, List<String> lots, boolean withExpired, LocalDate usableOn) {
        var parts = new ArrayList<Part>();
        for (var row : book.rows(item, place, withExpired)) {
            if (need.signum() == 0) break;
            if (usableOn != null && (row.owner() != null || row.expiresOn() != null && row.expiresOn().isBefore(usableOn))) continue;
            if (!lots.isEmpty() && lots.stream().noneMatch(l -> l.equalsIgnoreCase(row.lotNumber()))) continue;
            var here = row.free().min(need);
            if (here.signum() <= 0) continue;
            parts.add(new Part(row, here));
            need = need.subtract(here);
        }
        return parts;
    }

    void releaseAndTell(Rec doc) {
        release(doc);
        records.getObject().set(DELIVERY, doc.id(), Map.of("state", "WAITING", "reserving", false), "released");
        reserveWaiting(doc.link("warehouseId"), itemsOf(doc));
    }

    /** The goods just came in and must not be given to anyone else on the way. */
    void sendOn(UUID warehouse, Rec doc, List<Goods.Line> goods) {
        release(doc);
        var left = new HashMap<UUID, BigDecimal>();
        for (var line : goods) left.merge(line.item(), line.quantity(), BigDecimal::add);
        var lines = new ArrayList<Map<String, Object>>();
        for (var old : doc.lines("lines")) {
            var line = new LinkedHashMap<String, Object>(old);
            var one = ownUnit(line, BigDecimal.ONE);
            var wanted = (BigDecimal) line.get("quantity");
            var picked = left.getOrDefault(item(line), BigDecimal.ZERO).divide(one, 6, java.math.RoundingMode.DOWN).min(wanted).stripTrailingZeros();
            left.computeIfPresent(item(line), (k, v) -> v.subtract(picked.multiply(one)));
            line.put("picked", picked);
            line.put("lots", goods.stream().filter(g -> g.item().equals(item(old))).flatMap(g -> g.lots().stream()).distinct().toList());
            lines.add(line);
        }
        if (lines.stream().allMatch(l -> ((BigDecimal) l.get("picked")).signum() == 0)) return;
        records.getObject().change(DELIVERY, doc.id(), doc.version(), new HashMap<>(Map.of("warehouseId", warehouse, "lines", lines)));
        records.getObject().act(DELIVERY, doc.id(), "deliver");
    }

    private void release(Rec doc) {
        book.lock(itemsOf(doc));
        db.execute("UPDATE inventory.stock s SET reserved = s.reserved - r.quantity FROM (SELECT stock_id, sum(quantity) AS quantity FROM inventory.reservation WHERE delivery_id = ?::uuid GROUP BY stock_id) r WHERE s.id = r.stock_id", doc.id());
        db.execute("DELETE FROM inventory.reservation WHERE delivery_id = ?::uuid", doc.id());
    }

    /** New stock goes to the deliveries that wait for it: urgent ones first, then the oldest. */
    void reserveWaiting(UUID warehouse, Collection<UUID> itemIds) {
        var waiting = db.fetch("""
                SELECT d.id FROM inventory.delivery d WHERE d.state = 'WAITING' AND d.reserving AND d.archived_at IS NULL AND d.warehouse_id = ?::uuid
                   AND EXISTS (SELECT 1 FROM inventory.delivery_line l WHERE l.parent_id = d.id AND l.item_id = ANY(?::uuid[])) ORDER BY d.urgent DESC, d.date, d.id LIMIT 200 FOR UPDATE OF d SKIP LOCKED
                """, warehouse, itemIds.toArray(UUID[]::new)).getValues(0, UUID.class);
        if (waiting.isEmpty()) return;
        Actor.withModuleRights(() -> {
            for (var id : waiting) {
                var doc = records.getObject().lock(DELIVERY, id);
                boolean changed = false;
                boolean all = true;
                for (var line : doc.lines("lines")) {
                    // Only items this document already holds, so nobody waits for anybody in a circle.
                    var wanted = ownUnit(line, (BigDecimal) line.get("quantity"));
                    var has = db.fetchSingle("SELECT coalesce(sum(quantity), 0) FROM inventory.reservation WHERE line_id = ?::uuid", line.get("id")).get(0, BigDecimal.class);
                    var missing = itemIds.contains(item(line)) ? reserveLine(doc, line, wanted) : wanted.subtract(has);
                    if (missing.signum() > 0) all = false;
                    if (missing.compareTo(wanted.subtract(has)) != 0) changed = true;
                }
                if (changed || all) records.getObject().set(DELIVERY, id, Map.of("state", all ? "READY" : "WAITING", "reserving", !all), all ? "reserved" : "reserved in part");
            }
            return null;
        });
    }

    /** Goods for an order move on the day it happens, not on the day somebody hoped for, unless a person typed another day. */
    private Rec today(String type, Rec doc) {
        var today = companies.get().today();
        var expected = doc.date("expectedOn");
        if (!doc.date("date").isAfter(today) && !doc.date("date").equals(expected) || doc.date("date").equals(today)) return doc;
        records.getObject().set(type, doc.id(), java.util.Map.of("date", today), "dated today");
        return records.getObject().lock(type, doc.id());
    }

    void deliver(Rec given) {
        var doc = today(DELIVERY, given);
        var warehouse = doc.link("warehouseId");
        book.lock(itemsOf(doc));
        var number = numbers.next("DLV", doc.date("date"), branchOf(warehouse));
        var work = book.start(DELIVERY, doc.id(), number, doc.date("date"), doc.link("contactId"), itemsOf(doc));
        boolean customer = doc.text("kind").equals("CUSTOMER");
        var side = customer ? Side.SOLD : Side.RECEIVED;
        var reason = customer ? "Delivered" : "Returned to supplier";
        var lines = doc.lines("lines");
        boolean any = false;
        var values = new HashMap<UUID, Moved>();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var picked = line.get("picked") == null ? (BigDecimal) line.get("quantity") : (BigDecimal) line.get("picked");
            var need = ownUnit(line, picked);
            if (need.signum() > 0) any = true;
            var asked = need;
            var value = BigDecimal.ZERO;
            var missing = need.signum() == 0 ? BigDecimal.ZERO : reserveLine(doc, line, need);
            if (missing.signum() > 0 && !(work.settings.allowNegative() && book.tracking(item(line)).equals("NONE"))) {
                throw Problem.invalidField("lines." + i + ".picked", "Only " + companies.get().number(need.subtract(missing)) + " of " + line.get("itemIdLabel") + " can leave. Enter that as picked, and the rest is delivered later.");
            }
            for (var held : db.fetch("SELECT r.id, r.quantity, r.stock_id, s.location_id, s.lot_id, s.owner_contact_id FROM inventory.reservation r JOIN inventory.stock s ON s.id = r.stock_id WHERE r.line_id = ?::uuid ORDER BY r.id", line.get("id"))) {
                var here = held.get(1, BigDecimal.class).min(need);
                db.execute("DELETE FROM inventory.reservation WHERE id = ?::uuid", held.get(0));
                db.execute("UPDATE inventory.stock SET reserved = reserved - ? WHERE id = ?::uuid", held.get(1), held.get(2));
                if (here.signum() == 0) continue;
                value = value.add(book.out(work, new Row(held.get(2, UUID.class), item(line), held.get(3, UUID.class), held.get(4, UUID.class), held.get(5, UUID.class), null, null, null, null), here, side, reason));
                need = need.subtract(here);
            }
            if (need.signum() > 0) value = value.add(book.outBelowZero(work, item(line), mainPlace(warehouse), need, side, reason));
            if (asked.signum() > 0) values.put((UUID) line.get("id"), new Moved(asked, value));
        }
        if (!any) throw Problem.invalid("Nothing was picked. Cancel this delivery instead.");
        var rest = rest(DELIVERY, doc, "picked");
        records.getObject().set(DELIVERY, doc.id(), Map.of("number", number, "state", "DONE", "reserving", false), "delivered");
        book.finish(work, reason + ", " + doc.labels().get("contactId"));
        tell(DELIVERY, doc, number, values, rest);
        if (rest.id() != null) reserve(Actor.withModuleRights(() -> records.getObject().lock(DELIVERY, rest.id())));
    }

    // ---- transfers and adjustments

    void checkTransfer(Draft draft) {
        start(draft);
        draft.setIfEmpty("state", "WAITING");
        checkPlace(draft, "fromId");
        checkPlace(draft, "toId");
        if (draft.date("expectedOn") != null && draft.date("date") != null && draft.date("expectedOn").isBefore(draft.date("date")))
            draft.problem("expectedOn", "Choose a date on or after the transfer date.");
        if (draft.get("fromId") != null && draft.get("fromId").equals(draft.get("toId"))) draft.problem("toId", "Choose another place.");
        checkLines(draft, "quantity");
    }

    void send(Rec doc) {
        var to = warehouseOf(doc.link("toId"));
        boolean near = to.equals(warehouseOf(doc.link("fromId")));
        // Inside one warehouse there is no journey to wait for.
        var target = near ? doc.link("toId") : db.fetchSingle("SELECT id FROM inventory.location WHERE warehouse_id = ?::uuid AND kind = 'TRANSIT'", to).get(0, UUID.class);
        book.lock(itemsOf(doc));
        var number = numbers.next("TRN", doc.date("date"), branchOf(warehouseOf(doc.link("fromId"))));
        var work = book.start(TRANSFER, doc.id(), number, doc.date("date"), null, itemsOf(doc));
        move(work, doc, doc.link("fromId"), target, near ? "Moved" : "Sent");
        records.getObject().set(TRANSFER, doc.id(), Map.of("number", number, "state", near ? "DONE" : "SENT"), near ? "moved" : "sent");
    }

    private void move(Work work, Rec doc, UUID from, UUID to, String reason) {
        var lines = doc.lines("lines");
        var usableOn = doc.yes("usableOnly") ? doc.date("expectedOn") != null ? doc.date("expectedOn") : companies.get().today() : null;
        for (int i = 0; i < lines.size(); i++) {
            var need = ownUnit(lines.get(i), (BigDecimal) lines.get(i).get("quantity"));
            for (var part : choose(item(lines.get(i)), from, need, lots(lines.get(i)), usableOn == null, usableOn)) {
                book.shift(work, part.row(), to, part.quantity(), reason);
                need = need.subtract(part.quantity());
            }
            if (need.signum() > 0) throw notEnough(i, lines.get(i), need);
        }
    }

    private Problem notEnough(int line, Map<String, Object> values, BigDecimal missing) {
        return Problem.invalidField("lines." + line + ".quantity", companies.get().number(missing) + " of " + values.get("itemIdLabel") + " are missing here or promised to someone.");
    }

    /** Takes back exactly what this transfer sent, whatever else is on its way. */
    void arrive(Rec doc) {
        var today = companies.get().today();
        var work = book.start(TRANSFER, doc.id(), doc.text("number"), today, null, itemsOf(doc));
        for (var sent : db.fetch("""
                SELECT s.id, m.item_id, m.to_id, m.lot_id, m.owner_contact_id, sum(m.quantity) FROM inventory.move m
                  JOIN inventory.stock s ON s.item_id = m.item_id AND s.location_id = m.to_id AND s.lot_id IS NOT DISTINCT FROM m.lot_id AND s.owner_contact_id IS NOT DISTINCT FROM m.owner_contact_id
                 WHERE m.source_id = ?::uuid AND m.reason = 'Sent' GROUP BY s.id, m.item_id, m.to_id, m.lot_id, m.owner_contact_id ORDER BY s.id""", doc.id())) {
            book.shift(work, new Row(sent.get(0, UUID.class), sent.get(1, UUID.class), sent.get(2, UUID.class), sent.get(3, UUID.class), sent.get(4, UUID.class), null, null, null, null), doc.link("toId"), sent.get(5, BigDecimal.class), "Arrived");
        }
        records.getObject().set(TRANSFER, doc.id(), Map.of("state", "DONE"), "arrived");
        var warehouse = warehouseOf(doc.link("toId"));
        var items = itemsOf(doc);
        reserveWaiting(warehouse, items);
        events.publishEvent(new com.modulyard.inventory.TransferArrived(warehouse, List.copyOf(items)));
    }

    void checkAdjustment(Draft draft) {
        start(draft);
        draft.setIfEmpty("state", "WAITING");
        defaultWarehouse(draft, "locationId", true);
        checkPlace(draft, "locationId");
        checkLines(draft, "quantity");
    }

    void adjust(Rec doc) {
        var place = doc.link("locationId");
        book.lock(itemsOf(doc));
        var number = numbers.next("ADJ", doc.date("date"), branchOf(warehouseOf(place)));
        var work = book.start(ADJUSTMENT, doc.id(), number, doc.date("date"), null, itemsOf(doc));
        var reason = switch (doc.text("reason")) { case "DAMAGED" -> "Damaged"; case "LOST" -> "Lost"; case "EXPIRED" -> "Expired"; case "OWN_USE" -> "Own use"; case "SAMPLE" -> "Sample"; default -> "Found"; };
        var lines = doc.lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var need = ownUnit(line, (BigDecimal) line.get("quantity"));
            if (doc.text("reason").equals("FOUND")) {
                found(work, "lines." + i + ".lots", item(line), place, lots(line), need, reason);
                continue;
            }
            for (var part : choose(item(line), place, need, lots(line), true)) {
                book.out(work, part.row(), part.quantity(), Side.LOSS, reason);
                need = need.subtract(part.quantity());
            }
            if (need.signum() > 0) throw notEnough(i, line, need);
        }
        records.getObject().set(ADJUSTMENT, doc.id(), Map.of("number", number, "state", "DONE"), "posted");
        book.finish(work, "Stock adjustment, " + reason.toLowerCase(java.util.Locale.ROOT));
        if (doc.text("reason").equals("FOUND")) reserveWaiting(warehouseOf(place), itemsOf(doc));
    }

    private void found(Work work, String field, UUID item, UUID place, List<String> lots, BigDecimal quantity, String reason) {
        switch (book.tracking(item)) {
            case "SERIAL" -> {
                if (BigDecimal.valueOf(lots.size()).compareTo(quantity) != 0) throw Problem.invalidField(field, "Give one serial number for each.");
                for (var number : lots) book.in(work, item, place, lot(item, number, null), true, null, BigDecimal.ONE, null, Side.LOSS, reason);
            }
            case "BATCH" -> {
                if (lots.size() != 1) throw Problem.invalidField(field, "Give the batch number.");
                book.in(work, item, place, lot(item, lots.getFirst(), null), false, null, quantity, null, Side.LOSS, reason);
            }
            default -> book.in(work, item, place, null, false, null, quantity, null, Side.LOSS, reason);
        }
    }

    // ---- counting

    void checkCount(Draft draft) {
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("state", "PLANNED");
        draft.setIfEmpty("date", companies.get().today());
        defaultWarehouse(draft, "warehouseId", false);
        checkPlace(draft, "locationId");
        checkLines(draft, "counted");
        if (draft.get("locationId") != null && draft.get("warehouseId") != null && !warehouseOf(draft.link("locationId")).equals(draft.get("warehouseId"))) draft.problem("locationId", "This place is in another warehouse.");
        if (!draft.isNew() && !draft.text("state").equals("PLANNED")) {
            for (var name : List.of("warehouseId", "locationId", "categoryId", "blind")) if (!java.util.Objects.equals(draft.before().get(name), draft.get(name))) draft.problem(name, "Counting has started, so this stays the same.");
        }
        var seen = new java.util.HashSet<List<Object>>();
        for (int i = 0; i < draft.lines("lines").size(); i++) {
            var line = draft.lines("lines").get(i);
            if (line.get("locationId") == null) line.put("locationId", draft.get("locationId") != null ? draft.get("locationId") : draft.get("warehouseId") == null ? null : mainPlace(draft.link("warehouseId")));
            else if (draft.get("warehouseId") != null && !warehouseOf((UUID) line.get("locationId")).equals(draft.get("warehouseId"))) draft.problem("lines." + i + ".locationId", "This place is in another warehouse.");
            if (item(line) == null) continue;
            if (line.get("lot") == null && !book.tracking(item(line)).equals("NONE")) draft.problem("lines." + i + ".lot", "Enter the batch or serial number.");
            if (book.serial(item(line)) && line.get("counted") != null && ((BigDecimal) line.get("counted")).compareTo(BigDecimal.ONE) > 0) draft.problem("lines." + i + ".counted", "A serial number is one item, so count 0 or 1.");
            if (!seen.add(Arrays.asList(item(line), line.get("locationId"), line.get("lot") == null ? null : line.get("lot").toString().toLowerCase(java.util.Locale.ROOT)))) draft.problem("lines." + i + ".itemId", "This is listed twice.");
        }
    }

    /** Lists what should be there. A blind count leaves the amounts out. */
    void startCount(Rec doc) {
        var category = doc.link("categoryId");
        var found = db.fetch("""
                WITH RECURSIVE inside AS (SELECT id FROM catalogue.category WHERE id = ?::uuid UNION SELECT c.id FROM catalogue.category c JOIN inside ON c.parent_id = inside.id),
                     places AS (SELECT id FROM inventory.location WHERE warehouse_id = ?::uuid AND kind = 'STORAGE' AND ?::uuid IS NULL OR id = ?::uuid UNION SELECT l.id FROM inventory.location l JOIN places ON l.parent_id = places.id)
                SELECT s.item_id, s.location_id, b.number, sum(s.quantity) FROM inventory.stock s JOIN places ON places.id = s.location_id JOIN catalogue.item i ON i.id = s.item_id
                  JOIN inventory.location p ON p.id = s.location_id LEFT JOIN inventory.lot b ON b.id = s.lot_id
                 WHERE s.quantity <> 0 AND s.owner_contact_id IS NULL AND (?::uuid IS NULL OR i.category_id IN (SELECT id FROM inside)) GROUP BY s.item_id, s.location_id, b.number, p.name, i.name ORDER BY p.name, i.name, b.number LIMIT 501
                """, category, doc.get("warehouseId"), doc.get("locationId"), doc.get("locationId"), category);
        if (found.size() > 500) throw Problem.invalid("This would list more than 500 lines. Count one place or one category at a time.");
        var lines = new ArrayList<Map<String, Object>>(doc.lines("lines"));
        for (var row : found) {
            if (lines.stream().anyMatch(l -> row.get(0).equals(l.get("itemId")) && row.get(1).equals(l.get("locationId")) && java.util.Objects.equals(row.get(2), l.get("lot")))) continue;
            var line = new LinkedHashMap<String, Object>(Map.of("itemId", row.get(0), "locationId", row.get(1)));
            line.put("lot", row.get(2));
            if (!doc.yes("blind")) line.put("expected", row.get(3));
            lines.add(line);
        }
        records.getObject().set(COUNT, doc.id(), Map.of("state", "COUNTING", "lines", lines), "counting started");
        db.execute("UPDATE inventory.stock_count SET started_at = clock_timestamp() WHERE id = ?::uuid", doc.id());
    }

    /** Compares with what was there when counting began, so goods that moved meanwhile do not look like mistakes. */
    void finishCount(Rec doc) {
        book.lock(itemsOf(doc));
        var lines = doc.lines("lines").stream().map(LinkedHashMap::new).toList();
        if (lines.stream().noneMatch(l -> l.get("counted") != null)) throw Problem.invalid("Nothing was counted yet.");
        for (var line : lines) {
            var expected = db.fetchSingle("""
                    SELECT coalesce((SELECT sum(s.quantity) FROM inventory.stock s LEFT JOIN inventory.lot b ON b.id = s.lot_id
                                      WHERE s.item_id = q.item AND s.location_id = q.place AND s.owner_contact_id IS NULL AND lower(b.number) IS NOT DISTINCT FROM lower(q.lot)), 0)
                         - coalesce((SELECT sum(CASE WHEN m.to_id = q.place THEN m.quantity ELSE -m.quantity END) FROM inventory.move m LEFT JOIN inventory.lot b ON b.id = m.lot_id
                                      WHERE m.item_id = q.item AND q.place IN (m.from_id, m.to_id) AND m.owner_contact_id IS NULL AND lower(b.number) IS NOT DISTINCT FROM lower(q.lot)
                                        AND m.at > (SELECT started_at FROM inventory.stock_count WHERE id = ?::uuid)), 0)
                      FROM (SELECT ?::uuid AS item, ?::uuid AS place, ?::text AS lot) q""", doc.id(), item(line), line.get("locationId"), line.get("lot")).get(0, BigDecimal.class);
            line.put("expected", expected);
            line.put("difference", line.get("counted") == null ? null : ((BigDecimal) line.get("counted")).subtract(expected));
        }
        records.getObject().set(COUNT, doc.id(), Map.of("state", "REVIEW", "lines", lines), "counted");
    }

    void recount(Rec doc) {
        var lines = doc.lines("lines").stream().map(l -> {
            var line = new LinkedHashMap<>(l);
            var difference = (BigDecimal) line.get("difference");
            // Only what did not fit is counted again.
            if (difference != null && difference.signum() != 0) line.put("counted", null);
            line.put("difference", null);
            if (doc.yes("blind")) line.put("expected", null);
            return line;
        }).toList();
        records.getObject().set(COUNT, doc.id(), Map.of("state", "COUNTING", "lines", lines), "sent back to count again");
    }

    void approveCount(Rec doc) {
        var warehouse = doc.link("warehouseId");
        var date = companies.get().today();
        book.lock(itemsOf(doc));
        var number = numbers.next("CNT", date, branchOf(warehouse));
        var work = book.start(COUNT, doc.id(), number, date, null, itemsOf(doc));
        var lines = doc.lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var difference = (BigDecimal) line.get("difference");
            if (difference == null || difference.signum() == 0) continue;
            var lot = line.get("lot") == null ? List.<String>of() : List.of((String) line.get("lot"));
            if (difference.signum() > 0) {
                found(work, "lines." + i + ".lot", item(line), (UUID) line.get("locationId"), lot, difference, "Counted more");
                continue;
            }
            var missing = difference.negate();
            for (var part : choose(item(line), (UUID) line.get("locationId"), missing, lot, true)) {
                book.out(work, part.row(), part.quantity(), Side.LOSS, "Counted less");
                missing = missing.subtract(part.quantity());
            }
            if (missing.signum() > 0) throw Problem.conflict(line.get("itemIdLabel") + " is promised to deliveries. Release them first, then approve this count.");
        }
        records.getObject().set(COUNT, doc.id(), Map.of("number", number, "state", "DONE", "date", date), "approved");
        book.finish(work, "Stock count");
        reserveWaiting(warehouse, itemsOf(doc));
    }
}
