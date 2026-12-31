package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.internal.Store.Part;
import com.modulyard.subscriptions.internal.Store.Sub;
import com.modulyard.subscriptions.internal.Views.BillView;
import com.modulyard.subscriptions.internal.Views.UsageView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/m/subscriptions")
class SubscriptionsController {

    record Attempt(String invoice, UUID invoiceId, int step, String kind, String state, BigDecimal amount, LocalDate on, String error) {}
    /** @param problem why the next bill cannot be worked out, or null; @param today another day for a test */
    record Overview(LocalDate today, BillView next, String problem, List<BillView> bills, List<UsageView> usage, List<Attempt> attempts, BigDecimal owed, boolean automatic, boolean canRun, Terms.View contract, boolean canRetryBilling) {}
    record ChangeAsk(int version, Life.Change change, BigDecimal expected) {}
    /** @param bill null when nothing is billed now */
    record Preview(BillView bill, BigDecimal monthlyBefore, BigDecimal monthlyAfter) {}
    record Stop(int version, boolean now, LocalDate resumeOn, String reason, String why) {}
    record Clock(int version, LocalDate to) {}
    record Link(String url) {}
    record EventView(String id, String unit, BigDecimal quantity, OffsetDateTime at, boolean billed) {}
    record Events(List<Usage.Event> events) {}

    record PriceView(UUID id, int number, String kind, BigDecimal basePrice, BigDecimal unitPrice, String unit, BigDecimal included, String stepping, List<Pricing.Step> steps, BigDecimal setupFee, LocalDate startsOn, boolean archived, boolean current, long customers, BigDecimal monthly) {}
    /** @param before for one full period without usage, tax and coupons */
    record Mover(UUID id, String number, String customer, int version, int quantity, LocalDate from, BigDecimal before, BigDecimal after) {}
    record Movers(List<Mover> rows, long total) {}
    record Move(List<UUID> ids) {}
    record Count(int count) {}
    record Account(UUID id, String name) {}
    record SettingsView(Settings.Values values, List<Account> accounts, boolean paymentService, List<Account> coupons) {}

    private static final int PAGE = 50, MOST = 500;

    private final DSLContext db;
    private final Records records;
    private final Store store;
    private final Billing billing;
    private final Life life;
    private final Terms terms;
    private final Usage usage;
    private final Views views;
    private final Payments payments;
    private final Morning morning;
    private final Messages messages;
    private final Settings settings;
    private final Connections connections;
    private final Company.Current companies;
    private final com.modulyard.platform.History history;

    SubscriptionsController(DSLContext db, Records records, Store store, Billing billing, Life life, Usage usage, Views views, Payments payments, Morning morning, Messages messages, Settings settings, Connections connections, Company.Current companies, Terms terms, com.modulyard.platform.History history) {
        this.history = history;
        this.terms = terms;
        this.db = db;
        this.records = records;
        this.store = store;
        this.billing = billing;
        this.life = life;
        this.usage = usage;
        this.views = views;
        this.payments = payments;
        this.morning = morning;
        this.messages = messages;
        this.settings = settings;
        this.connections = connections;
        this.companies = companies;
    }

    // ---- one subscription

    /** Only one that this person may see. @param version null when it does not matter */
    private Sub locked(UUID id, Integer version) {
        Actor.current().require(SubscriptionsTypes.RUN);
        var r = records.lock(SUBSCRIPTION, id);
        if (r.archived()) throw Problem.conflict("Restore this subscription first.");
        if (version != null && r.version() != version) throw Problem.conflict("Someone else changed this subscription. Reload to see what is new.");
        return life.lock(id, null);
    }

    @GetMapping("/{id}/overview")
    @Transactional(readOnly = true)
    public Overview overview(@PathVariable UUID id) {
        var record = records.get(SUBSCRIPTION, id);
        var s = store.sub(record);
        BillView next = null;
        String problem = null;
        try {
            next = Views.view(billing.upcoming(s), s.nextOn());
        } catch (Problem e) {
            problem = e.getMessage();
        }
        var attempts = db.resultQuery("SELECT i.number, i.id, a.step, a.kind, a.state, a.amount, a.made_on, a.error FROM subscriptions.attempt a JOIN accounting.invoice i ON i.id = a.invoice_id WHERE a.subscription_id = ?::uuid ORDER BY a.id DESC LIMIT 20", id)
                .fetch(r -> new Attempt(r.get(0, String.class), r.get(1, UUID.class), r.get(2, Integer.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, LocalDate.class), r.get(7, String.class)));
        boolean canRun = Actor.current().can(SubscriptionsTypes.RUN);
        boolean canRetry = !record.archived() && Actor.current().can(SubscriptionsTypes.RETRY_BILLING) && morning.canRetry(s);
        return new Overview(s.today(), next, problem, views.bills(id), views.usage(s), attempts, payments.owed(id).stream().map(Payments.Owed::balance).reduce(BigDecimal.ZERO, BigDecimal::add), settings.automatic(s.payRef()), canRun, terms.view(s), canRetry);
    }

