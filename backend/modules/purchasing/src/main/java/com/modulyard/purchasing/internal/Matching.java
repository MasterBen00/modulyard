package com.modulyard.purchasing.internal;

import static com.modulyard.purchasing.Purchasing.ORDER;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.DocumentCheck;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.Totals;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordScope;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Compares each bill with what was ordered and what came, and holds it when we would pay too much. */
@RestController
@RequestMapping("/api/purchasing/match/{bill}")
class Matching implements DocumentCheck {

    /** @param before billed on earlier bills; @param problem why this line holds the bill, or null */
    record Line(String description, String order, UUID orderId, BigDecimal ordered, BigDecimal received, BigDecimal before, BigDecimal billed, BigDecimal orderPrice, BigDecimal price, String problem, List<String> reasons) {}
    record View(List<Line> lines, String held, String acceptedBy, String note, boolean canAccept) {}
    record Accept(String note) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<OrderLinks> links;
    private final ObjectProvider<Goods> goods;
    private final Orders orders;
    private final Totals totals;
    private final ItemLookup items;
    private final Ledger ledger;
    private final History history;
    private final Company.Current companies;

    Matching(DSLContext db, ObjectProvider<Records> records, ObjectProvider<OrderLinks> links, ObjectProvider<Goods> goods, Orders orders, Totals totals, ItemLookup items, Ledger ledger, History history, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.links = links;
        this.goods = goods;
        this.orders = orders;
        this.totals = totals;
        this.items = items;
        this.ledger = ledger;
        this.history = history;
        this.companies = companies;
    }

    private static BigDecimal price(Map<String, Object> line) {
        var discount = line.get("discount") == null ? BigDecimal.ZERO : (BigDecimal) line.get("discount");
        return ((BigDecimal) line.get("price")).multiply(BigDecimal.valueOf(100).subtract(discount)).movePointLeft(2).stripTrailingZeros();
    }

    private List<Line> compare(Rec bill) {
        var c = companies.get();
        var limits = orders.limits();
        boolean posted = !bill.text("state").equals("DRAFT");
        var ofBill = links.getObject().ofDocument(bill.id()).stream().filter(l -> l.orderType().equals(ORDER) && !l.state().equals("CANCELLED")).toList();
        var found = new HashMap<UUID, Rec>();
        var sums = new HashMap<UUID, OrderLinks.Sum>();
        var now = new HashMap<UUID, BigDecimal>();
        var lines = new ArrayList<Line>();
        for (var link : ofBill) {
            var line = bill.lines("lines").stream().filter(l -> l.get("id").equals(link.documentLine())).findFirst().orElse(null);
            if (line == null) continue;
            var order = found.computeIfAbsent(link.order(), id -> {
                var o = Actor.withModuleRights(() -> records.getObject().get(ORDER, id));
                sums.putAll(links.getObject().sums(id, o.lines("lines")));
                return o;
            });
            var ordered = order.lines("lines").stream().filter(l -> l.get("id").equals(link.line())).findFirst().orElse(null);
            if (ordered == null) continue;
            var sum = sums.get(link.line());
            // Another unit on the bill than on the order is fine, as long as it is the same amount.
            var ratio = links.getObject().size(line).divide(links.getObject().size(ordered), 10, RoundingMode.HALF_UP);
            var billed = ((BigDecimal) line.get("quantity")).multiply(ratio).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
            var price = price(line).divide(ratio, 6, RoundingMode.HALF_UP).stripTrailingZeros();
            var agreed = price(ordered);
            var before = sum.netBilled().subtract(posted ? billed : BigDecimal.ZERO).add(now.getOrDefault(link.line(), BigDecimal.ZERO));
            now.merge(link.line(), billed, BigDecimal::add);
            var problems = new ArrayList<String>();
            var reasons = new ArrayList<String>();
            var over = before.add(billed).subtract(sum.kept());
            if (before.add(billed).compareTo(Orders.plus(sum.kept(), limits.over())) > 0) {
                problems.add("Billed " + c.number(before.add(billed)) + ", received " + c.number(sum.kept()) + ", difference " + c.number(over) + " at " + c.money(price) + ".");
                reasons.add(sum.kept().signum() == 0 ? "Missing receipt" : "Quantity difference");
            }
            if (price.compareTo(Orders.plus(agreed, limits.price())) > 0) {
                problems.add("The price is " + c.money(price) + ", ordered at " + c.money(agreed) + ".");
                reasons.add("Price difference");
            }
            lines.add(new Line((String) line.get("description"), order.text("number"), order.id(), (BigDecimal) ordered.get("quantity"), sum.kept(), before, billed, agreed, price, problems.isEmpty() ? null : String.join(" ", problems), List.copyOf(reasons)));
        }
        return lines;
    }

