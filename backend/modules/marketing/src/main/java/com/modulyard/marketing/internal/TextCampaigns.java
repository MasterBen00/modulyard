package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.TEXT_CAMPAIGN;
import static com.modulyard.marketing.Marketing.TEXT_CONSENT;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Texting;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** The same text to many phones, only to people who said yes to texts, and with a way to stop in each one. */
@Component
class TextCampaigns implements Jobs.Handler<TextCampaigns.Work> {

    static final String KIND = "marketing.text", STOP = "text stop";
    static final String[] HOW = {"WRITTEN", "In writing", "SPOKEN", "Spoken, such as by phone", "OTHER_SYSTEM", "Moved from another system", "PAGE", "On their own page"};

    record Work(UUID company, UUID campaign, UUID run) {}
    /** @param parts how many texts the service counts for one person */
    record View(String example, int length, int parts, boolean ready, String problem, Map<String, Long> people, List<Line> lines) {}
    record Line(UUID contact, String name, String phone, String state, String note, OffsetDateTime sentAt) {}
    record Permission(String company, String phone, boolean left, String backWording) {}
    private record Pick(UUID contact, UUID consent, String phone, String note) {}

    /** So many leave in one step, before others may work. */
    private static final int STEP = 50;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Access access;
    private final Settings settings;
    private final Audiences audiences;
    private final Addresses addresses;
    private final Company.Current companies;
    private final Texting texting;
    private final Jobs jobs;
    private final Notifications notifications;
    private final TransactionTemplate transaction;

    TextCampaigns(DSLContext db, ObjectProvider<Records> records, Access access, Settings settings, Audiences audiences, Addresses addresses, Company.Current companies, Texting texting, Jobs jobs, Notifications notifications, TransactionTemplate transaction) {
        this.db = db;
        this.records = records;
        this.access = access;
        this.settings = settings;
        this.audiences = audiences;
        this.addresses = addresses;
        this.companies = companies;
        this.texting = texting;
        this.jobs = jobs;
        this.notifications = notifications;
        this.transaction = transaction;
    }

    // Permission

