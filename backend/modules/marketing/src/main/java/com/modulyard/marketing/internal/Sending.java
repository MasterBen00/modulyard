package com.modulyard.marketing.internal;

import com.modulyard.platform.Trial;
import static com.modulyard.marketing.Marketing.CAMPAIGN;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.eclipse.angus.mail.util.MailConnectException;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends campaigns, one mail at a time. Each mail is first marked as taken, and that is saved, and only then handed to the mail server.
 * When everything stops in between, nobody knows if the mail left. It is then marked as unsure and never sent again: one person gets at most one copy.
 */
@Component
class Sending implements Jobs.Handler<Sending.Work> {

    static final String KIND = "marketing.send";

    record Work(UUID company, UUID campaign, UUID run) {}
    /** @param message to send now, or null; @param again when to go on, or null when this chain is finished */
    private record Next(UUID message, OffsetDateTime again) {}
    private static final Next END = new Next(null, null);

    private enum Result { SENT, REFUSED, LATER, NO_SERVER, NOT_TAKEN, UNSURE }

    private static final Logger log = LoggerFactory.getLogger(Sending.class);
    /** The queue is shared with the rest of the app, so each turn is short. */
    private static final Duration TURN = Duration.ofSeconds(10);
    private static final int MOST_TRIES = 4, MOST_FAILURES = 6;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Jobs jobs;
    private final Campaigns campaigns;
    private final Consents consents;
    private final Designs designs;
    private final Settings settings;
    private final Addresses addresses;
    private final Company.Current companies;
    private final JavaMailSender mail;
    private final Trial trial;
    private final String from;

    Sending(DSLContext db, TransactionTemplate transaction, Jobs jobs, Campaigns campaigns, Consents consents, Designs designs, Settings settings, Addresses addresses, Company.Current companies,
            JavaMailSender mail, @Value("${modulyard.mail-from}") String from, Trial trial) {
        this.trial = trial;
        this.db = db;
        this.transaction = transaction;
        this.jobs = jobs;
        this.campaigns = campaigns;
        this.consents = consents;
        this.designs = designs;
        this.settings = settings;
        this.addresses = addresses;
        this.companies = companies;
        this.mail = mail;
        this.from = from;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Work> payloadType() { return Work.class; }

    @Override
    public void run(Work work) {
        // The campaign belongs to the company, also when the person who started it has left since.
        try (var ignored = Actor.enter(Actor.system(work.company()))) {
            var end = OffsetDateTime.now().plus(TURN);
            while (true) {
                boolean last = OffsetDateTime.now().isAfter(end);
                var next = transaction.execute(s -> {
                    var found = last ? new Next(null, OffsetDateTime.now()) : next(work);
                    if (found.message() == null && found.again() != null) jobs.addAt(KIND, work, found.again());
                    return found;
                });
                if (next.message() == null) return;
                transaction.executeWithoutResult(s -> deliver(next.message()));
            }
        }
    }

    private static Next at(OffsetDateTime when) { return new Next(null, when); }

    /** Decides what to do now and takes at most one mail. */
    private Next next(Work work) {
        var id = work.campaign();
        // One at a time for each company, so the speed limit also holds with several campaigns and workers.
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('marketing.send ' || ?, 0))", work.company().toString());
        var c = db.fetchOne("SELECT state, run, send_at, choose_at, per_hour, test, winner, mail_failures FROM marketing.campaign WHERE id = ?::uuid FOR UPDATE", id);
        if (c == null || !work.run().equals(c.get(1))) return END;
        db.execute("UPDATE marketing.campaign SET worked_at = now() WHERE id = ?::uuid", id);
        var now = OffsetDateTime.now();
        if (settings.off()) return at(now.plusHours(1));
        var state = c.get(0, String.class);
        if (state.equals("SCHEDULED")) {
            if (c.get(2, OffsetDateTime.class).isAfter(now)) return at(c.get(2, OffsetDateTime.class));
            if (!campaigns.begin(id)) return END;
        } else if (state.equals("CHOOSING")) {
            var choose = c.get(3, OffsetDateTime.class);
            if (choose == null) return END;
            if (choose.isAfter(now)) return at(choose);
            if (!campaigns.chooseByClicks(id)) return END;
        } else if (!state.equals("SENDING")) return END;

        // Another worker that took these has stopped, as handing over one mail takes seconds.
        db.execute("UPDATE marketing.message SET state = 'UNSURE', note = 'Sending was cut off, so it may or may not have arrived. It is not sent again.' WHERE campaign_id = ?::uuid AND state = 'SENDING' AND claimed_at < now() - interval '5 minutes'", id);
        var quiet = settings.quietUntil(now.atZoneSameInstant(companies.get().timeZone()));
        if (quiet.isPresent()) return at(quiet.get());
        var full = full(null, settings.get().perHour());
        if (full == null && c.get(4) != null) full = full(id, c.get(4, Integer.class));
        var taken = full != null ? null : db.fetchOne("""
                UPDATE marketing.message SET state = 'SENDING', claimed_at = now(), tries = tries + 1 WHERE id = (SELECT id FROM marketing.message
                  WHERE campaign_id = ?::uuid AND state = 'WAITING' AND (not_before IS NULL OR not_before <= now()) ORDER BY place LIMIT 1 FOR UPDATE SKIP LOCKED) RETURNING id""", id);
        if (taken != null) return new Next(taken.get(0, UUID.class), null);

        var left = db.fetchSingle("SELECT count(*) FILTER (WHERE state = 'WAITING'), count(*) FILTER (WHERE state = 'SENDING'), count(*) FILTER (WHERE state = 'HELD'), min(not_before) FILTER (WHERE state = 'WAITING') FROM marketing.message WHERE campaign_id = ?::uuid", id);
        if (left.get(0, Long.class) > 0) return at(full != null ? full : left.get(3) == null ? now.plusSeconds(5) : left.get(3, OffsetDateTime.class));
        if (left.get(1, Long.class) > 0) return at(now.plusMinutes(1));
        if (left.get(2, Long.class) > 0) {
            var look = campaigns.testDone(id);
            return look == null ? END : at(look);
        }
        if (campaigns.forJourneys(id)) campaigns.rest(id);
        else campaigns.finish(id);
        return END;
    }

