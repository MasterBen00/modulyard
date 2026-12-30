package com.modulyard.inventory.internal;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.inventory.Inventory;
import com.modulyard.inventory.internal.StockBook.Side;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/**
 * Adds freight, duty and the like to the cost of goods that came in. The bill for it is booked on the account "Freight and duty to share",
 * and this takes it off again. For goods that were sold already, their part goes to the cost of sales.
 */
@Component
class ExtraCosts {

    static final String POST = Inventory.LANDED_COST + ".post";

    private record Share(UUID receipt, UUID item, BigDecimal quantity, BigDecimal value) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final StockBook book;
    private final Numbers numbers;
    private final Company.Current companies;

    ExtraCosts(DSLContext db, ObjectProvider<Records> records, StockBook book, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.book = book;
        this.numbers = numbers;
        this.companies = companies;
    }

    void check(Draft d) {
        d.setIfEmpty("number", "Draft");
        d.setIfEmpty("state", "WAITING");
        d.setIfEmpty("splitBy", "VALUE");
        d.setIfEmpty("date", companies.get().today());
        var receipts = d.lines("receipts");
        if (receipts.isEmpty()) d.problem("receipts", "Add at least one goods receipt.");
        var seen = new java.util.HashSet<Object>();
        for (int i = 0; i < receipts.size(); i++) {
            var id = receipts.get(i).get("receiptId");
            if (!seen.add(id)) d.problem("receipts." + i + ".receiptId", "This one is on the list twice.");
            else if (db.fetchOne("SELECT 1 FROM inventory.receipt WHERE id = ?::uuid AND state = 'DONE' LIMIT 1", id) == null) d.problem("receipts." + i + ".receiptId", "These goods have not come in yet.");
        }
        int decimals = Company.decimals(companies.get().currencyCode());
        var total = BigDecimal.ZERO.setScale(decimals);
        if (d.lines("costs").isEmpty()) d.problem("costs", "Add at least one cost.");
        for (var c : d.lines("costs")) if (c.get("amount") instanceof BigDecimal a) total = total.add(a.setScale(decimals, RoundingMode.HALF_UP));
        d.set("total", total);
        if (!d.problems().isEmpty()) return;
        d.set("shares", shares(d, total, decimals));
        // The account is there from the first draft on, so the bill can be booked on it.
        if (book.hasBooks()) book.account(Side.LANDED);
    }

    private List<Map<String, Object>> shares(Draft d, BigDecimal total, int decimals) {
        var ids = d.lines("receipts").stream().map(l -> (UUID) l.get("receiptId")).toArray(UUID[]::new);
        // What belongs to somebody else has no value here.
        var goods = db.resultQuery("""
                SELECT m.source_id, m.item_id, sum(m.quantity), sum(m.value) FROM inventory.move m WHERE m.source_id = ANY(?::uuid[]) AND m.from_id IS NULL AND m.owner_contact_id IS NULL AND m.quantity > 0
                 GROUP BY m.source_id, m.item_id ORDER BY m.source_id, m.item_id""", (Object) ids).fetch(r -> new Share(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class)));
        boolean byValue = "VALUE".equals(d.get("splitBy"));
        var whole = goods.stream().map(g -> byValue ? g.value() : g.quantity()).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (whole.signum() <= 0) {
            d.problem("splitBy", goods.isEmpty() ? "None of these goods are your own." : "These goods have no value. Share by quantity instead.");
            return List.of();
        }
        var lines = new ArrayList<Map<String, Object>>();
        var left = total;
        var rest = whole;
        for (var g : goods) {
            var weight = byValue ? g.value() : g.quantity();
            // Each takes its part of what is left, so nothing is lost by rounding.
            var part = rest.signum() == 0 ? BigDecimal.ZERO : left.multiply(weight).divide(rest, decimals, RoundingMode.HALF_UP);
            left = left.subtract(part);
            rest = rest.subtract(weight);
            lines.add(new HashMap<>(Map.of("receiptId", g.receipt(), "itemId", g.item(), "quantity", g.quantity(), "value", g.value(), "amount", part)));
        }
        return lines;
    }

    void post(Rec doc) {
        if (doc.number("total").signum() == 0) throw Problem.conflict("The costs add up to nothing.");
        var shares = doc.lines("shares");
        var items = shares.stream().map(s -> (UUID) s.get("itemId")).distinct().toList();
        book.lock(items);
        var number = numbers.next("LC", doc.date("date"));
        var work = book.start(Inventory.LANDED_COST, doc.id(), number, doc.date("date"), null, items);
        for (var s : shares) if (((BigDecimal) s.get("amount")).signum() != 0) book.correct(work, (UUID) s.get("receiptId"), (UUID) s.get("itemId"), (BigDecimal) s.get("quantity"), (BigDecimal) s.get("amount"), Side.LANDED);
        records.getObject().set(Inventory.LANDED_COST, doc.id(), Map.of("number", number, "state", "DONE"), "posted");
        book.finish(work, "Extra costs of goods, " + number);
    }

    @Configuration
    static class Types {

        @Bean
        RecordType landedCost(ExtraCosts costs) {
            return new RecordType(Inventory.LANDED_COST, "Extra cost", "Extra costs", "inventory.landed_cost", "number", Field.text("number", "Number").asReadOnly().searchable(),
                    Field.choice("state", "State", "WAITING", "Draft", "DONE", "Posted").asReadOnly(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY").asRequired(),
                    Field.choice("splitBy", "Share by", "VALUE", "What the goods cost", "QUANTITY", "Quantity").startingWith("VALUE").asRequired(),
                    Field.lines("receipts", "Goods that came in", "inventory.landed_cost_receipt", Field.link("receiptId", "Goods receipt", Inventory.RECEIPT).asRequired()),
                    Field.lines("costs", "Costs", "inventory.landed_cost_part", Field.text("description", "What for").asRequired(), Field.of("amount", "Amount", Kind.MONEY).asRequired()),
                    Field.lines("shares", "Added to", "inventory.landed_cost_share", Field.link("receiptId", "Goods receipt", Inventory.RECEIPT).asReadOnly(), Field.link("itemId", "Item", Catalogue.ITEM).asReadOnly(), Field.of("quantity", "Quantity", Kind.DECIMAL).asReadOnly(),
                            Field.of("value", "Cost before", Kind.MONEY).asReadOnly(), Field.of("amount", "Extra cost", Kind.MONEY).asReadOnly()),
                    Field.of("total", "Total", Kind.MONEY).asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-date").beforeSave(costs::check).lockedWhen(r -> r.is("state", "DONE") ? Optional.of("This was posted. Add another one with a minus amount to correct it.") : Optional.empty())
                    .beforeArchive(r -> { if (r.is("state", "DONE")) throw Problem.conflict("This was posted, so it stays."); })
                    .action(new Action("post", "Add to the cost of the goods", POST, true, r -> r.is("state", "WAITING"), costs::post));
        }

        @Bean NumberSeries extraCostNumbers() { return new NumberSeries("LC", "Extra costs of goods"); }
    }
}
