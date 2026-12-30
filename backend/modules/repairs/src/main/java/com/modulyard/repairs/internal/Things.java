package com.modulyard.repairs.internal;

import static com.modulyard.repairs.Repairs.*;
import static com.modulyard.repairs.internal.Bench.blank;
import static com.modulyard.repairs.internal.Bench.with;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** What customers own, what we lend, the price list, and the day of the next service. */
@Component
class Things {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Jobs jobs;
    private final Settings settings;
    private final String webUrl;

    Things(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Jobs jobs, Settings settings, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.jobs = jobs;
        this.settings = settings;
        this.webUrl = webUrl;
    }

    void checkKind(Draft d) {
        for (var f : List.of("serviceMonths", "serviceMeter")) if (d.get(f) instanceof Integer n && n < 1) d.problem(f, "Use 1 or more, or leave it empty.");
        if (d.get("warrantyDays") instanceof Integer n && (n < 0 || n > 3650)) d.problem("warrantyDays", "Use 0 to 3650.");
        if (d.get("serviceMeter") != null && "NONE".equals(d.text("meter"))) d.problem("serviceMeter", "Choose what is counted first.");
    }
    void checkFault(Draft d) {
        if (d.get("price") != null && d.number("price").signum() < 0) d.problem("price", "Use 0 or more.");
        for (var f : List.of("minutes", "warrantyDays")) if (d.get(f) instanceof Integer n && n < 0) d.problem(f, "Use 0 or more.");
        var lines = d.lines("parts");
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).get("quantity") instanceof java.math.BigDecimal q && q.signum() <= 0) d.problem("parts." + i + ".quantity", "Enter more than 0.");
            if (lines.get(i).get("price") instanceof java.math.BigDecimal p && p.signum() < 0) d.problem("parts." + i + ".price", "Use 0 or more.");
        }
    }
    void checkDevice(Draft d) {
        d.set("serial", blank(d.text("serial")));
        d.set("plate", blank(d.text("plate")) == null ? null : d.text("plate").strip().toUpperCase());
        if (blank(d.text("name")) == null) {
            var words = new ArrayList<String>();
            for (var f : List.of("brand", "model", "plate")) if (blank(d.text(f)) != null) words.add(d.text(f).strip());
            if (words.isEmpty() && d.link("kindId") != null) words.add(db.fetchSingle("SELECT name FROM repairs.kind WHERE id = ?::uuid", d.link("kindId")).get(0, String.class));
            d.set("name", String.join(" ", words));
        }
        var id = d.isNew() ? null : d.before().id();
        if (d.text("serial") != null) {
            var other = db.fetchOne("SELECT name FROM repairs.device WHERE lower(serial) = lower(?) AND kind_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("serial"), d.link("kindId"), id);
            if (other != null) d.problem("serial", "We know this number already: " + other.get(0) + ".");
        }
        if (d.get("year") instanceof Integer n && (n < 1850 || n > companies.get().today().getYear() + 2)) d.problem("year", "Enter a year such as 2021.");
        if (d.get("boughtOn") != null && d.date("boughtOn").isAfter(companies.get().today())) d.problem("boughtOn", "This day has not come yet.");
        for (var f : List.of("meter", "serviceMeter")) if (d.get(f) instanceof Integer n && n < (f.equals("meter") ? 0 : 1)) d.problem(f, "Use more than 0.");
        if (d.get("meter") != null && (d.isNew() || !d.get("meter").equals(d.before().get("meter")))) d.set("meterOn", companies.get().today());
        if (!d.isNew() && !d.link("contactId").equals(d.before().link("contactId")) && db.fetchOne("SELECT 1 FROM repairs.job WHERE device_id = ?::uuid AND state NOT IN ('RETURNED', 'CANCELLED') AND archived_at IS NULL LIMIT 1", id) != null) d.problem("contactId", "It is here for a repair. Finish that first.");
    }
    void archiveDevice(Rec r) { if (db.fetchOne("SELECT 1 FROM repairs.job WHERE device_id = ?::uuid AND state NOT IN ('RETURNED', 'CANCELLED') AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("It is here for a repair. Finish that first."); }

    // ---- things we lend

    void checkLoan(Draft d) {
        if (d.isNew()) d.setIfEmpty("outOn", companies.get().today());
        if (d.link("loanerId") != null) {
            var l = db.fetchSingle("SELECT name, broken FROM repairs.loaner WHERE id = ?::uuid", d.link("loanerId"));
            d.set("name", l.get(0));
            if (d.isNew() && l.get(1, Boolean.class)) d.problem("loanerId", "This is broken.");
            if (d.isNew() && db.fetchOne("SELECT 1 FROM repairs.loan WHERE loaner_id = ?::uuid AND state = 'OUT' AND archived_at IS NULL LIMIT 1", d.link("loanerId")) != null) d.problem("loanerId", "Somebody has this already.");
        }
        if (d.isNew() && d.link("jobId") != null && Bench.OVER.contains(db.fetchSingle("SELECT state FROM repairs.job WHERE id = ?::uuid", d.link("jobId")).get(0, String.class))) d.problem("jobId", "This repair is over.");
        if (d.get("dueOn") != null && d.date("outOn") != null && d.date("dueOn").isBefore(d.date("outOn"))) d.problem("dueOn", "This is before the first day.");
        if (d.isNew()) d.set("state", "OUT");
    }
    void back(Rec loan, String looked, boolean damaged) {
        if (!loan.is("state", "OUT")) throw Problem.conflict("This came back already.");
        var today = companies.get().today();
        records.getObject().set(LOAN, loan.id(), with("state", "BACK", "backOn", today.isBefore(loan.date("outOn")) ? loan.date("outOn") : today, "backLooked", blank(looked), "damaged", damaged), "came back");
        if (damaged) records.getObject().set(LOANER, loan.link("loanerId"), with("broken", true), "came back damaged");
    }

    // ---- the next service

    /** Writes once for each day that is due, two weeks ahead. */
    void daily(LocalDate today) {
        if (!settings.get().serviceMail()) return;
        for (var r : db.fetch("SELECT d.id, d.name, d.service_on, c.name, c.email, (SELECT s.page_open FROM repairs.settings s) FROM repairs.device d JOIN contacts.contact c ON c.id = d.contact_id WHERE d.archived_at IS NULL AND d.reminders AND c.email IS NOT NULL AND c.archived_at IS NULL AND d.service_on BETWEEN ?::date - 30 AND ?::date + 14 AND d.service_for IS DISTINCT FROM d.service_on"
                + " AND NOT EXISTS (SELECT 1 FROM repairs.job j WHERE j.device_id = d.id AND j.state NOT IN ('RETURNED', 'CANCELLED') AND j.archived_at IS NULL)", today, today)) {
            jobs.add(Email.KIND, new Email(r.get(4, String.class), "Time for a service", "Hello " + r.get(3) + ",\n\nyour " + r.get(1) + " is due for its service on " + companies.get().date(r.get(2, LocalDate.class)) + ". Call us or write to us, and we find a time that suits you."
                    + (Boolean.TRUE.equals(r.get(5)) ? "\n\nYou can also ask for a time here:\n" + webUrl + "/repair/" + com.modulyard.platform.Actor.current().requireCompany() : "") + "\n\n" + companies.get().name()));
            db.execute("UPDATE repairs.device SET service_for = service_on WHERE id = ?::uuid", r.get(0));
        }
    }
    UUID newContact(String name, String email, String phone) {
        var address = blank(email);
        var known = address == null ? null : db.fetchOne("SELECT id FROM contacts.contact WHERE lower(email) = lower(?) AND archived_at IS NULL ORDER BY created_at LIMIT 1", address);
        if (known != null) return known.get(0, UUID.class);
        if (blank(name) == null) throw Problem.invalidField("name", "Enter the name of the customer.");
        return records.getObject().make(Contacts.CONTACT, with("name", name.strip(), "kind", "PERSON", "customer", true, "email", address, "phone", blank(phone)));
    }
}