    /** Spreads the mail over the hour. @return when there is room again, or null when there is room now */
    private OffsetDateTime full(UUID campaign, int perHour) {
        for (var limit : new int[][] {{60, Math.ceilDiv(perHour, 60)}, {3600, perHour}}) {
            // The mail that has to become older than this before another may leave.
            var blocking = db.fetchOne("SELECT claimed_at + make_interval(secs => ?) FROM marketing.message WHERE claimed_at > now() - make_interval(secs => ?) AND (?::uuid IS NULL OR campaign_id = ?::uuid) ORDER BY claimed_at DESC OFFSET ? LIMIT 1",
                    limit[0], limit[0], campaign, campaign, limit[1] - 1);
            if (blocking != null) return blocking.get(0, OffsetDateTime.class);
        }
        return null;
    }

    private void deliver(UUID id) {
        // Somebody who leaves now waits for this one lock, and every later mail sees that they left.
        var consent = db.fetchSingle("SELECT p.id, p.email FROM marketing.consent p JOIN marketing.message m ON m.consent_id = p.id WHERE m.id = ?::uuid FOR UPDATE OF p", id);
        var m = db.fetchSingle("SELECT m.campaign_id, m.contact_id, m.email, m.letter, c.topic_id, c.state, m.state, m.tries, x.archived_at IS NOT NULL FROM marketing.message m JOIN marketing.campaign c ON c.id = m.campaign_id JOIN contacts.contact x ON x.id = m.contact_id WHERE m.id = ?::uuid FOR UPDATE OF m", id);
        if (!m.get(6).equals("SENDING")) return;
        var campaign = m.get(0, UUID.class);
        var email = m.get(2, String.class);
        if (!m.get(5).equals("SENDING")) {
            db.execute("UPDATE marketing.message SET state = CASE WHEN ? THEN 'SKIPPED' ELSE 'WAITING' END, note = CASE WHEN ? THEN 'The campaign was stopped before this one left.' END, claimed_at = NULL, tries = tries - 1 WHERE id = ?::uuid", m.get(5).equals("STOPPED"), m.get(5).equals("STOPPED"), id);
            return;
        }
        var status = consents.of(java.util.List.of(consent.get(1, String.class))).get(consent.get(1, String.class));
        var no = m.get(8, Boolean.class) ? "The contact was archived before this one left." : status.allows(m.get(4, UUID.class)) ? null
                : status.state().equals("LEFT") ? "Left before this one was sent." : status.blocked() != null ? "The address was blocked before this one was sent." : "Switched this topic off before this one was sent.";
        var most = settings.get().perPerson();
        // The lock on this person's consent, taken above, keeps two campaigns from both counting too few.
        if (no == null && most != null && db.fetchSingle("SELECT count(*)::int FROM marketing.message WHERE email = ? AND state IN ('SENT', 'UNSURE') AND claimed_at > now() - interval '7 days'", email).get(0, Integer.class) >= most)
            no = "Already got " + most + (most == 1 ? " campaign mail" : " campaign mails") + " in the last 7 days.";
        if (no != null) {
            db.execute("UPDATE marketing.message SET state = 'SKIPPED', note = ?, claimed_at = NULL WHERE id = ?::uuid", no, id);
            return;
        }
        var result = hand(email, build(id, campaign, m.get(1, UUID.class), email, m.get(3, String.class), status), headers(id));
        switch (result) {
            case SENT -> {
                db.execute("UPDATE marketing.message SET state = 'SENT', sent_at = now(), note = NULL WHERE id = ?::uuid", id);
                db.execute("UPDATE marketing.campaign SET mail_failures = 0 WHERE id = ?::uuid AND mail_failures > 0", campaign);
            }
            case REFUSED -> {
                db.execute("UPDATE marketing.message SET state = 'FAILED', bounced_at = now(), note = 'The mail server says this address does not exist or takes no mail.' WHERE id = ?::uuid", id);
                consents.bounced(email, true, id);
                campaigns.watchBounces(campaign);
            }
            case UNSURE -> db.execute("UPDATE marketing.message SET state = 'UNSURE', note = 'The mail server did not answer clearly, so it may or may not have arrived. It is not sent again.' WHERE id = ?::uuid", id);
            case LATER -> later(id, m.get(7, Integer.class), "The mail server asked to try this address later.");
            case NO_SERVER, NOT_TAKEN -> {
                db.execute("UPDATE marketing.message SET state = 'WAITING', claimed_at = NULL, tries = tries - 1 WHERE id = ?::uuid", id);
                int failures = db.fetchSingle("UPDATE marketing.campaign SET mail_failures = mail_failures + 1 WHERE id = ?::uuid RETURNING mail_failures", campaign).get(0, Integer.class);
                // The whole campaign waits longer each time: 1, 4, 9, 16 and 25 minutes.
                db.execute("UPDATE marketing.message SET not_before = now() + make_interval(mins => ?) WHERE campaign_id = ?::uuid AND state = 'WAITING'", failures * failures, campaign);
                if (failures >= MOST_FAILURES) campaigns.halt(campaign, result == Result.NO_SERVER ? "The mail server cannot be reached." : "The mail server does not accept this mail. Ask your mail provider why.");
            }
        }
    }

