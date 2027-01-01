package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Addresses under /api/m/ also work with an API key. */
@RestController
@RequestMapping("/api/m/marketing")
class MarketingController {

    record SettingsView(Settings.All settings, String company, String timeZone, boolean topics) {}
    record Preview(Designs.Content content, UUID contact, boolean dark) {}
    record DesignView(Designs.Content content, boolean changeable, String name, String pictures, boolean test) {}
    record Planned(LocalDateTime sendAt) {}
    record Winner(String letter) {}
    record Cost(BigDecimal cost, String note) {}
    record Test(String letter, UUID contact, List<UUID> people) {}
    /** @param opened an estimate */
    record Counts(String letter, long people, long sent, long delivered, long opened, long clicked, long replied, long left, long bounced, long complained, long waiting, long notSent, long unsure) {}
    record LinkCount(UUID id, String letter, String url, long people, long programs) {}
    record CampaignView(String state, String audience, String timeZone, OffsetDateTime sendAt, OffsetDateTime startedAt, OffsetDateTime finishedAt, OffsetDateTime chooseAt, String stopReason, boolean test, String testBy, String winner, Map<String, String> subjects, Counts all,
            List<Counts> versions, List<LinkCount> links, long leftOut, long answers, long leads, BigDecimal cost, String note, BigDecimal income, String incomeAbout) {}
    record Person(UUID contact, String name, String email, boolean included, String reason, String detail, String letter, String state, String note, OffsetDateTime sentAt, boolean opened, boolean clicked, boolean replied, boolean left, boolean bounced, boolean complained) {}
    record People(List<Person> rows, long total) {}
    record AudienceView(String kind, List<Audiences.Filter> filters, String words, OffsetDateTime workedOutAt, Map<String, Long> counts, List<Audiences.Pick> people) {}
    record Filters(List<Audiences.Filter> filters) {}
    record ConsentView(List<Consents.Event> events, List<Consents.Topic> topics) {}
    record Off(List<UUID> off) {}
    record Got(UUID campaign, String name, boolean included, String detail, String state, String note, OffsetDateTime at, boolean clicked) {}
    record ContactView(String email, UUID consent, String state, String blocked, String how, LocalDate givenOn, List<Got> campaigns) {}
    record FormView(String address, boolean open, long answers, boolean crm) {}
    record LinkView(String address, long people, long presses, long programs, long answers) {}
    record EntryView(UUID lead, UUID link, String linkName) {}

    private static final int PAGE = 50;

    private final DSLContext db;
    private final Access access;
    private final Settings settings;
    private final Designs designs;
    private final Campaigns campaigns;
    private final Audiences audiences;
    private final Consents consents;
    private final Sending sending;
    private final Results results;
    private final Pictures pictures;
    private final Income income;
    private final CrmLink crm;
    private final Addresses addresses;
    private final Company.Current companies;
    private final TextCampaigns texts;

    MarketingController(DSLContext db, Access access, Settings settings, Designs designs, Campaigns campaigns, Audiences audiences, Consents consents, Sending sending, Results results, Pictures pictures, Income income, CrmLink crm, Addresses addresses, Company.Current companies, TextCampaigns texts) {
        this.db = db;
        this.access = access;
        this.settings = settings;
        this.designs = designs;
        this.campaigns = campaigns;
        this.audiences = audiences;
        this.consents = consents;
        this.sending = sending;
        this.results = results;
        this.pictures = pictures;
        this.income = income;
        this.crm = crm;
        this.addresses = addresses;
        this.companies = companies;
        this.texts = texts;
    }

    @GetMapping("/text-campaigns/{id}")
    @Transactional(readOnly = true)
    public TextCampaigns.View textCampaign(@PathVariable UUID id) { return texts.view(id); }

    // Settings

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public SettingsView settings() {
        Actor.current().require(MarketingTypes.SETTINGS);
        var company = companies.get();
        return new SettingsView(settings.get(), company.name(), company.timeZone().getId(), db.fetchOne("SELECT 1 FROM marketing.topic WHERE archived_at IS NULL LIMIT 1") != null);
    }

