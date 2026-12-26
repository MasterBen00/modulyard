package com.modulyard.purchasing.internal;

import static com.modulyard.purchasing.Purchasing.APPLICATION;
import static com.modulyard.purchasing.Purchasing.SUPPLIER_PAPER;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Companies ask on a public page to become a supplier. Nothing is a supplier before somebody here accepts it. */
@Configuration
class SupplierSignUp {

    static final String DECIDE = APPLICATION + ".decide";
    /** So many may wait at one time. A program that fills the page in again and again stops there. */
    private static final int MOST_WAITING = 500;
    static final Map<String, String> PAPERS = new LinkedHashMap<>();
    static {
        PAPERS.put("REGISTRATION", "Company registration");
        PAPERS.put("TAX", "Tax paper");
        PAPERS.put("LICENCE", "Licence");
        PAPERS.put("INSURANCE", "Insurance");
        PAPERS.put("QUALITY", "Quality certificate");
        PAPERS.put("BANK", "Proof of the bank account");
        PAPERS.put("CONDUCT", "Signed code of conduct");
    }

    /** @param path where the page is, for the settings screen */
    record Page(boolean active, String intro, UUID tellId, String tellName, List<String> papers, String path) {}
    record Open(String company, String intro, List<String> papers) {}
    /** @param extra stays empty: only programs fill it in */
    record Wish(String name, String person, String email, String phone, String taxNumber, String website, String address, String city, String offers, String extra) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Jobs jobs;
    private final Notifications notifications;

    SupplierSignUp(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Jobs jobs, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.jobs = jobs;
        this.notifications = notifications;
    }

