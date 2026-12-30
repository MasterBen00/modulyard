package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.PROJECT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordScope;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ChangeOrders {
    static final String TYPE = "projects.change_order";
    static final String APPROVE = TYPE + ".approve";

    @Bean
    RecordType projectChangeOrder(DSLContext db, ObjectProvider<Records> provider, ObjectProvider<ProjectBilling> billing) {
        return new RecordType(TYPE, "Change order", "Change orders", "projects.change_order", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.link("projectId", "Project", PROJECT).asRequired(),
                Field.of("scope", "Scope change", Kind.LONG_TEXT).asRequired(),
                Field.choice("state", "State", "DRAFT", "Draft", "PROPOSED", "Awaiting approval", "APPROVED", "Approved", "REJECTED", "Rejected").asReadOnly(),
                Field.of("priceDelta", "Change to fixed price", Kind.MONEY).sensitive(ProjectsTypes.MONEY),
                Field.of("budgetDelta", "Change to cost budget", Kind.MONEY).sensitive(ProjectsTypes.MONEY),
                Field.of("hoursDelta", "Change to planned hours", Kind.DECIMAL),
                Field.text("evidence", "Client approval reference").hiddenInList(),
                Field.of("baseVersion", "Project version when proposed", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(),
                Field.of("decidedAt", "Decided at", Kind.MOMENT).asReadOnly().hiddenInList())
                .printed(r -> "Change order", r -> null, "priceDelta", "budgetDelta", "baseVersion")
                .beforeSave(d -> {
                    if (d.link("projectId") != null) {
                        var project = provider.getObject().get(PROJECT, d.link("projectId"));
                        if (!project.is("billing", "FIXED") || project.archived())
                            d.problem("projectId", "Choose an active record for a fixed-price project.");
                    }
                })
                .lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This change order was submitted for approval."))
                .beforeArchive(r -> {
                    if (r.is("state", "PROPOSED") || r.is("state", "APPROVED")) throw Problem.conflict("Keep submitted and approved changes with the project.");
                })
                .action(new Action("submit", "Submit change", TYPE + ".edit", true, r -> r.is("state", "DRAFT"), r -> {
                    scoped(db, TYPE, r.id());
                    scoped(db, PROJECT, r.link("projectId"));
                    Actor.current().require(ProjectsTypes.MONEY);
                    var records = provider.getObject();
                    var project = project(records, r);
                    next(r, project, billing.getObject());
                    if (r.text("evidence") == null || r.text("evidence").isBlank())
                        throw Problem.invalidField("evidence", "Record the client’s approval reference before submitting.");
                    records.set(TYPE, r.id(), Map.of("state", "PROPOSED", "baseVersion", project.version()), "submitted for approval");
                }))
                .action(new Action("approve", "Approve change", APPROVE, true, r -> r.is("state", "PROPOSED"), r -> {
                    Actor.current().require(ProjectsTypes.MONEY);
                    var records = provider.getObject();
                    var project = project(records, r);
                    if (project.version() != ((Number) r.get("baseVersion")).intValue())
                        throw Problem.conflict("The project changed after this proposal. Reopen and submit it again.");
                    records.set(PROJECT, project.id(), next(r, project, billing.getObject()), "approved scope change: " + r.text("name"));
                    records.set(TYPE, r.id(), Map.of("state", "APPROVED", "decidedAt", OffsetDateTime.now()), "approved and applied");
                }))
                .action(new Action("reject", "Reject change", APPROVE, true, r -> r.is("state", "PROPOSED"), r -> {
                    provider.getObject().get(PROJECT, r.link("projectId"));
                    provider.getObject().set(TYPE, r.id(), Map.of("state", "REJECTED", "decidedAt", OffsetDateTime.now()), "rejected");
                }))
                .action(new Action("reopen", "Reopen draft", TYPE + ".edit", true, r -> r.is("state", "PROPOSED") || r.is("state", "REJECTED"), r -> {
                    scoped(db, TYPE, r.id());
                    scoped(db, PROJECT, r.link("projectId"));
                    var values = new HashMap<String, Object>();
                    values.put("state", "DRAFT");
                    values.put("baseVersion", null);
                    values.put("decidedAt", null);
                    provider.getObject().set(TYPE, r.id(), values, "reopened");
                }));
    }

    private static void scoped(DSLContext db, String type, UUID id) {
        var actor = Actor.current();
        var scope = RecordScope.forOwner("t", actor.require(type + ".edit"), actor.userId());
        var args = new ArrayList<Object>();
        args.add(id);
        args.addAll(scope.parameters());
        if (db.fetchOne("SELECT 1 FROM " + type + " t WHERE t.id = ?::uuid AND t.archived_at IS NULL" + scope.sql() + " LIMIT 1", args.toArray()) == null)
            throw Problem.notAllowed("You do not have permission to change this record.");
    }

    private static Rec project(Records records, Rec order) {
        var project = records.lock(PROJECT, order.link("projectId"));
        if (project.archived() || !project.is("billing", "FIXED") || project.is("state", "DONE") || project.is("state", "CANCELLED"))
            throw Problem.conflict("The project must be open and fixed-price.");
        return project;
    }

    private static Map<String, Object> next(Rec order, Rec project, ProjectBilling billing) {
        var values = new HashMap<String, Object>();
        for (var pair : Map.of("priceDelta", "price", "budgetDelta", "budget", "hoursDelta", "budgetHours").entrySet()) {
            var delta = order.number(pair.getKey());
            if (delta == null || delta.signum() == 0) continue;
            var current = project.number(pair.getValue());
            var updated = (current == null ? BigDecimal.ZERO : current).add(delta);
            if (updated.signum() < 0) throw Problem.invalidField(pair.getKey(), "The resulting amount cannot be below zero.");
            values.put(pair.getValue(), updated);
        }
        if (values.isEmpty()) throw Problem.invalid("Enter at least one change to price, cost or hours.");
        if (values.get("price") instanceof BigDecimal price && price.compareTo(billing.fixedBilled(project.id())) < 0)
            throw Problem.invalidField("priceDelta", "The price would be below the amount already billed or drafted.");
        return values;
    }
}
