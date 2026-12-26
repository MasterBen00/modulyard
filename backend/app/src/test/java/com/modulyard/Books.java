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

    /** What must be true of any books, whatever happened in them. */
    void check() {
        for (var name : List.of("trial_balance?on=2099-12-31", "balance_sheet?on=2099-12-31", "ageing?on=2099-12-31&side=CUSTOMER", "ageing?on=2099-12-31&side=SUPPLIER", "cash_flow?from=2000-01-01&to=2099-12-31")) {
            var result = owner.get("/api/reports/accounting." + name).ok().body().get("result");
            if (!result.get("problem").isNull()) throw new AssertionError(name + ": " + result);
        }
    }
}
