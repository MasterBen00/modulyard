package com.modulyard.marketing.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Makes leads in CRM when that module is there. It goes through the general records, so this module does not need CRM. */
@Component
class CrmLink {

    private static final String LEAD = "crm.lead", SOURCE = "crm.source";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<RecordType> types;

    CrmLink(DSLContext db, ObjectProvider<Records> records, ObjectProvider<RecordType> types) {
        this.db = db;
        this.records = records;
        this.types = types;
    }

    /** Whether an app has these records and this company uses that module. */
    boolean has(String type) {
        return types.stream().anyMatch(t -> t.key().equals(type))
                && db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT ?::text = ANY(modules_off) LIMIT 1", type.substring(0, type.indexOf('.'))) != null;
    }

    boolean here() { return has(LEAD); }

    /** @return the new lead, or the open one with this address */
    UUID lead(String name, String email, String phone, String organisation, String message, String source, UUID owner) {
        return Actor.withModuleRights(() -> {
            var all = records.getObject();
            for (var state : new String[] {"NEW", "WORKING"}) {
                var open = all.find(LEAD, Records.Query.all().where("email", "is", email).where("state", "is", state)).rows();
                if (!open.isEmpty()) return open.getFirst().id();
            }
            var values = new HashMap<String, Object>(Map.of("name", name, "email", email));
            values.put("phone", phone);
            values.put("organisation", organisation);
            values.put("note", message);
            if (source != null) {
                var known = all.find(SOURCE, Records.Query.all().where("name", "is", source)).rows();
                values.put("sourceId", known.isEmpty() ? all.make(SOURCE, Map.of("name", source)) : known.getFirst().id());
            }
            // Without an owner CRM's own rules choose one. The owner of the form gets what is left.
            var lead = all.make(LEAD, values);
            if (all.get(LEAD, lead).get("ownerId") == null && owner != null) all.set(LEAD, lead, Map.of("ownerId", owner), "given to the owner of the form");
            return lead;
        });
    }
}
