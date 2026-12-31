package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Meetings of the owners: who may vote, what they voted, and which questions passed. */
@Component
class Meetings {

    /** @param yes in units, so half a unit counts as 0.5; @param passed null until the meeting is closed */
    record Topic(UUID id, String name, String needs, BigDecimal yes, BigDecimal no, BigDecimal neither, boolean winning, Boolean passed) {}
    record Voter(UUID unitId, String unit, UUID contactId, String name, BigDecimal share, String byName, Map<UUID, String> votes) {}
    /** @param present how much of the whole has voted, in percent */
    record View(String state, OffsetDateTime meetsAt, int units, BigDecimal present, int quorum, boolean enough, String minutes, List<Topic> topics, List<Voter> voters, boolean mayEdit) {}
    record Votes(UUID unitId, UUID contactId, String byName, Map<UUID, String> votes) {}
    record Close(String minutes) {}

    /** Units that belong to somebody. Shared areas have no vote. */
    private static final String OWNED = "FROM property.unit u JOIN property.unit_owner o ON o.parent_id = u.id WHERE u.property_id = ?::uuid AND (?::uuid IS NULL OR u.building_id = ?::uuid) AND u.archived_at IS NULL AND u.kind <> 'SHARED'";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Jobs jobs;
    private final Company.Current companies;

    Meetings(DSLContext db, ObjectProvider<Records> records, Jobs jobs, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.jobs = jobs;
        this.companies = companies;
    }

    void check(Draft d) {
        d.setIfEmpty("quorum", 50);
        if ((Integer) d.get("quorum") < 0 || (Integer) d.get("quorum") > 100) d.problem("quorum", "Use between 0 and 100.");
        if (d.link("buildingId") != null && d.link("propertyId") != null && db.fetchOne("SELECT 1 FROM property.building WHERE id = ?::uuid AND property_id = ?::uuid LIMIT 1", d.link("buildingId"), d.link("propertyId")) == null) d.problem("buildingId", "This building belongs to another property.");
    }

    void call(Rec m) {
        if (!((OffsetDateTime) m.get("meetsAt")).isAfter(OffsetDateTime.now())) throw Problem.conflict("The time of the meeting has passed. Choose a later one first.");
        if (m.lines("topics").isEmpty()) throw Problem.conflict("Write at least one question to vote on.");
        var people = db.fetch("SELECT DISTINCT c.id, c.name, c.email FROM contacts.contact c WHERE c.archived_at IS NULL AND c.id IN (SELECT o.contact_id " + OWNED + ") ORDER BY c.name, c.id", m.link("propertyId"), m.link("buildingId"), m.link("buildingId"));
        if (people.isEmpty()) throw Problem.conflict("No unit has an owner yet. Add owners to the units first.");
        var at = ((OffsetDateTime) m.get("meetsAt")).atZoneSameInstant(companies.get().timeZone());
        var text = new StringBuilder(m.text("name") + "\n" + companies.get().date(at.toLocalDate()) + ", " + at.toLocalTime().withSecond(0).withNano(0) + (m.text("place") == null ? "" : "\n" + m.text("place")));
        if (m.text("agenda") != null) text.append("\n\n").append(m.text("agenda"));
        text.append("\n\nWe will vote on:");
        for (var t : m.lines("topics")) text.append("\n- ").append(t.get("name"));
        int reached = 0;
        for (var p : people) {
            if (p.get(2) == null) continue;
            reached++;
            jobs.add(Email.KIND, new Email(p.get(2, String.class), ("Meeting: " + m.text("name")).replaceAll("\\s+", " "), "Hello " + p.get(1) + ",\n\nyou are invited to a meeting of the owners.\n\n" + text + "\n\nIf you have access to our customer portal, you can vote there before the meeting. If you cannot come, somebody can also vote for you. Please tell us who.\n\n" + companies.get().name()));
        }
        records.getObject().set(MEETING, m.id(), Map.of("state", "CALLED", "reached", reached), "invited " + reached + " of " + people.size() + " owners");
    }

    void cancel(Rec m) { records.getObject().set(MEETING, m.id(), Map.of("state", "CANCELLED"), "cancelled"); }