    @PutMapping("/settings")
    @Transactional
    public void settings(@RequestBody Settings.All all) {
        Actor.current().require(MarketingTypes.SETTINGS);
        settings.save(all);
    }

    // The designer, for campaigns, templates and form pages

    private static Designs.Place place(String type, UUID id, String letter) {
        return switch (type) {
            case "campaign" -> new Designs.Place(CAMPAIGN, id, "B".equals(letter) ? "B" : "A");
            case "template" -> new Designs.Place(TEMPLATE, id, null);
            case "form" -> new Designs.Place(FORM, id, null);
            default -> throw Problem.notFound();
        };
    }

    @GetMapping("/designs/{type}/{id}")
    @Transactional(readOnly = true)
    public DesignView design(@PathVariable String type, @PathVariable UUID id, @RequestParam(required = false) String letter) {
        var place = place(type, id, letter);
        var record = access.see(place.type(), id);
        boolean draft = !place.type().equals(CAMPAIGN) || record.is("state", "DRAFT");
        return new DesignView(designs.get(place), draft && !record.archived() && Actor.current().can(place.type() + ".edit"), record.text("name"), "/api/open/marketing/picture/" + Actor.current().companyId() + "/", record.yes("test"));
    }

    @PutMapping("/designs/{type}/{id}")
    @Transactional
    public void design(@PathVariable String type, @PathVariable UUID id, @RequestParam(required = false) String letter, @RequestBody Designs.Content content) { designs.save(place(type, id, letter), content); }

    @PostMapping("/designs/preview")
    @Transactional(readOnly = true)
    public Design.Mail preview(@RequestBody Preview wish) {
        designing();
        if (wish.content() == null) throw Problem.invalid("There is nothing to show yet.");
        return designs.sample(wish.content(), wish.contact(), wish.dark());
    }

    /** @param mail false for the page of a form */
    @PostMapping("/designs/issues")
    @Transactional(readOnly = true)
    public List<Design.Issue> issues(@RequestBody Designs.Content content, @RequestParam(defaultValue = "true") boolean mail) {
        designing();
        return Design.issues(content.subject(), content.preview(), Design.clean(content.blocks()), null, mail);
    }

    @PostMapping("/pictures")
    public Map<String, UUID> picture(@RequestParam MultipartFile file) throws IOException {
        designing();
        return Map.of("id", pictures.add(file.getOriginalFilename(), file.getSize(), file.getInputStream()));
    }

    private static void designing() {
        var actor = Actor.current();
        if (!actor.can(CAMPAIGN + ".edit") && !actor.can(TEMPLATE + ".edit")) actor.require(FORM + ".edit");
    }

    // Campaigns

    private static final String COUNTS = """
            count(*), count(sent_at), count(*) FILTER (WHERE sent_at IS NOT NULL AND bounced_at IS NULL), count(coalesce(opened_at, clicked_at)), count(clicked_at), count(replied_at), count(left_at), count(bounced_at), count(complained_at),
            count(*) FILTER (WHERE state IN ('HELD', 'WAITING', 'SENDING')), count(*) FILTER (WHERE state IN ('SKIPPED', 'FAILED')), count(*) FILTER (WHERE state = 'UNSURE') FROM marketing.message WHERE campaign_id = ?::uuid""";

