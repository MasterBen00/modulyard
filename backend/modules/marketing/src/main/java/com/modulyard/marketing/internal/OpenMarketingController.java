package com.modulyard.marketing.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What people outside the company use: forms, the page to leave, links in mails and pictures. */
@RestController
@RequestMapping("/api/open/marketing")
class OpenMarketingController {

    record Page(String company, String brand, String title, List<Design.Block> blocks, String pictures, boolean askPhone, boolean askOrganisation, boolean askMessage, String wording, String button) {}
    record Thanks(String text, boolean confirm) {}
    record Preferences(String company, String email, boolean left, List<Consents.Topic> topics, String backWording) {}
    record Choice(List<UUID> off) {}
    record Confirm(String company, String email, String wording, boolean done) {}

    /** Many people share one address at work or at their mail provider, and these need a signed word or a long random code anyway. */
    private static final int MANY = 5000;
    private static final byte[] DOT = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7");

    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Settings settings;
    private final Addresses addresses;
    private final Forms forms;
    private final Designs designs;
    private final Consents consents;
    private final Clicks clicks;
    private final Pictures pictures;
    private final TextCampaigns texts;
    private final Throttle throttle;
    private final org.jooq.DSLContext db;
    private final int sends;

    OpenMarketingController(TransactionTemplate transaction, Company.Current companies, Settings settings, Addresses addresses, Forms forms, Designs designs, Consents consents, Clicks clicks, Pictures pictures, TextCampaigns texts, Throttle throttle, org.jooq.DSLContext db,
            @Value("${modulyard.marketing.form-sends-per-10-minutes:10}") int sends) {
        this.transaction = transaction;
        this.companies = companies;
        this.settings = settings;
        this.addresses = addresses;
        this.forms = forms;
        this.designs = designs;
        this.consents = consents;
        this.clicks = clicks;
        this.pictures = pictures;
        this.texts = texts;
        this.throttle = throttle;
        this.db = db;
        this.sends = sends;
    }

