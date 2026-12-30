package com.modulyard;

import static com.modulyard.Fill.add;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class ProjectsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var p = new ProjectsDesk(owner);
        owner.put("/api/projects/settings", Map.of("rate", 100, "costRate", 40, "weekHours", 40, "approveOwn", false)).ok();
        var role = add(owner, "projects.role", Map.of("name", "Lead"));
        add(owner, "projects.rate", Map.of("roleId", role, "rate", 90));
        add(owner, "projects.template", Map.of("name", "Move house", "lines", List.of(Map.of("name", "Pack"))));
        var project = p.project("Office move", Map.of("members", List.of(Map.of("userId", p.me, "roleId", role))));
        var fixedProject = p.project("Archive move", Map.of("billing", "FIXED", "price", 1000));
        add(owner, "projects.change_order", Map.of("projectId", fixedProject, "name", "Extra packing", "scope", "Pack the archive", "priceDelta", 200, "evidence", "Client request"));
        var first = p.task(project, "Pack", Map.of("people", List.of(Map.of("userId", p.me)), "checklist", List.of(Map.of("text", "Boxes"))));
        p.task(project, "Drive", Map.of("waits", List.of(Map.of("taskId", first))));
        p.approved(owner, project, first, 1, 2);
        p.bill(project).ok();
        add(owner, "projects.hour_pack", Map.of("projectId", p.project("Support", Map.of("billing", "PREPAID")), "hours", 10, "price", 500));
        var work = add(owner, "projects.work_item", Map.of("projectId", project, "code", "1.1", "name", "Dig", "unit", "m³", "quantity", 10));
        add(owner, "projects.measurement", Map.of("projectId", project, "lines", List.of(Map.of("workItemId", work, "pieces", 2))));
        add(owner, "projects.site_day", Map.of("projectId", project, "crews", List.of(Map.of("name", "Masons", "people", 3, "hours", 8))));
        add(owner, "projects.subcontract", Map.of("name", "Roof", "projectId", project, "contactId", add(owner, "contacts.contact", Map.of("name", "Roofer", "kind", "ORGANISATION", "supplier", true)), "lines", List.of(Map.of("name", "Tiles", "quantity", 5, "price", 10))));
        add(owner, "projects.log", Map.of("name", "Rain", "projectId", project));
        add(owner, "projects.sprint", Map.of("name", "Sprint 1", "projectId", project));
        add(owner, "projects.workflow", Map.of("name", "Flow", "steps", List.of(Map.of("name", "New", "state", "TODO"), Map.of("name", "Busy", "state", "DOING"), Map.of("name", "Look", "state", "CHECKING"), Map.of("name", "Out", "state", "DONE"))));
        var form = add(owner, "projects.request_form", Map.of("name", "Ask", "projectId", project, "priority", "NORMAL", "questions", List.of(Map.of("name", "Why", "kind", "TEXT"))));
        owner.post("/api/projects/ask/" + form, Map.of("title", "A new chair")).ok();
        add(owner, "projects.booking", Map.of("userId", p.me, "projectId", project, "startsOn", "2026-01-05", "endsOn", "2026-02-05", "hours", 10));
        var file = owner.upload("/api/files/of/projects.task/" + first, "plan.txt", new byte[] {65}).ok().body().get("id").asString();
        owner.put("/api/projects/tasks/" + first + "/client-files", Map.of("ids", List.of(file))).ok();
        owner.post("/api/projects/timer", Map.of("projectId", project)).ok();
    }
}
