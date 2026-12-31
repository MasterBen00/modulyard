package com.modulyard.contacts.internal;

import static com.modulyard.contacts.Contacts.CONTACT;
import static com.modulyard.contacts.Contacts.PORTAL_PERSON;

import com.modulyard.contacts.PortalPart;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.OutsideCharts;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A place where customers and suppliers sign in and find everything we share with them. */
@Configuration
class Portal {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final DSLContext db;
    private final Jobs jobs;
    private final Company.Current companies;
    private final String webUrl;

    Portal(DSLContext db, Jobs jobs, Company.Current companies, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.jobs = jobs;
        this.companies = companies;
        this.webUrl = webUrl;
    }

    private String address() { return webUrl + "/open/portal/" + Actor.current().requireCompany(); }

    private static String clean(String email) { return email == null ? "" : email.strip().toLowerCase(Locale.ROOT); }

    private static byte[] hash(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Bean
    RecordType contactsPortalPerson() {
        return new RecordType(PORTAL_PERSON, "Portal person", "Portal people", "contacts.portal_person", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("email", "Email they sign in with", Kind.EMAIL).asRequired().searchable(),
                Field.link("contactId", "Sees everything shared with", CONTACT).asRequired(), Field.of("active", "May sign in", Kind.YES_NO).startingWith("true"), Field.of("lastSeenAt", "Last signed in", Kind.MOMENT).asReadOnly())
                .beforeSave(d -> {
                    if (d.text("email") != null) d.set("email", clean(d.text("email")));
                    if (d.get("contactId") != null && d.text("email") != null && db.fetchOne("SELECT 1 FROM contacts.portal_person WHERE contact_id = ?::uuid AND lower(email) = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("contactId"), d.text("email"), d.isNew() ? null : d.before().id()) != null)
                        d.problem("email", "This person has access already.");
                })
                .action(new Action("invite", "Send invitation", PORTAL_PERSON + ".edit", true, r -> r.yes("active"), r -> {
                    var company = companies.get().name();
                    jobs.add(Email.KIND, new Email(r.text("email"), "Your access to " + company, "Hello " + r.text("name") + ",\n\n" + company + " gave you access to a page with your orders, invoices and other papers.\n\nOpen it here and sign in with this email address. There is no password: we send you a code each time.\n" + address() + "\n\n" + company));
                }));
    }

    @Bean
    static com.modulyard.platform.PersonalData portalPersonalData() {
        return new com.modulyard.platform.PersonalData(com.modulyard.platform.PersonalData.Place.of("Portal access", "contacts.portal_person").where("lower(t.email) = who.email").erase("name = 'Erased', active = false", "email = 'erased-' || t.id || '@erased.invalid'"));
    }

    // ---- signing in

    /** The same is said to everybody, so nobody finds out who has access. */
    private void code(String email) {
        if (!email.matches("[^@\\s<>,;\"]+@[^@\\s<>,;\"]+\\.[^@\\s<>,;\"]+") || email.length() > 254) throw Problem.invalidField("email", "Enter your email address.");
        var name = db.fetchOne("SELECT p.name FROM contacts.portal_person p JOIN contacts.contact c ON c.id = p.contact_id WHERE lower(p.email) = ? AND p.active AND p.archived_at IS NULL AND c.archived_at IS NULL LIMIT 1", email);
        if (name == null) return;
        var code = "%06d".formatted(RANDOM.nextInt(1_000_000));
        db.execute("INSERT INTO contacts.portal_code (company_id, email, code_hash, ends_at) VALUES (?::uuid, ?, ?, now() + interval '10 minutes') ON CONFLICT (company_id, email) DO UPDATE SET code_hash = excluded.code_hash, tries = 0, ends_at = excluded.ends_at",
                Actor.current().requireCompany(), email, hash(email + code));
        jobs.add(Email.KIND, new Email(email, "Your code: " + code, "Hello " + name.get(0, String.class) + ",\n\nyour code to sign in is " + code + ". It works for 10 minutes.\n\nIf you did not ask for it, you can ignore this email.\n\n" + companies.get().name()));
    }

    /** @return the secret for the browser, or null when the code is wrong; the try must be saved, so this throws nothing */
    private String enter(String email, String code) {
        var row = db.fetchOne("UPDATE contacts.portal_code SET tries = tries + 1 WHERE email = ? AND ends_at > now() AND tries < 5 RETURNING code_hash", email);
        if (row == null || code == null || !MessageDigest.isEqual(row.get(0, byte[].class), hash(email + code.strip()))) return null;
        db.execute("DELETE FROM contacts.portal_code WHERE email = ? OR ends_at < now()", email);
        db.execute("DELETE FROM contacts.portal_session WHERE ends_at < now()");
        db.execute("UPDATE contacts.portal_person SET last_seen_at = now() WHERE lower(email) = ? AND active", email);
        var secret = new byte[32];
        RANDOM.nextBytes(secret);
        var token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        db.execute("INSERT INTO contacts.portal_session (company_id, email, token_hash, ends_at) VALUES (?::uuid, ?, ?, now() + interval '14 days')", Actor.current().requireCompany(), email, hash(token));
        return token;
    }

    private record Person(String name, String email, UUID contact, String contactName) {}

    /** Asked each time, so access that is taken away ends at once. */
    private List<Person> people(String token) {
        if (token == null) return List.of();
        return db.resultQuery("""
                SELECT p.name, p.email, c.id, c.name FROM contacts.portal_session s JOIN contacts.portal_person p ON lower(p.email) = s.email AND p.active AND p.archived_at IS NULL JOIN contacts.contact c ON c.id = p.contact_id AND c.archived_at IS NULL
                 WHERE s.token_hash = ? AND s.ends_at > now() ORDER BY c.name, c.id""", hash(token)).fetch(r -> new Person(r.get(0, String.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class)));
    }

    @RestController
    @RequestMapping("/api/open/portal/{company}")
    static class Web {

        record Named(UUID id, String name) {}
        record Part(String key, String title, List<PortalPart.Item> items) {}
        /** @param name null while nobody is signed in */
        record View(String company, String color, String name, List<Named> contacts, UUID contact, List<Part> parts, List<OutsideCharts.Shown> charts) {}
        record SignIn(String email, String code) {}
        record Choice(UUID contact, String part, UUID item, String act, Map<String, String> values) {}
        record Url(String url) {}
        record Said(String text) {}

        private static final String COOKIE = "portal";
        private final Portal portal;
        private final List<PortalPart> parts;
        private final List<OutsideCharts> charts;
        private final OpenLinks links;
        private final Throttle throttle;
        private final TransactionTemplate transaction;

        Web(Portal portal, List<PortalPart> parts, List<OutsideCharts> charts, OpenLinks links, Throttle throttle, TransactionTemplate transaction) {
            this.portal = portal;
            this.charts = charts;
            this.parts = parts.stream().sorted(Comparator.comparingInt(p -> p.about().position())).toList();
            this.links = links;
            this.throttle = throttle;
            this.transaction = transaction;
        }

        private <T> T inside(UUID company, Supplier<T> work) {
            try (var ignored = Actor.enter(Actor.system(company))) {
                return transaction.execute(s -> {
                    if (portal.db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() LIMIT 1") == null) throw Problem.notFound();
                    return work.get();
                });
            }
        }

        private static <T> ResponseEntity<T> fresh(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }

        private ResponseEntity<Void> cookie(UUID company, String value, Duration time) {
            return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, value).httpOnly(true).secure(portal.webUrl.startsWith("https:")).sameSite("Lax").path("/api/open/portal/" + company).maxAge(time).build().toString()).build();
        }

        private boolean on(PortalPart part) { return on(part.about().module()); }

        private boolean on(String module) { return portal.db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND ? = ANY(modules_off) LIMIT 1", module) == null; }

        @GetMapping
        ResponseEntity<View> view(@PathVariable UUID company, @org.springframework.web.bind.annotation.RequestParam(required = false) UUID contact, @CookieValue(name = COOKIE, required = false) String token, HttpServletRequest request) {
            throttle.use("portal", request.getRemoteAddr(), 600);
            return fresh(inside(company, () -> {
                var people = portal.people(token);
                var name = portal.companies.get().name();
                var color = portal.db.fetchSingle("SELECT brand_color FROM platform.company WHERE id = platform.current_company()").get(0, String.class);
                if (people.isEmpty()) return new View(name, color, null, List.of(), null, List.of(), List.of());
                var now = people.stream().filter(p -> p.contact().equals(contact)).findFirst().orElse(people.getFirst());
                return new View(name, color, now.name(), people.stream().map(p -> new Named(p.contact(), p.contactName())).distinct().toList(), now.contact(),
                        parts.stream().filter(this::on).map(p -> new Part(p.about().key(), p.about().title(), p.items(now.contact()))).filter(p -> !p.items().isEmpty()).toList(),
                        charts.stream().filter(c -> on(c.module())).flatMap(c -> c.charts(now.contact()).stream()).toList());
            }));
        }

        @PostMapping("/code")
        void code(@PathVariable UUID company, @RequestBody SignIn body, HttpServletRequest request) {
            throttle.use("portal code", request.getRemoteAddr(), 20);
            throttle.use("portal code for", company + " " + clean(body.email()), 5);
            inside(company, () -> { portal.code(clean(body.email())); return true; });
        }

        @PostMapping("/enter")
        ResponseEntity<Void> enter(@PathVariable UUID company, @RequestBody SignIn body, HttpServletRequest request) {
            throttle.use("portal enter", request.getRemoteAddr(), 40);
            var token = inside(company, () -> portal.enter(clean(body.email()), body.code()));
            if (token == null) throw Problem.invalidField("code", "This code is wrong or too old. Ask for a new one if you need it.");
            return cookie(company, token, Duration.ofDays(14));
        }

        @PostMapping("/leave")
        ResponseEntity<Void> leave(@PathVariable UUID company, @CookieValue(name = COOKIE, required = false) String token) {
            if (token != null) inside(company, () -> portal.db.execute("DELETE FROM contacts.portal_session WHERE token_hash = ?", (Object) hash(token)));
            return cookie(company, "", Duration.ZERO);
        }

        private record Found(Person person, PortalPart part, PortalPart.Item item) {}

        private <T> T with(UUID company, String token, Choice choice, HttpServletRequest request, Function<Found, T> work) {
            throttle.use("portal act", request.getRemoteAddr(), 120);
            return inside(company, () -> {
                var person = portal.people(token).stream().filter(p -> p.contact().equals(choice.contact())).findFirst().orElseThrow(Problem::notFound);
                var part = parts.stream().filter(p -> p.about().key().equals(choice.part()) && on(p)).findFirst().orElseThrow(Problem::notFound);
                return work.apply(new Found(person, part, part.items(person.contact()).stream().filter(i -> i.id().equals(choice.item())).findFirst().orElseThrow(Problem::notFound)));
            });
        }

        /** The page of one document. Addresses that were sent by email before keep working. */
        @PostMapping("/open")
        Url open(@PathVariable UUID company, @RequestBody Choice choice, @CookieValue(name = COOKIE, required = false) String token, HttpServletRequest request) {
            return with(company, token, choice, request, f -> {
                if (f.item().document() == null) throw Problem.notFound();
                return new Url(links.another(f.item().document(), f.item().id(), Duration.ofHours(12)));
            });
        }

        @PostMapping("/act")
        Said act(@PathVariable UUID company, @RequestBody Choice choice, @CookieValue(name = COOKIE, required = false) String token, HttpServletRequest request) {
            return with(company, token, choice, request, f -> {
                var act = f.item().acts().stream().filter(a -> a.key().equals(choice.act())).findFirst().orElseThrow(() -> Problem.conflict("This is no longer possible. Reload the page to see what changed."));
                var values = new HashMap<String, String>();
                var problems = new HashMap<String, String>();
                for (var ask : act.asks()) {
                    var text = choice.values() == null ? null : choice.values().get(ask.key());
                    text = text == null || text.isBlank() ? null : text.strip();
                    if (text == null && ask.required()) problems.put(ask.key(), "Fill this in.");
                    if (text == null) continue;
                    if (text.length() > (switch (ask.kind()) { case "TABLE" -> 200_000; case "PHOTO" -> 5_000_000; case "LONG" -> 5000; default -> 200; })) problems.put(ask.key(), "This is too long.");
                    else if (ask.kind().equals("NUMBER") && !text.matches("\\d{1,12}([.]\\d{1,6})?")) problems.put(ask.key(), "Enter a number.");
                    else if (ask.kind().equals("DATE") && !isDate(text)) problems.put(ask.key(), "Enter a date.");
                    else if (ask.kind().equals("CHOICE") && !ask.choices().stream().map(PortalPart.Choice::value).toList().contains(text)) problems.put(ask.key(), "Choose one of these.");
                    else if (ask.kind().equals("PHOTO") && !isPhoto(text)) problems.put(ask.key(), "Choose a photo in a common format, such as JPEG or PNG.");
                    else values.put(ask.key(), text);
                }
                if (!problems.isEmpty()) throw Problem.invalidFields(problems);
                return new Said(f.part().run(act.key(), f.person().contact(), f.item().id(), values, f.person().name()));
            });
        }

        /** By what is in it. The browser sends JPEG. */
        private static boolean isPhoto(String text) {
            try {
                var b = PortalPart.photo(text);
                return b.length > 12 && ((b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff || (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G');
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

        private static boolean isDate(String text) {
            try {
                LocalDate.parse(text);
                return true;
            } catch (java.time.format.DateTimeParseException e) {
                return false;
            }
        }
    }

    // ---- for staff

    @RestController
    static class Desk {
        record Address(String url) {}
        private final Portal portal;
        Desk(Portal portal) { this.portal = portal; }

        @GetMapping("/api/contacts/portal")
        Address address() {
            Actor.current().require(PORTAL_PERSON + ".view");
            return new Address(portal.address());
        }
    }
}