    private void later(UUID id, int tries, String why) {
        if (tries >= MOST_TRIES) db.execute("UPDATE marketing.message SET state = 'FAILED', note = ? WHERE id = ?::uuid", why + " It was tried " + tries + " times.", id);
        else db.execute("UPDATE marketing.message SET state = 'WAITING', claimed_at = NULL, note = ?, not_before = now() + make_interval(mins => ?) WHERE id = ?::uuid", why, 10 * tries * tries, id);
    }

    private Design.Mail build(UUID id, UUID campaign, UUID contact, String email, String letter, Consents.Status status) {
        var content = designs.get(new Designs.Place(CAMPAIGN, campaign, letter));
        var links = db.fetch("SELECT url, id FROM marketing.mail_link WHERE campaign_id = ?::uuid AND letter = ?", campaign, letter).stream().collect(Collectors.toMap(r -> r.get(0, String.class), r -> r.get(1, UUID.class)));
        var look = designs.look(false, url -> links.containsKey(url) ? addresses.api("go/" + addresses.token(Addresses.GO, id, links.get(url))) : url);
        var company = companies.get();
        var why = "You get this because you said yes on " + company.date(status.givenOn()) + " to mail from " + company.name() + ".";
        return Design.mail(content.subject(), content.preview(), content.blocks(), designs.person(contact, email), look, designs.foot(why, addresses.leavePage(id), addresses.api("open/" + addresses.token(Addresses.OPEN, id, null))));
    }

