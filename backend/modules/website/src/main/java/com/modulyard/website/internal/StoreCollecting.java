package com.modulyard.website.internal;

import static com.modulyard.website.Website.STORE_ORDER;

import com.modulyard.accounting.OrderLinks;
import com.modulyard.catalogue.Collecting;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.Sales;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Lets the till hand over online orders and take the money for them. */
@Component
class StoreCollecting implements Collecting {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<StoreOrders> orders;
    private final ObjectProvider<OrderLinks> links;
    private final Company.Current companies;

    StoreCollecting(DSLContext db, ObjectProvider<Records> records, ObjectProvider<StoreOrders> orders, ObjectProvider<OrderLinks> links, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.orders = orders;
        this.links = links;
        this.companies = companies;
    }

    @Override
    public String type() { return STORE_ORDER; }

    private Order view(Rec o) {
        var goods = records.getObject().get(Sales.ORDER, o.link("orderId")).lines("lines").stream().map(l -> companies.get().number((BigDecimal) l.get("quantity")) + " × " + l.get("description")).toList();
        return new Order(o.id(), STORE_ORDER, o.text("number"), o.text("name"), o.text("phone"), o.date("date"), o.date("readyOn"), o.number("total"), o.get("paidOn") == null && !o.is("pay", "ACCOUNT") ? o.number("total") : BigDecimal.ZERO, goods, o.text("note"), (java.time.OffsetDateTime) o.get("collectAt"));
    }

    @Override
    public List<Order> waiting(String text) {
        var like = "%" + text.strip().replaceAll("([\\\\%_])", "\\\\$1") + "%";
        return db.fetch("""
                SELECT id FROM website.store_order WHERE collect AND archived_at IS NULL AND (state = 'OPEN' OR (state = 'WAITING' AND pay = 'BANK')) AND review IS DISTINCT FROM 'WAITING' AND (number ILIKE ? OR name ILIKE ? OR phone ILIKE ?)
                 ORDER BY collect_at IS NULL, collect_at, ready_on IS NULL, date, id LIMIT 50""", like, like, like).map(r -> view(records.getObject().get(STORE_ORDER, r.get(0, UUID.class))));
    }

    @Override
    public Order need(UUID id) {
        var o = records.getObject().lock(STORE_ORDER, id);
        if (!o.yes("collect") || !(o.is("state", "OPEN") || o.is("state", "WAITING") && o.is("pay", "BANK"))) throw Problem.conflict(o.is("state", "SENT") ? "This was collected already." : "This order cannot be collected.");
        if (o.is("review", "WAITING")) throw Problem.conflict("Somebody has to look at this order first.");
        return view(o);
    }

    @Override
    public void collected(UUID id, UUID account, String method) {
        var store = orders.getObject();
        if (account != null) store.pay(records.getObject().lock(STORE_ORDER, id), account, method);
        var order = records.getObject().lock(STORE_ORDER, id);
        if (!order.yes("byStock")) {
            store.sent(order);
            return;
        }
        // The goods leave the stock with their delivery, and that marks the order as collected.
        var open = links.getObject().ofOrder(order.link("orderId")).stream().filter(l -> l.way().equals(OrderLinks.MOVED) && l.state().equals("WAITING")).map(l -> List.of(l.type(), l.document().toString())).distinct().toList();
        if (open.isEmpty()) throw Problem.conflict("There is no delivery for this order. Look at the order first.");
        for (var d : open) records.getObject().act(d.get(0), UUID.fromString(d.get(1)), "deliver");
    }
}
