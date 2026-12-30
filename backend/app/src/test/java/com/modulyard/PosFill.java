package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.PosDesk.line;
import static com.modulyard.PosDesk.pay;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class PosFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var p = new PosDesk(owner);
        var unit = add(owner, "catalogue.unit", Map.of("name", "Till piece", "symbol", "tp", "decimals", 0));
        var item = add(owner, "catalogue.item", Map.of("name", "Cap", "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "salesPrice", 10));
        add(owner, "pos.favourite", Map.of("itemId", item));
        var rules = add(owner, "pos.shop_rules", Map.of("name", "Airport", "buttons", List.of(Map.of("itemId", item)), "methods", List.of(Map.of("methodId", p.cash), Map.of("methodId", p.account))));
        add(owner, "pos.assortment", Map.of("name", "Airport caps", "shops", List.of(Map.of("rulesId", rules)), "items", List.of(Map.of("itemId", item))));
        owner.put("/api/pos/settings", Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true)).ok();
        PosRewardsTest.fill(owner, p, item, unit);
        p.open(100);
        p.move(p.in, 5);
        var receipt = p.sell(20, line(item, 2, 10));
        p.send(p.sale(-10, List.of(p.back(receipt, 0, 1)), List.of(pay(p.cash, -10)), "approvalId", p.approval())).ok();
        var table = add(owner, "pos.table", Map.of("name", "Table 1", "seats", 4));
        add(owner, "pos.station", Map.of("name", "Hot kitchen", "rest", true, "categories", List.of(Map.of("categoryId", add(owner, "catalogue.category", Map.of("name", "Soups"))))));
        var order = owner.post("/api/pos/orders", Map.of("tableId", table, "guests", 2, "cashierId", p.cashier)).ok().body().get("id").asString();
        owner.put("/api/pos/orders/" + order, Map.of("version", 1, "send", 0, "lines", List.of(Map.of("key", java.util.UUID.randomUUID().toString(), "itemId", item, "name", "Cap", "quantity", 1, "line", Map.of())))).ok();
        add(owner, "pos.goal", Map.of("cashierId", p.cashier, "startsOn", "2020-01-01", "endsOn", "2020-01-31", "amount", 100));
        add(owner, "pos.menu_part", Map.of("name", "Starters", "dishes", List.of(Map.of("itemId", item, "contains", "Wool"))));
        owner.put("/api/pos/settings", Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true, "menu", "ORDER")).ok();
        var code = owner.get("/api/pos/menu-cards").ok().body().get(0).get("key").asString();
        owner.post("/api/open/menu/" + code + "/asks", Map.of("id", java.util.UUID.randomUUID(), "kind", "HELP")).ok();
        owner.post("/api/pos/layaways", Map.of("key", java.util.UUID.randomUUID(), "shiftId", p.shift, "cashierId", p.cashier, "contactId", add(owner, "contacts.contact", Map.of("name", "Kept", "kind", "PERSON", "customer", true)), "keepUntil", "2027-12-01",
                "lines", List.of(line(item, 1, 10)), "deposit", pay(p.card, 4))).ok();
        PosCardReaderTest.connect(owner, p);
        owner.post("/api/pos/card-payments", PosCardReaderTest.asked(p, java.util.UUID.randomUUID().toString(), 7)).ok();
        p.close(110).ok();
        var settlement = "/api/pos/shifts/" + p.shift + "/settlement";
        var revision = owner.get(settlement).ok().body().get("revision").asLong();
        owner.post(settlement + "/explain", Map.of("revision", revision, "note", "Count checked at handover")).ok();
        // Only an app that counts stock writes this one.
        IntegrationTest.everything().sql("INSERT INTO pos.goods_link (company_id, document_line_id, sale_line_id) SELECT company_id, uuidv7(), id FROM pos.sale_line WHERE company_id = ? LIMIT 1").param(owner.companyId()).update();
        add(owner, "pos.recipe", Map.of("itemId", add(owner, "catalogue.item", Map.of("name", "Cap tea", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", 3)), "makes", 1, "parts", List.of(Map.of("itemId", item, "quantity", 1))));
    }
}
