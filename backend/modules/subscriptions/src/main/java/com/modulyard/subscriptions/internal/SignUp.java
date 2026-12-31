package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.SiteOffers;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** New customers choose a plan on a public page and start it themselves, once they have opened the link in their email. */
@RestController
@RequestMapping("/api/open/subscribe")
class SignUp {

    /** @param price for one period, for one person when it counts people; @param setup paid once, or null; @param trial free days */
    record Choice(UUID id, String name, String about, String period, boolean perPerson, String price, String usage, String setup, int trial) {}
    record Page(String company, boolean taxIncluded, List<Choice> plans) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Wish(UUID plan, Integer people, String name, String email, String website) {}
    record Waiting(String company, String name, int people, Choice plan, boolean taxIncluded, boolean started) {}
    record Started(String address) {}

    private static final int LOOKS = 300, SENDS = 10, DAYS = 2;
    private static final String PLANS = """
            SELECT p.id FROM subscriptions.plan p WHERE p.kind = 'PLAN' AND p.online AND p.archived_at IS NULL
               AND EXISTS (SELECT 1 FROM subscriptions.price v WHERE v.plan_id = p.id AND v.archived_at IS NULL AND v.starts_on <= ?::date)""";

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final Company.Current companies;
    private final Store store;
    private final Billing billing;
    private final Life life;
    private final Messages messages;
    private final Settings settings;
    private final Throttle throttle;
    private final Jobs jobs;
    private final String webUrl;

    SignUp(DSLContext db, TransactionTemplate transaction, Records records, Company.Current companies, Store store, Billing billing, Life life, Messages messages, Settings settings, Throttle throttle, Jobs jobs, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.companies = companies;
        this.store = store;
        this.billing = billing;
        this.life = life;
        this.messages = messages;
        this.settings = settings;
        this.throttle = throttle;
        this.jobs = jobs;
        this.webUrl = webUrl;
    }

