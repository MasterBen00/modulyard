package com.modulyard.sales.internal;

import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.Settlements;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.contacts.ContactLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.Sales;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sales")
class SalesController {

    /**
     * @param why how the list price was found, step by step; @param off how far the real price is below the list price, in percent
     * @param cost and margin only for people who may see them; @param available what is free in stock, or null when it is not counted
     */
    record Line(String description, List<String> why, BigDecimal list, BigDecimal price, BigDecimal discount, BigDecimal off, BigDecimal tax, BigDecimal amount, BigDecimal cost, BigDecimal margin, boolean low, BigDecimal needed, BigDecimal available, LocalDate nextOn) {}
    record Credit(BigDecimal limit, BigDecimal owed, BigDecimal overdue, String problem) {}
    record FulfillmentLine(UUID id, String description, BigDecimal ordered, BigDecimal delivered, BigDecimal remaining, BigDecimal returned, BigDecimal netBilled) {}
    record Fulfillment(LocalDate promisedOn, List<FulfillmentLine> lines) {}
    record Insight(List<Line> lines, BigDecimal margin, BigDecimal marginPercent, BigDecimal minMargin, Credit credit, Fulfillment fulfillment) {}

    private final DSLContext db;
    private final Records records;
    private final SalesRules rules;
    private final Orders orders;
    private final OrderLinks links;
    private final Settlements settlements;
    private final ItemLookup items;
    private final ContactLookup contacts;
    private final ObjectProvider<Goods> goods;
    private final History history;
    private final Offers offers;
    private final Company.Current companies;

    SalesController(DSLContext db, Records records, SalesRules rules, Orders orders, OrderLinks links, Settlements settlements, ItemLookup items, ContactLookup contacts, ObjectProvider<Goods> goods, History history, Offers offers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.rules = rules;
        this.orders = orders;
        this.links = links;
        this.settlements = settlements;
        this.items = items;
        this.contacts = contacts;
        this.goods = goods;
        this.history = history;
        this.offers = offers;
        this.companies = companies;
    }

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public SalesRules.Settings settings() {
        Actor.current().require(SalesTypes.SETTINGS);
        return rules.settings();
    }

    @PutMapping("/settings")
    @Transactional
    public void change(@RequestBody SalesRules.Settings next) {
        var actor = Actor.current();
        actor.require(SalesTypes.SETTINGS);
        if (next.minMargin() == null || next.minMargin().signum() < 0 || next.minMargin().compareTo(BigDecimal.valueOf(100)) > 0) throw Problem.invalidField("minMargin", "Use between 0 and 100.");
        if (next.quoteDays() < 1 || next.quoteDays() > 730) throw Problem.invalidField("quoteDays", "Use between 1 and 730 days.");
        if (next.overdueDays() != null && (next.overdueDays() < 0 || next.overdueDays() > 3650)) throw Problem.invalidField("overdueDays", "This cannot be below zero.");
        db.execute("INSERT INTO sales.settings (company_id, min_margin, quote_days, overdue_days) VALUES (?::uuid, ?, ?, ?) ON CONFLICT (company_id) DO UPDATE SET min_margin = excluded.min_margin, quote_days = excluded.quote_days, overdue_days = excluded.overdue_days",
                actor.requireCompany(), next.minMargin(), next.quoteDays(), next.overdueDays());
        history.add("company", actor.companyId(), "changed sales settings");
    }

