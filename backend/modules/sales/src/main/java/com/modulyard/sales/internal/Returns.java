package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.Settlements;
import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Goods or services a customer gives back, and what they get for it. */
@Component
class Returns {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final ObjectProvider<Records> records;
    private final ObjectProvider<OrderLinks> links;
    private final ObjectProvider<Goods> goods;
    private final ObjectProvider<Settlements> settlements;
    private final Orders orders;
    private final Numbers numbers;
    private final Company.Current companies;
    private final ApplicationEventPublisher events;

    Returns(ObjectProvider<Records> records, ObjectProvider<OrderLinks> links, ObjectProvider<Goods> goods, ObjectProvider<Settlements> settlements, Orders orders, Numbers numbers, Company.Current companies, ApplicationEventPublisher events) {
        this.records = records;
        this.links = links;
        this.goods = goods;
        this.settlements = settlements;
        this.orders = orders;
        this.numbers = numbers;
        this.companies = companies;
        this.events = events;
    }

    /** What the customer still has of a line. */
    private BigDecimal returnable(Map<String, Object> line, OrderLinks.Sum sum) {
        return orders.delivered(line) ? sum.kept() : sum.netBilled();
    }

    void start(Rec order) {
        var sums = orders.sums(order);
        var lines = order.lines("lines").stream().filter(l -> returnable(l, sums.get(l.get("id"))).signum() > 0)
                .map(l -> Map.<String, Object>of("orderLineId", l.get("id").toString(), "description", l.get("description"), "quantity", returnable(l, sums.get(l.get("id"))))).toList();
        if (lines.isEmpty()) throw Problem.conflict("The customer has nothing of this order that could come back.");
        make(order, lines, null);
    }

    /** What the customer could still send back, by order line. */
    Map<UUID, BigDecimal> possible(Rec order) {
        var sums = orders.sums(order);
        var found = new java.util.LinkedHashMap<UUID, BigDecimal>();
        for (var line : order.lines("lines")) if (line.get("itemId") != null && returnable(line, sums.get(line.get("id"))).signum() > 0) found.put((UUID) line.get("id"), returnable(line, sums.get(line.get("id"))));
        return found;
    }