    private <T> ResponseEntity<T> inside(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("subscribe", request.getRemoteAddr(), LOOKS);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'subscriptions' = ANY(modules_off) LIMIT 1") == null || !settings.get().signUp()) throw Problem.notFound();
                return work.get();
            }));
        }
    }

    private String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }

    List<Choice> plans() {
        var today = companies.get().today();
        return db.fetch(PLANS + " ORDER BY p.name, p.id LIMIT 50", today).getValues(0, UUID.class).stream().map(id -> choice(id, store.newest(id, today))).toList();
    }

    private Choice choice(UUID id, UUID version) {
        var plan = store.plan(id);
        var price = store.price(version);
        return new Choice(id, plan.name(), plan.about(), plan.period(), price.person(), money(billing.period(new Store.Part(plan, price, 1, null, null))), price.usage() ? price.unit() : null, price.setup().signum() == 0 ? null : money(price.setup()), plan.trialDays());
    }

    @GetMapping("/{company}")
    ResponseEntity<Page> page(@PathVariable UUID company, HttpServletRequest request) { return inside(company, request, () -> new Page(companies.get().name(), settings.get().taxIncluded(), plans())); }

    /** Always gives the same answer, so nobody can find out who is a customer. */
    @PostMapping("/{company}")
    ResponseEntity<Void> ask(@PathVariable UUID company, @RequestBody Wish wish, HttpServletRequest request) {
        return inside(company, request, () -> {
            if (wish.website() != null && !wish.website().isBlank()) return null;
            var problems = new LinkedHashMap<String, String>();
            var name = wish.name() == null ? "" : wish.name().strip().replaceAll("\\s+", " ");
            var email = wish.email() == null ? "" : wish.email().strip();
            int people = wish.people() == null ? 1 : wish.people();
            if (name.length() < 2 || name.length() > 200) problems.put("name", "Enter your name.");
            if (email.length() > 254 || !email.matches("[^\\s@<>,;\"]+@[^\\s@<>,;\"]+\\.[^\\s@<>,;\"]+")) problems.put("email", "Enter a complete email address.");
            if (people < 1 || people > 10_000) problems.put("people", "Enter between 1 and 10,000.");
            if (wish.plan() == null || db.fetchOne(PLANS + " AND p.id = ?::uuid", companies.get().today(), wish.plan()) == null) problems.put("plan", "Choose a plan.");
            if (!problems.isEmpty()) throw Problem.invalidFields(problems);
            throttle.use("subscribe ask " + company, request.getRemoteAddr(), SENDS);
            // Nobody's mailbox can be filled from here.
            if (db.fetchSingle("SELECT count(*)::int FROM subscriptions.sign_up WHERE lower(email) = lower(?) AND asked_at > now() - interval '1 hour'", email).get(0, Integer.class) >= 3) return null;
            var price = store.newest(wish.plan(), companies.get().today());
            var token = Tokens.make();
            db.execute("INSERT INTO subscriptions.sign_up (company_id, plan_id, price_id, people, name, email, token_hash, ends_at) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?, now() + make_interval(days => ?))", company, wish.plan(), price, store.price(price).person() ? people : 1, name, email, Tokens.hash(token), DAYS);
            jobs.add(Email.KIND, new Email(email, "Confirm your subscription: " + store.plan(wish.plan()).name().replaceAll("\\s+", " "), "Hello " + name + ",\n\nSomebody, we hope you, chose “" + store.plan(wish.plan()).name() + "” for this address. Nothing starts and nothing is charged until you confirm it here, within " + DAYS + " days:\n"
                    + webUrl + "/open/subscribe/confirm/" + token + "\n\nIf it was not you, do nothing.\n\n" + companies.get().name()));
            return null;
        });
    }

    private org.jooq.Record waiting(String token) {
        var row = db.fetchOne("SELECT id, plan_id, price_id, people, name, email, subscription_id FROM subscriptions.sign_up WHERE token_hash = ? AND ends_at > now() FOR UPDATE", Tokens.hash(token));
        if (row == null) throw Problem.notFound();
        return row;
    }

    /** Only looks. Programs that open links in emails start nothing this way. */
    @GetMapping("/confirm/{token}")
    ResponseEntity<Waiting> look(@PathVariable String token, HttpServletRequest request) {
        return inside(Tokens.company(token), request, () -> {
            var r = waiting(token);
            return new Waiting(companies.get().name(), r.get(4, String.class), r.get(3, Integer.class), choice(r.get(1, UUID.class), r.get(2, UUID.class)), settings.get().taxIncluded(), r.get(6) != null);
        });
    }

    @PostMapping("/confirm/{token}")
    ResponseEntity<Started> confirm(@PathVariable String token, HttpServletRequest request) {
        return inside(Tokens.company(token), request, () -> {
            var r = waiting(token);
            var id = r.get(6, UUID.class);
            if (id == null) {
                if (db.fetchOne(PLANS + " AND p.id = ?::uuid", companies.get().today(), r.get(1)) == null) throw Problem.conflict("This plan is no longer offered. Please choose another one.");
                id = records.make(SUBSCRIPTION, Map.of("contactId", contact(r.get(4, String.class), r.get(5, String.class)), "planId", r.get(1, UUID.class), "priceId", r.get(2, UUID.class), "people", r.get(3, Integer.class), "startsOn", companies.get().today()));
                life.start(life.lock(id, null));
                db.execute("UPDATE subscriptions.sign_up SET subscription_id = ?::uuid WHERE id = ?::uuid", id, r.get(0));
            }
            return new Started(messages.link(id).substring(webUrl.length()));
        });
    }

    /** What somebody types here never changes a contact we already have. */
    private UUID contact(String name, String email) {
        var known = db.fetchOne("SELECT id, blocked FROM contacts.contact WHERE lower(email) = lower(?) AND archived_at IS NULL ORDER BY created_at, id LIMIT 1", email);
        if (known == null) return records.make(Contacts.CONTACT, Map.of("name", name, "kind", "PERSON", "customer", true, "email", email));
        if (known.get(1, Boolean.class)) throw Problem.conflict("Please contact us to start this plan.");
        return known.get(0, UUID.class);
    }

    @Component
    static class Plans implements SiteOffers {

        private final SignUp signUp;
        private final Settings settings;
        private final String webUrl;

        Plans(SignUp signUp, Settings settings, @Value("${modulyard.web-url}") String webUrl) {
            this.signUp = signUp;
            this.settings = settings;
            this.webUrl = webUrl;
        }

        @Override public String kind() { return "PLANS"; }
        @Override public String module() { return "subscriptions"; }

        @Override
        public List<Offer> offers() {
            if (!settings.get().signUp()) return List.of();
            return signUp.plans().stream().map(p -> new Offer(p.name(), p.about(), p.price() + (p.perPerson() ? " a person," : "") + " each " + p.period(), webUrl + "/open/subscribe/" + Actor.current().requireCompany() + "?plan=" + p.id())).toList();
        }
    }
}
