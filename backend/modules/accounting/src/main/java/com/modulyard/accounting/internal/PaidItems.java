package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.ItemsPaid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Tells other modules which items of an invoice are paid. What was credited does not count, also when the credit is what settled the invoice. */
@Component
class PaidItems {

    private final DSLContext db;
    private final ApplicationEventPublisher events;

    PaidItems(DSLContext db, ApplicationEventPublisher events) {
        this.db = db;
        this.events = events;
    }

    @EventListener
    void posted(com.modulyard.accounting.DocumentPosted d) { if (d.type().equals(Accounting.INVOICE)) tell(d.id()); }

    @EventListener
    void settled(com.modulyard.accounting.InvoiceSettled i) { tell(i.invoice()); }

    private void tell(UUID document) {
        var doc = db.fetchOne("SELECT f.id, f.contact_id, f.number, f.date, f.state FROM accounting.invoice d JOIN accounting.invoice f ON f.id = CASE WHEN d.kind = 'CREDIT' THEN d.against_id ELSE d.id END WHERE d.id = ?::uuid", document);
        if (doc == null) return;
        var id = doc.get(0, UUID.class);
        var lines = !doc.get(4).equals("PAID") ? List.<ItemsPaid.Line>of() : db.fetch("""
                SELECT l.item_id, sum(CASE WHEN d.id = ?::uuid THEN l.quantity ELSE -l.quantity END) FROM accounting.invoice d JOIN accounting.invoice_line l ON l.parent_id = d.id
                 WHERE l.item_id IS NOT NULL AND (d.id = ?::uuid OR d.against_id = ?::uuid AND d.kind = 'CREDIT' AND d.state <> 'DRAFT') GROUP BY l.item_id HAVING sum(CASE WHEN d.id = ?::uuid THEN l.quantity ELSE -l.quantity END) > 0""", id, id, id, id)
                .map(r -> new ItemsPaid.Line(r.get(0, UUID.class), r.get(1, BigDecimal.class)));
        events.publishEvent(new ItemsPaid(doc.get(1, UUID.class), Accounting.INVOICE, id, doc.get(2, String.class), doc.get(3, LocalDate.class), lines));
    }
}