    @PostMapping("/{id}/billing/retry")
    @Transactional
    public void retryBilling(@PathVariable UUID id) {
        Actor.current().require(SubscriptionsTypes.RETRY_BILLING);
        if (records.lock(SUBSCRIPTION, id).archived()) throw Problem.conflict("Restore this subscription first.");
        morning.retry(life.lock(id, null));
    }

    /** A period that is due is billed first, so the preview starts from the same place as the change itself. */
    @PostMapping("/{id}/change/preview")
    @Transactional
    public Preview previewChange(@PathVariable UUID id, @RequestBody ChangeAsk ask) {
        var s = life.roll(locked(id, null));
        var parts = life.parts(s, ask.change());
        return new Preview(Views.view(life.preview(s, parts), s.today()), billing.monthly(s, s.parts()), billing.monthly(s, parts));
    }

    @PostMapping("/{id}/change")
    @Transactional
    public void change(@PathVariable UUID id, @RequestBody ChangeAsk ask) { life.change(locked(id, ask.version()), ask.change(), ask.expected()); }

    @PostMapping("/{id}/stop/preview")
    @Transactional
    public Preview previewStop(@PathVariable UUID id) {
        var s = life.roll(locked(id, null));
        return new Preview(s.is("ACTIVE") ? Views.view(billing.stop(s), s.today()) : null, billing.monthly(s, s.parts()), BigDecimal.ZERO);
    }

    private static String reason(String text) {
        if (text != null && text.length() > 500) throw Problem.invalidField("reason", "Use at most 500 characters.");
        return text == null || text.isBlank() ? null : text.strip();
    }

    @PostMapping("/{id}/pause")
    @Transactional
    public void pause(@PathVariable UUID id, @RequestBody Stop ask) { life.stop(locked(id, ask.version()), false, ask.now(), ask.resumeOn(), reason(ask.reason())); }

    @PostMapping("/{id}/cancel")
    @Transactional
    public void cancel(@PathVariable UUID id, @RequestBody Stop ask) {
        life.stop(locked(id, ask.version()), true, ask.now(), null, reason(ask.reason()));
        life.left(id, ask.why());
    }

    record CouponAsk(int version, UUID couponId) {}

    @PostMapping("/{id}/coupon")
    @Transactional
    public void coupon(@PathVariable UUID id, @RequestBody CouponAsk ask) {
        if (ask.couponId() != null) records.get(COUPON, ask.couponId());
        life.coupon(locked(id, ask.version()), ask.couponId());
    }

    /** Makes the invoice of a bill again after the first one was credited in full. */
    @PostMapping("/{id}/bills/{bill}/again")
    @Transactional
    public void billAgain(@PathVariable UUID id, @PathVariable UUID bill) {
        var s = locked(id, null);
        history.add(SUBSCRIPTION, id, "made the invoice again: " + db.fetchSingle("SELECT number FROM accounting.invoice WHERE id = ?::uuid", billing.again(s, bill)).get(0));
    }

    @PostMapping("/{id}/clock")
    @Transactional
    public void clock(@PathVariable UUID id, @RequestBody Clock ask) { life.clock(locked(id, ask.version()), ask.to()); }

    @PostMapping("/{id}/link")
    @Transactional
    public Link link(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean send) {
        var s = locked(id, null);
        if (s.is("DRAFT")) throw Problem.conflict("Start it first.");
        if (!send) return new Link(messages.link(id));
        messages.sendLink(s);
        return new Link(null);
    }

    /** For when an email came into wrong hands. */
    @DeleteMapping("/{id}/links")
    @Transactional
    public void stopLinks(@PathVariable UUID id) {
        locked(id, null);
        messages.stopLinks(id);
    }

    // ---- usage

