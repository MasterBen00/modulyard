package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lets a person connect their own AI assistant, the way the Model Context Protocol asks for it (OAuth 2.1 with PKCE). The assistant
 * acts as that person, reaches one address only, and stops working when the person disconnects it or leaves the company.
 */
@Component
public class Assistants implements Daily {

    /** The one address an assistant may use. */
    public static final String PLACE = "/mcp";
    /** On the request: what the assistant calls itself. */
    public static final String NAME = Assistants.class.getName();

    private static final String PREFIX = "Bearer ma_", REGISTERED = "mr_";
    private static final Duration CODE = Duration.ofMinutes(5), ACCESS = Duration.ofHours(1), REFRESH = Duration.ofDays(60);
    /** Two windows of one assistant may ask for a new token at the same moment. Later, a used one means that somebody copied it. */
    private static final Duration AT_ONCE = Duration.ofMinutes(1);
    private static final int MOST = 20;
    private static final Set<String> NEVER = Set.of("http", "javascript", "data", "file", "blob", "vbscript", "about", "ftp", "ws", "wss");
    private static final Pattern CHALLENGE = Pattern.compile("[A-Za-z0-9_-]{43}"), VERIFIER = Pattern.compile("[A-Za-z0-9._~-]{43,128}");

    /** Who asks to be connected. @param to where the answer goes */
    record Client(String name, List<String> to) {}
    /** What the assistant sent along when it opened the page in the browser. */
    public record Asked(String client_id, String redirect_uri, String response_type, String code_challenge, String code_challenge_method, String resource, String state) {}
    /** @param place the website or app that gets the access; @param refused the address to go to when the person says no */
    public record Question(String name, String place, String company, String refused) {}
    public record View(UUID id, String name, String place, OffsetDateTime connectedAt, OffsetDateTime lastUsedAt) {}
    record Tokens(String access_token, String token_type, long expires_in, String refresh_token) {}

    /** The short answers that OAuth has for what went wrong. */
    static class No extends RuntimeException {
        No(String code) { super(code, null, false, false); }
    }

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Secrets secrets;
    private final Sessions sessions;
    private final Company.Current companies;
    private final OutsideWeb web;
    private final JsonMapper json;
    private final RateLimit limit;
    private final String webUrl;

    Assistants(DSLContext db, TransactionTemplate transaction, Secrets secrets, Sessions sessions, Company.Current companies, OutsideWeb web, JsonMapper json, RateLimit limit, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.secrets = secrets;
        this.sessions = sessions;
        this.companies = companies;
        this.web = web;
        this.json = json;
        this.limit = limit;
        this.webUrl = webUrl.replaceAll("/+$", "");
    }

    @Override
    public void run(LocalDate today) {
        db.execute("DELETE FROM platform.assistant_token WHERE ends_at < now() - interval '1 day'");
        // Never finished, or not used for so long that its last token has ended.
        db.execute("DELETE FROM platform.assistant a WHERE created_at < now() - interval '1 day' AND NOT EXISTS (SELECT 1 FROM platform.assistant_token t WHERE t.assistant_id = a.id)");
    }

    // What an assistant reads first

    public String issuer() { return webUrl; }
    public String resource() { return webUrl + PLACE; }

    Map<String, Object> aboutResource() {
        return Map.of("resource", resource(), "authorization_servers", List.of(issuer()), "bearer_methods_supported", List.of("header"), "resource_name", "Modulyard");
    }

    Map<String, Object> aboutSignIn() {
        return Map.of("issuer", issuer(), "authorization_endpoint", webUrl + "/connect-assistant", "token_endpoint", webUrl + "/api/open/assistants/token", "registration_endpoint", webUrl + "/api/open/assistants/register",
                "response_types_supported", List.of("code"), "grant_types_supported", List.of("authorization_code", "refresh_token"), "token_endpoint_auth_methods_supported", List.of("none"),
                "code_challenge_methods_supported", List.of("S256"), "client_id_metadata_document_supported", true, "authorization_response_iss_parameter_supported", true);
    }

    // Who the assistant is

