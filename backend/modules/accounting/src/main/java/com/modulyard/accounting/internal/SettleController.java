package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What settled what, and matching what is still open. */
@RestController
@RequestMapping("/api/accounting")
class SettleController {

    record Done(UUID id, String type, UUID sourceId, String number, BigDecimal amount, LocalDate date) {}
    record View(Settlements.Item item, List<Done> settled, List<Settlements.Item> choices) {}
    record Match(UUID owed, UUID paid, BigDecimal amount) {}

    private final Settlements settlements;
    private final Records records;
    private final DSLContext db;

    SettleController(Settlements settlements, Records records, DSLContext db) {
        this.settlements = settlements;
        this.records = records;
        this.db = db;
    }

    @GetMapping("/open/{type}/{id}")
    @Transactional(readOnly = true)
    public View view(@PathVariable String type, @PathVariable UUID id) {
        if (!List.of(Accounting.INVOICE, Accounting.BILL, Accounting.RECEIPT, Accounting.SUPPLIER_PAYMENT).contains(type)) throw Problem.notFound();
        records.get(type, id);
        var item = settlements.of(id);
        if (item == null) return new View(null, List.of(), List.of());
        var settled = db.resultQuery("""
                SELECT s.id, o.source_type, o.source_id, o.number, coalesce(s.foreign_amount, s.amount), s.date FROM accounting.settlement s
                  JOIN accounting.open_item o ON o.id = CASE WHEN s.owed_id = ?::uuid THEN s.paid_id ELSE s.owed_id END
                 WHERE ?::uuid IN (s.owed_id, s.paid_id) AND s.undone_at IS NULL ORDER BY s.date, s.id
                """, item.id(), item.id()).fetch(r -> new Done(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, LocalDate.class)));
        return new View(item, settled, item.left().signum() > 0 && Actor.current().can(AccountingTypes.SETTLE) ? settlements.opposite(item) : List.of());
    }

    @PostMapping("/settle")
    @Transactional
    public void settle(@RequestBody Match match) {
        Actor.current().require(AccountingTypes.SETTLE);
        settlements.settle(match.owed(), match.paid(), match.amount(), null, true);
    }

    @DeleteMapping("/settle/{id}")
    @Transactional
    public void undo(@PathVariable UUID id) {
        Actor.current().require(AccountingTypes.SETTLE);
        settlements.undo(id);
    }
}
