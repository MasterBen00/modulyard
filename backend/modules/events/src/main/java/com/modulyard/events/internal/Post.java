package com.modulyard.events.internal;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** What guests read in their mail. All of it is about tickets they asked for, so it needs no permission for marketing. */
@Component
class Post {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d MMM yyyy, HH:mm", Locale.ENGLISH), TIME = DateTimeFormatter.ofPattern("HH:mm"), STAMP = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'");

    private final DSLContext db;
    private final Company.Current companies;
    private final Jobs jobs;
    private final Settings settings;
    private final ObjectProvider<Visitors> visitors;
    private final String webUrl;

    Post(DSLContext db, Company.Current companies, Jobs jobs, Settings settings, ObjectProvider<Visitors> visitors, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.companies = companies;
        this.jobs = jobs;
        this.settings = settings;
        this.visitors = visitors;
        this.webUrl = webUrl;
    }

    String page(Rec booking) { return webUrl + "/tickets/" + Actor.current().requireCompany() + "/" + db.fetchSingle("SELECT key FROM events.booking WHERE id = ?::uuid", booking.id()).get(0); }
    String pass(Rec ticket) { return webUrl + "/pass/" + Actor.current().requireCompany() + "/" + ticket.text("code"); }
    String show(UUID event) { return webUrl + "/show/" + Actor.current().requireCompany() + "/" + event; }
    String shows() { return webUrl + "/shows/" + Actor.current().requireCompany(); }

    /** @return null when we do not sell to this person any more */
    UUID contact(String name, String email, String phone) {
        if (db.fetchOne("SELECT 1 FROM contacts.contact WHERE lower(email) = lower(?) AND archived_at IS NULL AND blocked LIMIT 1", email) != null) return null;
        return visitors.getObject().customer(name, email, phone, "wanted tickets");
    }

    String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }
    String moment(OffsetDateTime at) { return WHEN.format(at.atZoneSameInstant(companies.get().timeZone())); }
    String when(Rec event) {
        var zone = companies.get().timeZone();
        var from = Box.at(event, "startsAt").atZoneSameInstant(zone);
        var to = Box.at(event, "endsAt").atZoneSameInstant(zone);
        return WHEN.format(from) + " to " + (from.toLocalDate().equals(to.toLocalDate()) ? TIME.format(to) : WHEN.format(to));
    }
    /** The hall with its address, or what was written instead. */
    String place(Rec event) {
        var hall = event.link("hallId") == null ? null : db.fetchSingle("SELECT name, address FROM events.hall WHERE id = ?::uuid", event.link("hallId"));
        return hall == null ? event.text("place") : hall.get(0) + (hall.get(1) == null ? "" : ", " + hall.get(1, String.class).replaceAll("\\s*\\n\\s*", ", "));
    }
    String facts(Rec event) { return event.text("name") + "\n" + when(event) + (event.get("doorsAt") == null ? "" : "\nDoors open: " + moment(Box.at(event, "doorsAt"))) + (place(event) == null ? "" : "\n" + place(event)); }

    private void mail(String to, String name, String subject, String text, Email.Attachment file) {
        if (to != null) jobs.add(Email.KIND, new Email(to, subject.replaceAll("[\\s\\p{Cntrl}]+", " "), "Hello " + name + ",\n\n" + text + "\n\n" + companies.get().name(), Map.of(), file));
    }

    void tickets(Rec event, Rec booking, List<Rec> tickets) {
        var list = new StringBuilder();
        for (var t : tickets) if (!t.is("state", "CANCELLED")) list.append("\n- ").append(t.text("kind")).append(t.text("seat") == null ? "" : ", " + t.text("area") + ", seat " + t.text("seat")).append(": ").append(t.text("code"));
        mail(booking.text("email"), booking.text("name"), "Your tickets: " + event.text("name"), "we look forward to seeing you.\n\n" + facts(event) + (event.text("onlineLink") == null ? "" : "\nJoin online: " + event.text("onlineLink")) + "\n" + list
                + "\n\nOpen this page at the door, or print it. You can also give a ticket to somebody else there:\n" + page(booking), new Email.Attachment("event.ics", "text/calendar", calendar(event).getBytes(StandardCharsets.UTF_8)));
    }
    /** Somebody reserved, and pays later. */
    void reserved(Rec event, Rec booking) {
        var how = settings.get().howToPay();
        mail(booking.text("email"), booking.text("name"), "Reserved: " + event.text("name"), "we keep " + booking.get("places") + " places for you until " + moment(Box.at(booking, "holdUntil")) + ". Your tickets come as soon as you paid " + money(booking.number("total")) + ".\n\n"
                + (how == null ? "" : how + "\nPlease write this number with your payment: " + booking.text("number") + "\n\n") + facts(event) + "\n\nSee it or cancel it here:\n" + page(booking), null);
    }
    void offered(Rec event, Rec booking) {
        mail(booking.text("email"), booking.text("name"), "Places are free: " + event.text("name"), "you are on our waiting list, and " + booking.get("places") + (booking.get("places").equals(1) ? " place is" : " places are") + " free now. We keep this for you until " + moment(Box.at(booking, "holdUntil")) + ". Take it here:\n" + page(booking) + "\n\n" + facts(event), null);
    }
    void waiting(Rec event, Rec waiting) {
        mail(waiting.text("email"), waiting.text("name"), "You are on the waiting list: " + event.text("name"), "all places are taken at the moment. If " + (waiting.get("places").equals(1) ? "one becomes" : waiting.get("places") + " become") + " free, we write to you.\n\n" + facts(event), null);
    }
    void late(Rec event, Rec booking) { mail(booking.text("email"), booking.text("name"), "We could not keep your places: " + event.text("name"), "the time to take or pay for them is over, so other people can have them now. You can look for tickets again here:\n" + show(event.id()), null); }
    void cancelled(Rec event, Rec booking, BigDecimal back, boolean byHand) {
        mail(booking.text("email"), booking.text("name"), "Cancelled: " + event.text("name"), "your booking " + booking.text("number") + " was cancelled." + (back.signum() <= 0 ? "" : byHand ? " We owe you " + money(back) + " and write to you about it." : " You get " + money(back) + " back the way you paid. That can take a few days.") + "\n\n" + facts(event), null);
    }
    void calledOff(Rec event, Rec who, boolean paid, boolean byHand) {
        mail(who.text("email"), who.text("name"), "Does not take place: " + event.text("name"), "we are sorry, this does not take place:\n\n" + facts(event) + (!paid ? "" : byHand ? "\n\nYou get your money back. We write to you about it." : "\n\nYou get your money back the way you paid. That can take a few days."), null);
    }
    void pass(Rec event, Rec ticket) { mail(ticket.text("email"), ticket.text("name"), "A ticket for you: " + event.text("name"), "somebody gave you a ticket.\n\n" + facts(event) + "\n\n" + ticket.text("kind") + (ticket.text("seat") == null ? "" : ", " + ticket.text("area") + ", seat " + ticket.text("seat")) + "\n\nOpen this page at the door, or print it:\n" + pass(ticket), null); }

    private List<Rec> holders(UUID event, Box box, String states) { return db.fetch("SELECT id FROM events.booking WHERE event_id = ?::uuid AND state IN (" + states + ") AND email IS NOT NULL AND archived_at IS NULL ORDER BY id", event).map(r -> box.get(com.modulyard.events.Events.BOOKING, r.get(0, UUID.class))); }
    void changed(Rec event, Box box) { for (var b : holders(event.id(), box, "'RESERVED', 'CONFIRMED'")) mail(b.text("email"), b.text("name"), "New time or place: " + event.text("name"), "something changed. This is what counts now:\n\n" + facts(event) + "\n\nYour tickets stay valid:\n" + page(b), null); }

    /** To everybody with a ticket, each address once. @return how many */
    int letter(Rec event, String subject, String text) {
        var all = db.fetch("SELECT DISTINCT ON (lower(x.email)) x.name, x.email FROM (SELECT name, email FROM events.booking WHERE event_id = ?::uuid AND state = 'CONFIRMED' AND archived_at IS NULL UNION ALL SELECT name, email FROM events.ticket WHERE event_id = ?::uuid AND state IN ('VALID', 'USED')) x WHERE x.email IS NOT NULL ORDER BY lower(x.email)", event.id(), event.id());
        for (var r : all) mail(r.get(1, String.class), r.get(0, String.class), subject, text + "\n\nThis is about:\n" + facts(event), null);
        return all.size();
    }

    /** The day before, and the morning after. */
    void daily(LocalDate today, Box box) {
        var s = settings.get();
        var zone = companies.get().timeZone().getId();
        if (s.remind()) for (var r : db.fetch("""
                UPDATE events.booking b SET reminded_at = now() FROM events.event e WHERE e.id = b.event_id AND e.state <> 'CANCELLED' AND e.archived_at IS NULL AND b.archived_at IS NULL AND b.state = 'CONFIRMED' AND b.reminded_at IS NULL AND b.email IS NOT NULL
                   AND (e.starts_at AT TIME ZONE ?)::date = ?::date + 1 RETURNING b.id, b.event_id""", zone, today)) {
            var event = box.get(com.modulyard.events.Events.EVENT, r.get(1, UUID.class));
            var b = box.get(com.modulyard.events.Events.BOOKING, r.get(0, UUID.class));
            mail(b.text("email"), b.text("name"), "Tomorrow: " + event.text("name"), "we look forward to seeing you tomorrow.\n\n" + facts(event) + (event.text("onlineLink") == null ? "" : "\nJoin online: " + event.text("onlineLink")) + (event.text("rules") == null ? "" : "\n\nGood to know:\n" + event.text("rules")) + "\n\nYour tickets:\n" + page(b), null);
        }
        if (s.thanks()) for (var r : db.fetch("""
                UPDATE events.booking b SET thanked_at = now() FROM events.event e WHERE e.id = b.event_id AND e.state <> 'CANCELLED' AND e.archived_at IS NULL AND b.archived_at IS NULL AND b.state = 'CONFIRMED' AND b.thanked_at IS NULL AND b.email IS NOT NULL
                   AND EXISTS (SELECT 1 FROM events.ticket t WHERE t.booking_id = b.id AND t.state = 'USED') AND (e.ends_at AT TIME ZONE ?)::date BETWEEN ?::date - 7 AND ?::date - 1 RETURNING b.id, b.event_id""", zone, today, today)) {
            var b = box.get(com.modulyard.events.Events.BOOKING, r.get(0, UUID.class));
            mail(b.text("email"), b.text("name"), "Thank you for coming", "thank you for coming to " + box.get(com.modulyard.events.Events.EVENT, r.get(1, UUID.class)).text("name") + ". How was it? Tell us with a few stars:\n" + page(b), null);
        }
    }

    // ---- calendar

    private static String line(String name, String value) {
        var text = name + ":" + value.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replaceAll("\\r?\\n", "\\\\n").replaceAll("\\p{Cntrl}", " ");
        var out = new StringBuilder();
        // A line has at most 75 bytes, and goes on in the next one after a space.
        int bytes = 0;
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            int size = Character.toString(c).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > 73) { out.append("\r\n "); bytes = 1; }
            out.appendCodePoint(c);
            bytes += size;
            i += Character.charCount(c);
        }
        return out.append("\r\n").toString();
    }
    String calendar(Rec event) {
        var place = place(event);
        return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Modulyard//Events//EN\r\nCALSCALE:GREGORIAN\r\nMETHOD:PUBLISH\r\nBEGIN:VEVENT\r\nUID:" + event.id() + "@modulyard\r\nDTSTAMP:" + STAMP.format(OffsetDateTime.now(ZoneOffset.UTC)) + "\r\nDTSTART:" + STAMP.format(Box.at(event, "startsAt").withOffsetSameInstant(ZoneOffset.UTC))
                + "\r\nDTEND:" + STAMP.format(Box.at(event, "endsAt").withOffsetSameInstant(ZoneOffset.UTC)) + "\r\n" + line("SUMMARY", event.text("name")) + (place == null ? "" : line("LOCATION", place)) + "END:VEVENT\r\nEND:VCALENDAR\r\n";
    }
}
