package com.modulyard.helpdesk.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Texts that are used often, with the customer's details filled in. */
@Component
class SavedReplies {

    static final String NAMES = "{name}, {first name}, {organisation}, {number}, {subject}, {me}, {company}";
    private static final Pattern GAP = Pattern.compile("\\{([^{}\\n]{1,40})}");

    record Filled(UUID id, String name, String text) {}

    private final DSLContext db;
    private final Company.Current companies;

    SavedReplies(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    static void check(Draft d) {
        if (d.text("text") == null) return;
        for (var gap = GAP.matcher(d.text("text")); gap.find(); ) if (!NAMES.contains(gap.group())) d.problem("text", gap.group() + " is not known. Use " + NAMES + ".");
    }

    List<Filled> of(Rec ticket) {
        var name = ticket.text("requesterName") == null ? "" : ticket.text("requesterName");
        var organisation = ticket.get("contactId") == null ? null : db.fetchOne("SELECT coalesce(o.name, CASE WHEN c.kind = 'ORGANISATION' THEN c.name END) FROM contacts.contact c LEFT JOIN contacts.contact o ON o.id = c.organisation_id WHERE c.id = ?::uuid", ticket.get("contactId"));
        var me = Actor.current().userId() == null ? null : db.fetchOne("SELECT name FROM platform.app_user WHERE id = ?::uuid", Actor.current().userId());
        var values = Map.of("name", name.isEmpty() ? "customer" : name, "first name", name.isEmpty() ? "customer" : name.split(" ")[0], "organisation", organisation == null || organisation.get(0) == null ? "" : organisation.get(0, String.class),
                "number", ticket.text("number"), "subject", ticket.text("subject"), "me", me == null ? "" : me.get(0, String.class), "company", companies.get().name());
        return db.resultQuery("SELECT id, name, text FROM helpdesk.saved_reply WHERE archived_at IS NULL AND (queue_id IS NULL OR queue_id = ?::uuid) ORDER BY name, id LIMIT 200", ticket.link("queueId"))
                // All gaps in one pass, so a customer called "{me}" stays exactly that.
                .fetch(r -> new Filled(r.get(0, UUID.class), r.get(1, String.class), GAP.matcher(r.get(2, String.class)).replaceAll(g -> Matcher.quoteReplacement(values.getOrDefault(g.group(1), g.group())))));
    }
}
