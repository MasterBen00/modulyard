package com.modulyard;

import static com.modulyard.HrDesk.with;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Payroll steps that several tests take. The books are set up and the Bangladesh start is used: 60% basic, half of that for rent, a tenth for medical. */
class PayrollDesk {

    static final String RUN = "payroll.run", LOAN = "payroll.loan", INPUT = "payroll.input", KIND = "payroll.input_kind", STRUCTURE = "payroll.structure", USE = "payroll.structure_use", PROFILE = "payroll.tax_profile", RATE = "payroll.rate";

    final IntegrationTest.Browser owner;
    final Books books;
    final HrDesk hr;

    PayrollDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        books = new Books(owner);
        hr = new HrDesk(owner);
        owner.post("/api/payroll/start", Map.of("startsOn", "2026-05-01", "basicPercent", "60", "housePercent", "50", "medicalPercent", "10")).ok();
    }

    static BigDecimal n(JsonNode value) { return Books.number(value); }

    void settings(Object... pairs) {
        var values = new HashMap<String, Object>();
        owner.get("/api/payroll/settings").ok().body().get("settings").properties().forEach(e -> values.put(e.getKey(), e.getValue().isNull() ? null : e.getValue().isBoolean() ? (Object) e.getValue().asBoolean() : e.getValue().asString()));
        values.putAll(with(pairs));
        owner.put("/api/payroll/settings", values).ok();
    }

    String contract(String person, String kind, String wage, String from, String to) {
        var id = hr.make(HrDesk.CONTRACT, "employeeId", person, "wageKind", kind, "startsOn", from, "endsOn", to);
        owner.put("/api/hr/contracts/" + id + "/wage", Map.of("amount", wage)).ok();
        return id;
    }

    /** Somebody with one open contract since the start of 2025. */
    String paid(String name, String wage) {
        var person = hr.person(name);
        contract(person, "MONTHLY", wage, "2025-01-01", null);
        return person;
    }

    String run(String firstDay, Object... more) {
        var values = with(more);
        values.putIfAbsent("pays", "MONTH");
        values.put("startsOn", firstDay);
        var id = Fill.add(owner, RUN, values);
        workOut(id).ok();
        return id;
    }

    IntegrationTest.Answer step(String run, String step, Object... body) { return owner.post("/api/payroll/runs/" + run + "/" + step, with(body)); }
    IntegrationTest.Answer workOut(String run) { return step(run, "work-out"); }

    /** The owner is alone here, so may approve. */
    void approve(String run) {
        step(run, "submit", "looked", true).ok();
        step(run, "approve").ok();
    }
    String approved(String firstDay, Object... more) {
        var id = run(firstDay, more);
        approve(id);
        return id;
    }

    JsonNode values(String run) { return hr.values(RUN, run); }
    JsonNode overview(String run) { return owner.get("/api/payroll/runs/" + run).ok().body(); }
    List<String> warnings(String run, String level) { return overview(run).get("warnings").valueStream().filter(w -> w.get("level").asString().equals(level)).map(w -> w.get("code").asString()).toList(); }

    String slipId(String run, String person) {
        return overview(run).get("people").valueStream().filter(p -> p.get("employeeId").asString().equals(person)).map(p -> p.get("slipId").asString()).findFirst().orElseThrow(() -> new AssertionError("No payslip: " + overview(run)));
    }
    JsonNode slip(String run, String person) { return owner.post("/api/payroll/slips/" + slipId(run, person)).ok().body().get("slip"); }
    boolean has(String run, String person) { return overview(run).get("people").valueStream().anyMatch(p -> p.get("employeeId").asString().equals(person)); }

    static BigDecimal net(JsonNode slip) { return n(slip.get("sums").get("net")); }
    static BigDecimal sum(JsonNode slip, String what) { return n(slip.get("sums").get(what)); }
    /** All lines with this name in formulas, of one section. */
    static BigDecimal line(JsonNode slip, String section, String code) {
        return slip.get("lines").valueStream().filter(l -> l.get("code").asString().equals(code) && l.get("section").asString().equals(section)).map(l -> n(l.get("amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
    static BigDecimal line(JsonNode slip, String code) { return line(slip, "PAY", code); }

    String bank() { return books.account("1020"); }
    String kind(String name) { return owner.post("/api/records/" + KIND + "/find", Map.of("filters", List.of(Map.of("field", "name", "operator", "is", "value", name)))).ok().body().get("rows").get(0).get("id").asString(); }
    String extra(String person, String kind, String amount, String date) { return hr.make(INPUT, "employeeId", person, "kindId", kind(kind), "amount", amount, "date", date); }

    /** A simple structure for everybody, from a day. */
    String structure(String from, Object... lines) {
        var id = hr.make(STRUCTURE, "name", "Own", "lines", List.of(lines));
        hr.make(USE, "structureId", id, "startsOn", from);
        return id;
    }
    static Map<String, Object> formula(String code, String kind, String formula) { return with("title", code, "code", code, "kind", kind, "how", "FORMULA", "formula", formula); }

    /** What must be true of any payroll, whatever happened in it. */
    void check() {
        books.check();
        var company = owner.companyId();
        var all = IntegrationTest.everything();
        java.util.function.BiConsumer<String, String> none = (what, sql) -> {
            var found = all.sql(sql).param(UUID.fromString(company.toString())).query(Integer.class).single();
            if (found != 0) throw new AssertionError(what + ": " + found);
        };
        none.accept("A run that does not add up", "SELECT count(*) FROM payroll.run WHERE company_id = ? AND net <> earnings + paid_back - deductions");
        none.accept("A loan below zero, or that does not agree with its entries", "SELECT count(*) FROM payroll.loan l WHERE company_id = ? AND (balance < 0 OR state <> 'DRAFT' AND amount - balance <> (SELECT coalesce(sum(e.amount), 0) FROM payroll.loan_entry e WHERE e.loan_id = l.id))");
        none.accept("Wages to pay that differ from approved runs", """
                SELECT count(*) FROM (SELECT coalesce((SELECT sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' WHERE a.company_id = c.id AND a.role = 'WAGES_OWED'), 0) AS books,
                  coalesce((SELECT sum(net) FROM payroll.run WHERE company_id = c.id AND state = 'APPROVED'), 0) AS runs FROM platform.company c WHERE c.id = ?) x WHERE books <> runs""");
        none.accept("Tax in the books that differs", """
                SELECT count(*) FROM (SELECT coalesce((SELECT sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' WHERE a.company_id = c.id AND a.role = 'WAGE_TAX'), 0) AS books,
                  coalesce((SELECT sum(tax) FROM payroll.run WHERE company_id = c.id AND state IN ('APPROVED', 'PAID')), 0) AS runs FROM platform.company c WHERE c.id = ?) x WHERE books <> runs""");
    }
}
