package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.internal.Life.AddOn;
import com.modulyard.subscriptions.internal.Life.Change;
import com.modulyard.subscriptions.internal.Store.Sub;
import com.modulyard.subscriptions.internal.Views.BillView;
import com.modulyard.subscriptions.internal.Views.PartView;
import com.modulyard.subscriptions.internal.Views.UsageView;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The customer's own page, opened with the private link from an email. */
@RestController
@RequestMapping("/api/open/subscriptions/{token}")
class OpenSubscriptions {

    /** @param price for one full period, as it is now for the same number of people */
    record Choice(UUID id, String name, String about, String period, boolean perPerson, BigDecimal price, String usage) {}
    /** @param canKeep they can take back what they planned themselves; @param noStart why it cannot be started again here, or null */
    record Mine(String company, String currency, String numberFormat, String dateFormat, String number, String state, String period, List<PartView> parts, LocalDate from, LocalDate to, LocalDate nextOn, String atEnd, LocalDate resumeOn, LocalDate endedOn,
            boolean taxIncluded, BillView next, List<BillView> bills, List<UsageView> usage, BigDecimal owed, boolean automatic, boolean canChange, boolean canPause, boolean canKeep, String noStart, List<Choice> plans, Stay stay, Terms.View contract, boolean canPay, boolean canSave) {}
    record Pay(boolean save) {}
    record Address(String url) {}
    /** What they get when they stay after all. Shown next to the button that cancels, never in its way. */
    record Stay(String text, BigDecimal percent, BigDecimal amount, int periods) {}
    record Ask(UUID planId, Integer people, BigDecimal expected) {}
    record Stop(LocalDate resumeOn, String reason, String why) {}
    record Preview(BillView bill) {}

    private static final String CANCELLED = "Cancelled by the customer", PAUSED = "Paused by the customer";
    private static final int LOOKS = 300, CHANGES = 30;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final Company.Current companies;
    private final Store store;
    private final Billing billing;
    private final Life life;
    private final Terms terms;
    private final Views views;
    private final Payments payments;
    private final Messages messages;
    private final Settings settings;
    private final Throttle throttle;
    private final com.modulyard.platform.OpenLinks links;

    OpenSubscriptions(DSLContext db, TransactionTemplate transaction, Records records, Company.Current companies, Store store, Billing billing, Life life, Views views, Payments payments, Messages messages, Settings settings, Throttle throttle, Terms terms, com.modulyard.platform.OpenLinks links) {
        this.links = links;
        this.terms = terms;
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.companies = companies;
        this.store = store;
        this.billing = billing;
        this.life = life;
        this.views = views;
        this.payments = payments;
        this.messages = messages;
        this.settings = settings;
        this.throttle = throttle;
    }

