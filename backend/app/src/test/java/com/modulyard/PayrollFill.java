package com.modulyard;

import static com.modulyard.HrDesk.with;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Other modules may have filled this company already, so it only pays its own person. */
@Component
class PayrollFill implements Fill {

    private static String make(IntegrationTest.Browser owner, String type, Object... pairs) { return Fill.add(owner, type, with(pairs)); }

    @Override
    public void fill(IntegrationTest.Browser owner) {
        if (IntegrationTest.everything().sql("SELECT count(*) FROM accounting.settings WHERE company_id = ?").param(owner.companyId()).query(Integer.class).single() == 0)
            owner.post("/api/accounting/setup", Map.of("template", "bangladesh")).ok();
        var month = LocalDate.now().withDayOfMonth(1);
        owner.post("/api/payroll/start", Map.of("startsOn", month.toString(), "basicPercent", "60", "housePercent", "50", "medicalPercent", "10")).ok();
        owner.put("/api/payroll/settings", with("unusualPercent", "20", "dailyPays", "MONTH", "hourlyPays", "MONTH", "loanPercent", "30", "loanLeaves", "0", "lookBack", 3, "withClaims", true, "payDays", 7, "smallestGroup", 2)).ok();
        var person = make(owner, "hr.employee", "name", "Paula Example", "joinedOn", month.minusYears(2).toString());
        var contract = make(owner, "hr.contract", "employeeId", person, "wageKind", "MONTHLY", "startsOn", month.minusYears(2).toString());
        owner.put("/api/hr/contracts/" + contract + "/wage", Map.of("amount", "90000")).ok();
        var group = owner.post("/api/records/payroll.tax_group/find", Map.of()).ok().body().get("rows").get(0).get("id").asString();
        make(owner, "payroll.tax_profile", "employeeId", person, "startsOn", month.toString(), "groupId", group);
        var kind = owner.post("/api/records/payroll.input_kind/find", Map.of()).ok().body().get("rows").get(0).get("id").asString();
        make(owner, "payroll.input", "employeeId", person, "kindId", kind, "date", month.toString(), "amount", "500");
        var loan = make(owner, "payroll.loan", "employeeId", person, "kind", "LOAN", "amount", "2000", "instalment", "500", "startsOn", month.toString());
        owner.post("/api/payroll/loans/" + loan + "/pay-out", Map.of("on", LocalDate.now().toString(), "before", true)).ok();
        var run = make(owner, "payroll.run", "pays", "MONTH", "startsOn", month.toString(), "bookOn", LocalDate.now().toString());
        for (var other : owner.post("/api/records/hr.employee/find", Map.of("filters", List.of())).ok().body().get("rows"))
            if (!other.get("id").asString().equals(person)) owner.post("/api/payroll/runs/" + run + "/skip", Map.of("employeeId", other.get("id").asString(), "reason", "Not in this test", "later", false)).ok();
        if (IntegrationTest.everything().sql("SELECT count(*) FROM payroll.run_skip WHERE company_id = ?").param(owner.companyId()).query(Integer.class).single() == 0) {
            var away = make(owner, "hr.employee", "name", "Somebody away", "joinedOn", month.toString());
            owner.post("/api/payroll/runs/" + run + "/skip", Map.of("employeeId", away, "reason", "Paid elsewhere", "later", false)).ok();
        }
        owner.post("/api/payroll/runs/" + run + "/work-out").ok();
        owner.post("/api/payroll/runs/" + run + "/amounts").ok();
        owner.post("/api/payroll/runs/" + run + "/submit", Map.of("looked", true)).ok();
        owner.post("/api/payroll/runs/" + run + "/approve").ok();
        var bank = owner.post("/api/records/accounting.account/find",
                Map.of("filters", List.of(Map.of("field", "code", "operator", "is", "value", "1020"))))
                .ok().body().get("rows").get(0).get("id").asString();
        var transfers = "/api/payroll/runs/" + run;
        var slip = IntegrationTest.everything().sql("SELECT id FROM payroll.payslip WHERE company_id = ? AND run_id = ?::uuid AND employee_id = ?::uuid")
                .params(owner.companyId(), run, person).query(java.util.UUID.class).single();
        var paidOn = LocalDate.now(java.time.ZoneId.of(owner.me().get("company").get("timeZone").asString()));
        owner.post(transfers + "/pay", with("on", paidOn, "bankId", bank, "reference", "Fixture pay batch")).ok();
        owner.post(transfers + "/transfers", with("slip", slip, "on", paidOn,
                "reference", "Fixture bank return", "reason", "Account closed")).ok();
        var account = make(owner, "accounting.account", "code", "2340", "name", "Provident fund", "kind", "CURRENT_LIABILITY");
        make(owner, "payroll.structure", "name", "With savings", "lines", List.of(with("title", "Savings", "code", "pf_own", "kind", "DEDUCTION", "how", "FORMULA", "formula", "wage / 10", "accountId", account)));
        var fund = make(owner, "payroll.fund", "name", "Fund", "ownCode", "pf_own", "accountId", account);
        make(owner, "payroll.fund_move", "fundId", fund, "employeeId", person, "kind", "BEFORE", "date", month.toString(), "own", "100");
    }
}
