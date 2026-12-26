package com.modulyard.inventory.internal;

import com.modulyard.inventory.Inventory;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Batches that must stay where they are, and finding everybody who already got some. */
@Component
class Recalls {

    /**
     * The batch, and every batch made with it, however many steps later. Goods made from something bad are bad too.
     * A document that used a batch and brought in others is where one became the other.
     */
    private static final String FAMILY = """
            WITH RECURSIVE family(id, steps) AS (
                SELECT ?::uuid, 0
                UNION SELECT made.lot_id, steps + 1 FROM family f JOIN inventory.move used ON used.lot_id = f.id AND used.to_id IS NULL AND used.reason = 'Used in production'
                  JOIN inventory.move made ON made.source_id = used.source_id AND made.from_id IS NULL AND made.reason = 'Made' AND made.lot_id IS NOT NULL WHERE steps < 10), lots AS (SELECT DISTINCT id FROM family)
            """;

    record Batch(UUID id, String item, String number, String state, BigDecimal here, String unit) {}
    record Who(UUID id, String name, String email, String phone, String number, BigDecimal quantity, String unit, LocalDate last, OffsetDateTime told) {}
    record Overview(List<Batch> batches, List<Who> customers) {}

    private final DSLContext db;
    private final StockBook book;
    private final StockDocuments documents;
    private final ObjectProvider<Records> records;
    private final Jobs jobs;
    private final History history;
    private final Company.Current companies;

    Recalls(DSLContext db, StockBook book, StockDocuments documents, ObjectProvider<Records> records, Jobs jobs, History history, Company.Current companies) {
        this.db = db;
        this.book = book;
        this.documents = documents;
        this.records = records;
        this.jobs = jobs;
        this.history = history;
        this.companies = companies;
    }

    void check(Draft d) {
        d.setIfEmpty("state", "FINE");
        if (d.text("state").equals("FINE")) d.set("holdReason", null);
        else if (d.get("holdReason") == null) d.problem("holdReason", "Say why, so others know.");
    }

    /** What was promised from a held batch is taken back, and those deliveries look for other goods. A batch that is fine again goes to whoever waits. */
    void changed(Rec lot) {
        var item = lot.link("itemId");
        book.lock(List.of(item));
        var warehouses = db.fetch("SELECT DISTINCT p.warehouse_id FROM inventory.stock s JOIN inventory.location p ON p.id = s.location_id WHERE s.lot_id = ?::uuid AND s.quantity > 0 ORDER BY 1", lot.id()).getValues(0, UUID.class);
        if (!lot.text("state").equals("FINE")) {
            var deliveries = db.fetch("""
                    SELECT DISTINCT r.delivery_id FROM inventory.reservation r JOIN inventory.stock s ON s.id = r.stock_id WHERE s.lot_id = ?::uuid AND r.delivery_id IS NOT NULL ORDER BY 1""", lot.id()).getValues(0, UUID.class);
            db.execute("DELETE FROM inventory.reservation r USING inventory.stock s WHERE s.id = r.stock_id AND s.lot_id = ?::uuid", lot.id());
            db.execute("UPDATE inventory.stock SET reserved = 0 WHERE lot_id = ?::uuid AND reserved > 0", lot.id());
            Actor.withModuleRights(() -> {
                for (var id : deliveries) records.getObject().set(Inventory.DELIVERY, id, Map.of("state", "WAITING", "reserving", true), "batch " + lot.text("number") + " is held");
                return null;
            });
        }
        for (var warehouse : warehouses) documents.reserveWaiting(warehouse, List.of(item));
    }

