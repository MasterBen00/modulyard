package com.modulyard;

import static com.modulyard.Fill.add;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class PurchasingFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var p = new PurchasingDesk(owner);
        var item = add(owner, "catalogue.item", Map.of("name", "Advice", "kind", "SERVICE", "state", "ACTIVE", "unitId", add(owner, "catalogue.unit", Map.of("name", "Advice hour", "symbol", "ah", "decimals", 0)), "cost", 20));
        owner.put("/api/purchasing/settings", Map.of("over", 0, "under", 0, "price", 0)).ok();
        add(owner, "purchasing.supplier_price", Map.of("contactId", p.supplier, "itemId", item, "price", 18));
        var request = add(owner, "purchasing.request", Map.of("reason", "Audit", "lines", List.of(Map.of("description", "Audit", "price", 10))));
        p.act("purchasing.request", request, "ask").ok();
        var tender = add(owner, "purchasing.tender", Map.of("name", "New roof", "closesAt", java.time.OffsetDateTime.now().plusDays(3).toString(), "points", List.of(Map.of("name", "Quality", "weight", 40))));
        owner.post("/api/records/purchasing.tender/" + tender + "/actions/start").ok();
        owner.post("/api/purchasing/tenders/" + tender + "/bids", Map.of("supplierId", p.supplier, "amount", 900)).ok();
        owner.put("/api/purchasing/sign-up", Map.of("active", true, "papers", List.of("TAX"))).ok();
        owner.post("/api/open/suppliers/" + owner.me().get("companyId").asString(), Map.of("name", "New one", "person", "Ada", "email", "new-one@example.test", "offers", "Paper")).ok();
        add(owner, "purchasing.supplier_paper", Map.of("name", "Trade licence", "contactId", p.supplier, "kind", "LICENCE"));
        add(owner, "purchasing.agreement", Map.of("name", "Advice for a year", "contactId", p.supplier, "endsOn", "2099-12-31", "lines", List.of(Map.of("itemId", item, "quantity", 10, "price", 15)), "releases", List.of(Map.of("date", "2099-01-01", "itemId", item, "quantity", 1))));
        var ask = add(owner, "purchasing.quote_request", Map.of("lines", List.of(Map.of("description", "Audit")), "suppliers", List.of(Map.of("contactId", p.supplier))));
        p.act("purchasing.quote_request", ask, "send").ok();
        var order = p.order(Map.of("description", "Audit", "price", 100));
        add(owner, "purchasing.shipment", Map.of("way", "AIR", "orders", List.of(Map.of("orderId", order)), "costs", List.of(Map.of("kind", "FREIGHT", "planned", 5))));
        p.act(PurchasingDesk.ORDER, order, "work").ok();
        p.act("purchasing.service_receipt", p.find("purchasing.service_receipt", "orderId", order).get(0).get("id").asString(), "confirm").ok();
        p.act(PurchasingDesk.ORDER, order, "bill").ok();
        var bill = p.bill();
        p.edit("accounting.bill", bill, Map.of("reference", "B-9"), Map.of(0, Map.of("price", 120))).ok();
        owner.post("/api/purchasing/match/" + bill + "/accept", Map.of("note", "Agreed by phone")).ok();
    }
}
