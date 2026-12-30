package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgencyDeliveryTest extends IntegrationTest {
    private static final String CHANGE = "projects.change_order", PROJECT = "projects.project", REPAIR = "helpdesk.repair";

    @Test
    void aChangeOnlyIncreasesTheFixedPriceAndBudgetAfterApproval() {
        var owner = signUp("Agency changes");
        new Books(owner);
        var desk = new ProjectsDesk(owner);
        var project = desk.project("Studio refresh", Map.of("billing", "FIXED", "price", 1000, "budget", 700, "budgetHours", 30));
        var change = Fill.add(owner, CHANGE, Map.of("projectId", project, "name", "Mobile layout", "scope", "Add a responsive layout", "priceDelta", 200,
                "budgetDelta", 100, "hoursDelta", 5, "evidence", "Client approval AP-4"));
        desk.act(CHANGE, change, "submit").ok();
        assertThat(Books.number(desk.ready(project).get("left"))).isEqualByComparingTo("1000");
        desk.change(PROJECT, project, Map.of("description", "New project notes")).ok();
        desk.act(CHANGE, change, "approve").is(409);
        desk.act(CHANGE, change, "reopen").ok();
        desk.act(CHANGE, change, "submit").ok();
        owner.post("/api/roles", Map.of("name", "Change reader", "permissions", Map.of("projects.change_order.view", "ALL", "projects.project.view", "ALL"))).ok();
        ProjectsDesk.act(addMember(owner, "Change reader"), CHANGE, change, "approve").is(403);
        desk.act(CHANGE, change, "approve").ok();
        desk.act(CHANGE, change, "approve").is(409);
        var update = desk.get(PROJECT, project);
        assertThat(Books.number(update.get("price"))).isEqualByComparingTo("1200");
        assertThat(Books.number(update.get("budget"))).isEqualByComparingTo("800");
        assertThat(Books.number(update.get("budgetHours"))).isEqualByComparingTo("35");
        var rejected = Fill.add(owner, CHANGE, Map.of("projectId", project, "name", "Extra colours", "scope", "Two colour themes", "priceDelta", 150, "evidence", "Client note"));
        desk.act(CHANGE, rejected, "submit").ok();
        desk.act(CHANGE, rejected, "reject").ok();
        assertThat(Books.number(desk.ready(project).get("left"))).isEqualByComparingTo("1200");
        var draft = desk.billed(project);
        assertThat(Books.number(desk.get("accounting.invoice", draft).get("total"))).isEqualByComparingTo("1200");
        var reduce = Fill.add(owner, CHANGE, Map.of("projectId", project, "name", "Reduce price", "scope", "Remove extras", "priceDelta", -20, "evidence", "AP-5"));
        desk.act(CHANGE, reduce, "submit").is(422);
    }

    @Test
    void repairsInvoiceOnlyChargeableWorkAndIssueNamedPartsOnce() {
        var owner = signUp("Agency repairs");
        new Books(owner);
        var records = new ProjectsDesk(owner);
        var stock = new Stockroom(owner);
        var part = stock.item("Replacement switch", 5);
        stock.receive(Stockroom.line(part, 4, "cost", 5));
        var empty = stock.add("inventory.warehouse", Map.of("name", "Empty service store"));
        var repair = Fill.add(owner, REPAIR, Map.of("product", "Control panel", "contactId", records.client,
                "problem", "Faulty switch", "decision", "YES", "decisionReason", "Client warranty", "warehouseId", empty,
                "lines", List.of(Map.of("kind", "PART", "text", "Switch", "quantity", 2, "price", 15, "itemId", part),
                        Map.of("kind", "WORK", "text", "Onsite visit", "quantity", 1, "price", 40, "neverFree", true))));
        records.act(REPAIR, repair, "bill").is(409);
        records.act(REPAIR, repair, "agree").ok();
        records.act(REPAIR, repair, "ready").ok();
        owner.post("/api/roles", Map.of("name", "Repair reader", "permissions", Map.of("helpdesk.repair.view", "ALL"))).ok();
        ProjectsDesk.act(addMember(owner, "Repair reader"), REPAIR, repair, "bill").is(403);
        records.act(REPAIR, repair, "issue").is(409);
        assertThat(Books.number(stock.stock(part).get("level").get("onHand"))).isEqualByComparingTo("4");
        records.act(REPAIR, repair, "again").ok();
        records.change(REPAIR, repair, Map.of("warehouseId", stock.main)).ok();
        records.act(REPAIR, repair, "agree").ok();
        records.act(REPAIR, repair, "ready").ok();
        records.act(REPAIR, repair, "issue").ok();
        records.act(REPAIR, repair, "issue").is(409);
        assertThat(Books.number(stock.stock(part).get("level").get("onHand"))).isEqualByComparingTo("2");
        records.act(REPAIR, repair, "bill").ok();
        records.act(REPAIR, repair, "bill").is(409);
        records.act(REPAIR, repair, "again").is(409);
        var fixed = records.get(REPAIR, repair);
        assertThat(fixed.get("warranty").asString()).isEqualTo("YES");
        assertThat(Books.number(fixed.get("customerPays"))).isEqualByComparingTo("40");
        var invoice = records.get("accounting.invoice", fixed.get("invoiceId").asString());
        assertThat(invoice.get("lines").size()).isEqualTo(1);
        assertThat(Books.number(invoice.get("total"))).isEqualByComparingTo("40");
        assertThat(fixed.get("deliveryId").asString()).isNotEmpty();

        var covered = Fill.add(owner, REPAIR, Map.of("product", "Panel", "contactId", records.client,
                "problem", "Recalibration", "decision", "YES", "decisionReason", "Covered service",
                "lines", List.of(Map.of("kind", "WORK", "text", "Calibration", "quantity", 1, "price", 30))));
        records.act(REPAIR, covered, "agree").ok();
        records.act(REPAIR, covered, "ready").ok();
        records.act(REPAIR, covered, "bill").is(409);
        records.act(REPAIR, covered, "issue").is(409);
    }
}
