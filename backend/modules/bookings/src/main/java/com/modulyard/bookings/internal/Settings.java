package com.modulyard.bookings.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** How bookings work in this company. Without a saved row the usual values count. */
@Component
class Settings {

    record Values(String code, boolean pageOn, String title, String intro, String emailNote, int holdMinutes, int remindHours, int offerHours, String meetingUrl, Boolean textCustomers) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final String webUrl;

    Settings(DSLContext db, Company.Current companies, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.companies = companies;
        this.webUrl = webUrl;
    }

    Values get() {
        var row = db.fetchOne("SELECT code, page_on, title, intro, email_note, hold_minutes, remind_hours, offer_hours, meeting_url, text_customers FROM bookings.settings");
        return row == null ? new Values(null, false, "Book a time with " + companies.get().name(), null, null, 10, 24, 12, null, false)
                : new Values(row.get(0, String.class), row.get(1, Boolean.class), row.get(2, String.class), row.get(3, String.class), row.get(4, String.class), row.get(5, Integer.class), row.get(6, Integer.class), row.get(7, Integer.class), row.get(8, String.class), row.get(9, Boolean.class));
    }

    /** The code in the page's address stays the same once it is made. */
    void save(Values v) {
        db.execute("""
                INSERT INTO bookings.settings (company_id, code, page_on, title, intro, email_note, hold_minutes, remind_hours, offer_hours, meeting_url, text_customers) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET text_customers = excluded.text_customers, meeting_url = excluded.meeting_url, page_on = excluded.page_on, title = excluded.title, intro = excluded.intro, email_note = excluded.email_note, hold_minutes = excluded.hold_minutes, remind_hours = excluded.remind_hours, offer_hours = excluded.offer_hours""",
                Actor.current().requireCompany(), Tokens.make(), v.pageOn(), v.title(), v.intro(), v.emailNote(), v.holdMinutes(), v.remindHours(), v.offerHours(), v.meetingUrl(), Boolean.TRUE.equals(v.textCustomers()));
    }

    /** The booking page, or null when it was never switched on. */
    String page() {
        var code = get().code();
        return code == null ? null : webUrl + "/open/bookings/page/" + code;
    }

    void zone(UUID branch, String zone) {
        if (zone == null || zone.isBlank()) db.execute("DELETE FROM bookings.branch_zone WHERE branch_id = ?::uuid", branch);
        else db.execute("INSERT INTO bookings.branch_zone (company_id, branch_id, time_zone) VALUES (?::uuid, ?::uuid, ?) ON CONFLICT (company_id, branch_id) DO UPDATE SET time_zone = excluded.time_zone", Actor.current().requireCompany(), branch, zone);
    }
}
