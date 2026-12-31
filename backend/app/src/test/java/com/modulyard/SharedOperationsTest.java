package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SharedOperationsTest extends IntegrationTest {
    @Test
    void aSeparateReviewerAllowsAnExceptionForOnlyTheHeldOrder() {
        var owner = signUp("Transaction controls");
        var desk = new SalesDesk(owner);
        new Books(owner);
        var today = LocalDate.now();
        var orders = List.of(desk.draft(SalesDesk.ORDER, Map.of(), List.of(SalesDesk.work("Support", 100))),
                desk.draft(SalesDesk.ORDER, Map.of(), List.of(SalesDesk.work("Repair", 150))));
        owner.post("/api/roles", Map.of("name", "Compliance reviewer", "permissions", Map.of(
                "risk.exception.view", "ALL", "risk.actions.confirm", "ALL"))).ok();
        var reviewer = addMember(owner, "Compliance reviewer");
        assertThat(owner.post("/api/records/risk.transaction_hold", Map.of("recordType", SalesDesk.ORDER, "recordId", "SO-404", "name", "Check", "reason", "Proof")).is(422).body().get("fields").get("recordId").asString()).startsWith("There is no order with this number.");
        var numbers = orders.stream().map(o -> desk.text(SalesDesk.ORDER, o, "number")).toList();
        if (!numbers.getFirst().equals(numbers.getLast())) owner.post("/api/records/risk.transaction_hold", Map.of("recordType", SalesDesk.ORDER, "recordId", numbers.getFirst().toLowerCase(), "name", "By its number", "reason", "Proof")).ok();
        for (var order : orders) {
            var hold = Fill.add(owner, "risk.transaction_hold", Map.of("recordType", SalesDesk.ORDER, "recordId", order,
                    "name", "Check service eligibility", "reason", "Acceptance proof pending"));
            assertThat(desk.text("risk.transaction_hold", hold, "orderNumber")).isEqualTo(desk.text(SalesDesk.ORDER, order, "number"));
            desk.act(SalesDesk.ORDER, order, "confirm").is(409);
            if (order.equals(orders.getFirst())) {
                var exception = Fill.add(owner, "risk.exception", Map.of("name", "Approved alternative evidence", "why", "Supervisor signed the log",
                        "transactionHoldId", hold, "untilOn", today.plusDays(2)));
                desk.act("risk.exception", exception, "allow").is(409);
                reviewer.post("/api/records/risk.exception/" + exception + "/actions/allow").ok();
                desk.act(SalesDesk.ORDER, order, "confirm").ok();
                assertThat(desk.text(SalesDesk.ORDER, order, "state")).isEqualTo("CONFIRMED");
            } else {
                var expired = Fill.add(owner, "risk.exception", Map.of("name", "Short exception", "why", "Requires renewal",
                        "transactionHoldId", hold, "untilOn", today.plusDays(1)));
                reviewer.post("/api/records/risk.exception/" + expired + "/actions/allow").ok();
                everything().sql("UPDATE risk.exception SET until_on = ? WHERE id = ?::uuid").params(today.minusDays(1), expired).update();
                desk.act(SalesDesk.ORDER, order, "confirm").is(409);
                desk.act("risk.transaction_hold", hold, "release").ok();
                desk.act(SalesDesk.ORDER, order, "confirm").ok();
            }
        }
    }

    @Test
    void contractReportsAndDueWorkRespectTheAssignedRole() {
        var owner = signUp("Contract work");
        var desk = new SalesDesk(owner);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Service hour", "symbol", "hr"));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Service", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit));
        owner.post("/api/roles", Map.of("name", "Own contracts", "permissions", Map.of(
                "sales.contract.view", "OWN", "sales.contract_obligation.view", "OWN", "sales.contract_obligation.edit", "OWN",
                "sales.reports.view", "ALL"))).ok();
        var worker = addMember(owner, "Own contracts");
        var employee = worker.me().get("userId").asString();
        var today = LocalDate.now();
        var contract = "sales.contract";
        var obligation = "sales.contract_obligation";
        var visible = Fill.add(owner, contract, Map.of("name", "Visible contract", "contactId", desk.customer, "ownerId", employee,
                "startsOn", today.minusDays(4), "endsOn", today.plusDays(5), "lines", List.of(Map.of("itemId", item, "quantity", 1, "price", 100))));
        var hidden = Fill.add(owner, contract, Map.of("name", "Hidden contract", "contactId", desk.customer,
                "startsOn", today.minusDays(4), "endsOn", today.plusDays(5), "lines", List.of(Map.of("itemId", item, "quantity", 1, "price", 250))));
        desk.act(contract, visible, "start").ok();
        desk.act(contract, hidden, "start").ok();
        var report = worker.get("/api/reports/sales.contracts").ok().body().toString();
        assertThat(report).contains("Visible contract").doesNotContain("Hidden contract");
        var work = Fill.add(owner, obligation, Map.of("name", "Send proof of delivery", "contractId", visible,
                "dueOn", today.minusDays(1), "ownerId", employee));
        var hiddenWork = Fill.add(owner, obligation, Map.of("name", "Hidden obligation", "contractId", hidden, "dueOn", today.minusDays(2)));
        var queue = "/api/morning/focus?keys=sales.contract_obligations";
        assertThat(worker.get(queue).ok().body().toString()).contains(work).doesNotContain(hiddenWork);
        worker.post("/api/records/" + obligation + "/" + work + "/actions/complete").is(409);
        worker.put("/api/records/" + obligation + "/" + work, Map.of("version", 1, "values", Map.of("proof", "Signed delivery note D-45"))).ok();
        worker.post("/api/records/" + obligation + "/" + work + "/actions/complete").ok();
        assertThat(worker.get(queue).ok().body().toString()).doesNotContain(work);
        assertThat(desk.text(obligation, work, "proof")).isEqualTo("Signed delivery note D-45");
    }
}