    void checkConsent(Draft d) {
        if (!d.isNew() || d.text("phone") == null) return;
        var phone = texting.number(d.text("phone"));
        if (phone == null) {
            d.problem("phone", "Write a number that can be reached, with the code of the country, such as +880 1712 345678.");
            return;
        }
        d.set("phone", phone);
        d.set("state", "ALLOWED");
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('marketing.text ' || ? || ' ' || ?, 0))", Actor.current().requireCompany().toString(), phone);
        if (db.fetchOne("SELECT 1 FROM marketing.text_consent WHERE phone = ? LIMIT 1", phone) != null) d.problem("phone", "This number already has a permission record. Somebody who left can only come back by themselves, on the page behind the link in their text.");
        var today = companies.get().today();
        d.setIfEmpty("givenOn", today);
        if (d.date("givenOn").isAfter(today)) d.problem("givenOn", "This day has not come yet.");
        if ("PAGE".equals(d.text("how"))) d.problem("how", "Only our own page can record this.");
        if (d.get("contactId") == null) for (var c : db.fetch("SELECT id, phone FROM contacts.contact WHERE phone IS NOT NULL AND archived_at IS NULL AND right(regexp_replace(phone, '\\D', '', 'g'), 8) = right(?, 8) ORDER BY kind = 'PERSON' DESC, id", phone))
            if (phone.equals(texting.number(c.get(1, String.class)))) {
                d.set("contactId", c.get(0));
                break;
            }
    }

    void left(Rec consent) { leave(consent.id()); }

    private void leave(UUID consent) {
        // Waits for a text that is being handed over at this moment.
        if (db.fetchSingle("SELECT state FROM marketing.text_consent WHERE id = ?::uuid FOR UPDATE", consent).get(0).equals("LEFT")) return;
        records.getObject().set(TEXT_CONSENT, consent, Map.of("state", "LEFT", "leftAt", OffsetDateTime.now()), "wants no more texts");
    }

    /** @param what "leave", "back", or null to only look. Programs that check links open them too, so looking changes nothing. */
    Permission answer(UUID message, String what) {
        var row = db.fetchOne("SELECT consent_id FROM marketing.text_message WHERE id = ?::uuid AND consent_id IS NOT NULL", message);
        if (row == null) throw Problem.notFound();
        var id = row.get(0, UUID.class);
        var wording = "I want to get texts from " + companies.get().name() + " again.";
        if ("leave".equals(what)) leave(id);
        if ("back".equals(what) && db.fetchSingle("SELECT state FROM marketing.text_consent WHERE id = ?::uuid FOR UPDATE", id).get(0).equals("LEFT")) {
            var values = new HashMap<String, Object>(Map.of("state", "ALLOWED", "how", "PAGE", "wording", wording, "source", "Page behind the link in a text", "givenOn", companies.get().today()));
            values.put("leftAt", null);
            records.getObject().set(TEXT_CONSENT, id, values, "said yes again");
        }
        var now = db.fetchSingle("SELECT phone, state FROM marketing.text_consent WHERE id = ?::uuid", id);
        var phone = now.get(0, String.class);
        // Whoever holds an old text need not learn the whole number.
        return new Permission(companies.get().name(), phone.length() > 6 ? phone.substring(0, 4) + "..." + phone.substring(phone.length() - 3) : phone, now.get(1).equals("LEFT"), wording);
    }

    // Planning

    void check(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        if (d.text("text") != null && d.text("text").strip().length() > 400) d.problem("text", "Use at most 400 characters. The name of the company and the way to stop are added.");
        // A yes counts for what was read, so a change needs a new one.
        if (d.before() != null && (!java.util.Objects.equals(d.get("text"), d.before().get("text")) || !java.util.Objects.equals(d.get("audienceId"), d.before().get("audienceId")))) d.set("approvedById", null);
    }

    private String words(String company, String text, String name, UUID message) {
        var first = name == null || name.isBlank() ? "" : name.strip().split("\\s+")[0];
        var line = text.strip().replace("{first_name}", first).replaceAll("[ \\t]+([,.!?])", "$1");
        return (line.toLowerCase(java.util.Locale.ROOT).contains(company.toLowerCase(java.util.Locale.ROOT)) ? "" : company + ": ") + line + "\nNo more texts: " + addresses.textStop(message);
    }

    /** Letters outside the alphabet of phones make each part much shorter. */
    static int parts(String text) {
        boolean plain = text.chars().allMatch(c -> "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà^{}\\[~]|€".indexOf(c) >= 0);
        int length = text.length() + (plain ? (int) text.chars().filter(c -> "^{}\\[~]|€".indexOf(c) >= 0).count() : 0), one = plain ? 160 : 70, more = plain ? 153 : 67;
        return length <= one ? 1 : Math.ceilDiv(length, more);
    }

    private String problem(Rec c) {
        if (!texting.ready()) return "Connect a service for texts first, under Settings, Connections.";
        var audience = db.fetchSingle("SELECT archived_at IS NOT NULL, kind = 'FIXED' AND worked_out_at IS NULL FROM marketing.audience WHERE id = ?::uuid", c.link("audienceId"));
        if (audience.get(0, Boolean.class)) return "The audience was archived. Choose another one.";
        if (audience.get(1, Boolean.class)) return "The fixed audience is still empty. Open it and fix who is in it.";
        if (words(companies.get().name(), c.text("text"), "Maximiliana", c.id()).length() > Texting.LONGEST) return "With the name and the address to stop, this is longer than " + Texting.LONGEST + " characters. Make it shorter.";
        if (settings.get().approval() && c.get("approvedById") == null) return "Another person has to approve this campaign first. After a change it needs a new yes.";
        return null;
    }

    boolean waitsForApproval(Rec c) { return c.is("state", "DRAFT") && !c.archived() && settings.get().approval() && c.get("approvedById") == null; }

    void approve(Rec c) { set(c.id(), "approved", "approvedById", Actor.current().userId()); }

    void start(Rec c) {
        access.edit(TEXT_CAMPAIGN, c.id());
        // The texts go to people from all contacts, whoever presses the button.
        Access.allContacts();
        var problem = problem(c);
        if (problem != null) throw Problem.conflict(problem);
        if (settings.get().approval() && Actor.current().userId() != null && Actor.current().userId().equals(c.get("approvedById"))) throw Problem.conflict("You approved this campaign, so another person has to start it.");
        var now = OffsetDateTime.now();
        var at = (OffsetDateTime) c.get("sendAt");
        if (at != null && at.isAfter(now.plusYears(1))) throw Problem.conflict("Choose a moment within a year.");
        set(c.id(), at != null && at.isAfter(now) ? "planned for " + companies.get().moment(at) : "started", "state", "SENDING", "stopReason", null);
        work(c.id(), at != null && at.isAfter(now) ? at : now);
    }

    void pause(Rec c) {
        access.edit(TEXT_CAMPAIGN, c.id());
        db.execute("UPDATE marketing.text_campaign SET run = NULL WHERE id = ?::uuid", c.id());
        set(c.id(), "paused", "state", "PAUSED");
    }

    void resume(Rec c) {
        access.edit(TEXT_CAMPAIGN, c.id());
        set(c.id(), "continued", "state", "SENDING", "stopReason", null);
        var at = (OffsetDateTime) c.get("sendAt");
        work(c.id(), at != null && at.isAfter(OffsetDateTime.now()) ? at : OffsetDateTime.now());
    }

    void stop(Rec c) {
        access.edit(TEXT_CAMPAIGN, c.id());
        db.execute("UPDATE marketing.text_message SET state = 'SKIPPED', note = 'The campaign was stopped before this one left.' WHERE campaign_id = ?::uuid AND state = 'WAITING'", c.id());
        db.execute("UPDATE marketing.text_campaign SET run = NULL WHERE id = ?::uuid", c.id());
        set(c.id(), "stopped", "state", "STOPPED", "finishedAt", OffsetDateTime.now(), "stopReason", "Stopped by hand.");
    }

    private void set(UUID id, String action, Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        records.getObject().set(TEXT_CAMPAIGN, id, values, action);
    }

    private void work(UUID id, OffsetDateTime when) {
        var run = db.fetchSingle("UPDATE marketing.text_campaign SET run = gen_random_uuid() WHERE id = ?::uuid RETURNING run", id).get(0, UUID.class);
        jobs.addAt(KIND, new Work(Actor.current().requireCompany(), id, run), when);
    }

    /** Who gets it, and for everybody else why not. */
    private void choose(UUID audience, List<Pick> in, List<Pick> out) {
        var one = audiences.get(audience);
        var company = companies.get();
        var known = db.resultQuery("SELECT phone, id, state, given_on, left_at FROM marketing.text_consent").fetchMap(r -> r.get(0, String.class));
        var taken = new HashSet<String>();
        for (var p : audiences.reach(one)) {
            var phone = p.phone() == null ? null : texting.number(p.phone());
            var c = phone == null ? null : known.get(phone);
            String why = p.archived() ? "This contact was archived." : p.phone() == null ? "This contact has no phone number." : phone == null ? "The number " + p.phone() + " cannot be reached."
                    : c == null ? "No permission for texts is recorded for " + phone + "." : c.get(2).equals("LEFT") ? "Left on " + company.moment(c.get(4, OffsetDateTime.class)) + "."
                    : !taken.add(phone) ? "Somebody else with the same number gets the one copy." : null;
            if (why != null) out.add(new Pick(p.id(), null, phone, why));
            else in.add(new Pick(p.id(), c.get(1, UUID.class), phone, "Is in \"" + one.name() + "\", and said yes on " + company.date(c.get(3, java.time.LocalDate.class)) + "."));
        }
    }

    View view(UUID id) {
        var c = access.see(TEXT_CAMPAIGN, id);
        var company = companies.get();
        var example = words(company.name(), c.text("text"), "Rima", id);
        var problem = c.is("state", "DRAFT") ? problem(c) : null;
        boolean all = Actor.current().scopeOf(Contacts.CONTACT + ".view").filter(s -> s == com.modulyard.platform.Scope.ALL).isPresent();
        var people = new TreeMap<String, Long>();
        var lines = new ArrayList<Line>();
        if (all && db.fetchSingle("SELECT NOT begun FROM marketing.text_campaign WHERE id = ?::uuid", id).get(0, Boolean.class)) {
            var in = new ArrayList<Pick>();
            var out = new ArrayList<Pick>();
            choose(c.link("audienceId"), in, out);
            people.put("WAITING", (long) in.size());
            people.put("LEFT_OUT", (long) out.size());
        } else if (all) {
            db.fetch("SELECT state, count(*) FROM marketing.text_message WHERE campaign_id = ?::uuid GROUP BY state", id).forEach(r -> people.put(r.get(0, String.class), r.get(1, Long.class)));
            lines.addAll(db.resultQuery("""
                    SELECT m.contact_id, k.name, m.phone, m.state, m.note, m.sent_at FROM marketing.text_message m JOIN contacts.contact k ON k.id = m.contact_id WHERE m.campaign_id = ?::uuid
                     ORDER BY m.state = 'LEFT_OUT', m.id LIMIT 200""", id).fetch(r -> new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, OffsetDateTime.class))));
        }
        return new View(example, example.length(), parts(example), problem == null, problem, all ? people : null, lines);
    }

    // Sending

    @Override public String kind() { return KIND; }
    @Override public Class<Work> payloadType() { return Work.class; }

    /** Each step is saved at once with its texts, which wait in the list of the connection. So a stop in between neither loses a text nor sends it twice. */
    @Override
    public void run(Work work) {
        try (var ignored = Actor.enter(Actor.system(work.company()))) {
            transaction.executeWithoutResult(s -> {
                var again = step(work);
                if (again != null) jobs.addAt(KIND, work, again);
            });
        }
    }

    private OffsetDateTime step(Work work) {
        var id = work.campaign();
        var now = OffsetDateTime.now();
        // One at a time for each company, so the speed limit also holds with several campaigns.
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('marketing.text ' || ?, 0))", work.company().toString());
        var c = db.fetchOne("SELECT state, run, begun, audience_id, text FROM marketing.text_campaign WHERE id = ?::uuid FOR UPDATE", id);
        if (c == null || !work.run().equals(c.get(1)) || !c.get(0).equals("SENDING")) return null;
        if (settings.off()) return now.plusHours(1);
        var all = settings.get();
        if (!texting.ready()) {
            halt(id, "No service for texts is connected any more.");
            return null;
        }
        if (!c.get(2, Boolean.class)) begin(id, c.get(3, UUID.class));
        var quiet = settings.quietUntil(now.atZoneSameInstant(companies.get().timeZone()));
        if (quiet.isPresent()) return quiet.get();
        int room = all.perHour() - db.fetchSingle("SELECT count(*) FROM marketing.text_message WHERE sent_at > now() - interval '1 hour'").get(0, Integer.class);
        if (room <= 0) return now.plusMinutes(5);
        var company = companies.get().name();
        for (var m : db.fetch("""
                SELECT m.id, m.phone, m.consent_id, k.name FROM marketing.text_message m JOIN contacts.contact k ON k.id = m.contact_id WHERE m.campaign_id = ?::uuid AND m.state = 'WAITING' ORDER BY m.id LIMIT ?""", id, Math.min(room, STEP))) {
            var message = m.get(0, UUID.class);
            var phone = m.get(1, String.class);
            // Somebody may have left since the campaign began.
            var allowed = db.fetchSingle("SELECT state = 'ALLOWED' FROM marketing.text_consent WHERE id = ?::uuid FOR UPDATE", m.get(2)).get(0, Boolean.class);
            String why = !allowed ? "Left before this one was sent." : all.perPerson() != null && db.fetchSingle("SELECT count(*) FROM marketing.text_message WHERE phone = ? AND sent_at > now() - interval '7 days'", phone).get(0, Integer.class) >= all.perPerson()
                    ? "Got " + all.perPerson() + " in the last 7 days, which is the most." : null;
            if (why == null && !texting.send(phone, words(company, c.get(4, String.class), m.get(3, String.class), message), "marketing.text " + message)) why = "This number cannot be reached.";
            if (why == null) db.execute("UPDATE marketing.text_message SET state = 'SENT', sent_at = now() WHERE id = ?::uuid", message);
            else db.execute("UPDATE marketing.text_message SET state = 'SKIPPED', note = ? WHERE id = ?::uuid", why, message);
        }
        if (db.fetchOne("SELECT 1 FROM marketing.text_message WHERE campaign_id = ?::uuid AND state = 'WAITING' LIMIT 1", id) != null) return now.plusSeconds(Math.max(1, STEP * 3600L / all.perHour()));
        db.execute("UPDATE marketing.text_campaign SET run = NULL WHERE id = ?::uuid", id);
        set(id, "sent", "state", "SENT", "finishedAt", now);
        return null;
    }

    private void begin(UUID id, UUID audience) {
        var in = new ArrayList<Pick>();
        var out = new ArrayList<Pick>();
        choose(audience, in, out);
        for (var list : List.of(in, out)) {
            var batch = db.batch("INSERT INTO marketing.text_message (company_id, campaign_id, contact_id, consent_id, phone, state, note) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?)");
            for (var p : list) batch = batch.bind(Actor.current().requireCompany(), id, p.contact(), p.consent(), p.phone(), list == in ? "WAITING" : "LEFT_OUT", p.note());
            if (!list.isEmpty()) batch.execute();
        }
        db.execute("UPDATE marketing.text_campaign SET begun = true WHERE id = ?::uuid", id);
        set(id, "began with " + in.size() + " people", "startedAt", OffsetDateTime.now());
    }

    private void halt(UUID id, String why) {
        db.execute("UPDATE marketing.text_campaign SET run = NULL WHERE id = ?::uuid", id);
        set(id, "paused by itself: " + why, "state", "PAUSED", "stopReason", why);
        var c = records.getObject().get(TEXT_CAMPAIGN, id);
        if (c.get("ownerId") != null) notifications.remind(Notifications.Kind.ALERT, List.of((UUID) c.get("ownerId")), "Text campaign \"" + c.text("name") + "\" was paused. " + why, TEXT_CAMPAIGN, id);
    }
}
