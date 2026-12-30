package com.modulyard.accounting;

import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Remembers what happened to every line of an order: moved, sent back, billed and credited. Checks no permission. */
@Component
public class OrderLinks {

    public static final String MOVED = "MOVED", BACK = "BACK", BILLED = "BILLED", CREDITED = "CREDITED";
    /** Listeners of {@link Goods.Done} and {@link DocumentPosted} that read these sums must run later than this. */
    public static final int FIRST = 0;

    /** @param line the order's own line */
    public record Link(String orderType, UUID order, UUID line, String way, String type, UUID document, UUID documentLine, BigDecimal quantity, BigDecimal value, String state) {}

    /**
     * Amounts are in the unit of the order line.
     * @param billing on invoices or bills that are not posted yet; @param moving on deliveries or receipts still to be done
     */
    public record Sum(BigDecimal moved, BigDecimal movedValue, BigDecimal moving, BigDecimal back, BigDecimal backValue, BigDecimal goingBack, BigDecimal billed, BigDecimal billedValue, BigDecimal billing, BigDecimal credited, BigDecimal crediting) {
        public static final Sum NONE = new Sum(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        /** What stays with the customer or with us. */
        public BigDecimal kept() { return moved.subtract(back); }
        public BigDecimal netBilled() { return billed.subtract(credited); }
    }

    /** @param line of the order, or null for something extra such as a deposit; @param values of a line of an invoice or bill */
    public record ToBill(UUID line, Map<String, Object> values) {}

    private final DSLContext db;
    private final Records records;
    private final ItemLookup items;

    OrderLinks(DSLContext db, Records records, ItemLookup items) {
        this.db = db;
        this.records = records;
        this.items = items;
    }

    private static final String SELECT = "SELECT order_type, order_id, order_line_id, way, document_type, document_id, document_line_id, quantity, value, state FROM accounting.order_link ";

    private List<Link> links(String where, Object... values) {
        return db.resultQuery(SELECT + where, values).fetch(r -> new Link(r.get(0, String.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, UUID.class),
                r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, String.class)));
    }

    @Transactional(readOnly = true)
    public List<Link> ofDocument(UUID document) {
        return links("WHERE document_id = ?::uuid ORDER BY id", document);
    }

    @Transactional(readOnly = true)
    public List<Link> ofOrder(UUID order) {
        return links("WHERE order_id = ?::uuid ORDER BY id", order);
    }

    /** How many of the item's own unit one of this line's unit is. Lines without an item count as they are. */
    public BigDecimal size(Map<String, Object> line) {
        return line.get("itemId") == null ? BigDecimal.ONE : items.pack(items.get((UUID) line.get("itemId")), (UUID) line.get("unitId")).quantity();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String orderType, UUID order, Map<String, Object> orderLine, String way, String type, UUID document, UUID documentLine, BigDecimal quantity) {
        add(orderType, order, (UUID) orderLine.get("id"), way, type, document, documentLine, quantity.multiply(size(orderLine)), "WAITING");
    }

    private void add(String orderType, UUID order, UUID orderLine, String way, String type, UUID document, UUID documentLine, BigDecimal quantity, String state) {
        db.execute("INSERT INTO accounting.order_link (company_id, order_type, order_id, order_line_id, way, document_type, document_id, document_line_id, quantity, state) VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?, ?, ?::uuid, ?::uuid, ?, ?)",
                Actor.current().requireCompany(), orderType, order, orderLine, way, type, document, documentLine, quantity, state);
    }

    /** What happened to each line, by the line's id. */
    @Transactional(readOnly = true)
    public Map<UUID, Sum> sums(UUID order, List<Map<String, Object>> orderLines) {
        var all = new HashMap<UUID, Sum>();
        // A draft invoice or bill may have been changed by hand, so its own line says how much it is about.
        for (var r : db.fetch("""
                SELECT k.order_line_id, k.way, k.state, sum(CASE WHEN k.state = 'DONE' OR k.way IN ('MOVED', 'BACK') THEN k.quantity ELSE coalesce(d.quantity * coalesce((SELECT p.quantity FROM catalogue.item_pack p WHERE p.parent_id = d.item_id AND p.unit_id = d.unit_id), 1), 0) END), sum(k.value)
                  FROM accounting.order_link k LEFT JOIN LATERAL (
                       SELECT l.quantity, l.item_id, l.unit_id FROM accounting.invoice_line l JOIN accounting.invoice i ON i.id = l.parent_id WHERE l.id = k.document_line_id AND i.archived_at IS NULL
                       UNION ALL SELECT l.quantity, l.item_id, l.unit_id FROM accounting.bill_line l JOIN accounting.bill b ON b.id = l.parent_id WHERE l.id = k.document_line_id AND b.archived_at IS NULL) d ON true
                 WHERE k.order_id = ?::uuid AND k.state <> 'CANCELLED' GROUP BY k.order_line_id, k.way, k.state""", order)) {
            var line = orderLines.stream().filter(l -> r.get(0).equals(l.get("id"))).findFirst().orElse(null);
            if (line == null) continue;
            var n = r.get(3, BigDecimal.class).divide(size(line), 6, RoundingMode.HALF_UP).stripTrailingZeros();
            var v = r.get(4, BigDecimal.class);
            boolean done = r.get(2).equals("DONE");
            all.merge(r.get(0, UUID.class), switch (r.get(1, String.class)) {
                case MOVED -> done ? sum(n, v, null, null, null, null, null, null, null, null, null) : sum(null, null, n, null, null, null, null, null, null, null, null);
                case BACK -> done ? sum(null, null, null, n, v, null, null, null, null, null, null) : sum(null, null, null, null, null, n, null, null, null, null, null);
                case BILLED -> done ? sum(null, null, null, null, null, null, n, v, null, null, null) : sum(null, null, null, null, null, null, null, null, n, null, null);
                default -> done ? sum(null, null, null, null, null, null, null, null, null, n, null) : sum(null, null, null, null, null, null, null, null, null, null, n);
            }, OrderLinks::plus);
        }
        for (var line : orderLines) all.putIfAbsent((UUID) line.get("id"), Sum.NONE);
        return all;
    }

