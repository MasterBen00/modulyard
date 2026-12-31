package com.modulyard.marketing.internal;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What a person may do with the parts of a record that are not ordinary fields, with the same limits as in lists. */
@Component
class Access {

    private final DSLContext db;
    private final ObjectProvider<Records> records;

    Access(DSLContext db, ObjectProvider<Records> records) {
        this.db = db;
        this.records = records;
    }

    Rec see(String type, UUID id) { return records.getObject().get(type, id); }

    /** Locks the record too. The table of each type here has the same name as its key. */
    Rec edit(String type, UUID id) {
        var scope = Actor.current().require(type + ".edit");
        var record = records.getObject().lock(type, id);
        if (record.archived()) throw Problem.conflict("Restore this record before you change it.");
        if (scope == Scope.ALL) return record;
        var me = Actor.current().userId();
        var column = scope == Scope.TEAM ? "department_id" : "branch_id";
        var mine = me != null && me.equals(record.get("ownerId"));
        if (!mine && (scope == Scope.OWN || db.fetchOne("SELECT 1 FROM platform.membership o JOIN platform.membership me ON me.company_id = o.company_id AND me." + column + " = o." + column
                + " WHERE o.company_id = platform.current_company() AND o.user_id = ?::uuid AND me.user_id = ?::uuid LIMIT 1", record.get("ownerId"), me) == null)) throw Problem.notAllowed("You can change only your own records here.");
        return record;
    }

    /** An audience is made of all contacts, so it would show names that somebody with fewer rights may not see. */
    static void allContacts() {
        if (Actor.current().require(Contacts.CONTACT + ".view") != Scope.ALL) throw Problem.notAllowed("This needs access to every contact.");
    }
}
