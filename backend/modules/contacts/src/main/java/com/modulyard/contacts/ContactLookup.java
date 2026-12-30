package com.modulyard.contacts;

import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What other modules may need to know about a contact while they work. Checks no permission. */
@Component
public class ContactLookup {

    public record Info(UUID id, String name, List<String> tags, boolean customer, boolean supplier, boolean blocked, String blockReason,
            String currencyCode, Integer paymentDays, BigDecimal creditLimit) {}
    public record CreditPool(Info account, List<UUID> contacts) {}

    private final DSLContext db;

    ContactLookup(DSLContext db) {
        this.db = db;
    }

    @Transactional(readOnly = true)
    public Info get(UUID id) {
        var found = db.resultQuery("""
                SELECT id, name, coalesce(tags, '{}'), customer, supplier, blocked, block_reason, currency_code, payment_days, credit_limit
                  FROM contacts.contact WHERE id = ?::uuid
                """, id).fetchOne(r -> new Info(r.get(0, UUID.class), r.get(1, String.class), List.of(r.get(2, String[].class)), r.get(3, Boolean.class),
                        r.get(4, Boolean.class), r.get(5, Boolean.class), r.get(6, String.class), r.get(7, String.class), r.get(8, Integer.class), r.get(9, BigDecimal.class)));
        if (found == null) throw Problem.notFound();
        return found;
    }

    /** The nearest account that shares credit. A nested account with its own pool starts a separate group. */
    @Transactional(readOnly = true)
    public CreditPool creditPool(UUID contact) {
        var account = db.fetchOne("""
                WITH RECURSIVE up AS (
                    SELECT id, parent_id, shared_credit, ARRAY[id] AS trail FROM contacts.contact WHERE id = ?::uuid
                    UNION ALL
                    SELECT p.id, p.parent_id, p.shared_credit, u.trail || p.id FROM up u JOIN contacts.contact p ON p.id = u.parent_id
                     WHERE NOT p.id = ANY(u.trail)
                )
                SELECT id FROM up WHERE shared_credit ORDER BY cardinality(trail) LIMIT 1
                """, contact);
        if (account == null) return null;
        var id = account.get(0, UUID.class);
        var members = db.fetch("""
                WITH RECURSIVE pool AS (
                    SELECT id FROM contacts.contact WHERE id = ?::uuid
                    UNION
                    SELECT c.id FROM contacts.contact c JOIN pool p ON p.id = c.parent_id WHERE NOT c.shared_credit
                )
                SELECT id FROM pool ORDER BY id
                """, id).getValues(0, UUID.class);
        return new CreditPool(get(id), List.copyOf(members));
    }
}
