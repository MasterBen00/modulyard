package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.CAMPAIGN;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Plans campaigns, works out who gets one, and starts, pauses and ends them. {@link Sending} does the sending. */
@Component
class Campaigns {

    /** @param people how many get it and how many are left out for each reason, or null when the person may not see all contacts */
    record Check(boolean ready, List<Design.Issue> issues, Map<String, Long> people) {}

    private static final int BATCH = 1000, FEWEST_BOUNCES = 5;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Access access;
    private final Settings settings;
    private final Designs designs;
    private final Audiences audiences;
    private final Company.Current companies;
    private final Jobs jobs;
    private final Notifications notifications;

    Campaigns(DSLContext db, ObjectProvider<Records> records, Access access, Settings settings, Designs designs, Audiences audiences, Company.Current companies, Jobs jobs, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.access = access;
        this.settings = settings;
        this.designs = designs;
        this.audiences = audiences;
        this.companies = companies;
        this.jobs = jobs;
        this.notifications = notifications;
    }

    void check(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        if (d.number("cost") != null && d.number("cost").signum() < 0) d.problem("cost", "This cannot be below zero.");
        range(d, "perHour", 1, 20_000);
        if (d.yes("forJourneys")) {
            if (d.yes("test") || d.get("controlShare") != null) d.problem("forJourneys", "A mail for journeys has no test and no group that gets nothing.");
            if (d.get("audienceId") != null) d.problem("audienceId", "The journey decides who gets it, so leave this empty.");
        } else if (d.before() != null && Boolean.TRUE.equals(d.before().get("forJourneys")) && db.fetchOne("SELECT 1 FROM marketing.journey_step WHERE campaign_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("forJourneys", "A journey uses this mail.");
        if (d.yes("test")) {
            d.setIfEmpty("testShare", 20);
            d.setIfEmpty("testHours", 4);
            d.setIfEmpty("testBy", "CLICKS");
        }
        range(d, "testShare", 2, 100);
        range(d, "testHours", 1, 168);
        range(d, "controlShare", 1, 50);
    }

    private static void range(Draft d, String field, int from, int to) {
        if (d.get(field) instanceof Number n && (n.intValue() < from || n.intValue() > to)) d.problem(field, "Use between " + from + " and " + to + ".");
    }

    // Before it starts

    List<Design.Issue> issues(UUID id) {
        var c = db.fetchSingle("SELECT c.audience_id, a.archived_at IS NOT NULL, c.topic_id, c.test, c.test_by, a.kind = 'FIXED' AND a.worked_out_at IS NULL, c.for_journeys FROM marketing.campaign c LEFT JOIN marketing.audience a ON a.id = c.audience_id WHERE c.id = ?::uuid", id);
        var found = new ArrayList<Design.Issue>();
        if (c.get(6, Boolean.class)) {}
        else if (c.get(0) == null) found.add(new Design.Issue(true, "Choose an audience.", null, null));
        else if (c.get(1, Boolean.class)) found.add(new Design.Issue(true, "The audience was archived. Choose another one.", null, null));
        else if (Boolean.TRUE.equals(c.get(5, Boolean.class))) found.add(new Design.Issue(true, "The fixed audience is still empty. Open it and fix who is in it.", null, null));
        if (settings.get().postalAddress() == null) found.add(new Design.Issue(true, "Add your postal address in the marketing settings. Every campaign mail must show it.", null, null));
        if (c.get(2) == null) found.add(new Design.Issue(false, "Choose a topic, so people can stop only this kind of mail and not everything.", null, null));
        boolean test = c.get(3, Boolean.class);
        found.addAll(designs.issues(id, test));
        if (test && "CLICKS".equals(c.get(4))) for (var letter : List.of("A", "B")) {
            if (Design.links(designs.get(new Designs.Place(CAMPAIGN, id, letter)).blocks()).isEmpty()) found.add(new Design.Issue(true, "It has no link, so clicks cannot choose the winner. Add a link, or choose the winner by hand.", letter, null));
        }
        if (settings.get().approval() && !approved(id)) found.add(new Design.Issue(true, "Another person has to approve this campaign first. After a change it needs a new yes.", null, null));
        return found;
    }

    private static final String PRINT = """
            (SELECT md5(ROW(c.audience_id, c.topic_id, c.tag_links, c.test, c.test_share, c.test_hours, c.test_by, c.control_share)::text || coalesce((SELECT string_agg(ROW(v.letter, v.subject, v.preview, v.blocks)::text, '' ORDER BY v.letter)
               FROM marketing.campaign_version v WHERE v.campaign_id = c.id), '') || CASE WHEN c.for_journeys THEN 'journeys' ELSE '' END))""";

    private boolean approved(UUID id) { return db.fetchSingle("SELECT approved_print IS NOT DISTINCT FROM " + PRINT + " FROM marketing.campaign c WHERE id = ?::uuid", id).get(0, Boolean.class); }

    boolean waitsForApproval(Rec campaign) { return campaign.is("state", "DRAFT") && !campaign.archived() && settings.get().approval() && !approved(campaign.id()); }

    void approve(Rec campaign) {
        access.see(CAMPAIGN, campaign.id());
        set(campaign.id(), "approved", "approvedById", Actor.current().userId(), "approvedAt", OffsetDateTime.now());
        db.execute("UPDATE marketing.campaign c SET approved_print = " + PRINT + " WHERE id = ?::uuid", campaign.id());
        tell(campaign.id(), "was approved. It can start now.");
    }

    Check check(UUID id) {
        var campaign = access.see(CAMPAIGN, id);
        var issues = issues(id);
        var people = new HashMap<String, Long>();
        boolean all = Actor.current().scopeOf("contacts.contact.view").filter(s -> s == com.modulyard.platform.Scope.ALL).isPresent();
        if (all && campaign.link("audienceId") != null) for (var pick : audiences.choose(audiences.get(campaign.link("audienceId")), campaign.link("topicId"), Integer.MAX_VALUE)) people.merge(pick.reason(), 1L, Long::sum);
        return new Check(issues.stream().noneMatch(Design.Issue::stop), issues, all ? people : null);
    }

    private Rec change(UUID id) {
        Actor.current().require(MarketingTypes.SEND);
        return access.edit(CAMPAIGN, id);
    }

    /** @param at a time in the company's own time zone, or null for now */
    void schedule(UUID id, LocalDateTime at) {
        if (!change(id).is("state", "DRAFT")) throw Problem.conflict("This campaign was already planned. Reload to see what changed.");
        // The mail goes to people from all contacts, whoever presses the button.
        Access.allContacts();
        var company = companies.get();
        var now = OffsetDateTime.now();
        var when = at == null ? now : at.atZone(company.timeZone()).toOffsetDateTime();
        if (at != null && when.isBefore(now)) throw Problem.invalidField("sendAt", "This moment has passed. It is " + company.moment(now) + " in " + company.timeZone() + ".");
        if (when.isAfter(now.plusYears(1))) throw Problem.invalidField("sendAt", "Choose a moment within a year.");
        var stops = issues(id).stream().filter(Design.Issue::stop).toList();
        if (!stops.isEmpty()) throw Problem.invalid("This campaign cannot start yet. " + stops.getFirst().text());
        if (settings.get().approval() && Actor.current().userId().equals(records.getObject().get(CAMPAIGN, id).get("approvedById"))) throw Problem.conflict("You approved this campaign, so another person has to start it.");
        set(id, at == null ? "started" : "planned for " + company.moment(when), "state", "SCHEDULED", "sendAt", when, "stopReason", null);
        work(id, when);
    }

    private void set(UUID id, String action, Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        records.getObject().set(CAMPAIGN, id, values, action);
    }

    /** Starts a new chain of jobs. An older one ends by itself, so there is never more than one. */
    void work(UUID id, OffsetDateTime when) {
        var run = db.fetchSingle("UPDATE marketing.campaign SET run = gen_random_uuid(), worked_at = now(), mail_failures = 0 WHERE id = ?::uuid RETURNING run", id).get(0, UUID.class);
        db.execute("UPDATE marketing.message SET not_before = NULL WHERE campaign_id = ?::uuid AND state = 'WAITING' AND not_before IS NOT NULL", id);
        jobs.addAt(Sending.KIND, new Sending.Work(Actor.current().requireCompany(), id, run), when);
    }

    // The buttons

    void unschedule(Rec campaign) {
        change(campaign.id());
        set(campaign.id(), "taken back to change it", "state", "DRAFT", "sendAt", null);
        end(campaign.id());
    }

    void pause(Rec campaign) {
        change(campaign.id());
        set(campaign.id(), "paused", "state", "PAUSED", "stopReason", null);
        end(campaign.id());
    }

    void resume(Rec campaign) {
        change(campaign.id());
        set(campaign.id(), "continued", "state", "SENDING", "stopReason", null);
        work(campaign.id(), OffsetDateTime.now());
    }

    void stop(Rec campaign) {
        change(campaign.id());
        db.execute("UPDATE marketing.message SET state = 'SKIPPED', note = 'The campaign was stopped before this one left.' WHERE campaign_id = ?::uuid AND state IN ('WAITING', 'HELD')", campaign.id());
        set(campaign.id(), "stopped", "state", "STOPPED", "finishedAt", OffsetDateTime.now(), "stopReason", "Stopped by hand.");
        end(campaign.id());
    }

    private void end(UUID id) { db.execute("UPDATE marketing.campaign SET run = NULL WHERE id = ?::uuid", id); }

    /** The system stops the sending and tells the owner why. They can continue it. */
    void halt(UUID id, String why) {
        set(id, "paused by itself: " + why, "state", "PAUSED", "stopReason", why);
        end(id);
        tell(id, "was paused. " + why);
    }

    private void tell(UUID id, String what) {
        var campaign = records.getObject().get(CAMPAIGN, id);
        if (campaign.get("ownerId") != null) notifications.remind(Notifications.Kind.ALERT, List.of((UUID) campaign.get("ownerId")), "Campaign \"" + campaign.text("name") + "\" " + what, CAMPAIGN, id);
    }

    /** Pauses when too much mail comes back, before mail providers start to refuse everything from this company. */
    void watchBounces(UUID id) {
        db.fetchSingle("SELECT 1 FROM marketing.campaign WHERE id = ?::uuid FOR UPDATE", id);
        var c = db.fetchSingle("SELECT (SELECT state FROM marketing.campaign WHERE id = ?::uuid), count(*) FILTER (WHERE sent_at IS NOT NULL OR state = 'FAILED'), count(*) FILTER (WHERE bounced_at IS NOT NULL) FROM marketing.message WHERE campaign_id = ?::uuid", id, id);
        long tried = c.get(1, Long.class), back = c.get(2, Long.class);
        if (c.get(0, String.class).matches("SENDING|CHOOSING") && back >= FEWEST_BOUNCES && back * 100 > tried * settings.get().bouncePercent())
            halt(id, back + " of " + tried + " mails came back. Check where the addresses came from before you continue.");
    }

    // Starting. The caller holds a lock on the campaign.

    /** Works out the audience and gives everybody their one message. @return false when it could not start */
    boolean begin(UUID id) {
        var stops = issues(id).stream().filter(Design.Issue::stop).toList();
        if (!stops.isEmpty()) {
            set(id, "not started", "state", "DRAFT", "sendAt", null, "stopReason", stops.getFirst().text());
            end(id);
            tell(id, "could not start. " + stops.getFirst().text());
            return false;
        }
        if (forJourneys(id)) {
            links(id, "A");
            db.execute("UPDATE marketing.campaign SET audience_text = 'People in journeys' WHERE id = ?::uuid", id);
            set(id, "ready for journeys", "state", "SENDING", "startedAt", OffsetDateTime.now());
            return true;
        }
        var c = db.fetchSingle("SELECT audience_id, topic_id, test, test_share, control_share FROM marketing.campaign WHERE id = ?::uuid", id);
        var audience = audiences.get(c.get(0, UUID.class));
        var picks = audiences.choose(audience, c.get(1, UUID.class), Integer.MAX_VALUE);
        var company = Actor.current().requireCompany();

        // In a random order, so both versions of a test, and those who get nothing, are comparable people.
        var included = new ArrayList<>(picks.stream().filter(Audiences.Pick::included).toList());
        Collections.shuffle(included);
        int held = c.get(4) == null ? 0 : Math.min(Math.round(included.size() * c.get(4, Integer.class) / 100f), Math.max(0, included.size() - 1));
        var control = new java.util.HashSet<UUID>();
        for (int i = 0; i < held; i++) control.add(included.removeLast().contact());

        var why = new ArrayList<Object[]>();
        for (var p : picks) {
            boolean out = control.contains(p.contact());
            why.add(new Object[] {company, id, p.contact(), p.included() && !out, out ? "CONTROL" : p.reason(), out ? "In the group that gets nothing, to compare." : p.detail()});
        }
        insert("INSERT INTO marketing.selection (company_id, campaign_id, contact_id, included, reason, detail) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?)", why);

        boolean test = c.get(2, Boolean.class) && included.size() >= 2;
        int tested = test ? Math.clamp(2 * Math.round(included.size() * c.get(3, Integer.class) / 200f), 2, included.size()) : included.size();
        if (test && c.get(3, Integer.class) == 100) tested = included.size();
        var messages = new ArrayList<Object[]>();
        for (int i = 0; i < included.size(); i++) {
            var p = included.get(i);
            boolean now = i < tested;
            messages.add(new Object[] {company, id, p.contact(), p.consent(), p.email(), now ? test && i % 2 == 1 ? "B" : "A" : null, now ? "WAITING" : "HELD", i});
        }
        insert("INSERT INTO marketing.message (company_id, campaign_id, contact_id, consent_id, email, letter, state, place) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?) ON CONFLICT (company_id, campaign_id, email) DO NOTHING", messages);
        links(id, test ? new String[] {"A", "B"} : new String[] {"A"});
        db.execute("UPDATE marketing.campaign SET audience_text = ? WHERE id = ?::uuid", "\"" + audience.name() + "\", " + (audience.kind().equals("LIVE") ? audiences.words(audience.filters()) : "fixed on " + companies.get().moment(audience.workedOutAt())), id);
        if (included.isEmpty()) {
            set(id, "nobody could get it", "state", "STOPPED", "startedAt", OffsetDateTime.now(), "finishedAt", OffsetDateTime.now(), "stopReason", "Nobody in the audience could get it. Look under \"Who and why\".");
            end(id);
            tell(id, "went to nobody. Look why each person was left out.");
            return false;
        }
        set(id, "sending began", "state", "SENDING", "startedAt", OffsetDateTime.now());
        return true;
    }

    private void links(UUID id, String... letters) {
        for (var letter : letters) for (var url : Design.links(designs.get(new Designs.Place(CAMPAIGN, id, letter)).blocks()))
            db.execute("INSERT INTO marketing.mail_link (company_id, campaign_id, letter, url) VALUES (?::uuid, ?::uuid, ?, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), id, letter, url);
    }

    boolean forJourneys(UUID id) { return db.fetchSingle("SELECT for_journeys FROM marketing.campaign WHERE id = ?::uuid", id).get(0, Boolean.class); }

    /** Nothing is left to send now. The next person starts a new chain of jobs. */
    void rest(UUID id) { end(id); }

    /** Gives one more person this mail, once. The caller holds a lock on the campaign. @return their message */
    UUID addOne(UUID id, UUID contact, UUID consent, String email, String journey) {
        var company = Actor.current().requireCompany();
        db.execute("INSERT INTO marketing.selection (company_id, campaign_id, contact_id, included, reason, detail) VALUES (?::uuid, ?::uuid, ?::uuid, true, 'INCLUDED', ?) ON CONFLICT DO NOTHING", company, id, contact, "Is in the journey \"" + journey + "\".");
        var made = db.execute("INSERT INTO marketing.message (company_id, campaign_id, contact_id, consent_id, email, letter, state, place) SELECT ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, 'A', 'WAITING', coalesce(max(place), -1) + 1 FROM marketing.message WHERE campaign_id = ?::uuid ON CONFLICT (company_id, campaign_id, email) DO NOTHING", company, id, contact, consent, email, id);
        var c = db.fetchSingle("SELECT state, run FROM marketing.campaign WHERE id = ?::uuid", id);
        if (made > 0 && c.get(1) == null && c.get(0).equals("SENDING")) work(id, OffsetDateTime.now());
        return db.fetchSingle("SELECT id FROM marketing.message WHERE campaign_id = ?::uuid AND email = ?", id, email).get(0, UUID.class);
    }

    private void insert(String sql, List<Object[]> rows) {
        for (int i = 0; i < rows.size(); i += BATCH) {
            var batch = db.batch(sql);
            for (var row : rows.subList(i, Math.min(i + BATCH, rows.size()))) batch = batch.bind(row);
            batch.execute();
        }
    }

    // The test of two versions

    /** @return when to look again, or null when a person must choose */
    OffsetDateTime testDone(UUID id) {
        boolean byClicks = db.fetchSingle("SELECT test_by = 'CLICKS' FROM marketing.campaign WHERE id = ?::uuid", id).get(0, Boolean.class);
        set(id, "test sent", "state", "CHOOSING");
        if (!byClicks) {
            tell(id, "is waiting for you. Choose which version the others get.");
            return null;
        }
        return db.fetchSingle("UPDATE marketing.campaign SET choose_at = now() + make_interval(hours => test_hours) WHERE id = ?::uuid RETURNING choose_at", id).get(0, OffsetDateTime.class);
    }

    /** Only clicks count. Opens are an estimate, so they never choose. @return false when a person must choose */
    boolean chooseByClicks(UUID id) {
        var rates = new HashMap<String, BigDecimal>();
        for (var r : db.fetch("SELECT letter, count(*) FILTER (WHERE clicked_at IS NOT NULL)::numeric / nullif(count(*) FILTER (WHERE sent_at IS NOT NULL AND bounced_at IS NULL), 0) FROM marketing.message WHERE campaign_id = ?::uuid AND letter IS NOT NULL GROUP BY letter", id))
            rates.put(r.get(0, String.class), r.get(1) == null ? BigDecimal.ZERO : r.get(1, BigDecimal.class));
        int more = rates.getOrDefault("A", BigDecimal.ZERO).compareTo(rates.getOrDefault("B", BigDecimal.ZERO));
        if (more == 0) {
            db.execute("UPDATE marketing.campaign SET choose_at = NULL WHERE id = ?::uuid", id);
            tell(id, "has no clear winner, as both versions got equal clicks. Choose which one the others get.");
            return false;
        }
        win(id, more > 0 ? "A" : "B", "won by clicks");
        return true;
    }

    private void win(UUID id, String letter, String how) {
        db.execute("UPDATE marketing.message SET letter = ?, state = 'WAITING' WHERE campaign_id = ?::uuid AND state = 'HELD'", letter, id);
        set(id, "version " + letter + " " + how, "state", "SENDING", "winner", letter);
    }

    void choose(UUID id, String letter) {
        if (!change(id).is("state", "CHOOSING")) throw Problem.conflict("There is nothing to choose now. Reload to see what changed.");
        if (letter == null || !letter.matches("[AB]")) throw Problem.invalidField("letter", "Choose A or B.");
        win(id, letter, "chosen by hand");
        work(id, OffsetDateTime.now());
    }

    void finish(UUID id) {
        set(id, "all sent", "state", "SENT", "finishedAt", OffsetDateTime.now());
        end(id);
        var c = db.fetchSingle("SELECT count(*) FILTER (WHERE state = 'SENT'), count(*) FILTER (WHERE state <> 'SENT') FROM marketing.message WHERE campaign_id = ?::uuid", id);
        tell(id, "is finished. " + c.get(0) + " sent" + (c.get(1, Long.class) == 0 ? "." : ", " + c.get(1) + " not sent."));
    }

    // Afterwards

    void saveCost(UUID id, BigDecimal cost, String note) {
        access.edit(CAMPAIGN, id);
        if (cost != null && (cost.signum() < 0 || cost.precision() - cost.scale() > 12)) throw Problem.invalidField("cost", "Enter an amount that is not below zero.");
        if (note != null && note.length() > 20_000) throw Problem.invalidField("note", "Use at most 20,000 characters.");
        set(id, "cost or note changed", "cost", cost, "note", Texts.lines(note));
    }

    UUID copy(UUID id) {
        var from = access.see(CAMPAIGN, id);
        var values = new HashMap<String, Object>();
        for (var field : List.of("audienceId", "topicId", "perHour", "tagLinks", "forJourneys", "test", "testShare", "testHours", "testBy", "controlShare")) values.put(field, from.get(field));
        var name = from.text("name");
        values.put("name", "Copy of " + (name.length() > 450 ? name.substring(0, 450) : name));
        var copy = records.getObject().create(CAMPAIGN, values);
        db.execute("INSERT INTO marketing.campaign_version (company_id, campaign_id, letter, subject, preview, blocks) SELECT company_id, ?::uuid, letter, subject, preview, blocks FROM marketing.campaign_version WHERE campaign_id = ?::uuid", copy, id);
        return copy;
    }
}
