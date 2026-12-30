package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Records;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class Access {
    private final DSLContext db;
    private final ObjectProvider<Records> records;

    Access(DSLContext db, ObjectProvider<Records> records) { this.db = db; this.records = records; }

    Record matter(UUID id, String permission, boolean lock) {
        Actor.current().require(permission);
        if (id == null) throw Problem.notFound();
        // The generic read applies the caller's view scope too.
        if (lock) db.fetchOne("SELECT id FROM law.matter WHERE id = ?::uuid AND archived_at IS NULL FOR UPDATE", id);
        records.getObject().get(MATTER, id);
        return db.fetchOptional("SELECT * FROM law.matter WHERE id = ?::uuid AND archived_at IS NULL", id).orElseThrow(Problem::notFound);
    }

    void all(String permission) {
        Actor.current().require(permission);
        if (Actor.current().require(LawTypes.VIEW) != Scope.ALL) throw Problem.notAllowed("This page needs permission to see all matters you are assigned.");
    }

    static UUID person() {
        var id = Actor.current().userId();
        if (id == null) throw Problem.notAllowed("Sign in as a person to do this.");
        return id;
    }

    UUID member(UUID person, String field) {
        if (person == null || db.fetchOne("SELECT 1 FROM platform.membership WHERE user_id = ?::uuid AND active AND company_id = platform.current_company() LIMIT 1", person) == null)
            throw Problem.invalidField(field, "Choose a current member of this office.");
        return person;
    }

    List<Map<String, Object>> members() {
        return db.fetch("SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() AND m.active ORDER BY u.name, u.id").map(Rows::plain);
    }

    static void active(Record matter) {
        if (!List.of("OPEN", "WAITING").contains(matter.get("state", String.class))) throw Problem.conflict("Open the matter first.");
    }

    static String text(String field, String value, int most, boolean required) {
        var clean = value == null ? "" : value.strip();
        if (required && clean.isEmpty()) throw Problem.invalidField(field, "Fill in this field.");
        if (clean.length() > most || clean.indexOf(0) >= 0) throw Problem.invalidField(field, "Use at most " + most + " characters of text.");
        return clean.isEmpty() ? null : clean;
    }

    static Map<String, Object> values(Object... entries) {
        var values = new LinkedHashMap<String, Object>();
        for (int i = 0; i < entries.length; i += 2) values.put((String) entries[i], entries[i + 1]);
        return values;
    }

    static List<UUID> team(Record matter) { return Arrays.asList(matter.get("team", UUID[].class)); }
}
