package com.modulyard.accounting.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Emails customers about overdue invoices, on the days the company chose. */
@Component
class Reminders implements Daily {

    private final DSLContext db;
    private final Jobs jobs;
    private final Company.Current companies;

    private final InvoiceMail mail;

    Reminders(DSLContext db, Jobs jobs, Company.Current companies, InvoiceMail mail) {
        this.mail = mail;
        this.db = db;
        this.jobs = jobs;
        this.companies = companies;
    }

    @Override
    public void run(LocalDate today) {
        var company = companies.get();
        // After a few days offline only the latest reminder is sent, never several at once.
        var due = db.fetch("""
                SELECT o.id, o.number, o.due_on, (SELECT sum(p.amount) FROM accounting.parts_of(o) p WHERE p.due_on <= ?::date), c.name, c.email, max(d.day), o.source_id
                  FROM accounting.open_item o JOIN contacts.contact c ON c.id = o.contact_id CROSS JOIN accounting.settings s CROSS JOIN LATERAL unnest(s.reminder_days) AS d(day)
                 WHERE o.side = 'CUSTOMER' AND o.owed AND o.balance > 0 AND o.source_type = 'accounting.invoice' AND c.email IS NOT NULL AND ?::date - o.due_on >= d.day
                 GROUP BY o.id, c.id
                HAVING NOT EXISTS (SELECT 1 FROM accounting.reminder r WHERE r.open_item_id = o.id AND r.days >= max(d.day)) ORDER BY o.id
                """, today, today);
        for (var o : due) {
            db.execute("INSERT INTO accounting.reminder (company_id, open_item_id, days) VALUES (?::uuid, ?::uuid, ?)", Actor.current().requireCompany(), o.get(0, UUID.class), o.get(6, Integer.class));
            jobs.add(Email.KIND, new Email(o.get(5, String.class), "Reminder: " + o.get(1, String.class) + " from " + company.name(), """
                    Hello %s,

                    %s was due on %s, and %s %s is still open.

                    See it%s here:
                    %s

                    If you have already paid, thank you, and please ignore this email.

                    %s
                    %s
                    """.formatted(o.get(4), o.get(1), company.date(o.get(2, LocalDate.class)), company.currencyCode(), company.money(o.get(3, BigDecimal.class)), mail.online() ? ", and pay it online," : "", mail.link(o.get(7, UUID.class)), company.name(),
                    company.printDetails() == null ? "" : company.printDetails())));
        }
    }
}
