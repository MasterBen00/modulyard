package com.modulyard;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Accounting steps that several tests take. */
class Books {

    final IntegrationTest.Browser owner;

    Books(IntegrationTest.Browser owner) {
        this.owner = owner;
        var made = owner.post("/api/accounting/setup", Map.of("template", "bangladesh"));
        // Several modules fill one company, and the first of them does this.
        if (made.status() != 409) made.ok();
        // The template's rates start on the day their source covers. The tests also use earlier days.
        IntegrationTest.everything().sql("UPDATE catalogue.tax_rate SET starts_on = '2020-01-01' WHERE company_id = ?").param(owner.companyId()).update();
    }

    String add(String type, Map<String, Object> values) { return Fill.add(owner, type, values); }

    String post(String type, Map<String, Object> values) {
        var id = add(type, values);
        act(type, id, "post").ok();
        return id;
    }

    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }

    JsonNode get(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }

    private String find(String type, String field, String value) {
        return owner.post("/api/records/" + type + "/find", Map.of("filters", List.of(Map.of("field", field, "operator", "is", "value", value)))).ok().body().get("rows").get(0).get("id").asString();
    }

    String account(String code) { return find("accounting.account", "code", code); }
    String tax(String name) { return find("catalogue.tax_group", "name", name); }

    JsonNode report(String key, String questions) { return owner.get("/api/reports/accounting." + key + "?" + questions).ok().body().get("result"); }

    /** The number in one column of the row whose first text is this. */
    BigDecimal figure(JsonNode report, String row, int column) {
        for (var r : report.get("rows")) if (r.get("values").get(0) != null && r.get("values").get(0).asString("").endsWith(row)) return number(r.get("values").get(column));
        throw new AssertionError("No row " + row + " in " + report);
    }

    static BigDecimal number(JsonNode value) { return value == null || value.isNull() ? BigDecimal.ZERO : new BigDecimal(value.asString()); }

    /** Each finds what does not agree between the books and the rest of the app. */
    private static final Map<String, String> AGREED = Map.of(
            "What a contact owes is the same in the ledger and in the open bills", """
                    WITH g AS (SELECT a.kind, l.contact_id, sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) s FROM accounting.entry e JOIN accounting.entry_line l ON l.parent_id = e.id
                                 JOIN accounting.account a ON a.id = l.account_id WHERE e.company_id = :company AND e.state = 'POSTED' AND a.kind IN ('RECEIVABLE', 'PAYABLE') GROUP BY 1, 2),
                         o AS (SELECT CASE side WHEN 'CUSTOMER' THEN 'RECEIVABLE' ELSE 'PAYABLE' END kind, contact_id, sum(CASE WHEN owed = (side = 'CUSTOMER') THEN balance ELSE -balance END) s
                                 FROM accounting.open_item WHERE company_id = :company GROUP BY 1, 2)
                    SELECT coalesce(g.kind, o.kind) kind, g.s ledger, o.s open FROM g FULL JOIN o ON o.kind = g.kind AND o.contact_id = g.contact_id WHERE coalesce(g.s, 0) <> coalesce(o.s, 0)""",
            "The stock account is worth what the goods are worth", """
                    SELECT * FROM (SELECT (SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry e JOIN accounting.entry_line l ON l.parent_id = e.id
                                             WHERE l.account_id = a.id AND e.state = 'POSTED') ledger,
                                          (SELECT coalesce(sum(value), 0) FROM inventory.item_value WHERE company_id = :company) goods
                                     FROM accounting.account a WHERE a.company_id = :company AND a.role = 'STOCK') x WHERE ledger <> goods""",
            "An item has as many as lie in all its places", """
                    SELECT v.item_id, v.quantity, s.q FROM inventory.item_value v LEFT JOIN (SELECT item_id, sum(quantity) q FROM inventory.stock WHERE owner_contact_id IS NULL GROUP BY 1) s ON s.item_id = v.item_id
                     WHERE v.company_id = :company AND v.quantity <> coalesce(s.q, 0)""",
            "What is open on a bill is its amount less what settled it", """
                    SELECT o.number, o.amount, o.balance, s.a FROM accounting.open_item o LEFT JOIN LATERAL (
                           SELECT sum(CASE WHEN x.owed_id = o.id THEN x.amount ELSE coalesce(x.paid_amount, x.amount) END) a FROM accounting.settlement x WHERE (x.owed_id = o.id OR x.paid_id = o.id) AND x.undone_at IS NULL) s ON true
                     WHERE o.company_id = :company AND o.amount - o.balance <> coalesce(s.a, 0)""",
            "An invoice shows what is open on it", """
                    SELECT i.number, i.state, i.balance, o.balance open FROM accounting.invoice i JOIN accounting.open_item o ON o.source_id = i.id AND o.source_type = 'accounting.invoice'
                     WHERE i.company_id = :company AND (i.balance <> o.balance OR (i.state = 'PAID') <> (i.balance = 0))""");

    /** What must be true of any books, whatever happened in them. */
    void check() {
        for (var name : List.of("trial_balance?on=2099-12-31", "balance_sheet?on=2099-12-31", "ageing?on=2099-12-31&side=CUSTOMER", "ageing?on=2099-12-31&side=SUPPLIER", "cash_flow?from=2000-01-01&to=2099-12-31")) {
            var result = owner.get("/api/reports/accounting." + name).ok().body().get("result");
            if (!result.get("problem").isNull()) throw new AssertionError(name + ": " + result);
        }
        for (var agreed : AGREED.entrySet()) {
            var wrong = IntegrationTest.everything().sql(agreed.getValue()).param("company", owner.companyId()).query().listOfRows();
            if (!wrong.isEmpty()) throw new AssertionError(agreed.getKey() + ": " + wrong);
        }
    }

    /** Sets up the books. @return the account for cash */
    static String account(IntegrationTest.Browser owner) {
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh"));
        return owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "code", "operator", "is", "value", "1000")))).ok().body().get("rows").get(0).get("id").asString();
    }
}
