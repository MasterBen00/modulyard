package com.modulyard.contacts.internal;

import static com.modulyard.contacts.Contacts.CONTACT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Finds contacts that may be the same one entered twice, and joins them. */
@RestController
@RequestMapping("/api/contacts")
class Duplicates {

    private static final List<String> JOINED = List.of("customer", "supplier", "employee");

    record Match(UUID id, String name, String email, String phone, String why) {}
    record Merge(UUID other, Integer keepVersion, Integer otherVersion) {}
    record MergeSide(String name, int version, int childSites) {}
    record MergeReview(MergeSide keep, MergeSide other, boolean differentCreditTerms) {}
    /** @param how such as "Part of it" or "owner of this" */
    record Connection(UUID id, String name, String how, UUID relation) {}

    private final Records records;
    private final DSLContext db;

    Duplicates(Records records, DSLContext db) {
        this.records = records;
        this.db = db;
    }

    /** Only for people who see every contact, so it never hints at one that is hidden from them. */
    @GetMapping("/{id}/duplicates")
    @Transactional(readOnly = true)
    public List<Match> find(@PathVariable UUID id) {
        records.get(CONTACT, id);
        if (Actor.current().require(CONTACT + ".view") != Scope.ALL) return List.of();
        return db.resultQuery("""
                SELECT o.id, o.name, o.email, o.phone,
                       CASE WHEN lower(o.email) = lower(c.email) THEN 'Same email'
                            WHEN right(regexp_replace(o.phone, '\\D', '', 'g'), 10) = right(regexp_replace(c.phone, '\\D', '', 'g'), 10) THEN 'Same phone'
                            WHEN lower(o.tax_number) = lower(c.tax_number) THEN 'Same tax number'
                            ELSE 'Similar name' END AS why
                  FROM contacts.contact c JOIN contacts.contact o ON o.id <> c.id AND o.kind = c.kind AND o.archived_at IS NULL
                 WHERE c.id = ?::uuid AND c.archived_at IS NULL
                   AND (lower(o.email) = lower(c.email) OR lower(o.tax_number) = lower(c.tax_number)
                        OR right(regexp_replace(o.phone, '\\D', '', 'g'), 10) = right(regexp_replace(c.phone, '\\D', '', 'g'), 10)
                        OR platform.similarity(o.name, c.name) > 0.6)
                 ORDER BY platform.similarity(o.name, c.name) DESC, o.id LIMIT 5
                """, id).fetch(r -> new Match(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class)));
    }

    /** The company group, the people who work there, and every other connection, seen from this contact. */
    @GetMapping("/{id}/connections")
    @Transactional(readOnly = true)
    public List<Connection> connections(@PathVariable UUID id) {
        records.get(CONTACT, id);
        if (Actor.current().require(CONTACT + ".view") != Scope.ALL) return List.of();
        return db.resultQuery("""
                WITH RECURSIVE up AS (SELECT p.id, p.name, p.parent_id, 1 AS far FROM contacts.contact c JOIN contacts.contact p ON p.id = c.parent_id WHERE c.id = ?::uuid
                                      UNION ALL SELECT p.id, p.name, p.parent_id, far + 1 FROM up JOIN contacts.contact p ON p.id = up.parent_id WHERE far < 10)
                SELECT id, name, CASE far WHEN 1 THEN 'This is part of it' ELSE 'Higher in the group' END, NULL::uuid, 0, far FROM up
                UNION ALL SELECT c.id, c.name, 'Part of this', NULL, 1, 0 FROM contacts.contact c WHERE c.parent_id = ?::uuid AND c.archived_at IS NULL
                UNION ALL SELECT c.id, c.name, coalesce(c.job_title, 'Works here'), NULL, 2, 0 FROM contacts.contact c WHERE c.organisation_id = ?::uuid AND c.archived_at IS NULL
                UNION ALL SELECT o.id, o.name, 'This is ' || r.kind || ' of it', r.id, 3, 0 FROM contacts.relation r JOIN contacts.contact o ON o.id = r.other_id WHERE r.contact_id = ?::uuid AND r.other_id <> r.contact_id AND r.archived_at IS NULL AND coalesce(r.until, 'infinity') >= current_date
                UNION ALL SELECT o.id, o.name, upper(left(r.kind, 1)) || substr(r.kind, 2) || ' of this', r.id, 3, 0 FROM contacts.relation r JOIN contacts.contact o ON o.id = r.contact_id WHERE r.other_id = ?::uuid AND r.other_id <> r.contact_id AND r.archived_at IS NULL AND coalesce(r.until, 'infinity') >= current_date
                ORDER BY 5, 6, 2, 1 LIMIT 100""", id, id, id, id, id).fetch(r -> new Connection(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class)));
    }

    @GetMapping("/{id}/merge-review/{other}")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MergeReview review(@PathVariable UUID id, @PathVariable UUID other) {
        requireMerge(id, other);
        var keepContact = records.get(CONTACT, id);
        var otherContact = records.get(CONTACT, other);
        checkPair(keepContact, otherContact);
        boolean differs = Stream.of("creditLimit", "sharedCredit", "paymentDays", "currencyCode")
                .anyMatch(name -> !Objects.equals(keepContact.get(name), otherContact.get(name)));
        return new MergeReview(mergeSide(keepContact), mergeSide(otherContact), differs);
    }

    private MergeSide mergeSide(Rec contact) {
        var count = db.fetchSingle("SELECT count(*)::int FROM contacts.contact WHERE parent_id = ?::uuid AND kind = 'ORGANISATION' AND archived_at IS NULL", contact.id());
        return new MergeSide(contact.text("name"), contact.version(), count.get(0, Integer.class));
    }

    /** Keeps the first contact, fills its gaps from the other, and moves every link to it. The other stays, archived, with its history. */
    @PostMapping("/{id}/merge")
    @Transactional
    public void merge(@PathVariable UUID id, @RequestBody Merge body) {
        requireMerge(id, body.other());
        // Always in the same order, so two merges at once cannot wait for each other forever.
        var locked = new LinkedHashMap<UUID, Rec>();
        Stream.of(id, body.other()).sorted().forEach(x -> locked.put(x, records.lock(CONTACT, x)));
        var keep = locked.get(id);
        var other = locked.get(body.other());
        checkPair(keep, other);
        if ((body.keepVersion() != null || body.otherVersion() != null)
                && (!Objects.equals(body.keepVersion(), keep.version()) || !Objects.equals(body.otherVersion(), other.version())))
            throw Problem.conflict("A contact changed. Review the merge again before confirming.");

        var values = new LinkedHashMap<String, Object>();
        keep.values().forEach((name, value) -> {
            if (value == null && other.get(name) != null && !name.equals("mergedIntoId")) values.put(name, other.get(name));
        });
        for (var name : JOINED) values.put(name, keep.yes(name) || other.yes(name));
        // A block must survive, or merging would be a way around it.
        if (other.yes("blocked") && !keep.yes("blocked")) values.putAll(Map.of("blocked", true, "blockReason", other.get("blockReason")));
        values.put("tags", Stream.of(keep, other).flatMap(r -> r.get("tags") == null ? Stream.<String>empty() : Stream.of((String[]) r.get("tags"))).toList());
        var channels = lines(keep, other, "channels");
        for (var field : List.of("email", "phone")) {
            if (other.get(field) != null && keep.get(field) != null && !other.text(field).equalsIgnoreCase(keep.text(field))) {
                channels.add(Map.of("kind", field.toUpperCase(java.util.Locale.ROOT), "value", other.get(field)));
            }
        }
        values.put("channels", channels);
        values.put("addresses", lines(keep, other, "addresses"));

        records.moveLinks(CONTACT, other.id(), id);
        if (id.equals(records.get(CONTACT, id).link("organisationId"))) values.put("organisationId", null);
        // The group may now lead back to this one. Then it stands on its own again.
        var parent = values.containsKey("parentId") ? values.get("parentId") : records.get(CONTACT, id).link("parentId");
        if (parent != null && db.fetchSingle("""
                WITH RECURSIVE up AS (SELECT id, parent_id FROM contacts.contact WHERE id = ?::uuid UNION SELECT c.id, c.parent_id FROM contacts.contact c JOIN up ON up.parent_id = c.id)
                SELECT EXISTS (SELECT 1 FROM up WHERE id IN (?::uuid, ?::uuid))""", parent, id, other.id()).get(0, Boolean.class)) values.put("parentId", null);
        records.set(CONTACT, id, values, "merged with " + other.text("name"));
        records.set(CONTACT, other.id(), Map.of("mergedIntoId", id), "merged into " + keep.text("name"));
        records.archive(CONTACT, other.id(), true);
    }

    private static void requireMerge(UUID id, UUID other) {
        if (other == null || other.equals(id)) throw Problem.invalid("Choose two different contacts.");
        for (var action : List.of(".edit", ".archive")) {
            if (Actor.current().require(CONTACT + action) != Scope.ALL) throw Problem.notAllowed("Merging needs access to every contact.");
        }
    }

    private static void checkPair(Rec keep, Rec other) {
        if (keep.archived() || other.archived()) throw Problem.invalid("Restore both contacts before you merge them.");
        if (!keep.get("kind").equals(other.get("kind"))) throw Problem.invalid("A person and an organisation cannot be merged.");
    }

    private static List<Map<String, Object>> lines(Rec keep, Rec other, String name) {
        var result = new ArrayList<Map<String, Object>>();
        for (var line : Stream.concat(keep.lines(name).stream(), other.lines(name).stream()).toList()) {
            var plain = new LinkedHashMap<>(line);
            plain.remove("id");
            if (!result.contains(plain)) result.add(plain);
        }
        return result;
    }
}