    private static Counts counts(org.jooq.Record r) {
        var n = new long[12];
        for (int i = 0; i < 12; i++) n[i] = r.get(i + 1, Long.class);
        return new Counts(r.get(0, String.class), n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8], n[9], n[10], n[11]);
    }

    @GetMapping("/campaigns/{id}")
    @Transactional(readOnly = true)
    public CampaignView campaign(@PathVariable UUID id) {
        var c = access.see(CAMPAIGN, id);
        var more = db.fetchSingle("""
                SELECT choose_at, audience_text, (SELECT count(*) FROM marketing.selection WHERE campaign_id = c.id AND NOT included), (SELECT count(*) FROM marketing.entry WHERE campaign_id = c.id AND archived_at IS NULL),
                       (SELECT count(DISTINCT lead_id) FROM marketing.entry WHERE campaign_id = c.id AND archived_at IS NULL) FROM marketing.campaign c WHERE id = ?::uuid""", id);
        var subjects = new HashMap<String, String>();
        db.fetch("SELECT letter, subject FROM marketing.campaign_version WHERE campaign_id = ?::uuid", id).forEach(r -> subjects.put(r.get(0, String.class), r.get(1, String.class)));
        var links = db.resultQuery("""
                SELECT l.id, l.letter, l.url, count(k.id) FILTER (WHERE k.person), count(k.id) FILTER (WHERE NOT k.person) FROM marketing.mail_link l LEFT JOIN marketing.click k ON k.mail_link_id = l.id
                 WHERE l.campaign_id = ?::uuid GROUP BY l.id ORDER BY 4 DESC, l.letter, l.url""", id).fetch(r -> new LinkCount(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Long.class), r.get(4, Long.class)));
        var earned = income.all();
        return new CampaignView(c.text("state"), more.get(1, String.class), companies.get().timeZone().getId(), (OffsetDateTime) c.get("sendAt"), (OffsetDateTime) c.get("startedAt"), (OffsetDateTime) c.get("finishedAt"), more.get(0, OffsetDateTime.class), c.text("stopReason"),
                c.yes("test"), c.text("testBy"), c.text("winner"), subjects, counts(db.fetchSingle("SELECT NULL, " + COUNTS, id)), db.resultQuery("SELECT letter, " + COUNTS + " AND letter IS NOT NULL GROUP BY letter ORDER BY letter", id).fetch(MarketingController::counts), links,
                more.get(2, Long.class), more.get(3, Long.class), more.get(4, Long.class), c.number("cost"), c.text("note"), earned.from() == null ? null : earned.amounts().getOrDefault(id, BigDecimal.ZERO), earned.about());
    }

    @GetMapping("/campaigns/{id}/check")
    @Transactional(readOnly = true)
    public Campaigns.Check check(@PathVariable UUID id) { return campaigns.check(id); }

    @PostMapping("/campaigns/{id}/schedule")
    @Transactional
    public void schedule(@PathVariable UUID id, @RequestBody Planned planned) { campaigns.schedule(id, planned.sendAt()); }

    @PostMapping("/campaigns/{id}/winner")
    @Transactional
    public void winner(@PathVariable UUID id, @RequestBody Winner winner) { campaigns.choose(id, winner.letter()); }

    @PutMapping("/campaigns/{id}/cost")
    @Transactional
    public void cost(@PathVariable UUID id, @RequestBody Cost cost) { campaigns.saveCost(id, cost.cost(), cost.note()); }

    @PostMapping("/campaigns/{id}/copy")
    @Transactional
    public Map<String, UUID> copy(@PathVariable UUID id) { return Map.of("id", campaigns.copy(id)); }

    /** Only people who work here can get a test. Without a list it goes to the person who asks. */
    @PostMapping("/campaigns/{id}/test")
    @Transactional(readOnly = true)
    public Map<String, Integer> test(@PathVariable UUID id, @RequestBody Test test) {
        Actor.current().require(CAMPAIGN + ".edit");
        access.see(CAMPAIGN, id);
        var people = new LinkedHashSet<>(test.people() == null || test.people().isEmpty() ? java.util.Collections.singletonList(Actor.current().userId()) : test.people());
        if (people.size() > 10) throw Problem.invalid("Send a test to at most 10 people.");
        var addresses = db.fetch("SELECT u.email FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() AND m.active AND u.id = ANY(?::uuid[])", (Object) people.toArray(UUID[]::new)).getValues(0, String.class);
        if (addresses.isEmpty()) throw Problem.invalid("Choose somebody who works here.");
        var mail = designs.sample(designs.get(new Designs.Place(CAMPAIGN, id, "B".equals(test.letter()) ? "B" : "A")), test.contact(), false);
        for (var address : addresses) sending.test(address, mail);
        return Map.of("sent", addresses.size());
    }

    /** Everybody in the audience, with the reason why they got it or not. @param show a reason such as LEFT, or what happened, such as CLICKED */
    @GetMapping("/campaigns/{id}/people")
    @Transactional(readOnly = true)
    public People people(@PathVariable UUID id, @RequestParam(required = false) String show, @RequestParam(required = false) String search, @RequestParam(defaultValue = "0") int page) {
        access.see(CAMPAIGN, id);
        Access.allContacts();
        var what = show == null || show.isBlank() ? "true" : switch (show) {
            case "OUT" -> "NOT s.included";
            case "SENT" -> "m.sent_at IS NOT NULL";
            case "CLICKED" -> "m.clicked_at IS NOT NULL";
            case "REPLIED" -> "m.replied_at IS NOT NULL";
            case "UNSUBSCRIBED" -> "m.left_at IS NOT NULL";
            case "BOUNCED" -> "m.bounced_at IS NOT NULL";
            case "COMPLAINED" -> "m.complained_at IS NOT NULL";
            case "NOT_SENT" -> "m.state IN ('SKIPPED', 'FAILED', 'UNSURE')";
            case "WAITING" -> "m.state IN ('HELD', 'WAITING', 'SENDING')";
            default -> throw Problem.invalidField("show", "This is not known.");
        };
        var words = search == null || search.isBlank() ? null : "%" + search.strip().replaceAll("([\\\\%_])", "\\\\$1") + "%";
        var from = " FROM marketing.selection s JOIN contacts.contact c ON c.id = s.contact_id LEFT JOIN marketing.message m ON m.campaign_id = s.campaign_id AND m.contact_id = s.contact_id WHERE s.campaign_id = ?::uuid AND " + what + " AND (?::text IS NULL OR c.name ILIKE ? OR c.email ILIKE ?)";
        var rows = db.resultQuery("SELECT s.contact_id, c.name, coalesce(m.email, c.email), s.included, s.reason, s.detail, m.letter, m.state, m.note, m.sent_at, coalesce(m.opened_at, m.clicked_at) IS NOT NULL, m.clicked_at IS NOT NULL, m.replied_at IS NOT NULL, m.left_at IS NOT NULL, m.bounced_at IS NOT NULL, m.complained_at IS NOT NULL"
                + from + " ORDER BY s.included DESC, c.name, c.id LIMIT ? OFFSET ?", id, words, words, words, PAGE, Math.max(page, 0) * (long) PAGE)
                .fetch(r -> new Person(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class), r.get(9, OffsetDateTime.class),
                        r.get(10, Boolean.class), r.get(11, Boolean.class), r.get(12, Boolean.class), r.get(13, Boolean.class), r.get(14, Boolean.class), r.get(15, Boolean.class)));
        return new People(rows, db.fetchSingle("SELECT count(*)" + from, id, words, words, words).get(0, Long.class));
    }

    // Audiences and permissions

    @GetMapping("/audiences/{id}")
    @Transactional(readOnly = true)
    public AudienceView audience(@PathVariable UUID id) {
        access.see(AUDIENCE, id);
        var audience = audiences.get(id);
        if (Actor.current().scopeOf(Contacts.CONTACT + ".view").filter(s -> s == Scope.ALL).isEmpty()) return new AudienceView(audience.kind(), audience.filters(), audiences.words(audience.filters()), audience.workedOutAt(), null, null);
        var people = audiences.choose(audience, null, Integer.MAX_VALUE);
        var counts = new HashMap<String, Long>();
        for (var p : people) counts.merge(p.reason(), 1L, Long::sum);
        return new AudienceView(audience.kind(), audience.filters(), audiences.words(audience.filters()), audience.workedOutAt(), counts, people.stream().limit(PAGE).toList());
    }

    @PutMapping("/audiences/{id}/filters")
    @Transactional
    public void filters(@PathVariable UUID id, @RequestBody Filters filters) { audiences.save(id, filters.filters()); }

    @PostMapping("/audiences/{id}/fix")
    @Transactional
    public Map<String, Integer> fix(@PathVariable UUID id) { return Map.of("people", audiences.fix(id)); }

    @GetMapping("/consents/{id}")
    @Transactional(readOnly = true)
    public ConsentView consent(@PathVariable UUID id) {
        access.see(CONSENT, id);
        return new ConsentView(consents.events(id), consents.topics(id));
    }

    @PutMapping("/consents/{id}/topics")
    @Transactional
    public void topics(@PathVariable UUID id, @RequestBody Off body) {
        access.edit(CONSENT, id);
        consents.choose(id, body.off(), null, false);
    }

    @GetMapping("/contacts/{id}")
    @Transactional(readOnly = true)
    public ContactView contact(@PathVariable UUID id) {
        Actor.current().require(CONSENT + ".view");
        var email = Texts.email(access.see(Contacts.CONTACT, id).text("email"));
        var status = email == null ? null : consents.of(List.of(email)).get(email);
        var got = !Actor.current().can(CAMPAIGN + ".view") ? List.<Got>of() : db.resultQuery("""
                SELECT c.id, c.name, s.included, s.detail, m.state, m.note, coalesce(m.sent_at, s.at), m.clicked_at IS NOT NULL FROM marketing.selection s JOIN marketing.campaign c ON c.id = s.campaign_id
                  LEFT JOIN marketing.message m ON m.campaign_id = s.campaign_id AND m.contact_id = s.contact_id WHERE s.contact_id = ?::uuid ORDER BY s.at DESC LIMIT 20""", id)
                .fetch(r -> new Got(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, OffsetDateTime.class), r.get(7, Boolean.class)));
        return status == null ? new ContactView(email, null, null, null, null, null, got) : new ContactView(email, status.id(), status.state(), status.blocked(), status.how(), status.givenOn(), got);
    }

    // Forms and links

    @GetMapping("/forms/{id}")
    @Transactional(readOnly = true)
    public FormView form(@PathVariable UUID id) {
        var form = access.see(FORM, id);
        return new FormView(addresses.form(form.text("code")), form.yes("open") && !form.archived(), db.fetchSingle("SELECT count(*) FROM marketing.entry WHERE form_id = ?::uuid AND archived_at IS NULL", id).get(0, Long.class), crm.here());
    }

    @GetMapping("/links/{id}")
    @Transactional(readOnly = true)
    public LinkView link(@PathVariable UUID id) {
        var link = access.see(TRACKED_LINK, id);
        var n = db.fetchSingle("SELECT count(*) FILTER (WHERE person), count(*) FILTER (WHERE person OR why_not LIKE 'Pressed again%'), count(*) FILTER (WHERE why_not LIKE 'Opened by a program%'), (SELECT count(*) FROM marketing.entry WHERE tracked_link_id = ?::uuid) FROM marketing.click WHERE tracked_link_id = ?::uuid", id, id);
        return new LinkView(addresses.api("l/" + link.text("code")), n.get(0, Long.class), n.get(1, Long.class), n.get(2, Long.class), n.get(3, Long.class));
    }

    @GetMapping("/entries/{id}")
    @Transactional(readOnly = true)
    public EntryView entry(@PathVariable UUID id) {
        access.see(ENTRY, id);
        var e = db.fetchSingle("SELECT e.lead_id, l.id, l.name FROM marketing.entry e LEFT JOIN marketing.tracked_link l ON l.id = e.tracked_link_id WHERE e.id = ?::uuid", id);
        return new EntryView(crm.here() && Actor.current().can("crm.lead.view") ? e.get(0, UUID.class) : null, e.get(1, UUID.class), e.get(2, String.class));
    }

    // What the mail provider hands in

    @PostMapping("/results")
    @Transactional
    public List<Results.Outcome> results(@RequestBody List<Results.One> all) {
        Actor.current().require(MarketingTypes.RECEIVE);
        if (all.size() > 500) throw Problem.invalid("Send at most 500 at once.");
        return all.stream().map(results::take).toList();
    }

    /** One email exactly as it arrived: a delivery report, a complaint or an answer. */
    @PostMapping(path = "/incoming", consumes = {"message/rfc822", "application/octet-stream"})
    @Transactional
    public Results.Outcome incoming(@RequestBody byte[] raw) {
        Actor.current().require(MarketingTypes.RECEIVE);
        if (raw.length > 5_000_000) throw Problem.invalid("This email is too large. Use at most 5 MB.");
        return results.read(raw);
    }
}
