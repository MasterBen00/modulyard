package com.modulyard;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Steps at a till that several tests take. Prices include tax. */
class PosDesk {

    static final String SALE = "pos.sale", SHIFT = "pos.shift";
    final IntegrationTest.Browser owner;
    final String till, manager, cashier, cash, card, account, credit, in, out;
    final String device = "device-" + UUID.randomUUID();
    String shift;
    int sequence = 0;

    /** Accounting has to be set up already. */
    PosDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        owner.post("/api/pos/settings/usual").ok();
        var start = start();
        till = start.get("tills").get(0).get("id").asString();
        manager = start.get("cashiers").get(0).get("id").asString();
        cashier = Fill.add(owner, "pos.cashier", Map.of("name", "Rina"));
        pin(manager, "8264");
        pin(cashier, "1973");
        cash = method(start, "CASH");
        card = method(start, "CARD");
        account = method(start, "ACCOUNT");
        credit = method(start, "CREDIT");
        in = reason(start, "IN");
        out = reason(start, "OUT");
    }

    private static String method(JsonNode start, String kind) { return start.get("methods").valueStream().filter(m -> m.get("kind").asString().equals(kind)).findFirst().orElseThrow().get("id").asString(); }
    private static String reason(JsonNode start, String way) { return start.get("reasons").valueStream().filter(m -> m.get("way").asString().equals(way)).findFirst().orElseThrow().get("id").asString(); }

    JsonNode start() { return owner.get("/api/pos/start").ok().body(); }
    void pin(String who, String pin) { owner.put("/api/pos/cashiers/" + who + "/pin", Map.of("pin", pin)).ok(); }

    PosDesk open(Object opening) { return open(till, opening); }

    PosDesk open(String tillId, Object opening) {
        shift = owner.post("/api/pos/shifts", Map.of("tillId", tillId, "device", device, "cashierId", cashier, "pin", "1973", "opening", opening)).ok().body().get("id").asString();
        sequence = 0;
        return this;
    }

    IntegrationTest.Answer close(Object counted) { return owner.post("/api/pos/shifts/" + shift + "/close", Map.of("device", device, "cashierId", cashier, "pin", "1973", "counted", counted)); }

    static Map<String, Object> line(String item, Object quantity, Object price, Object... more) {
        var line = new HashMap<String, Object>(Map.of("itemId", item, "quantity", quantity, "price", price, "listPrice", price));
        for (int i = 0; i < more.length; i += 2) line.put((String) more[i], more[i + 1]);
        return line;
    }

    /** Takes back some of a line, at the price it was sold for. */
    Map<String, Object> back(JsonNode receipt, int at, Object quantity) {
        var from = receipt.get("lines").get(at);
        var line = new HashMap<String, Object>();
        for (var name : List.of("itemId", "unitId", "price", "discount", "taxGroupId", "taxPercent")) if (from.hasNonNull(name)) line.put(name, from.get(name).isNumber() ? from.get(name).decimalValue() : from.get(name).asString());
        line.put("quantity", new BigDecimal(quantity.toString()).negate());
        line.put("returnsLine", from.get("id").asString());
        return line;
    }

    static Map<String, Object> pay(String method, Object amount) { return Map.of("methodId", method, "amount", amount); }

    Map<String, Object> sale(Object total, List<Map<String, Object>> lines, List<Map<String, Object>> payments, Object... more) {
        var sale = new HashMap<String, Object>(Map.of("key", UUID.randomUUID().toString(), "shiftId", shift, "sequence", ++sequence, "cashierId", cashier, "taxIncluded", true, "offline", false, "lines", lines, "payments", payments, "total", total));
        for (int i = 0; i < more.length; i += 2) sale.put((String) more[i], more[i + 1]);
        return sale;
    }

    IntegrationTest.Answer send(Map<String, Object> sale) { return owner.post("/api/pos/sales", sale); }

    /** Sells for cash and gives the receipt. */
    JsonNode sell(Object total, Object... lines) {
        var all = new ArrayList<Map<String, Object>>();
        for (var l : lines) {
            @SuppressWarnings("unchecked") var line = (Map<String, Object>) l;
            all.add(line);
        }
        return receipt(send(sale(total, all, List.of(pay(cash, total)))).ok().body().get("id").asString());
    }

    JsonNode receipt(String id) { return owner.get("/api/pos/receipts/" + id).ok().body(); }
    JsonNode record(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    JsonNode sums() { return owner.get("/api/pos/shifts/" + shift + "/sums").ok().body(); }
    String approval() { return owner.post("/api/pos/approvals", Map.of("shiftId", shift, "managerId", manager, "pin", "8264")).ok().body().get("id").asString(); }
    void move(String reason, Object amount) { owner.post("/api/pos/cash", Map.of("key", UUID.randomUUID().toString(), "shiftId", shift, "cashierId", cashier, "reasonId", reason, "amount", amount)).ok(); }
}
