package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.contacts.PortalPart;
import com.modulyard.platform.Company;
import com.modulyard.platform.OpenDocument;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Invoices for customers and bills of suppliers, as they see them after signing in. */
@Configuration
class PortalMoney {

    @Bean
    OpenDocument openInvoice(Online online, Company.Current companies) {
        return new OpenDocument(Accounting.INVOICE, r -> List.of(), List.of(), new OpenDocument.Pay(r -> online.owed(r) == null || !online.ready() ? null : companies.get().currencyCode() + " " + companies.get().money(online.owed(r)), online::payInvoice));
    }

    @Bean PortalPart portalInvoices(DSLContext db, Company.Current companies) { return new Papers(db, companies, new PortalPart.About("invoices", "Invoices", "accounting", 30), "invoice"); }
    @Bean PortalPart portalBills(DSLContext db, Company.Current companies) { return new Papers(db, companies, new PortalPart.About("bills", "Bills you sent us", "accounting", 70), "bill"); }

    private record Papers(DSLContext db, Company.Current companies, About about, String table) implements PortalPart {
        @Override
        public List<Item> items(UUID contact) {
            boolean invoice = table.equals("invoice");
            var company = companies.get();
            var today = company.today();
            return db.resultQuery("SELECT id, number, kind, date, due_on, total, balance, reference FROM accounting." + table + " WHERE contact_id = ?::uuid AND state IN ('OPEN', 'PAID') AND archived_at IS NULL ORDER BY date DESC, id DESC LIMIT 100", contact).fetch(r -> {
                var due = r.get(4, LocalDate.class);
                var left = r.get(6, BigDecimal.class);
                boolean credit = r.get(2, String.class).equals("CREDIT"), open = left.signum() != 0;
                var state = credit ? open ? "Credit of " + company.money(left.abs()) + " left" : "Used" : !open ? "Paid" : left.compareTo(r.get(5, BigDecimal.class)) == 0 ? invoice ? "To pay" : "Not paid yet" : company.money(left) + " left to pay";
                var words = !open || credit || due == null ? List.<String>of() : List.of((due.isBefore(today) ? invoice ? "Was due on " : "Late, was due on " : "Due on ") + company.date(due));
                var own = r.get(7, String.class);
                return new Item(r.get(0, UUID.class), (credit ? "Credit note " : "") + (invoice || own == null ? r.get(1, String.class) : own), r.get(3, LocalDate.class), company.currencyCode() + " " + company.money(r.get(5, BigDecimal.class)), state,
                        invoice && open && !credit && due != null && due.isBefore(today), words, invoice ? Accounting.INVOICE : null, List.of());
            });
        }
    }
}
