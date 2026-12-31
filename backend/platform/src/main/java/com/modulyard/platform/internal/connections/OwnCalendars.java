package com.modulyard.platform.internal.connections;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Busy;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.OwnTime;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Trial;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.internal.access.Secrets;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Follows the outside calendar of each person who signed in: reads when they are busy, and writes what they have to do here.
 * It never goes through the log of calls, as that is open to others in the company.
 */
@Component
class OwnCalendars implements Jobs.Handler<OwnCalendars.Payload>, Busy, Daily {

    static final String KIND = "long.calendar";
    private static final int EVERY_MINUTES = 10, DAYS = 90, AT_ONCE = 200;

    record Payload(UUID calendar, int turn) {}
    /** @param service the name of the connected service, or null when the company has none; @param since null when the person did not sign in */
    record View(String service, OffsetDateTime since, boolean sends, OffsetDateTime readAt, String error) {}
    private record Own(UUID id, UUID person, UUID connection, boolean sends) {}
    private record Sent(String outsideId, String said) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Secrets secrets;
    private final JsonMapper json;
    private final Jobs jobs;
    private final Notifications notifications;
    private final Company.Current companies;
    private final Trial trial;
    private final ConnectionService connections;
    private final ObjectProvider<OwnTime> sources;
    private final URI back;
    private final String webUrl;

    OwnCalendars(DSLContext db, TransactionTemplate transaction, Secrets secrets, JsonMapper json, @Lazy Jobs jobs, Notifications notifications, Company.Current companies, Trial trial, @Lazy ConnectionService connections,
            ObjectProvider<OwnTime> sources, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.secrets = secrets;
        this.json = json;
        this.jobs = jobs;
        this.notifications = notifications;
        this.companies = companies;
        this.trial = trial;
        this.connections = connections;
        this.sources = sources;
        this.back = URI.create(webUrl + "/settings/account");
        this.webUrl = webUrl;
    }

    // The person

    private static UUID person() {
        Actor.current().requireCompany();
        var me = Actor.current().userId();
        if (me == null) throw Problem.notAllowed("Only a person has a calendar.");
        return me;
    }

    View mine() {
        var me = person();
        return transaction.execute(s -> {
            var connection = connections.active(Connector.Kind.CALENDAR);
            var own = db.fetchOne("SELECT created_at, sends, read_at, CASE WHEN failures > 0 THEN error END FROM platform.own_calendar WHERE user_id = ?::uuid", me);
            var service = connection == null ? null : connection.connector().title();
            return own == null ? new View(service, null, true, null, null) : new View(service, own.get(0, OffsetDateTime.class), own.get(1, Boolean.class), own.get(2, OffsetDateTime.class), own.get(3, String.class));
        });
    }

    URI start() {
        var me = person();
        if (trial.here()) throw Problem.conflict("This is a copy to try things in. It never contacts anything outside.");
        return transaction.execute(s -> {
            var connection = connections.active(Connector.Kind.CALENDAR);
            if (connection == null) throw Problem.conflict("Your company has not connected a calendar service yet.");
            String state = secret(), verifier = secret();
            db.execute("DELETE FROM platform.connection_sign_in WHERE connection_id = ?::uuid AND user_id = ?::uuid OR expires_at < now()", connection.id(), me);
            db.execute("INSERT INTO platform.connection_sign_in (company_id, connection_id, user_id, state_hash, verifier, expires_at) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, now() + interval '15 minutes')",
                    Actor.current().companyId(), connection.id(), me, Secrets.hash(state), secrets.encrypt(verifier.getBytes(StandardCharsets.UTF_8)));
            return connection.connector().signIn().start(connection.settings(), connection.live(), state, Base64.getUrlEncoder().withoutPadding().encodeToString(Secrets.hash(verifier)), back);
        });
    }

    void finish(String state, String code) {
        var me = person();
        if (state == null || code == null || code.isBlank()) throw Problem.invalid("The service did not let us in. Try again.");
        var started = transaction.execute(s -> db.fetchOne("DELETE FROM platform.connection_sign_in WHERE state_hash = ? AND user_id = ?::uuid AND expires_at > now() RETURNING connection_id, verifier", Secrets.hash(state), me));
        if (started == null) throw Problem.invalid("This sign-in is too old. Start again.");
        var connection = transaction.execute(s -> connections.byId(started.get(0, UUID.class)));
        if (!connection.active() || !connection.connector().personal()) throw Problem.notFound();
        Connector.Tokens tokens;
        try {
            tokens = connection.connector().signIn().finish(connection.settings(), connection.live(), code, new String(secrets.decrypt(started.get(1, byte[].class)), StandardCharsets.UTF_8), back);
        } catch (Exception e) {
            throw Problem.invalid(connection.connector().title() + ": " + ConnectionService.hide(connection, e));
        }
        transaction.executeWithoutResult(s -> {
            // It may be another account now, so what we know of the old one is forgotten.
            db.execute("DELETE FROM platform.own_calendar WHERE user_id = ?::uuid", me);
            var id = db.fetchSingle("INSERT INTO platform.own_calendar (company_id, user_id, connection_id, tokens, tokens_until) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::timestamptz) RETURNING id",
                    Actor.current().companyId(), me, connection.id(), sealed(tokens, null), until(tokens)).get(0, UUID.class);
            plan(id, 0);
        });
    }