    private static Sum sum(BigDecimal... n) {
        for (int i = 0; i < n.length; i++) if (n[i] == null) n[i] = BigDecimal.ZERO;
        return new Sum(n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8], n[9], n[10]);
    }

    private static Sum plus(Sum a, Sum b) {
        return sum(a.moved().add(b.moved()), a.movedValue().add(b.movedValue()), a.moving().add(b.moving()), a.back().add(b.back()), a.backValue().add(b.backValue()), a.goingBack().add(b.goingBack()),
                a.billed().add(b.billed()), a.billedValue().add(b.billedValue()), a.billing().add(b.billing()), a.credited().add(b.credited()), a.crediting().add(b.crediting()));
    }

    /** Makes a draft invoice or bill for lines of an order. @param type {@link Accounting#INVOICE} or {@link Accounting#BILL} */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID bill(String orderType, UUID order, String type, Map<String, Object> values, List<ToBill> lines) {
        var all = new HashMap<>(values);
        all.put("lines", lines.stream().map(ToBill::values).toList());
        return Actor.withModuleRights(() -> {
            var id = records.make(type, all);
            var made = records.get(type, id).lines("lines");
            var way = "CREDIT".equals(values.get("kind")) ? CREDITED : BILLED;
            for (int i = 0; i < made.size(); i++) if (lines.get(i).line() != null) add(orderType, order, lines.get(i).line(), way, type, id, (UUID) made.get(i).get("id"), BigDecimal.ZERO, "WAITING");
            return id;
        });
    }

    /** A credit note that starts with the lines of an invoice belongs to the same order. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void copy(UUID from, List<Map<String, Object>> fromLines, String type, UUID to, List<Map<String, Object>> toLines) {
        for (var link : ofDocument(from)) for (int i = 0; i < Math.min(fromLines.size(), toLines.size()); i++) {
            if (link.documentLine().equals(fromLines.get(i).get("id"))) add(link.orderType(), link.order(), link.line(), CREDITED, type, to, (UUID) toLines.get(i).get("id"), BigDecimal.ZERO, "WAITING");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void posted(UUID document, List<Map<String, Object>> lines) {
        var left = new ArrayList<UUID>();
        for (var line : lines) {
            left.add((UUID) line.get("id"));
            db.execute("UPDATE accounting.order_link SET state = 'DONE', quantity = ?, value = ? WHERE document_line_id = ?::uuid", ((BigDecimal) line.get("quantity")).multiply(size(line)), line.get("amount"), line.get("id"));
        }
        db.execute("UPDATE accounting.order_link SET state = 'CANCELLED' WHERE document_id = ?::uuid AND NOT document_line_id = ANY(?::uuid[])", document, left.toArray(UUID[]::new));
    }

    @EventListener
    @Order(FIRST)
    void split(Goods.Split split) {
        var links = ofDocument(split.original());
        for (var line : split.lines()) for (var link : links) {
            if (!link.type().equals(split.type()) || !link.state().equals("WAITING") || !link.documentLine().equals(line.original())) continue;
            db.execute("UPDATE accounting.order_link SET quantity = ?, state = ? WHERE document_line_id = ?::uuid AND order_id = ?::uuid AND order_line_id = ?::uuid AND state = 'WAITING'",
                    line.remaining(), line.remaining().signum() == 0 ? "CANCELLED" : "WAITING", line.original(), link.order(), link.line());
            add(link.orderType(), link.order(), link.line(), link.way(), split.type(), split.shipment(), line.line(), line.quantity(), "WAITING");
        }
    }

    @EventListener
    @Order(FIRST)
    void moved(Goods.Done done) {
        if (done.cancelled()) {
            db.execute("UPDATE accounting.order_link SET state = 'CANCELLED' WHERE document_id = ?::uuid", done.id());
            return;
        }
        var links = ofDocument(done.id());
        for (var link : links) {
            var line = done.lines().stream().filter(l -> l.line().equals(link.documentLine())).findFirst().orElse(null);
            if (line == null) {
                db.execute("UPDATE accounting.order_link SET state = 'CANCELLED' WHERE document_line_id = ?::uuid", link.documentLine());
                continue;
            }
            db.execute("UPDATE accounting.order_link SET state = 'DONE', quantity = ?, value = ?, moved_on = ?::date WHERE document_line_id = ?::uuid", line.quantity(), line.value(), done.date(), link.documentLine());
            if (line.restLine() != null) add(link.orderType(), link.order(), link.line(), link.way(), done.type(), done.restId(), line.restLine(), link.quantity().subtract(line.quantity()).max(BigDecimal.ZERO), "WAITING");
        }
    }
}
