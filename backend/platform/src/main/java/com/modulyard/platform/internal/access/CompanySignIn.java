package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.PlanRoom;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Signing in through the company's own service, such as Microsoft Entra ID, Google Workspace, Okta or Keycloak, with OpenID Connect
 * (authorization code, PKCE, state and nonce) or SAML 2.0 (see {@link Saml}). The service can say that somebody is anybody, so whoever comes this way is only in this company.
 * Only owners set it up, because whoever holds the service can be every member, owners included.
 */
@RestController
class CompanySignIn {

    record Settings(boolean active, String issuer, String clientId, boolean hasSecret, List<String> domains, UUID roleId, boolean required,
            boolean directory, OffsetDateTime directoryAt, String signInAddress, String backAddress, String directoryAddress,
            String kind, String metadata, String samlIssuer, String samlName, String samlBack) {}
    record Change(Boolean active, String issuer, String clientId, String secret, List<String> domains, UUID roleId, Boolean required, String kind, String metadata) {}
    private record Stored(boolean active, String issuer, String clientId, byte[] sealed, List<String> domains, UUID roleId, byte[] directory, OffsetDateTime directoryAt, boolean required,
            String kind, String metadata, String address, List<String> certificates, OffsetDateTime readAt) {
        boolean saml() { return kind.equals("SAML"); }
    }
    /** @param unsure the service says that it did not check the email */
    private record Known(String subject, String email, boolean unsure, String name) {}
    private record Service(String signIn, String token, String keys) {}
    private record Try(String nonce, String verifier, String next, Saml.Person answer) {}
    /** Why somebody could not come in. The sign-in page has a sentence for each. */
    private static final class Stop extends RuntimeException {
        final String why;
        Stop(String why) { super(why, null, false, false); this.why = why; }
    }

    private static final String COOKIE = "modulyard_sign_in";
    private static final Set<JWSAlgorithm> SAFE = Set.of(JWSAlgorithm.RS256, JWSAlgorithm.RS384, JWSAlgorithm.RS512, JWSAlgorithm.PS256, JWSAlgorithm.PS384, JWSAlgorithm.PS512, JWSAlgorithm.ES256, JWSAlgorithm.ES384, JWSAlgorithm.ES512);

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Secrets secrets;
    private final Sessions sessions;
    private final Accounts accounts;
    private final Companies companies;
    private final PlanRoom room;
    private final History history;
    private final RateLimit limit;
    private final OutsideWeb web;
    private final JsonMapper json;
    private final PasswordEncoder passwords;
    private final String webUrl;
    private final boolean secureCookies;

    /** Of one address in ten minutes. A whole office often shares one address, and each person needs two or three. */
    private final int mostAsks;

    CompanySignIn(DSLContext db, TransactionTemplate transaction, Secrets secrets, Sessions sessions, Accounts accounts, Companies companies, PlanRoom room, History history, RateLimit limit, OutsideWeb web, JsonMapper json,
            PasswordEncoder passwords, @Value("${modulyard.web-url}") String webUrl, @Value("${modulyard.secure-cookies}") boolean secureCookies,
            @Value("${modulyard.company-sign-in-requests-per-10-minutes:600}") int mostAsks) {
        this.mostAsks = mostAsks;
        this.db = db;
        this.transaction = transaction;
        this.secrets = secrets;
        this.sessions = sessions;
        this.accounts = accounts;
        this.companies = companies;
        this.room = room;
        this.history = history;
        this.limit = limit;
        this.web = web;
        this.json = json;
        this.passwords = passwords;
        this.webUrl = webUrl;
        this.secureCookies = secureCookies;
    }

    private static UUID owner() {
        if (!Actor.current().everything()) throw Problem.notAllowed("Only an owner can change how people sign in.");
        return Actor.current().requireCompany();
    }

    // ---- setting it up

    private Stored stored() {
        return transaction.execute(t -> db.resultQuery("SELECT s.active, s.issuer, s.client_id, s.sealed, s.domains, s.role_id, s.directory_hash, s.directory_at, c.sso_only, s.kind, s.saml_metadata, s.saml_address, s.saml_certificates, s.saml_read_at FROM platform.sso s JOIN platform.company c ON c.id = s.company_id")
                .fetchOne(r -> new Stored(r.get(0, Boolean.class), r.get(1, String.class), r.get(2, String.class), r.get(3, byte[].class), Arrays.asList(r.get(4, String[].class)), r.get(5, UUID.class), r.get(6, byte[].class), r.get(7, OffsetDateTime.class), r.get(8, Boolean.class),
                        r.get(9, String.class), r.get(10, String.class), r.get(11, String.class), List.of(r.get(12, String[].class)), r.get(13, OffsetDateTime.class))));
    }

