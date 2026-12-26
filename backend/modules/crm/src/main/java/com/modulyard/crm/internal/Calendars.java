package com.modulyard.crm.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** A secret address for each person that a calendar app can follow. It shows only that person's own calls, meetings and next steps. */
@Component
class Calendars {

    record Feed(OffsetDateTime madeAt) {}
    record Address(String address) {}

    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");

    private final DSLContext db;
    private final Company.Current companies;
    private final History history;
    private final String webUrl;

    Calendars(DSLContext db, Company.Current companies, History history, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.companies = companies;
        this.history = history;
        this.webUrl = webUrl;
    }

    Feed mine() {
        Actor.current().require("crm.activity.view");
        return db.resultQuery("SELECT made_at FROM crm.calendar_feed WHERE user_id = ?::uuid", Actor.current().userId()).fetchOptional(r -> new Feed(r.get(0, OffsetDateTime.class))).orElse(new Feed(null));
    }

    /** The address is shown only now. A new one ends the old one. */
    Address make() {
        var actor = Actor.current();
        actor.require("crm.activity.view");
        var token = Tokens.make();
        db.execute("INSERT INTO crm.calendar_feed (company_id, user_id, token_hash) VALUES (?::uuid, ?::uuid, ?) ON CONFLICT (company_id, user_id) DO UPDATE SET token_hash = excluded.token_hash, made_at = now()", actor.requireCompany(), actor.userId(), Tokens.hash(token));
        history.add("member", actor.userId(), "made a calendar address");
        return new Address(webUrl + "/api/open/crm/calendar/" + token + ".ics");
    }

    void remove() {
        var actor = Actor.current();
        actor.requireCompany();
        if (db.execute("DELETE FROM crm.calendar_feed WHERE user_id = ?::uuid", actor.userId()) > 0) history.add("member", actor.userId(), "removed the calendar address");
    }

    String file(String token) {
        // The address stops working when the person leaves or loses access.
        var feed = db.fetchOne("""
                SELECT f.user_id FROM crm.calendar_feed f JOIN platform.membership m ON m.company_id = f.company_id AND m.user_id = f.user_id AND m.active
                 WHERE f.token_hash = ? AND EXISTS (SELECT 1 FROM platform.membership_role x JOIN platform.role r ON r.id = x.role_id WHERE x.membership_id = m.id
                       AND (r.owner OR EXISTS (SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = 'crm.activity.view')))""", Tokens.hash(token));
        if (feed == null) throw Problem.notFound();
        var person = feed.get(0, UUID.class);
        var company = companies.get();
        var out = new StringBuilder();
        line(out, "BEGIN:VCALENDAR");
        line(out, "VERSION:2.0");
        line(out, "PRODID:-//Modulyard//CRM//EN");
        line(out, "CALSCALE:GREGORIAN");
        line(out, "METHOD:PUBLISH");
        line(out, "X-WR-CALNAME:" + text(company.name()));
        db.resultQuery("""
                SELECT a.id, a.kind, a.name, a.date, a.time, a.minutes, a.place, a.note, a.updated_at, c.name FROM crm.activity a LEFT JOIN contacts.contact c ON c.id = a.contact_id
                 WHERE a.owner_id = ?::uuid AND a.archived_at IS NULL AND a.kind <> 'NOTE' AND (NOT a.done OR a.kind <> 'EMAIL') AND a.date >= ?::date ORDER BY a.date DESC, a.id LIMIT 2000""", person, company.today().minusDays(60))
                .forEach(r -> {
                    var date = r.get(3, LocalDate.class);
                    var title = (r.get(1).equals("CALL") ? "Call: " : r.get(1).equals("EMAIL") ? "Email: " : "") + r.get(2) + (r.get(9) == null ? "" : ", " + r.get(9));
                    event(out, r.get(0, UUID.class), "crm.activity", title, date, r.get(4) == null ? null : LocalTime.parse(r.get(4, String.class)), r.get(5, Integer.class), r.get(6, String.class), r.get(7, String.class), r.get(8, OffsetDateTime.class), company);
                });
        db.resultQuery("""
                SELECT d.id, d.next_step, d.name, d.next_step_on, d.updated_at FROM crm.deal d WHERE d.owner_id = ?::uuid AND d.state = 'OPEN' AND d.archived_at IS NULL AND d.next_step IS NOT NULL AND d.next_step_on >= ?::date ORDER BY d.next_step_on LIMIT 1000""", person, company.today().minusDays(60))
                .forEach(r -> event(out, r.get(0, UUID.class), "crm.deal", r.get(1) + ", " + r.get(2), r.get(3, LocalDate.class), null, null, null, null, r.get(4, OffsetDateTime.class), company));
        line(out, "END:VCALENDAR");
        return out.toString();
    }

    private void event(StringBuilder out, UUID id, String type, String title, LocalDate date, LocalTime time, Integer minutes, String place, String note, OffsetDateTime changed, Company company) {
        line(out, "BEGIN:VEVENT");
        line(out, "UID:" + id + "@modulyard");
        line(out, "DTSTAMP:" + changed.withOffsetSameInstant(ZoneOffset.UTC).format(MOMENT));
        if (time == null) line(out, "DTSTART;VALUE=DATE:" + date.format(DateTimeFormatter.BASIC_ISO_DATE));
        else {
            line(out, "DTSTART:" + date.atTime(time).atZone(company.timeZone()).withZoneSameInstant(ZoneOffset.UTC).format(MOMENT));
            line(out, "DURATION:PT" + (minutes == null ? 30 : minutes) + "M");
        }
        line(out, "SUMMARY:" + text(title));
        if (place != null) line(out, "LOCATION:" + text(place));
        if (note != null) line(out, "DESCRIPTION:" + text(note.length() > 1000 ? note.substring(0, 1000) : note));
        line(out, "URL:" + webUrl + "/r/" + type + "/" + id);
        line(out, "END:VEVENT");
    }

    static String text(String plain) {
        return plain.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replaceAll("\\r\\n|\\r|\\n", "\\\\n");
    }

    /** The calendar standard allows at most 75 bytes on a line; the rest goes on, after a space. */
    static void line(StringBuilder out, String text) {
        int used = 0;
        for (int i = 0; i < text.length(); ) {
            int letter = text.codePointAt(i);
            int size = Character.toString(letter).getBytes(StandardCharsets.UTF_8).length;
            if (used + size > 74) {
                out.append("\r\n ");
                used = 0;
            }
            out.appendCodePoint(letter);
            used += size;
            i += Character.charCount(letter);
        }
        out.append("\r\n");
    }
}
