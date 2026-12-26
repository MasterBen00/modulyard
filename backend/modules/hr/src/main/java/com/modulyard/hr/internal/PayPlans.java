package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.PAY_BAND;
import static com.modulyard.hr.Hr.PAY_PLAN;
import static com.modulyard.hr.Hr.POSITION;
import static com.modulyard.hr.Hr.SEE_SALARY;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Raises for many people at once: planned against a budget and the pay bands first, then turned into new contracts together. */
@Configuration
class PayPlans {

    static final String CHANGE = "hr.salary.edit";

    /** @param now null when nobody filled the wage in; @param own nobody plans their own pay */
    record Person(UUID contractId, UUID employeeId, String name, String position, BigDecimal now, BigDecimal planned, String why, String band, BigDecimal lowest, BigDecimal highest, boolean own) {}
    record Plan(String name, LocalDate startsOn, String state, BigDecimal budget, BigDecimal used, BigDecimal now, String currency, List<Person> people) {}
    record Proposal(BigDecimal amount, String why) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Contracts> contracts;
    private final PrivateDetails details;
    private final Vault vault;
    private final Company.Current companies;

    PayPlans(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Contracts> contracts, PrivateDetails details, Vault vault, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.contracts = contracts;
        this.details = details;
        this.vault = vault;
        this.companies = companies;
    }

    @Bean
    RecordType hrPayBand() {
        return RecordType.forSetUp(PAY_BAND, "Pay band", "Pay bands", "hr.pay_band", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("lowest", "Lowest pay each month", Kind.MONEY).asRequired(), Field.of("highest", "Highest pay each month", Kind.MONEY).asRequired(),
                Field.lines("positions", "Positions", "hr.pay_band_position", Field.link("positionId", "Position", POSITION).asRequired()), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList()).beforeSave(this::checkBand);
    }

    private void checkBand(Draft d) {
        if (d.number("lowest") != null && d.number("lowest").signum() <= 0) d.problem("lowest", "Enter more than 0.");
        if (d.number("lowest") != null && d.number("highest") != null && d.number("highest").compareTo(d.number("lowest")) < 0) d.problem("highest", "This is below the lowest pay.");
        for (int i = 0; i < d.lines("positions").size(); i++) {
            var id = d.lines("positions").get(i).get("positionId");
            for (int j = 0; j < i; j++) if (id != null && id.equals(d.lines("positions").get(j).get("positionId"))) d.problem("positions." + i + ".positionId", "This is in the list already.");
            var other = db.fetchOne("SELECT b.name FROM hr.pay_band_position p JOIN hr.pay_band b ON b.id = p.parent_id WHERE p.position_id = ?::uuid AND b.id IS DISTINCT FROM ?::uuid LIMIT 1", id, d.isNew() ? null : d.before().id());
            if (other != null) d.problem("positions." + i + ".positionId", "This position belongs to the band " + other.get(0) + ".");
        }
    }

    @Bean
    RecordType hrPayPlan() {
        return new RecordType(PAY_PLAN, "Pay plan", "Pay plans", "hr.pay_plan", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("startsOn", "New pay from", Kind.DATE).asRequired(), Field.of("budget", "Budget for raises, each month", Kind.MONEY),
                Field.choice("state", "State", "OPEN", "Being planned", "DONE", "Carried out").asReadOnly(), Field.of("doneOn", "Carried out on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList()).sortedBy("-startsOn")
                .beforeSave(d -> { if (d.isNew()) d.set("state", "OPEN"); })
                .lockedWhen(r -> r.is("state", "OPEN") ? Optional.empty() : Optional.of("This plan was carried out."))
                .action(new Action("carryOut", "Make the new contracts", CHANGE, true, r -> r.is("state", "OPEN") && !r.archived(), this::carryOut));
    }

    /** Monthly contracts that run over the day of the change. Others are changed on the contract itself. */
    private List<Person> people(Rec plan) {
        var from = plan.date("startsOn");
        var me = Actor.current().userId();
        var found = new ArrayList<Person>();
        var rows = db.fetch("""
                SELECT c.id, e.id, e.name, p.name, b.name, b.lowest, b.highest, e.user_id, w.sealed, x.sealed
                  FROM hr.contract c JOIN hr.employee e ON e.id = c.employee_id LEFT JOIN hr.position p ON p.id = e.position_id LEFT JOIN hr.pay_band_position bp ON bp.position_id = p.id LEFT JOIN hr.pay_band b ON b.id = bp.parent_id AND b.archived_at IS NULL
                  LEFT JOIN hr.wage w ON w.contract_id = c.id LEFT JOIN hr.pay_proposal x ON x.contract_id = c.id AND x.plan_id = ?::uuid
                 WHERE c.archived_at IS NULL AND e.archived_at IS NULL AND e.state <> 'LEFT' AND c.wage_kind = 'MONTHLY' AND c.starts_on < ?::date AND (c.ends_on IS NULL OR c.ends_on >= ?::date) ORDER BY e.name, e.id""", plan.id(), from, from);
        for (var r : rows) {
            var contract = r.get(0, UUID.class);
            var now = r.get(8) == null ? null : new BigDecimal(vault.open("WAGE", contract, r.get(8, byte[].class)).get("amount"));
            var planned = r.get(9) == null ? Map.<String, String>of() : vault.open("PLAN " + plan.id(), contract, r.get(9, byte[].class));
            found.add(new Person(contract, r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), now, planned.isEmpty() ? null : new BigDecimal(planned.get("amount")), planned.get("why"), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class),
                    me != null && me.equals(r.get(7, UUID.class))));
        }
        return found;
    }