    private Map<String, String> headers(UUID id) {
        var headers = new LinkedHashMap<String, String>();
        headers.put("Message-ID", addresses.messageId(id));
        headers.put("List-Unsubscribe", "<" + addresses.api("one-click/" + addresses.token(Addresses.LEAVE, id, null)) + ">");
        headers.put("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
        headers.put("Precedence", "bulk");
        return headers;
    }

    private Result hand(String to, Design.Mail content, Map<String, String> headers) {
        // In a copy everything looks as if it was sent, and nobody gets it.
        if (trial.here()) return Result.SENT;
        try {
            var sender = new InternetAddress(from);
            var message = mail.createMimeMessage();
            var parts = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED, "UTF-8");
            parts.setFrom(sender.getAddress(), settings.fromName());
            if (settings.get().replyTo() != null) parts.setReplyTo(settings.get().replyTo());
            parts.setTo(to);
            parts.setSubject(content.subject());
            parts.setText(content.text(), content.html());
            for (var header : headers.entrySet()) message.setHeader(header.getKey(), header.getValue());
            mail.send(message);
            return Result.SENT;
        } catch (MailException e) {
            var result = meaning(e);
            log.warn("A campaign mail was not sent: {}, {}", result, String.valueOf(e.getMessage()).lines().findFirst().orElse(""));
            return result;
        } catch (MessagingException | java.io.UnsupportedEncodingException e) {
            // The address or a header cannot be written, so nothing was sent.
            log.warn("A campaign mail could not be made", e);
            return Result.REFUSED;
        }
    }

    /** Sends again only when the mail server clearly did not take the mail. */
    private static Result meaning(MailException e) {
        if (e instanceof MailAuthenticationException) return Result.NO_SERVER;
        var causes = new java.util.ArrayList<Throwable>();
        if (e instanceof MailSendException sent) causes.addAll(java.util.List.of(sent.getMessageExceptions()));
        if (e.getCause() != null) causes.add(e.getCause());
        for (int i = 0; i < causes.size() && i < 50; i++) {
            var cause = causes.get(i);
            if (cause instanceof SMTPAddressFailedException a) return a.getReturnCode() >= 500 ? Result.REFUSED : Result.LATER;
            if (cause instanceof SMTPSenderFailedException) return Result.NOT_TAKEN;
            if (cause instanceof MailConnectException || cause instanceof AuthenticationFailedException) return Result.NO_SERVER;
            if (cause instanceof MessagingException more && more.getNextException() != null) causes.add(more.getNextException());
            if (cause.getCause() != null && !causes.contains(cause.getCause())) causes.add(cause.getCause());
        }
        return causes.stream().anyMatch(c -> c instanceof SMTPSendFailedException s && s.getReturnCode() >= 400) ? Result.NOT_TAKEN : Result.UNSURE;
    }

    /** Only to people who work here, so it is no way around permission. */
    void test(String to, Design.Mail content) {
        var result = hand(to, new Design.Mail("[Test] " + content.subject(), content.html(), content.text()), Map.of("Auto-Submitted", "auto-generated"));
        if (result != Result.SENT) throw Problem.unavailable("The mail server did not take the test mail. Try again later.");
    }

    /** Starts campaigns again whose job was lost, for example after a long failure of the database. */
    @Component
    static class MarketingDaily implements Daily {
        private final DSLContext db;
        private final Campaigns campaigns;

        MarketingDaily(DSLContext db, Campaigns campaigns) {
            this.db = db;
            this.campaigns = campaigns;
        }

        @Override
        public void run(LocalDate today) {
            for (var c : db.fetch("""
                    SELECT id FROM marketing.campaign WHERE worked_at < now() - interval '1 day' AND run IS NOT NULL
                       AND (state = 'SENDING' OR state = 'SCHEDULED' AND send_at < now() - interval '1 hour' OR state = 'CHOOSING' AND choose_at < now() - interval '1 hour') FOR UPDATE SKIP LOCKED"""))
                campaigns.work(c.get(0, UUID.class), OffsetDateTime.now());
        }
    }
}
