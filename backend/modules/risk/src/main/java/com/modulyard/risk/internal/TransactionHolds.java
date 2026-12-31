package com.modulyard.risk.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.TransactionControl;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

@Component
class TransactionHolds implements TransactionControl {
    static final String HOLD = "risk.transaction_hold";
    static final String RELEASE = "risk.transaction_hold.release";
    private static final String ORDER = "sales.order";

    private final DSLContext db;
    private final Company.Current companies;
    private final ObjectProvider<Records> records;
    private final History history;

    TransactionHolds(DSLContext db, Company.Current companies, ObjectProvider<Records> records, History history) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.history = history;
    }

    @Bean
    RecordType riskTransactionHold() {
        return new RecordType(HOLD, "Transaction hold", "Transaction holds", "risk.transaction_hold", "name",
                Field.text("name", "Name").asRequired().searchable(),
                Field.choice("recordType", "Record kind", ORDER, "Sales order").startingWith(ORDER).asRequired(),
                Field.text("orderNumber", "Order").asReadOnly().searchable(),
                Field.text("recordId", "Number of the order").asRequired().hiddenInList(),
                Field.of("reason", "Reason", Field.Kind.LONG_TEXT).asRequired(),
                Field.link("releasedById", "Released by", Field.MEMBER).asReadOnly().hiddenInList(),
                Field.of("releasedAt", "Released at", Field.Kind.MOMENT).asReadOnly())
                .beforeSave(this::validate)
                .lockedWhen(r -> Optional.of("The held transaction and its reason are recorded. Release it to lift the hold."))
                .beforeArchive(r -> {
                    if (r.get("releasedAt") == null) throw Problem.conflict("Release the hold before archiving it.");
                })
                .action(new RecordType.Action("release", "Release hold", RELEASE, true, r -> r.get("releasedAt") == null, r -> {
                    records.getObject().set(HOLD, r.id(), Map.of("releasedById", Actor.current().userId(),
                            "releasedAt", OffsetDateTime.now(ZoneOffset.UTC)), "released");
                }));
    }

    private void validate(Draft draft) {
        if (draft.text("recordId") == null) return;
        if (!ORDER.equals(draft.text("recordType")) || !Actor.current().can(ORDER + ".view")) {
            draft.problem("recordType", "Choose a sales order you can open.");
            return;
        }
        var id = order(draft.text("recordId").strip());
        if (id == null) {
            draft.problem("recordId", "There is no order with this number. For an order without a number, open it and press \"Add transaction hold\".");
            return;
        }
        var order = records.getObject().lock(ORDER, id);
        if (order.archived() || !java.util.List.of("DRAFT", "HELD", "WAITING").contains(order.text("state")))
            draft.problem("recordId", "Choose an order before its confirmation.");
        draft.set("recordId", id.toString());
        draft.set("orderNumber", order.text("number"));
    }

    /** The button on the order gives its id, and people write the number. */
    private UUID order(String said) {
        try {
            return UUID.fromString(said);
        } catch (IllegalArgumentException e) {
            var found = records.getObject().find(ORDER, Records.Query.all().where("number", "is", said.toUpperCase(java.util.Locale.ROOT))).rows();
            return found.size() == 1 ? found.getFirst().id() : null;
        }
    }

    @Override
    public void check(String type, UUID record, String action, boolean applying) {
        if (!ORDER.equals(type) || !"confirm".equals(action)
                || db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'risk' = ANY(modules_off) LIMIT 1") == null) return;
        var holds = db.fetch("""
                SELECT h.id, x.id FROM risk.transaction_hold h
                  LEFT JOIN LATERAL (SELECT e.id FROM risk.exception e WHERE e.transaction_hold_id = h.id AND e.state = 'ALLOWED'
                      AND e.archived_at IS NULL AND e.until_on >= ?::date AND e.decided_by_id IS NOT NULL
                      AND e.decided_by_id IS DISTINCT FROM e.asked_by_id
                      ORDER BY e.decided_on DESC, e.id DESC LIMIT 1) x ON true
                 WHERE h.record_type = ? AND h.record_id = ? AND h.released_at IS NULL AND h.archived_at IS NULL
                 ORDER BY h.id
                """, companies.get().today(), type, record.toString());
        if (holds.stream().anyMatch(h -> h.get(1) == null))
            throw Problem.conflict("This order has a transaction hold. A compliance reviewer must release it or approve a current exception.");
        if (applying) for (var h : holds) {
            history.add(type, record, "confirmed with exception " + h.get(1, UUID.class));
            history.add("risk.exception", h.get(1, UUID.class), "used to confirm order " + record);
        }
    }
}
