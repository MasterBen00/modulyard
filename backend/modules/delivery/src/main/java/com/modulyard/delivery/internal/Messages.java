package com.modulyard.delivery.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Emails, and a text message when the driver leaves, to the person who waits for a parcel. Nobody is told the same thing twice. */
@Component
class Messages {

    private record Told(UUID id, String number, String kind, String recipient, String email, String phone, LocalDate date, String from, String to, int parcels, BigDecimal cash, String proof, String code, String track, UUID route, String routeNumber, Instant planned, String driver, String because) {}

    private final DSLContext db;
    private final Jobs jobs;
    private final Settings settings;
    private final Company.Current companies;
    private final Connections connections;
    private final JobRules rules;
    private final String webUrl;

    Messages(DSLContext db, Jobs jobs, Settings settings, Company.Current companies, Connections connections, JobRules rules, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.jobs = jobs;
        this.settings = settings;
        this.companies = companies;
        this.connections = connections;
        this.rules = rules;
        this.webUrl = webUrl;
    }

    private Told find(UUID id) {
        return db.resultQuery("""
                SELECT j.id, j.number, j.kind, j.recipient, j.email, j.phone, j.date, j.window_from, j.window_to, j.parcels, j.cash_due, j.proof, j.door_code, j.track_code, j.route_id, r.number,
                       (SELECT s.planned_at FROM delivery.stop s WHERE s.job_id = j.id AND s.route_id = j.route_id AND s.state <> 'REMOVED' ORDER BY s.id DESC LIMIT 1), d.name, j.failed_because
                  FROM delivery.job j LEFT JOIN delivery.route r ON r.id = j.route_id LEFT JOIN delivery.driver d ON d.id = j.driver_id WHERE j.id = ?::uuid""", id)
                .fetchSingle(r -> new Told(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, LocalDate.class), r.get(7, String.class), r.get(8, String.class),
                        r.get(9, Integer.class), r.get(10, BigDecimal.class), r.get(11, String.class), r.get(12, String.class), r.get(13, String.class), r.get(14, UUID.class), r.get(15, String.class), Clock.instant(r.get(16, OffsetDateTime.class)), r.get(17, String.class), r.get(18, String.class)));
    }

    /** Only the first name goes outside the company. */
    static String firstName(String name) { return name == null ? null : name.strip().split("\\s+")[0]; }

    String link(String code) { return webUrl + "/open/delivery/" + code; }

    private String day(LocalDate date) { return date.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH)) + " " + companies.get().date(date); }

    /** @return false when this was said already */
    private boolean first(Told t, String text) {
        if (db.fetchOne("SELECT 1 FROM delivery.event WHERE job_id = ?::uuid AND kind = 'TOLD' AND text = ? AND route_id IS NOT DISTINCT FROM ?::uuid LIMIT 1", t.id(), text, t.route()) != null) return false;
        rules.event(t.id(), t.route(), "TOLD", text, Instant.now());
        return true;
    }

    private void mail(Told t, String subject, String text) {
        var note = settings.get().note();
        jobs.add(Email.KIND, new Email(t.email(), (subject + ": " + t.number()).replaceAll("\\s+", " "), "Hello " + t.recipient() + ",\n\n" + text + (note == null || note.isBlank() ? "" : "\n\n" + note) + "\n\nFollow it here:\n" + link(t.track()) + "\n\n" + companies.get().name()));
    }

    private String cash(Told t) { return t.cash().signum() == 0 ? "" : "\nPlease have " + companies.get().currencyCode() + " " + companies.get().money(t.cash()) + " in cash ready."; }

    void planned(UUID job) {
        var t = find(job);
        if (!settings.get().tellPlanned() || t.email() == null || t.kind().equals("TRANSFER")) return;
        var when = (day(t.date()) + " " + Clock.window(t.from(), t.to())).strip();
        // A change of driver or route is nothing the customer has to know.
        if (db.fetchOne("SELECT 1 FROM (SELECT text FROM delivery.event WHERE job_id = ?::uuid AND kind = 'TOLD' ORDER BY id DESC LIMIT 1) x WHERE text LIKE ?", job, "%planned for " + when + ".") != null || !first(t, "Emailed the customer: planned for " + when + ".")) return;
        mail(t, t.kind().equals("COLLECT") ? "We will collect your return" : "Your delivery is planned", (t.kind().equals("COLLECT") ? "We will collect your return on " : "We will bring your order on ") + when + "." + cash(t));
    }

    void onWay(UUID job) {
        var t = find(job);
        var s = settings.get();
        if (!s.tellOnWay() || t.kind().equals("TRANSFER")) return;
        boolean text = s.sms() && t.phone() != null && connections.ready(Connector.Kind.SMS);
        if (t.email() == null && !text || !first(t, "Told the customer that the driver is on the way.")) return;
        var about = (t.kind().equals("COLLECT") ? firstName(t.driver()) + " is on the way to collect your return" : firstName(t.driver()) + " is on the way with your order") + (t.planned() == null ? "" : ", and should be there around " + Clock.time(t.planned(), companies.get().timeZone())) + ".";
        var code = t.proof().equals("CODE") ? "\nGive this code to the driver at the door, and to nobody else: " + t.code() : "";
        if (t.email() != null) mail(t, "On the way", about + cash(t) + code);
        if (text) connections.queue(Connector.Kind.SMS, "send", Map.of("to", t.phone(), "text", companies.get().name() + ": " + about + code.replace("\n", " ") + " " + link(t.track())), "delivery " + t.id() + " on the way " + t.route());
    }

    /** Another company brings it, with its own number and page. */
    void courier(UUID job, String courier, String number, String link) {
        var t = find(job);
        if (!settings.get().tellOnWay() || t.email() == null || t.kind().equals("TRANSFER")) return;
        rules.event(job, null, "TOLD", "Emailed the customer that " + courier + " brings it.", Instant.now());
        mail(t, "On the way", courier + " brings your order" + (number == null ? "" : ", with number " + number) + "." + (link == null ? "" : "\nSee where it is at " + courier + ": " + link) + cash(t));
    }

    void done(UUID job) {
        var t = find(job);
        if (!settings.get().tellResult() || t.email() == null || t.kind().equals("TRANSFER") || !first(t, "Emailed the customer that it is done.")) return;
        mail(t, t.kind().equals("COLLECT") ? "Collected" : "Delivered", t.kind().equals("COLLECT") ? "We have collected your return. Thank you." : "Your order was delivered. Thank you.");
    }

    void failed(UUID job) {
        var t = find(job);
        if (!settings.get().tellResult() || t.email() == null || t.kind().equals("TRANSFER") || !first(t, "Emailed the customer that it did not work.")) return;
        mail(t, "We missed you", (t.kind().equals("COLLECT") ? "We could not collect your return" : "We could not deliver your order") + ": " + t.because() + ".\nWe will contact you about what happens next.");
    }

    /** For staff: the customer lost the email. */
    void send(UUID job) {
        var t = find(job);
        if (t.email() == null) throw Problem.invalid("This job has no email address. Add one first.");
        rules.event(job, t.route(), "TOLD", "Emailed the tracking link.", Instant.now());
        mail(t, "Your delivery", "You asked for the link to follow your delivery. It is planned for " + (day(t.date()) + " " + Clock.window(t.from(), t.to())).strip() + ".");
    }
}
