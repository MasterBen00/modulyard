package com.modulyard.learning.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** How learning works in this company. Without a saved row the usual values count. */
@Component
class Settings {

    /** @param remindBefore days before the due date, or 0 for no reminder; @param remindAfter days after it, or 0 */
    record Values(String code, boolean pageOn, String title, String intro, int remindBefore, int remindAfter, boolean points) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final String webUrl;

    Settings(DSLContext db, Company.Current companies, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.companies = companies;
        this.webUrl = webUrl;
    }

    Values get() {
        var row = db.fetchOne("SELECT code, page_on, title, intro, remind_before, remind_after, points FROM learning.settings");
        return row == null ? new Values(null, false, "Courses of " + companies.get().name(), null, 3, 1, false)
                : new Values(row.get(0, String.class), row.get(1, Boolean.class), row.get(2, String.class), row.get(3, String.class), row.get(4, Integer.class), row.get(5, Integer.class), row.get(6, Boolean.class));
    }

    /** The code in the page's address stays the same once it is made. */
    void save(Values v) {
        db.execute("""
                INSERT INTO learning.settings (company_id, code, page_on, title, intro, remind_before, remind_after, points) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET page_on = excluded.page_on, title = excluded.title, intro = excluded.intro, remind_before = excluded.remind_before, remind_after = excluded.remind_after, points = excluded.points""",
                Actor.current().requireCompany(), Tokens.make(), v.pageOn(), v.title(), v.intro(), v.remindBefore(), v.remindAfter(), v.points());
    }

    /** The page where everybody can register, or null when it was never switched on. */
    String page() {
        var code = get().code();
        return code == null ? null : webUrl + "/open/learning/courses/" + code;
    }

    /** Whether this company uses the module. Public pages are gone when it does not. */
    boolean off() { return db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'learning' = ANY(modules_off) LIMIT 1") == null; }
}
