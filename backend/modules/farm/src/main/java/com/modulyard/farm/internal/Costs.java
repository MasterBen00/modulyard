package com.modulyard.farm.internal;

import com.modulyard.accounting.Ledger;
import com.modulyard.inventory.Workshop;
import com.modulyard.inventory.Workshop.Doc;
import com.modulyard.inventory.Workshop.Moved;
import com.modulyard.inventory.Workshop.Need;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * What a planting, a group of animals or a field costs. Seed, feed and sprays leave the stock and stand as goods in work, until a
 * harvest or a day's produce takes their value back into the stock. What is left at the end becomes a cost.
 */
@Component
class Costs {

    /** Exactly one of the three is set. */
    record Subject(UUID planting, UUID herd, UUID field) {
        static Subject planting(UUID id) { return new Subject(id, null, null); }
        static Subject herd(UUID id) { return new Subject(null, id, null); }
        static Subject field(UUID id) { return new Subject(null, null, id); }
        String column() { return planting != null ? "planting_id" : herd != null ? "herd_id" : "field_id"; }
        UUID id() { return planting != null ? planting : herd != null ? herd : field; }
    }

    private final DSLContext db;
    private final Workshop workshop;
    private final Ledger ledger;
    private final Company.Current companies;

    Costs(DSLContext db, Workshop workshop, Ledger ledger, Company.Current companies) {
        this.db = db;
        this.workshop = workshop;
        this.ledger = ledger;
        this.companies = companies;
    }

    int decimals() { return Company.decimals(companies.get().currencyCode()); }

    void add(Subject s, UUID task, LocalDate day, String kind, String text, UUID item, BigDecimal quantity, String lot, BigDecimal amount, BigDecimal inWork) {
        db.execute("INSERT INTO farm.cost (company_id, planting_id, herd_id, field_id, task_id, day, kind, text, item_id, quantity, lot, amount, in_work) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::date, ?, ?, ?::uuid, ?, ?, ?, ?)",
                Actor.current().requireCompany(), s.planting(), s.herd(), s.field(), task, day, kind, text, item, quantity, lot, amount, inWork);
    }

    BigDecimal inWork(Subject s) { return db.fetchSingle("SELECT coalesce(sum(in_work), 0) FROM farm.cost WHERE " + s.column() + " = ?::uuid", s.id()).get(0, BigDecimal.class); }

    /** Takes goods out of the stock for this planting, group or field. */
    List<Moved> use(Doc doc, UUID warehouse, Subject s, UUID task, String text, List<Need> needs) {
        if (needs.isEmpty()) return List.of();
        workshop.lock(needs.stream().map(Need::item).distinct().sorted().toList());
        var moved = workshop.use(doc, warehouse, needs);
        for (var m : moved) add(s, task, doc.date(), "GOODS", text, m.item(), m.quantity(), m.lotNumber(), m.value(), m.value());
        return moved;
    }

    /** Puts something the farm made into the stock, worth at most what stands in work. @return its value */
    BigDecimal make(Doc doc, UUID warehouse, Subject s, UUID item, BigDecimal quantity, String lot, LocalDate bestBefore, BigDecimal wanted, String text) {
        workshop.lock(List.of(item));
        var value = wanted.setScale(decimals(), RoundingMode.HALF_UP).min(inWork(s)).max(BigDecimal.ZERO);
        workshop.make(doc, warehouse, item, quantity, workshop.tracking(item).equals("BATCH") ? List.of(lot) : List.of(), bestBefore, value, false);
        if (value.signum() > 0) add(s, null, doc.date(), "OUT", text, item, quantity, lot, BigDecimal.ZERO, value.negate());
        return value;
    }
    BigDecimal unitCost(UUID item) { return workshop.unitCost(item); }
    String tracking(UUID item) { return workshop.tracking(item); }

    /** Nothing more comes out of it: the rest of the value becomes a cost of this day. */
    void close(Doc doc, Subject s, String text) {
        var left = inWork(s);
        if (left.signum() == 0) return;
        add(s, null, doc.date(), "OUT", text, null, null, null, BigDecimal.ZERO, left.negate());
        var work = workshop.workAccount();
        if (work == null) return;
        var cost = ledger.accountOrAdd("FARM_COST", "5930", "Crops and animals", "COST_OF_SALES");
        ledger.post(new Ledger.Posting(doc.date(), "STOCK", text, new Ledger.Source(doc.type(), doc.id(), doc.number()), List.of(Ledger.Line.of(cost, left), Ledger.Line.of(work, left.negate())), List.of()));
    }
}