    @GetMapping("/api/company/sign-in")
    Settings settings() {
        var company = owner();
        var s = stored();
        var in = webUrl + "/api/open/sso/" + company;
        var back = webUrl + "/api/open/sso/back";
        var directory = webUrl + "/api/scim/v2";
        if (s == null) return new Settings(false, null, null, false, List.of(), null, false, false, null, in, back, directory, "OIDC", null, null, ourName(company), samlBack(company));
        return new Settings(s.active(), s.issuer(), s.clientId(), s.sealed() != null, s.domains(), s.roleId(), s.required(), s.directory() != null, s.directoryAt(), in, back, directory,
                s.kind(), s.metadata(), s.saml() ? s.issuer() : null, ourName(company), samlBack(company));
    }

    /** What this company is called at a SAML service, which is also where that service can read about us. */
    private String ourName(UUID company) { return webUrl + "/api/open/sso/" + company + "/metadata"; }
    private String samlBack(UUID company) { return webUrl + "/api/open/sso/" + company + "/back"; }

    /** @param where an address, or the description itself */
    private Saml.Service described(String where) throws IOException {
        return Saml.service(where.startsWith("<") ? where.getBytes(StandardCharsets.UTF_8) : web.get(where, Map.of("Accept", "application/samlmetadata+xml, application/xml, text/xml"), 1_000_000).body());
    }

    private static String clean(String text) { return text == null || text.isBlank() ? null : text.strip(); }

    @PutMapping("/api/company/sign-in")
    Settings change(@RequestBody Change ask) {
        var company = owner();
        var before = stored();
        boolean saml = "SAML".equals(ask.kind());
        var metadata = saml ? clean(ask.metadata() == null ? null : ask.metadata().replaceFirst("^\uFEFF", "")) : null;
        var described = saml ? samlService(metadata, before) : null;
        var issuer = saml ? described == null ? null : described.name() : clean(ask.issuer());
        var client = clean(ask.clientId());
        var secret = clean(ask.secret());
        boolean active = Boolean.TRUE.equals(ask.active()), required = active && Boolean.TRUE.equals(ask.required());
        var domains = (ask.domains() == null ? List.<String>of() : ask.domains()).stream().filter(java.util.Objects::nonNull).map(d -> d.strip().toLowerCase(Locale.ROOT).replaceFirst("^@", "")).filter(d -> !d.isEmpty()).distinct().toList();
        if (domains.size() > 50 || domains.stream().anyMatch(d -> !d.matches("[a-z0-9-]+(\\.[a-z0-9-]+)+"))) throw Problem.invalidField("domains", "Enter the part after the @ of your email addresses, such as example.com.");
        if (ask.roleId() != null && domains.isEmpty()) throw Problem.invalidField("domains", "Say which email addresses are yours, or anybody with an account there could join.");
        if (active && saml) {
            if (described == null) throw Problem.invalidField("metadata", "Enter the address of the description of your service, or paste it.");
        } else if (active) {
            if (issuer == null) throw Problem.invalidField("issuer", "Enter the address of your sign-in service.");
            if (client == null) throw Problem.invalidField("clientId", "Enter the client ID that the service gave you.");
            if (secret == null && (before == null || before.sealed() == null)) throw Problem.invalidField("secret", "Enter the client secret that the service gave you.");
            try {
                service(issuer);
            } catch (IOException | RuntimeException e) {
                throw Problem.invalidField("issuer", "No sign-in service answers at this address. " + (e instanceof Connector.Refused ? e.getMessage() : ""));
            }
        }
        transaction.executeWithoutResult(t -> {
            if (ask.roleId() != null && db.fetchOne("SELECT 1 FROM platform.role WHERE id = ?::uuid AND NOT owner AND NOT guest LIMIT 1", ask.roleId()) == null) throw Problem.invalidField("roleId", "Choose a role from the list, but not the owner's.");
            db.execute("""
                    INSERT INTO platform.sso (company_id, active, issuer, client_id, sealed, domains, role_id, kind, saml_metadata, saml_address, saml_certificates, saml_read_at)
                    VALUES (?::uuid, ?, ?, ?, ?, ?::text[], ?::uuid, ?, ?, ?, ?::text[], now())
                    ON CONFLICT (company_id) DO UPDATE SET active = excluded.active, issuer = excluded.issuer, client_id = excluded.client_id, sealed = coalesce(excluded.sealed, sso.sealed), domains = excluded.domains, role_id = excluded.role_id,
                        kind = excluded.kind, saml_metadata = excluded.saml_metadata, saml_address = excluded.saml_address, saml_certificates = excluded.saml_certificates, saml_read_at = excluded.saml_read_at""",
                    company, active, issuer, client, secret == null ? (before == null ? null : before.sealed()) : secrets.encrypt(secret.getBytes(StandardCharsets.UTF_8)), domains.toArray(String[]::new), ask.roleId(),
                    saml ? "SAML" : "OIDC", metadata == null || metadata.startsWith("<") ? null : metadata, described == null ? null : described.address(), described == null ? new String[0] : described.certificates().toArray(String[]::new));
            db.execute("UPDATE platform.company SET sso_only = ? WHERE id = ?::uuid", required, company);
            // The same subject means somebody else at another service.
            if (before != null && issuer != null && !issuer.equals(before.issuer())) db.execute("UPDATE platform.sso_person SET subject = NULL");
            if (!active) db.execute("DELETE FROM platform.user_session WHERE only_company = ?::uuid AND id IS DISTINCT FROM ?::uuid", company, Actor.current().sessionId());
            history.add("company", company, "changed", Map.of("companySignIn", new History.Change(before == null ? "off" : said(before.active(), before.required(), before.issuer()), said(active, required, issuer))));
        });
        return settings();
    }
    private Saml.Service samlService(String metadata, Stored before) {
        if (metadata == null) return before != null && before.saml() && before.address() != null && before.metadata() == null ? new Saml.Service(before.issuer(), before.address(), before.certificates()) : null;
        try {
            var service = described(metadata);
            web.checked(service.address());
            return service;
        } catch (IOException | RuntimeException e) {
            throw Problem.invalidField("metadata", "No sign-in service is described there. " + (e instanceof Connector.Refused ? e.getMessage() : ""));
        }
    }

