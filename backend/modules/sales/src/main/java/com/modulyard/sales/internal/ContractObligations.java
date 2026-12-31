package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.CONTRACT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordScope;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

@Component
class ContractObligations {
    static final String OBLIGATION = "sales.contract_obligation";
    private final DSLContext db;
    private final ObjectProvider<Records> records;

    ContractObligations(DSLContext db, ObjectProvider<Records> records) {
        this.db = db;
        this.records = records;
    }

    @Bean
    RecordType salesContractObligation() {
        return new RecordType(OBLIGATION, "Contract obligation", "Contract obligations", OBLIGATION, "name",
                Field.text("name", "Obligation").asRequired().searchable(), Field.link("contractId", "Contract", CONTRACT).asRequired(),
                Field.of("dueOn", "Due on", Field.Kind.DATE).asRequired(), Field.of("note", "What was agreed", Field.Kind.LONG_TEXT).hiddenInList(),
                Field.of("proof", "Completion evidence or document reference", Field.Kind.LONG_TEXT).hiddenInList(),
                Field.link("completedById", "Completed by", Field.MEMBER).asReadOnly().hiddenInList(),
                Field.of("completedAt", "Completed at", Field.Kind.MOMENT).asReadOnly())
                .sortedBy("dueOn").beforeSave(d -> {
                    if (d.link("contractId") == null) return;
                    var contract = records.getObject().get(CONTRACT, d.link("contractId"));
                    if (contract.archived()) d.problem("contractId", "Choose an active record.");
                })
                .lockedWhen(r -> r.get("completedAt") == null ? Optional.empty() : Optional.of("This obligation is complete. Its evidence is fixed."))
                .action(new RecordType.Action("complete", "Record completion", OBLIGATION + ".edit", true, r -> r.get("completedAt") == null, this::complete));
    }

    private void complete(Rec record) {
        records.getObject().get(CONTRACT, record.link("contractId"));
        var actor = Actor.current();
        var scope = RecordScope.forOwner("t", actor.require(OBLIGATION + ".edit"), actor.userId());
        var args = new ArrayList<Object>(List.of(record.id()));
        args.addAll(scope.parameters());
        if (db.fetchOne("SELECT 1 FROM sales.contract_obligation t WHERE t.id = ?::uuid" + scope.sql() + " LIMIT 1", args.toArray()) == null)
            throw Problem.notAllowed("You cannot complete this obligation.");
        if (record.text("proof") == null || record.text("proof").isBlank())
            throw Problem.conflict("Add completion evidence before marking this obligation complete.");
        records.getObject().set(OBLIGATION, record.id(), Map.of("completedById", actor.userId(),
                "completedAt", OffsetDateTime.now(ZoneOffset.UTC)), "completed");
    }
}
