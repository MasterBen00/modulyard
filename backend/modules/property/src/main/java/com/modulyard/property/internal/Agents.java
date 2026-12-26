package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.contacts.Contacts;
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
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Agents who find tenants, and what they get for it. It ends in a draft bill, which somebody checks and posts. */
@Configuration
class Agents {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Agents(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    @Bean
    RecordType propertyAgentFee() {
        return new RecordType(AGENT_FEE, "Agent's commission", "Agents' commission", "property.agent_fee", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Agent", Contacts.CONTACT).asRequired(), Field.link("leaseId", "Lease they brought", LEASE).asRequired(),
                Field.choice("basis", "They get", "MONTHS", "Months of rent", "PERCENT", "Percent of one year's rent", "FIXED", "A fixed amount").asRequired().startingWith("MONTHS"), Field.of("value", "How many months, percent, or how much", Kind.DECIMAL).asRequired().startingWith("1"), Field.of("amount", "Commission", Kind.MONEY).asReadOnly(),
                Field.choice("state", "State", "OPEN", "Not billed", "BILLED", "Bill made").asReadOnly(), Field.link("billId", "Bill", Accounting.BILL).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList()).sortedBy("-createdAt").beforeSave(this::check)
                .lockedWhen(r -> r.is("state", "BILLED") ? Optional.of("The bill for it is made.") : Optional.empty())
                .action(new Action("bill", "Start a bill", Money.PAY, true, r -> r.is("state", "OPEN") && !r.archived(), this::bill));
    }

    private void check(Draft d) {
        if (d.isNew()) d.set("state", "OPEN");
        if (d.number("value") != null && d.number("value").signum() <= 0) d.problem("value", "Enter more than 0.");
        if (!d.problems().isEmpty() || d.link("contactId") == null || d.link("leaseId") == null || d.text("basis") == null || d.number("value") == null) return;
        var lease = db.fetchSingle("SELECT number, rent, months::int, state FROM property.lease WHERE id = ?::uuid", d.link("leaseId"));
        if (lease.get(3).equals("CANCELLED")) d.problem("leaseId", "This lease was cancelled.");
        var rent = lease.get(1, BigDecimal.class);
        var months = BigDecimal.valueOf(lease.get(2, Integer.class));
        var amount = switch (d.text("basis")) {
            case "MONTHS" -> rent.multiply(d.number("value")).divide(months, 6, RoundingMode.HALF_UP);
            case "PERCENT" -> rent.multiply(BigDecimal.valueOf(12)).multiply(d.number("value")).divide(months.multiply(BigDecimal.valueOf(100)), 6, RoundingMode.HALF_UP);
            default -> d.number("value");
        };
        amount = amount.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
        if (amount.signum() <= 0) d.problem("value", "This comes to nothing.");
        d.set("amount", amount);
        d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0) + ", " + lease.get(0));
    }

    private void bill(Rec r) {
        if (!db.fetchSingle("SELECT supplier FROM contacts.contact WHERE id = ?::uuid", r.link("contactId")).get(0, Boolean.class)) throw Problem.conflict("Mark this agent as a supplier on their contact card first.");
        if (db.fetchSingle("SELECT state FROM property.lease WHERE id = ?::uuid", r.link("leaseId")).get(0).equals("DRAFT")) throw Problem.conflict("Start the lease first.");
        var bill = Actor.withModuleRights(() -> records.getObject().make(Accounting.BILL, Map.of("contactId", r.link("contactId"), "date", companies.get().today(), "taxIncluded", true, "reference", r.text("name"), "lines", List.of(Map.of("description", "Commission for lease " + r.text("name"), "quantity", 1, "price", r.number("amount"))))));
        records.getObject().set(AGENT_FEE, r.id(), Map.of("state", "BILLED", "billId", bill), "bill started");
    }
}