    @PostMapping("/usage")
    @Transactional
    public Usage.Answer report(@RequestBody Events ask) {
        Actor.current().require(SubscriptionsTypes.USAGE);
        return usage.report(ask.events());
    }

    @GetMapping("/{id}/usage")
    @Transactional(readOnly = true)
    public List<EventView> events(@PathVariable UUID id) {
        records.get(SUBSCRIPTION, id);
        return db.resultQuery("SELECT event_id, unit, quantity, at, bill_id IS NOT NULL FROM subscriptions.usage_event WHERE subscription_id = ?::uuid ORDER BY id DESC LIMIT 100", id)
                .fetch(r -> new EventView(r.get(0, String.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, OffsetDateTime.class), r.get(4, Boolean.class)));
    }

    // ---- price versions

    @GetMapping("/plans/{id}/prices")
    @Transactional(readOnly = true)
    public List<PriceView> prices(@PathVariable UUID id) {
        Actor.current().require(PRICE + ".view");
        records.get(PLAN, id);
        var current = store.newest(id, companies.get().today());
        return db.resultQuery("""
                SELECT p.id, p.starts_on, p.archived_at IS NOT NULL, count(s.id), coalesce(sum(s.monthly), 0) FROM subscriptions.price p
                  LEFT JOIN LATERAL (SELECT id, monthly FROM subscriptions.subscription WHERE price_id = p.id AND NOT test AND state NOT IN ('DRAFT', 'ENDED')
                      UNION ALL SELECT s.id, NULL FROM subscriptions.subscription_add_on a JOIN subscriptions.subscription s ON s.id = a.parent_id WHERE a.price_id = p.id AND NOT s.test AND s.state NOT IN ('DRAFT', 'ENDED')) s ON true
                 WHERE p.plan_id = ?::uuid GROUP BY p.id ORDER BY p.number DESC""", id).fetch(r -> {
            var p = store.price(r.get(0, UUID.class));
            return new PriceView(p.id(), p.number(), p.kind(), p.base(), p.each(), p.unit(), p.included(), p.stepping(), p.steps(), p.setup(), r.get(1, LocalDate.class), r.get(2, Boolean.class), p.id().equals(current), r.get(3, Long.class), r.get(4, BigDecimal.class));
        });
    }

    /** Running customers of the same plan who have, or will get, another version. */
    private static final String MOVABLE = """
             FROM subscriptions.subscription s JOIN contacts.contact c ON c.id = s.contact_id WHERE s.state NOT IN ('DRAFT', 'ENDED') AND s.archived_at IS NULL AND (
                 (s.plan_id = ?::uuid AND coalesce(s.next_price_id, s.price_id) <> ?::uuid) OR s.id IN (SELECT a.parent_id FROM subscriptions.subscription_add_on a WHERE a.plan_id = ?::uuid AND coalesce(a.next_price_id, a.price_id) <> ?::uuid))""";