    /** Services change their certificate now and then, so the description is read again when it is a day old. */
    private Stored fresh(Stored s) {
        if (s.metadata() == null || s.readAt() != null && s.readAt().isAfter(OffsetDateTime.now().minusDays(1))) return s;
        try {
            var now = described(s.metadata());
            if (!now.name().equals(s.issuer())) throw new Connector.Refused("It calls itself " + now.name() + ".");
            web.checked(now.address());
            transaction.executeWithoutResult(t -> db.execute("UPDATE platform.sso SET saml_address = ?, saml_certificates = ?::text[], saml_read_at = now()", now.address(), now.certificates().toArray(String[]::new)));
            return stored();
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(CompanySignIn.class).info("The description of a company's sign-in service was not read again: {}", e.toString());
            return s;
        }
    }

    private static String said(boolean active, boolean required, String issuer) { return !active ? "off" : issuer + (required ? ", for everybody but owners" : ""); }

    /** @return the key for the directory, shown once */
    @PostMapping("/api/company/sign-in/directory")
    Map<String, String> directory() {
        var company = owner();
        var token = "sc_" + company + "." + secrets.token();
        transaction.executeWithoutResult(t -> {
            db.execute("INSERT INTO platform.sso (company_id, directory_hash) VALUES (?::uuid, ?) ON CONFLICT (company_id) DO UPDATE SET directory_hash = excluded.directory_hash, directory_at = NULL", company, Secrets.hash(token));
            history.add("company", company, "changed", Map.of("directory", new History.Change(null, "new key")));
        });
        return Map.of("token", token);
    }

    @DeleteMapping("/api/company/sign-in/directory")
    Settings stopDirectory() {
        var company = owner();
        transaction.executeWithoutResult(t -> {
            db.execute("UPDATE platform.sso SET directory_hash = NULL, directory_at = NULL");
            history.add("company", company, "changed", Map.of("directory", new History.Change("on", "off")));
        });
        return settings();
    }

    // ---- going there and coming back

