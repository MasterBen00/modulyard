package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProjectConstructionTest extends IntegrationTest {

    @Test
    void measuredWorkIsBilledOnceAndPartOfItIsHeldBack() {
        var owner = signUp("Builders");
        var books = new Books(owner);
        var desk = new ProjectsDesk(owner);
        String due = Fill.add(owner, "accounting.account", Map.of("code", "1290", "name", "Held back by clients", "kind", "CURRENT_ASSET"));
        String owe = Fill.add(owner, "accounting.account", Map.of("code", "2190", "name", "Held back from subcontractors", "kind", "CURRENT_LIABILITY"));
        owner.put("/api/projects/held-accounts", Map.of("clientHeldAccountId", owe, "heldAccountId", owe)).is(422);
        owner.put("/api/projects/held-accounts", Map.of("clientHeldAccountId", due, "heldAccountId", owe)).ok();
        String project = desk.project("House", Map.of("billing", "MEASURED", "holdPercent", 10));
        String wall = Fill.add(owner, "projects.work_item", Map.of("projectId", project, "code", "2.1", "name", "Brick wall", "section", "Walls", "unit", "m²", "quantity", 100, "price", 50));
        owner.post("/api/records/projects.work_item", Map.of("projectId", project, "code", "2.1", "name", "Again", "unit", "m²", "quantity", 1)).is(422);

        // Two walls of 5 by 3, less a door of 2 by 1.
        String sheet = Fill.add(owner, "projects.measurement", Map.of("projectId", project, "lines", List.of(Map.of("workItemId", wall, "place", "North", "pieces", 2, "length", 5, "height", 3), Map.of("workItemId", wall, "place", "Door", "pieces", -1, "length", 2, "width", 1))));
        owner.post("/api/projects/" + project + "/bill-measured", Map.of()).is(409);
        ProjectsDesk.act(owner, "projects.measurement", sheet, "approve").ok();
        var work = owner.get("/api/projects/" + project + "/work").ok().body();
        assertThat(new BigDecimal(work.get("items").get(0).get("measured").asString())).isEqualByComparingTo("28");

        String invoice = owner.post("/api/projects/" + project + "/bill-measured", Map.of()).ok().body().get("id").asString();
        // The draft counts already, so the same work is not billed twice.
        owner.post("/api/projects/" + project + "/bill-measured", Map.of()).is(409);
        ProjectsDesk.act(owner, "projects.measurement", sheet, "open").is(409);
        ProjectsDesk.act(owner, "accounting.invoice", invoice, "post").ok();
        var posted = owner.get("/api/records/accounting.invoice/" + invoice).ok().body().get("record").get("values");
        assertThat(new BigDecimal(posted.get("total").asString())).isEqualByComparingTo("1260");
        work = owner.get("/api/projects/" + project + "/work").ok().body();
        assertThat(new BigDecimal(work.get("held").get("held").asString())).isEqualByComparingTo("140");

        owner.post("/api/projects/" + project + "/release-held", Map.of("amount", 141)).is(422);
        String later = owner.post("/api/projects/" + project + "/release-held", Map.of()).ok().body().get("id").asString();
        owner.post("/api/projects/" + project + "/release-held", Map.of()).is(409);
        ProjectsDesk.act(owner, "accounting.invoice", later, "post").ok();
        work = owner.get("/api/projects/" + project + "/work").ok().body();
        assertThat(new BigDecimal(work.get("held").get("held").asString())).isZero();

        // A member of staff sees the quantities, but not the prices.
        var staff = addMember(owner, "Staff");
        var seen = staff.get("/api/projects/" + project + "/work").ok().body();
        assertThat(seen.get("items").get(0).get("price").isNull()).isTrue();
        ProjectsDesk.act(staff, "projects.measurement", sheet, "open").is(403);
    }

    @Test
    void aSubcontractorIsPaidForWhatIsDone() {
        var owner = signUp("Main builder");
        var books = new Books(owner);
        var desk = new ProjectsDesk(owner);
        String owe = Fill.add(owner, "accounting.account", Map.of("code", "2190", "name", "Held back", "kind", "CURRENT_LIABILITY"));
        String cost = Fill.add(owner, "accounting.account", Map.of("code", "5190", "name", "Subcontractors", "kind", "COST_OF_SALES"));
        String roofer = Fill.add(owner, "contacts.contact", Map.of("name", "Roofer", "kind", "ORGANISATION", "supplier", true));
        String project = desk.project("Roof", Map.of("billing", "NONE"));
        String order = Fill.add(owner, "projects.subcontract", Map.of("name", "Roof work", "projectId", project, "contactId", roofer, "holdPercent", 5, "accountId", cost, "lines", List.of(Map.of("name", "Tiles", "unit", "m²", "quantity", 200, "price", 10, "done", 100))));
        owner.post("/api/projects/subcontracts/" + order + "/bill", Map.of()).is(409);
        owner.put("/api/projects/held-accounts", Map.of("heldAccountId", owe)).ok();
        String bill = owner.post("/api/projects/subcontracts/" + order + "/bill", Map.of()).ok().body().get("id").asString();
        int version = owner.get("/api/records/accounting.bill/" + bill).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/accounting.bill/" + bill, Map.of("version", version, "values", Map.of("reference", "R-77"))).ok();
        ProjectsDesk.act(owner, "accounting.bill", bill, "post").ok();
        var view = owner.get("/api/projects/subcontracts/" + order).ok().body();
        assertThat(new BigDecimal(view.get("billed").asString())).isEqualByComparingTo("1000");
        assertThat(new BigDecimal(view.get("toBill").asString())).isZero();
        assertThat(new BigDecimal(view.get("held").get("held").asString())).isEqualByComparingTo("50");
        // The project carries the whole cost, also the part that is paid later.
        assertThat(new BigDecimal(owner.get("/api/projects/" + project + "/money").ok().body().get("otherCosts").asString())).isEqualByComparingTo("1000");
        var rows = owner.get("/api/reports/projects.held_back").ok().body().get("result").get("rows");
        assertThat(rows).hasSize(1);
    }

    @Test
    void theDiaryHasEachDayOnceAndStaysAfterSigning() {
        var owner = signUp("Site");
        var desk = new ProjectsDesk(owner);
        String project = desk.project("Bridge", Map.of("billing", "NONE"));
        var day = Map.of("projectId", project, "date", ProjectsDesk.day(1).toString(), "weather", "RAIN", "lostHours", 2, "crews", List.of(Map.of("name", "Steel", "people", 4, "hours", 8), Map.of("name", "Crane", "people", 1, "hours", 6)));
        String id = Fill.add(owner, "projects.site_day", day);
        owner.post("/api/records/projects.site_day", day).is(422);
        ProjectsDesk.act(owner, "projects.site_day", id, "sign").ok();
        var signed = owner.get("/api/records/projects.site_day/" + id).ok().body().get("record");
        assertThat(new BigDecimal(signed.get("values").get("hours").asString())).isEqualByComparingTo("38");
        owner.put("/api/records/projects.site_day/" + id, Map.of("version", signed.get("version").asInt(), "values", Map.of("weather", "DRY"))).is(422);
        assertThat(owner.get("/api/reports/projects.site_days").ok().body().get("result").get("rows")).hasSize(1);
    }
}
