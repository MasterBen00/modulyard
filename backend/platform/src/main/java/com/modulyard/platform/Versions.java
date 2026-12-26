package com.modulyard.platform;

import com.modulyard.platform.records.Records;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Keeps how a document looked when it was agreed on or sent, so later versions can be compared with it. */
@Component
public class Versions {

    private final DSLContext db;
    private final Records records;
    private final JsonMapper json;

    Versions(DSLContext db, Records records, JsonMapper json) {
        this.db = db;
        this.records = records;
        this.json = json;
    }

    /** @return the number of this version, starting at 1 */
    @Transactional(propagation = Propagation.MANDATORY)
    public int keep(String type, UUID id) {
        var record = Actor.withModuleRights(() -> records.get(type, id));
        return db.fetchSingle("""
                INSERT INTO platform.record_version (company_id, record_type, record_id, number, content, user_id)
                SELECT ?::uuid, ?, ?::uuid, coalesce(max(number), 0) + 1, ?::jsonb, ?::uuid FROM platform.record_version WHERE record_type = ? AND record_id = ?::uuid RETURNING number
                """, Actor.current().requireCompany(), type, id, json.writeValueAsString(Map.of("values", record.values(), "labels", record.labels())), Actor.current().userId(), type, id).get(0, Integer.class);
    }
}
