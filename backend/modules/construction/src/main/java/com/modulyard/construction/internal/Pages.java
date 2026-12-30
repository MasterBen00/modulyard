package com.modulyard.construction.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The secret pages for clients, architects and subcontractors, and the emails that lead there. */
@Component
class Pages {

    private final DSLContext db;
    private final Jobs jobs;
    private final Company.Current companies;
    private final ObjectProvider<Notifications> notifications;
    private final String webUrl;

    Pages(DSLContext db, Jobs jobs, Company.Current companies, ObjectProvider<Notifications> notifications, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.jobs = jobs;
        this.companies = companies;
        this.notifications = notifications;
        this.webUrl = webUrl;
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    /** The id of a file that is kept in this field. */
    static java.util.UUID file(com.modulyard.platform.records.Rec r, String field) { return r.get(field) == null ? null : java.util.UUID.fromString(r.get(field).toString()); }
    static String blank(String text) { return text == null || text.isBlank() ? null : text.strip(); }
    BigDecimal round(BigDecimal amount) { return amount.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }
    String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }

    /** The address of the page, made on the first call. */
    String address(String type, UUID id) {
        var company = Actor.current().requireCompany();
        db.execute("INSERT INTO construction.page_key (company_id, record_type, record_id) VALUES (?::uuid, ?, ?::uuid) ON CONFLICT DO NOTHING", company, type, id);
        return webUrl + "/building/" + company + "/" + db.fetchSingle("SELECT key FROM construction.page_key WHERE record_type = ? AND record_id = ?::uuid", type, id).get(0);
    }
    /** The old address stops working at once. */
    String another(String type, UUID id) {
        db.execute("DELETE FROM construction.page_key WHERE record_type = ? AND record_id = ?::uuid", type, id);
        return address(type, id);
    }
    void mail(String type, Rec record, UUID contact, String subject, String text) {
        var to = db.fetchOne("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", contact);
        if (to == null || to.get(1) == null) throw Problem.conflict((to == null ? "Nobody" : to.get(0)) + " has no email address. Add one to the contact first.");
        jobs.add(Email.KIND, new Email(to.get(1, String.class), subject + " (" + record.text("number") + ")", "Hello " + to.get(0) + ",\n\n" + text + "\n\n" + address(type, record.id()) + "\n\n" + companies.get().name()));
    }
    /** A word to whoever looks after this record. */
    void tell(String type, Rec record, String text) {
        var owner = db.fetchSingle("SELECT owner_id FROM " + type + " WHERE id = ?::uuid", record.id()).get(0, UUID.class);
        if (owner != null && !owner.equals(Actor.current().userId())) notifications.getObject().send(Notifications.Kind.ALERT, List.of(owner), text, type, record.id());
    }
}
