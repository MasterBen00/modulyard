package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.CONSENT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Who allowed us to write to them, how we know, and who left. */
@Component
class Consents {

    static final String[] HOW = {"FORM", "Web form, confirmed by email", "PAGE", "Own preference page", "WRITTEN", "In writing", "SPOKEN", "Spoken, such as by phone", "OTHER_SYSTEM", "Moved from another system"};
    private static final int DAYS_TO_CONFIRM = 7, ASKS_A_DAY = 3, SOFT_BOUNCES = 3;

    /** @param off the topics this person does not want */
    record Status(UUID id, String email, String state, String blocked, String how, java.time.LocalDate givenOn, OffsetDateTime leftAt, Set<UUID> off) {
        boolean allows(UUID topic) { return state.equals("ALLOWED") && blocked == null && (topic == null || !off.contains(topic)); }
    }
    record Event(String what, String how, String wording, String source, String person, String campaign, OffsetDateTime at) {}
    record Topic(UUID id, String name, String about, boolean on) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Addresses addresses;
    private final Jobs jobs;

    Consents(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Addresses addresses, Jobs jobs) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.addresses = addresses;
        this.jobs = jobs;
    }

    static String howTitle(String how) {
        for (int i = 0; i < HOW.length; i += 2) if (HOW[i].equals(how)) return HOW[i + 1].substring(0, 1).toLowerCase(java.util.Locale.ROOT) + HOW[i + 1].substring(1);
        return "unknown";
    }

    // Records added by hand, by import or by the API

    void check(Draft d) {
        if (!d.isNew()) return;
        var email = Texts.email(d.text("email"));
        if (email == null) return;
        if (!Texts.isEmail(email)) d.problem("email", "Enter a complete email address.");
        d.set("email", email);
        lock(email);
        if (db.fetchOne("SELECT 1 FROM marketing.consent WHERE email = ? LIMIT 1", email) != null) d.problem("email", "This address already has a permission record. Somebody who left can only come back by themselves, with a form.");
        var pending = "PENDING".equals(d.text("state"));
        d.setIfEmpty("state", "ALLOWED");
        if (!pending) {
            var today = companies.get().today();
            d.setIfEmpty("givenOn", today);
            if (d.date("givenOn").isAfter(today)) d.problem("givenOn", "This day has not come yet.");
            if (d.get("how") == null) d.problem("how", "Choose how they said yes.");
            if (Actor.current().userId() != null && List.of("FORM", "PAGE").contains(String.valueOf(d.get("how")))) d.problem("how", "Only our own pages can record this.");
            if (d.get("wording") == null) d.problem("wording", "Write what they agreed to.");
            if (d.get("source") == null) d.problem("source", "Say where they said it.");
        }
        if (d.get("contactId") == null) d.set("contactId", contactOf(email));
    }

    void saved(Rec consent) {
        if (consent.version() == 1) event(consent.id(), consent.is("state", "PENDING") ? "ASKED" : "GAVE", consent.text("how"), consent.text("wording"), consent.text("source"), null);
    }

    private void lock(String email) {
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('marketing.consent ' || ? || ' ' || ?, 0))", Actor.current().requireCompany().toString(), email);
    }

    UUID contactOf(String email) {
        return db.fetch("SELECT id FROM contacts.contact WHERE lower(email) = ? AND archived_at IS NULL ORDER BY kind = 'PERSON' DESC, id LIMIT 1", email).getValues(0, UUID.class).stream().findFirst().orElse(null);
    }

    void event(UUID consent, String what, String how, String wording, String source, UUID message) {
        db.execute("INSERT INTO marketing.consent_event (company_id, consent_id, what, how, wording, source, message_id, user_id) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?, ?::uuid, ?::uuid)",
                Actor.current().requireCompany(), consent, what, how, wording, source, message, Actor.current().userId());
    }

    // Asking and answering, by the person

    /** Asks by email whether the person who typed this address really wants mail. The caller never learns whether the address is known. */
    void ask(String email, UUID contact, String wording, String source) {
        lock(email);
        var known = db.fetchOne("SELECT id, state, blocked FROM marketing.consent WHERE email = ?", email);
        if (known != null && known.get(1).equals("ALLOWED") && known.get(2) == null) return;
        UUID id;
        if (known == null) {
            var values = new HashMap<String, Object>(Map.of("email", email, "state", "PENDING", "wording", wording, "source", source));
            values.put("contactId", contact);
            id = Actor.withModuleRights(() -> records.getObject().make(CONSENT, values));
        } else {
            id = known.get(0, UUID.class);
            // Nobody can use the form to fill somebody else's mailbox.
            if (db.fetchSingle("SELECT count(*) FROM marketing.consent_event WHERE consent_id = ?::uuid AND what = 'ASKED' AND at > now() - interval '24 hours'", id).get(0, Integer.class) >= ASKS_A_DAY) return;
            event(id, "ASKED", null, wording, source, null);
        }
        var key = db.fetchSingle("UPDATE marketing.consent SET asked_at = now(), key = gen_random_uuid() WHERE id = ?::uuid RETURNING key", id).get(0, UUID.class);
        var company = companies.get().name();
        jobs.add(Email.KIND, new Email(email, "Please confirm your email address for " + Texts.line(company), """
                Hello,

                Somebody, we hope you, filled in this address and agreed to this:

                "%s"

                Is that right? Then open this page and press the button within %d days:

                %s

                If it was not you, do nothing. You will not get any mail from us.

                %s
                """.formatted(wording, DAYS_TO_CONFIRM, addresses.confirmPage(id, key), company), Map.of("Auto-Submitted", "auto-generated")));
    }

    record Asked(UUID id, String email, String wording, String source, boolean done) {}

    /** @param key from the address in the mail; it stops working when a newer mail was sent */
    Asked asked(UUID id, UUID key, boolean lock) {
        var row = db.fetchOne("SELECT email, state, blocked, key = ?::uuid, asked_at > now() - make_interval(days => ?) FROM marketing.consent WHERE id = ?::uuid" + (lock ? " FOR UPDATE" : ""), key, DAYS_TO_CONFIRM, id);
        if (row == null || !row.get(3, Boolean.class)) throw Problem.notFound();
        var last = db.fetchSingle("SELECT wording, source FROM marketing.consent_event WHERE consent_id = ?::uuid AND what = 'ASKED' ORDER BY id DESC LIMIT 1", id);
        boolean done = row.get(1).equals("ALLOWED") && row.get(2) == null;
        if (!done && !row.get(4, Boolean.class)) throw Problem.conflict("This address is too old. Fill in the form again to get a new one.");
        return new Asked(id, row.get(0, String.class), last.get(0, String.class), last.get(1, String.class), done);
    }

    void confirm(UUID id, UUID key) {
        var asked = asked(id, key, true);
        if (!asked.done()) give(id, "FORM", asked.wording(), asked.source());
    }

    private void give(UUID id, String how, String wording, String source) {
        var values = new HashMap<String, Object>(Map.of("state", "ALLOWED", "how", how, "wording", wording, "source", source, "givenOn", companies.get().today()));
        values.put("blocked", null);
        values.put("leftAt", null);
        records.getObject().set(CONSENT, id, values, "said yes");
        db.execute("UPDATE marketing.consent SET soft_bounces = 0 WHERE id = ?::uuid", id);
        event(id, "GAVE", how, wording, source, null);
    }

    /** Waits for a mail that is being handed over at this moment. When this has been saved, no other one leaves. */
    void leave(UUID id, UUID message, String how) {
        var row = db.fetchSingle("SELECT state FROM marketing.consent WHERE id = ?::uuid FOR UPDATE", id);
        if (message != null) db.execute("UPDATE marketing.message SET left_at = coalesce(left_at, now()) WHERE id = ?::uuid", message);
        if (row.get(0).equals("LEFT")) return;
        records.getObject().set(CONSENT, id, Map.of("state", "LEFT", "leftAt", OffsetDateTime.now()), "left");
        // A confirmation mail that is still on its way must not bring them back.
        db.execute("UPDATE marketing.consent SET key = gen_random_uuid() WHERE id = ?::uuid", id);
        event(id, "LEFT", how, null, null, message);
    }

    /** From the page behind the address in their own mail. */
    void comeBack(UUID id, UUID message) {
        var state = db.fetchSingle("SELECT state FROM marketing.consent WHERE id = ?::uuid FOR UPDATE", id).get(0);
        if (!state.equals("LEFT")) return;
        give(id, "PAGE", backWording(), "Preference page");
    }

    String backWording() { return "I want to get emails from " + companies.get().name() + " again."; }

    List<Topic> topics(UUID consent) {
        return db.resultQuery("SELECT t.id, t.name, t.about, NOT EXISTS (SELECT 1 FROM marketing.topic_off o WHERE o.topic_id = t.id AND o.consent_id = ?::uuid) FROM marketing.topic t WHERE t.archived_at IS NULL ORDER BY t.name, t.id", consent)
                .fetch(r -> new Topic(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class)));
    }

    /** @param mayAdd false for our own people: they can only write down that somebody wants less */
    void choose(UUID consent, Collection<UUID> off, UUID message, boolean mayAdd) {
        db.fetchSingle("SELECT 1 FROM marketing.consent WHERE id = ?::uuid FOR UPDATE", consent);
        var now = topics(consent);
        var unwanted = new HashSet<>(off == null ? List.<UUID>of() : off);
        if (!mayAdd && now.stream().anyMatch(t -> !t.on() && !unwanted.contains(t.id()))) throw Problem.invalid("Only the person can switch a topic on again, on the page that every mail links to.");
        for (var topic : now) {
            if (topic.on() == !unwanted.contains(topic.id())) continue;
            if (topic.on()) db.execute("INSERT INTO marketing.topic_off (company_id, consent_id, topic_id) VALUES (?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), consent, topic.id());
            else db.execute("DELETE FROM marketing.topic_off WHERE consent_id = ?::uuid AND topic_id = ?::uuid", consent, topic.id());
            event(consent, "TOPICS", mayAdd ? "PAGE" : null, (topic.on() ? "Does not want: " : "Wants again: ") + topic.name(), null, message);
        }
    }

    // Mail that came back

    /** @param permanent false when it may work next time; the address is blocked after a few of those */
    void bounced(String email, boolean permanent, UUID message) {
        var row = db.fetchOne("UPDATE marketing.consent SET soft_bounces = soft_bounces + 1 WHERE email = ? RETURNING id, soft_bounces, blocked", email);
        if (row == null || row.get(2) != null || !permanent && row.get(1, Integer.class) < SOFT_BOUNCES) return;
        records.getObject().set(CONSENT, row.get(0, UUID.class), Map.of("blocked", "BOUNCE"), "blocked, mail came back");
        event(row.get(0, UUID.class), "BOUNCED", null, null, null, message);
    }

    void complained(String email, UUID message) {
        var row = db.fetchOne("SELECT id, blocked FROM marketing.consent WHERE email = ? FOR UPDATE", email);
        if (row == null || "COMPLAINT".equals(row.get(1))) return;
        records.getObject().set(CONSENT, row.get(0, UUID.class), Map.of("blocked", "COMPLAINT"), "blocked, marked as spam");
        event(row.get(0, UUID.class), "COMPLAINED", null, null, null, message);
    }

    void unblock(Rec consent) {
        var values = new HashMap<String, Object>();
        values.put("blocked", null);
        records.getObject().set(CONSENT, consent.id(), values, "unblocked");
        db.execute("UPDATE marketing.consent SET soft_bounces = 0 WHERE id = ?::uuid", consent.id());
        event(consent.id(), "UNBLOCKED", null, null, null, null);
    }

    // Reading

    Map<String, Status> of(Collection<String> emails) {
        var found = new HashMap<String, Status>();
        if (!emails.isEmpty()) db.resultQuery("""
                SELECT id, email, state, blocked, how, given_on, left_at, ARRAY(SELECT o.topic_id FROM marketing.topic_off o WHERE o.consent_id = c.id) FROM marketing.consent c WHERE email = ANY(?::text[])""", (Object) emails.toArray(String[]::new))
                .fetch(r -> new Status(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, java.time.LocalDate.class), r.get(6, OffsetDateTime.class), Set.of(r.get(7, UUID[].class))))
                .forEach(s -> found.put(s.email(), s));
        return found;
    }

    List<Event> events(UUID consent) {
        return db.resultQuery("""
                SELECT e.what, e.how, e.wording, e.source, u.name, c.name, e.at FROM marketing.consent_event e LEFT JOIN platform.app_user u ON u.id = e.user_id
                  LEFT JOIN marketing.message m ON m.id = e.message_id LEFT JOIN marketing.campaign c ON c.id = m.campaign_id WHERE e.consent_id = ?::uuid ORDER BY e.id DESC LIMIT 200""", consent)
                .fetch(r -> new Event(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, OffsetDateTime.class)));
    }
}
