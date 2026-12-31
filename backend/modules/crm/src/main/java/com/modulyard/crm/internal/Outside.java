package com.modulyard.crm.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The pages people outside the company can use: a web form, "no more emails", and a calendar address. */
@RestController
@RequestMapping("/api/open/crm")
class Outside {

    record Form(String company, String title, String intro) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Sent(String name, String organisation, String email, String phone, String city, String message, String website) {}
    record Thanks(String text) {}
    record Stop(String company, boolean stopped) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Leads leads;
    private final Emails emails;
    private final Calendars calendars;
    private final Throttle throttle;
    private final int sends;

    Outside(DSLContext db, TransactionTemplate transaction, Company.Current companies, Leads leads, Emails emails, Calendars calendars,
            Throttle throttle, @Value("${modulyard.crm.form-sends-per-10-minutes:10}") int sends) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.leads = leads;
        this.emails = emails;
        this.calendars = calendars;
        this.throttle = throttle;
        this.sends = sends;
    }

    private <T> T inside(String token, HttpServletRequest request, Supplier<T> work) {
        throttle.use("crm", request.getRemoteAddr());
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'crm' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            });
        }
    }

    private org.jooq.Record form(String code) {
        var form = db.fetchOne("SELECT title, intro, thanks, source_id, interest_id, owner_id FROM crm.web_form WHERE code = ? AND archived_at IS NULL", code);
        if (form == null) throw Problem.notFound();
        return form;
    }

    @GetMapping("/form/{code}")
    Form form(@PathVariable String code, HttpServletRequest request) {
        return inside(code, request, () -> {
            var form = form(code);
            return new Form(companies.get().name(), form.get(0, String.class), form.get(1, String.class));
        });
    }

    @PostMapping("/form/{code}")
    Thanks send(@PathVariable String code, @RequestBody Sent sent, HttpServletRequest request) {
        return inside(code, request, () -> {
            var form = form(code);
            var thanks = new Thanks(form.get(2, String.class));
            if (sent.website() != null && !sent.website().isBlank()) return thanks;
            var problems = new LinkedHashMap<String, String>();
            var name = Leads.clean(sent.name(), 200);
            var email = Leads.email(sent.email());
            var phone = Leads.clean(sent.phone(), 40);
            if (name == null) problems.put("name", "Enter your name.");
            if (email == null && phone == null) problems.put("email", "Enter your email address or phone number, so we can answer.");
            if (email != null && !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) problems.put("email", "Enter a complete email address.");
            if (phone != null && !phone.matches("[+0-9 ()\\-./x]{3,40}")) problems.put("phone", "Enter a phone number.");
            if (sent.message() != null && sent.message().length() > 5000) problems.put("message", "Use at most 5,000 characters.");
            if (!problems.isEmpty()) throw Problem.invalidFields(problems);
            // Only what would be saved counts, so a typing mistake does not use up a turn.
            throttle.use("crm form " + code, request.getRemoteAddr(), sends);
            leads.receive(new Leads.Message(name, Leads.clean(sent.organisation(), 200), email, phone, Leads.clean(sent.city(), 100), null, Leads.clean(sent.message(), 5000)), "NOTE", form.get(3, UUID.class), form.get(4, UUID.class), form.get(5, UUID.class));
            return thanks;
        });
    }

    @GetMapping("/stop/{code}")
    Stop stop(@PathVariable String code, HttpServletRequest request) {
        return inside(code, request, () -> new Stop(companies.get().name(), emails.stop(code, false)));
    }

    /** A button, not only a link, so programs that check links in emails do not stop anything. */
    @PostMapping("/stop/{code}")
    Stop stopNow(@PathVariable String code, HttpServletRequest request) {
        return inside(code, request, () -> new Stop(companies.get().name(), emails.stop(code, true)));
    }

    @GetMapping("/calendar/{token}.ics")
    ResponseEntity<byte[]> calendar(@PathVariable String token, HttpServletRequest request) {
        var text = inside(token, request, () -> calendars.file(token));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(new MediaType("text", "calendar", Map.of("charset", "utf-8"))).body(text.getBytes(StandardCharsets.UTF_8));
    }
}
