package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.CONTRACT;
import static com.modulyard.rental.Rental.OPERATOR_JOB;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** A driver or operator who goes along with the item. Their hours are charged on the contract. */
@Configuration
class OperatorJobs {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Charges> charges;
    private final Company.Current companies;
    private final Notifications notifications;

    OperatorJobs(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Charges> charges, Company.Current companies, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.charges = charges;
        this.companies = companies;
        this.notifications = notifications;
    }

    @Bean
    RecordType rentalOperatorJob() {
        return new RecordType(OPERATOR_JOB, "Operator job", "Operators", "rental.operator_job", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contractId", "Rental", CONTRACT).asRequired(), Field.link("personId", "Who goes along", Field.MEMBER).asRequired(),
                Field.of("startsOn", "From", Kind.DATE).asRequired(), Field.of("endsOn", "Until", Kind.DATE).asRequired(), Field.choice("state", "State", "PLANNED", "Planned", "CHARGED", "Charged", "CANCELLED", "Cancelled").asReadOnly().startingWith("PLANNED"),
                Field.of("hourPrice", "Price of one hour, tax included", Kind.MONEY).asRequired(), Field.of("leastHours", "Charge at least so many hours", Kind.DECIMAL).hiddenInList(), Field.of("hours", "Hours worked", Kind.DECIMAL),
                Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP).hiddenInList(), Field.of("note", "What to do, and where", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-startsOn").beforeSave(this::check).afterSave(this::saved)
                .lockedWhen(r -> r.is("state", "PLANNED") || r.archived() ? Optional.empty() : Optional.of("Open it again to change it."))
                .beforeArchive(r -> { if (!r.is("state", "CANCELLED")) throw Problem.conflict("Cancel this job first."); })
                .action(new Action("charge", "Charge the hours", Money.CHARGE, true, r -> r.is("state", "PLANNED"), this::charge))
                .action(new Action("cancel", "Cancel job", OPERATOR_JOB + ".edit", true, r -> r.is("state", "PLANNED"), r -> set(r.id(), Map.of("state", "CANCELLED"), "cancelled")))
                .action(new Action("again", "Open again", OPERATOR_JOB + ".edit", true, r -> !r.is("state", "PLANNED"), this::again));
    }

    private void set(UUID id, Map<String, Object> values, String what) { records.getObject().set(OPERATOR_JOB, id, values, what); }

    private void check(Draft d) {
        for (var f : List.of("leastHours", "hours")) if (d.number(f) != null && (d.number(f).signum() <= 0 || d.number(f).compareTo(BigDecimal.valueOf(10_000)) > 0)) d.problem(f, "Enter more than 0, or leave it empty.");
        if (d.number("hourPrice") != null && d.number("hourPrice").signum() < 0) d.problem("hourPrice", "This cannot be below zero.");
        if (d.date("startsOn") == null || d.date("endsOn") == null || d.link("contractId") == null || d.link("personId") == null) return;
        if (d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        if (!d.isNew() && !d.link("contractId").equals(d.before().link("contractId"))) d.problem("contractId", "A job stays with its rental. Make a new one.");
        var c = db.fetchSingle("SELECT number, start_date, end_date, state FROM rental.contract WHERE id = ?::uuid", d.link("contractId"));
        if (List.of("CLOSED", "CANCELLED").contains(c.get(3, String.class))) d.problem("contractId", "This rental is over.");
        if (d.date("startsOn").isBefore(c.get(1, java.time.LocalDate.class)) || d.date("endsOn").isAfter(c.get(2, java.time.LocalDate.class)))
            d.problem("startsOn", "The rental is from " + companies.get().date(c.get(1, java.time.LocalDate.class)) + " to " + companies.get().date(c.get(2, java.time.LocalDate.class)) + ".");
        d.set("name", db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", d.link("personId")).get(0) + ", " + c.get(0));
        d.set("ownerId", d.link("personId"));
        taken(d.link("personId"), d.isNew() ? null : d.before().id(), d.date("startsOn"), d.date("endsOn")).ifPresent(p -> d.problem("personId", p));
    }

    /** Nobody can be at two places. Two people who plan at once wait for each other. */
    private Optional<String> taken(UUID person, UUID self, java.time.LocalDate from, java.time.LocalDate to) {
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('rental operator ' || ?::text, 0))", person);
        var other = db.fetchOne("SELECT name, starts_on, ends_on FROM rental.operator_job WHERE person_id = ?::uuid AND id IS DISTINCT FROM ?::uuid AND state <> 'CANCELLED' AND archived_at IS NULL AND starts_on <= ?::date AND ends_on >= ?::date ORDER BY starts_on LIMIT 1", person, self, to, from);
        return other == null ? Optional.empty() : Optional.of("They go along with another rental then: " + other.get(0) + ", from " + companies.get().date(other.get(1, java.time.LocalDate.class)) + " to " + companies.get().date(other.get(2, java.time.LocalDate.class)) + ".");
    }

    private void saved(Rec r) {
        // Told again only when the person or the days changed.
        if (db.fetchOne("INSERT INTO rental.operator_told (company_id, job_id, person_id, starts_on, ends_on) VALUES (?::uuid, ?::uuid, ?::uuid, ?::date, ?::date) ON CONFLICT DO NOTHING RETURNING id", Actor.current().requireCompany(), r.id(), r.link("personId"), r.date("startsOn"), r.date("endsOn")) == null) return;
        notifications.send(Notifications.Kind.ALERT, List.of(r.link("personId")), "You go along with a rental from " + companies.get().date(r.date("startsOn")) + " to " + companies.get().date(r.date("endsOn")) + ": " + r.text("name"), OPERATOR_JOB, r.id());
    }

    private void charge(Rec r) {
        var contract = records.getObject().lock(CONTRACT, r.link("contractId"));
        if (List.of("CLOSED", "CANCELLED", "QUOTE", "WAITING").contains(contract.text("state"))) throw Problem.conflict("Hours can be charged between the reservation and the closing of the rental.");
        if (r.number("hours") == null) throw Problem.conflict("Enter the hours worked first.");
        var least = r.number("leastHours");
        var hours = least == null ? r.number("hours") : r.number("hours").max(least);
        var amount = hours.multiply(r.number("hourPrice")).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
        if (amount.signum() == 0) throw Problem.conflict("There is nothing to charge with a price of 0. Leave this job as it is, or cancel it.");
        var text = hours.stripTrailingZeros().toPlainString() + " hours at " + companies.get().money(r.number("hourPrice"));
        var id = charges.getObject().row(contract.id(), null, null, null, "OPERATOR", "Operator, " + companies.get().date(r.date("startsOn")), null, null, 1, amount, List.of(new Charges.Step(text, 1, amount, amount)),
                hours.compareTo(r.number("hours")) > 0 ? "At least " + hours.stripTrailingZeros().toPlainString() + " hours were agreed." : null, r.link("taxGroupId"), null);
        var values = new HashMap<String, Object>(Map.of("state", "CHARGED"));
        db.execute("UPDATE rental.operator_job SET charge_id = ?::uuid WHERE id = ?::uuid", id, r.id());
        set(r.id(), values, "charged " + companies.get().money(amount));
    }

    private void again(Rec r) {
        if (r.is("state", "CHARGED")) {
            Actor.current().require(Money.CHARGE);
            if (records.getObject().lock(CONTRACT, r.link("contractId")).is("state", "CLOSED")) throw Problem.conflict("This contract is closed.");
            charges.getObject().undo(db.fetchSingle("SELECT charge_id FROM rental.operator_job WHERE id = ?::uuid", r.id()).get(0, UUID.class), "The job was opened again");
        } else {
            if (List.of("CLOSED", "CANCELLED").contains(records.getObject().get(CONTRACT, r.link("contractId")).text("state"))) throw Problem.conflict("This rental is over.");
            taken(r.link("personId"), r.id(), r.date("startsOn"), r.date("endsOn")).ifPresent(p -> { throw Problem.conflict(p); });
        }
        set(r.id(), Map.of("state", "PLANNED"), "opened again");
    }

    /** The rental does not happen, so nobody has to go. */
    void cancelled(UUID contract) {
        for (var r : db.fetch("SELECT id, person_id, name FROM rental.operator_job WHERE contract_id = ?::uuid AND state <> 'CANCELLED' AND archived_at IS NULL ORDER BY id FOR UPDATE", contract)) {
            set(r.get(0, UUID.class), Map.of("state", "CANCELLED"), "the rental was cancelled");
            notifications.send(Notifications.Kind.ALERT, List.of(r.get(1, UUID.class)), "The rental was cancelled, so you do not go along: " + r.get(2), OPERATOR_JOB, r.get(0, UUID.class));
        }
    }

    /** Hours that were forgotten would never be paid. */
    void checkDone(UUID contract) {
        var open = db.fetchOne("SELECT name FROM rental.operator_job WHERE contract_id = ?::uuid AND state = 'PLANNED' AND hour_price > 0 AND archived_at IS NULL LIMIT 1", contract);
        if (open != null) throw Problem.conflict("Charge or cancel the job of the operator first: " + open.get(0));
    }
}
