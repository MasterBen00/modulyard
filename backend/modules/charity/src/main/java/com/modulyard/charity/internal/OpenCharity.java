package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
import static com.modulyard.charity.internal.Settings.blank;
import static com.modulyard.charity.internal.Settings.with;

import com.modulyard.accounting.OnlinePayments;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Giving, the page of each giver, times to help, and asking for help. Nobody signs in here. */
@RestController
@RequestMapping("/api/open/charity/{company}")
class OpenCharity {

    record Listed(UUID id, String name, String text, BigDecimal raised, BigDecimal goal, LocalDate endsOn, boolean picture) {}
    record Page(String company, String currency, String note, List<Listed> appeals, Giving giving, boolean shifts, boolean help) {}
    /** @param cards whether regular gifts can come from a card; @param taxText what somebody agrees to, so the tax office adds something, or null */
    record Giving(List<Choice> amounts, boolean payNow, boolean cards, String howToPay, String taxText, BigDecimal taxPercent) {}
    record Choice(BigDecimal amount, String text) {}
    record News(LocalDate date, String title, String text) {}
    record Thanks(String name, BigDecimal amount, String message, String inMemory, LocalDate date) {}
    record For(UUID id, String name, String person, String story, BigDecimal raised, BigDecimal goal) {}
    record Appeal(String company, String currency, UUID id, String name, String state, String text, String about, boolean picture, BigDecimal raised, BigDecimal matched, String matchedBy, BigDecimal matchPercent, boolean matching, BigDecimal goal, int givers, LocalDate endsOn, List<News> news, List<Thanks> last, List<For> pages, For page, boolean canCollect, Giving giving) {}
    /** @param every null for once; @param website a trap: people never see this field, but programs that fill in everything do */
    record Give(UUID appeal, UUID page, BigDecimal amount, String every, boolean later, String name, String email, String phone, String address, boolean anonymous, String inMemory, String message, boolean tax, boolean agreed, String website) {}
    record Key(String key) {}
    record Go(String address) {}
    record Gift(String company, String details, String currency, String number, LocalDate date, String name, String address, BigDecimal amount, String state, String kind, String what, String appeal, String fund, String inMemory, String every, boolean canPay, boolean paying, boolean asked, String howToPay, String trouble) {}
    record Mine(String number, LocalDate date, BigDecimal amount, String kind, String what, String appeal, String key) {}
    record Promise(UUID id, BigDecimal amount, String every, String state, LocalDate nextOn, String payBy, String appeal, String trouble) {}
    record Giver(String company, String details, String currency, String name, String address, List<Mine> gifts, List<Promise> promises, boolean declared, String taxText) {}
    record Change(String action, BigDecimal amount) {}
    record Collect(String title, String person, String email, BigDecimal goal, String story, boolean agreed, String website) {}
    record Shift(UUID id, String name, OffsetDateTime startsAt, OffsetDateTime endsAt, String place, String about, String skill, boolean onlyChecked, int free, boolean mine, String refused) {}
    record Shifts(String company, String zone, List<Shift> shifts) {}
    record Join(String name, String email, String phone, String skills, String days, UUID shift, boolean agreed, String website) {}
    record Volunteer(String company, String zone, String name, String state, BigDecimal hours, List<Shift> shifts, List<CharityController.Time> times) {}
    record Ask(String name, String email, String phone, String address, Integer people, String kind, String needs, BigDecimal asked, boolean agreed, String website) {}
    record Asking(String company, String currency) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Throttle throttle;
    private final Gifts gifts;
    private final Promises promises;
    private final People people;
    private final Letters letters;
    private final CharityController inside;
    private final OnlinePayments online;
    private final Visitors visitors;
    private final FileContents files;