    /** What a seller wants to know next to a quote or order: how prices came about, what is earned, what is in stock, and whether the customer pays. */
    @GetMapping("/insight/{type}/{id}")
    @Transactional(readOnly = true)
    public Insight insight(@PathVariable String type, @PathVariable UUID id) {
        if (!type.equals(Sales.QUOTE) && !type.equals(Sales.ORDER)) throw Problem.notFound();
        var doc = records.get(type, id);
        boolean seesCost = Actor.current().can(SalesTypes.MARGIN);
        var least = rules.settings().minMargin();
        var contact = doc.link("contactId");
        var sums = type.equals(Sales.ORDER) ? orders.sums(doc) : null;
        var state = doc.text("state");
        BigDecimal earned = BigDecimal.ZERO, sold = BigDecimal.ZERO;
        boolean known = true;
        var lines = new ArrayList<Line>();
        var fulfillmentLines = new ArrayList<FulfillmentLine>();
        for (var line : doc.lines("lines")) {
            var lineId = (UUID) line.get("id");
            var description = (String) line.get("description");
            var quantity = (BigDecimal) line.get("quantity");
            var net = doc.yes("taxIncluded") ? ((BigDecimal) line.get("amount")).subtract((BigDecimal) line.get("tax")) : (BigDecimal) line.get("amount");
            var found = rules.list(line, contact, doc.date("date"));
            var item = line.get("itemId") == null ? null : items.get((UUID) line.get("itemId"));
            var size = links.size(line);
            BigDecimal cost = null, percent = null;
            if (item != null && item.cost() != null) {
                cost = item.cost().multiply(size).multiply(quantity);
                if (net.signum() != 0) percent = net.subtract(cost).multiply(BigDecimal.valueOf(100)).divide(net, 1, RoundingMode.HALF_UP);
            }
            if (!SalesRules.leftOut(line)) {
                sold = sold.add(net);
                if (cost == null) known = known && item == null;
                earned = earned.add(cost == null ? net : net.subtract(cost));
            }
            BigDecimal needed = null, available = null;
            LocalDate next = null;
            boolean byStock = goods.getIfAvailable() != null && item != null && item.stocked();
            var sum = sums == null ? null : sums.get(lineId);
            if (byStock && !List.of("DONE", "CANCELLED").contains(state)) {
                var level = goods.getObject().level(item.id(), doc.values().containsKey("warehouseId") ? doc.link("warehouseId") : null);
                needed = (sum == null ? quantity : quantity.subtract(sum.moved())).max(BigDecimal.ZERO);
                available = level.available().divide(size, 3, RoundingMode.FLOOR).stripTrailingZeros();
                next = level.nextOn();
            }
            if (sum != null && !SalesRules.leftOut(line)) {
                var remaining = byStock && state.equals("DONE") ? BigDecimal.ZERO : needed;
                fulfillmentLines.add(new FulfillmentLine(lineId, description, quantity, byStock ? sum.moved() : null,
                        remaining, byStock ? sum.back() : null, sum.netBilled()));
            }
            boolean low = percent != null && percent.compareTo(least) < 0;
            var why = new ArrayList<>(found.map(p -> p.why()).orElse(List.of()));
            if (line.get("offerId") != null) why.add("Offer: " + offers.name((UUID) line.get("offerId")));
            lines.add(new Line(description, why, found.map(p -> p.amount()).orElse(null), (BigDecimal) line.get("price"), (BigDecimal) line.get("discount"), rules.discount(line, contact, doc.date("date")),
                    (BigDecimal) line.get("tax"), (BigDecimal) line.get("amount"), seesCost ? cost : null, seesCost ? percent : null, low, needed, available, next));
        }
        var late = rules.settings().overdueDays();
        var standing = settlements.customer(contact, companies.get().today().minusDays(late == null ? 0 : late));
        var limit = contacts.get(contact).creditLimit();
        var problem = List.of("DRAFT", "READY", "HELD", "WAITING").contains(state) ? orders.creditProblem(contact, id, doc.number("total")) : null;
        boolean margin = seesCost && known && sold.signum() != 0;
        var fulfillment = sums == null ? null : new Fulfillment(doc.date("promisedOn"), fulfillmentLines);
        return new Insight(lines, margin ? earned : null, margin ? earned.multiply(BigDecimal.valueOf(100)).divide(sold, 1, RoundingMode.HALF_UP) : null, least, new Credit(limit, standing.owed(), standing.overdue(), problem), fulfillment);
    }
}
