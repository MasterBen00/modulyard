package com.modulyard.website.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import java.time.LocalDate;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Counts visits without cookies and without keeping who came. */
@Component
class Visits implements Daily {

    /** The row that counts each visitor of the whole website once a day. */
    static final String ALL = "*";
    private static final Pattern ROBOT = Pattern.compile("(?i)bot|crawl|spider|slurp|preview|monitor|curl|wget|python|headless|lighthouse");

    /** The rows that count one page on one day, so visitors do not wait for each other. */
    private static final int PARTS = 16;

    private final DSLContext db;
    private final Company.Current companies;

    Visits(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    /** Stands for one visitor on one day, or null for a program. */
    byte[] word(String address, String browser) {
        if (browser == null || browser.isBlank() || ROBOT.matcher(browser).find()) return null;
        var salt = db.fetchSingle("SELECT salt::text FROM website.site WHERE company_id = platform.current_company()").get(0, String.class);
        // The day is part of it, so nobody can be followed from one day to the next.
        return Tokens.hash(salt + " " + companies.get().today() + " " + address + " " + browser);
    }

    void count(String path, byte[] word) {
        if (word == null) return;
        var today = companies.get().today();
        for (var place : new String[] {path.isEmpty() ? "/" : path, ALL}) {
            int fresh = db.execute("INSERT INTO website.visitor (company_id, day, path, word) VALUES (?::uuid, ?::date, ?, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), today, place, word);
            db.execute("INSERT INTO website.visit (company_id, day, path, part, visits, visitors) VALUES (?::uuid, ?::date, ?, ?, 1, ?) ON CONFLICT (company_id, day, path, part) DO UPDATE SET visits = visit.visits + 1, visitors = visit.visitors + excluded.visitors",
                    Actor.current().requireCompany(), today, place, Math.floorMod(word[0], PARTS), fresh);
        }
    }

    @Override
    public void run(LocalDate today) {
        db.execute("DELETE FROM website.visitor WHERE day < ?::date", today);
        db.execute("DELETE FROM website.sign_in WHERE ends_at < now()");
        db.execute("DELETE FROM website.customer_session WHERE ends_at < now()");
        // What somebody typed into a basket they left is not kept for ever.
        db.execute("DELETE FROM website.cart WHERE updated_at < now() - interval '90 days'");
    }
}