    OpenCharity(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Settings settings, Throttle throttle, Gifts gifts, Promises promises, People people, Letters letters, CharityController inside, OnlinePayments online, Visitors visitors, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.throttle = throttle;
        this.gifts = gifts;
        this.promises = promises;
        this.people = people;
        this.letters = letters;
        this.inside = inside;
        this.online = online;
        this.visitors = visitors;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("charity page", request.getRemoteAddr(), 900);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'charity' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            });
        }
    }
    private <T> ResponseEntity<T> answer(UUID company, HttpServletRequest request, Supplier<T> work) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, work)); }
    private static boolean robot(String website) { return website != null && !website.isBlank(); }
    private static void agreed(boolean yes) { if (!yes) throw Problem.invalidField("agreed", "Please agree that we keep these details."); }
    private String currency() { return companies.get().currencyCode(); }
    private UUID byKey(String table, String key) {
        if (key == null || !key.matches("[0-9a-f-]{36}")) throw Problem.notFound();
        return db.fetchOptional("SELECT id FROM charity." + table + " WHERE key = ?::uuid AND archived_at IS NULL", key).orElseThrow(Problem::notFound).get(0, UUID.class);
    }

    private UUID giftBy(String key) {
        if (key == null || !key.matches("[0-9a-f-]{36}")) throw Problem.notFound();
        return db.fetchOptional("SELECT id FROM charity.gift WHERE (key = ?::uuid OR receipt_key = ?::uuid) AND archived_at IS NULL", key, key).orElseThrow(Problem::notFound).get(0, UUID.class);
    }

    // ---- giving

    private Giving giving(Rec appeal) {
        var s = settings.get();
        var own = appeal == null ? List.<Choice>of() : appeal.lines("amounts").stream().map(a -> new Choice((BigDecimal) a.get("amount"), (String) a.get("text"))).toList();
        return new Giving(own.isEmpty() ? s.amounts().stream().map(a -> new Choice(new BigDecimal(a), null)).toList() : own, online.ready(), promises.cards(), s.howToPay(), s.taxPercent() == null ? null : s.taxText(), s.taxPercent());
    }
    private BigDecimal raised(String column, UUID id) { return db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM charity.gift WHERE " + column + " = ?::uuid AND state = 'RECEIVED' AND archived_at IS NULL", id).get(0, BigDecimal.class); }
    private void open() { if (!settings.get().pageOpen()) throw Problem.notFound(); }
    private static final String LIVE = "a.archived_at IS NULL AND a.state = 'OPEN' AND (a.starts_on IS NULL OR a.starts_on <= ?::date) AND (a.ends_on IS NULL OR a.ends_on >= ?::date)";

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, HttpServletRequest request) {
        return answer(company, request, () -> {
            open();
            var s = settings.get();
            var today = companies.get().today();
            return new Page(companies.get().name(), currency(), s.note(), db.resultQuery("SELECT a.id, a.name, a.short, a.goal, a.ends_on, a.picture IS NOT NULL FROM charity.appeal a WHERE a.listed AND " + LIVE + " ORDER BY a.ends_on NULLS LAST, a.name LIMIT 60", today, today)
                    .fetch(r -> new Listed(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), raised("appeal_id", r.get(0, UUID.class)), r.get(3, BigDecimal.class), r.get(4, LocalDate.class), r.get(5, Boolean.class))), giving(null), s.volunteersOpen(), s.helpOpen());
        });
    }
    /** Closed ones still show what became of them. */
    private Rec appeal(UUID id) {
        open();
        if (db.fetchOne("SELECT 1 FROM charity.appeal WHERE id = ?::uuid AND archived_at IS NULL AND state <> 'DRAFT' LIMIT 1", id) == null) throw Problem.notFound();
        return records.get(APPEAL, id);
    }
    private boolean live(Rec a) { var today = companies.get().today(); return db.fetchOne("SELECT 1 FROM charity.appeal a WHERE a.id = ?::uuid AND " + LIVE + " LIMIT 1", a.id(), today, today) != null; }
    private For page(UUID appeal, UUID id) {
        return db.resultQuery("SELECT id, name, person, story, goal FROM charity.fundraiser WHERE id = ?::uuid AND appeal_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL", id, appeal).fetchOne(r -> new For(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), raised("fundraiser_id", id), r.get(4, BigDecimal.class)));
    }
    @GetMapping("/appeal/{id}")
    ResponseEntity<Appeal> appeal(@PathVariable UUID company, @PathVariable UUID id, @RequestParam(name = "for", required = false) UUID who, HttpServletRequest request) {
        return answer(company, request, () -> {
            var a = appeal(id);
            var raised = raised("appeal_id", id);
            var matched = CharityController.matched(a, raised);
            boolean live = live(a), names = a.yes("names");
            var last = !names ? List.<Thanks>of() : db.resultQuery("SELECT CASE WHEN g.anonymous THEN NULL ELSE g.name END, g.amount, g.message, g.in_memory, g.date FROM charity.gift g WHERE g.appeal_id = ?::uuid AND (?::uuid IS NULL OR g.fundraiser_id = ?::uuid) AND g.state = 'RECEIVED' AND g.archived_at IS NULL ORDER BY g.date DESC, g.id DESC LIMIT 12", id, who, who)
                    .fetch(r -> new Thanks(r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class)));
            var pages = db.fetch("SELECT id FROM charity.fundraiser WHERE appeal_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL ORDER BY id LIMIT 100", id).getValues(0, UUID.class).stream().map(p -> page(id, p)).sorted(java.util.Comparator.comparing(For::raised).reversed()).limit(20).toList();
            return new Appeal(companies.get().name(), currency(), id, a.text("name"), live ? "OPEN" : "CLOSED", a.text("short"), a.text("about"), a.get("picture") != null, raised, matched, a.text("matchedBy"), a.number("matchPercent"), a.number("matchPercent") != null && (a.number("matchMost") == null || matched.compareTo(a.number("matchMost")) < 0), a.number("goal"),
                    db.fetchSingle("SELECT count(DISTINCT contact_id)::int FROM charity.gift WHERE appeal_id = ?::uuid AND state = 'RECEIVED'", id).get(0, Integer.class), a.date("endsOn"), a.lines("news").stream().map(n -> new News((LocalDate) n.get("date"), (String) n.get("title"), (String) n.get("text"))).sorted(java.util.Comparator.comparing(News::date).reversed()).toList(), last,
                    pages, who == null ? null : page(id, who), live && a.yes("peoplePages"), giving(a));
        });
    }
    @GetMapping("/appeal/{id}/picture")
    ResponseEntity<InputStreamResource> picture(@PathVariable UUID company, @PathVariable UUID id, HttpServletRequest request) {
        var file = work(company, request, () -> {
            var a = appeal(id);
            var f = db.fetchOne("SELECT f.id, f.content_type FROM platform.stored_file f WHERE f.id = ?::uuid", a.get("picture"));
            if (f == null || !List.of("image/jpeg", "image/png", "image/webp", "image/gif").contains(f.get(1, String.class))) throw Problem.notFound();
            return f;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.get(1, String.class))).cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePublic()).header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff").body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }

    @PostMapping("/give")
    ResponseEntity<Key> give(@PathVariable UUID company, @RequestBody Give g, HttpServletRequest request) {
        if (robot(g.website())) return ResponseEntity.ok(new Key(UUID.randomUUID().toString()));
        throttle.use("charity give", request.getRemoteAddr(), 30);
        return answer(company, request, () -> {
            open();
            Visitors.check(g.name(), g.email());
            agreed(g.agreed());
            Gifts.positive(g.amount(), companies.get());
            var a = g.appeal() == null ? null : appeal(g.appeal());
            if (a != null && !live(a)) throw Problem.conflict("This appeal has ended. Thank you for wanting to help.");
            var page = g.page() == null || a == null ? null : page(a.id(), g.page());
            boolean regular = g.every() != null, card = !g.later() && (regular ? promises.cards() : online.ready());
            if (!card && settings.get().howToPay() == null) throw Problem.conflict("You cannot give here at the moment. Please contact us.");
            boolean tax = g.tax() && settings.get().taxPercent() != null;
            if (tax && Visitors.text(g.address(), 500).length() < 5) throw Problem.invalidField("address", "The tax office needs your address.");
            var contact = visitors.customer(g.name(), g.email(), g.phone(), "gave online");
            boolean moved = tax && gifts.declare(contact, Visitors.text(g.address(), 500));
            var like = new Gifts.New(contact, "MONEY", g.amount(), null, "ONLINE", a == null ? null : a.link("fundId"), a == null ? null : a.id(), page == null ? null : page.id(), null, null, null, g.anonymous(), Visitors.text(g.inMemory(), 200), Visitors.text(g.message(), 1000), tax, null, !card, null, null);
            Rec gift;
            if (regular) {
                var p = promises.start(new Promises.Start(contact, g.amount(), g.every(), card ? "CARD" : "BANK", null, null, like.fund(), like.appeal(), tax, null), card ? "NEW" : "ACTIVE");
                gift = promises.due(p, "ONLINE", !card, like);
                if (!card) letters.promised(gifts.get(PROMISE, p.id()), gifts.giver(contact));
            } else gift = gifts.expect(like);
            if (moved) gifts.set(GIFT, gift.id(), with("note", "Another address was typed in the form. Ask the giver before you change it: " + Visitors.text(g.address(), 500)), "came with another address");
            if (!card) letters.expected(gift, gifts.giver(contact));
            return new Key(db.fetchSingle("SELECT key FROM charity.gift WHERE id = ?::uuid", gift.id()).get(0).toString());
        });
    }
    @GetMapping("/gift/{key}")
    ResponseEntity<Gift> gift(@PathVariable UUID company, @PathVariable String key, HttpServletRequest request) {
        return answer(company, request, () -> {
            var g = gifts.get(GIFT, giftBy(key));
            // Who only filled in the form does not see what we know about the person with this email address.
            boolean mailed = db.fetchOne("SELECT 1 FROM charity.gift WHERE receipt_key = ?::uuid LIMIT 1", key) != null;
            var giver = gifts.giver(g.link("contactId"));
            var c = companies.get();
            boolean waits = g.is("state", "EXPECTED");
            return new Gift(c.name(), c.printDetails(), currency(), g.text("number"), g.date("date"), mailed ? g.text("name") : null, mailed ? giver.text("address") : null, g.number("amount"), g.text("state"), g.text("kind"), g.text("what"), name("appeal", g.link("appealId")), name("fund", g.link("fundId")), g.text("inMemory"),
                    g.link("promiseId") == null ? null : db.fetchSingle("SELECT every FROM charity.promise WHERE id = ?::uuid", g.link("promiseId")).get(0, String.class), gifts.canPay(g), waits && gifts.paying(g), waits && gifts.asked(g), waits ? settings.get().howToPay() : null, waits ? g.text("trouble") : null);
        });
    }
    private String name(String table, UUID id) { return id == null ? null : db.fetchSingle("SELECT name FROM charity." + table + " WHERE id = ?::uuid", id).get(0, String.class); }
    @PostMapping("/gift/{key}/pay")
    ResponseEntity<Go> pay(@PathVariable UUID company, @PathVariable String key, HttpServletRequest request) {
        throttle.use("charity pay", request.getRemoteAddr(), 40);
        // The service is asked outside the transaction, as it can take a while.
        var ask = work(company, request, () -> gifts.page(gifts.lock(GIFT, giftBy(key))));
        try (var ignored = Actor.enter(Actor.system(company))) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Go(online.start(ask))); }
    }

    // ---- the page of a giver

    @GetMapping("/giver/{key}")
    ResponseEntity<Giver> giver(@PathVariable UUID company, @PathVariable String key, HttpServletRequest request) {
        return answer(company, request, () -> {
            var g = gifts.get(GIVER, byKey("giver", key));
            var contact = g.link("contactId");
            return new Giver(companies.get().name(), companies.get().printDetails(), currency(), g.text("name"), g.text("address"), db.resultQuery("SELECT g.number, g.date, g.amount, g.kind, g.what, a.name, g.receipt_key FROM charity.gift g LEFT JOIN charity.appeal a ON a.id = g.appeal_id WHERE g.contact_id = ?::uuid AND g.state = 'RECEIVED' AND g.archived_at IS NULL ORDER BY g.date DESC, g.id DESC LIMIT 1000", contact)
                    .fetch(r -> new Mine(r.get(0, String.class), r.get(1, LocalDate.class), r.get(2, BigDecimal.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6).toString())),
                    db.resultQuery("SELECT p.id, p.amount, p.every, p.state, p.next_on, p.pay_by, a.name, p.trouble FROM charity.promise p LEFT JOIN charity.appeal a ON a.id = p.appeal_id WHERE p.contact_id = ?::uuid AND p.state IN ('ACTIVE', 'PAUSED') AND p.archived_at IS NULL ORDER BY p.id", contact)
                            .fetch(r -> new Promise(r.get(0, UUID.class), r.get(1, BigDecimal.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, String.class), r.get(6, String.class), r.get(7) == null ? null : "PAUSED".equals(r.get(3)) ? "Your card was not accepted." : null)),
                    gifts.declared(g, companies.get().today()), settings.get().taxPercent() == null ? null : settings.get().taxText());
        });
    }
    @PostMapping("/giver/{key}/promise/{id}")
    void change(@PathVariable UUID company, @PathVariable String key, @PathVariable UUID id, @RequestBody Change c, HttpServletRequest request) {
        throttle.use("charity change", request.getRemoteAddr(), 40);
        work(company, request, () -> {
            var g = gifts.get(GIVER, byKey("giver", key));
            if (db.fetchOne("SELECT 1 FROM charity.promise WHERE id = ?::uuid AND contact_id = ?::uuid AND archived_at IS NULL AND state IN ('ACTIVE', 'PAUSED') LIMIT 1", id, g.link("contactId")) == null) throw Problem.notFound();
            var p = gifts.get(PROMISE, id);
            switch (c.action() == null ? "" : c.action()) {
                case "amount" -> promises.change(p, c.amount(), "the giver changed the amount");
                case "pause" -> promises.pause(p, "the giver paused it");
                case "resume" -> promises.resume(p, "the giver goes on");
                case "end" -> promises.end(p, "the giver ended it");
                default -> throw Problem.invalid("Choose what to change.");
            }
            return null;
        });
    }
    /** Another card. It is saved with a gift that is paid now. */
    @PostMapping("/giver/{key}/promise/{id}/card")
    ResponseEntity<Key> card(@PathVariable UUID company, @PathVariable String key, @PathVariable UUID id, HttpServletRequest request) {
        throttle.use("charity give", request.getRemoteAddr(), 30);
        return answer(company, request, () -> {
            var g = gifts.get(GIVER, byKey("giver", key));
            if (db.fetchOne("SELECT 1 FROM charity.promise WHERE id = ?::uuid AND contact_id = ?::uuid AND archived_at IS NULL AND state IN ('ACTIVE', 'PAUSED') LIMIT 1", id, g.link("contactId")) == null) throw Problem.notFound();
            if (!promises.cards()) throw Problem.conflict("Cards cannot be used here at the moment.");
            var p = gifts.lock(PROMISE, id);
            if (p.is("state", "PAUSED")) { promises.resume(p, "the giver goes on"); p = gifts.get(PROMISE, id); }
            if (!p.is("payBy", "CARD")) gifts.set(PROMISE, id, with("payBy", "CARD"), "the giver wants to use a card");
            var open = db.fetchOne("SELECT key FROM charity.gift WHERE promise_id = ?::uuid AND state = 'EXPECTED' AND NOT asked ORDER BY due_on LIMIT 1", id);
            return new Key(open != null ? open.get(0).toString() : db.fetchSingle("SELECT key FROM charity.gift WHERE id = ?::uuid", promises.due(gifts.get(PROMISE, id), "ONLINE", false, null).id()).get(0).toString());
        });
    }

    @PostMapping("/appeal/{id}/collect")
    void collect(@PathVariable UUID company, @PathVariable UUID id, @RequestBody Collect c, HttpServletRequest request) {
        if (robot(c.website())) return;
        throttle.use("charity form", request.getRemoteAddr(), 15);
        work(company, request, () -> {
            var a = appeal(id);
            if (!live(a) || !a.yes("peoplePages")) throw Problem.notFound();
            Visitors.check(c.person(), c.email());
            agreed(c.agreed());
            if (Visitors.text(c.title(), 200).length() < 3) throw Problem.invalidField("title", "Give your page a title.");
            if (c.goal() != null) Gifts.positive(c.goal(), companies.get());
            var made = gifts.make(FUNDRAISER, with("name", Visitors.text(c.title(), 200), "appealId", id, "contactId", visitors.customer(c.person(), c.email(), null, "collects for us"), "person", Visitors.text(c.person(), 200), "state", "WAITING", "goal", c.goal(), "story", blank(Visitors.text(c.story(), 4000))));
            letters.fundraiserWaits(gifts.get(FUNDRAISER, made));
            return null;
        });
    }

    // ---- volunteers

    private List<Shift> shifts(Rec volunteer) {
        return db.fetch("SELECT id FROM charity.shift WHERE listed AND state = 'OPEN' AND archived_at IS NULL AND starts_at > now() AND starts_at < now() + interval '120 days' ORDER BY starts_at, name LIMIT 100").getValues(0, UUID.class).stream().map(id -> {
            var s = gifts.get(SHIFT, id);
            boolean mine = volunteer != null && db.fetchOne("SELECT 1 FROM charity.signup WHERE shift_id = ?::uuid AND volunteer_id = ?::uuid AND state = 'COMING' LIMIT 1", id, volunteer.id()) != null;
            return new Shift(id, s.text("name"), People.at(s, "startsAt"), People.at(s, "endsAt"), s.text("place"), s.text("about"), s.text("skill"), s.yes("onlyChecked"), Math.max(0, (Integer) s.get("needed") - (Integer) s.get("coming")), mine, volunteer == null || mine ? null : people.refuse(s, volunteer));
        }).toList();
    }
    private void helpers() { if (!settings.get().volunteersOpen()) throw Problem.notFound(); }
    private String zone() { return companies.get().timeZone().getId(); }
    @GetMapping("/shifts")
    ResponseEntity<Shifts> shifts(@PathVariable UUID company, HttpServletRequest request) { return answer(company, request, () -> { helpers(); return new Shifts(companies.get().name(), zone(), shifts((Rec) null)); }); }
    /** Says the same whether we know the address or not. The way in is only in the mail. */
    @PostMapping("/volunteers")
    void volunteer(@PathVariable UUID company, @RequestBody Join j, HttpServletRequest request) {
        if (robot(j.website())) return;
        throttle.use("charity form", request.getRemoteAddr(), 15);
        work(company, request, () -> {
            helpers();
            Visitors.check(j.name(), j.email());
            agreed(j.agreed());
            var known = db.fetchOne("SELECT id FROM charity.volunteer WHERE lower(email) = lower(?) AND archived_at IS NULL ORDER BY id LIMIT 1", Visitors.text(j.email(), 200));
            if (known != null) { letters.volunteerPage(known.get(0, UUID.class)); return null; }
            var wish = j.shift() == null ? null : db.fetchOne("SELECT name FROM charity.shift WHERE id = ?::uuid AND listed AND archived_at IS NULL", j.shift());
            var skills = Visitors.text(j.skills(), 300).isEmpty() ? null : java.util.Arrays.stream(j.skills().split("[,;\\n]")).map(String::strip).filter(x -> !x.isEmpty() && x.length() <= 60).distinct().limit(12).toArray(String[]::new);
            letters.welcome(gifts.make(VOLUNTEER, with("name", Visitors.text(j.name(), 200), "email", Visitors.text(j.email(), 200), "phone", blank(Visitors.text(j.phone(), 40)), "state", "WAITING", "skills", skills, "days", blank(Visitors.text(j.days(), 300)), "agreedOn", companies.get().today(), "note", wish == null ? null : "Wants to help with: " + wish.get(0))), false);
            return null;
        });
    }
    private Rec helper(String key) {
        var v = gifts.get(VOLUNTEER, byKey("volunteer", key));
        if (v.is("state", "ENDED")) throw Problem.notFound();
        return v;
    }
    @GetMapping("/volunteer/{key}")
    ResponseEntity<Volunteer> volunteer(@PathVariable UUID company, @PathVariable String key, HttpServletRequest request) {
        return answer(company, request, () -> { var v = helper(key); return new Volunteer(companies.get().name(), zone(), v.text("name"), v.text("state"), v.number("hours"), v.is("state", "ACTIVE") ? shifts(v) : List.of(), inside.times(v.id())); });
    }
    @PostMapping("/volunteer/{key}/{what}/{shift}")
    void take(@PathVariable UUID company, @PathVariable String key, @PathVariable String what, @PathVariable UUID shift, HttpServletRequest request) {
        throttle.use("charity change", request.getRemoteAddr(), 60);
        work(company, request, () -> {
            var v = helper(key);
            if (db.fetchOne("SELECT 1 FROM charity.shift WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", shift) == null) throw Problem.notFound();
            var s = people.shift(shift);
            if (!People.at(s, "startsAt").isAfter(OffsetDateTime.now())) throw Problem.conflict("This has started already.");
            if (what.equals("leave")) people.leave(s, v.id(), true);
            else if (what.equals("join") && s.yes("listed")) people.join(s, v.id(), false);
            else throw Problem.notFound();
            return null;
        });
    }

    // ---- asking for help

    @GetMapping("/help")
    ResponseEntity<Asking> help(@PathVariable UUID company, HttpServletRequest request) { return answer(company, request, () -> { if (!settings.get().helpOpen()) throw Problem.notFound(); return new Asking(companies.get().name(), currency()); }); }
    @PostMapping("/help")
    ResponseEntity<Key> help(@PathVariable UUID company, @RequestBody Ask a, HttpServletRequest request) {
        if (robot(a.website())) return ResponseEntity.ok(new Key("HLP"));
        throttle.use("charity form", request.getRemoteAddr(), 15);
        return answer(company, request, () -> {
            if (!settings.get().helpOpen()) throw Problem.notFound();
            Visitors.check(a.name(), a.email());
            agreed(a.agreed());
            if (Visitors.text(a.needs(), 4000).length() < 10) throw Problem.invalidField("needs", "Tell us what you need.");
            if (a.asked() != null) Gifts.positive(a.asked(), companies.get());
            if (a.people() != null && (a.people() < 1 || a.people() > 100)) throw Problem.invalidField("people", "Use 1 to 100.");
            var h = gifts.get(HELP, gifts.make(HELP, with("name", Visitors.text(a.name(), 200), "email", Visitors.text(a.email(), 200), "phone", blank(Visitors.text(a.phone(), 40)), "address", blank(Visitors.text(a.address(), 500)), "people", a.people(), "kind", blank(Visitors.text(a.kind(), 100)), "needs", Visitors.text(a.needs(), 4000), "asked", a.asked(), "state", "ASKED")));
            letters.helpArrived(h);
            return new Key(h.text("number"));
        });
    }
}
