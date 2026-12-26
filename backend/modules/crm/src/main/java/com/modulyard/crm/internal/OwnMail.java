package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ActAs;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.IncomingMail;
import com.modulyard.platform.PersonMail;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import jakarta.mail.internet.MailDateFormat;
import java.text.ParseException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Mail of a seller's own mailbox, written at the lead, deal or contact it is about. Private mail stays private: only mail with somebody the
 * person may see in CRM is taken, mail that is marked private is left out, and each person chooses what colleagues can read.
 */
@Component
class OwnMail implements PersonMail {

    private static final int MOST_TEXT = 20_000;
    private static final List<String> SHARES = List.of("ALL", "SUBJECT", "NOTHING");
    /** Where the answer ends and the mail before it begins, in the ways common programs write it. */
    private static final Pattern BEFORE = Pattern.compile("(?m)^(On .{5,200}wrote:|-{2,} ?Original Message ?-{2,}|_{20,}|From: .+)\\s*$");

    record Choice(String share, List<String> skip) {}
    record View(boolean mine, String share, boolean sent, String address, String subject, String text, List<String> files, OffsetDateTime at) {}
    record Share(String share) {}
    private record Place(String field, UUID id) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ActAs people;
    private final Access access;
    private final Records records;
    private final Sequences sequences;
    private final Company.Current companies;

    OwnMail(DSLContext db, TransactionTemplate transaction, ActAs people, Access access, @org.springframework.context.annotation.Lazy Records records, Sequences sequences, Company.Current companies) {
        this.db = db;
        this.transaction = transaction;
        this.people = people;
        this.access = access;
        this.records = records;
        this.sequences = sequences;
        this.companies = companies;
    }

    @Override public String module() { return "crm"; }
    @Override public String permission() { return Emails.SEND; }

    @Override
    public void read(UUID person, boolean sent, IncomingMail mail) {
        // RFC 4021: the writer marked it as private.
        var marked = mail.headers().getOrDefault("Sensitivity", "").strip().toLowerCase(Locale.ROOT);
        if (List.of("private", "personal", "company-confidential").contains(marked)) return;
        var others = sent ? mail.receivers() : mail.from() == null ? List.<String>of() : List.of(mail.from().toLowerCase(Locale.ROOT));
        var id = mail.headers().get("Message-ID");
        if (others.isEmpty() || others.size() > 20 || id == null || id.isBlank() || id.length() > 900) return;
        people.member(person, () -> {
            transaction.executeWithoutResult(s -> take(sent, mail, others, id.strip()));
            return null;
        });
    }

