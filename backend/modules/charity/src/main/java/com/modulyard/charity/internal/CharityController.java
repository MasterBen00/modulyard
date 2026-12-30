package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
import static com.modulyard.charity.internal.Settings.blank;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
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

/** What the screens for charities need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/charity")
@Transactional
class CharityController {

    record Id(UUID id) {}
    record Count(int count) {}
    record Named(UUID id, String name) {}
    record Options(Settings.Values values, String give, String shifts, String help, List<Named> accounts) {}
    /** One line of what came in. @param email makes a new contact when none is chosen */
    record Row(UUID contactId, String name, String email, String phone, String kind, BigDecimal amount, String what, UUID fundId, UUID appealId, UUID grantId, String reference, String note, boolean anonymous, boolean tax, boolean expected, UUID requestId) {}
    record Take(LocalDate date, UUID accountId, String method, List<Row> rows) {}
    record Taken(int count, BigDecimal total, List<UUID> ids) {}
    record Receive(UUID accountId, String method, String reference, LocalDate date) {}
    record Back(UUID accountId, String why) {}
    record Counted(BigDecimal amount, UUID accountId, String by, String with, LocalDate date, UUID requestId) {}
    record Move(UUID to, BigDecimal amount, String why) {}
    record NewPromise(UUID contactId, BigDecimal amount, String every, LocalDate startsOn, LocalDate untilOn, UUID fundId, UUID appealId, boolean tax, String note) {}
    record Amount(BigDecimal amount) {}
    record Decision(boolean yes, BigDecimal amount, UUID fund, String reason, boolean tell) {}
    record Span(LocalDate from, LocalDate to) {}
    record PaidOn(UUID accountId, LocalDate date) {}
    record Year(int year) {}
    record Hours(boolean came, BigDecimal hours) {}
    record GiftView(boolean canReceive, boolean canGiveBack, boolean card, List<Named> accounts, String address, String email) {}
    record Short(UUID id, String number, LocalDate date, String name, BigDecimal amount, String state, String what) {}
    record AppealView(BigDecimal raised, BigDecimal matched, BigDecimal expected, int givers, int gifts, BigDecimal regular, List<Short> last, List<Side> pages, String address, boolean canTake) {}
    record Side(UUID id, String name, String state, BigDecimal raised, BigDecimal goal) {}
    record FundView(Funds.Balance balance, List<Side> costs, boolean canMove, List<Named> others) {}
    record GiverView(List<Short> gifts, List<PromiseView> promises, List<Integer> years, String address, boolean canTake) {}
    record PromiseView(UUID id, BigDecimal amount, String every, String state, LocalDate nextOn, String payBy) {}
    record GrantView(BigDecimal received, BigDecimal spent, List<Short> gifts, boolean canTake) {}
    record HelpView(List<Short> given, BigDecimal total, BigDecimal left, boolean canDecide, boolean own, boolean canPay, List<Named> accounts, List<Named> funds, int before) {}
    record Person(UUID id, UUID volunteer, String name, String phone, String state, BigDecimal hours) {}
    record ShiftView(List<Person> people, List<Named> free, boolean canEdit, boolean started, BigDecimal planned) {}
    record VolunteerView(List<Time> times, String address) {}
    record Time(UUID id, String name, OffsetDateTime startsAt, String place, String state, BigDecimal hours) {}
    record ShiftCard(UUID id, String name, OffsetDateTime startsAt, OffsetDateTime endsAt, String place, int coming, int needed) {}
    record AppealCard(UUID id, String name, BigDecimal raised, BigDecimal goal, LocalDate endsOn) {}
    record Todo(String title, int count, String type, String field, String operator, String value) {}
    record Today(BigDecimal month, BigDecimal lastYear, int givers, BigDecimal regular, List<Funds.Balance> funds, List<AppealCard> appeals, List<ShiftCard> shifts, List<Todo> todo, List<Short> thank, boolean canTake) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Access access;
    private final Settings settings;
    private final Gifts gifts;
    private final Funds funds;
    private final Promises promises;
    private final Helping helping;
    private final People people;
    private final Letters letters;
    private final Visitors visitors;

    CharityController(DSLContext db, Company.Current companies, Records records, Access access, Settings settings, Gifts gifts, Funds funds, Promises promises, Helping helping, People people, Letters letters, Visitors visitors) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.access = access;
        this.settings = settings;
        this.gifts = gifts;
        this.funds = funds;
        this.promises = promises;
        this.helping = helping;
        this.people = people;
        this.letters = letters;
        this.visitors = visitors;
    }

    private static boolean can(String permission) { return Actor.current().can(permission); }
    private static void need(String permission) { Actor.current().require(permission); }
    private List<Named> accounts() { return named("SELECT id, name FROM accounting.account WHERE kind = 'BANK' AND currency IS NULL AND archived_at IS NULL ORDER BY code"); }
    private List<Named> named(String sql, Object... values) { return db.resultQuery(sql, values).fetch(r -> new Named(r.get(0, UUID.class), r.get(1, String.class))); }
    static final String SHORT = "SELECT g.id, g.number, g.date, g.name, g.amount, g.state, g.what FROM charity.gift g WHERE g.archived_at IS NULL AND ";
    private List<Short> shorts(String where, Object... values) { return db.resultQuery(SHORT + where, values).fetch(r -> new Short(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, String.class), r.get(6, String.class))); }
    private BigDecimal sum(String sql, Object... values) { return db.fetchSingle(sql, values).get(0, BigDecimal.class); }
    static BigDecimal matched(Rec appeal, BigDecimal raised) {
        if (appeal.number("matchPercent") == null) return BigDecimal.ZERO;
        var more = raised.multiply(appeal.number("matchPercent")).divide(new BigDecimal(100), 2, java.math.RoundingMode.HALF_UP).stripTrailingZeros();
        return appeal.number("matchMost") == null ? more : more.min(appeal.number("matchMost"));
    }
    static final String MONTHLY = "coalesce(sum(CASE p.every WHEN 'MONTH' THEN p.amount WHEN 'QUARTER' THEN round(p.amount / 3, 2) ELSE round(p.amount / 12, 2) END), 0)";

    // ---- settings and the start page

    @GetMapping("/settings")
    Options options() {
        need(CharityTypes.SETTINGS);
        return new Options(settings.get(), letters.give(), letters.shifts(), letters.help(), accounts());
    }
    @PutMapping("/settings")
    void save(@RequestBody Settings.Values v) {
        need(CharityTypes.SETTINGS);
        settings.save(new Settings.Values(v.pageOpen(), v.note(), v.howToPay(), v.amounts(), v.accountId(), v.thanks(), v.callFrom(), v.remind(), v.taxPercent(), v.taxText(), v.twoPeople(), v.helpOpen(), v.volunteersOpen(), settings.get().somebodyId()));
    }
    private void todo(List<Todo> all, String permission, String title, String type, String field, String operator, String value, String sql, Object... values) {
        if (!can(permission)) return;
        int n = db.fetchSingle("SELECT count(*)::int FROM charity." + sql, values).get(0, Integer.class);
        if (n > 0) all.add(new Todo(title, n, type, field, operator, value));
    }
    @GetMapping("/today")
    Today today() {
        need(APPEAL + ".view");
        var day = companies.get().today();
        boolean money = can(CharityTypes.REPORTS);
        var first = day.withDayOfMonth(1);
        var todo = new ArrayList<Todo>();
        todo(todo, FUNDRAISER + ".edit", "Pages of people to look at", "charity.fundraiser", "state", "is", "WAITING", "fundraiser WHERE state = 'WAITING' AND archived_at IS NULL");
        todo(todo, HELP + ".view", "Requests for help to decide", "charity.help", "state", "is", "ASKED", "help WHERE state = 'ASKED' AND archived_at IS NULL");
        todo(todo, VOLUNTEER + ".edit", "New volunteers to meet", "charity.volunteer", "state", "is", "WAITING", "volunteer WHERE state = 'WAITING' AND archived_at IS NULL");
        todo(todo, BOX + ".view", "Boxes to empty", "charity.box", "state", "is", "OUT", "box WHERE state = 'OUT' AND archived_at IS NULL AND greatest(out_on, counted_on) + days <= ?::date", day);
        todo(todo, PROMISE + ".edit", "Regular gifts with a problem", "charity.promise", "trouble", "filled", null, "promise WHERE trouble IS NOT NULL AND state <> 'ENDED' AND archived_at IS NULL");
        todo(todo, GRANT + ".edit", "Reports we owe within two weeks", "charity.grant_won", "state", "is", "WON", "grant_task t JOIN charity.grant_won g ON g.id = t.parent_id WHERE g.state = 'WON' AND g.archived_at IS NULL AND t.done_on IS NULL AND t.due_on <= ?::date + 14", day);
        var appeals = db.resultQuery("SELECT a.id, a.name, coalesce((SELECT sum(g.amount) FROM charity.gift g WHERE g.appeal_id = a.id AND g.state = 'RECEIVED'), 0), a.goal, a.ends_on FROM charity.appeal a WHERE a.state = 'OPEN' AND a.archived_at IS NULL ORDER BY a.ends_on NULLS LAST, a.name LIMIT 12")
                .fetch(r -> new AppealCard(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, LocalDate.class)));
        var shifts = !can(SHIFT + ".view") ? List.<ShiftCard>of() : db.resultQuery("SELECT id, name, starts_at, ends_at, place, coming, needed FROM charity.shift WHERE state = 'OPEN' AND archived_at IS NULL AND ends_at > now() AND starts_at < now() + interval '14 days' ORDER BY starts_at, name LIMIT 20")
                .fetch(r -> new ShiftCard(r.get(0, UUID.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, OffsetDateTime.class), r.get(4, String.class), r.get(5, Integer.class), r.get(6, Integer.class)));
        var got = "SELECT coalesce(sum(amount), 0) FROM charity.gift WHERE state = 'RECEIVED' AND kind = 'MONEY' AND archived_at IS NULL AND date BETWEEN ?::date AND ?::date";
        return new Today(money ? sum(got, first, day) : null, money ? sum(got, first.minusYears(1), day.minusYears(1)) : null, !money ? 0 : db.fetchSingle("SELECT count(DISTINCT contact_id)::int FROM charity.gift WHERE state = 'RECEIVED' AND archived_at IS NULL AND date BETWEEN ?::date AND ?::date", day.minusYears(1).plusDays(1), day).get(0, Integer.class),
                money ? sum("SELECT " + MONTHLY + " FROM charity.promise p WHERE p.state = 'ACTIVE' AND p.archived_at IS NULL") : null, money ? funds.balances() : List.of(), appeals, shifts, todo, can(GIFT + ".edit") ? shorts("g.state = 'RECEIVED' AND g.thanked_on IS NULL ORDER BY g.amount DESC, g.id LIMIT 10") : List.of(), can(CharityTypes.TAKE));
    }

    // ---- writing down gifts

    record Desk(List<Named> accounts, List<Named> funds, List<Named> appeals, List<Named> grants, boolean tax, String currency) {}
    @GetMapping("/desk")
    Desk desk() {
        need(CharityTypes.TAKE);
        return new Desk(accounts(), named("SELECT id, name FROM charity.fund WHERE archived_at IS NULL ORDER BY usual DESC, name"), named("SELECT id, name FROM charity.appeal WHERE state = 'OPEN' AND archived_at IS NULL ORDER BY name"), named("SELECT id, name FROM charity.grant_won WHERE state = 'WON' AND archived_at IS NULL ORDER BY name"), settings.get().taxPercent() != null, companies.get().currencyCode());
    }
    /** Everything from one table is saved, or nothing. */
    @PostMapping("/gifts")
    Taken take(@RequestBody Take t) {
        need(CharityTypes.TAKE);
        if (t.rows() == null || t.rows().isEmpty() || t.rows().size() > 200) throw Problem.invalidField("rows", "Write down 1 to 200 gifts.");
        var ids = new ArrayList<UUID>();
        var total = BigDecimal.ZERO;
        int line = 0;
        for (var r : t.rows()) {
            line++;
            try {
                var contact = r.contactId() != null ? r.contactId() : contact(r);
                var g = gifts.expect(new Gifts.New(contact, r.kind(), r.amount(), r.what(), r.grantId() == null ? "DESK" : "GRANT", r.fundId(), r.appealId(), null, null, r.grantId(), null, r.anonymous(), null, null, r.tax(), t.date(), true, r.note(), r.requestId()));
                // The same table sent twice changes nothing the second time.
                if (g.is("state", "EXPECTED") && !r.expected()) g = gifts.receive(g, new Gifts.Paid(t.accountId(), t.method(), r.reference(), t.date()));
                else if (g.is("state", "EXPECTED") && r.expected()) letters.expected(g, gifts.giver(contact));
                ids.add(g.id());
                total = total.add(g.number("amount"));
            } catch (Problem p) {
                if (t.rows().size() == 1) throw p;
                throw Problem.invalidField("rows", "Line " + line + ": " + why(p));
            }
        }
        return new Taken(ids.size(), total, ids);
    }
    private static String why(Problem p) { return p.fields() == null || p.fields().isEmpty() ? p.getMessage() : p.fields().values().iterator().next(); }
    private UUID contact(Row r) {
        var name = blank(r.name());
        if (name == null) return gifts.somebody();
        if (blank(r.email()) != null) {
            Visitors.check(name, r.email());
            return Actor.withModuleRights(() -> visitors.customer(name, r.email(), r.phone(), "gave something"));
        }
        return gifts.make(com.modulyard.contacts.Contacts.CONTACT, Settings.with("name", Visitors.text(name, 200), "kind", "PERSON", "customer", true, "phone", blank(r.phone())));
    }
    @GetMapping("/gifts/{id}")
    GiftView gift(@PathVariable UUID id) {
        var g = records.get(GIFT, id);
        boolean asked = gifts.asked(g), take = can(CharityTypes.TAKE), change = can(CharityTypes.MONEY);
        return new GiftView(take && g.is("state", "EXPECTED") && !asked, change && g.is("state", "RECEIVED"), asked, take || change ? accounts() : List.of(), letters.gift(g), db.fetchSingle("SELECT email FROM contacts.contact WHERE id = ?::uuid", g.link("contactId")).get(0, String.class));
    }
    @PostMapping("/gifts/{id}/receive")
    void receive(@PathVariable UUID id, @RequestBody Receive r) { need(CharityTypes.TAKE); gifts.receive(records.get(GIFT, id), new Gifts.Paid(r.accountId(), r.method(), r.reference(), r.date())); }
    @PostMapping("/gifts/{id}/back")
    void back(@PathVariable UUID id, @RequestBody Back b) { need(CharityTypes.MONEY); gifts.giveBack(records.get(GIFT, id), b.accountId(), b.why()); }

    @PostMapping("/boxes/{id}/count")
    Id count(@PathVariable UUID id, @RequestBody Counted c) {
        need(CharityTypes.TAKE);
        var box = records.lock(BOX, id);
        if (blank(c.by()) == null || blank(c.with()) == null || c.by().strip().equalsIgnoreCase(c.with().strip())) throw Problem.invalidField(blank(c.by()) == null ? "by" : "with", "Two people count a box together. Write down both.");
        var g = gifts.expect(new Gifts.New(gifts.somebody(), "MONEY", c.amount(), null, "BOX", box.link("fundId"), box.link("appealId"), null, null, null, id, true, null, null, false, c.date(), true, "Counted by " + c.by().strip() + " and " + c.with().strip(), c.requestId()));
        if (g.is("state", "EXPECTED")) {
            gifts.receive(g, new Gifts.Paid(c.accountId(), "CASH", box.text("name"), c.date()));
            gifts.set(BOX, id, Settings.with("countedOn", c.date() == null ? companies.get().today() : c.date()), "counted " + companies.get().money(c.amount()));
        }
        return new Id(g.id());
    }
    @GetMapping("/boxes/{id}")
    List<Short> box(@PathVariable UUID id) { records.get(BOX, id); return shorts("g.box_id = ?::uuid ORDER BY g.date DESC, g.id DESC LIMIT 24", id); }

    // ---- appeals, funds, givers and grants

    @GetMapping("/appeals/{id}")
    AppealView appeal(@PathVariable UUID id) {
        var a = records.get(APPEAL, id);
        var r = db.fetchSingle("SELECT coalesce(sum(amount) FILTER (WHERE state = 'RECEIVED'), 0), coalesce(sum(amount) FILTER (WHERE state = 'EXPECTED' AND later), 0), count(DISTINCT contact_id) FILTER (WHERE state = 'RECEIVED')::int, count(*) FILTER (WHERE state = 'RECEIVED')::int FROM charity.gift WHERE appeal_id = ?::uuid AND archived_at IS NULL", id);
        var raised = r.get(0, BigDecimal.class);
        return new AppealView(raised, matched(a, raised), r.get(1, BigDecimal.class), r.get(2, Integer.class), r.get(3, Integer.class), sum("SELECT " + MONTHLY + " FROM charity.promise p WHERE p.state = 'ACTIVE' AND p.appeal_id = ?::uuid", id), can(GIFT + ".view") ? shorts("g.state = 'RECEIVED' AND g.appeal_id = ?::uuid ORDER BY g.date DESC, g.id DESC LIMIT 8", id) : List.of(), pages(id), letters.appeal(id), can(CharityTypes.TAKE));
    }
    private List<Side> pages(UUID appeal) {
        return db.resultQuery("SELECT f.id, f.name, f.state, coalesce((SELECT sum(g.amount) FROM charity.gift g WHERE g.fundraiser_id = f.id AND g.state = 'RECEIVED'), 0) AS got, f.goal FROM charity.fundraiser f WHERE f.appeal_id = ?::uuid AND f.archived_at IS NULL ORDER BY got DESC, f.name LIMIT 50", appeal).fetch(CharityController::side);
    }
    static Side side(org.jooq.Record r) { return new Side(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class)); }
    record PageView(BigDecimal raised, int gifts, String address) {}
    @GetMapping("/fundraisers/{id}")
    PageView fundraiser(@PathVariable UUID id) {
        var f = records.get(FUNDRAISER, id);
        var r = db.fetchSingle("SELECT coalesce(sum(amount), 0), count(*)::int FROM charity.gift WHERE fundraiser_id = ?::uuid AND state = 'RECEIVED'", id);
        return new PageView(r.get(0, BigDecimal.class), r.get(1, Integer.class), letters.fundraiser(f));
    }
    @GetMapping("/funds/{id}")
    FundView fund(@PathVariable UUID id) {
        need(CharityTypes.REPORTS);
        records.get(FUND, id);
        var costs = db.resultQuery("SELECT a.id, a.name, 'COST', sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), NULL::numeric FROM charity.fund f JOIN accounting.entry_line l ON l.cost_centre_id = f.cost_centre_id JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' JOIN accounting.account a ON a.id = l.account_id AND a.kind IN ('EXPENSE', 'COST_OF_SALES') WHERE f.id = ?::uuid GROUP BY a.id, a.name HAVING sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) <> 0 ORDER BY 4 DESC LIMIT 12", id).fetch(CharityController::side);
        return new FundView(funds.balance(id), costs, can(CharityTypes.MONEY), named("SELECT id, name FROM charity.fund WHERE archived_at IS NULL AND id <> ?::uuid ORDER BY usual DESC, name", id));
    }
    @PostMapping("/funds/{id}/move")
    void move(@PathVariable UUID id, @RequestBody Move m) { need(CharityTypes.MONEY); funds.move(records.get(FUND, id), m.to(), m.amount(), m.why()); }

    @GetMapping("/givers/{id}")
    GiverView giver(@PathVariable UUID id) {
        var g = records.get(GIVER, id);
        var contact = g.link("contactId");
        return new GiverView(can(GIFT + ".view") ? shorts("g.contact_id = ?::uuid ORDER BY g.date DESC, g.id DESC LIMIT 12", contact) : List.of(), !can(PROMISE + ".view") ? List.of() : db.resultQuery("SELECT id, amount, every, state, next_on, pay_by FROM charity.promise WHERE contact_id = ?::uuid AND state <> 'ENDED' AND archived_at IS NULL ORDER BY id", contact)
                .fetch(r -> new PromiseView(r.get(0, UUID.class), r.get(1, BigDecimal.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, String.class))), db.fetch("SELECT DISTINCT extract(year FROM date)::int AS y FROM charity.gift WHERE contact_id = ?::uuid AND state = 'RECEIVED' ORDER BY y DESC", contact).getValues(0, Integer.class), letters.giver(g), can(CharityTypes.TAKE));
    }
    @PostMapping("/promises")
    Id promise(@RequestBody NewPromise p) {
        need(CharityTypes.TAKE);
        if (p.contactId() == null) throw Problem.invalidField("contactId", "Choose who gives.");
        return new Id(promises.start(new Promises.Start(p.contactId(), p.amount(), p.every(), "BANK", p.startsOn(), p.untilOn(), p.fundId(), p.appealId(), p.tax(), p.note()), "ACTIVE").id());
    }
    @PostMapping("/promises/{id}/amount")
    void amount(@PathVariable UUID id, @RequestBody Amount a) {
        var p = records.get(PROMISE, id);
        access.edit(PROMISE, p);
        promises.change(p, a.amount(), "changed the amount");
    }
    /** Mails the statement of a year to everybody who gave and wants one. */
    @PostMapping("/statements")
    Count statements(@RequestBody Year y) {
        need(CharityTypes.MONEY);
        if (y.year() < 2000 || y.year() > companies.get().today().getYear()) throw Problem.invalidField("year", "Choose a year.");
        var all = db.fetch("SELECT p.id FROM charity.giver p JOIN contacts.contact c ON c.id = p.contact_id AND c.email IS NOT NULL WHERE p.statement AND p.archived_at IS NULL AND EXISTS (SELECT 1 FROM charity.gift g WHERE g.contact_id = p.contact_id AND g.state = 'RECEIVED' AND extract(year FROM g.date) = ?) ORDER BY p.id", y.year()).getValues(0, UUID.class);
        all.forEach(id -> letters.statement(gifts.get(GIVER, id), y.year()));
        return new Count(all.size());
    }
    @GetMapping("/grants/{id}")
    GrantView grant(@PathVariable UUID id) {
        var g = records.get(GRANT, id);
        return new GrantView(sum("SELECT coalesce(sum(amount), 0) FROM charity.gift WHERE grant_id = ?::uuid AND state = 'RECEIVED'", id), g.link("fundId") == null || !can(CharityTypes.REPORTS) ? null : funds.balance(g.link("fundId")).out(), shorts("g.grant_id = ?::uuid ORDER BY g.date DESC LIMIT 24", id), can(CharityTypes.TAKE) && g.is("state", "WON"));
    }

    // ---- tax

    @GetMapping("/claims/open")
    Helping.Claimable open(@RequestParam LocalDate from, @RequestParam LocalDate to) { need(CharityTypes.MONEY); return helping.claimable(from, to); }
    @PostMapping("/claims")
    Id claim(@RequestBody Span s) { need(CharityTypes.MONEY); return new Id(helping.claim(s.from(), s.to())); }
    record Line(UUID id, String number, LocalDate date, String name, String address, BigDecimal amount) {}
    record ClaimView(List<Line> gifts, List<Named> accounts) {}
    @GetMapping("/claims/{id}")
    ClaimView claim(@PathVariable UUID id) {
        need(CharityTypes.MONEY);
        records.get(CLAIM, id);
        return new ClaimView(db.resultQuery("SELECT g.id, g.number, g.date, g.name, (SELECT p.address FROM charity.giver p WHERE p.contact_id = g.contact_id AND p.archived_at IS NULL ORDER BY p.id LIMIT 1), g.amount FROM charity.gift g WHERE g.claim_id = ?::uuid ORDER BY g.date, g.number", id)
                .fetch(r -> new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class))), accounts());
    }
    @PostMapping("/claims/{id}/paid")
    void paid(@PathVariable UUID id, @RequestBody PaidOn p) { need(CharityTypes.MONEY); helping.claimPaid(records.get(CLAIM, id), p.accountId(), p.date()); }

    // ---- help

    @GetMapping("/help/{id}")
    HelpView help(@PathVariable UUID id) {
        var h = records.get(HELP, id);
        var total = helping.given(id);
        boolean decide = can(CharityTypes.DECIDE), pay = can(CharityTypes.MONEY);
        int before = h.text("email") == null && h.text("phone") == null ? 0 : db.fetchSingle("SELECT count(*)::int FROM charity.help WHERE id <> ?::uuid AND archived_at IS NULL AND (lower(email) = lower(?) OR phone = ?)", id, h.text("email"), h.text("phone")).get(0, Integer.class);
        return new HelpView(!can(GIVEN + ".view") ? List.of() : db.resultQuery("SELECT id, number, date, kind, amount, state, what FROM charity.given WHERE help_id = ?::uuid ORDER BY date DESC, id DESC", id).fetch(r -> new Short(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, String.class), r.get(6, String.class))),
                total, h.number("amount") == null ? null : h.number("amount").subtract(total), decide && h.is("state", "ASKED"), settings.get().twoPeople() && Actor.current().userId() != null && Actor.current().userId().equals(h.link("madeBy")), pay && h.is("state", "AGREED"), pay ? accounts() : List.of(), decide || pay ? named("SELECT id, name FROM charity.fund WHERE archived_at IS NULL ORDER BY usual DESC, name") : List.of(), before);
    }
    @PostMapping("/help/{id}/decide")
    void decide(@PathVariable UUID id, @RequestBody Decision d) { need(CharityTypes.DECIDE); helping.decide(records.get(HELP, id), d.yes(), d.amount(), d.fund(), d.reason(), d.tell()); }
    @PostMapping("/help/{id}/give")
    Id give(@PathVariable UUID id, @RequestBody Helping.Give g) { need(CharityTypes.MONEY); return new Id(helping.give(records.get(HELP, id), g)); }

    // ---- volunteers

    @GetMapping("/shifts/{id}")
    ShiftView shift(@PathVariable UUID id) {
        var s = records.get(SHIFT, id);
        boolean edit = can(SHIFT + ".edit") && can(VOLUNTEER + ".view");
        var list = !can(VOLUNTEER + ".view") ? List.<Person>of() : db.resultQuery("SELECT g.id, v.id, v.name, v.phone, g.state, g.hours FROM charity.signup g JOIN charity.volunteer v ON v.id = g.volunteer_id WHERE g.shift_id = ?::uuid AND g.state <> 'CANCELLED' ORDER BY v.name", id)
                .fetch(r -> new Person(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class)));
        var free = !edit || !s.is("state", "OPEN") ? List.<Named>of() : db.fetch("SELECT id FROM charity.volunteer WHERE state = 'ACTIVE' AND archived_at IS NULL ORDER BY name LIMIT 500").getValues(0, UUID.class).stream().map(v -> gifts.get(VOLUNTEER, v)).filter(v -> people.refuse(s, v) == null)
                .sorted(java.util.Comparator.comparing((Rec v) -> !skilled(s, v)).thenComparing(v -> v.text("name"))).map(v -> new Named(v.id(), v.text("name") + (s.text("skill") != null && skilled(s, v) ? ", " + s.text("skill") : ""))).toList();
        return new ShiftView(list, free, edit, !People.at(s, "startsAt").isAfter(OffsetDateTime.now().plusHours(1)), new BigDecimal(java.time.Duration.between(People.at(s, "startsAt"), People.at(s, "endsAt")).toMinutes()).divide(new BigDecimal(60), 2, java.math.RoundingMode.HALF_UP).stripTrailingZeros());
    }
    private static boolean skilled(Rec s, Rec v) { return s.text("skill") != null && v.get("skills") != null && java.util.Arrays.stream((String[]) v.get("skills")).anyMatch(x -> x.equalsIgnoreCase(s.text("skill"))); }
    private Rec shiftToChange(UUID id) {
        var s = records.get(SHIFT, id);
        access.edit(SHIFT, s);
        return people.shift(id);
    }
    @PostMapping("/shifts/{id}/people/{volunteer}")
    void join(@PathVariable UUID id, @PathVariable UUID volunteer) { records.get(VOLUNTEER, volunteer); people.join(shiftToChange(id), volunteer, true); }
    @PostMapping("/shifts/{id}/people/{volunteer}/remove")
    void leave(@PathVariable UUID id, @PathVariable UUID volunteer) { people.leave(shiftToChange(id), volunteer, false); }
    @PostMapping("/shifts/{id}/signups/{signup}")
    void came(@PathVariable UUID id, @PathVariable UUID signup, @RequestBody Hours h) { people.came(shiftToChange(id), signup, h.came(), h.hours()); }
    @GetMapping("/volunteers/{id}")
    VolunteerView volunteer(@PathVariable UUID id) {
        records.get(VOLUNTEER, id);
        return new VolunteerView(times(id), letters.volunteer(id));
    }
    List<Time> times(UUID volunteer) {
        return db.resultQuery("SELECT h.id, h.name, h.starts_at, h.place, g.state, g.hours FROM charity.signup g JOIN charity.shift h ON h.id = g.shift_id WHERE g.volunteer_id = ?::uuid AND g.state <> 'CANCELLED' ORDER BY h.starts_at DESC LIMIT 30", volunteer)
                .fetch(r -> new Time(r.get(0, UUID.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class)));
    }
}
