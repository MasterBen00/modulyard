package com.modulyard.platform;

import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Records who did what. It is saved together with the change, or not at all. */
@Component
public class History {

    public record Change(Object from, Object to) {}

    private final DSLContext db;
    private final JsonMapper json;

    History(DSLContext db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String recordType, UUID recordId, String action, Map<String, Change> changes) {
        var actor = Actor.current();
        db.execute("""
                INSERT INTO platform.record_history (company_id, record_type, record_id, action, changes, user_id)
                VALUES (?::uuid, ?, ?::uuid, ?, ?::jsonb, ?::uuid)
                """, actor.requireCompany(), recordType, recordId, action, json.writeValueAsString(changes), actor.userId());
    }

    /** Removes everything written about these records: changes, comments, tasks, messages and versions. Only for a person whose details have to go. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forget(java.util.Collection<UUID> records) {
        if (!records.isEmpty()) db.execute("SELECT platform.forget(?::uuid[])", (Object) records.toArray(UUID[]::new));
    }

    public void add(String recordType, UUID recordId, String action) {
        add(recordType, recordId, action, Map.of());
    }
}