    private static String name(String given, String otherwise) {
        var name = given == null ? "" : given.replaceAll("[\\p{C}\\s]+", " ").strip();
        if (name.isEmpty()) name = otherwise;
        return name.length() <= 80 ? name : name.substring(0, name.offsetByCodePoints(0, Math.min(79, name.codePointCount(0, name.length())))).strip();
    }

    private static URI address(String text) {
        try {
            if (text == null || text.length() > 500) return null;
            var uri = new URI(text);
            return uri.getScheme() == null || uri.getFragment() != null || uri.getUserInfo() != null ? null : uri;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static boolean own(URI uri) { return Set.of("localhost", "127.0.0.1", "[::1]").contains(String.valueOf(uri.getHost())); }

    /** Websites with https, programs on the person's own computer, and apps that have their own kind of address. */
    private static boolean allowed(String text) {
        var uri = address(text);
        if (uri == null) return false;
        var scheme = uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        return scheme.equals("https") ? uri.getHost() != null : scheme.equals("http") ? own(uri) : !NEVER.contains(scheme);
    }

    /** A program on the person's computer opens another port each time. */
    private static boolean same(String known, String asked) {
        if (known.equals(asked)) return true;
        var a = address(known);
        var b = address(asked);
        return a != null && b != null && "http".equals(a.getScheme()) && "http".equals(b.getScheme()) && own(a) && String.valueOf(a.getHost()).equals(b.getHost())
                && String.valueOf(a.getRawPath()).equals(b.getRawPath()) && String.valueOf(a.getRawQuery()).equals(String.valueOf(b.getRawQuery()));
    }

    private static List<String> places(JsonNode given) {
        var all = new java.util.ArrayList<String>();
        for (var one : given.path("redirect_uris")) if (allowed(one.asString(null))) all.add(one.asString());
        return all;
    }

    /** Nothing is stored: the name we give out holds, sealed, what the assistant told us. */
    Map<String, Object> register(JsonNode given) {
        if (!given.path("redirect_uris").isArray() || given.get("redirect_uris").size() > 10) throw new No("invalid_redirect_uri");
        var to = places(given);
        if (to.isEmpty() || to.size() != given.get("redirect_uris").size()) throw new No("invalid_redirect_uri");
        var client = new Client(name(given.path("client_name").asString(null), "An assistant"), to);
        var id = REGISTERED + Base64.getUrlEncoder().withoutPadding().encodeToString(secrets.encrypt(json.writeValueAsBytes(client)));
        return Map.of("client_id", id, "client_name", client.name(), "redirect_uris", to, "grant_types", List.of("authorization_code", "refresh_token"), "response_types", List.of("code"), "token_endpoint_auth_method", "none");
    }

    private Client client(String id) {
        var unknown = Problem.invalid("This assistant did not say who it is. Connect it again from the assistant.");
        if (id == null || id.length() > 8_000) throw unknown;
        if (id.startsWith(REGISTERED)) {
            try {
                return json.readValue(secrets.decrypt(Base64.getUrlDecoder().decode(id.substring(REGISTERED.length()))), Client.class);
            } catch (RuntimeException e) {
                throw unknown;
            }
        }
        // The name is the address of a page where the assistant describes itself.
        var uri = address(id);
        if (uri == null || !"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getPath() == null || uri.getPath().length() < 2) throw unknown;
        try {
            var reply = web.look(id, Map.of("Accept", "application/json"), 50_000);
            if (!reply.good()) throw unknown;
            var about = json.readTree(reply.body());
            if (!id.equals(about.path("client_id").asString(null))) throw unknown;
            return new Client(name(about.path("client_name").asString(null), uri.getHost()), places(about));
        } catch (IOException | Connector.Refused | tools.jackson.core.JacksonException e) {
            throw Problem.invalid("The assistant's description at " + uri.getHost() + " could not be read. Try again later.");
        }
    }

    // Asking the person

    private Client check(Asked asked) {
        Actor.current().require(PlatformModule.USE_ASSISTANTS);
        limit.use("assistant", String.valueOf(Actor.current().userId()), 60, 600_000);
        var client = client(asked.client_id());
        if (!allowed(asked.redirect_uri()) || client.to().stream().noneMatch(to -> same(to, asked.redirect_uri()))) throw Problem.invalid("The assistant wants the answer at an address that does not belong to it.");
        if (!"code".equals(asked.response_type()) || !"S256".equals(asked.code_challenge_method()) || asked.code_challenge() == null || !CHALLENGE.matcher(asked.code_challenge()).matches())
            throw Problem.invalid("The assistant asked in a way that is not safe. It needs a newer version.");
        if (asked.resource() != null && !asked.resource().replaceAll("/+$", "").equalsIgnoreCase(resource())) throw Problem.invalid("The assistant asked for another address than this app's.");
        return client;
    }

    private static String place(String to) {
        var uri = address(to);
        return uri == null ? to : own(uri) ? "a program on your computer" : uri.getHost() != null && uri.getScheme().equals("https") ? uri.getHost() : "the app " + uri.getScheme();
    }

    private String answer(Asked asked, String key, String value) {
        var text = key + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8) + "&iss=" + URLEncoder.encode(issuer(), StandardCharsets.UTF_8)
                + (asked.state() == null ? "" : "&state=" + URLEncoder.encode(asked.state(), StandardCharsets.UTF_8));
        return asked.redirect_uri() + (asked.redirect_uri().contains("?") ? "&" : "?") + text;
    }

    Question question(Asked asked) {
        var client = check(asked);
        return new Question(client.name(), place(asked.redirect_uri()), companies.get().name(), answer(asked, "error", "access_denied"));
    }

    /** @return the address that takes the person back to the assistant */
    String allow(Asked asked) {
        var client = check(asked);
        var actor = Actor.current();
        return answer(asked, "code", transaction.execute(s -> {
            if (db.fetchSingle("SELECT count(*) FROM platform.assistant WHERE user_id = ?::uuid AND connected_at IS NOT NULL", actor.userId()).get(0, int.class) >= MOST) throw Problem.invalid("You have connected " + MOST + " assistants already. Disconnect one first.");
            var id = db.fetchSingle("INSERT INTO platform.assistant (company_id, user_id, name, client, sends_back_to) VALUES (?::uuid, ?::uuid, ?, ?, ?) RETURNING id", actor.companyId(), actor.userId(), client.name(), asked.client_id(), asked.redirect_uri()).get(0, UUID.class);
            return token(actor.companyId(), id, "CODE", CODE, asked.code_challenge());
        }));
    }

    private String token(UUID company, UUID assistant, String kind, Duration time, String challenge) {
        var token = company + "." + secrets.token();
        db.execute("INSERT INTO platform.assistant_token (company_id, assistant_id, kind, hash, challenge, ends_at) VALUES (?::uuid, ?::uuid, ?, ?, ?, now() + ?::interval)", company, assistant, kind, Secrets.hash(kind + token), challenge, time.toSeconds() + " seconds");
        return token;
    }

    // Giving out tokens

    private static UUID company(String token) {
        try {
            return UUID.fromString(String.valueOf(token).split("\\.", 2)[0]);
        } catch (IllegalArgumentException e) {
            throw new No("invalid_grant");
        }
    }

    Tokens exchange(Map<String, String> given) {
        return switch (String.valueOf(given.get("grant_type"))) {
            case "authorization_code" -> exchange(given, "CODE", given.get("code"));
            case "refresh_token" -> exchange(given, "REFRESH", given.get("refresh_token"));
            default -> throw new No("unsupported_grant_type");
        };
    }

    private Tokens exchange(Map<String, String> given, String kind, String token) {
        var company = company(token);
        try (var ignored = Actor.enter(Actor.system(company))) {
            var made = transaction.execute(s -> {
                var row = db.fetchOne("""
                        SELECT t.id, t.assistant_id, t.challenge, t.used_at IS NOT NULL, t.used_at > now() - ?::interval, a.client, a.sends_back_to
                          FROM platform.assistant_token t JOIN platform.assistant a ON a.id = t.assistant_id WHERE t.hash = ? AND t.kind = ? AND t.ends_at > now() FOR UPDATE OF a, t""", AT_ONCE.toSeconds() + " seconds", Secrets.hash(kind + token), kind);
                if (row == null) return null;
                var assistant = row.get(1, UUID.class);
                boolean used = row.get(3, Boolean.class), atOnce = Boolean.TRUE.equals(row.get(4, Boolean.class));
                if (used && (kind.equals("CODE") || !atOnce)) {
                    // Somebody else has it too. Nobody can tell who is the right one, so the person connects again.
                    db.execute("DELETE FROM platform.assistant WHERE id = ?::uuid", assistant);
                    return null;
                }
                if (given.get("client_id") != null && !given.get("client_id").equals(row.get(5, String.class))) return null;
                if (kind.equals("CODE") && (given.get("client_id") == null || !row.get(6, String.class).equals(given.get("redirect_uri")) || !proves(given.get("code_verifier"), row.get(2, String.class)))) return null;
                db.execute("UPDATE platform.assistant_token SET used_at = coalesce(used_at, now()) WHERE id = ?::uuid", row.get(0));
                db.execute("UPDATE platform.assistant SET connected_at = coalesce(connected_at, now()) WHERE id = ?::uuid", assistant);
                return new Tokens("ma_" + token(company, assistant, "ACCESS", ACCESS, null), "Bearer", ACCESS.toSeconds(), token(company, assistant, "REFRESH", REFRESH, null));
            });
            if (made == null) throw new No("invalid_grant");
            return made;
        }
    }

    private static boolean proves(String verifier, String challenge) {
        if (verifier == null || !VERIFIER.matcher(verifier).matches()) return false;
        return MessageDigest.isEqual(Base64.getUrlEncoder().withoutPadding().encode(Secrets.hash(verifier)), challenge.getBytes(StandardCharsets.US_ASCII));
    }

    // Using them

    boolean isRequest(HttpServletRequest request) { return request.getRequestURI().equals(PLACE); }

    /** @return null when this is no assistant's token, or one that has ended */
    Actor actorFor(HttpServletRequest request) {
        var header = request.getHeader("Authorization");
        if (header == null || !header.startsWith(PREFIX)) return null;
        var token = header.substring(PREFIX.length());
        UUID company;
        try {
            company = company(token);
        } catch (No e) {
            return null;
        }
        record Found(UUID id, UUID user, String name) {}
        Found found;
        try (var ignored = Actor.enter(Actor.system(company))) {
            found = transaction.execute(s -> {
                var row = db.fetchOne("SELECT a.id, a.user_id, a.name FROM platform.assistant_token t JOIN platform.assistant a ON a.id = t.assistant_id WHERE t.hash = ? AND t.kind = 'ACCESS' AND t.ends_at > now()", Secrets.hash("ACCESS" + token));
                if (row == null) return null;
                db.execute("UPDATE platform.assistant SET last_used_at = now() WHERE id = ?::uuid AND (last_used_at IS NULL OR last_used_at < now() - interval '1 minute')", row.get(0));
                return new Found(row.get(0, UUID.class), row.get(1, UUID.class), row.get(2, String.class));
            });
        }
        if (found == null) return null;
        limit.use("assistant works", found.id().toString(), 300, 60_000);
        var person = sessions.actor(found.user(), company, null);
        if (!company.equals(person.companyId()) || !person.can(PlatformModule.USE_ASSISTANTS)) return null;
        request.setAttribute(NAME, found.name());
        return person;
    }

    // Looking after them

    List<View> list() {
        Actor.current().require(PlatformModule.USE_ASSISTANTS);
        return transaction.execute(s -> db.resultQuery("SELECT id, name, sends_back_to, connected_at, last_used_at FROM platform.assistant WHERE user_id = ?::uuid AND connected_at IS NOT NULL ORDER BY connected_at DESC", Actor.current().userId())
                .fetch(r -> new View(r.get(0, UUID.class), r.get(1, String.class), place(r.get(2, String.class)), r.get(3, OffsetDateTime.class), r.get(4, OffsetDateTime.class))));
    }

    void remove(UUID id) {
        Actor.current().requireCompany();
        if (transaction.execute(s -> db.execute("DELETE FROM platform.assistant WHERE id = ?::uuid AND user_id = ?::uuid", id, Actor.current().userId())) == 0) throw Problem.notFound();
    }
}
