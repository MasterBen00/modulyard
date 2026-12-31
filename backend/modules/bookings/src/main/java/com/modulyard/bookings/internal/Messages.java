package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.BOOKING;

import com.modulyard.bookings.internal.Places.Service;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.connections.Texting;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.RecordChanged;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Emails to customers: booked, moved, cancelled, a reminder, and an offer from the waiting list. */
@Component
class Messages {

    static final String REMIND = "bookings.remind";
    record Remind(UUID booking, String startsAt) {}
    private record Told(UUID id, String number, String state, String service, String contact, String email, LocalDate date, String time, String zone, Instant startsAt, Instant toldFor, int people, BigDecimal price, BigDecimal deposit, String reason, String series, BigDecimal kept, String visit, String meeting, String phone) {}

    private final DSLContext db;
    private final OpenLinks links;
    private final Jobs jobs;
    private final Settings settings;
    private final Company.Current companies;
    private final String webUrl;

    private final VisitForms forms;
    private final Texting texting;
    Messages(VisitForms forms, Texting texting, DSLContext db, OpenLinks links, Jobs jobs, Settings settings, Company.Current companies, @Value("${modulyard.web-url}") String webUrl) {
        this.forms = forms;
        this.texting = texting;
        this.db = db;
        this.links = links;
        this.jobs = jobs;
        this.settings = settings;
        this.companies = companies;
        this.webUrl = webUrl;
    }

