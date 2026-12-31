package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MoreMoveInTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void employeesAndDealsMatchTheirHeadings() {
        var owner = signUp("Employees and deals");
        var desk = new MoveDesk(owner, worker);
        var office = Fill.add(owner, "organisation.department", Map.of("name", "Office"));
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Corner shop", "kind", "ORGANISATION", "customer", true));
        var employees = desk.upload("hr.employee", "Employee name,Employee number,Date of joining,Department,Work email\nAda,E-1,2026-01-02,Office,ada@example.test\n");
        var deals = desk.upload("crm.deal", "Deal name,Customer,Expected revenue,Probability,Expected closing\nMore tea,Corner shop,450,80,2027-02-01\n");
        assertThat(owner.get("/api/move-in").ok().body().toString()).contains("SUITE.employees", "SUITE.deals", "SUITE.assets");
        assertThat(desk.bring(employees, Map.of()).get("added").asInt()).isEqualTo(1);
        assertThat(desk.bring(deals, Map.of()).get("added").asInt()).isEqualTo(1);
        var employee = desk.one("hr.employee", "Ada").get("values");
        assertThat(employee.get("code").asString()).isEqualTo("E-1");
        assertThat(employee.get("departmentId").asString()).isEqualTo(office);
        assertThat(employee.get("joinedOn").asString()).isEqualTo("2026-01-02");
        var deal = desk.one("crm.deal", "More tea").get("values");
        assertThat(deal.get("contactId").asString()).isEqualTo(customer);
        assertThat(deal.get("state").asString()).isEqualTo("OPEN");
        assertThat(Books.number(deal.get("value"))).isEqualByComparingTo("450");
    }

    @Test
    void fixedAssetsUseTheOpeningValueOperation() {
        var assets = new AssetsDesk(signUp("Fixed assets"));
        var desk = new MoveDesk(assets.owner, worker);
        var file = desk.upload(AssetsDesk.ASSET, """
                Asset name,Asset category,Start date,Original cost,Written off already
                Cutting machine,Tools,2026-01-01,5000,1400
                Broken machine,Tools,2026-01-01,5000,6000
                """);
        var checked = desk.check(file, Map.of());
        assertThat(checked.get("right").asInt()).isEqualTo(1);
        assertThat(checked.get("problems").toString()).contains("more than the price");
        assertThat(assets.find(AssetsDesk.ASSET, "name", "Cutting machine")).isEmpty();
        assets.owner.post(MoveDesk.path(file) + "/import-right").ok();
        worker.runLong();
        var result = desk.one(AssetsDesk.ASSET, "Cutting machine").get("values");
        assertThat(Books.number(result.get("cost"))).isEqualByComparingTo("5000");
        assertThat(Books.number(result.get("depreciated"))).isEqualByComparingTo("1400");
        assertThat(Books.number(result.get("bookValue"))).isEqualByComparingTo("3600");
        assertThat(result.get("valuedOn").asString()).isEqualTo("2026-01-01");
        assets.check();

        // Undoing the import takes the value out of the books again, but leaves an asset that somebody worked on.
        var second = desk.upload(AssetsDesk.ASSET, "Asset name,Asset category,Start date,Original cost\nPress,Tools,2026-01-01,800\nSaw,Tools,2026-01-01,300\n");
        assertThat(desk.bring(second, Map.of()).get("added").asInt()).isEqualTo(2);
        var saw = desk.one(AssetsDesk.ASSET, "Saw");
        assets.owner.put("/api/records/" + AssetsDesk.ASSET + "/" + saw.get("id").asString(), Map.of("version", saw.get("version"), "values", Map.of("note", "Sharp"))).ok();
        assertThat(assets.owner.post(MoveDesk.path(second) + "/undo").ok().body().get("kept").asInt()).isEqualTo(1);
        assertThat(assets.find(AssetsDesk.ASSET, "name", "Press")).isEmpty();
        assertThat(Books.number(desk.one(AssetsDesk.ASSET, "Saw").get("values").get("bookValue"))).isEqualByComparingTo("300");
        assets.check();
    }
}
