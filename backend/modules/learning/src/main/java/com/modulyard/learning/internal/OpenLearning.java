package com.modulyard.learning.internal;

import com.modulyard.contacts.Contacts;
import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The pages for everybody: register for an open course, confirm that by email, and check a certificate. */
@RestController
@RequestMapping("/api/open/learning")
class OpenLearning {

    record Open(UUID id, String name, String about) {}
    record Page(String company, String title, String intro, List<Open> courses) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Register(UUID course, String name, String email, String website) {}
    record Waiting(String company, String course, String name) {}
    record Confirmed(String token, UUID enrolment) {}

    private static final int LOOKS = 300, CHECKS = 60, CONFIRM_DAYS = 7;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Enrolments enrolments;
    private final Certificates certificates;
    private final Messages messages;
    private final Throttle throttle;
    private final String webUrl;
    private final int most;

    OpenLearning(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Settings settings, Enrolments enrolments, Certificates certificates, Messages messages, Throttle throttle,
            @Value("${modulyard.web-url}") String webUrl, @Value("${modulyard.learning.registrations-per-10-minutes:10}") int most) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.enrolments = enrolments;
        this.certificates = certificates;
        this.messages = messages;
        this.throttle = throttle;
        this.webUrl = webUrl;
        this.most = most;
    }

    private <T> ResponseEntity<T> inside(UUID company, HttpServletRequest request, String action, int times, Supplier<T> work) {
        throttle.use(action, request.getRemoteAddr(), times);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex").body(transaction.execute(s -> {
                if (settings.off()) throw Problem.notFound();
                return work.get();
            }));
        }
    }

    private static final String OPEN = "SELECT id, name, about FROM learning.course WHERE public_join AND state = 'LIVE' AND archived_at IS NULL";

    private Settings.Values page(String code) {
        var s = settings.get();
        if (!s.pageOn() || !code.equals(s.code())) throw Problem.notFound();
        return s;
    }

    @GetMapping("/page/{code}")
    ResponseEntity<Page> show(@PathVariable String code, HttpServletRequest request) {
        return inside(Tokens.company(code), request, "learning page", LOOKS, () -> {
            var s = page(code);
            return new Page(companies.get().name(), s.title(), s.intro(), db.fetch(OPEN + " ORDER BY name, id").map(r -> new Open(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class))));
        });
    }

    /** Always gives the same answer, so nobody can find out who learns here. */
    @PostMapping("/page/{code}/register")
    ResponseEntity<Void> register(@PathVariable String code, @RequestBody Register r, HttpServletRequest request) {
        return inside(Tokens.company(code), request, "learning page", LOOKS, () -> {
            page(code);
            if (r.website() != null && !r.website().isBlank()) return null;
            var problems = new LinkedHashMap<String, String>();
            var name = Content.line(r.name(), 200);
            var email = r.email() == null ? "" : r.email().strip();
            if (name == null) problems.put("name", "Enter your name.");
            if (email.length() > 254 || !email.matches("[^\\s@<>,;\"]+@[^\\s@<>,;\"]+\\.[^\\s@<>,;\"]+")) problems.put("email", "Enter a complete email address.");
            var course = r.course() == null ? null : db.fetchOne(OPEN + " AND id = ?::uuid", r.course());
            if (course == null) problems.put("course", "Choose a course.");
            if (!problems.isEmpty()) throw Problem.invalidFields(problems);
            throttle.use("learning register " + Actor.current().companyId(), request.getRemoteAddr(), most);
            // Nobody's mailbox can be filled from here.
            if (db.fetchSingle("SELECT count(*)::int FROM learning.registration WHERE lower(email) = lower(?) AND asked_at > now() - interval '1 hour'", email).get(0, Integer.class) >= 3) return null;
            var token = Tokens.make();
            db.execute("INSERT INTO learning.registration (company_id, course_id, name, email, token_hash, ends_at) VALUES (?::uuid, ?::uuid, ?, ?, ?, now() + make_interval(days => ?))", Actor.current().requireCompany(), r.course(), name, email, Tokens.hash(token), CONFIRM_DAYS);
            messages.mail(email, name, "Confirm your place: " + course.get(1), "Somebody, we hope you, registered this address for the course “" + course.get(1) + "”.\n\nConfirm it here, within " + CONFIRM_DAYS + " days:\n" + webUrl + "/open/learning/confirm/" + token + "\n\nIf it was not you, you can forget this email. Nothing happens without the link.");
            return null;
        });
    }

    private org.jooq.Record registration(String token) {
        var row = db.fetchOne("SELECT r.id, r.course_id, r.name, r.email, r.enrolment_id, c.name FROM learning.registration r JOIN learning.course c ON c.id = r.course_id WHERE r.token_hash = ? AND r.ends_at > now() FOR UPDATE OF r", Tokens.hash(token));
        if (row == null) throw Problem.notFound();
        return row;
    }

    /** Only looks. Programs that open links in emails do not confirm anything this way. */
    @GetMapping("/confirm/{token}")
    ResponseEntity<Waiting> waiting(@PathVariable String token, HttpServletRequest request) {
        return inside(Tokens.company(token), request, "learning page", LOOKS, () -> {
            var r = registration(token);
            return new Waiting(companies.get().name(), r.get(5, String.class), r.get(2, String.class));
        });
    }

    @PostMapping("/confirm/{token}")
    ResponseEntity<Confirmed> confirm(@PathVariable String token, HttpServletRequest request) {
        return inside(Tokens.company(token), request, "learning page", LOOKS, () -> {
            var r = registration(token);
            var enrolment = r.get(4, UUID.class);
            if (enrolment == null) {
                var course = r.get(1, UUID.class);
                if (db.fetchOne(OPEN + " AND id = ?::uuid", course) == null) throw Problem.conflict("This course is no longer open. Please contact us.");
                enrolment = enrolments.join(course, new Who(null, contact(r.get(2, String.class), r.get(3, String.class))), r.get(2, String.class), "PUBLIC");
                db.execute("UPDATE learning.registration SET confirmed_at = now(), enrolment_id = ?::uuid WHERE id = ?::uuid", enrolment, r.get(0, UUID.class));
            }
            return new Confirmed(messages.link(db.fetchSingle("SELECT contact_id FROM learning.enrolment WHERE id = ?::uuid", enrolment).get(0, UUID.class)), enrolment);
        });
    }

    /** What somebody types here never changes a contact we already have. */
    UUID contact(String name, String email) {
        var known = db.fetchOne("SELECT id, blocked FROM contacts.contact WHERE lower(email) = lower(?) AND archived_at IS NULL ORDER BY created_at, id LIMIT 1", email);
        if (known == null) return records.make(Contacts.CONTACT, Map.of("name", name, "kind", "PERSON", "customer", true, "email", email));
        if (known.get(1, Boolean.class)) throw Problem.conflict("Please contact us to take this course.");
        return known.get(0, UUID.class);
    }

    @GetMapping("/check/{company}/{code}")
    ResponseEntity<Certificates.Check> check(@PathVariable UUID company, @PathVariable String code, HttpServletRequest request) {
        return inside(company, request, "learning check", CHECKS, () -> certificates.check(code));
    }
}
