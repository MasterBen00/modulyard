package com.modulyard.sales.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.modulyard.sales.Sales.ORDER;

/**
 * An order can start the project that does its work, when Projects is there too. The order keeps making the invoices, and they carry the label of the project,
 * so the project shows what it earned. It goes through the general records, so this module does not need Projects.
 */
@RestController
@RequestMapping("/api/sales/orders/{id}/project")
class OrderProjects {

    private static final String PROJECT = "projects.project", TEMPLATE = "projects.template";

    record Shown(UUID id, String name, String number, String state) {}
    /** @param here whether this company uses Projects and the person may see them; @param taken whether this order has a project already */
    record View(boolean here, boolean mayMake, boolean mayUseTemplates, boolean taken, Shown project) {}
    /** @param name of the project, or null for the customer and the number of the order */
    record Start(String name, UUID templateId) {}
    record Made(UUID id) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<RecordType> types;

    OrderProjects(DSLContext db, ObjectProvider<Records> records, ObjectProvider<RecordType> types) {
        this.db = db;
        this.records = records;
        this.types = types;
    }

    private boolean here() {
        return types.stream().anyMatch(t -> t.key().equals(PROJECT)) && db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'projects' = ANY(modules_off) LIMIT 1") != null;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public View view(@PathVariable UUID id) {
        var order = records.getObject().get(ORDER, id);
        var me = Actor.current();
        if (!here() || !me.can(PROJECT + ".view")) return new View(false, false, false, false, null);
        var row = db.fetchOne("SELECT project_id FROM sales.order_project WHERE order_id = ?::uuid", id);
        // A project that this person may not see is not named here either.
        var project = row == null ? null : records.getObject().find(PROJECT, Records.Query.all().where("id", "is", row.get(0, UUID.class))).rows().stream().findFirst()
                .map(p -> new Shown(p.id(), p.text("name"), p.text("number"), p.text("state"))).orElse(null);
        return new View(true, row == null && order.is("state", "CONFIRMED") && me.can(PROJECT + ".create"), me.can(TEMPLATE + ".view"), row != null, project);
    }

    @PostMapping
    @Transactional
    public Made start(@PathVariable UUID id, @RequestBody Start asked) {
        if (!here()) throw Problem.notFound();
        Actor.current().require(PROJECT + ".create");
        var all = records.getObject();
        var order = all.lock(ORDER, id);
        if (!order.is("state", "CONFIRMED")) throw Problem.conflict("Confirm the order first. A project starts from a confirmed order.");
        if (db.fetchOne("SELECT 1 FROM sales.order_project WHERE order_id = ?::uuid LIMIT 1", id) != null) throw Problem.conflict("This order has a project already.");
        var name = asked.name() == null || asked.name().isBlank() ? order.labels().get("contactId") + ", " + order.text("number") : asked.name().strip();
        // The order makes the invoices. The project makes none, so nothing is billed twice.
        var values = new HashMap<String, Object>(Map.of("name", name, "contactId", order.link("contactId"), "billing", "NONE"));
        if (order.get("promisedOn") != null && !order.date("promisedOn").isBefore(order.date("date"))) {
            values.put("startsOn", order.date("date"));
            values.put("endsOn", order.date("promisedOn"));
        }
        if (asked.templateId() != null) values.put("templateId", asked.templateId());
        var project = all.make(PROJECT, values);
        var label = Actor.withModuleRights(() -> all.get(PROJECT, project)).link("costCentreId");
        db.execute("INSERT INTO sales.order_project (company_id, order_id, project_id, cost_centre_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), id, project, label);
        all.set(ORDER, id, Map.of(), "project started");
        return new Made(project);
    }
}