    private <T> ResponseEntity<T> inside(String token, HttpServletRequest request, int most, Supplier<T> work) {
        throttle.use("subscriptions " + most, request.getRemoteAddr(), most);
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'subscriptions' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            }));
        }
    }

    private ResponseEntity<Void> act(String token, HttpServletRequest request, java.util.function.Consumer<Sub> work) {
        return inside(token, request, CHANGES, () -> {
            work.accept(life.lock(messages.opened(token), null));
            return null;
        });
    }

    private static void allowed(boolean yes) {
        if (!yes) throw Problem.conflict("Please contact us for this change.");
    }

    private Choice choice(Sub s, UUID id) {
        var plan = store.plan(id);
        var price = store.price(id.equals(s.main().plan().id()) ? s.main().price().id() : store.newest(id, s.today()), s.id(), s.today());
        return new Choice(id, plan.name(), plan.about(), plan.period(), price.person(), billing.period(new Store.Part(plan, price, s.main().quantity(), null, null)), price.usage() ? price.unit() : null);
    }

    /** Plans marked for customers that have a price, and work with the add-ons they have. */
    private List<UUID> plans(Sub s) {
        return db.fetch("SELECT p.id FROM subscriptions.plan p WHERE p.kind = 'PLAN' AND p.online AND p.archived_at IS NULL AND EXISTS (SELECT 1 FROM subscriptions.price v WHERE v.plan_id = p.id AND v.archived_at IS NULL AND v.starts_on <= ?::date) ORDER BY p.name, p.id LIMIT 50", s.today()).getValues(0, UUID.class).stream()
                .filter(id -> s.parts().size() == 1 || store.plan(id).sameLength(s.main().plan())).toList();
    }

    @GetMapping
    ResponseEntity<Mine> mine(@PathVariable String token, HttpServletRequest request) {
        return inside(token, request, LOOKS, () -> {
            var r = records.get(SUBSCRIPTION, messages.opened(token));
            var s = store.sub(r);
            var set = settings.get();
            var company = companies.get();
            var owed = payments.owed(s.id()).stream().map(Payments.Owed::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
            boolean goingOn = s.is("TRIAL", "ACTIVE") && s.atEnd().equals("RENEW");
            BillView next = null;
            try {
                next = Views.view(billing.upcoming(s), s.nextOn());
            } catch (Problem e) { /* The page works without it, and our own page says what is wrong. */ }
            return new Mine(company.name(), company.currencyCode(), company.numberFormat(), company.dateFormat(), s.number(), s.state(), s.main().plan().period(), Views.parts(s), s.start(), s.end(), s.nextOn(), s.atEnd(), s.resumeOn(), r.date("endedOn"), s.taxIncluded(), next, views.bills(s.id()), views.usage(s), owed,
                    settings.automatic(s.payRef()), set.customerChange() && goingOn, set.customerPause() && s.is("ACTIVE") && goingOn && !terms.binds(s), canKeep(s, r.text("endReason")), noStart(s, r.text("endReason"), owed), set.customerChange() && goingOn ? plans(s).stream().map(id -> choice(s, id)).toList() : List.of(), stay(s), terms.view(s), payments.canPay(s), set.paymentAccountId() != null && s.payRef() == null);
        });
    }

    private String noStart(Sub s, String reason, BigDecimal owed) {
        return !s.is("PAUSED") ? "It is not paused." : Life.NOT_PAID.equals(reason) && owed.signum() > 0 ? "Pay your open invoices first. After that you can start again here." : Life.NOT_PAID.equals(reason) || own(reason) ? null : "Please contact us to start again.";
    }

    /** What we stopped ourselves is not for the customer to undo. */
    private static boolean own(String reason) { return reason != null && (reason.startsWith(CANCELLED) || reason.equals(PAUSED)); }

    private static boolean canKeep(Sub s, String reason) { return s.is("TRIAL", "ACTIVE") && !s.atEnd().equals("RENEW") && own(reason); }

    private String reason(Sub s) { return db.fetchSingle("SELECT end_reason FROM subscriptions.subscription WHERE id = ?::uuid", s.id()).get(0, String.class); }

    private Change change(Sub s, Ask ask) {
        allowed(settings.get().customerChange());
        if (ask.planId() != null && !ask.planId().equals(s.main().plan().id()) && !plans(s).contains(ask.planId())) throw Problem.notFound();
        if (ask.people() != null && (ask.people() < 1 || ask.people() > 10_000)) throw Problem.invalidField("people", "Enter between 1 and 10,000.");
        return new Change(ask.planId(), ask.people(), (List<AddOn>) null);
    }

    @PostMapping("/pay")
    ResponseEntity<Address> pay(@PathVariable String token, @RequestBody Pay ask, HttpServletRequest request) {
        var page = inside(token, request, CHANGES, () -> payments.page(life.lock(messages.opened(token), null), messages.address(token), ask.save())).getBody();
        // The service is asked after the transaction, as its answer can take a while.
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Address(payments.open(page)));
        }
    }

    /** The document of one bill, to read, save or pay. */
    @PostMapping("/bills/{bill}/open")
    ResponseEntity<Address> bill(@PathVariable String token, @PathVariable UUID bill, HttpServletRequest request) {
        return inside(token, request, LOOKS, () -> {
            var invoice = db.fetchOne("SELECT invoice_id FROM subscriptions.bill WHERE id = ?::uuid AND subscription_id = ?::uuid AND invoice_id IS NOT NULL", bill, messages.opened(token));
            if (invoice == null) throw Problem.notFound();
            return new Address(links.another(com.modulyard.accounting.Accounting.INVOICE, invoice.get(0, UUID.class), java.time.Duration.ofDays(30)));
        });
    }

    @PostMapping("/preview")
    ResponseEntity<Preview> preview(@PathVariable String token, @RequestBody Ask ask, HttpServletRequest request) {
        return inside(token, request, LOOKS, () -> {
            var s = life.roll(life.lock(messages.opened(token), null));
            return new Preview(Views.view(life.preview(s, life.parts(s, change(s, ask))), s.today()));
        });
    }

    @PostMapping("/change")
    ResponseEntity<Void> change(@PathVariable String token, @RequestBody Ask ask, HttpServletRequest request) {
        return act(token, request, s -> {
            // They always confirm an amount they have seen.
            if (s.is("ACTIVE") && ask.expected() == null) throw Problem.invalidField("expected", "Look at the amount first.");
            life.change(s, change(s, ask), ask.expected());
        });
    }

    private Stay stay(Sub s) {
        var set = settings.get();
        var c = store.coupon(set.stayCouponId());
        if (c == null || c.periods() == null || !s.is("ACTIVE") || s.coupon() != null && (s.couponLeft() == null || s.couponLeft() > 0) || c.plan() != null && !c.plan().equals(s.main().plan().id())) return null;
        var free = db.fetchOne("SELECT 1 FROM subscriptions.coupon c, subscriptions.subscription t WHERE c.id = ?::uuid AND t.id = ?::uuid AND t.stayed_on IS NULL AND c.archived_at IS NULL AND (c.last_day IS NULL OR c.last_day >= ?::date) AND (c.most_uses IS NULL OR c.used < c.most_uses) LIMIT 1", c.id(), s.id(), s.today());
        return free == null ? null : new Stay(set.stayText(), c.percent(), c.amount(), c.periods());
    }

    @PostMapping("/stay")
    ResponseEntity<Void> stay(@PathVariable String token, HttpServletRequest request) {
        return act(token, request, s -> {
            if (stay(s) == null) throw Problem.conflict("This offer is not open any more.");
            if (!s.atEnd().equals("RENEW")) {
                allowed(canKeep(s, reason(s)));
                life.keep(s);
            }
            var c = store.coupon(settings.get().stayCouponId());
            if (!s.test() && db.execute("UPDATE subscriptions.coupon SET used = used + 1 WHERE id = ?::uuid AND (most_uses IS NULL OR used < most_uses)", c.id()) == 0) throw Problem.conflict("This offer is not open any more.");
            records.set(SUBSCRIPTION, s.id(), java.util.Map.of("couponId", c.id()), "stayed with the offer " + c.code());
            db.execute("UPDATE subscriptions.subscription SET coupon_left = ?, stayed_on = ?::date WHERE id = ?::uuid", c.periods(), s.today(), s.id());
        });
    }

    /** Always allowed, in one step, without a reason. What is paid for stays until its last day, and a contract until its own. */
    @PostMapping("/cancel")
    ResponseEntity<Void> cancel(@PathVariable String token, @RequestBody Stop ask, HttpServletRequest request) {
        return act(token, request, s -> {
            var reason = ask.reason() == null || ask.reason().isBlank() ? CANCELLED : CANCELLED + ": " + ask.reason().strip().substring(0, Math.min(400, ask.reason().strip().length()));
            if (!terms.cancel(s, reason)) life.stop(s, true, false, null, reason);
            life.left(s.id(), ask.why());
        });
    }

    @PostMapping("/pause")
    ResponseEntity<Void> pause(@PathVariable String token, @RequestBody Stop ask, HttpServletRequest request) {
        return act(token, request, s -> {
            allowed(settings.get().customerPause() && !terms.binds(s));
            life.stop(s, false, false, ask.resumeOn(), PAUSED);
        });
    }

    @PostMapping("/keep")
    ResponseEntity<Void> keep(@PathVariable String token, HttpServletRequest request) {
        return act(token, request, s -> {
            allowed(canKeep(s, reason(s)));
            life.keep(s);
        });
    }

    @PostMapping("/resume")
    ResponseEntity<Void> resume(@PathVariable String token, HttpServletRequest request) {
        return act(token, request, s -> {
            var no = noStart(s, reason(s), payments.owed(s.id()).stream().map(Payments.Owed::balance).reduce(BigDecimal.ZERO, BigDecimal::add));
            if (no != null) throw Problem.conflict(no);
            life.resume(s);
        });
    }
}