    private static BigDecimal used(List<Person> people) { return people.stream().filter(p -> p.planned() != null && p.now() != null).map(p -> p.planned().subtract(p.now())).reduce(BigDecimal.ZERO, BigDecimal::add); }

    Plan look(UUID id) {
        Actor.current().require(SEE_SALARY);
        var plan = records.getObject().get(PAY_PLAN, id);
        // When it is done, the contracts tell the story. Old plans keep no list of wages open.
        var people = plan.is("state", "OPEN") ? people(plan) : List.<Person>of();
        details.looked(people.stream().map(Person::employeeId).toList(), "Pay plan " + plan.text("name"));
        return new Plan(plan.text("name"), plan.date("startsOn"), plan.text("state"), plan.number("budget"), used(people), people.stream().map(Person::now).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add), companies.get().currencyCode(), people);
    }

    void propose(UUID id, UUID contract, Proposal wanted) {
        Actor.current().require(SEE_SALARY);
        Actor.current().require(CHANGE);
        var plan = records.getObject().lock(PAY_PLAN, id);
        if (!plan.is("state", "OPEN") || plan.archived()) throw Problem.conflict("This plan is closed.");
        var person = people(plan).stream().filter(p -> p.contractId().equals(contract)).findFirst().orElseThrow(Problem::notFound);
        if (person.own()) throw Problem.notAllowed("Somebody else has to plan your own pay.");
        if (wanted.amount() == null) {
            db.execute("DELETE FROM hr.pay_proposal WHERE plan_id = ?::uuid AND contract_id = ?::uuid", id, contract);
            return;
        }
        var amount = wanted.amount().stripTrailingZeros();
        if (person.now() == null) throw Problem.invalidField("amount", "Enter the wage of the contract first.");
        if (amount.precision() - amount.scale() > 12 || amount.scale() > Company.decimals(companies.get().currencyCode())) throw Problem.invalidField("amount", "Enter an amount in " + companies.get().currencyCode() + ".");
        if (amount.compareTo(person.now()) <= 0) throw Problem.invalidField("amount", "Enter more than the pay now. A plan is for raises.");
        if (wanted.why() != null && wanted.why().length() > 300) throw Problem.invalidField("why", "Use at most 300 characters.");
        var values = new java.util.HashMap<>(Map.of("amount", amount.toPlainString()));
        if (wanted.why() != null && !wanted.why().isBlank()) values.put("why", wanted.why().strip());
        db.execute("INSERT INTO hr.pay_proposal (company_id, plan_id, contract_id, sealed, user_id) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?, ?::uuid) ON CONFLICT (company_id, plan_id, contract_id) DO UPDATE SET sealed = excluded.sealed, user_id = excluded.user_id, changed_at = now()",
                id, contract, vault.seal("PLAN " + id, contract, values), Actor.current().userId());
    }

    private void carryOut(Rec plan) {
        Actor.current().require(SEE_SALARY);
        var people = people(plan);
        var raises = people.stream().filter(p -> p.planned() != null).toList();
        if (raises.isEmpty()) throw Problem.conflict("Nobody has a new pay in this plan yet.");
        if (db.fetchSingle("SELECT count(*) FROM hr.pay_proposal WHERE plan_id = ?::uuid", plan.id()).get(0, Integer.class) != raises.size()) throw Problem.conflict("A contract in this plan changed or ended since. Open the plan and look at it again.");
        if (raises.stream().anyMatch(Person::own)) throw Problem.notAllowed("Your own pay is in this plan, so somebody else has to carry it out.");
        if (raises.stream().anyMatch(p -> p.now() == null || p.planned().compareTo(p.now()) <= 0)) throw Problem.conflict("Somebody already earns as much as planned. Open the plan and look at it again.");
        if (plan.number("budget") != null && used(people).compareTo(plan.number("budget")) > 0) throw Problem.conflict("The raises cost more than the budget. Change them, or raise the budget first.");
        for (var p : raises) contracts.getObject().newTerms(p.contractId(), new Contracts.Terms(plan.date("startsOn"), null, null, p.planned(), null, "From the plan " + plan.text("name")));
        // The new contracts hold the wages now.
        db.execute("DELETE FROM hr.pay_proposal WHERE plan_id = ?::uuid", plan.id());
        records.getObject().set(PAY_PLAN, plan.id(), Map.of("state", "DONE", "doneOn", companies.get().today()), "carried out for " + (raises.size() == 1 ? "1 person" : raises.size() + " people"));
    }

    @RestController
    static class Web {

        private final PayPlans plans;

        Web(PayPlans plans) { this.plans = plans; }

        @GetMapping("/api/hr/pay-plans/{id}") @Transactional public Plan payPlan(@PathVariable UUID id) { return plans.look(id); }
        @PutMapping("/api/hr/pay-plans/{id}/contracts/{contract}") @Transactional public void planPay(@PathVariable UUID id, @PathVariable UUID contract, @RequestBody Proposal proposal) { plans.propose(id, contract, proposal); }
    }
}
