package com.modulyard.purchasing.internal;

import static com.modulyard.purchasing.Purchasing.SUPPLIER_PAPER;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Papers of suppliers. A needed one that is missing, refused or too old stops new orders. */
@Configuration
class SupplierPapers implements Daily {

    static final String DECIDE = SUPPLIER_PAPER + ".decide";
    /** So many days before a paper ends the supplier is asked for a new one. */
    static final int AHEAD = 30;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Jobs jobs;

    SupplierPapers(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Jobs jobs) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.jobs = jobs;
    }

    @Bean
    RecordType purchaseSupplierPaper() {
        return new RecordType(SUPPLIER_PAPER, "Supplier paper", "Papers of suppliers", "purchasing.supplier_paper", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("contactId", "Supplier", Contacts.CONTACT).choosingFrom("supplier=true").asRequired(),
                Field.choice("kind", "Kind", "REGISTRATION", "Company registration", "TAX", "Tax paper", "LICENCE", "Licence", "INSURANCE", "Insurance", "QUALITY", "Quality certificate", "BANK", "Proof of the bank account", "CONDUCT", "Signed rules of conduct", "OTHER", "Other").asRequired().startingWith("REGISTRATION"),
                Field.text("paperNumber", "Its number").searchable().hiddenInList(), Field.of("issuedOn", "Issued on", Kind.DATE).hiddenInList(), Field.of("expiresOn", "Counts until, empty without an end", Kind.DATE),
                Field.of("needed", "No orders without it", Kind.YES_NO), Field.choice("state", "State", "WAITING", "To check", "ACCEPTED", "Accepted", "REFUSED", "Refused").asReadOnly(),
                Field.link("decidedBy", "Checked by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("decidedOn", "Checked on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("expiresOn").beforeSave(this::check)
                .action(new Action("accept", "Accept", DECIDE, false, r -> !r.is("state", "ACCEPTED"), r -> decide(r, "ACCEPTED")))
                .action(new Action("refuse", "Refuse", DECIDE, true, r -> !r.is("state", "REFUSED"), r -> decide(r, "REFUSED")));
    }

    private void check(Draft d) {
        if (d.date("issuedOn") != null && d.date("expiresOn") != null && d.date("expiresOn").isBefore(d.date("issuedOn"))) d.problem("expiresOn", "This is before the day it was issued.");
        if (d.isNew()) {
            d.set("state", "WAITING");
            return;
        }
        // What somebody checked is no longer the same paper.
        if (!d.text("state").equals("WAITING") && Objects.equals(d.text("state"), d.before().text("state")) && List.of("contactId", "kind", "paperNumber", "issuedOn", "expiresOn").stream().anyMatch(f -> !Objects.equals(d.get(f), d.before().get(f)))) {
            d.set("state", "WAITING");
            d.set("decidedBy", null);
            d.set("decidedOn", null);
        }
    }

    private void decide(Rec r, String state) {
        var today = companies.get().today();
        if (state.equals("ACCEPTED") && r.date("expiresOn") != null && r.date("expiresOn").isBefore(today)) throw Problem.conflict("This paper has ended already.");
        var values = new HashMap<String, Object>(Map.of("state", state, "decidedOn", today));
        values.put("decidedBy", Actor.current().userId());
        records.getObject().set(SUPPLIER_PAPER, r.id(), values, state.equals("ACCEPTED") ? "accepted" : "refused");
    }

    /** Stops an order when a needed paper of this supplier does not count today. A newer accepted one of the same kind is enough. */
    void mayOrder(UUID supplier) {
        var today = companies.get().today();
        var missing = db.fetch("""
                SELECT DISTINCT p.name FROM purchasing.supplier_paper p WHERE p.contact_id = ?::uuid AND p.needed AND p.archived_at IS NULL
                   AND NOT EXISTS (SELECT 1 FROM purchasing.supplier_paper o WHERE o.contact_id = p.contact_id AND o.kind = p.kind AND (o.kind <> 'OTHER' OR o.id = p.id) AND o.archived_at IS NULL AND o.state = 'ACCEPTED' AND (o.expires_on IS NULL OR o.expires_on >= ?::date))
                 ORDER BY p.name LIMIT 5""", supplier, today).getValues(0, String.class);
        if (!missing.isEmpty()) throw Problem.conflict("This supplier has to show first: " + String.join(", ", missing) + ". See Papers of suppliers.");
    }

    /** Asks the supplier once for each end date. */
    @Override
    public void run(LocalDate today) {
        var company = companies.get();
        for (var r : db.fetch("""
                UPDATE purchasing.supplier_paper p SET asked_for = p.expires_on FROM contacts.contact c
                 WHERE c.id = p.contact_id AND c.email IS NOT NULL AND c.archived_at IS NULL AND p.archived_at IS NULL AND p.state = 'ACCEPTED' AND p.expires_on BETWEEN ?::date AND ?::date + ?::int AND p.asked_for IS DISTINCT FROM p.expires_on
                   AND NOT EXISTS (SELECT 1 FROM purchasing.supplier_paper n WHERE n.contact_id = p.contact_id AND n.kind = p.kind AND n.id <> p.id AND n.archived_at IS NULL AND n.state <> 'REFUSED' AND (n.expires_on IS NULL OR n.expires_on > p.expires_on))
                RETURNING c.email, c.name, p.name, p.expires_on""", today, today, AHEAD))
            jobs.add(Email.KIND, new Email(r.get(0, String.class), "Please send us a new paper: " + r.get(2), "Hello " + r.get(1) + ",\n\nYour paper “" + r.get(2) + "” counts until " + company.date(r.get(3, LocalDate.class)) + ". Please send us the new one before that day.\n\n" + company.name()));
    }
}
