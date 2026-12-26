package com.modulyard.crm.internal;

import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Decides who follows up a new lead. The first rule that fits is used. */
@Component
class Assigning {

    private final DSLContext db;

    Assigning(DSLContext db) {
        this.db = db;
    }

    /** The area a town belongs to, or null. */
    UUID areaOf(String city) {
        if (city == null) return null;
        var found = db.fetchOne("SELECT id FROM crm.area WHERE archived_at IS NULL AND EXISTS (SELECT 1 FROM unnest(places) p WHERE lower(p) = lower(?)) ORDER BY name, id LIMIT 1", city.strip());
        return found == null ? null : found.get(0, UUID.class);
    }

    Optional<UUID> choose(UUID area, UUID interest, UUID source) {
        // Leads that come in together wait for each other here, so they are shared out fairly.
        var rule = db.fetchOne("""
                SELECT r.id, r.how, r.last_person_id FROM crm.assign_rule r
                 WHERE r.archived_at IS NULL AND (r.area_id IS NULL OR r.area_id = ?::uuid) AND (r.interest_id IS NULL OR r.interest_id = ?::uuid) AND (r.source_id IS NULL OR r.source_id = ?::uuid)
                   AND EXISTS (SELECT 1 FROM crm.assign_person p JOIN platform.membership m ON m.company_id = p.company_id AND m.user_id = p.person_id AND m.active WHERE p.parent_id = r.id)
                 ORDER BY r.position, r.id LIMIT 1 FOR UPDATE OF r""", area, interest, source);
        if (rule == null) return Optional.empty();
        var id = rule.get(0, UUID.class);
        var people = db.fetch("SELECT p.person_id FROM crm.assign_person p JOIN platform.membership m ON m.company_id = p.company_id AND m.user_id = p.person_id AND m.active WHERE p.parent_id = ?::uuid ORDER BY p.position", id).getValues(0, UUID.class);
        UUID next;
        if (rule.get(1).equals("TURN")) {
            // Read again: another lead may have moved the turn while this one waited.
            var last = db.fetchSingle("SELECT last_person_id FROM crm.assign_rule WHERE id = ?::uuid", id).get(0, UUID.class);
            next = people.get((people.indexOf(last) + 1) % people.size());
        } else {
            next = db.fetchSingle("""
                    SELECT p.person_id FROM crm.assign_person p JOIN platform.membership m ON m.company_id = p.company_id AND m.user_id = p.person_id AND m.active WHERE p.parent_id = ?::uuid
                     ORDER BY (SELECT count(*) FROM crm.lead l WHERE l.owner_id = p.person_id AND l.state IN ('NEW', 'WORKING') AND l.archived_at IS NULL)
                            + (SELECT count(*) FROM crm.deal d WHERE d.owner_id = p.person_id AND d.state = 'OPEN' AND d.archived_at IS NULL), p.position LIMIT 1""", id).get(0, UUID.class);
        }
        db.execute("UPDATE crm.assign_rule SET last_person_id = ?::uuid WHERE id = ?::uuid", next, id);
        return Optional.of(next);
    }
}