    /** @param always also when the company switched the module off: people can leave, and links in old mails keep working */
    private <T> T inside(UUID company, boolean always, Supplier<T> work) {
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (!always && settings.off()) throw Problem.notFound();
                return work.get();
            });
        }
    }

    // Forms

    @GetMapping("/form/{code}")
    Page form(@PathVariable String code, HttpServletRequest request) {
        throttle.use("marketing form", request.getRemoteAddr(), 300);
        var company = Addresses.companyOf(code);
        return inside(company, false, () -> {
            var f = forms.open(code);
            var c = companies.get();
            return new Page(c.name(), c.brandColor(), f.title(), designs.get(new Designs.Place(com.modulyard.marketing.Marketing.FORM, f.id(), null)).blocks(), "/api/open/marketing/picture/" + company + "/", f.askPhone(), f.askOrganisation(), f.askMessage(), f.wording(), f.button());
        });
    }

    @PostMapping("/form/{code}")
    Thanks send(@PathVariable String code, @RequestBody Forms.Sent sent, HttpServletRequest request) {
        throttle.use("marketing form", request.getRemoteAddr(), 300);
        return inside(Addresses.companyOf(code), false, () -> {
            var form = forms.open(code);
            var thanks = new Thanks(form.thanks(), sent.agreed() && form.wording() != null);
            if (sent.website() != null && !sent.website().isBlank()) return thanks;
            var clean = Forms.clean(form, sent);
            // Only what would be saved counts, so a typing mistake does not use up a turn.
            throttle.use("marketing send " + form.id(), request.getRemoteAddr(), sends);
            forms.receive(form, clean);
            return thanks;
        });
    }

    // Saying yes, choosing and leaving

    @GetMapping("/confirm/{token}")
    Confirm confirm(@PathVariable String token, HttpServletRequest request) { return confirm(token, request, false); }

    @PostMapping("/confirm/{token}")
    Confirm confirmNow(@PathVariable String token, HttpServletRequest request) { return confirm(token, request, true); }

    private Confirm confirm(String token, HttpServletRequest request, boolean now) {
        throttle.use("marketing confirm", request.getRemoteAddr(), 300);
        var place = addresses.read(Addresses.CONFIRM, token);
        return inside(place.company(), true, () -> {
            if (now) consents.confirm(place.first(), place.second());
            var asked = consents.asked(place.first(), place.second(), false);
            return new Confirm(companies.get().name(), hidden(asked.email()), asked.wording(), asked.done());
        });
    }

    /** A mail may be passed on, so the page does not show the whole address. */
    private static String hidden(String email) { return email.charAt(0) + "***" + email.substring(email.indexOf('@')); }

    private Preferences preferences(String token, HttpServletRequest request, java.util.function.BiConsumer<UUID, UUID> change) {
        throttle.use("marketing leave", request.getRemoteAddr(), MANY);
        var place = addresses.read(Addresses.LEAVE, token);
        return inside(place.company(), true, () -> {
            var consent = db.fetchOne("SELECT consent_id FROM marketing.message WHERE id = ?::uuid", place.first());
            if (consent == null) throw Problem.notFound();
            var id = consent.get(0, UUID.class);
            if (change != null) change.accept(id, place.first());
            var now = db.fetchSingle("SELECT email, state FROM marketing.consent WHERE id = ?::uuid", id);
            return new Preferences(companies.get().name(), hidden(now.get(0, String.class)), now.get(1).equals("LEFT"), consents.topics(id), consents.backWording());
        });
    }

    /** Opening the page changes nothing, as mail scanners open every link. */
    @GetMapping("/leave/{token}")
    Preferences preferences(@PathVariable String token, HttpServletRequest request) { return preferences(token, request, null); }

    @PostMapping("/leave/{token}")
    Preferences leave(@PathVariable String token, HttpServletRequest request) { return preferences(token, request, (consent, message) -> consents.leave(consent, message, "PAGE")); }

    @PostMapping("/leave/{token}/topics")
    Preferences topics(@PathVariable String token, @RequestBody Choice choice, HttpServletRequest request) { return preferences(token, request, (consent, message) -> consents.choose(consent, choice.off(), message, true)); }

    @PostMapping("/leave/{token}/back")
    Preferences back(@PathVariable String token, HttpServletRequest request) { return preferences(token, request, consents::comeBack); }

    // Texts

    @GetMapping("/text/{token}")
    TextCampaigns.Permission texts(@PathVariable String token, HttpServletRequest request) { return texts(token, request, null); }

    @PostMapping("/text/{token}")
    TextCampaigns.Permission textsStop(@PathVariable String token, HttpServletRequest request) { return texts(token, request, "leave"); }

    @PostMapping("/text/{token}/back")
    TextCampaigns.Permission textsBack(@PathVariable String token, HttpServletRequest request) { return texts(token, request, "back"); }

    private TextCampaigns.Permission texts(String token, HttpServletRequest request, String what) {
        throttle.use("marketing leave", request.getRemoteAddr(), MANY);
        var place = addresses.read(TextCampaigns.STOP, token);
        return inside(place.company(), true, () -> texts.answer(place.first(), what));
    }

    /** Mail programs send this when somebody presses their own "Unsubscribe" button (RFC 8058). */
    @PostMapping("/one-click/{token}")
    void oneClick(@PathVariable String token, HttpServletRequest request) { preferences(token, request, (consent, message) -> consents.leave(consent, message, "PAGE")); }

    /** Somebody who opens that address in a browser gets the page with the button. */
    @GetMapping("/one-click/{token}")
    ResponseEntity<Void> oneClickPage(@PathVariable String token) {
        var place = addresses.read(Addresses.LEAVE, token);
        try (var ignored = Actor.enter(Actor.system(place.company()))) {
            return to(addresses.leavePage(place.first()));
        }
    }

    // Links, opens and pictures

    private static ResponseEntity<Void> to(String url) {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(url)).cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").header("X-Robots-Tag", "noindex").build();
    }

    private static Clicks.Visit visit(HttpServletRequest request) { return new Clicks.Visit(request.getRemoteAddr(), request.getHeader("User-Agent"), request.getMethod().equals("HEAD")); }

    @GetMapping("/go/{token}")
    ResponseEntity<Void> go(@PathVariable String token, HttpServletRequest request) {
        throttle.use("marketing go", request.getRemoteAddr(), MANY);
        var place = addresses.read(Addresses.GO, token);
        return to(inside(place.company(), true, () -> clicks.fromMail(place.first(), place.second(), visit(request))));
    }

    @GetMapping("/l/{code}")
    ResponseEntity<Void> link(@PathVariable String code, HttpServletRequest request) {
        throttle.use("marketing go", request.getRemoteAddr(), MANY);
        return to(inside(Addresses.companyOf(code), true, () -> clicks.fromOutside(code, visit(request))));
    }

    @GetMapping("/open/{token}")
    ResponseEntity<byte[]> opened(@PathVariable String token, HttpServletRequest request) {
        // Mail providers load these for everybody from a few addresses, so there is no limit. The signature is checked before the database is used.
        addresses.find(Addresses.OPEN, token).ifPresent(place -> inside(place.company(), true, () -> { clicks.opened(place.first()); return null; }));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_GIF).body(DOT);
    }

    @GetMapping("/picture/{company}/{id}")
    ResponseEntity<byte[]> picture(@PathVariable UUID company, @PathVariable UUID id) {
        try (var ignored = Actor.enter(Actor.system(company))) {
            var picture = pictures.get(id);
            return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()).contentType(MediaType.parseMediaType(picture.type()))
                    .header("X-Content-Type-Options", "nosniff").header("Content-Disposition", "inline").body(picture.content());
        }
    }

    /** Mail programs that send the one-click request have no page of ours open, so they cannot have a cross-site token. The signed word in the address is the proof. */
    @Configuration
    static class MarketingOneClick {
        @Bean
        @Order(1)
        @ConditionalOnWebApplication
        SecurityFilterChain marketingOneClickSecurity(HttpSecurity http) throws Exception {
            return http.securityMatcher("/api/open/marketing/one-click/**").authorizeHttpRequests(r -> r.anyRequest().permitAll()).csrf(AbstractHttpConfigurer::disable)
                    .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)).build();
        }
    }
}
