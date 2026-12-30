package com.modulyard.delivery.internal;

import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.delivery.Delivery;
import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Goods that arrived broken, late or not at all, and what the customer gets for it. */
@Configuration
class Claims {

    private static final String EDIT = Delivery.CLAIM + ".edit";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Jobs jobs;

    Claims(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Jobs jobs) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.jobs = jobs;
    }

    @Bean
    RecordType deliveryClaim() {
        return new RecordType(Delivery.CLAIM, "Damage claim", "Damage claims", "delivery.claim", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("jobId", "Delivery", Delivery.JOB).asRequired(),
                Field.choice("kind", "What happened", "DAMAGED", "Broken", "LOST", "Lost", "MISSING", "Something is missing", "LATE", "Too late").asRequired().startingWith("DAMAGED"), Field.choice("state", "State", "OPEN", "To decide", "ACCEPTED", "Accepted", "REFUSED", "Refused", "PAID", "Paid").asReadOnly(),
                Field.of("cameOn", "Came in on", Kind.DATE).asRequired().startingWith("TODAY"), Field.of("story", "What the customer says", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.of("asked", "The customer asks for", Kind.MONEY).hiddenInList(),
                Field.choice("cause", "Where it went wrong", "UNKNOWN", "Not known yet", "DRIVER", "On the road", "PACKING", "Packing", "CUSTOMER", "At the customer", "OTHER", "Something else").asRequired().startingWith("UNKNOWN"),
                Field.of("agreed", "We pay", Kind.MONEY), Field.of("answer", "Our answer to the customer", Kind.LONG_TEXT).hiddenInList(), Field.of("decidedOn", "Decided on", Kind.DATE).asReadOnly().hiddenInList(),
                Field.link("entryId", "Accounting entry", Accounting.ENTRY).asReadOnly().hiddenInList())
                .sortedBy("-cameOn").beforeSave(this::check).lockedWhen(r -> r.is("state", "OPEN") ? Optional.empty() : Optional.of("This claim is decided."))
                .beforeArchive(r -> { if (r.is("state", "ACCEPTED")) throw Problem.conflict("Pay this claim first."); })
                .action(new Action("accept", "Accept", EDIT, true, r -> r.is("state", "OPEN"), r -> decide(r, true)))
                .action(new Action("refuse", "Refuse", EDIT, true, r -> r.is("state", "OPEN"), r -> decide(r, false)))
                .action(new Action("paid", "It is paid", EDIT, true, r -> r.is("state", "ACCEPTED") && !inBooks(r),
                        r -> records.getObject().set(Delivery.CLAIM, r.id(), Map.of("state", "PAID"), "paid")))
                .action(new Action("again", "Decide again", EDIT, true, r -> r.is("state", "ACCEPTED") || r.is("state", "REFUSED"), r -> {
                    var values = new java.util.HashMap<String, Object>(Map.of("state", "OPEN"));
                    values.put("decidedOn", null);
                    records.getObject().set(Delivery.CLAIM, r.id(), values, "opened again");
                }));
    }

    private boolean inBooks(Rec claim) {
        var merchant = db.fetchSingle("SELECT merchant_id FROM delivery.job WHERE id = ?::uuid", claim.link("jobId")).get(0, java.util.UUID.class);
        return CourierAccounts.inBooks(db, merchant);
    }

    private void check(Draft d) {
        for (var key : List.of("asked", "agreed")) if (d.number(key) != null && d.number(key).signum() < 0) d.problem(key, "This cannot be below zero.");
        if (d.isNew() && d.problems().isEmpty()) {
            d.set("state", "OPEN");
            d.set("number", numbers.next("DMG", companies.get().today()));
        }
    }

    private void decide(Rec r, boolean yes) {
        if (yes && (r.number("agreed") == null || r.number("agreed").signum() == 0)) throw Problem.conflict("Enter first how much we pay.");
        if (yes && r.number("agreed").stripTrailingZeros().scale() > Company.decimals(companies.get().currencyCode()))
            throw Problem.invalidField("agreed", "Enter the amount in the company currency, including its usual decimal places.");
        if (!yes && r.text("answer") == null) throw Problem.conflict("Write an answer first, so the customer knows why.");
        var to = db.fetchSingle("SELECT coalesce(j.email, c.email), j.recipient, j.number FROM delivery.job j LEFT JOIN contacts.contact c ON c.id = j.contact_id WHERE j.id = ?::uuid", r.link("jobId"));
        if (to.get(0) != null) jobs.add(Email.KIND, new Email(to.get(0, String.class), "Your claim " + r.text("number"), "Hello " + to.get(1) + ",\n\n" + (yes ? "We accept your claim about delivery " + to.get(2) + ". You get " + companies.get().money(r.number("agreed")) + "." : "We cannot accept your claim about delivery " + to.get(2) + ".")
                + (r.text("answer") == null ? "" : "\n\n" + r.text("answer")) + "\n\n" + companies.get().name()));
        records.getObject().set(Delivery.CLAIM, r.id(), Map.of("state", yes ? "ACCEPTED" : "REFUSED", "decidedOn", companies.get().today()), (yes ? "accepted" : "refused") + (to.get(0) == null ? ", but there is no email address. Tell the customer" : ", and the customer was told by mail"));
    }

    @Bean
    Report deliveryClaims() {
        return new Report("delivery.claims", "Damage claims", "Claims that came in on these days, by what went wrong and where.", DeliveryTypes.REPORTS, List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
            var sheet = sheet(text("What happened"), text("Where it went wrong"), number("Claims"), number("To decide"), number("Refused"), money("Customers asked for"), money("We pay"));
            BigDecimal count = BigDecimal.ZERO, asked = BigDecimal.ZERO, agreed = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT kind, cause, count(*), count(*) FILTER (WHERE state = 'OPEN'), count(*) FILTER (WHERE state = 'REFUSED'), coalesce(sum(asked), 0), coalesce(sum(agreed) FILTER (WHERE state IN ('ACCEPTED', 'PAID')), 0)
                      FROM delivery.claim WHERE archived_at IS NULL AND came_on BETWEEN ?::date AND ?::date GROUP BY kind, cause ORDER BY 3 DESC, 1, 2""", a.date("from"), a.date("to"))) {
                sheet.row(0, null, switch (r.get(0, String.class)) { case "DAMAGED" -> "Broken"; case "LOST" -> "Lost"; case "MISSING" -> "Something is missing"; default -> "Too late"; },
                        switch (r.get(1, String.class)) { case "DRIVER" -> "On the road"; case "PACKING" -> "Packing"; case "CUSTOMER" -> "At the customer"; case "OTHER" -> "Something else"; default -> "Not known yet"; },
                        r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class));
                count = count.add(r.get(2, BigDecimal.class));
                asked = asked.add(r.get(5, BigDecimal.class));
                agreed = agreed.add(r.get(6, BigDecimal.class));
            }
            return sheet.total("Total", null, count, null, null, asked, agreed).done();
        });
    }
}