    private void take(boolean sent, IncomingMail mail, List<String> others, String messageId) {
        var actor = Actor.current();
        if (!actor.can(Emails.SEND) || !actor.can(ACTIVITY + ".view")) return;
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "crm.mail " + actor.companyId() + " " + messageId);
        // The same mail in the mailbox of a colleague, or a second time.
        if (db.fetchOne("SELECT 1 FROM crm.own_email WHERE message_id = ? UNION ALL SELECT 1 FROM crm.inbound_email WHERE message_id = ? LIMIT 1", messageId, messageId) != null) return;
        var choice = choice();
        for (var address : others) {
            if (choice.skip().stream().anyMatch(k -> address.equals(k) || !k.contains("@") && (address.endsWith("@" + k) || address.endsWith("." + k)))) continue;
            // What colleagues write to each other is not about a customer.
            if (db.fetchOne("SELECT 1 FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() AND lower(u.email) = ? LIMIT 1", address) != null) continue;
            var place = place(address);
            if (place == null) continue;
            var at = at(mail);
            var local = at.atZoneSameInstant(companies.get().timeZone());
            var values = new HashMap<String, Object>(Map.of("name", (sent ? "Email to " : "Email from ") + address, "kind", "EMAIL", "done", true, "date", local.toLocalDate(),
                    "time", local.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")), place.field(), place.id(), "ownerId", actor.userId()));
            var activity = Actor.withModuleRights(() -> records.create(ACTIVITY, values));
            var text = mail.text();
            if (text != null) {
                var before = BEFORE.matcher(text);
                if (before.find() && before.start() > 0) text = text.substring(0, before.start()).strip();
                text = text.substring(0, Math.min(MOST_TEXT, text.length()));
            }
            db.execute("INSERT INTO crm.own_email (company_id, activity_id, user_id, message_id, sent, address, subject, text, files, share, at) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?::text[], ?, ?::timestamptz)",
                    actor.companyId(), activity, actor.userId(), messageId, sent, address, mail.subject(), text, mail.files().stream().map(IncomingMail.File::name).toArray(String[]::new), choice.share(), at);
            if (!sent) Actor.withModuleRights(() -> { sequences.replied(address); return null; });
            return;
        }
    }

    /** The open lead, else the open deal, else the contact, among those this person may see. */
    private Place place(String address) {
        for (var type : List.of(LEAD, DEAL, Contacts.CONTACT)) {
            if (!Actor.current().can(type + ".view")) continue;
            var limit = access.limit(type + ".view");
            var where = switch (type) {
                case LEAD -> "t.state IN ('NEW', 'WORKING') AND lower(t.email) = ?";
                case DEAL -> "t.state = 'OPEN' AND EXISTS (SELECT 1 FROM contacts.contact c WHERE c.id IN (t.person_id, t.contact_id) AND lower(c.email) = ?)";
                default -> "lower(t.email) = ?";
            };
            var values = new java.util.ArrayList<Object>(List.of(address));
            values.addAll(limit.values());
            var row = db.fetchOne("SELECT t.id FROM " + type + " t WHERE t.archived_at IS NULL AND " + where + limit.sql() + " ORDER BY t.id DESC LIMIT 1", values.toArray());
            if (row != null) return new Place(type.equals(LEAD) ? "leadId" : type.equals(DEAL) ? "dealId" : "contactId", row.get(0, UUID.class));
        }
        return null;
    }

    private static OffsetDateTime at(IncomingMail mail) {
        var now = OffsetDateTime.now();
        try {
            var said = new MailDateFormat().parse(mail.headers().getOrDefault("Date", "")).toInstant().atZone(now.getOffset()).toOffsetDateTime();
            // A wrong clock must not write something into next year.
            return said.isAfter(now) || said.isBefore(now.minusYears(1)) ? now : said;
        } catch (ParseException none) {
            return now;
        }
    }

    private Choice choice() {
        var row = db.fetchOne("SELECT share, skip FROM crm.mail_choice WHERE user_id = ?::uuid", Actor.current().userId());
        return row == null ? new Choice("NOTHING", List.of()) : new Choice(row.get(0, String.class), List.of(row.get(1, String[].class)));
    }

    @RestController
    @RequestMapping("/api/crm/own-mail")
    static class Web {

        private final DSLContext db;
        private final OwnMail mail;
        private final Records records;

        Web(DSLContext db, OwnMail mail, Records records) {
            this.db = db;
            this.mail = mail;
            this.records = records;
        }

        @GetMapping
        @Transactional(readOnly = true)
        public Choice choice() {
            Actor.current().require(Emails.SEND);
            return mail.choice();
        }

        @PutMapping
        @Transactional
        public Choice choose(@RequestBody Choice c) {
            Actor.current().require(Emails.SEND);
            if (c.share() == null || !SHARES.contains(c.share())) throw Problem.invalidField("share", "Choose what colleagues see.");
            var skip = (c.skip() == null ? List.<String>of() : c.skip()).stream().map(k -> k.strip().toLowerCase(Locale.ROOT).replaceFirst("^@", "")).filter(k -> !k.isEmpty()).distinct().toList();
            if (skip.size() > 200) throw Problem.invalidField("skip", "Use at most 200.");
            for (var k : skip) if (!k.matches("([^\\s@]{1,64}@)?[a-z0-9.-]{1,190}\\.[a-z0-9-]{2,60}")) throw Problem.invalidField("skip", "\"" + k.substring(0, Math.min(60, k.length())) + "\" is no address and no domain.");
            db.execute("INSERT INTO crm.mail_choice (company_id, user_id, share, skip) VALUES (?::uuid, ?::uuid, ?, ?::text[]) ON CONFLICT (company_id, user_id) DO UPDATE SET share = excluded.share, skip = excluded.skip",
                    Actor.current().requireCompany(), Actor.current().userId(), c.share(), skip.toArray(String[]::new));
            return mail.choice();
        }

        /** One email, as far as this person may read it. */
        @GetMapping("/{activity}")
        @Transactional(readOnly = true)
        public View one(@PathVariable UUID activity) {
            records.get(ACTIVITY, activity);
            var r = db.fetchOne("SELECT user_id = ?::uuid, share, sent, address, subject, text, files, at FROM crm.own_email WHERE activity_id = ?::uuid", Actor.current().userId(), activity);
            if (r == null) throw Problem.notFound();
            boolean mine = r.get(0, Boolean.class), all = mine || r.get(1).equals("ALL");
            return new View(mine, r.get(1, String.class), r.get(2, Boolean.class), r.get(3, String.class), all || r.get(1).equals("SUBJECT") ? r.get(4, String.class) : null, all ? r.get(5, String.class) : null, all ? List.of(r.get(6, String[].class)) : List.of(), r.get(7, OffsetDateTime.class));
        }

        @PutMapping("/{activity}")
        @Transactional
        public void share(@PathVariable UUID activity, @RequestBody Share s) {
            if (s.share() == null || !SHARES.contains(s.share())) throw Problem.invalidField("share", "Choose what colleagues see.");
            if (db.execute("UPDATE crm.own_email SET share = ? WHERE activity_id = ?::uuid AND user_id = ?::uuid", s.share(), activity, Actor.current().userId()) == 0) throw Problem.notFound();
        }

        /** Takes the words out for good. That there was an email stays, and it does not come again. */
        @DeleteMapping("/{activity}")
        @Transactional
        public void forget(@PathVariable UUID activity) {
            if (db.execute("UPDATE crm.own_email SET share = 'NOTHING', subject = NULL, text = NULL, files = '{}' WHERE activity_id = ?::uuid AND user_id = ?::uuid", activity, Actor.current().userId()) == 0) throw Problem.notFound();
        }
    }
}
