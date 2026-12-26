package com.modulyard.helpdesk.internal;

import com.modulyard.platform.Actor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Chooses who gets a ticket. */
@Component
class Assigning {

    private record Person(UUID id, List<String> skills, long open) {}

    private final DSLContext db;

    Assigning(DSLContext db) {
        this.db = db;
    }

    /** @return the person whose turn it is, or null when the queue is assigned by hand or nobody is there */
    UUID choose(UUID queue, String kind, String[] tags) {
        if (queue == null) return null;
        // One at a time in a company, so two tickets at the same moment do not both see the same person as next.
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('helpdesk assign ' || ?, 0))", Actor.current().requireCompany().toString());
        var row = db.fetchSingle("SELECT assign_by, team_id, last_member_id FROM helpdesk.queue WHERE id = ?::uuid", queue);
        var way = row.get(0, String.class);
        if (way.equals("HAND")) return null;
        var people = new ArrayList<>(db.resultQuery("""
                SELECT p.member_id, coalesce(p.skills, '{}'), (SELECT count(*) FROM helpdesk.ticket t WHERE t.assignee_id = p.member_id AND t.state IN ('NEW', 'OPEN', 'WAITING') AND t.archived_at IS NULL)
                  FROM helpdesk.team_member p JOIN platform.membership m ON m.company_id = p.company_id AND m.user_id = p.member_id AND m.active
                 WHERE p.parent_id = ?::uuid AND NOT p.away ORDER BY p.position""", row.get(1, UUID.class))
                .fetch(r -> new Person(r.get(0, UUID.class), lower(Arrays.asList(r.get(1, String[].class))), r.get(2, Long.class))));
        if (people.isEmpty()) return null;
        // Start behind the person who had the last one. This also settles who goes first when two are equal.
        for (int i = 0; i < people.size(); i++) if (people.get(i).id().equals(row.get(2, UUID.class))) {
            Collections.rotate(people, -(i + 1));
            break;
        }
        var wanted = new ArrayList<>(tags == null ? List.<String>of() : lower(Arrays.asList(tags)));
        if (kind != null) wanted.add(kind.toLowerCase(Locale.ROOT));
        // Without a matching skill, the person with the fewest open tickets gets it.
        var leastBusy = Comparator.comparingLong(Person::open);
        var next = switch (way) {
            case "TURN" -> people.getFirst();
            case "SKILL" -> people.stream().min(Comparator.<Person>comparingLong(p -> -p.skills().stream().filter(wanted::contains).count()).thenComparing(leastBusy)).orElseThrow();
            default -> people.stream().min(leastBusy).orElseThrow();
        };
        db.execute("UPDATE helpdesk.queue SET last_member_id = ?::uuid WHERE id = ?::uuid", next.id(), queue);
        return next.id();
    }

    private static List<String> lower(Collection<String> words) { return words.stream().map(w -> w.toLowerCase(Locale.ROOT)).toList(); }
}
