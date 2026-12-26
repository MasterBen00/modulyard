package com.modulyard.website.internal;

import com.modulyard.accounting.OrderLinks;
import com.modulyard.platform.CashOnDelivery;
import com.modulyard.sales.Sales;
import java.math.BigDecimal;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Online orders with cash on delivery. The first parcel of an order brings the money for all of it, as the customer was told. */
@Component
class StoreCash implements CashOnDelivery {

    private final DSLContext db;

    StoreCash(DSLContext db) { this.db = db; }

    @Override
    public BigDecimal due(String recordType, UUID recordId) {
        var row = db.fetchOne("SELECT total FROM website.store_order o WHERE pay = 'CASH' AND paid_on IS NULL AND NOT collect AND state IN ('OPEN', 'SENT') AND " + (recordType.equals(Sales.ORDER) ? "order_id = ?::uuid"
                : "order_id = (SELECT l.order_id FROM accounting.order_link l WHERE l.document_id = ?::uuid AND l.way = '" + OrderLinks.MOVED + "' LIMIT 1) AND NOT EXISTS (SELECT 1 FROM accounting.order_link f WHERE f.order_id = o.order_id AND f.way = '" + OrderLinks.MOVED + "' AND f.state = 'DONE' AND f.document_id < ?::uuid)"),
                recordType.equals(Sales.ORDER) ? new Object[] {recordId} : new Object[] {recordId, recordId});
        return row == null ? BigDecimal.ZERO : row.get(0, BigDecimal.class);
    }
}
