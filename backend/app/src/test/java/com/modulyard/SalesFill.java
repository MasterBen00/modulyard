package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.SalesDesk.*;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class SalesFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var s = new SalesDesk(owner);
        var me = owner.me().get("userId").asString();
        owner.put("/api/sales/settings", Map.of("minMargin", 0, "quoteDays", 30, "overdueDays", 0)).ok();
        add(owner, "sales.area", Map.of("name", "North", "tag", "north"));
        var team = add(owner, "sales.team", Map.of("name", "Field", "leaderId", me, "members", List.of(Map.of("personId", me))));
        add(owner, "sales.target", Map.of("teamId", team, "startsOn", "2026-01-01", "endsOn", "2026-12-31", "amount", 1000));
        add(owner, "sales.offer", Map.of("name", "Winter", "startsOn", "2026-01-01", "percent", 5, "code", "winter"));
        var unit = add(owner, "catalogue.unit", Map.of("name", "Piece for sale", "symbol", "ps", "decimals", 0));
        var tea = add(owner, "catalogue.item", Map.of("name", "Tea", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit));
        add(owner, "sales.suggestion", Map.of("itemId", tea, "otherId", add(owner, "catalogue.item", Map.of("name", "Cup", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit))));
        var contract = add(owner, "sales.contract", Map.of("name", "Tea for years", "contactId", s.customer, "endsOn", "2099-12-31", "lines", List.of(Map.of("itemId", tea, "quantity", 10, "price", 5)), "releases", List.of(Map.of("date", "2099-01-01", "itemId", tea, "quantity", 1))));
        add(owner, "sales.contract_obligation", Map.of("name", "Send delivery proof", "contractId", contract, "dueOn", java.time.LocalDate.now().plusDays(10), "ownerId", me));
        var quote = s.draft(QUOTE, Map.of("title", "Garden"), List.of(work("Digging", 50)));
        s.act(QUOTE, quote, "finish").ok();
        s.act(QUOTE, quote, "accept").ok();
        var order = s.order(Map.of("depositPercent", 10, "billing", "MILESTONES", "milestones", List.of(Map.of("name", "All", "percent", 100))), work("Planting", 100));
        if (Fill.has(owner, "projects", "project")) owner.post("/api/sales/orders/" + order + "/project", Map.of()).ok();
        else IntegrationTest.everything().sql("INSERT INTO sales.order_project (company_id, order_id, project_id, cost_centre_id) VALUES (?, ?::uuid, uuidv7(), uuidv7())").params(owner.companyId(), order).update();
        s.act(ORDER, order, "deposit").ok();
        s.act(INVOICE, s.find(INVOICE, "state", "DRAFT").getFirst(), "post").ok();
        s.act(ORDER, order, "bill").ok();
        var drafts = s.find(INVOICE, "state", "DRAFT").stream().filter(i -> s.text(INVOICE, i, "contactId").equals(s.customer)).toList();
        s.act(INVOICE, drafts.getFirst(), "post").ok();
        add(owner, "sales.commission_rule", Map.of("name", "Everybody", "percent", 1, "ofWhat", "SALES", "earnedWhen", "BILLED", "startsOn", "2026-01-01"));
        add(owner, "sales.commission", Map.of("personId", me));
        s.act(ORDER, order, "export").ok();
        s.act(ORDER, order, "return").ok();
        Fill.add(owner, "sales.round", java.util.Map.of("name", "North", "memberId", me, "weekday", "MONDAY", "stops", java.util.List.of(java.util.Map.of("contactId", s.customer))));
        Fill.add(owner, "sales.visit", java.util.Map.of("contactId", s.customer, "result", "CLOSED"));
        Fill.add(owner, "sales.build", java.util.Map.of("name", "Filled desk", "itemId", tea, "questions", java.util.List.of(java.util.Map.of("question", "Top", "kind", "CHOICE"), java.util.Map.of("question", "Legs", "kind", "CHOICE")),
                "choices", java.util.List.of(java.util.Map.of("question", "Top", "name", "Oak"), java.util.Map.of("question", "Legs", "name", "Black")), "rules", java.util.List.of(java.util.Map.of("choice", "Oak", "kind", "ONLY_WITH", "other", "Black"))));
        var dealer = Fill.add(owner, "sales.dealer", java.util.Map.of("contactId", s.customer, "level", "DEALER"));
        Fill.add(owner, "sales.dealer_stock", java.util.Map.of("dealerId", dealer, "lines", java.util.List.of(java.util.Map.of("itemId", tea, "quantity", 3))));
        Fill.add(owner, "sales.dealer_claim", java.util.Map.of("dealerId", dealer, "kind", "OTHER", "lines", java.util.List.of(java.util.Map.of("description", "Broken box", "quantity", 1, "each", 5))));
        Fill.add(owner, "sales.edi_partner", java.util.Map.of("contactId", s.customer, "format", "UBL", "theirNumber", "4000001000005", "ourNumber", "4000001000012", "zeroTax", "Z", "channel", "SERVER", "invoices", true, "active", true));
        owner.post("/api/sales/edi", java.util.Map.of("name", "a.xml", "content", "PGE+")).ok();
        owner.put("/api/sales/marketplace", Map.of("contact", s.customer, "since", java.time.LocalDate.now().minusDays(1).toString())).ok();
        IntegrationTest.everything().sql("INSERT INTO sales.market_order (company_id, number, state, content) VALUES (?, 'P-F', 'FAILED', '{}')").param(owner.companyId()).update();
        add(owner, "sales.market_item", Map.of("code", "P-F", "itemId", tea));
    }
}
