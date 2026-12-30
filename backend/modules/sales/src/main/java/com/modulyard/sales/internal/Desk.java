package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.ORDER;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.OrderDesk;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class Desk implements OrderDesk {

    private final ObjectProvider<Records> records;
    private final ObjectProvider<OrderLinks> links;
    private final ObjectProvider<Goods> goods;
    private final Orders orders;
    private final Returns returns;

    Desk(ObjectProvider<Records> records, ObjectProvider<OrderLinks> links, ObjectProvider<Goods> goods, Orders orders, Returns returns) {
        this.records = records;
        this.links = links;
        this.goods = goods;
        this.orders = orders;
        this.returns = returns;
    }

    private Rec lock(UUID order) { return Actor.withModuleRights(() -> records.getObject().lock(ORDER, order)); }

    @Override
    @Transactional
    public Placed place(Ask ask) {
        var values = new HashMap<String, Object>(Map.of("contactId", ask.contact(), "date", ask.date(), "taxIncluded", ask.taxIncluded(), "billing", "DELIVERY", "offers", false));
        values.put("address", ask.address());
        values.put("reference", ask.reference());
        values.put("note", ask.note());
        values.put("promisedOn", ask.promisedOn());
        if (ask.warehouse() != null) values.put("warehouseId", ask.warehouse());
        values.put("lines", ask.lines().stream().map(l -> {
            var line = new HashMap<String, Object>();
            line.put("itemId", l.item());
            line.put("unitId", l.unit());
            line.put("description", l.description());
            line.put("quantity", l.quantity());
            line.put("price", l.price());
            line.put("discount", l.discount());
            line.put("taxGroupId", l.taxGroup());
            return line;
        }).toList());
        var order = Actor.withModuleRights(() -> {
            var made = records.getObject().make(ORDER, values);
            var total = records.getObject().get(ORDER, made).number("total");
            records.getObject().set(ORDER, made, Map.of("creditOk", total, "approvedTotal", total, "approvedPercent", BigDecimal.valueOf(100)), "agreed online");
            records.getObject().act(ORDER, made, "confirm");
            return records.getObject().get(ORDER, made);
        });
        if (!List.of("CONFIRMED", "DONE").contains(order.text("state"))) throw Problem.conflict("This order needs a look by our staff. Please contact us.");
        var missing = new HashSet<UUID>();
        links.getObject().ofOrder(order.id()).stream().filter(l -> l.way().equals(OrderLinks.MOVED) && l.state().equals("WAITING")).map(l -> Map.entry(l.type(), l.document())).distinct()
                .forEach(d -> missing.addAll(goods.getObject().missing(d.getKey(), d.getValue())));
        return new Placed(order.id(), order.text("number"), order.number("total"), order.lines("lines").stream().anyMatch(orders::delivered), missing);
    }

    @Override
    @Transactional
    public void cancel(UUID order) {
        Actor.withModuleRights(() -> { records.getObject().act(ORDER, order, "cancel"); return null; });
    }

    @Override
    @Transactional
    public UUID bill(UUID id) {
        var order = lock(id);
        if (!List.of("CONFIRMED", "DONE").contains(order.text("state"))) return null;
        var sums = orders.sums(order);
        if (order.lines("lines").stream().noneMatch(l -> orders.allowed(order, l, sums.get(l.get("id"))).subtract(sums.get(l.get("id")).netBilled()).subtract(sums.get(l.get("id")).billing()).signum() > 0)) return null;
        var invoice = orders.bill(order);
        Actor.withModuleRights(() -> { records.getObject().act(Accounting.INVOICE, invoice, "post"); return null; });
        return invoice;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Bought> lines(UUID id) {
        var order = Actor.withModuleRights(() -> records.getObject().get(ORDER, id));
        var possible = returns.possible(order);
        return order.lines("lines").stream().map(l -> new Bought((UUID) l.get("id"), (UUID) l.get("itemId"), (String) l.get("description"), number(l, "quantity"), number(l, "price"), (BigDecimal) l.get("discount"),
                number(l, "amount"), number(l, "tax"), number(l, "delivered"), number(l, "returned"), possible.getOrDefault(l.get("id"), BigDecimal.ZERO))).toList();
    }

    private static BigDecimal number(Map<String, Object> line, String field) { return line.get(field) == null ? BigDecimal.ZERO : (BigDecimal) line.get(field); }

    @Override
    @Transactional
    public UUID askReturn(UUID order, Map<UUID, BigDecimal> quantities, String reason, String note) {
        return returns.ask(lock(order), quantities, List.of("BROKEN", "WRONG", "LATE", "NOT_NEEDED").contains(reason) ? reason : "OTHER", note);
    }
}
