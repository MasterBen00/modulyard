package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.*;

import com.modulyard.accounting.Settlements;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.Prices;
import com.modulyard.contacts.ContactLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Everything a till asks for. Whoever may sell may do all of this; discounts, returns and shifts ask for a PIN as well. */
@RestController
@RequestMapping("/api/pos")
class TillController {

    record CompanyInfo(UUID id, String name, String currency, int decimals, String numberFormat, String dateFormat, String timeZone, String details) {}
    /** @param next the number of the next receipt, as far as the server knows */
    record OpenShift(UUID id, String name, UUID tillId, UUID cashierId, java.time.OffsetDateTime openedAt, String device, int next) {}
    record TillInfo(UUID id, String name, String code, String branch, OpenShift shift, PosRules.Shop shop, boolean reader) {}
    record CashierInfo(UUID id, String name, boolean manager, boolean ready) {}
    record MethodInfo(UUID id, String name, String kind, boolean askReference, boolean onReader) {}
    record ReasonInfo(UUID id, String name, String way) {}
    record Favourite(UUID itemId, String name) {}
    record Start(CompanyInfo company, PosRules.Settings settings, BigDecimal roundTo, boolean stock, boolean booksReady, List<TillInfo> tills, List<CashierInfo> cashiers, List<MethodInfo> methods, List<ReasonInfo> reasons, List<Favourite> favourites, List<Rewards.Coupon> coupons, boolean tables, boolean collects) {}

    /** @param from how many of the item's own unit it takes @param list whether a price list says so */
    record Break(BigDecimal from, BigDecimal price, boolean list) {}
    record Unit(UUID id, String symbol, int decimals, BigDecimal quantity, BigDecimal price) {}
    record Code(String code, UUID unitId) {}
    record Item(UUID id, String name, String code, UUID variantOf, String variant, boolean hasVariants, String category, List<Unit> units, List<Break> prices, List<Code> barcodes, UUID taxGroupId, BigDecimal taxPercent, boolean counted, String tracking) {}
    /** @param changes the next day within two weeks on which other prices or taxes begin, on the first page of today's items */
    record Page(List<Item> items, UUID next, PosRules.Assortment assortment, LocalDate changes) {}

    record AskLine(UUID itemId, UUID unitId, BigDecimal quantity) {}
    record Ask(UUID contactId, List<AskLine> lines, UUID tillId) {}
    record Customer(UUID id, String name, String phone, String email, BigDecimal limit, BigDecimal owed, BigDecimal credit, boolean blocked, int points, String level) {}
    record NewCustomer(String name, String phone, String email) {}
    record Opening(UUID tillId, String device, UUID cashierId, String pin, BigDecimal opening) {}
    record Closing(String device, UUID cashierId, String pin, BigDecimal counted, List<Shifts.Count> counts, String note) {}
    record Pin(UUID cashierId, String pin) {}
    record Approve(UUID shiftId, UUID managerId, String pin) {}
    record Made(UUID id) {}
    record To(String email) {}

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(TillController.class);
    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final PosRules rules;
    private final Shifts shifts;
    private final Tills tills;
    private final SaleGoods saleGoods;
    private final ObjectProvider<Goods> goods;
    private final Prices prices;
    private final ContactLookup contacts;
    private final Settlements settlements;
    private final Records records;
    private final Company.Current companies;
    private final Jobs jobs;
    private final Throttle throttle;
    private final History history;
    private final Rewards rewards;
    private final Layaways layaways;
    private final Collections collections;
    private final CardPayments readers;

    TillController(DSLContext db, TransactionTemplate transaction, PosRules rules, Shifts shifts, Tills tills, SaleGoods saleGoods, ObjectProvider<Goods> goods, Prices prices, ContactLookup contacts, Settlements settlements, Records records, Company.Current companies, Jobs jobs,
            Throttle throttle, History history, Rewards rewards, Layaways layaways, Collections collections, CardPayments readers) {
        this.readers = readers;
        this.collections = collections;
        this.layaways = layaways;
        this.rewards = rewards;
        this.db = db;
        this.transaction = transaction;
        this.rules = rules;
        this.shifts = shifts;
        this.tills = tills;
        this.saleGoods = saleGoods;
        this.goods = goods;
        this.prices = prices;
        this.contacts = contacts;
        this.settlements = settlements;
        this.records = records;
        this.companies = companies;
        this.jobs = jobs;
        this.throttle = throttle;
        this.history = history;
    }