    private Service service(String issuer) throws IOException {
        var said = json.readTree(web.get(issuer.replaceAll("/+$", "") + "/.well-known/openid-configuration", Map.of("Accept", "application/json"), 1_000_000).body());
        if (!issuer.replaceAll("/+$", "").equals(said.path("issuer").asString("").replaceAll("/+$", ""))) throw new Connector.Refused("It calls itself " + said.path("issuer").asString("nothing") + ".");
        var found = new Service(said.path("authorization_endpoint").asString(""), said.path("token_endpoint").asString(""), said.path("jwks_uri").asString(""));
        web.checked(found.signIn());
        web.checked(found.token());
        web.checked(found.keys());
        return found;
    }

    private static String encoded(Map<String, String> values) {
        return values.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
    }
    private ResponseEntity<Void> go(String address, ResponseCookie cookie) { return ResponseEntity.status(303).header(HttpHeaders.SET_COOKIE, cookie.toString()).cacheControl(CacheControl.noStore()).location(URI.create(address)).build(); }
    private ResponseCookie cookie(String value, Duration age) { return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secureCookies).sameSite("Lax").path("/api/open/sso").maxAge(age).build(); }
    private ResponseEntity<Void> stop(String why, UUID company) { return go(webUrl + "/sign-in?stopped=" + why + (company == null ? "" : "&company=" + company), cookie("", Duration.ZERO)); }

    @GetMapping("/api/open/sso/{company}")
    ResponseEntity<Void> start(@PathVariable UUID company, @RequestParam(required = false) String next, HttpServletRequest request) {
        limit.use("sso", request.getRemoteAddr(), mostAsks, 600_000);
        // Only follow addresses inside this app.
        var to = next != null && next.length() <= 500 && next.matches("/(?![/\\\\])[^\\s\\\\]*") ? next : "/";
        var state = company + "." + secrets.token();
        var nonce = secrets.token();
        var verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(secrets.bytes(32));
        try (var ignored = Actor.enter(Actor.system(company))) {
            var s = stored();
            if (s == null || !s.active()) return stop("off", null);
            var there = s.saml() ? null : service(s.issuer());
            var current = s.saml() ? fresh(s) : s;
            transaction.executeWithoutResult(t -> {
                db.execute("DELETE FROM platform.sso_try WHERE expires_at < now()");
                db.execute("INSERT INTO platform.sso_try (state_hash, company_id, nonce, verifier, next, expires_at) VALUES (?, ?::uuid, ?, ?, ?, now() + interval '10 minutes')", Secrets.hash(state), company, nonce, verifier, to);
            });
            if (s.saml()) return go(Saml.ask(current.address(), "_" + nonce, ourName(company), samlBack(company), state), cookie(state, Duration.ofMinutes(10)));
            var ask = new TreeMap<>(Map.of("response_type", "code", "client_id", s.clientId(), "redirect_uri", webUrl + "/api/open/sso/back", "scope", "openid email profile", "state", state, "nonce", nonce,
                    "code_challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(sha(verifier)), "code_challenge_method", "S256"));
            return go(there.signIn() + (there.signIn().contains("?") ? "&" : "?") + encoded(ask), cookie(state, Duration.ofMinutes(10)));
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(CompanySignIn.class).info("A company's sign-in service did not answer: {}", e.toString());
            return stop("service", company);
        }
    }

    @GetMapping(value = "/api/open/sso/{company}/metadata", produces = "application/samlmetadata+xml")
    byte[] metadata(@PathVariable UUID company) { return Saml.describe(ourName(company), samlBack(company)).getBytes(StandardCharsets.UTF_8); }

    /**
     * The service sends the person back with a form from its own page, and browsers keep our cookie away from that.
     * So the answer is checked and kept, and a page of ours then goes on by itself, this time with the cookie.
     */
    @PostMapping(value = "/api/open/sso/{company}/back", consumes = "application/x-www-form-urlencoded")
    ResponseEntity<String> samlBack(@PathVariable UUID company, @RequestParam("SAMLResponse") String answer, @RequestParam(name = "RelayState", required = false) String state, HttpServletRequest request) {
        limit.use("sso", request.getRemoteAddr(), mostAsks, 600_000);
        try (var ignored = Actor.enter(Actor.system(company))) {
            var s = stored();
            if (s == null || !s.active() || !s.saml()) return onwards("/sign-in?stopped=off");
            var asked = state == null || !state.startsWith(company + ".") ? null
                    : transaction.execute(t -> db.fetchOne("SELECT nonce FROM platform.sso_try WHERE state_hash = ? AND expires_at > now() AND answer IS NULL", (Object) Secrets.hash(state)));
            // Who starts on the page of their service has not been asked anything yet. We ask, and the service answers at once.
            if (asked == null) return onwards(Saml.unasked(answer) ? "/api/open/sso/" + company : "/sign-in?stopped=late&company=" + company);
            Saml.Person who;
            try {
                who = Saml.person(answer, new Saml.Service(s.issuer(), s.address(), s.certificates()), "_" + asked.get(0, String.class), ourName(company), samlBack(company), java.time.Instant.now());
            } catch (Saml.Wrong | RuntimeException e) {
                LoggerFactory.getLogger(CompanySignIn.class).warn("An answer of the sign-in service of company {} was not believed: {}", company, e.getMessage());
                return onwards("/sign-in?stopped=service&company=" + company);
            }
            // Only the first answer counts.
            if (transaction.execute(t -> db.execute("UPDATE platform.sso_try SET answer = ?::jsonb WHERE state_hash = ? AND answer IS NULL", json.writeValueAsString(who), Secrets.hash(state))) == 0) return onwards("/sign-in?stopped=late&company=" + company);
            return onwards("/api/open/sso/back?state=" + URLEncoder.encode(state, StandardCharsets.UTF_8));
        }
    }

    private ResponseEntity<String> onwards(String path) {
        var to = (webUrl + path).replace("&", "&amp;").replace("\"", "&quot;");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").contentType(new org.springframework.http.MediaType("text", "html", StandardCharsets.UTF_8))
                .body("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta http-equiv=\"refresh\" content=\"0;url=" + to + "\"><title>Signing in</title></head><body><p><a href=\"" + to + "\">Go on</a></p></body></html>");
    }

    private static byte[] sha(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @GetMapping("/api/open/sso/back")
    ResponseEntity<Void> back(@RequestParam(required = false) String code, @RequestParam(required = false) String state, HttpServletRequest request, HttpServletResponse response) {
        limit.use("sso", request.getRemoteAddr(), mostAsks, 600_000);
        var cookie = WebUtils.getCookie(request, COOKIE);
        // The browser that comes back must be the one that left, or somebody could be signed in as another person without knowing it.
        if (state == null || cookie == null || !MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), cookie.getValue().getBytes(StandardCharsets.UTF_8))) return stop("late", null);
        UUID company;
        try {
            company = UUID.fromString(state.split("\\.", 2)[0]);
        } catch (IllegalArgumentException e) {
            return stop("late", null);
        }
        try (var ignored = Actor.enter(Actor.system(company))) {
            var tried = transaction.execute(t -> db.resultQuery("DELETE FROM platform.sso_try WHERE state_hash = ? AND expires_at > now() RETURNING nonce, verifier, next, answer::text", (Object) Secrets.hash(state))
                    .fetchOne(r -> new Try(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class) == null ? null : json.readValue(r.get(3, String.class), Saml.Person.class))));
            if (tried == null) return stop("late", company);
            var s = stored();
            if (s == null || !s.active()) return stop("off", null);
            if (s.saml() ? tried.answer() == null : code == null) return stop("refused", company);
            var user = person(company, s, s.saml() ? new Known(tried.answer().subject(), tried.answer().email() == null ? null : Accounts.clean(tried.answer().email()), false, tried.answer().name()) : known(claims(s, code, tried)));
            // Cookies in the answer object would replace the one of the new session.
            response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
            sessions.startThrough(user, company, request, response);
            return ResponseEntity.status(303).cacheControl(CacheControl.noStore()).location(URI.create(webUrl + tried.next())).build();
        } catch (Stop e) {
            return stop(e.why, company);
        } catch (Exception e) {
            LoggerFactory.getLogger(CompanySignIn.class).info("Signing in through a company's service failed: {}", e.toString());
            return stop("service", company);
        }
    }

    private JWTClaimsSet claims(Stored s, String code, Try tried) throws Exception {
        var there = service(s.issuer());
        var body = encoded(Map.of("grant_type", "authorization_code", "code", code, "redirect_uri", webUrl + "/api/open/sso/back", "client_id", s.clientId(), "client_secret", new String(secrets.decrypt(s.sealed()), StandardCharsets.UTF_8), "code_verifier", tried.verifier()));
        JsonNode said = json.readTree(web.send(there.token(), Map.of("Content-Type", "application/x-www-form-urlencoded", "Accept", "application/json"), body.getBytes(StandardCharsets.UTF_8), 1_000_000).body());
        var keys = JWKSet.parse(new String(web.get(there.keys(), Map.of("Accept", "application/json"), 1_000_000).body(), StandardCharsets.UTF_8));
        var reader = new DefaultJWTProcessor<SecurityContext>();
        reader.setJWSKeySelector(new JWSVerificationKeySelector<>(SAFE, new ImmutableJWKSet<>(keys)));
        reader.setJWTClaimsSetVerifier(new DefaultJWTClaimsVerifier<>(s.clientId(), new JWTClaimsSet.Builder().claim("nonce", tried.nonce()).build(), Set.of("iss", "sub", "exp", "iat")));
        var claims = reader.process(said.path("id_token").asString(""), null);
        if (!claims.getIssuer().replaceAll("/+$", "").equals(s.issuer().replaceAll("/+$", ""))) throw new Stop("service");
        if (claims.getAudience().size() > 1 && !s.clientId().equals(claims.getStringClaim("azp"))) throw new Stop("service");
        return claims;
    }

    private static Known known(JWTClaimsSet claims) {
        var email = claims.getClaim("email") instanceof String e ? Accounts.clean(e) : null;
        boolean unsure = "false".equals(String.valueOf(claims.getClaim("email_verified")));
        return new Known(claims.getSubject(), email, unsure, claims.getClaim("name") instanceof String n ? n : null);
    }

    private UUID person(UUID company, Stored s, Known who) {
        var subject = who.subject();
        var email = who.email();
        var name = who.name() != null && !who.name().isBlank() ? who.name().strip() : email == null ? null : email.substring(0, email.indexOf('@') < 1 ? email.length() : email.indexOf('@'));
        return transaction.execute(t -> {
            // One at a time, so the same new person in two windows is made once.
            db.execute("SELECT 1 FROM platform.sso FOR UPDATE");
            var known = db.fetchOne("SELECT user_id FROM platform.sso_person WHERE subject = ?", subject);
            if (known != null) {
                member(company, known.get(0, UUID.class), true);
                return known.get(0, UUID.class);
            }
            if (email == null || who.unsure() || !email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw new Stop("email");
            var user = accounts.findUser(email);
            var id = user == null ? null : user.id();
            if (id != null && db.fetchOne("SELECT 1 FROM platform.sso_person WHERE user_id = ?::uuid AND subject IS NOT NULL LIMIT 1", id) != null) throw new Stop("taken");
            boolean made = false;
            if (id == null || !member(company, id, false)) {
                if (s.roleId() == null || !ours(s.domains(), email)) throw new Stop("stranger");
                made = id == null;
                id = join(email, name, s.roleId());
            }
            db.execute("INSERT INTO platform.sso_person (company_id, user_id, subject, made_here) VALUES (?::uuid, ?::uuid, ?, ?) ON CONFLICT (company_id, user_id) DO UPDATE SET subject = excluded.subject", company, id, subject, made);
            return id;
        });
    }

    static boolean ours(List<String> domains, String email) { return domains.contains(email.substring(email.lastIndexOf('@') + 1)); }

    /** @return whether this person works here; somebody suspended does not come in */
    private boolean member(UUID company, UUID user, boolean must) {
        var row = db.fetchOne("SELECT active FROM platform.membership WHERE company_id = ?::uuid AND user_id = ?::uuid", company, user);
        if (row == null && must) throw new Stop("stranger");
        if (row != null && !row.get(0, Boolean.class)) throw new Stop("suspended");
        return row != null;
    }

    /** A new person here. Without an account they get one that no password opens, until they choose one with "Forgot password". */
    UUID join(String email, String name, UUID role) {
        db.execute("DELETE FROM platform.invitation WHERE email = ?", email);
        try {
            room.onePersonMore();
        } catch (Problem full) {
            throw new Stop("full");
        }
        var user = accounts.findUser(email);
        var id = user != null ? user.id() : accounts.insertUser(db.fetchSingle("SELECT uuidv7()").get(0, UUID.class), email, name == null || name.isBlank() ? email : name, passwords.encode(secrets.token()), false);
        if (user == null) accounts.sendConfirmation(id, email);
        if (role != null) companies.addMember(id, role);
        else companies.addMember(id);
        return id;
    }
}
