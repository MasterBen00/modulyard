package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Company;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.records.Rec;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Sends an invoice as a link. The customer sees it, saves it as PDF, and can pay it there when a payment service is connected. */
@Component
class InvoiceMail {

    private static final Duration TIME = Duration.ofDays(365);

    private final DSLContext db;
    private final OpenLinks links;
    private final ObjectProvider<Online> online;
    private final Company.Current companies;

    InvoiceMail(DSLContext db, OpenLinks links, ObjectProvider<Online> online, Company.Current companies) {
        this.db = db;
        this.links = links;
        this.online = online;
        this.companies = companies;
    }

    boolean online() { return online.getObject().ready(); }

    /** Addresses in emails that were sent before keep working. */
    String link(UUID invoice) { return links.another(Accounting.INVOICE, invoice, TIME); }

    void send(Rec invoice) {
        var to = db.fetchSingle("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", invoice.get("contactId"));
        var company = companies.get();
        var kind = invoice.text("kind").equals("CREDIT") ? "credit note" : invoice.text("kind").equals("DEBIT") ? "debit note" : "invoice";
        boolean open = online.getObject().owed(invoice) != null || invoice.is("state", "OPEN") && !kind.equals("credit note");
        var total = invoice.get("currency") == null ? company.currencyCode() + " " + company.money(invoice.number("total")) : invoice.text("currency") + " " + company.money(invoice.number("foreignTotal"), invoice.text("currency"));
        var text = "Hello " + to.get(0) + ",\n\nHere is our " + kind + " " + invoice.text("number") + " of " + company.date(invoice.date("date")) + " for " + total + "."
                + (open && invoice.get("dueOn") != null ? " Please pay it by " + company.date((LocalDate) invoice.get("dueOn")) + "." : "") + (online.getObject().owed(invoice) != null && online() ? " You can pay it online on the page below." : "");
        links.send(Accounting.INVOICE, invoice.id(), TIME, to.get(1, String.class), Character.toUpperCase(kind.charAt(0)) + kind.substring(1) + " " + invoice.text("number") + " from " + company.name(), text);
    }
}
