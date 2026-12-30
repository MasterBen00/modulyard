package com.modulyard;

import static com.modulyard.HrDesk.with;
import static com.modulyard.PayrollDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PeopleOperationsTest extends IntegrationTest {
    @Test
    void anIndependentApproverCannotReserveTheSameHeadcountTwice() {
        var owner = signUp("Headcount");
        var hr = new HrDesk(owner);
        var position = hr.make("hr.position", "name", "Analyst");
        var department = hr.make("organisation.department", "name", "Risk");
        var plan = hr.make("hr.headcount_plan", "name", "Risk analysts", "positionId", position, "departmentId", department, "seats", 2);
        hr.person("Existing employee", "positionId", position, "departmentId", department);
        owner.post("/api/roles", Map.of("name", "Headcount reviewer", "permissions", Map.of(
                "hr.opening.view", "ALL", "hr.opening.approve_headcount", "ALL", "hr.headcount_plan.view", "ALL"))).ok();
        var reviewer = addMember(owner, "Headcount reviewer");
        var first = hr.make("hr.opening", "name", "First analyst", "positionId", position, "departmentId", department, "places", 1);
        var second = hr.make("hr.opening", "name", "Second analyst", "positionId", position, "departmentId", department, "places", 1);
        hr.act("hr.opening", first, "open").is(409);
        hr.act("hr.opening", first, "approve_headcount").is(403);
        reviewer.post("/api/records/hr.opening/" + first + "/actions/approve_headcount").ok();
        assertThat(reviewer.get("/api/hr/headcount/" + plan).ok().body().get("seatsCommitted").asInt()).isEqualTo(1);
        reviewer.post("/api/records/hr.opening/" + second + "/actions/approve_headcount").is(409);
        hr.edit("hr.opening", first, "places", 2).is(422);
        hr.act("hr.opening", first, "open").ok();
        hr.act("hr.opening", first, "close").ok();
        reviewer.post("/api/records/hr.opening/" + second + "/actions/approve_headcount").ok();
        assertThat(reviewer.get("/api/hr/headcount/" + plan).ok().body().get("workforce").asInt()).isEqualTo(1);
    }

    @Test
    void theBangladeshFixtureReconcilesOneReturnedTransferAndKeepsTheNextRunCorrection() {
        var owner = signUp("Payroll transfer review");
        var d = new PayrollDesk(owner);
        var person = d.hr.person("Asha");
        var originalContract = d.contract(person, "MONTHLY", "30000", "2025-01-01", null);
        d.paid("Another employee", "20000");
        var run = d.approved("2026-10-01");
        var slip = d.slipId(run, person);
        var frozen = d.slip(run, person);
        assertThat(net(frozen)).isEqualByComparingTo("30000");
        var runPath = "/api/payroll/runs/" + run;
        var review = runPath + "/payment-review";
        var approved = owner.get(review).ok().body();
        payment(approved, "50000", "0", "50000");
        assertThat(approved.get("approvalEntry").asString()).isNotBlank();
        assertThat(approved.get("paymentEntry").isNull()).isTrue();
        owner.post("/api/roles", Map.of("name", "Own payroll records", "permissions", Map.of(
                "payroll.run.view", "ALL", "payroll.run.pay", "ALL", "payroll.payslip.view", "OWN",
                "hr.salary.view", "ALL", "hr.bank.view", "ALL"))).ok();
        var restricted = addMember(owner, "Own payroll records");
        restricted.get(review).is(403);
        restricted.post(runPath + "/bank-file").is(403);
        var outsider = signUp("Separate payroll company");
        outsider.get(review).is(404);
        outsider.post(runPath + "/bank-file").is(404);
        var file = owner.download("POST", runPath + "/bank-file", Map.of());
        assertThat(file.statusCode()).isEqualTo(200);
        assertThat(new String(file.body(), java.nio.charset.StandardCharsets.UTF_8)).contains("30000", "20000");
        var bank = d.bank();
        var alternate = Fill.add(owner, "accounting.account", Map.of("code", "1029", "name", "Alternate payroll bank", "kind", "BANK"));
        d.step(run, "pay", "on", "2026-11-02", "bankId", bank, "reference", "Batch 01").ok();
        var paid = owner.get(review).ok().body();
        payment(paid, "50000", "50000", "0");
        assertThat(paid.get("paymentEntry").asString()).isNotBlank();
        var path = "/api/payroll/runs/" + run + "/transfers";
        addMember(owner, "Staff").get(path).is(403);
        var request = with("slip", slip, "on", "2026-11-03", "reference", "Returned 01", "reason", "Beneficiary account was closed");
        var returned = owner.post(path, request).ok().body();
        assertThat(owner.post(path, request).ok().body()).isEqualTo(returned);
        owner.post(path, with("slip", slip, "on", "2026-11-03", "reference", "Another", "reason", "Duplicate return")).is(409);
        assertThat(n(owner.get(path).ok().body().get(0).get("amount"))).isEqualByComparingTo("30000");
        assertThat(wagesOwed(owner)).isEqualByComparingTo("30000");
        payment(owner.get(review).ok().body(), "50000", "20000", "30000");
        assertThat(owner.post("/api/payroll/slips/" + slip).ok().body().get("state").asString()).isEqualTo("APPROVED");
        var retry = with("on", "2026-11-04", "bankId", alternate, "reference", "Paid 02");
        var retryPath = path + "/" + returned.get("id").asString() + "/retry";
        var receipt = owner.post(retryPath, retry).ok().body();
        assertThat(owner.post(retryPath, retry).ok().body()).isEqualTo(receipt);
        assertThat(wagesOwed(owner)).isZero();
        payment(owner.get(review).ok().body(), "50000", "50000", "0");
        assertThat(d.slip(run, person)).isEqualTo(frozen);
        assertThat(owner.post("/api/payroll/slips/" + slip).ok().body().get("state").asString()).isEqualTo("PAID");
        assertThat(owner.get(path).ok().body().get(0).get("retryEntry").asString()).isEqualTo(receipt.get("id").asString());
        assertThat(postedBankBalance(owner, bank)).isEqualByComparingTo("-20000");
        assertThat(postedBankBalance(owner, alternate)).isEqualByComparingTo("-30000");

        var secondRequest = with("slip", slip, "on", "2026-11-05", "reference", "Returned 02", "reason", "Retry rejected by bank");
        var secondReturn = owner.post(path, secondRequest).ok().body();
        assertThat(owner.post(path, secondRequest).ok().body()).isEqualTo(secondReturn);
        assertThat(postedBankBalance(owner, alternate)).isZero();
        assertThat(postedBankBalance(owner, bank)).isEqualByComparingTo("-20000");
        payment(owner.get(review).ok().body(), "50000", "20000", "30000");
        var finalRetry = path + "/" + secondReturn.get("id").asString() + "/retry";
        owner.post(finalRetry, with("on", "2026-11-06", "bankId", bank, "reference", "Paid 03")).ok();
        assertThat(postedBankBalance(owner, bank)).isEqualByComparingTo("-50000");
        assertThat(postedBankBalance(owner, alternate)).isZero();
        assertThat(wagesOwed(owner)).isZero();
        payment(owner.get(review).ok().body(), "50000", "50000", "0");
        assertThat(d.slip(run, person)).isEqualTo(frozen);

        d.hr.edit(HrDesk.CONTRACT, originalContract, "endsOn", "2026-10-15").ok();
        d.contract(person, "MONTHLY", "36200", "2026-10-16", null);
        var next = d.run("2026-11-01");
        assertThat(net(d.slip(next, person))).isEqualByComparingTo("39400");
        assertThat(d.slip(next, person).get("lines").toString()).contains("correction for October 2026");
        d.check();
    }

    private static void payment(tools.jackson.databind.JsonNode review, String approved, String paid, String outstanding) {
        assertThat(n(review.get("approvedNet"))).isEqualByComparingTo(approved);
        assertThat(n(review.get("netPaid"))).isEqualByComparingTo(paid);
        assertThat(n(review.get("outstanding"))).isEqualByComparingTo(outstanding);
    }

    private static BigDecimal wagesOwed(Browser owner) {
        return everything().sql("""
                SELECT coalesce(sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)), 0)
                  FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id
                  JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED'
                 WHERE a.company_id = ? AND a.role = 'WAGES_OWED'
                """).param(owner.companyId()).query(BigDecimal.class).single();
    }

    private static BigDecimal postedBankBalance(Browser owner, String bank) {
        return everything().sql("""
                SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0)
                  FROM accounting.entry_line l JOIN accounting.entry e ON e.company_id = l.company_id AND e.id = l.parent_id
                 WHERE l.company_id = ? AND l.account_id = ?::uuid AND e.state = 'POSTED'
                """).params(owner.companyId(), bank).query(BigDecimal.class).single();
    }
}