    @Bean
    RecordType purchaseApplication() {
        return new RecordType(APPLICATION, "Supplier application", "Supplier applications", "purchasing.application", "name", Field.text("name", "Company").asRequired().searchable(), Field.text("person", "Who asks").asRequired(),
                Field.of("email", "Email", Kind.EMAIL).asRequired().searchable(), Field.of("phone", "Phone", Kind.PHONE).hiddenInList(), Field.text("taxNumber", "Tax number").hiddenInList(), Field.text("website", "Website").hiddenInList(),
                Field.text("address", "Address").hiddenInList(), Field.text("city", "Town or city"), Field.of("offers", "What they offer", Kind.LONG_TEXT).asRequired().hiddenInList(),
                Field.choice("state", "State", "NEW", "New", "ACCEPTED", "Accepted", "REFUSED", "Refused").asReadOnly(), Field.link("contactId", "Contact we have already, empty makes a new one", Contacts.CONTACT).hiddenInList(),
                Field.of("answer", "Our answer, sent with the decision", Kind.LONG_TEXT).hiddenInList(), Field.link("decidedBy", "Decided by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("decidedOn", "Decided on", Kind.DATE).asReadOnly().hiddenInList())
                .sortedBy("-createdAt").createdBySystem().lockedWhen(r -> r.is("state", "NEW") ? Optional.empty() : Optional.of("This was decided already."))
                .action(new Action("accept", "Accept", DECIDE, true, r -> r.is("state", "NEW"), this::accept))
                .action(new Action("refuse", "Refuse", DECIDE, true, r -> r.is("state", "NEW"), this::refuse));
    }

    // ---- inside

    Page page() {
        var path = "/suppliers/" + Actor.current().requireCompany();
        var r = db.fetchOne("SELECT p.active, p.intro, p.tell_id, u.name, p.papers FROM purchasing.signup_page p LEFT JOIN platform.app_user u ON u.id = p.tell_id");
        return r == null ? new Page(false, null, null, null, List.of(), path) : new Page(r.get(0, Boolean.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), List.of(r.get(4, String[].class)), path);
    }

    void save(Page page) {
        if (page.intro() != null && page.intro().length() > 2000) throw Problem.invalidField("intro", "Use at most 2,000 characters.");
        var papers = page.papers() == null ? List.<String>of() : page.papers().stream().distinct().toList();
        if (!PAPERS.keySet().containsAll(papers)) throw Problem.invalidField("papers", "Choose from the list.");
        if (page.tellId() != null && db.fetchOne("SELECT 1 FROM platform.membership WHERE user_id = ?::uuid AND company_id = platform.current_company() AND active LIMIT 1", page.tellId()) == null)
            throw Problem.invalidField("tellId", "Choose somebody in the company.");
        db.execute("""
                INSERT INTO purchasing.signup_page (company_id, active, intro, tell_id, papers) VALUES (platform.current_company(), ?, ?, ?::uuid, ?::text[])
                ON CONFLICT (company_id) DO UPDATE SET active = excluded.active, intro = excluded.intro, tell_id = excluded.tell_id, papers = excluded.papers""",
                page.active(), page.intro() == null || page.intro().isBlank() ? null : page.intro().strip(), page.tellId(), (Object) papers.toArray(String[]::new));
    }

    private void accept(Rec a) {
        var r = records.getObject();
        var contact = a.link("contactId");
        if (contact == null) {
            var values = new HashMap<String, Object>(Map.of("name", a.text("name"), "kind", "ORGANISATION", "supplier", true, "email", a.text("email"), "notes", a.text("offers")));
            for (var field : List.of("phone", "taxNumber")) if (a.text(field) != null) values.put(field, a.text(field));
            if (a.text("website") != null) values.put("channels", List.of(Map.of("kind", "WEBSITE", "value", a.text("website"))));
            if (a.text("address") != null) {
                var address = new HashMap<String, Object>(Map.of("purpose", "OFFICE", "line1", a.text("address")));
                if (a.text("city") != null) address.put("city", a.text("city"));
                values.put("addresses", List.of(address));
            }
            contact = Actor.withModuleRights(() -> r.create(Contacts.CONTACT, values));
            var organisation = contact;
            Actor.withModuleRights(() -> r.create(Contacts.CONTACT, Map.of("name", a.text("person"), "kind", "PERSON", "organisationId", organisation)));
        } else {
            var known = contact;
            if (!Actor.withModuleRights(() -> r.get(Contacts.CONTACT, known)).yes("supplier")) r.set(Contacts.CONTACT, known, Map.of("supplier", true), "became a supplier");
        }
        var papers = page().papers();
        for (var kind : papers) r.make(SUPPLIER_PAPER, Map.of("name", PAPERS.get(kind), "contactId", contact, "kind", kind, "needed", true, "state", "WAITING"));
        decide(a, "ACCEPTED", contact, "you are now one of our suppliers." + (papers.isEmpty() ? "" : "\n\nBefore the first order, please send us:\n" + String.join("\n", papers.stream().map(k -> "- " + PAPERS.get(k)).toList())));
    }

    private void refuse(Rec a) { decide(a, "REFUSED", a.link("contactId"), "we cannot take you as a supplier at this moment."); }

    private void decide(Rec a, String state, UUID contact, String news) {
        var values = new HashMap<String, Object>(Map.of("state", state, "decidedOn", companies.get().today()));
        values.put("decidedBy", Actor.current().userId());
        values.put("contactId", contact);
        records.getObject().set(APPLICATION, a.id(), values, state.equals("ACCEPTED") ? "accepted" : "refused");
        var company = companies.get().name();
        jobs.add(Email.KIND, new Email(a.text("email"), "Your request to supply " + company, "Hello " + a.text("person") + ",\n\nThank you for your request. For " + a.text("name") + ", " + news
                + (a.text("answer") == null ? "" : "\n\n" + a.text("answer")) + "\n\n" + company));
    }

    // ---- outside, as the system

    Open open() {
        var page = page();
        if (!page.active()) throw Problem.notFound();
        return new Open(companies.get().name(), page.intro(), page.papers().stream().map(PAPERS::get).toList());
    }

    /** The answer is always the same, so nobody learns here who is known already. */
    void send(Wish w) {
        open();
        if (w.extra() != null && !w.extra().isBlank()) throw Problem.invalid("This did not work. Try again.");
        var values = new HashMap<String, Object>();
        var wrong = new LinkedHashMap<String, String>();
        var given = new LinkedHashMap<String, String>();
        given.put("name", w.name());
        given.put("person", w.person());
        given.put("email", w.email());
        given.put("phone", w.phone());
        given.put("taxNumber", w.taxNumber());
        given.put("website", w.website());
        given.put("address", w.address());
        given.put("city", w.city());
        given.put("offers", w.offers());
        given.forEach((field, text) -> {
            int most = field.equals("offers") ? 5000 : 300;
            if (text == null || text.isBlank()) {
                if (List.of("name", "person", "email", "offers").contains(field)) wrong.put(field, "Fill this in.");
            } else if (text.length() > most) wrong.put(field, "Use at most " + most + " characters.");
            else values.put(field, text.strip());
        });
        if (values.get("email") instanceof String e && !e.matches("[^\\s@<>]+@[^\\s@<>]+\\.[^\\s@<>]+")) wrong.put("email", "Enter an email address, such as name@example.com.");
        if (values.get("phone") instanceof String p && !p.matches("[+0-9 ()/.-]{5,40}")) wrong.put("phone", "Enter a phone number.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('purchasing.application ' || platform.current_company()::text, 0))");
        var waiting = db.fetchSingle("SELECT count(*), count(*) FILTER (WHERE lower(email) = lower(?)) FROM purchasing.application WHERE state = 'NEW' AND archived_at IS NULL", values.get("email"));
        if (waiting.get(0, Integer.class) >= MOST_WAITING) throw Problem.conflict("Too many requests are waiting at this moment. Try again in some days.");
        // Sent twice counts once.
        if (waiting.get(1, Integer.class) > 0) return;
        var known = db.fetchOne("SELECT id FROM contacts.contact WHERE lower(email) = lower(?) AND kind = 'ORGANISATION' AND archived_at IS NULL ORDER BY id LIMIT 1", values.get("email"));
        if (known != null) values.put("contactId", known.get(0, UUID.class));
        values.put("state", "NEW");
        var id = records.getObject().make(APPLICATION, values);
        var tell = page().tellId();
        if (tell != null) notifications.send(Notifications.Kind.ALERT, List.of(tell), values.get("name") + " wants to be a supplier", APPLICATION, id);
    }

    @RestController
    static class Web {

        private final SupplierSignUp signUp;
        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final Throttle throttle;

        Web(SupplierSignUp signUp, DSLContext db, TransactionTemplate transaction, Throttle throttle) {
            this.signUp = signUp;
            this.db = db;
            this.transaction = transaction;
            this.throttle = throttle;
        }

        @GetMapping("/api/purchasing/sign-up") Page signUpPage() { return transaction.execute(s -> { Actor.current().require(PurchasingTypes.SETTINGS); return signUp.page(); }); }
        @PutMapping("/api/purchasing/sign-up") void saveSignUpPage(@RequestBody Page page) { transaction.executeWithoutResult(s -> { Actor.current().require(PurchasingTypes.SETTINGS); signUp.save(page); }); }

        private <T> T outside(UUID company, HttpServletRequest request, int most, Supplier<T> work) {
            throttle.use("supplier sign-up " + most, request.getRemoteAddr(), most);
            try (var ignored = Actor.enter(Actor.system(company))) {
                return transaction.execute(s -> {
                    var off = db.fetchOne("SELECT 'purchasing' = ANY(modules_off) OR trial_of IS NOT NULL FROM platform.company WHERE id = ?::uuid", company);
                    if (off == null || off.get(0, Boolean.class)) throw Problem.notFound();
                    return work.get();
                });
            }
        }

        @GetMapping("/api/open/suppliers/{company}")
        ResponseEntity<Open> openSignUp(@PathVariable UUID company, HttpServletRequest request) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outside(company, request, 300, signUp::open));
        }

        @PostMapping("/api/open/suppliers/{company}")
        void applyToSupply(@PathVariable UUID company, @RequestBody Wish wish, HttpServletRequest request) {
            outside(company, request, 20, () -> { signUp.send(wish); return true; });
        }
    }
}