    private static String difference(List<Line> lines) {
        var text = lines.stream().filter(l -> l.problem() != null).map(l -> l.description() + ": " + l.problem()).collect(Collectors.joining("\n"));
        return text.isEmpty() ? null : text;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public View view(@PathVariable UUID bill) {
        return view(records.getObject().get(Accounting.BILL, bill));
    }

    private View view(Rec doc) {
        if (doc.text("kind").equals("CREDIT")) return new View(List.of(), null, null, null, false);
        var lines = compare(doc);
        var difference = difference(lines);
        var accepted = db.fetchOne("SELECT a.difference, u.name, a.note FROM purchasing.accepted_difference a JOIN platform.app_user u ON u.id = a.accepted_by WHERE a.bill_id = ?::uuid ORDER BY a.id DESC LIMIT 1", doc.id());
        boolean holds = difference != null && doc.text("state").equals("DRAFT") && (accepted == null || !accepted.get(0).equals(difference));
        return new View(lines, holds ? difference : null, accepted == null || holds ? null : accepted.get(1, String.class), accepted == null || holds ? null : accepted.get(2, String.class), holds && Actor.current().can(PurchasingTypes.ACCEPT));
    }

    List<Watch.Finding> heldBills() {
        var actor = Actor.current();
        var scope = RecordScope.forOwner("b", actor.require(Accounting.BILL + ".view"), actor.userId());
        var found = new ArrayList<Watch.Finding>();
        try (var candidates = db.resultQuery("""
                SELECT b.id FROM accounting.bill b WHERE b.state = 'DRAFT' AND b.kind = 'NORMAL' AND b.archived_at IS NULL
                  AND EXISTS (SELECT 1 FROM accounting.order_link l WHERE l.document_id = b.id AND l.order_type = 'purchasing.order' AND l.state = 'WAITING')
                """ + scope.sql() + " ORDER BY b.date, b.id", scope.parameters().toArray()).fetchStream()) {
            var iterator = candidates.iterator();
            while (iterator.hasNext() && found.size() < Watch.MOST) {
                var id = iterator.next().get(0, UUID.class);
                var bill = records.getObject().get(Accounting.BILL, id);
                var hold = view(bill);
                if (hold.held() != null) {
                    var reference = bill.text("reference") == null ? bill.text("number") : bill.text("reference");
                    var supplier = bill.labels().get("contactId");
                    var reasons = hold.lines().stream().flatMap(line -> line.reasons().stream()).distinct().collect(Collectors.joining(", "));
                    found.add(new Watch.Finding(reference + (supplier == null ? "" : ", " + supplier) + " · " + reasons, "/r/" + Accounting.BILL + "/" + id, id, null));
                }
            }
        }
        return found;
    }

    @PostMapping("/accept")
    @Transactional
    public void accept(@PathVariable UUID bill, @RequestBody Accept body) {
        Actor.current().require(PurchasingTypes.ACCEPT);
        if (body.note() == null || body.note().isBlank()) throw Problem.invalidField("note", "Say why it is right to pay this.");
        var doc = records.getObject().lock(Accounting.BILL, bill);
        var difference = difference(compare(doc));
        if (difference == null || !doc.text("state").equals("DRAFT")) throw Problem.conflict("There is no difference to accept any more.");
        db.execute("INSERT INTO purchasing.accepted_difference (company_id, bill_id, difference, note, accepted_by) VALUES (?::uuid, ?::uuid, ?, ?, ?::uuid)", Actor.current().requireCompany(), bill, difference, body.note().strip(), Actor.current().userId());
        history.add(Accounting.BILL, bill, "accepted the difference: " + body.note().strip());
    }

    @Override
    public void beforePosting(String type, Rec doc) {
        if (!type.equals(Accounting.BILL) || !doc.text("kind").equals("NORMAL")) return;
        // The orders wait, so two bills for the same goods are looked at one after the other.
        for (var id : links.getObject().ofDocument(doc.id()).stream().filter(l -> l.orderType().equals(ORDER)).map(OrderLinks.Link::order).distinct().sorted().toList()) Actor.withModuleRights(() -> records.getObject().lock(ORDER, id));
        var difference = difference(compare(doc));
        if (difference == null) return;
        if (db.fetchOne("SELECT 1 FROM purchasing.accepted_difference WHERE bill_id = ?::uuid AND difference = ? LIMIT 1", doc.id(), difference) == null) throw Problem.invalid("This bill is held. " + difference.replace("\n", " "));
    }

    /**
     * Goods came in at the ordered price. When the bill says something else, the difference is booked on its own account, so
     * "Goods received, not billed yet" ends at zero once everything is billed.
     */
    @EventListener
    @Order(Orders.AFTER_LINKS)
    void differenceInPrice(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.BILL) || goods.getIfAvailable() == null || ledger.find("STOCK_RECEIVED").isEmpty()) return;
        var ofBill = links.getObject().ofDocument(posted.id()).stream().filter(l -> l.orderType().equals(ORDER) && l.state().equals("DONE")).toList();
        if (ofBill.isEmpty()) return;
        var bill = Actor.withModuleRights(() -> records.getObject().get(Accounting.BILL, posted.id()));
        var waiting = ledger.account("STOCK_RECEIVED");
        if (db.fetchOne("SELECT 1 FROM accounting.entry_line WHERE parent_id = ?::uuid AND account_id = ?::uuid LIMIT 1", bill.get("entryId"), waiting) == null) return;
        boolean credit = bill.text("kind").equals("CREDIT");
        int decimals = Company.decimals(companies.get().currencyCode());
        var difference = BigDecimal.ZERO;
        for (var link : ofBill) {
            var line = bill.lines("lines").stream().filter(l -> l.get("id").equals(link.documentLine())).findFirst().orElseThrow();
            if (line.get("accountId") != null || line.get("itemId") == null || !items.get((UUID) line.get("itemId")).stocked()) continue;
            var order = Actor.withModuleRights(() -> records.getObject().get(ORDER, link.order()));
            var ordered = order.lines("lines").stream().filter(l -> l.get("id").equals(link.line())).findFirst().orElseThrow();
            var sum = links.getObject().sums(order.id(), order.lines("lines")).get(link.line());
            var billed = totals.unitCost(line, bill.yes("taxIncluded")).multiply((BigDecimal) line.get("quantity"));
            var quantity = link.quantity().divide(links.getObject().size(ordered), 10, RoundingMode.HALF_UP);
            BigDecimal known;
            if (credit && sum.back().signum() > 0) known = share(sum.backValue(), quantity, sum.back());
            else if (!credit && sum.moved().signum() > 0) known = share(sum.movedValue(), quantity, sum.moved());
            else known = quantity.multiply(totals.unitCost(ordered, order.yes("taxIncluded")));
            difference = difference.add(billed.subtract(known));
        }
        difference = difference.setScale(decimals, RoundingMode.HALF_UP);
        if (credit) difference = difference.negate();
        if (difference.signum() == 0) return;
        ledger.post(new Ledger.Posting(bill.date("date"), "PURCHASES", "Price difference on " + bill.text("number"), new Ledger.Source(Accounting.BILL, bill.id(), bill.text("number")),
                List.of(Ledger.Line.of(ledger.accountOrAdd("PRICE_DIFFERENCE", "5020", "Purchase price differences", "COST_OF_SALES"), difference), Ledger.Line.of(waiting, difference.negate())), List.of()));
    }

    private static BigDecimal share(BigDecimal value, BigDecimal part, BigDecimal whole) {
        return value.multiply(part).divide(whole, 10, RoundingMode.HALF_UP);
    }
}
