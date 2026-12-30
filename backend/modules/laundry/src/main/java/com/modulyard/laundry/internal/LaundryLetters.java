package com.modulyard.laundry.internal;

import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.connections.Texting;
import com.modulyard.platform.records.Rec;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class LaundryLetters {

    private final DSLContext db;
    private final LaundrySettings settings;
    private final Jobs jobs;
    private final Texting texting;

    LaundryLetters(DSLContext db, LaundrySettings settings, Jobs jobs, Texting texting) {
        this.db = db;
        this.settings = settings;
        this.jobs = jobs;
        this.texting = texting;
    }

    void order(Rec order, String subject, String text, String link, String key) {
        var c = db.fetchOne("""
                SELECT c.email,c.phone FROM laundry.ticket t JOIN contacts.contact c ON c.id = t.contact_id
                WHERE t.id = ?::uuid AND NOT t.walk_in AND c.archived_at IS NULL AND NOT c.blocked
                """, order.id());
        if (c == null) return;
        var email = c.get(0, String.class);
        if (email != null && !email.isBlank()) jobs.add(Email.KIND, new Email(email, subject, text + "\n\n" + link));
        if (settings.get().texts()) texting.send(c.get(1, String.class), subject + ". " + link, "laundry:" + order.id() + ":" + key);
    }
}
