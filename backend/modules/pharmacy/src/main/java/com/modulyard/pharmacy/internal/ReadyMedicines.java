package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.FILL;

import com.modulyard.accounting.RunningBills;
import com.modulyard.catalogue.Collecting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Lets the till hand out medicines that lie ready, and take the money for them. It names no medicine, and controlled ones stay with the pharmacist. */
@Component
class ReadyMedicines implements Collecting {

    private final DSLContext db;
    private final ObjectProvider<Counter> counter;
    private final ObjectProvider<Records> records;
    private final RunningBills bills;
    private final Company.Current companies;

    ReadyMedicines(DSLContext db, ObjectProvider<Counter> counter, ObjectProvider<Records> records, RunningBills bills, Company.Current companies) {
        this.db = db;
        this.counter = counter;
        this.records = records;
        this.bills = bills;
        this.companies = companies;
    }

    @Override public String type() { return FILL; }

    private Order view(Rec f) {
        var c = db.fetchSingle("SELECT name, phone FROM contacts.contact WHERE id = ?::uuid", f.link("contactId"));
        int packs = f.lines("lines").size();
        return new Order(f.id(), FILL, f.text("number"), c.get(0, String.class), c.get(1, String.class), f.date("date"), f.date("date"), f.number("patientPays"), counter.getObject().toPay(f).max(java.math.BigDecimal.ZERO), List.of(packs == 1 ? "One medicine" : packs + " medicines"), "Ask the pharmacist to explain it", null);
    }

    @Override
    public List<Order> waiting(String text) {
        if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND 'pharmacy' = ANY(modules_off) LIMIT 1") != null) return List.of();
        var like = "%" + text.strip().replaceAll("([\\\\%_])", "\\\\$1") + "%";
        return Actor.withModuleRights(() -> db.fetch("""
                SELECT f.id FROM pharmacy.fill f JOIN contacts.contact c ON c.id = f.contact_id WHERE f.state = 'READY' AND f.archived_at IS NULL AND (f.number ILIKE ? OR c.name ILIKE ? OR c.phone ILIKE ?)
                   AND NOT EXISTS (SELECT 1 FROM pharmacy.fill_line l JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE l.parent_id = f.id AND m.controlled) ORDER BY f.checked_at, f.id LIMIT 50""", like, like, like).map(r -> view(records.getObject().get(FILL, r.get(0, UUID.class)))));
    }

    @Override
    public Order need(UUID id) {
        return Actor.withModuleRights(() -> {
            var f = counter.getObject().hold(FILL, id);
            if (!f.is("state", "READY")) throw Problem.conflict(f.is("state", "GIVEN") ? "This was handed out already." : "This does not lie ready.");
            if (counter.getObject().controlled(f)) throw Problem.conflict("The pharmacist hands this out.");
            return view(f);
        });
    }

    @Override
    public void collected(UUID id, UUID account, String method) {
        Actor.withModuleRights(() -> {
            var f = counter.getObject().hold(FILL, id);
            var open = counter.getObject().toPay(f);
            if (account != null && open.signum() > 0) bills.pay(FILL, f, new RunningBills.Pay(open, account, method, f.text("number"), companies.get().today(), null));
            var name = db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", f.link("contactId")).get(0, String.class);
            counter.getObject().give(counter.getObject().hold(FILL, id), new Counter.Give(name + ", at the till", null, true, false, null));
            return null;
        });
    }
}
