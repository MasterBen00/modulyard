package com.modulyard.sales.internal;

import com.modulyard.platform.BoughtFor;
import com.modulyard.sales.Sales;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Goods bought because a customer ordered them. */
@Component
class OrderBuying implements BoughtFor {

    private final DSLContext db;
    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.accounting.OrderLinks> links;
    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.catalogue.Goods> goods;

    OrderBuying(DSLContext db, org.springframework.beans.factory.ObjectProvider<com.modulyard.accounting.OrderLinks> links, org.springframework.beans.factory.ObjectProvider<com.modulyard.catalogue.Goods> goods) {
        this.db = db;
        this.links = links;
        this.goods = goods;
    }

    private java.util.stream.Stream<com.modulyard.accounting.OrderLinks.Link> waiting(UUID id) {
        return links.getObject().ofOrder(id).stream().filter(l -> l.state().equals("WAITING") && l.way().equals(com.modulyard.accounting.OrderLinks.MOVED));
    }

    @Override
    public Straight straight(UUID id) {
        if (waiting(id).findAny().isEmpty()) return null;
        var row = db.fetchSingle("SELECT o.contact_id, c.name, o.address, o.warehouse_id FROM sales.sales_order o JOIN contacts.contact c ON c.id = o.contact_id WHERE o.id = ?::uuid", id);
        return new Straight(row.get(0, UUID.class), row.get(1, String.class), row.get(2, String.class), row.get(3, UUID.class));
    }

    @Override
    public void brought(UUID id, String document, UUID documentId, List<Brought> brought) {
        // An order may wait on one delivery only, so the first is the one.
        waiting(id).findFirst().ifPresent(l -> goods.getObject().sendOn(documentId, l.type(), l.document(), brought.stream().map(b -> new com.modulyard.catalogue.Goods.Line(b.item(), null, b.quantity(), null, b.lots())).toList()));
    }

    @Override public Kind kind() { return Kind.SALES_ORDER; }
    @Override public String type() { return Sales.ORDER; }
    @Override public String title() { return "Customer order"; }
    @Override public UUID person(UUID id) { return db.fetchSingle("SELECT owner_id FROM sales.sales_order WHERE id = ?::uuid", id).get(0, UUID.class); }

    @Override
    public List<Need> needs(UUID id) {
        return db.resultQuery("""
                SELECT l.item_id, sum((l.quantity - coalesce(l.delivered, 0)) * coalesce(p.quantity, 1)) FROM sales.sales_order o JOIN sales.sales_order_line l ON l.parent_id = o.id JOIN catalogue.item i ON i.id = l.item_id LEFT JOIN catalogue.item_pack p ON p.parent_id = l.item_id AND p.unit_id = l.unit_id
                 WHERE o.id = ?::uuid AND o.state = 'CONFIRMED' AND i.kind = 'GOODS' GROUP BY l.item_id HAVING sum((l.quantity - coalesce(l.delivered, 0)) * coalesce(p.quantity, 1)) > 0 ORDER BY min(l.position)""", id)
                .fetch(r -> new Need(r.get(0, UUID.class), r.get(1, BigDecimal.class)));
    }
}