    void sends(boolean on) {
        var me = person();
        transaction.executeWithoutResult(s -> {
            var id = db.fetchOne("UPDATE platform.own_calendar SET sends = ? WHERE user_id = ?::uuid RETURNING id", on, me);
            if (id == null) throw Problem.notFound();
            plan(id.get(0, UUID.class), 0);
        });
    }

    void now() {
        var me = person();
        transaction.executeWithoutResult(s -> db.fetch("SELECT id FROM platform.own_calendar WHERE user_id = ?::uuid", me).forEach(r -> plan(r.get(0, UUID.class), 0)));
    }

    /** Takes what we wrote out of the calendar when that still works, and forgets the sign-in. */
    void end() {
        var me = person();
        var own = transaction.execute(s -> own("user_id", me));
        if (own == null) return;
        try {
            var connection = transaction.execute(s -> connections.byId(own.connection()));
            var access = access(own, connection);
            for (var sent : transaction.execute(s -> sent(own.id())).values()) ask(connection, access, "remove", Map.of("id", sent.outsideId()), "remove " + sent.outsideId());
        } catch (Exception e) {
            LoggerFactory.getLogger(OwnCalendars.class).info("What we wrote stays in calendar {}: {}", own.id(), e.getClass().getSimpleName());
        }
        transaction.executeWithoutResult(s -> db.execute("DELETE FROM platform.own_calendar WHERE id = ?::uuid", own.id()));
    }

    // For the modules

