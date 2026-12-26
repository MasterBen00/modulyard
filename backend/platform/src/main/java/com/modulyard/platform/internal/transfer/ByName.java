package com.modulyard.platform.internal.transfer;

import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.records.RecordFields;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Records;
import org.jooq.DSLContext;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Finds the record that people mean when they write its name. */
@Component
public class ByName {

    private final DSLContext db;
    private final Records records;
    private final RecordFields fields;

    ByName(DSLContext db, Records records, RecordFields fields) {
        this.db = db;
        this.records = records;
        this.fields = fields;
    }

    /** People write names in files, not ids. */
    public Object link(Field field, String text, String path) {
        List<UUID> found;
        if (field.linkTo().equals(Field.MEMBER)) {
            found = db.fetch("""
                    SELECT u.id FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id
                     WHERE m.company_id = platform.current_company() AND (lower(u.name) = lower(?) OR u.email = lower(?)) LIMIT 2""", text, text).getValues(0, UUID.class);
        } else if (field.linkTo().equals(Field.ROLE)) {
            found = db.fetch("SELECT id FROM platform.role WHERE lower(name) = lower(?)", text).getValues(0, UUID.class);
        } else {
            var target = fields.type(field.linkTo());
            found = records.find(target.key(), Records.Query.all().where(target.nameField(), "is", text)).rows().stream().map(r -> r.id()).toList();
            // Many people know their items by code.
            if (found.isEmpty() && target.fields().stream().anyMatch(f -> f.name().equals("code"))) {
                found = records.find(target.key(), Records.Query.all().where("code", "is", text)).rows().stream().map(r -> r.id()).toList();
            }
        }
        if (found.size() != 1) throw Problem.invalidField(path, found.isEmpty() ? "\"" + text + "\" was not found." : "More than one is called \"" + text + "\".");
        return found.getFirst();
    }
}