    /** Who could get this version, and what it would change for each of them. */
    @GetMapping("/prices/{id}/customers")
    @Transactional(readOnly = true)
    public Movers customers(@PathVariable UUID id, @RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "0") int page) {
        Actor.current().require(SubscriptionsTypes.MOVE);
        var to = store.price(id);
        var like = "%" + search.strip().replaceAll("([%_\\\\])", "\\\\$1") + "%";
        var from = MOVABLE + " AND (c.name ILIKE ? OR s.number ILIKE ?)";
        long total = db.fetchSingle("SELECT count(*) " + from, to.plan(), id, to.plan(), id, like, like).get(0, Long.class);
        var rows = db.resultQuery("SELECT s.id, c.name " + from + " ORDER BY c.name, s.number LIMIT ? OFFSET ?", to.plan(), id, to.plan(), id, like, like, PAGE, Math.max(page, 0) * PAGE).fetch(r -> {
            var s = store.sub(Actor.withModuleRights(() -> records.get(SUBSCRIPTION, r.get(0, UUID.class))));
            var part = s.parts().stream().filter(p -> p.plan().id().equals(to.plan())).findFirst().orElseThrow();
            return new Mover(s.id(), s.number(), r.get(1, String.class), part.price().number(), part.quantity(), s.is("TRIAL", "ACTIVE") ? s.nextOn() : s.today(), billing.period(part), billing.period(new Part(part.plan(), store.price(id, s.id(), s.today()), part.quantity(), null, null)));
        });
        return new Movers(rows, total);
    }

    /** Only the chosen ones, from their next period on. */
    @PostMapping("/prices/{id}/move")
    @Transactional
    public Count move(@PathVariable UUID id, @RequestBody Move ask) {
        Actor.current().require(SubscriptionsTypes.MOVE);
        if (ask.ids() == null || ask.ids().isEmpty()) throw Problem.invalidField("ids", "Choose at least one customer.");
        if (ask.ids().size() > MOST) throw Problem.invalidField("ids", "Move at most " + MOST + " at once.");
        var to = store.price(id);
        if (db.fetchOne("SELECT 1 FROM subscriptions.price WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", id) == null) throw Problem.conflict("This price is archived.");
        // Always in the same order, so two people doing this never wait for each other.
        for (var one : ask.ids().stream().distinct().sorted().toList()) {
            var s = life.lock(one, null);
            var part = s.parts().stream().filter(p -> p.plan().id().equals(to.plan())).findFirst().orElse(null);
            if (part == null || s.is("DRAFT", "ENDED")) throw Problem.conflict("Subscription " + s.number() + " does not have this plan any more. Reload and choose again.");
            if (part.price().usage() != to.usage() || to.usage() && !part.price().unit().equalsIgnoreCase(to.unit())) throw Problem.conflict("Version " + to.number() + " counts something else than version " + part.price().number() + " of " + s.number() + ". Change this subscription by hand.");
            life.move(s, to.plan(), id);
        }
        return new Count(ask.ids().size());
    }

    // ---- settings

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public SettingsView settings() {
        Actor.current().require(SubscriptionsTypes.SETTINGS);
        return new SettingsView(settings.get(), db.resultQuery("SELECT id, name FROM accounting.account WHERE kind = 'BANK' AND archived_at IS NULL ORDER BY code").fetch(a -> new Account(a.get(0, UUID.class), a.get(1, String.class))), connections.ready(Connector.Kind.PAYMENT),
                db.resultQuery("SELECT id, code FROM subscriptions.coupon WHERE archived_at IS NULL AND periods IS NOT NULL ORDER BY code").fetch(a -> new Account(a.get(0, UUID.class), a.get(1, String.class))));
    }

    @PutMapping("/settings")
    @Transactional
    public void change(@RequestBody Settings.Values v) {
        Actor.current().require(SubscriptionsTypes.SETTINGS);
        var problems = new LinkedHashMap<String, String>();
        if (v.noticeDays() < 0 || v.noticeDays() > 60) problems.put("noticeDays", "Enter between 0 and 60.");
        if (v.endDays() < 1 || v.endDays() > 365) problems.put("endDays", "Enter between 1 and 365.");
        if (v.retryDays() == null || v.retryDays().size() > 10 || v.retryDays().stream().anyMatch(d -> d == null || d < 1 || d > 365) || new HashSet<>(v.retryDays()).size() != v.retryDays().size()) problems.put("retryDays", "Enter up to 10 different days between 1 and 365, such as 3, 7, 12.");
        else if (v.retryDays().stream().anyMatch(d -> d >= v.endDays())) problems.put("retryDays", "These have to be before the last day.");
        if (v.whenUnpaid() == null || !List.of("PAUSE", "END", "NOTHING").contains(v.whenUnpaid())) problems.put("whenUnpaid", "Choose one from the list.");
        if (v.emailNote() != null && v.emailNote().length() > 5000) problems.put("emailNote", "Use at most 5,000 characters.");
        if (v.paymentAccountId() != null && !"BANK".equals(Actor.withModuleRights(() -> records.get(Accounting.ACCOUNT, v.paymentAccountId())).text("kind"))) problems.put("paymentAccountId", "Choose a cash or bank account.");
        if (v.stayText() != null && v.stayText().length() > 500) problems.put("stayText", "Use at most 500 characters.");
        if (v.stayCouponId() != null) {
            records.get(com.modulyard.subscriptions.Subscriptions.COUPON, v.stayCouponId());
            // One without an end would lower the price for ever, and with it what we call recurring income.
            if (db.fetchOne("SELECT 1 FROM subscriptions.coupon WHERE id = ?::uuid AND periods IS NOT NULL LIMIT 1", v.stayCouponId()) == null) problems.put("stayCouponId", "Choose a coupon that ends after some periods.");
        }
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        settings.save(v);
    }
}
