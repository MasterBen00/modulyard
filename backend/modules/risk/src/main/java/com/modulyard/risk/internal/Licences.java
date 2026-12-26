package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Licences, permits, insurance and certificates. A renewal adds a period, and the earlier ones stay with their proof. */
@Component
class Licences {

    record Renewal(String number, LocalDate validFrom, LocalDate validUntil, String note) {}
    record Period(String number, LocalDate validFrom, LocalDate validUntil, UUID proofId, String proof, String person, OffsetDateTime at) {}
    record View(Integer daysLeft, boolean canRenew, List<Period> periods) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final People people;
    private final Proofs proofs;
    private final Access access;

    Licences(DSLContext db, ObjectProvider<Records> records, Company.Current companies, People people, Proofs proofs, Access access) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.people = people;
        this.proofs = proofs;
        this.access = access;
    }

    void check(Draft d) {
        d.setIfEmpty("daysBefore", 60);
        int ahead = (Integer) d.get("daysBefore");
        if (ahead < 1 || ahead > 730) d.problem("daysBefore", "Enter between 1 and 730.");
        LocalDate from = d.date("validFrom"), until = d.date("validUntil");
        if (from != null && until != null && until.isBefore(from)) d.problem("validUntil", "This is before the first day.");
        if (!d.isNew() && renewed(d.before().id())) for (var f : List.of("number", "validFrom", "validUntil"))
            if (!java.util.Objects.equals(d.get(f), d.before().get(f))) d.problem(f, "Use Renew, so the time before stays in the history.");
        d.set("state", state(d.isNew() ? null : d.before().text("state"), until));
        if (d.get("assigneeId") != null) d.set("ownerId", d.get("assigneeId"));
    }

    private String state(String before, LocalDate until) {
        if ("RENEWING".equals(before)) return before;
        return until != null && until.isBefore(companies.get().today()) ? "ENDED" : "VALID";
    }

    private boolean renewed(UUID id) { return db.fetchOne("SELECT 1 FROM risk.licence_period WHERE licence_id = ?::uuid LIMIT 1", id) != null; }

    View view(Rec l) {
        var until = l.date("validUntil");
        return new View(until == null ? null : (int) java.time.temporal.ChronoUnit.DAYS.between(companies.get().today(), until), !l.archived() && Actor.current().can(LICENCE + ".edit"),
                db.resultQuery("SELECT p.number, p.valid_from, p.valid_until, p.proof_id, f.name, u.name, p.renewed_at FROM risk.licence_period p JOIN platform.app_user u ON u.id = p.renewed_by LEFT JOIN risk.proof f ON f.id = p.proof_id WHERE p.licence_id = ?::uuid ORDER BY p.id DESC", l.id())
                        .fetch(r -> new Period(r.get(0, String.class), r.get(1, LocalDate.class), r.get(2, LocalDate.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, String.class), r.get(6, OffsetDateTime.class))));
    }

    void begin(Rec l) { records.getObject().set(LICENCE, l.id(), java.util.Map.of("state", "RENEWING"), "renewal started"); }

    /** @param l locked; @param file the new paper */
    void renew(Rec l, Renewal n, Proofs.File file) {
        access.edit(LICENCE, l);
        if (n.validFrom() == null) throw Problem.invalidField("validFrom", "Enter the first day it is valid.");
        if (n.validUntil() != null && n.validUntil().isBefore(n.validFrom())) throw Problem.invalidField("validUntil", "This is before the first day.");
        if (n.validUntil() != null && l.date("validUntil") != null && !n.validUntil().isAfter(l.date("validUntil"))) throw Problem.invalidField("validUntil", "It was valid until " + companies.get().date(l.date("validUntil")) + " already. Enter a later day.");
        var number = n.number() == null || n.number().isBlank() ? l.text("number") : n.number().strip();
        if (!renewed(l.id())) period(l.id(), l.text("number"), l.date("validFrom"), l.date("validUntil"), null);
        proofs.add(file, LICENCE, l.id(), null, n.note(), null);
        period(l.id(), number, n.validFrom(), n.validUntil(), file.id());
        var steps = new ArrayList<Object>();
        for (var s : l.lines("steps")) {
            var step = new HashMap<>(s);
            step.put("done", false);
            steps.add(step);
        }
        records.getObject().set(LICENCE, l.id(), Duties.with("number", number, "validFrom", n.validFrom(), "validUntil", n.validUntil(), "state", state(null, n.validUntil()), "steps", steps), "renewed");
    }

    private void period(UUID licence, String number, LocalDate from, LocalDate until, UUID proof) {
        db.execute("INSERT INTO risk.licence_period (company_id, licence_id, number, valid_from, valid_until, proof_id, renewed_by) VALUES (?::uuid, ?::uuid, ?, ?::date, ?::date, ?::uuid, ?::uuid)", Actor.current().requireCompany(), licence, number, from, until, proof, Proofs.me());
    }

    /** Marks what ended, and warns when it is time to renew, a month before, a week before and on the day it ends. */
    void daily(LocalDate today) {
        db.execute("UPDATE risk.licence SET state = 'ENDED', version = version + 1, updated_at = now() WHERE state = 'VALID' AND valid_until < ?::date AND archived_at IS NULL", today);
        for (var r : db.fetch("SELECT id, name, valid_until, days_before, assignee_id FROM risk.licence WHERE archived_at IS NULL AND valid_until - days_before <= ?::date ORDER BY id", today)) {
            var until = r.get(2, LocalDate.class);
            long left = java.time.temporal.ChronoUnit.DAYS.between(today, until);
            var step = left < 0 ? "ENDED" : left <= 7 ? "WEEK" : left <= 30 ? "MONTH" : "FIRST";
            if (!people.first(r.get(0, UUID.class), step, until)) continue;
            var who = r.get(4) == null ? people.holders(LICENCE + ".create") : List.of(r.get(4, UUID.class));
            people.remind(who, r.get(1) + (left < 0 ? " ended on " : " ends on ") + companies.get().date(until) + ". Renew it in time.", LICENCE, r.get(0, UUID.class));
        }
    }
}
