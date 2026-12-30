package com.modulyard.website.internal;

import com.modulyard.accounting.OrderLinks;
import com.modulyard.platform.CashOnDelivery;
import com.modulyard.sales.Sales;
import java.math.BigDecimal;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Online orders with cash on delivery. The first parcel of an order brings the money for all of it, as the customer was told. */
@Component
class StoreCash implements CashOnDelivery {

    private final DSLContext db;

    private final ObjectProvider<StoreOrders> orders;

    StoreCash(DSLContext db, ObjectProvider<StoreOrders> orders) {
        this.db = db;
        this.orders = orders;
    }

    @Override
    public BigDecimal due(String recordType, UUID recordId) {
        var row = db.fetchOne("SELECT total FROM website.store_order o WHERE pay = 'CASH' AND paid_on IS NULL AND NOT collect AND state IN ('OPEN', 'SENT') AND " + (recordType.equals(Sales.ORDER) ? "order_id = ?::uuid"
                : "order_id = (SELECT l.order_id FROM accounting.order_link l WHERE l.document_id = ?::uuid AND l.way = '" + OrderLinks.MOVED + "' LIMIT 1) AND NOT EXISTS (SELECT 1 FROM accounting.order_link f WHERE f.order_id = o.order_id AND f.way = '" + OrderLinks.MOVED + "' AND f.state = 'DONE' AND f.document_id < ?::uuid)"),
                recordType.equals(Sales.ORDER) ? new Object[] {recordId} : new Object[] {recordId, recordId});
        return row == null ? BigDecimal.ZERO : row.get(0, BigDecimal.class);
    }

    private org.jooq.Record order(String recordType, UUID recordId) {
        return db.fetchOne("SELECT id, paid_on FROM website.store_order WHERE pay = 'CASH' AND " + (recordType.equals(Sales.ORDER) ? "order_id = ?::uuid"
                : "order_id = (SELECT order_id FROM accounting.order_link WHERE document_id = ?::uuid AND way = '" + OrderLinks.MOVED + "' LIMIT 1)"), recordId);
    }

    @Override
    public boolean settled(String recordType, UUID recordId) {
        var order = order(recordType, recordId);
        return order != null && order.get(1) != null;
    }

    @Override
    public UUID received(String recordType, UUID recordId, BigDecimal amount, UUID account) {
        var order = order(recordType, recordId);
        return order == null ? null : orders.getObject().paidAtTheDoor(order.get(0, UUID.class), amount, account);
    }
}
