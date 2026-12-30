package com.modulyard.contacts;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** People who fill in a form on a public page. What someone types there never changes a contact we already have. Checks no permission. */
@Component
public class Visitors {

    private final DSLContext db;
    private final Records records;

    Visitors(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    /** Text without spaces around it, cut to the length that is allowed, never null. */
    public static String text(String given, int most) {
        var text = given == null ? "" : given.strip();
        return text.length() > most ? text.substring(0, most) : text;
    }
    /** Stops unless both are filled in properly. */
    public static void check(String name, String email) {
        var wrong = new HashMap<String, String>();
        if (text(name, 200).length() < 2) wrong.put("name", "Enter your name.");
        if (!text(email, 200).matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) wrong.put("email", "Enter a complete email address.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
    }

    /** @param did for the history of a contact that was not a customer yet, such as "booked a table online" */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID customer(String name, String email, String phone, String did) {
        var address = text(email, 200);
        var known = db.fetchOne("SELECT id, blocked, customer FROM contacts.contact WHERE lower(email) = lower(?) AND archived_at IS NULL ORDER BY created_at, id LIMIT 1", address);
        if (known == null) {
            var values = new HashMap<String, Object>(Map.of("name", text(name, 200), "kind", "PERSON", "customer", true, "email", address));
            if (!text(phone, 40).isEmpty()) values.put("phone", text(phone, 40));
            return records.make(Contacts.CONTACT, values);
        }
        if (known.get(1, Boolean.class)) throw Problem.conflict("Please contact us about this.");
        if (!known.get(2, Boolean.class)) records.set(Contacts.CONTACT, known.get(0, UUID.class), Map.of("customer", true), did);
        return known.get(0, UUID.class);
    }
}