    @Override
    public List<Span> between(Collection<UUID> people, OffsetDateTime from, OffsetDateTime to) {
        return db.resultQuery("""
                SELECT c.user_id, b.starts_at, b.ends_at FROM platform.own_calendar_busy b JOIN platform.own_calendar c ON c.id = b.calendar_id
                 WHERE c.company_id = platform.current_company() AND c.user_id = ANY(?::uuid[]) AND b.starts_at < ?::timestamptz AND b.ends_at > ?::timestamptz ORDER BY b.starts_at""",
                (Object) people.toArray(UUID[]::new), to, from).fetch(r -> new Span(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, OffsetDateTime.class)));
    }

    // Following

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    /** Starts again what got lost. */
    @Override
    public void run(LocalDate today) { db.fetch("SELECT id FROM platform.own_calendar WHERE next_at IS NULL OR next_at < now() - interval '2 hours'").forEach(r -> plan(r.get(0, UUID.class), 0)); }

    /** The next look. Looks planned earlier do nothing any more. */
    private void plan(UUID id, int minutes) {
        var at = OffsetDateTime.now().plusMinutes(minutes);
        int turn = db.fetchSingle("UPDATE platform.own_calendar SET turn = turn + 1, next_at = ?::timestamptz WHERE id = ?::uuid RETURNING turn", at, id).get(0, Integer.class);
        if (minutes == 0) jobs.add(KIND, new Payload(id, turn));
        else jobs.addAt(KIND, new Payload(id, turn), at);
    }

    @Override
    public void run(Payload payload) {
        var own = transaction.execute(s -> db.fetchOne("SELECT 1 FROM platform.own_calendar WHERE id = ?::uuid AND turn = ? LIMIT 1", payload.calendar(), payload.turn()) == null ? null : own("id", payload.calendar()));
        if (own == null) return;
        boolean here = transaction.execute(s -> {
            boolean in = db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", own.person()) != null && connections.byId(own.connection()).active();
            if (!in) db.execute("DELETE FROM platform.own_calendar WHERE id = ?::uuid", own.id());
            return in;
        });
        if (!here) return;
        var connection = transaction.execute(s -> connections.byId(own.connection()));
        String problem = null;
        try {
            var access = access(own, connection);
            // Writing comes first, so that what we wrote is known when it is read back.
            write(own, connection, access);
            read(own, connection, access);
        } catch (Exception e) {
            problem = ConnectionService.hide(connection, e);
            LoggerFactory.getLogger(OwnCalendars.class).info("Calendar {} was not followed: {}", own.id(), problem);
        }
        var error = problem;
        transaction.executeWithoutResult(s -> {
            var row = db.fetchOne("""
                    UPDATE platform.own_calendar SET error = ?, failures = CASE WHEN ?::text IS NULL THEN 0 ELSE failures + 1 END, read_at = CASE WHEN ?::text IS NULL THEN now() ELSE read_at END
                     WHERE id = ?::uuid AND turn = ? RETURNING failures""", error, error, error, own.id(), payload.turn());
            if (row == null) return;
            int failures = row.get(0, Integer.class);
            if (failures == 3) notifications.send(Notifications.Kind.ALERT, List.of(own.person()), "Your " + connection.connector().title() + " cannot be read, so you may be booked while you are busy. Sign in again under My account.", null, null);
            plan(own.id(), failures > 3 ? 60 : EVERY_MINUTES);
        });
    }

    private void read(Own own, ConnectionService.Connection connection, String access) throws Exception {
        var from = OffsetDateTime.now(ZoneOffset.UTC).minusDays(1).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        var zone = transaction.execute(s -> companies.get().timeZone().getId());
        var said = ask(connection, access, "busy", Map.of("from", from.toString(), "to", from.plusDays(DAYS + 1).toString(), "zone", zone), "busy " + from);
        transaction.executeWithoutResult(s -> {
            var ours = sent(own.id()).values().stream().map(Sent::outsideId).collect(Collectors.toSet());
            db.execute("DELETE FROM platform.own_calendar_busy WHERE calendar_id = ?::uuid", own.id());
            var spans = ((List<?>) said.get("events")).stream().map(e -> (Map<?, ?>) e).filter(e -> !ours.contains(String.valueOf(e.get("id")))).toList();
            if (spans.isEmpty()) return;
            db.execute("INSERT INTO platform.own_calendar_busy (company_id, calendar_id, starts_at, ends_at) SELECT ?::uuid, ?::uuid, a, b FROM unnest(?::timestamptz[], ?::timestamptz[]) AS t(a, b) WHERE b > a",
                    Actor.current().requireCompany(), own.id(), spans.stream().map(e -> String.valueOf(e.get("from"))).toArray(String[]::new), spans.stream().map(e -> String.valueOf(e.get("to"))).toArray(String[]::new));
        });
    }

    private void write(Own own, ConnectionService.Connection connection, String access) throws Exception {
        var now = OffsetDateTime.now();
        var wanted = new LinkedHashMap<String, OwnTime.Entry>();
        if (own.sends()) transaction.executeWithoutResult(s -> {
            for (var source : sources.stream().toList()) if (may(own.person(), source.permission())) for (var e : source.of(own.person(), now, now.plusDays(DAYS))) wanted.put(e.key(), e);
        });
        var there = transaction.execute(s -> {
            db.execute("DELETE FROM platform.own_calendar_sent WHERE calendar_id = ?::uuid AND ends_at < now()", own.id());
            return sent(own.id());
        });
        int done = 0;
        for (var gone : there.entrySet()) if (!wanted.containsKey(gone.getKey())) {
            if (done++ == AT_ONCE) return;
            ask(connection, access, "remove", Map.of("id", gone.getValue().outsideId()), "remove " + gone.getValue().outsideId());
            transaction.executeWithoutResult(s -> db.execute("DELETE FROM platform.own_calendar_sent WHERE calendar_id = ?::uuid AND source = ?", own.id(), gone.getKey()));
        }
        for (var e : wanted.values()) {
            var from = e.from().withOffsetSameInstant(ZoneOffset.UTC).toString();
            var to = e.to().withOffsetSameInstant(ZoneOffset.UTC).toString();
            var said = from + " " + to + " " + e.title();
            var before = there.get(e.key());
            if (before != null && before.said().equals(said)) continue;
            if (done++ == AT_ONCE) return;
            var data = new HashMap<String, Object>(Map.of("title", e.title(), "from", from, "to", to, "link", webUrl + e.path()));
            if (before != null) data.put("id", before.outsideId());
            var id = String.valueOf(ask(connection, access, "put", data, own.id() + " " + e.key()).get("id"));
            transaction.executeWithoutResult(s -> db.execute("""
                    INSERT INTO platform.own_calendar_sent (company_id, calendar_id, source, outside_id, said, ends_at) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::timestamptz)
                    ON CONFLICT (company_id, calendar_id, source) DO UPDATE SET outside_id = excluded.outside_id, said = excluded.said, ends_at = excluded.ends_at""", Actor.current().requireCompany(), own.id(), e.key(), id, said, e.to()));
        }
    }

    /** Nobody gets to see through their calendar what they may not see here. */
    private boolean may(UUID person, String permission) {
        return db.fetchOne("""
                SELECT 1 FROM platform.membership m JOIN platform.company c ON c.id = m.company_id WHERE m.company_id = platform.current_company() AND m.user_id = ?::uuid AND m.active AND NOT split_part(?, '.', 1) = ANY(c.modules_off)
                   AND EXISTS (SELECT 1 FROM platform.membership_role x JOIN platform.role r ON r.id = x.role_id WHERE x.membership_id = m.id
                       AND (r.owner OR EXISTS (SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = ?))) LIMIT 1""", person, permission, permission) != null;
    }

    private Own own(String column, UUID value) {
        return db.resultQuery("SELECT id, user_id, connection_id, sends FROM platform.own_calendar WHERE " + column + " = ?::uuid", value).fetchOne(r -> new Own(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, Boolean.class)));
    }

    private Map<String, Sent> sent(UUID calendar) {
        var all = new LinkedHashMap<String, Sent>();
        db.fetch("SELECT source, outside_id, said FROM platform.own_calendar_sent WHERE calendar_id = ?::uuid", calendar).forEach(r -> all.put(r.get(0, String.class), new Sent(r.get(1, String.class), r.get(2, String.class))));
        return all;
    }

    private static Map<String, Object> ask(ConnectionService.Connection connection, String access, String operation, Map<String, Object> data, String reference) throws Exception {
        var settings = new LinkedHashMap<>(connection.settings());
        settings.put(Connector.ACCESS, access);
        try {
            return connection.connector().call(new Connector.Call(operation, data, settings, connection.live(), reference));
        } catch (Exception e) {
            // The key of a person must not come back in a message.
            if (String.valueOf(e.getMessage()).contains(access)) throw new java.io.IOException("The service said no.");
            throw e;
        }
    }

    // The key

    private String secret() { return Base64.getUrlEncoder().withoutPadding().encodeToString(secrets.bytes(32)); }

    private byte[] sealed(Connector.Tokens tokens, String oldRenewal) {
        var all = new HashMap<String, String>();
        all.put("access", tokens.access());
        all.put("renewal", tokens.renewal() == null ? oldRenewal : tokens.renewal());
        return secrets.encrypt(json.writeValueAsString(all).getBytes(StandardCharsets.UTF_8));
    }

    private static OffsetDateTime until(Connector.Tokens tokens) { return tokens.lasts() == null ? null : OffsetDateTime.now().plus(tokens.lasts()); }

    /** Renewed shortly before it ends. The row stays locked meanwhile, as many services make the old renewal key useless at once. */
    private String access(Own own, ConnectionService.Connection connection) throws Exception {
        record Kept(String access, Exception problem) {}
        var kept = transaction.execute(s -> {
            var row = db.fetchOne("SELECT tokens, tokens_until < now() + interval '2 minutes' FROM platform.own_calendar WHERE id = ?::uuid FOR UPDATE", own.id());
            if (row == null) return new Kept(null, new Connector.KeyRefused("The sign-in was removed."));
            Map<String, String> tokens = json.readValue(secrets.decrypt(row.get(0, byte[].class)), new TypeReference<>() {});
            if (!Boolean.TRUE.equals(row.get(1, Boolean.class))) return new Kept(tokens.get("access"), null);
            if (tokens.get("renewal") == null) return new Kept(null, new Connector.KeyRefused("The sign-in has ended. Sign in again."));
            try {
                var fresh = connection.connector().signIn().renew(connection.settings(), connection.live(), tokens.get("renewal"));
                db.execute("UPDATE platform.own_calendar SET tokens = ?, tokens_until = ?::timestamptz WHERE id = ?::uuid", sealed(fresh, tokens.get("renewal")), until(fresh), own.id());
                return new Kept(fresh.access(), null);
            } catch (Exception e) {
                return new Kept(null, e);
            }
        });
        if (kept.problem() != null) throw kept.problem();
        return kept.access();
    }

    record SignedIn(String state, String code) {}
    record Choice(boolean sends) {}

    @RestController
    @RequestMapping("/api/own-calendar")
    static class Web {
        private final OwnCalendars calendars;

        Web(OwnCalendars calendars) { this.calendars = calendars; }

        @GetMapping View mine() { return calendars.mine(); }
        @PostMapping("/sign-in") Map<String, String> signIn() { return Map.of("url", calendars.start().toString()); }
        @PostMapping("/signed-in") void signedIn(@RequestBody SignedIn body) { calendars.finish(body.state(), body.code()); }
        @PutMapping void change(@RequestBody Choice body) { calendars.sends(body.sends()); }
        @PostMapping("/now") void now() { calendars.now(); }
        @DeleteMapping void end() { calendars.end(); }
    }
}