    private Told find(UUID id) {
        return db.resultQuery("""
                SELECT b.id, b.number, b.state, s.name, c.name, c.email, b.date, b.time, b.time_zone, b.starts_at, b.told_for, b.people, b.price, b.deposit, b.cancel_reason, b.series, b.kept, b.visit, b.meeting_link, c.phone
                  FROM bookings.booking b JOIN bookings.service s ON s.id = b.service_id JOIN contacts.contact c ON c.id = b.contact_id WHERE b.id = ?::uuid""", id)
                .fetchSingle(r -> new Told(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, LocalDate.class), r.get(7, String.class), r.get(8, String.class),
                        r.get(9, OffsetDateTime.class).toInstant(), r.get(10) == null ? null : r.get(10, OffsetDateTime.class).toInstant(), r.get(11, Integer.class), r.get(12, BigDecimal.class), r.get(13, BigDecimal.class), r.get(14, String.class), r.get(15, String.class), r.get(16, BigDecimal.class), r.get(17, String.class), r.get(18, String.class), r.get(19, String.class)));
    }

    /** Compares the booking with what the customer was last told, so it does not matter who changed it or how. */
    @EventListener
    void changed(RecordChanged change) {
        if (!change.type().equals(BOOKING)) return;
        var b = find(change.id());
        if (b.startsAt().isBefore(Instant.now())) return;
        if (b.state().equals("CANCELLED")) {
            if (b.toldFor() == null) return;
            told(b.id(), null);
            mail(b, "Cancelled: ", "Your booking is cancelled." + (b.reason() == null || b.reason().equals(BookingSteps.BY_CUSTOMER) ? "" : " " + b.reason()) + "\n\n" + facts(b, false)
                    + (b.kept().signum() > 0 ? "\n\nAs this was late, we keep " + money(b.kept()) + " of the deposit." : "") + again());
            if (!BookingSteps.BY_CUSTOMER.equals(b.reason())) text(b, "is cancelled", "cancelled");
        } else if (b.state().equals("BOOKED") && !b.startsAt().equals(b.toldFor())) {
            told(b.id(), b.startsAt());
            // The first email already has the private link. A new one would end it.
            if (b.toldFor() != null) mail(b, "New time: ", "Your booking has a new time.\n\n" + facts(b, true) + "\n\nTo change or cancel it, use the link in our first email.");
            if (b.toldFor() != null) text(b, "has a new time", "moved to " + b.startsAt());
            // Repeated bookings are told in one email, see repeated().
            else if (b.email() != null && b.series() == null && b.visit() == null) mail(b, "Booked: ", "Thank you. This is booked for you:\n\n" + facts(b, true) + note() + form(b.id()) + "\n\nChange or cancel it here:\n" + link(b.id(), b.startsAt()));
            var at = b.startsAt().minusSeconds(settings.get().remindHours() * 3600L);
            if (settings.get().remindHours() > 0 && at.isAfter(Instant.now())) jobs.addAt(REMIND, new Remind(b.id(), b.startsAt().toString()), Places.utc(at));
        }
    }

    private void told(UUID id, Instant when) { db.execute("UPDATE bookings.booking SET told_for = ?::timestamptz WHERE id = ?::uuid", when == null ? null : Places.utc(when), id); }

    /** The platform's private link, opened on our own page. */
    String link(UUID booking, Instant start) {
        return links.make(BOOKING, booking, Duration.between(Instant.now(), start).plusDays(400)).replace("/open/", "/open/bookings/my/");
    }

    private String note() {
        var note = settings.get().emailNote();
        return note == null || note.isBlank() ? "" : "\n\n" + note;
    }

    private String form(UUID booking) { return forms.waits(booking) ? "\n\nWe have a few questions before you come. You find them behind the link to your booking. Please answer them before your visit." : ""; }

    private String again() {
        var s = settings.get();
        return s.pageOn() ? "\n\nBook another time here:\n" + settings.page() : "";
    }

    private String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }

    /** With the time zone, as the customer may be somewhere else. */
    String when(LocalDate date, String time, String zone) {
        return date.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH)) + " " + companies.get().date(date) + ", " + time + " (" + zone.replace('_', ' ') + " time)";
    }

    private String facts(Told b, boolean all) {
        return b.service() + "\n" + when(b.date(), b.time(), b.zone()) + (b.people() > 1 ? "\n" + b.people() + " people" : "") + (all && b.price().signum() > 0 ? "\nPrice: " + money(b.price()) : "")
                + (all && b.deposit().signum() > 0 ? "\nDeposit: " + money(b.deposit()) : "") + (b.meeting() != null && !b.state().equals("CANCELLED") ? "\nVideo call: " + b.meeting() : "") + "\nBooking number: " + b.number();
    }

    private void mail(Told b, String subject, String text) { send(b.contact(), b.email(), subject + b.service() + ", " + companies.get().date(b.date()) + " " + b.time(), text); }

    private void text(Told b, String what, String reference) {
        if (b.phone() == null || !Boolean.TRUE.equals(settings.get().textCustomers())) return;
        texting.send(b.phone(), companies.get().name() + ": your booking " + what + ". " + b.service() + ", " + when(b.date(), b.time(), b.zone()) + ". Number " + b.number() + ".", "booking " + b.id() + " " + reference);
    }

    private void send(String name, String to, String subject, String text) {
        if (to != null) jobs.add(Email.KIND, new Email(to, subject.replaceAll("\\s+", " "), "Hello " + name + ",\n\n" + text + "\n\n" + companies.get().name()));
    }

    void offered(UUID waiting, Service service, LocalDate date, String time, Instant until, String token) {
        var c = db.fetchSingle("SELECT c.name, c.email, w.people FROM bookings.waiting w JOIN contacts.contact c ON c.id = w.contact_id WHERE w.id = ?::uuid", waiting);
        var local = until.atZone(service.zone());
        send(c.get(0, String.class), c.get(1, String.class), "A place is free: " + service.name(), "You are on our waiting list, and this is free now:\n\n" + service.name() + "\n" + when(date, time, service.zone().getId())
                + "\n\nWe keep it for you until " + when(local.toLocalDate(), Places.clock(until, service.zone()), service.zone().getId()) + ". After that the next person gets it and you are off the list.\n\nBook it here:\n" + webUrl + "/open/bookings/offer/" + token);
    }

    private void remind(Remind ask) {
        var row = db.fetchOne("SELECT 1 FROM bookings.booking WHERE id = ?::uuid AND state = 'BOOKED' AND archived_at IS NULL AND starts_at = ?::timestamptz AND starts_at > now() LIMIT 1", ask.booking(), Places.utc(Instant.parse(ask.startsAt())));
        if (row == null) return;
        var b = find(ask.booking());
        if (db.execute("INSERT INTO bookings.reminder (company_id, booking_id, starts_at) VALUES (?::uuid, ?::uuid, ?::timestamptz) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), b.id(), Places.utc(b.startsAt())) == 0) return;
        text(b, "is coming up", "reminder " + b.startsAt());
        if (b.email() == null) return;
        boolean known = db.fetchOne("SELECT 1 FROM platform.open_link WHERE record_type = ? AND record_id = ?::uuid AND ends_at > now() LIMIT 1", BOOKING, b.id()) != null;
        mail(b, "Reminder: ", "We look forward to seeing you.\n\n" + facts(b, false) + note() + form(b.id()) + "\n\n" + (known ? "To change or cancel it, use the link in our first email." : "Change or cancel it here:\n" + link(b.id(), b.startsAt())));
    }

    /** One email for all services of a visit, with a private link for each. */
    void visited(String visit) {
        var all = db.fetch("SELECT id FROM bookings.booking WHERE visit = ? ORDER BY starts_at", visit).getValues(0, UUID.class).stream().map(this::find).toList();
        var first = all.getFirst();
        if (first.email() == null || first.startsAt().isBefore(Instant.now())) return;
        var text = new StringBuilder("Thank you. This is booked for you:");
        for (var b : all) text.append("\n\n").append(facts(b, true)).append(form(b.id())).append("\nChange or cancel it here: ").append(link(b.id(), b.startsAt()));
        send(first.contact(), first.email(), "Booked: " + all.size() + " services, " + companies.get().date(first.date()) + " " + first.time(), text + note());
    }

    void repeated(UUID first, int made) {
        var b = find(first);
        var dates = db.fetch("SELECT date, time, time_zone FROM bookings.booking WHERE series = ? AND state = 'BOOKED' AND starts_at > now() ORDER BY starts_at", b.series());
        mail(b, "Booked: ", made + " more " + (made == 1 ? "booking was" : "bookings were") + " made for you. These are all your dates now:\n\n" + b.service() + "\n"
                + String.join("\n", dates.map(r -> when(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class)))) + note());
    }

    /** For staff: the customer lost the email. The older link stops working. */
    String again(UUID booking, boolean send) {
        var b = find(booking);
        if (!b.state().equals("BOOKED") || b.startsAt().isBefore(Instant.now())) throw Problem.conflict("Only a booking that is still to come has a link.");
        if (send && b.email() == null) throw Problem.invalid("This customer has no email address. Add one first.");
        var link = link(b.id(), b.startsAt());
        if (send) mail(b, "Your booking: ", facts(b, true) + "\n\nChange or cancel it here:\n" + link);
        return link;
    }

    @Component
    static class RemindJob implements Jobs.Handler<Remind> {
        private final Messages messages;
        private final TransactionTemplate transaction;
        RemindJob(Messages messages, TransactionTemplate transaction) { this.messages = messages; this.transaction = transaction; }
        @Override public String kind() { return REMIND; }
        @Override public Class<Remind> payloadType() { return Remind.class; }
        @Override public void run(Remind ask) { transaction.executeWithoutResult(s -> messages.remind(ask)); }
    }

}