    /** A return the customer asked for themselves. */
    UUID ask(Rec order, Map<UUID, BigDecimal> quantities, String reason, String note) {
        var possible = possible(order);
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : order.lines("lines")) {
            var quantity = quantities.get(line.get("id"));
            if (quantity == null || quantity.signum() <= 0) continue;
            if (quantity.compareTo(possible.getOrDefault(line.get("id"), ZERO)) > 0) throw Problem.invalid("You cannot send back more " + line.get("description") + " than you got.");
            lines.add(Map.of("orderLineId", line.get("id").toString(), "description", line.get("description"), "quantity", quantity, "reason", reason));
        }
        if (lines.isEmpty()) throw Problem.invalid("Say how many of which product you want to send back.");
        return make(order, lines, note);
    }

    private UUID make(Rec order, List<Map<String, Object>> lines, String note) {
        var values = new HashMap<String, Object>(Map.of("orderId", order.id(), "contactId", order.get("contactId"), "lines", lines));
        values.put("note", note);
        var id = Actor.withModuleRights(() -> records.getObject().make(RETURN, values));
        records.getObject().set(ORDER, order.id(), Map.of(), "return started");
        return id;
    }

    void check(Draft draft) {
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("state", "WAITING");
        draft.setIfEmpty("outcome", "CREDIT");
        draft.setIfEmpty("date", companies.get().today());
        for (var line : draft.lines("lines")) {
            line.putIfAbsent("reason", "OTHER");
            line.putIfAbsent("condition", "GOOD");
        }
        if (draft.isNew()) return;
        var known = draft.before().lines("lines").stream().map(l -> l.get("id")).toList();
        for (int i = 0; i < draft.lines("lines").size(); i++) {
            var line = draft.lines("lines").get(i);
            if (!known.contains(line.get("id"))) draft.problem("lines", "The lines come from the order. Remove what does not come back.");
            if (((BigDecimal) line.get("quantity")).signum() < 0) draft.problem("lines." + i + ".quantity", "This cannot be below zero.");
        }
    }

    void finish(Rec back) {
        var order = Actor.withModuleRights(() -> records.getObject().lock(ORDER, back.link("orderId")));
        if (order.text("state").equals("DRAFT")) throw Problem.conflict("Order " + order.text("number") + " is being changed. Confirm it first.");
        if (back.text("outcome").equals("REFUND") && back.get("accountId") == null) throw Problem.invalidField("accountId", "Choose the cash or bank account to pay the refund from.");
        var sums = orders.sums(order);
        var number = numbers.next("RET", back.date("date"), order.link("branchId"));
        var moving = new ArrayList<Map<String, Object>>();
        var others = new ArrayList<Goods.DoneLine>();
        var damaged = new ArrayList<Goods.Line>();
        var quantities = new HashMap<UUID, BigDecimal>();
        for (var line : back.lines("lines")) {
            var quantity = (BigDecimal) line.get("quantity");
            if (quantity.signum() == 0) continue;
            var ordered = order.lines("lines").stream().filter(l -> l.get("id").toString().equals(line.get("orderLineId"))).findFirst().orElseThrow(Problem::notFound);
            var most = returnable(ordered, sums.get(ordered.get("id")));
            if (quantity.compareTo(most) > 0) throw Problem.invalid("The customer has only " + companies.get().number(most) + " of " + line.get("description") + ".");
            quantities.put((UUID) ordered.get("id"), quantity);
            if (orders.delivered(ordered)) {
                moving.add(ordered);
                if ("DAMAGED".equals(line.get("condition"))) damaged.add(new Goods.Line((UUID) ordered.get("itemId"), (UUID) ordered.get("unitId"), quantity, null));
            } else {
                links.getObject().add(ORDER, order.id(), ordered, OrderLinks.BACK, RETURN, back.id(), (UUID) line.get("id"), quantity);
                others.add(new Goods.DoneLine((UUID) line.get("id"), (UUID) ordered.get("itemId"), quantity.multiply(links.getObject().size(ordered)), ZERO, null));
            }
        }
        if (quantities.isEmpty()) throw Problem.invalidField("lines", "Enter how much came back.");
        records.getObject().set(RETURN, back.id(), Map.of("number", number, "state", "DONE"), "received and checked");
        if (!moving.isEmpty()) {
            // Goods come back at what they cost when they left.
            var started = goods.getObject().start(new Goods.Order(Goods.Way.CUSTOMER_RETURN, order.link("contactId"), companies.get().today(), order.link("warehouseId"), order.text("number"), number, null, false, moving.stream().map(l -> {
                var sum = sums.get(l.get("id"));
                return new Goods.Line((UUID) l.get("itemId"), (UUID) l.get("unitId"), quantities.get(l.get("id")), sum.movedValue().divide(sum.moved(), 10, java.math.RoundingMode.HALF_UP));
            }).toList()));
            for (int i = 0; i < moving.size(); i++) links.getObject().add(ORDER, order.id(), moving.get(i), OrderLinks.BACK, started.type(), started.id(), started.lines().get(i), quantities.get(moving.get(i).get("id")));
            goods.getObject().finish(started.type(), started.id());
            goods.getObject().writeOff(order.link("warehouseId"), "Came back damaged, " + number, damaged);
        }
        if (!others.isEmpty()) events.publishEvent(new Goods.Done(RETURN, back.id(), number, back.date("date"), false, null, others));
        var credit = orders.giveCredit(Actor.withModuleRights(() -> records.getObject().get(ORDER, order.id())), false, "For return " + number);
        var values = new HashMap<String, Object>();
        if (credit != null) values.put("credited", credit.number("total"));
        if (credit != null && back.text("outcome").equals("REFUND")) values.put("refunded", refund(back, credit));
        if (back.text("outcome").equals("EXCHANGE")) replace(order, quantities, number);
        records.getObject().set(RETURN, back.id(), values, credit == null ? "nothing was billed yet, so there is no credit" : "credit note " + credit.text("number") + " made");
    }

    /** Pays back only what the credit left over after unpaid invoices, so never more than the customer really paid. */
    private BigDecimal refund(Rec back, Rec credit) {
        var settle = settlements.getObject();
        var open = settle.of(credit.id());
        if (open == null || open.balance().signum() == 0) return ZERO;
        Actor.withModuleRights(() -> {
            var id = records.getObject().make(Accounting.RECEIPT, Map.of("contactId", back.get("contactId"), "kind", "REFUND", "accountId", back.get("accountId"), "amount", open.balance(), "note", "For credit note " + credit.text("number")));
            records.getObject().act(Accounting.RECEIPT, id, "post");
            settle.settle(settle.of(id).id(), open.id(), open.balance(), companies.get().today(), true);
            return null;
        });
        return open.balance();
    }

    private void replace(Rec order, Map<UUID, BigDecimal> quantities, String number) {
        var values = new HashMap<String, Object>(Map.of("note", "Replaces what came back with " + number, "urgent", true, "offers", false));
        for (var name : List.of("contactId", "warehouseId", "address", "teamId", "areaId", "branchId", "taxIncluded", "reference", "approvedPercent", "approvedTotal")) if (order.get(name) != null) values.put(name, order.get(name));
        values.put("lines", order.lines("lines").stream().filter(l -> quantities.containsKey(l.get("id"))).map(l -> {
            var next = new HashMap<String, Object>();
            for (var name : SalesRules.copied()) next.put(name, l.get(name));
            next.put("quantity", quantities.get(l.get("id")));
            return next;
        }).toList());
        Actor.withModuleRights(() -> records.getObject().make(ORDER, values));
    }

    void cancel(Rec back) {
        records.getObject().set(RETURN, back.id(), Map.of("state", "CANCELLED"), "cancelled");
    }
}