    @Transactional(readOnly = true)
    Overview overview(UUID lot) {
        Actor.current().require(InventoryTypes.SEE);
        records.getObject().get(Inventory.LOT, lot);
        var batches = db.resultQuery(FAMILY + """
                SELECT b.id, i.name, b.number, b.state, (SELECT coalesce(sum(s.quantity), 0) FROM inventory.stock s WHERE s.lot_id = b.id), u.symbol
                  FROM lots l JOIN inventory.lot b ON b.id = l.id JOIN catalogue.item i ON i.id = b.item_id JOIN catalogue.unit u ON u.id = i.unit_id ORDER BY b.id <> ?::uuid, i.name, b.number""", lot, lot)
                .fetch(r -> new Batch(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, String.class)));
        return new Overview(batches, customers(lot));
    }

    /** Everybody who still has some: what went to them, less what came back. */
    private List<Who> customers(UUID lot) {
        return db.resultQuery(FAMILY + """
                SELECT c.id, c.name, c.email, c.phone, b.number, sum(CASE WHEN m.to_id IS NULL THEN m.quantity ELSE -m.quantity END), u.symbol, max(m.date) FILTER (WHERE m.to_id IS NULL),
                       (SELECT max(n.at) FROM inventory.recall_notice n WHERE n.contact_id = c.id AND n.lot_id = ?::uuid)
                  FROM lots l JOIN inventory.move m ON m.lot_id = l.id JOIN contacts.contact c ON c.id = m.contact_id JOIN inventory.lot b ON b.id = l.id JOIN catalogue.item i ON i.id = b.item_id JOIN catalogue.unit u ON u.id = i.unit_id
                 WHERE (m.from_id IS NULL) <> (m.to_id IS NULL) AND (m.to_id IS NULL AND m.reason = 'Delivered' OR m.from_id IS NULL AND m.reason = 'Returned by customer')
                 GROUP BY c.id, b.id, u.symbol HAVING sum(CASE WHEN m.to_id IS NULL THEN m.quantity ELSE -m.quantity END) > 0 ORDER BY c.name, b.number""", lot, lot)
                .fetch(r -> new Who(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, String.class), r.get(7, LocalDate.class), r.get(8, OffsetDateTime.class)));
    }

    /** Holds every batch made with this one too. */
    @Transactional
    int holdAll(UUID lot) {
        var first = records.getObject().lock(Inventory.LOT, lot);
        if (first.text("state").equals("FINE")) throw Problem.conflict("Hold or recall this batch first.");
        int held = 0;
        for (var b : overview(lot).batches()) {
            if (!b.state().equals("FINE")) continue;
            var other = records.getObject().lock(Inventory.LOT, b.id());
            records.getObject().change(Inventory.LOT, b.id(), other.version(), Map.of("state", first.text("state"), "holdReason", "Made with " + first.text("number") + ": " + first.text("holdReason")));
            held++;
        }
        return held;
    }

    /** @return how many got an email; customers without an address have to be called */
    @Transactional
    int tell(UUID lot, String message) {
        Actor.current().require(InventoryTypes.RECALL);
        var doc = records.getObject().lock(Inventory.LOT, lot);
        if (!doc.text("state").equals("RECALLED")) throw Problem.conflict("Mark this batch as recalled first.");
        if (message == null || message.isBlank()) throw Problem.invalidField("message", "Write what the customer should do.");
        if (message.length() > 5000) throw Problem.invalidField("message", "Use at most 5,000 letters.");
        var company = companies.get();
        int sent = 0;
        var done = new java.util.HashSet<UUID>();
        for (var who : customers(lot)) {
            if (who.email() == null || who.told() != null || !done.add(who.id())) continue;
            jobs.add(Email.KIND, new Email(who.email(), "Please read: " + doc.labels().get("itemId") + " is called back", "Hello " + who.name() + ",\n\n" + message.strip() + "\n\n" + company.name()));
            db.execute("INSERT INTO inventory.recall_notice (company_id, lot_id, contact_id, message, made_by) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::uuid)", company.id(), lot, who.id(), message.strip(), Actor.current().userId());
            sent++;
        }
        if (sent > 0) history.add(Inventory.LOT, lot, "told " + sent + (sent == 1 ? " customer" : " customers") + " about the recall");
        return sent;
    }
}
