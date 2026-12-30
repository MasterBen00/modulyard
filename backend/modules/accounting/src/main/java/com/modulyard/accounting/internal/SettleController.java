package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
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

    record View(Settlements.Item item, List<Settlements.Allocation> settled, List<Settlements.Item> choices) {}
    record Match(UUID owed, UUID paid, BigDecimal amount) {}

    private final Settlements settlements;
    private final Records records;

    SettleController(Settlements settlements, Records records) {
        this.settlements = settlements;
        this.records = records;
    }

    @GetMapping("/open/{type}/{id}")
    @Transactional(readOnly = true)
    public View view(@PathVariable String type, @PathVariable UUID id) {
        if (!List.of(Accounting.INVOICE, Accounting.BILL, Accounting.RECEIPT, Accounting.SUPPLIER_PAYMENT).contains(type)) throw Problem.notFound();
        records.get(type, id);
        var item = settlements.of(id);
        if (item == null) return new View(null, List.of(), List.of());
        return new View(item, settlements.allocations(item), item.left().signum() > 0 && Actor.current().can(AccountingTypes.SETTLE) ? settlements.opposite(item) : List.of());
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
