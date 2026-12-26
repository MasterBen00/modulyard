package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Contracts follow each other without overlapping. A raise is a new one, so older pay can always be explained. */
@Component
class Contracts {

    record Terms(LocalDate startsOn, String kind, String wageKind, BigDecimal amount, LocalDate endsOn, String note) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final People people;
    private final PrivateDetails details;

    Contracts(DSLContext db, ObjectProvider<Records> records, Company.Current companies, People people, PrivateDetails details) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.people = people;
        this.details = details;
    }

    void check(Draft draft) {
        var person = people.lock(draft.link("employeeId"));
        draft.setIfEmpty("startsOn", person.joinedOn());
        var from = draft.date("startsOn");
        var to = draft.date("endsOn");
        if (to != null && to.isBefore(from)) draft.problem("endsOn", "This is before the first day.");
        if (from.isBefore(person.joinedOn())) draft.problem("startsOn", person.name() + " joined on " + companies.get().date(person.joinedOn()) + ".");
        if (draft.get("probationEndsOn") != null && draft.date("probationEndsOn").isBefore(from)) draft.problem("probationEndsOn", "This is before the first day.");
        if ("FIXED".equals(draft.text("kind")) && to == null) draft.problem("endsOn", "A contract for a fixed time needs a last day.");
        if (!draft.isNew()) {
            if (!draft.before().get("employeeId").equals(draft.get("employeeId"))) draft.problem("employeeId", "A contract stays with its person.");
            if (draft.before().date("startsOn").isBefore(companies.get().today())) for (var field : List.of("startsOn", "wageKind"))
                if (!Objects.equals(draft.get(field), draft.before().get(field))) draft.problem(field, "This contract already began. Use \"New terms\" to change it from a day on.");
        }
        var other = db.fetchOne("SELECT name FROM hr.contract WHERE employee_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND (?::date IS NULL OR starts_on <= ?::date) AND (ends_on IS NULL OR ends_on >= ?::date) LIMIT 1",
                person.id(), draft.isNew() ? null : draft.before().id(), to, to, from);
        if (other != null) draft.problem("startsOn", "This overlaps with " + other.get(0) + ". Give that one a last day first, or use \"New terms\" there.");
        draft.set("name", person.name() + ", from " + companies.get().date(from));
        draft.set("ownerId", person.userId());
    }

    /** Ends this contract the day before, and starts the next one. What is left empty stays as it is. */
    UUID newTerms(UUID id, Terms terms) {
        var actor = Actor.current();
        actor.require(CONTRACT + ".create");
        actor.require(CONTRACT + ".edit");
        var store = records.getObject();
        people.lock(store.get(CONTRACT, id).link("employeeId"));
        var old = store.lock(CONTRACT, id);
        if (old.archived()) throw Problem.conflict("This contract is archived.");
        if (terms.startsOn() == null || !terms.startsOn().isAfter(old.date("startsOn"))) throw Problem.invalidField("startsOn", "Choose a day after " + companies.get().date(old.date("startsOn")) + ".");
        if (old.date("endsOn") != null && old.date("endsOn").isBefore(terms.startsOn().minusDays(1))) throw Problem.invalidField("startsOn", "This contract already ended before that day. Add a new contract instead.");
        if (terms.amount() == null && db.fetchOne("SELECT 1 FROM hr.wage WHERE contract_id = ?::uuid LIMIT 1", id) != null) throw Problem.invalidField("amount", "Enter the wage of the new contract too.");
        store.change(CONTRACT, id, old.version(), Map.of("endsOn", terms.startsOn().minusDays(1)));
        var values = new HashMap<String, Object>();
        values.put("employeeId", old.get("employeeId"));
        values.put("startsOn", terms.startsOn());
        values.put("kind", terms.kind() == null ? old.get("kind") : terms.kind());
        values.put("wageKind", terms.wageKind() == null ? old.get("wageKind") : terms.wageKind());
        values.put("endsOn", terms.endsOn() != null ? terms.endsOn() : old.get("endsOn"));
        values.put("note", terms.note());
        var next = store.create(CONTRACT, values);
        if (terms.amount() != null) details.setWage(next, terms.amount());
        return next;
    }

    /** The trial time went well. */
    void confirm(Rec contract) {
        var today = companies.get().today();
        records.getObject().set(CONTRACT, contract.id(), Map.of("confirmedOn", today), "confirmed");
        Actor.withModuleRights(() -> records.getObject().make(JOB, Map.of("employeeId", contract.get("employeeId"), "kind", "CONFIRMED", "startsOn", today.isBefore(contract.date("startsOn")) ? contract.date("startsOn") : today)));
    }
}
