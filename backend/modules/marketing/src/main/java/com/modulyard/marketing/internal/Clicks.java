package com.modulyard.marketing.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Sends people on to the address that was stored with a link, and counts people and not programs. */
@Component
class Clicks {

    /** @param head the program asked only whether the page exists */
    record Visit(String address, String program, boolean head) {}

    private static final Pattern PROGRAM = Pattern.compile("bot\\b|crawl|spider|slurp|scan|preview|fetch|monitor|curl|wget|python|java/|okhttp|go-http|headless|proofpoint|mimecast|barracuda|safelinks|facebookexternalhit|whatsapp|slack|skype", Pattern.CASE_INSENSITIVE);
    private static final int BURST = 3;

    private final DSLContext db;
    private final Addresses addresses;
    private final Company.Current companies;
    private final int scanSeconds;

    /** @param scanSeconds a click this soon after sending is a mail scanner at work, as nobody reads that fast */
    Clicks(DSLContext db, Addresses addresses, Company.Current companies, @Value("${modulyard.marketing.scan-seconds:10}") int scanSeconds) {
        this.db = db;
        this.addresses = addresses;
        this.companies = companies;
        this.scanSeconds = scanSeconds;
    }

    private static String program(Visit visit) {
        return visit.head() || visit.program() == null || visit.program().isBlank() || PROGRAM.matcher(visit.program()).find() ? "Opened by a program that checks links." : null;
    }

    /** @return where to go */
    String fromMail(UUID message, UUID link, Visit visit) {
        var m = db.fetchOne("SELECT m.campaign_id, m.letter, extract(epoch FROM now() - coalesce(m.sent_at, m.claimed_at)), c.name, c.tag_links FROM marketing.message m JOIN marketing.campaign c ON c.id = m.campaign_id WHERE m.id = ?::uuid FOR UPDATE OF m", message);
        var url = m == null ? null : db.fetchOne("SELECT url FROM marketing.mail_link WHERE id = ?::uuid AND campaign_id = ?::uuid AND letter = ?", link, m.get(0), m.get(1));
        if (url == null) throw Problem.notFound();
        var target = url.get(0, String.class);
        var no = program(visit);
        if (no == null && m.get(2) != null && m.get(2, Double.class) < scanSeconds) no = "Pressed within seconds after sending, as mail scanners do.";
        if (no == null) {
            var others = db.fetchSingle("SELECT count(DISTINCT mail_link_id) FROM marketing.click WHERE message_id = ?::uuid AND mail_link_id <> ?::uuid AND at > now() - interval '3 seconds'", message, link).get(0, Integer.class);
            if (others >= BURST - 1) {
                no = "Several links pressed at the same moment, as mail scanners do.";
                db.execute("UPDATE marketing.click SET person = false, why_not = ? WHERE message_id = ?::uuid AND person AND at > now() - interval '3 seconds'", no, message);
            }
        }
        if (no == null && db.fetchOne("SELECT 1 FROM marketing.click WHERE message_id = ?::uuid AND mail_link_id = ?::uuid AND person LIMIT 1", message, link) != null) no = "Pressed again by the same person.";
        db.execute("INSERT INTO marketing.click (company_id, mail_link_id, message_id, person, why_not) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?)", Actor.current().requireCompany(), link, message, no == null, no);
        db.execute("UPDATE marketing.message SET clicked_at = (SELECT min(at) FROM marketing.click WHERE message_id = ?::uuid AND person) WHERE id = ?::uuid", message, message);
        if (addresses.ourForm(target)) return with(target, "from", addresses.token(Addresses.FROM_MAIL, message, null));
        return m.get(4, Boolean.class) ? with(with(with(target, "utm_source", "email"), "utm_medium", "email"), "utm_campaign", m.get(3, String.class).toLowerCase(Locale.ROOT)) : target;
    }

    String fromOutside(String code, Visit visit) {
        var found = db.fetchOne("SELECT id, url FROM marketing.tracked_link WHERE code = ? AND archived_at IS NULL FOR UPDATE", code);
        if (found == null) throw Problem.notFound();
        var id = found.get(0, UUID.class);
        // The day is part of it, so the same person is a new visitor tomorrow and nobody can be followed.
        var visitor = addresses.secretOf("visitor " + id + " " + companies.get().today() + " " + visit.address() + " " + visit.program());
        var no = program(visit);
        if (no == null && db.fetchOne("SELECT 1 FROM marketing.click WHERE tracked_link_id = ?::uuid AND visitor = ? AND person LIMIT 1", id, visitor) != null) no = "Pressed again by the same person that day.";
        db.execute("INSERT INTO marketing.click (company_id, tracked_link_id, visitor, person, why_not) VALUES (?::uuid, ?::uuid, ?, ?, ?)", Actor.current().requireCompany(), id, visitor, no == null, no);
        var target = found.get(1, String.class);
        return addresses.ourForm(target) ? with(target, "from", addresses.token(Addresses.FROM_LINK, id, null)) : target;
    }

    void opened(UUID message) { db.execute("UPDATE marketing.message SET opened_at = coalesce(opened_at, now()) WHERE id = ?::uuid", message); }

    /** Adds a word to the question part of an address. */
    private static String with(String url, String name, String value) {
        int end = url.indexOf('#') < 0 ? url.length() : url.indexOf('#');
        var page = url.substring(0, end);
        return page + (page.contains("?") ? "&" : "?") + name + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8) + url.substring(end);
    }
}