    /** A cashier needs only the right to sell, although a sale touches the books and the stock. */
    private <T> T till(Supplier<T> work) {
        Actor.current().require(PosTypes.SELL);
        return Actor.withModuleRights(() -> transaction.execute(t -> work.get()));
    }

    @GetMapping("/start")
    public Start start() {
        return till(() -> {
            var c = companies.get();
            var books = db.fetchOne("SELECT round_to FROM accounting.settings");
            var ready = rules.withPin();
            boolean withReaders = readers.ready();
            var open = db.resultQuery("SELECT s.id, s.name, s.till_id, s.cashier_id, s.opened_at, s.device, (SELECT count(*) + 1 FROM pos.sale x WHERE x.shift_id = s.id), (SELECT coalesce(max(substring(x.number FROM '[0-9]+$')::integer), 0) + 1 FROM pos.sale x WHERE x.shift_id = s.id) FROM pos.shift s WHERE s.state = 'OPEN'")
                    .fetch(r -> new OpenShift(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, java.time.OffsetDateTime.class), r.get(5, String.class), r.get(7, Integer.class)));
            return new Start(new CompanyInfo(c.id(), c.name(), c.currencyCode(), Company.decimals(c.currencyCode()), c.numberFormat(), c.dateFormat(), c.timeZone().getId(), c.printDetails()), rules.settings(), books == null ? null : books.get(0, BigDecimal.class),
                    goods.getIfAvailable() != null, books != null,
                    db.resultQuery("SELECT t.id, t.name, t.code, b.name, t.reader IS NOT NULL FROM pos.till t LEFT JOIN platform.branch b ON b.id = t.branch_id WHERE t.archived_at IS NULL ORDER BY t.name")
                            .fetch(r -> new TillInfo(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), open.stream().filter(s -> s.tillId().equals(r.get(0, UUID.class))).findFirst().orElse(null), rules.shop(r.get(0, UUID.class)).orElse(null), withReaders && r.get(4, Boolean.class))),
                    db.resultQuery("SELECT id, name, manager FROM pos.cashier WHERE archived_at IS NULL ORDER BY name").fetch(r -> new CashierInfo(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), ready.contains(r.get(0, UUID.class)))),
                    db.resultQuery("SELECT id, name, kind, ask_reference, on_reader FROM pos.method WHERE archived_at IS NULL ORDER BY place, name").fetch(r -> new MethodInfo(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, Boolean.class))),
                    db.resultQuery("SELECT id, name, way FROM pos.reason WHERE archived_at IS NULL ORDER BY way, name").fetch(r -> new ReasonInfo(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class))),
                    db.resultQuery("SELECT f.item_id, f.name FROM pos.favourite f JOIN catalogue.item i ON i.id = f.item_id WHERE f.archived_at IS NULL AND i.archived_at IS NULL AND i.state = 'ACTIVE' ORDER BY f.place, f.name").fetch(r -> new Favourite(r.get(0, UUID.class), r.get(1, String.class))), rewards.coupons(c.today()),
                    db.fetchOne("SELECT 1 FROM pos.dining_table WHERE archived_at IS NULL LIMIT 1") != null, collections.any());
        });
    }

    /**
     * All items a till can sell, with the price for somebody we do not know. The till keeps them, so it can sell without a connection.
     * @param on a day in the next two weeks, or null for today. A till gets the prices of the next change early, so they count from midnight without a connection too
     */
    @GetMapping("/items")
    public Page items(@RequestParam(required = false) UUID after, @RequestParam(defaultValue = "1000") int size, @RequestParam(required = false) UUID till, @RequestParam(required = false) LocalDate on) {
        int most = Math.clamp(size, 1, 2000);
        return till(() -> {
            var c = companies.get();
            if (on != null && (on.isBefore(c.today()) || on.isAfter(c.today().plusDays(14)))) throw Problem.invalid("Prices are given for the next two weeks only.");
            var today = on == null ? c.today() : on;
            var shop = till == null ? null : rules.shop(till).orElse(null);
            var chosen = shop == null ? null : shop.priceList();
            var assortment = shop == null ? null : shop.assortment();
            var release = assortment == null ? null : assortment.id();
            if (till != null && after == null && on == null) db.execute("UPDATE pos.till SET prices_at = now() WHERE id = ?::uuid", till);
            var base = db.fetch("""
                    SELECT i.id, i.name, i.code, i.variant_of_id, i.variant, EXISTS (SELECT 1 FROM catalogue.item v WHERE v.variant_of_id = i.id AND v.archived_at IS NULL), g.name, u.id, u.symbol, u.decimals, i.tax_group_id,
                           (SELECT r.percent FROM catalogue.tax_rate r WHERE r.parent_id = i.tax_group_id AND r.starts_on <= ?::date ORDER BY r.starts_on DESC LIMIT 1), i.kind = 'GOODS'
                      FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN catalogue.category g ON g.id = i.category_id
                     WHERE i.archived_at IS NULL AND i.state = 'ACTIVE' AND (?::uuid IS NULL OR i.id > ?::uuid)
                       AND (pos.in_assortment(?::uuid, i.id, i.variant_of_id) OR EXISTS (
                           SELECT 1 FROM catalogue.item v JOIN pos.assortment_item a ON a.item_id = v.id
                           WHERE v.variant_of_id = i.id AND v.archived_at IS NULL AND v.state = 'ACTIVE' AND a.parent_id = ?::uuid))
                     ORDER BY i.id LIMIT ?""", today, after, after, release, release, most);
            Object ids = base.getValues(0, UUID.class).toArray(UUID[]::new);
            var units = new HashMap<UUID, List<Unit>>();
            for (var r : base) units.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(new Unit(r.get(7, UUID.class), r.get(8, String.class), r.get(9, Integer.class), BigDecimal.ONE, null));
            for (var r : db.fetch("SELECT p.parent_id, u.id, u.symbol, u.decimals, p.quantity, p.price FROM catalogue.item_pack p JOIN catalogue.unit u ON u.id = p.unit_id WHERE p.parent_id = ANY(?::uuid[]) ORDER BY p.position", ids)) {
                units.get(r.get(0, UUID.class)).add(new Unit(r.get(1, UUID.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class)));
            }
            var codes = db.resultQuery("SELECT item_id, code, unit_id FROM catalogue.barcode WHERE item_id = ANY(?::uuid[])", ids).fetchGroups(r -> r.get(0, UUID.class), r -> new Code(r.get(1, String.class), r.get(2, UUID.class)));
            // The same order of rules as Prices.find, for every quantity at which the price may change.
            var found = new HashMap<UUID, List<Break>>();
            for (var r : db.fetch("""
                    WITH RECURSIVE up AS (SELECT id AS leaf, id, parent_id, 0 AS steps FROM catalogue.category
                        UNION ALL SELECT up.leaf, c.id, c.parent_id, up.steps + 1 FROM catalogue.category c JOIN up ON c.id = up.parent_id WHERE up.steps < 20),
                    rule AS MATERIALIZED (SELECT l.id AS list, NOT l.id = ?::uuid IS TRUE AS common, l.starts_on, l.round_to, l.keep_margin, r.* FROM catalogue.price_list l JOIN catalogue.price_rule r ON r.parent_id = l.id
                        WHERE l.archived_at IS NULL AND l.state = 'ACTIVE' AND (l.everyone OR l.id = ?::uuid) AND l.currency_code = ? AND coalesce(l.starts_on <= ?::date, true) AND coalesce(l.ends_on >= ?::date, true)),
                    fits AS (SELECT i.id AS item, i.sales_price, r.common, r.list, r.starts_on, r.min_quantity, catalogue.rule_price(r.price, r.discount, r.markup, i.sales_price, i.cost, r.round_to, ?::int, CASE WHEN r.keep_margin THEN catalogue.least_margin(i.category_id) END) AS price, r.position, CASE WHEN r.item_id = i.id THEN 0 WHEN r.item_id IS NOT NULL THEN 1 WHEN r.category_id IS NOT NULL THEN 2 ELSE 3 END AS target, up.steps
                        FROM catalogue.item i JOIN rule r ON (r.item_id IS NULL OR r.item_id IN (i.id, i.variant_of_id)) LEFT JOIN up ON up.leaf = i.category_id AND up.id = r.category_id
                       WHERE i.id = ANY(?::uuid[]) AND (r.category_id IS NULL OR up.id IS NOT NULL) AND (r.price IS NOT NULL OR r.discount IS NOT NULL AND i.sales_price IS NOT NULL OR r.markup IS NOT NULL AND i.cost IS NOT NULL)),
                    starts AS (SELECT DISTINCT item, min_quantity AS quantity FROM fits)
                    SELECT i.id, 0::numeric, i.sales_price FROM catalogue.item i WHERE i.id = ANY(?::uuid[]) AND i.sales_price IS NOT NULL
                    UNION ALL
                    SELECT s.item, s.quantity, w.price FROM starts s CROSS JOIN LATERAL (SELECT f.* FROM fits f WHERE f.item = s.item AND f.min_quantity <= s.quantity
                        ORDER BY f.common, f.target, f.steps, f.min_quantity DESC, f.starts_on DESC NULLS LAST, f.list DESC, f.position LIMIT 1) w
                    ORDER BY 1, 2""", chosen, chosen, c.currencyCode(), today, today, Company.decimals(c.currencyCode()), ids, ids)) {
                boolean list = r.get(1, BigDecimal.class).signum() != 0;
                found.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(new Break(r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), list));
            }
            var tracked = goods.getIfAvailable() == null ? Map.<UUID, String>of() : goods.getObject().tracked();
            var all = base.map(r -> {
                var id = r.get(0, UUID.class);
                return new Item(id, r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, Boolean.class), r.get(6, String.class), units.get(id), found.getOrDefault(id, List.of()), codes.getOrDefault(id, List.of()), r.get(10, UUID.class),
                        r.get(11, BigDecimal.class), r.get(12, Boolean.class), tracked.get(id));
            });
            var changes = on != null || after != null ? null : db.fetchSingle("""
                    SELECT min(d) FROM (SELECT l.starts_on AS d FROM catalogue.price_list l WHERE l.archived_at IS NULL AND l.state = 'ACTIVE' AND (l.everyone OR l.id = ?::uuid)
                        UNION ALL SELECT l.ends_on + 1 FROM catalogue.price_list l WHERE l.archived_at IS NULL AND l.state = 'ACTIVE' AND (l.everyone OR l.id = ?::uuid)
                        UNION ALL SELECT r.starts_on FROM catalogue.tax_rate r) x WHERE d > ?::date AND d <= ?::date + 14""", chosen, chosen, today, today).get(0, LocalDate.class);
            return new Page(all, all.size() < most ? null : all.getLast().id(), assortment, changes);
        });
    }

    /** The price list head office chose for the shop of a till. */
    private UUID listOf(UUID till) { return till == null ? null : rules.shop(till).map(PosRules.Shop::priceList).orElse(null); }

    /** Prices for a known customer. Null where there is none. */
    @PostMapping("/prices")
    public List<BigDecimal> prices(@RequestBody Ask ask) {
        if (ask.lines() == null || ask.lines().size() > 500) throw Problem.invalid("Ask for up to 500 items.");
        return till(() -> {
            var all = new ArrayList<BigDecimal>();
            var list = listOf(ask.tillId());
            for (var l : ask.lines()) {
                try {
                    all.add(prices.find(new Prices.Ask(l.itemId(), l.unitId(), l.quantity(), ask.contactId(), null, null, list)).amount());
                } catch (Problem none) {
                    all.add(null);
                }
            }
            return all;
        });
    }

    /** Batches and serial numbers that are free here: of one item, or with one number. */
    @GetMapping("/lots")
    public List<Goods.Numbered> lots(@RequestParam UUID till, @RequestParam(required = false) UUID item, @RequestParam(required = false) String number) {
        return till(() -> goods.getIfAvailable() == null || item == null && (number == null || number.isBlank()) ? List.<Goods.Numbered>of() : goods.getObject().numbered(item, number == null ? null : number.strip(), records.get(TILL, till).link("warehouseId")));
    }

    @GetMapping("/stock/{item}")
    public Goods.Level stock(@PathVariable UUID item, @RequestParam UUID till) {
        return till(() -> {
            if (goods.getIfAvailable() == null) throw Problem.notFound();
            return goods.getObject().level(item, records.get(TILL, till).link("warehouseId"));
        });
    }

    /** @param here the place this till sells from */
    record Shop(UUID id, String name, boolean here, BigDecimal free, BigDecimal incoming, java.time.LocalDate nextOn) {}
    record Send(UUID till, UUID from, BigDecimal quantity, UUID unit) {}

    /** What every shop and store has of one item. */
    @GetMapping("/stock/{item}/shops")
    public List<Shop> shops(@PathVariable UUID item, @RequestParam UUID till) {
        return till(() -> {
            if (goods.getIfAvailable() == null) throw Problem.notFound();
            var here = records.get(TILL, till).link("warehouseId");
            return records.find(goods.getObject().placeType(), Records.Query.all()).rows().stream().map(w -> {
                var level = goods.getObject().level(item, w.id());
                return new Shop(w.id(), w.text("name"), w.id().equals(here), level.available(), level.incoming(), level.nextOn());
            }).sorted(java.util.Comparator.comparing((Shop x) -> !x.here()).thenComparing(Shop::free, java.util.Comparator.reverseOrder())).toList();
        });
    }

    /** Asks another shop to send something. Nothing moves before somebody there sends it. */
    @PostMapping("/stock/{item}/ask")
    public Made ask(@PathVariable UUID item, @RequestBody Send s) {
        return till(() -> {
            if (goods.getIfAvailable() == null) throw Problem.notFound();
            var till = records.get(TILL, s.till());
            if (till.link("warehouseId") == null) throw Problem.conflict("Choose under Tills which stock this till sells from first.");
            if (s.quantity() == null || s.quantity().signum() <= 0) throw Problem.invalidField("quantity", "Enter a quantity above zero.");
            if (s.from() == null || s.from().equals(till.link("warehouseId"))) throw Problem.invalidField("from", "Choose another shop.");
            return new Made(goods.getObject().ask(s.from(), till.link("warehouseId"), "Asked for at " + till.text("name"), List.of(new Goods.Line(item, s.unit(), s.quantity(), null))));
        });
    }

    // ---- kept for a customer

    @GetMapping("/layaways")
    public List<Layaways.View> layaways(@RequestParam(defaultValue = "") String find) { return till(() -> layaways.open(find)); }

    @PostMapping("/layaways")
    public Layaways.View putAside(@RequestBody Layaways.New n) { return till(() -> layaways.start(n)); }

    @PostMapping("/layaways/{id}/deposits")
    public Layaways.View deposit(@PathVariable UUID id, @RequestBody Layaways.More m) { return till(() -> layaways.more(id, m)); }

    @PostMapping("/layaways/{id}/keep")
    public Layaways.View keep(@PathVariable UUID id, @RequestBody Layaways.Until u) { return till(() -> layaways.keepUntil(id, u.keepUntil())); }

    @PostMapping("/layaways/{id}/cancel")
    public Layaways.View cancel(@PathVariable UUID id, @RequestBody Layaways.Stop s) { return till(() -> layaways.cancel(id, s)); }

    // ---- orders from elsewhere

    @GetMapping("/collect")
    public List<com.modulyard.catalogue.Collecting.Order> collect(@RequestParam(defaultValue = "") String find) { return till(() -> collections.waiting(find)); }

    @PostMapping("/collect/{type}/{id}")
    public void hand(@PathVariable String type, @PathVariable UUID id, @RequestBody Collections.Handed h) { till(() -> { collections.hand(type, id, h); return true; }); }

    // ---- customers

    @GetMapping("/customers")
    public List<Customer> customers(@RequestParam String find) {
        if (find.strip().length() < 2) return List.of();
        var like = "%" + find.strip().replaceAll("([\\\\%_])", "\\\\$1") + "%";
        return till(() -> db.fetch("SELECT id FROM contacts.contact WHERE archived_at IS NULL AND id IS DISTINCT FROM (SELECT walk_in_id FROM pos.settings) AND (name ILIKE ? OR phone ILIKE ? OR email ILIKE ?) ORDER BY customer DESC NULLS LAST, name LIMIT 20", like, like, like)
                .getValues(0, UUID.class).stream().map(this::one).toList());
    }

    @GetMapping("/customers/{id}")
    public Customer customer(@PathVariable UUID id) { return till(() -> one(id)); }

    @PostMapping("/customers")
    public Customer add(@RequestBody NewCustomer c) {
        return till(() -> {
            var values = new HashMap<String, Object>(Map.of("kind", "PERSON", "customer", true));
            values.put("name", c.name());
            values.put("phone", c.phone());
            values.put("email", c.email());
            return one(records.create(Contacts.CONTACT, values));
        });
    }

    private Customer one(UUID id) {
        var c = contacts.get(id);
        var row = db.fetchSingle("SELECT c.phone, c.email, (SELECT coalesce(sum(balance), 0) FROM accounting.open_item WHERE side = 'CUSTOMER' AND NOT owed AND contact_id = c.id) FROM contacts.contact c WHERE c.id = ?::uuid", id);
        var standing = settlements.customer(id, companies.get().today());
        var credit = row.get(2, BigDecimal.class).subtract(layaways.kept(id, null)).max(BigDecimal.ZERO);
        return new Customer(id, c.name(), row.get(0, String.class), row.get(1, String.class), c.creditLimit(), standing.owed(), credit, c.blocked(), rewards.points(id), rewards.level(id));
    }

    record GiftCard(String code, BigDecimal balance, java.time.LocalDate expiresOn) {}

    /** What is left on a card. Tries are counted, so nobody can guess codes. */
    @GetMapping("/gift-cards/{code}")
    public GiftCard card(@PathVariable String code) {
        return till(() -> {
            throttle.use("gift card", Actor.current().requireCompany() + " " + Actor.current().userId(), 60);
            var card = rewards.card(code, companies.get().today());
            return new GiftCard(card.code(), card.balance(), card.expiresOn());
        });
    }

    // ---- shifts and cash

    @PostMapping("/shifts")
    public Made open(@RequestBody Opening o) { return new Made(till(() -> shifts.open(o.tillId(), o.device(), o.cashierId(), o.pin(), o.opening()))); }

    @GetMapping("/shifts/{id}/sums")
    public Shifts.Sums sums(@PathVariable UUID id) { return till(() -> shifts.sums(records.get(SHIFT, id).id())); }

    record SettlementNote(long revision, String note) {}

    @GetMapping("/shifts/{id}/settlement")
    public Shifts.Settlement settlement(@PathVariable UUID id) {
        return transaction.execute(t -> shifts.settlement(id));
    }

    @PostMapping("/shifts/{id}/settlement/explain")
    public Shifts.Settlement explain(@PathVariable UUID id, @RequestBody SettlementNote note) {
        return transaction.execute(t -> shifts.settle(id, note.revision(), note.note(), false));
    }

    @PostMapping("/shifts/{id}/settlement/review")
    public Shifts.Settlement review(@PathVariable UUID id, @RequestBody SettlementNote note) {
        return transaction.execute(t -> shifts.settle(id, note.revision(), note.note(), true));
    }

    @PostMapping("/shifts/{id}/close")
    public Shifts.Sums close(@PathVariable UUID id, @RequestBody Closing c) {
        return till(() -> {
            shifts.close(id, c.device(), c.cashierId(), c.pin(), c.counted(), c.counts(), c.note());
            return shifts.sums(id);
        });
    }

    @PostMapping("/cash")
    public Made cash(@RequestBody Shifts.CashMove move) {
        if (move.key() == null) throw Problem.invalid("This has no key.");
        return new Made(till(() -> shifts.moveCash(move)));
    }

    @PostMapping("/pin")
    public PosRules.Cashier pin(@RequestBody Pin p) { return till(() -> rules.check(p.cashierId(), p.pin())); }

    @PostMapping("/approvals")
    public Made approve(@RequestBody Approve a) { return new Made(till(() -> rules.approve(a.shiftId(), a.managerId(), a.pin()))); }

    // ---- sales

    @PostMapping("/sales")
    public Tills.Saved sell(@RequestBody Tills.Sold sold) {
        var saved = till(() -> {
            var made = tills.sell(sold);
            if (!made.again()) saleGoods.later(made.id());
            return made;
        });
        // The sale is safe by now. Moving the goods may fail, and then it waits for somebody.
        if (!saved.again()) Actor.withModuleRights(() -> {
            try {
                saleGoods.move(saved.id());
            } catch (RuntimeException later) {
                LOG.error("The goods of sale {} were not moved. It is tried again in two minutes.", saved.id(), later);
            }
            return null;
        });
        return saved;
    }

    @GetMapping("/receipts")
    public Tills.Receipt find(@RequestParam String number, @RequestParam(required = false) UUID tillId) {
        return till(() -> {
            var row = db.fetchOne("SELECT id FROM pos.sale WHERE number = upper(btrim(?))", number);
            if (row == null) throw Problem.invalidField("number", "There is no receipt with this number.");
            return tills.receipt(row.get(0, UUID.class), tillId == null ? null : records.get(TILL, tillId));
        });
    }

    @GetMapping("/receipts/{id}")
    public Tills.Receipt receipt(@PathVariable UUID id) { return till(() -> tills.receipt(id)); }

    @PostMapping("/receipts/{id}/email")
    public void email(@PathVariable UUID id, @RequestBody To to) {
        if (to.email() == null || to.email().length() > 254 || !to.email().matches("[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+")) throw Problem.invalidField("email", "This is not an email address.");
        till(() -> {
            throttle.use("till receipt", Actor.current().requireCompany().toString(), 200);
            var receipt = tills.receipt(id);
            jobs.add(Email.KIND, new Email(to.email(), "Your receipt " + receipt.number() + " from " + companies.get().name().replaceAll("\\p{Cntrl}", " "), tills.text(receipt)));
            history.add(SALE, id, "sent by email");
            return null;
        });
    }

    // ---- the card reader

    @PostMapping("/card-payments")
    public CardPayments.View payOnReader(@RequestBody CardPayments.Ask a) { return atTill(() -> readers.start(a)); }

    @GetMapping("/card-payments/{id}")
    public CardPayments.View cardPayment(@PathVariable UUID id) { return atTill(() -> readers.look(id)); }

    @PostMapping("/card-payments/{id}/again")
    public CardPayments.View againOnReader(@PathVariable UUID id) { return atTill(() -> readers.show(id)); }

    @PostMapping("/card-payments/{id}/cancel")
    public CardPayments.View cancelOnReader(@PathVariable UUID id) { return atTill(() -> readers.cancel(id)); }

    @PostMapping("/card-payments/{id}/undo")
    public void undoOnReader(@PathVariable UUID id) { atTill(() -> { readers.undo(id); return null; }); }

    @GetMapping("/bills/{key}/card-payments")
    public List<CardPayments.View> cardPaymentsOf(@PathVariable UUID key) { return atTill(() -> readers.of(key)); }

    @GetMapping("/sale-lines/{line}/card")
    public java.util.Optional<CardPayments.Back> cardOf(@PathVariable UUID line) { return java.util.Optional.ofNullable(atTill(() -> readers.backFor(line))); }

    /** Like {@link #till}, for work that waits for an outside service and so makes its own transactions. */
    private static <T> T atTill(Supplier<T> work) {
        Actor.current().require(PosTypes.SELL);
        return work.get();
    }

    // ---- settings

    @GetMapping("/settings/readers")
    public CardPayments.Setup readers() {
        settingsOnly();
        return readers.setup();
    }

    @PutMapping("/settings/readers/{till}")
    public void chooseReader(@PathVariable UUID till, @RequestBody CardPayments.Choice choice) {
        settingsOnly();
        readers.choose(till, choice.reader());
    }

    private void settingsOnly() { Actor.current().require(PosTypes.SETTINGS); }

    record Setup(PosRules.Settings settings, String giftItem, List<CashierInfo> cashiers, int tills, int methods) {}

    @GetMapping("/settings")
    public Setup settings() {
        settingsOnly();
        return transaction.execute(t -> {
            var ready = rules.withPin();
            return new Setup(rules.settings(), db.fetchSingle("SELECT (SELECT i.name FROM pos.settings s JOIN catalogue.item i ON i.id = s.gift_item_id)").get(0, String.class), db.resultQuery("SELECT id, name, manager FROM pos.cashier WHERE archived_at IS NULL ORDER BY name").fetch(r -> new CashierInfo(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), ready.contains(r.get(0, UUID.class)))),
                    db.fetchSingle("SELECT count(*) FROM pos.till WHERE archived_at IS NULL").get(0, Integer.class), db.fetchSingle("SELECT count(*) FROM pos.method WHERE archived_at IS NULL").get(0, Integer.class));
        });
    }

    @PutMapping("/settings")
    public void change(@RequestBody PosRules.Settings settings) {
        settingsOnly();
        transaction.executeWithoutResult(t -> {
            rules.change(settings);
            history.add("company", Actor.current().requireCompany(), "changed till settings");
        });
    }

    @PutMapping("/cashiers/{id}/pin")
    public void setPin(@PathVariable UUID id, @RequestBody Pin pin) {
        settingsOnly();
        transaction.executeWithoutResult(t -> {
            Actor.withModuleRights(() -> {
                rules.setPin(id, pin.pin());
                return null;
            });
            history.add(CASHIER, id, "PIN changed");
        });
    }

    /** The usual ways to pay, reasons and a first till, so a shop can start at once. */
    @PostMapping("/settings/usual")
    public void usual() {
        settingsOnly();
        till(() -> {
            rules.addUsual();
            return null;
        });
    }
}