    View view(UUID id) {
        var m = records.getObject().get(MEETING, id);
        boolean closed = m.is("state", "CLOSED");
        var voters = new HashMap<String, Voter>();
        var order = new ArrayList<Voter>();
        // A closed meeting shows only who voted then. Units may have new owners by now.
        if (!closed) for (var r : db.fetch("SELECT u.id, u.name, c.id, c.name, sum(o.share) " + OWNED.replace("WHERE", "JOIN contacts.contact c ON c.id = o.contact_id WHERE") + " GROUP BY u.id, u.name, c.id, c.name ORDER BY u.name, c.name, c.id", m.link("propertyId"), m.link("buildingId"), m.link("buildingId"))) {
            var v = new Voter(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, BigDecimal.class).min(BigDecimal.valueOf(100)), null, new HashMap<>());
            voters.put(v.unitId() + " " + v.contactId(), v);
            order.add(v);
        }
        int units = closed ? (Integer) m.get("units") : (int) order.stream().map(Voter::unitId).distinct().count();
        var sums = new HashMap<String, BigDecimal>();
        var came = new HashMap<String, BigDecimal>();
        for (var r : db.fetch("""
                SELECT v.unit_id, u.name, v.contact_id, c.name, v.share, v.by_name, v.topic_id, v.choice FROM property.meeting_vote v JOIN property.meeting_topic t ON t.id = v.topic_id JOIN property.unit u ON u.id = v.unit_id JOIN contacts.contact c ON c.id = v.contact_id
                 WHERE t.parent_id = ?::uuid ORDER BY u.name, c.name, c.id""", id)) {
            var key = r.get(0) + " " + r.get(2);
            var known = voters.get(key);
            // Somebody who sold the unit since then does not count any more, as long as the meeting is open.
            if (known == null && !closed) continue;
            var share = r.get(4, BigDecimal.class);
            if (known == null || known.votes().isEmpty()) {
                var v = new Voter(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), share, r.get(5, String.class), new HashMap<>());
                if (known == null) order.add(v); else order.set(order.indexOf(known), v);
                voters.put(key, known = v);
            }
            known.votes().put(r.get(6, UUID.class), r.get(7, String.class));
            sums.merge(r.get(6) + r.get(7, String.class), share.movePointLeft(2), BigDecimal::add);
            came.put(key, share);
        }
        var present = units == 0 ? BigDecimal.ZERO : came.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(units), 1, RoundingMode.HALF_UP);
        int quorum = (Integer) m.get("quorum");
        boolean enough = present.signum() > 0 && present.compareTo(BigDecimal.valueOf(quorum)) >= 0;
        var topics = m.lines("topics").stream().map(t -> {
            var topic = t.get("id").toString();
            BigDecimal yes = sums.getOrDefault(topic + "YES", BigDecimal.ZERO), no = sums.getOrDefault(topic + "NO", BigDecimal.ZERO), neither = sums.getOrDefault(topic + "NEITHER", BigDecimal.ZERO);
            boolean winning = enough && yes.signum() > 0 && switch ((String) t.get("needs")) {
                case "ALL" -> yes.compareTo(BigDecimal.valueOf(units)) >= 0;
                case "TWO_THIRDS" -> yes.multiply(BigDecimal.valueOf(3)).compareTo(yes.add(no).multiply(BigDecimal.TWO)) >= 0;
                default -> yes.compareTo(no) > 0;
            };
            return new Topic((UUID) t.get("id"), (String) t.get("name"), (String) t.get("needs"), yes, no, neither, winning, closed ? winning : null);
        }).toList();
        return new View(m.text("state"), (OffsetDateTime) m.get("meetsAt"), units, present, quorum, enough, m.text("minutes"), topics, order, Actor.current().can(MEETING + ".edit"));
    }

    /** The votes of one owner of one unit. A question that is left out has no vote. */
    void vote(UUID id, Votes wish) {
        records.getObject().need(MEETING, id, ".edit");
        var m = records.getObject().lock(MEETING, id);
        if (!m.is("state", "CALLED")) throw Problem.conflict("Votes are written down after the owners are invited, and before the meeting is closed.");
        if (wish.byName() != null && wish.byName().length() > 200) throw Problem.invalidField("byName", "Use at most 200 characters.");
        write(id, wish, Actor.current().userId());
    }

    /** An owner votes in the portal, for all units at once that are theirs. */
    void voteAlone(UUID id, UUID contact, Map<UUID, String> votes, String who) {
        var m = records.getObject().lock(MEETING, id);
        if (!m.is("state", "CALLED")) throw Problem.conflict("This meeting takes no votes any more.");
        for (var unit : view(id).voters().stream().filter(v -> v.contactId().equals(contact)).map(Voter::unitId).toList()) write(id, new Votes(unit, contact, null, votes), null);
        records.getObject().set(MEETING, id, Map.of(), who + " voted in the portal");
    }

    private void write(UUID id, Votes wish, UUID user) {
        var view = view(id);
        var voter = view.voters().stream().filter(v -> v.unitId().equals(wish.unitId()) && v.contactId().equals(wish.contactId())).findFirst().orElseThrow(Problem::notFound);
        var votes = wish.votes() == null ? Map.<UUID, String>of() : wish.votes();
        for (var e : votes.entrySet()) if (view.topics().stream().noneMatch(t -> t.id().equals(e.getKey())) || e.getValue() == null || !List.of("YES", "NO", "NEITHER").contains(e.getValue())) throw Problem.invalidField("votes", "Choose yes, no or neither.");
        db.execute("DELETE FROM property.meeting_vote WHERE unit_id = ?::uuid AND contact_id = ?::uuid AND topic_id IN (SELECT id FROM property.meeting_topic WHERE parent_id = ?::uuid)", voter.unitId(), voter.contactId(), id);
        for (var e : votes.entrySet()) db.execute("INSERT INTO property.meeting_vote (company_id, topic_id, unit_id, contact_id, choice, share, by_name, entered_by) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?::uuid)",
                e.getKey(), voter.unitId(), voter.contactId(), e.getValue(), voter.share(), wish.byName() == null || wish.byName().isBlank() ? null : wish.byName().strip(), user);
    }

    void close(UUID id, Close wish) {
        records.getObject().need(MEETING, id, ".edit");
        var m = records.getObject().lock(MEETING, id);
        if (!m.is("state", "CALLED")) throw Problem.conflict("Only a meeting that the owners were invited to can be closed.");
        if (((OffsetDateTime) m.get("meetsAt")).isAfter(OffsetDateTime.now())) throw Problem.conflict("The meeting has not started yet.");
        if (wish.minutes() == null || wish.minutes().isBlank()) throw Problem.invalidField("minutes", "Write down what was said and decided.");
        var view = view(id);
        // Votes of people who sold their unit before the end do not count.
        db.execute("DELETE FROM property.meeting_vote v USING property.meeting_topic t WHERE t.id = v.topic_id AND t.parent_id = ?::uuid AND NOT EXISTS (SELECT 1 FROM property.unit_owner o WHERE o.parent_id = v.unit_id AND o.contact_id = v.contact_id)", id);
        records.getObject().set(MEETING, id, Map.of("state", "CLOSED", "units", view.units(), "minutes", wish.minutes().strip()), "closed the meeting");
    }
}
