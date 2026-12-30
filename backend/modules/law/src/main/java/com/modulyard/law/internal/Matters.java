package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;
import static com.modulyard.law.internal.Access.*;
import static com.modulyard.law.internal.LawTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.records.RecordScope;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class Matters {
    record Party(String role, UUID contactId, String name, List<String> formerNames, String email, String phone) {}
    record Move(String state, LocalDate keptUntil) {}
    record Team(UUID lawyerId, List<UUID> people, boolean confidential) {}
    record Hit(UUID id, String number, String name, boolean confidential) {}
    record Conflicts(List<Hit> hits, long confidential, String reason, UUID reviewedBy) {}

    private static final String MATCHES = """
            WITH candidates AS (
                SELECT p.matter_id, p.contact_id, p.name, p.former_names, p.email, p.phone FROM law.party p
                WHERE p.role IN ('CLIENT', 'OTHER_SIDE', 'WITNESS')
                UNION ALL
                SELECT m.id, c.id, c.name, '{}'::text[], c.email, c.phone FROM law.matter m
                JOIN contacts.contact c ON c.id IN (m.client_id, m.other_id)
            ), identities AS (
                SELECT p.*, c.name AS current_name, c.email AS current_email, c.phone AS current_phone
                FROM candidates p LEFT JOIN contacts.contact c ON c.id = p.contact_id
            ), found AS (
                SELECT DISTINCT b.matter_id
                FROM identities a JOIN identities b ON b.matter_id <> a.matter_id
                WHERE a.matter_id = ?::uuid AND (
                    a.contact_id = b.contact_id OR
                    EXISTS (SELECT 1 FROM unnest(ARRAY[a.email, a.current_email]) x, unnest(ARRAY[b.email, b.current_email]) y
                             WHERE nullif(lower(btrim(x)), '') = nullif(lower(btrim(y)), '')) OR
                    EXISTS (SELECT 1 FROM unnest(ARRAY[a.phone, a.current_phone]) x, unnest(ARRAY[b.phone, b.current_phone]) y
                             WHERE length(regexp_replace(x, '[^0-9]', '', 'g')) >= 7 AND regexp_replace(x, '[^0-9]', '', 'g') = regexp_replace(y, '[^0-9]', '', 'g')) OR
                    EXISTS (SELECT 1 FROM unnest(ARRAY[a.name, a.current_name] || a.former_names) x,
                                          unnest(ARRAY[b.name, b.current_name] || b.former_names) y
                             WHERE lower(btrim(x)) = lower(btrim(y)) OR
                                   (length(x) >= 5 AND length(y) >= 5 AND platform.similarity(lower(x), lower(y)) >= 0.55)))
            )
            SELECT m.id, m.number, m.name, m.confidential, m.lawyer_id, m.team
            FROM found f JOIN law.matter m ON m.id = f.matter_id WHERE m.archived_at IS NULL ORDER BY m.id
            """;

    private final DSLContext db;
    private final Access access;
    private final Numbers numbers;
    private final Company.Current companies;
    private final ObjectProvider<Records> records;
    private final History history;

    Matters(DSLContext db, Access access, Numbers numbers, Company.Current companies, ObjectProvider<Records> records, History history) {
        this.db = db; this.access = access; this.numbers = numbers; this.companies = companies; this.records = records; this.history = history;
    }

    void check(Draft draft) {
        lockConflicts();
        var lawyer = draft.link("lawyerId");
        if (lawyer == null) draft.set("lawyerId", person());
        if (draft.isNew() && draft.yes("confidential") && lawyer != null && !lawyer.equals(person()))
            draft.problem("lawyerId", "Choose yourself first, then add the matter team.");
        if (draft.link("clientId").equals(draft.link("otherId"))) draft.problem("otherId", "Choose someone other than the client.");
        var fee = draft.number("fee");
        if (List.of("FIXED", "CAPPED").contains(draft.text("arrangement")) && (fee == null || fee.signum() <= 0)) draft.problem("fee", "Enter an amount above zero.");
        if ("TEXT".equals(draft.text("arrangement")) && (draft.text("terms") == null || draft.text("terms").isBlank())) draft.problem("terms", "Write the fee terms.");
        if (fee != null && (fee.signum() < 0 || fee.compareTo(new BigDecimal("1000000000000")) >= 0)) draft.problem("fee", "Enter a smaller positive amount.");
        if (!draft.isNew() && (!Objects.equals(lawyer, draft.before().link("lawyerId")) || draft.yes("confidential") != draft.before().yes("confidential")) && !Actor.current().can(TEAM))
            draft.problem("lawyerId", "Only someone who manages teams can change access.");
        if (!draft.isNew() && (!Objects.equals(draft.link("clientId"), draft.before().link("clientId")) || !Objects.equals(draft.link("otherId"), draft.before().link("otherId"))))
            db.execute("UPDATE law.matter SET conflict_reason = NULL, reviewed_by = NULL, review_key = NULL WHERE id = ?::uuid", draft.before().id());
        if (draft.isNew() && draft.problems().isEmpty()) draft.set("number", numbers.next("MAT", companies.get().today()));
    }

    void team(UUID id, Team form) {
        var m = access.matter(id, TEAM, true);
        var lawyer = access.member(form.lawyerId(), "lawyerId");
        var people = form.people() == null ? List.<UUID>of() : form.people().stream().distinct().toList();
        if (people.size() > 50) throw Problem.invalidField("people", "Choose at most 50 people.");
        people.forEach(p -> access.member(p, "people"));
        if (form.confidential() && !lawyer.equals(person()) && !people.contains(person())) throw Problem.invalidField("people", "Keep yourself on the team while changing access.");
        if (form.confidential() && db.fetchOne("SELECT 1 FROM law.timer WHERE matter_id = ?::uuid AND person_id <> ?::uuid AND NOT person_id = ANY(?::uuid[]) LIMIT 1", id, lawyer, people.toArray(UUID[]::new)) != null)
            throw Problem.conflict("Stop the running timer before changing its owner's access.");
        db.execute("UPDATE law.matter SET team = ?::uuid[] WHERE id = ?::uuid", people.toArray(UUID[]::new), id);
        records.getObject().set(MATTER, id, values("lawyerId", lawyer, "confidential", form.confidential()), "matter team changed");
    }

    List<java.util.Map<String, Object>> parties(UUID id) {
        return db.fetch("SELECT id, role, contact_id AS \"contactId\", name, former_names AS \"formerNames\", email, phone FROM law.party WHERE matter_id = ?::uuid ORDER BY role, name, id", id).map(Rows::plain);
    }

    UUID addParty(UUID id, Party input) {
        var matter = access.matter(id, WORK, true);
        if (!List.of("ASKED", "OPEN", "WAITING").contains(matter.get("state", String.class))) throw Problem.conflict("This matter is closed.");
        lockConflicts();
        if (input.role() == null || !List.of("CLIENT", "OTHER_SIDE", "WITNESS", "COUNSEL", "OTHER").contains(input.role())) throw Problem.invalidField("role", "Choose a role.");
        var contact = input.contactId() == null ? null : db.fetchOptional("SELECT name, email, phone FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL", input.contactId())
                .orElseThrow(() -> Problem.invalidField("contactId", "Choose a contact from this office."));
        var name = text("name", input.name() == null && contact != null ? contact.get("name", String.class) : input.name(), 240, true);
        var former = input.formerNames() == null ? List.<String>of() : input.formerNames();
        if (former.size() > 20) throw Problem.invalidField("formerNames", "Enter at most 20 former names.");
        var names = former.stream().map(n -> text("formerNames", n, 240, true)).distinct().toArray(String[]::new);
        var email = text("email", input.email() == null && contact != null ? contact.get("email", String.class) : input.email(), 254, false);
        var phone = text("phone", input.phone() == null && contact != null ? contact.get("phone", String.class) : input.phone(), 100, false);
        var party = db.fetchSingle("""
                INSERT INTO law.party (company_id, matter_id, role, contact_id, name, former_names, email, phone)
                VALUES (platform.current_company(), ?::uuid, ?, ?::uuid, ?, ?::text[], ?, ?) RETURNING id
                """, id, input.role(), input.contactId(), name, names, email, phone).get(0, UUID.class);
        db.execute("UPDATE law.matter SET review_key = NULL, conflict_reason = NULL, reviewed_by = NULL WHERE id = ?::uuid", id);
        history.add(MATTER, id, "party added");
        return party;
    }

    private void lockConflicts() { db.fetch("SELECT pg_advisory_xact_lock(hashtextextended('law conflicts ' || platform.current_company()::text, 0))"); }

    private List<Hit> matches(UUID id) {
        db.fetch("SELECT set_config('modulyard.law_conflicts', 'on', true)");
        var rows = db.fetch(MATCHES, id);
        db.fetch("SELECT set_config('modulyard.law_conflicts', '', true)");
        var actor = Actor.current();
        var me = actor.userId();
        var scope = RecordScope.forOwner("m", actor.require(VIEW), me);
        var params = new ArrayList<Object>();
        params.add(rows.getValues(0, UUID.class).toArray(UUID[]::new));
        params.addAll(scope.parameters());
        var visible = new java.util.HashSet<>(db.fetch("SELECT m.id FROM law.matter m WHERE m.id = ANY(?::uuid[])" + scope.sql(), params.toArray()).getValues(0, UUID.class));
        return rows.map(r -> {
            var other = r.get(0, UUID.class);
            boolean hidden = !visible.contains(other) || (Boolean.TRUE.equals(r.get(3, Boolean.class)) && me == null);
            return new Hit(other, hidden ? null : r.get(1, String.class), hidden ? null : r.get(2, String.class), hidden);
        });
    }

    private static String key(List<Hit> hits) { return String.join(",", hits.stream().map(h -> h.id().toString()).toList()); }

    Conflicts conflicts(UUID id) {
        var m = access.matter(id, WORK, false);
        var hits = matches(id);
        boolean current = Objects.equals(key(hits), m.get("review_key", String.class));
        return new Conflicts(hits.stream().filter(h -> !h.confidential()).toList(), hits.stream().filter(Hit::confidential).count(),
                current ? m.get("conflict_reason", String.class) : null, current ? m.get("reviewed_by", UUID.class) : null);
    }

    void review(UUID id, String reason) {
        access.matter(id, REVIEW, true);
        lockConflicts();
        String words = text("reason", reason, 4000, true);
        var hits = matches(id);
        if (hits.isEmpty()) throw Problem.conflict("There are no matches to clear.");
        db.execute("UPDATE law.matter SET review_key = ?, conflict_reason = ?, reviewed_by = ?::uuid WHERE id = ?::uuid", key(hits), words, person(), id);
        history.add(MATTER, id, "possible conflict reviewed", java.util.Map.of("Why there is no conflict", new History.Change(null, words)));
    }

    void move(UUID id, Move change) {
        var matter = access.matter(id, WORK, true);
        var old = matter.get("state", String.class);
        var state = change.state();
        if (state == null || !switch (old) {
            case "ASKED" -> List.of("OPEN", "DECLINED").contains(state);
            case "OPEN" -> List.of("WAITING", "CLOSED").contains(state);
            case "WAITING" -> List.of("OPEN", "CLOSED").contains(state);
            default -> false;
        }) throw Problem.conflict("This change of state is not available.");
        var today = companies.get().today();
        if (old.equals("ASKED") && state.equals("OPEN")) {
            lockConflicts();
            if (!matter.get("scope_checked", Boolean.class) || !matter.get("identity_checked", Boolean.class) || !matter.get("terms_checked", Boolean.class))
                throw Problem.invalidField("checklist", "Finish the opening checklist.");
            var hits = matches(id);
            if (!hits.isEmpty() && !Objects.equals(key(hits), matter.get("review_key", String.class)))
                throw Problem.invalidField("conflicts", "Ask someone with permission to review these matches first.");
            records.getObject().set(MATTER, id, values("state", state, "openedOn", today), "matter opened");
            return;
        }
        if (state.equals("CLOSED")) {
            if (change.keptUntil() == null || change.keptUntil().isBefore(today)) throw Problem.invalidField("keptUntil", "Choose a day from today onwards.");
            if (db.fetchOne("SELECT 1 FROM law.timer WHERE matter_id = ?::uuid LIMIT 1", id) != null) throw Problem.conflict("Stop running timers first.");
            records.getObject().set(MATTER, id, values("state", state, "keptUntil", change.keptUntil()), "matter closed");
            return;
        }
        records.getObject().set(MATTER, id, values("state", state), "matter marked " + state.toLowerCase(java.util.Locale.ROOT));
    }
}
