package com.modulyard.hr.internal;

import com.modulyard.hr.WorkRecords;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(propagation = Propagation.MANDATORY)
class Work implements WorkRecords {

    private final DSLContext db;
    private final People people;
    private final Days days;
    private final PrivateDetails details;
    private final Claims claims;
    private final com.modulyard.hr.internal.Leave leave;

    Work(DSLContext db, People people, Days days, PrivateDetails details, Claims claims, com.modulyard.hr.internal.Leave leave) {
        this.leave = leave;
        this.db = db;
        this.people = people;
        this.days = days;
        this.details = details;
        this.claims = claims;
    }

    @Override
    public List<UUID> employed(LocalDate from, LocalDate to) {
        var all = people.find("WHERE e.archived_at IS NULL AND e.joined_on <= ?::date AND (e.left_on IS NULL OR e.left_on >= ?::date) ORDER BY e.name, e.id", to, from);
        var figures = days.of(all, from, to);
        return all.stream().filter(p -> !figures.get(p.id()).isEmpty()).map(People.Person::id).toList();
    }

    @Override
    public List<WorkRecords.Leave> leaveLeft(UUID employee, LocalDate on) { return leave.balances(employee, on).stream().map(b -> new WorkRecords.Leave(b.typeId(), b.name(), b.paid(), b.balance())).toList(); }

    @Override
    public Period of(UUID employee, LocalDate from, LocalDate to, String reason) {
        Actor.current().require(com.modulyard.hr.Hr.SEE_SALARY);
        var person = people.get(employee);
        var figures = days.of(List.of(person), from, to).get(employee);
        var rows = db.fetch("SELECT id, starts_on, ends_on, kind, wage_kind FROM hr.contract WHERE employee_id = ?::uuid AND archived_at IS NULL AND starts_on <= ?::date AND (ends_on IS NULL OR ends_on >= ?::date) ORDER BY starts_on", employee, to, from);
        var wages = details.wages(employee, rows.getValues(0, UUID.class), reason, false);
        var contracts = rows.map(r -> {
            var wage = wages.get(r.get(0, UUID.class));
            return new Contract(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, String.class), wage == null ? null : wage.amount(), wage == null ? null : wage.currency());
        });
        var leave = db.resultQuery("""
                SELECT t.id, t.name, t.paid, sum(CASE d.part WHEN 'FULL' THEN 1 ELSE 0.5 END) FROM hr.leave_day d JOIN hr.leave_request r ON r.id = d.request_id JOIN hr.leave_type t ON t.id = r.leave_type_id
                 WHERE r.state = 'APPROVED' AND r.employee_id = ?::uuid AND d.day = ANY(?::date[]) GROUP BY t.id ORDER BY t.name""", employee, figures.stream().map(Day::date).toArray(LocalDate[]::new))
                .fetch(r -> new Leave(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, BigDecimal.class)));
        var owed = db.resultQuery("SELECT id, number, approved_on, total, currency FROM hr.claim WHERE employee_id = ?::uuid AND state = 'APPROVED' AND archived_at IS NULL AND approved_on <= ?::date ORDER BY approved_on, id", employee, to)
                .fetch(r -> new Claim(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class), r.get(4, String.class)));
        var benefits = db.resultQuery("""
                SELECT h.id, b.name, greatest(h.starts_on, b.in_pay_from, ?::date), least(coalesce(h.ends_on, ?::date), ?::date), coalesce(b.employee_pays, 0), coalesce(b.company_pays, 0) FROM hr.benefit_holder h JOIN hr.benefit b ON b.id = h.benefit_id
                 WHERE h.employee_id = ?::uuid AND h.archived_at IS NULL AND b.in_pay_from IS NOT NULL AND greatest(h.starts_on, b.in_pay_from) <= ?::date AND (h.ends_on IS NULL OR h.ends_on >= greatest(b.in_pay_from, ?::date)) ORDER BY b.name, h.id""", from, to, to, employee, to, from)
                .fetch(r -> new Benefit(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class)));
        return new Period(person.id(), person.code(), person.name(), person.contactId(), person.joinedOn(), person.leftOn(), contracts, figures, Days.add(figures), leave, owed, benefits);
    }

    @Override
    public Map<String, String> bank(UUID employee, String reason) {
        people.get(employee);
        return details.see(employee, "BANK", reason);
    }

    @Override
    public void repaid(Collection<UUID> ids, LocalDate on, String how, String reference) {
        if (ids == null) throw Problem.invalid("Choose the claims.");
        claims.repaid(ids, on, how, reference);
    }
}
