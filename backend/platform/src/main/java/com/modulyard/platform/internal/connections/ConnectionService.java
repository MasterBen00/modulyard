package com.modulyard.platform.internal.connections;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.Connector.Kind;
import com.modulyard.platform.internal.access.PlatformModule;
import com.modulyard.platform.internal.access.Secrets;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class ConnectionService implements Connections, Jobs.Handler<ConnectionService.Payload> {

    static final String KIND = "connection";
    /** So many failures in a row, and people are told. One is often only a short break. */
    private static final int FAILURES = 3;
    /** Asking twice, or sending one message twice, does no harm here. Never for payments, couriers or tax. A conversation with an AI cannot move to another account. */
    private static final Set<Kind> BACKUP = Set.of(Kind.SMS, Kind.EMAIL, Kind.MAP);
    /** Safe to show in the log. Everything else that is text is hidden. */
    private static final Set<String> SHOWN = Set.of("currency", "status", "country", "reference", "id", "operation");

    record Payload(UUID callId, Map<String, Object> data) {}
    /** @param signIn null when keys are enough, otherwise whether somebody signed in; @param incoming the address for messages, or null */
    record View(UUID id, String kind, String connector, String title, boolean live, Map<String, String> settings, OffsetDateTime lastSuccessAt, String lastError,
            OffsetDateTime stoppedAt, Boolean signIn, String incoming, OffsetDateTime lastRejectedAt, List<Connector.Feed> feeds, boolean backup, Use use) {}
    /** @param cost of this month, or null when nobody said what one costs */
    record Use(int thisMonth, int lastMonth, BigDecimal price, BigDecimal cost, Integer warnAt, Integer most) {}
    record Limits(BigDecimal price, Integer warnAt, Integer most) {}
    record Available(String key, String title, Kind kind, List<Connector.Setting> settings, boolean signIn, String about, boolean backup) {}
    record CallView(UUID id, String kind, String operation, String reference, String status, int attempts, JsonNode request, JsonNode answer, String error, Integer tookMs, OffsetDateTime at) {}
    record Connection(UUID id, Kind kind, Connector connector, boolean live, boolean active, boolean backup, Map<String, String> settings) {}

    /** The company said how often it may be used in a month. */
    private static class LimitReached extends Connector.Refused {
        LimitReached(int most) { super("This month's limit of " + most + " was reached."); }
    }

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Map<String, Connector> connectors = new LinkedHashMap<>();
    private final org.springframework.beans.factory.ObjectProvider<Listener> listeners;
    private final Secrets secrets;
    private final JsonMapper json;
    private final Jobs jobs;
    private final History history;
    private final Notifications notifications;
    private final URI back;
    private final String incoming;

    ConnectionService(DSLContext db, TransactionTemplate transaction, List<Connector> connectors, org.springframework.beans.factory.ObjectProvider<Listener> listeners, Secrets secrets, JsonMapper json, Jobs jobs, History history, Notifications notifications, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        connectors.stream().sorted(Comparator.comparing(Connector::title)).forEach(c -> this.connectors.put(c.key(), c));
        this.listeners = listeners;
        this.secrets = secrets;
        this.json = json;
        this.jobs = jobs;
        this.history = history;
        this.notifications = notifications;
        this.back = URI.create(webUrl + "/settings/connections");
        this.incoming = webUrl + "/api/open/incoming/";
    }

    // For modules

    @Override
    public boolean ready(Kind kind) {
        return transaction.execute(s -> active(kind) != null);
    }

    @Override
    public String setting(Kind kind, String key) {
        return transaction.execute(s -> {
            var c = active(kind);
            return c == null || c.connector().settings().stream().noneMatch(x -> x.key().equals(key) && !x.secret()) ? null : c.settings().get(key);
        });
    }

    @Override
    public UUID queue(Kind kind, String operation, Map<String, Object> data, String reference) {
        return transaction.execute(s -> {
            var connection = need(kind);
            var id = add(connection, operation, data, reference);
            if (id != null) {
                jobs.add(KIND, new Payload(id, data));
                return id;
            }
            return db.fetchSingle("SELECT id FROM platform.connection_call WHERE kind = ? AND operation = ? AND reference = ?", kind.name(), operation, reference).get(0, UUID.class);
        });
    }

    @Override
    public boolean retry(Kind kind, String operation, String reference) {
        return transaction.execute(s -> db.execute("""
                UPDATE platform.job SET status = 'waiting', attempts = 0, run_at = now(), finished_at = NULL
                 WHERE company_id = ?::uuid AND kind = ? AND status = 'failed'
                   AND payload->>'callId' IN (SELECT id::text FROM platform.connection_call WHERE kind = ? AND operation = ? AND reference = ?)""",
                Actor.current().requireCompany(), KIND, kind.name(), operation, reference)) > 0;
    }

    @Override
    public Map<String, Object> ask(Kind kind, String operation, Map<String, Object> data) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Do not wait for an outside service inside a transaction");
        return askNow(transaction.execute(s -> need(kind)), operation, data);
    }

    /** The log says that a file went by, but does not keep it. */
    private static Map<String, Object> shorter(Map<String, Object> data) {
        if (data == null || data.values().stream().noneMatch(v -> v instanceof String s && s.length() > 10_000)) return data;
        var all = new java.util.LinkedHashMap<>(data);
        all.replaceAll((k, v) -> v instanceof String s && s.length() > 10_000 ? "(" + s.length() + " characters)" : v);
        return all;
    }

    private Map<String, Object> askNow(Connection connection, String operation, Map<String, Object> data) {
        var reference = UUID.randomUUID().toString();
        var id = transaction.execute(s -> add(connection, operation, shorter(data), reference));
        try {
            return call(id, connection, operation, data, reference);
        } catch (Exception e) {
            throw Problem.invalid(connection.connector().title() + ": " + hide(connection, e));
        }
    }

    /** Reads one page of a list. The log shows how many items came, not what was in them. */
    Connector.Page pull(UUID connectionId, String feed, String cursor) throws Connector.RateLimited {
        var connection = transaction.execute(s -> byId(connectionId));
        var reference = UUID.randomUUID().toString();
        var id = transaction.execute(s -> add(connection, "list " + feed, Map.of(), reference));
        long started = System.nanoTime();
        try {
            var signedIn = withAccess(connection);
            var page = signedIn.connector().pull(new Connector.Call("list", Map.of(), signedIn.settings(), signedIn.live(), reference), feed, cursor);
            transaction.executeWithoutResult(s -> finish(id, connection, "done", Map.of("items", page.items().size()), null, false, started));
            return page;
        } catch (Exception e) {
            boolean refused = e instanceof Connector.Refused;
            var error = hide(connection, e);
            transaction.executeWithoutResult(s -> finish(id, connection, refused ? "refused" : "failed", null, error, e instanceof Connector.KeyRefused, started));
            if (e instanceof Connector.RateLimited limited) throw limited;
            throw Problem.invalid(connection.connector().title() + ": " + error);
        }
    }

    // Calling

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) throws Exception {
        record Waiting(UUID connectionId, String operation, String reference, String status) {}
        var waiting = transaction.execute(s -> db.resultQuery("SELECT connection_id, operation, reference, status FROM platform.connection_call WHERE id = ?::uuid", payload.callId())
                .fetchSingle(r -> new Waiting(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class))));
        if (waiting.status().equals("done") || waiting.status().equals("refused")) return;
        var connection = transaction.execute(s -> byId(waiting.connectionId()));
        try {
            call(payload.callId(), connection, waiting.operation(), payload.data(), waiting.reference());
        } catch (Connector.Refused refused) {
            // Already saved, and trying again would not help.
        }
    }

    private Map<String, Object> call(UUID id, Connection connection, String operation, Map<String, Object> data, String reference) throws Exception {
        long started = System.nanoTime();
        try {
            // An old call never moves to a service that was connected later. Only the backup may take it over, see below.
            if (!connection.active()) throw new Connector.Refused("This service was disconnected.");
            if (!operation.equals(Connector.TEST)) withinLimit(connection);
            var signedIn = withAccess(connection);
            var answer = signedIn.connector().call(new Connector.Call(operation, data, signedIn.settings(), signedIn.live(), reference));
            transaction.executeWithoutResult(s -> {
                finish(id, connection, "done", answer, null, false, started);
                tell(new Result(id, connection.kind(), operation, reference, answer, null));
            });
            return answer;
        } catch (Exception e) {
            boolean refused = e instanceof Connector.Refused;
            var error = hide(connection, e);
            var other = operation.equals(Connector.TEST) ? null : backupFor(connection, e);
            if (other != null) {
                transaction.executeWithoutResult(s -> {
                    finish(id, connection, e instanceof LimitReached ? "refused" : "failed", null, error, e instanceof Connector.KeyRefused, started);
                    db.execute("UPDATE platform.connection_call SET status = 'waiting', connection_id = ?::uuid WHERE id = ?::uuid", other.id(), id);
                });
                return call(id, other, operation, data, reference);
            }
            transaction.executeWithoutResult(s -> {
                finish(id, connection, refused ? "refused" : "failed", null, error, e instanceof Connector.KeyRefused, started);
                if (refused) tell(new Result(id, connection.kind(), operation, reference, Map.of(), error));
            });
            throw refused ? new Connector.Refused(error) : new java.io.IOException(error);
        }
    }

    /** The backup takes over a question when the service fails, and a message only when it surely was not sent. */
    private Connection backupFor(Connection connection, Exception e) {
        if (connection.backup() || !connection.active() || !BACKUP.contains(connection.kind())) return null;
        boolean notDone = e instanceof Connector.KeyRefused || e instanceof LimitReached;
        for (Throwable cause = e; cause != null && !notDone; cause = cause.getCause()) notDone = cause instanceof java.net.ConnectException || cause instanceof java.net.UnknownHostException;
        if (!notDone && !(connection.kind() == Kind.MAP && !(e instanceof Connector.Refused))) return null;
        return transaction.execute(s -> {
            var row = db.fetchOne("SELECT id FROM platform.connection WHERE kind = ? AND active AND backup", connection.kind().name());
            return row == null ? null : byId(row.get(0, UUID.class));
        });
    }

    private int done(UUID connection, int monthsBack) {
        return db.fetchSingle("""
                SELECT count(*)::integer FROM platform.connection_call WHERE connection_id = ?::uuid AND status = 'done' AND operation <> 'test'
                   AND finished_at >= date_trunc('month', now()) - make_interval(months => ?::integer) AND finished_at < date_trunc('month', now()) - make_interval(months => ?::integer - 1)""", connection, monthsBack, monthsBack).get(0, Integer.class);
    }

    private void withinLimit(Connection connection) {
        Integer over = transaction.execute(s -> {
            var most = db.fetchSingle("SELECT most FROM platform.connection WHERE id = ?::uuid", connection.id()).get(0, Integer.class);
            return most != null && done(connection.id(), 0) >= most ? most : null;
        });
        if (over != null) throw new LimitReached(over);
    }

    /** Once a month, when the number the company chose is reached. */
    private void warn(Connection connection) {
        var row = db.fetchOne("SELECT warn_at FROM platform.connection WHERE id = ?::uuid AND warn_at IS NOT NULL AND warned_month IS DISTINCT FROM date_trunc('month', now())::date", connection.id());
        if (row == null || done(connection.id(), 0) < row.get(0, Integer.class)) return;
        if (db.execute("UPDATE platform.connection SET warned_month = date_trunc('month', now())::date WHERE id = ?::uuid AND warned_month IS DISTINCT FROM date_trunc('month', now())::date", connection.id()) == 1)
            notifications.remind(Notifications.Kind.ALERT, managers(), connection.connector().title() + " was used " + (row.get(0, Integer.class) == 1 ? "once" : row.get(0) + " times") + " this month.", "platform.connection", connection.id());
    }

    void limit(UUID id, Limits limits) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        var wrong = new LinkedHashMap<String, String>();
        if (limits.price() != null && (limits.price().signum() < 0 || limits.price().precision() - limits.price().scale() > 9 || limits.price().scale() > 6)) wrong.put("price", "Enter zero or more, with at most 6 decimals.");
        if (limits.warnAt() != null && limits.warnAt() < 1) wrong.put("warnAt", "Enter 1 or more, or leave it empty.");
        if (limits.most() != null && limits.most() < 1) wrong.put("most", "Enter 1 or more, or leave it empty.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        transaction.executeWithoutResult(s -> {
            if (db.execute("UPDATE platform.connection SET price = ?, warn_at = ?::integer, most = ?::integer, warned_month = CASE WHEN warn_at IS NOT DISTINCT FROM ?::integer THEN warned_month END WHERE id = ?::uuid AND active", limits.price(), limits.warnAt(), limits.most(), limits.warnAt(), id) == 0) throw Problem.notFound();
            history.add("connection", id, "changed its limits");
        });
    }

    private void tell(Result result) {
        listeners.stream().filter(l -> l.kind() == result.kind()).forEach(l -> l.finished(result));
    }

    private void finish(UUID id, Connection connection, String status, Map<String, Object> answer, String error, boolean keyRefused, long started) {
        db.execute("UPDATE platform.connection_call SET status = ?, attempts = attempts + 1, answer = ?::jsonb, error = ?, took_ms = ?, finished_at = now() WHERE id = ?::uuid",
                status, answer == null ? null : json.writeValueAsString(hide(answer)), error, (int) ((System.nanoTime() - started) / 1_000_000), id);
        // A refused call, such as one to a wrong phone number, says nothing bad about the connection.
        if (error == null || status.equals("refused") && !keyRefused) {
            db.execute("UPDATE platform.connection SET last_error = ?, failures = 0, broken_at = NULL, last_success_at = CASE WHEN ? THEN now() ELSE last_success_at END WHERE id = ?::uuid", error, error == null, connection.id());
            if (error == null) warn(connection);
            return;
        }
        var stopped = db.fetchOne("""
                UPDATE platform.connection SET last_error = ?, failures = failures + 1, broken_at = now()
                 WHERE id = ?::uuid AND active AND broken_at IS NULL AND (? OR failures + 1 >= ?) RETURNING id""", error, connection.id(), keyRefused, FAILURES);
        if (stopped == null) {
            db.execute("UPDATE platform.connection SET last_error = ?, failures = failures + 1 WHERE id = ?::uuid", error, connection.id());
            return;
        }
        notifications.remind(Notifications.Kind.ALERT, managers(), connection.connector().title() + " stopped working. " + error, "platform.connection", connection.id());
    }

    /** Everybody who can repair it. */
    private List<UUID> managers() {
        return db.fetch("""
                SELECT DISTINCT m.user_id FROM platform.membership m JOIN platform.membership_role mr ON mr.membership_id = m.id JOIN platform.role r ON r.id = mr.role_id
                 WHERE m.active AND (r.owner OR EXISTS (SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = ?))
                """, PlatformModule.MANAGE_CONNECTIONS).getValues(0, UUID.class);
    }

    private UUID add(Connection connection, String operation, Map<String, Object> data, String reference) {
        var row = db.fetchOne("""
                INSERT INTO platform.connection_call (company_id, connection_id, kind, operation, reference, request)
                VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::jsonb) ON CONFLICT (company_id, kind, operation, reference) DO NOTHING RETURNING id
                """, Actor.current().requireCompany(), connection.id(), connection.kind().name(), operation, reference, json.writeValueAsString(hide(data)));
        return row == null ? null : row.get(0, UUID.class);
    }

    static Map<String, Object> hide(Map<String, Object> data) {
        var shown = new LinkedHashMap<String, Object>();
        data.forEach((key, value) -> shown.put(key, value == null || value instanceof Number || value instanceof Boolean || SHOWN.contains(key) ? value : "hidden"));
        return shown;
    }

    /** Some services repeat the key in their error message. */
    static String hide(Connection connection, Exception e) {
        var text = String.valueOf(e.getMessage());
        for (var setting : connection.connector().settings()) {
            var value = connection.settings().get(setting.key());
            if (setting.secret() && value != null && !value.isEmpty()) text = text.replace(value, "hidden");
        }
        var access = connection.settings().get(Connector.ACCESS);
        if (access != null) text = text.replace(access, "hidden");
        return text.length() > 500 ? text.substring(0, 500) : text;
    }

    // Managing

    List<Available> available() {
        return connectors.values().stream().map(c -> new Available(c.key(), c.title(), c.kind(), c.settings(), c.signIn() != null && !c.personal(), c.about(), BACKUP.contains(c.kind()))).toList();
    }

    List<View> list() {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        return transaction.execute(s -> db.fetch("SELECT id, last_success_at, last_error, broken_at, tokens IS NOT NULL, last_rejected_at, price, warn_at, most FROM platform.connection WHERE active ORDER BY kind, backup").map(r -> {
            var c = byId(r.get(0, UUID.class));
            var shown = new LinkedHashMap<String, String>();
            for (var setting : c.connector().settings()) shown.put(setting.key(), setting.secret() ? null : c.settings().get(setting.key()));
            int used = done(c.id(), 0);
            var price = r.get(6, BigDecimal.class);
            return new View(c.id(), c.kind().name(), c.connector().key(), c.connector().title(), c.live(), shown, r.get(1, OffsetDateTime.class), r.get(2, String.class),
                    r.get(3, OffsetDateTime.class), c.connector().signIn() == null || c.connector().personal() ? null : r.get(4, Boolean.class),
                    c.connector().listens() ? incoming + Actor.current().companyId() + "/" + c.id() : null, r.get(5, OffsetDateTime.class), c.connector().feeds(), c.backup(),
                    new Use(used, done(c.id(), 1), price, price == null ? null : price.multiply(BigDecimal.valueOf(used)), r.get(7, Integer.class), r.get(8, Integer.class)));
        }));
    }

    UUID connect(String connectorKey, boolean live, boolean backup, Map<String, String> given) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        var connector = connectors.get(connectorKey);
        if (connector == null) throw Problem.invalidField("connector", "Choose a service from the list.");
        if (backup && !BACKUP.contains(connector.kind())) throw Problem.invalidField("backup", "This work must not be done twice, so it can have no backup.");
        var settings = new LinkedHashMap<String, String>();
        var missing = new LinkedHashMap<String, String>();
        for (var setting : connector.settings()) {
            var value = given == null ? null : given.get(setting.key());
            if (value == null || value.isBlank()) {
                if (!setting.optional()) missing.put(setting.key(), "Fill this in.");
            } else settings.put(setting.key(), value.strip());
        }
        if (!missing.isEmpty()) throw Problem.invalidFields(missing);
        var bad = connector.wrongSettings(settings);
        if (!bad.isEmpty()) throw Problem.invalidFields(bad);
        var wrong = connector.wrongKeys(settings, live);
        if (wrong != null) throw Problem.invalidField("live", wrong);
        return transaction.execute(s -> {
            if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND trial_of IS NOT NULL LIMIT 1") != null) throw Problem.conflict("This is a copy to try things in. It never contacts anything outside.");
            if (backup && active(connector.kind()) == null) throw Problem.invalidField("backup", "Connect the first service for this work before its backup.");
            if (db.fetchOne("SELECT 1 FROM platform.connection WHERE kind = ? AND active AND backup = ? LIMIT 1", connector.kind().name(), backup) != null) throw Problem.conflict(backup ? "There is a backup for this work already. Disconnect it first." : BACKUP.contains(connector.kind()) ? "Another service already does this work. Disconnect it first, or connect this one as its backup." : "Another service already does this work. Disconnect it first.");
            var id = db.fetchSingle("INSERT INTO platform.connection (company_id, kind, connector, live, backup, settings) VALUES (?::uuid, ?, ?, ?, ?, ?) RETURNING id",
                    Actor.current().companyId(), connector.kind().name(), connector.key(), live, backup, secrets.encrypt(json.writeValueAsString(settings).getBytes(StandardCharsets.UTF_8))).get(0, UUID.class);
            history.add("connection", id, "connected", Map.of("service", new History.Change(null, connector.title()), "live", new History.Change(null, live)));
            return id;
        });
    }

    void disconnect(UUID id) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        transaction.executeWithoutResult(s -> {
            // The keys are erased. The call log stays.
            if (db.execute("UPDATE platform.connection SET active = false, settings = ?, tokens = NULL, tokens_until = NULL, broken_at = NULL WHERE id = ?::uuid AND active", secrets.encrypt("{}".getBytes(StandardCharsets.UTF_8)), id) == 0) throw Problem.notFound();
            db.execute("UPDATE platform.connection_sync SET active = false, next_at = NULL WHERE connection_id = ?::uuid", id);
            db.execute("DELETE FROM platform.connection_sign_in WHERE connection_id = ?::uuid", id);
            db.execute("DELETE FROM platform.own_calendar WHERE connection_id = ?::uuid", id);
            // The backup goes on as the only one.
            db.execute("UPDATE platform.connection b SET backup = false WHERE b.active AND b.backup AND b.kind = (SELECT kind FROM platform.connection WHERE id = ?::uuid AND NOT backup)", id);
            history.add("connection", id, "disconnected");
        });
    }

    void test(UUID id) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        askNow(transaction.execute(s -> byId(id)), Connector.TEST, Map.of());
    }

    // Signing in

    /** @return the page of the service to open */
    URI startSignIn(UUID id) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        var state = token();
        var verifier = token();
        var connection = transaction.execute(s -> {
            var found = byId(id);
            if (!found.active() || found.connector().signIn() == null || found.connector().personal()) throw Problem.notFound();
            db.execute("DELETE FROM platform.connection_sign_in WHERE connection_id = ?::uuid OR expires_at < now()", id);
            db.execute("INSERT INTO platform.connection_sign_in (company_id, connection_id, user_id, state_hash, verifier, expires_at) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, now() + interval '15 minutes')",
                    Actor.current().companyId(), id, Actor.current().userId(), Secrets.hash(state), secrets.encrypt(verifier.getBytes(StandardCharsets.UTF_8)));
            return found;
        });
        // Some services are asked for their page first, so nothing in the database waits for them.
        try {
            return connection.connector().signIn().start(connection.settings(), connection.live(), state, Base64.getUrlEncoder().withoutPadding().encodeToString(Secrets.hash(verifier)), back);
        } catch (Connector.Refused e) {
            throw Problem.invalid(connection.connector().title() + ": " + hide(connection, e));
        }
    }

    /** The same person in the same company must finish what they started, and each start works once. */
    void finishSignIn(String state, String code) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        if (state == null || code == null || code.isBlank()) throw Problem.invalid("The service did not let us in. Try again.");
        var started = transaction.execute(s -> db.fetchOne("DELETE FROM platform.connection_sign_in WHERE state_hash = ? AND user_id = ?::uuid AND expires_at > now() RETURNING connection_id, verifier",
                Secrets.hash(state), Actor.current().userId()));
        if (started == null) throw Problem.invalid("This sign-in is too old. Start again.");
        var connection = transaction.execute(s -> byId(started.get(0, UUID.class)));
        try {
            var tokens = connection.connector().signIn().finish(connection.settings(), connection.live(), code, new String(secrets.decrypt(started.get(1, byte[].class)), StandardCharsets.UTF_8), back);
            transaction.executeWithoutResult(s -> {
                keep(connection.id(), tokens, null);
                db.execute("UPDATE platform.connection SET broken_at = NULL, failures = 0, last_error = NULL WHERE id = ?::uuid", connection.id());
                history.add("connection", connection.id(), "signed in");
            });
        } catch (Exception e) {
            throw Problem.invalid(connection.connector().title() + ": " + hide(connection, e));
        }
    }

    private String token() { return Base64.getUrlEncoder().withoutPadding().encodeToString(secrets.bytes(32)); }

    private void keep(UUID id, Connector.Tokens tokens, String oldRenewal) {
        var renewal = tokens.renewal() == null ? oldRenewal : tokens.renewal();
        var stored = new LinkedHashMap<String, String>();
        stored.put("access", tokens.access());
        stored.put("renewal", renewal);
        db.execute("UPDATE platform.connection SET tokens = ?, tokens_until = ?::timestamptz WHERE id = ?::uuid AND active", secrets.encrypt(json.writeValueAsString(stored).getBytes(StandardCharsets.UTF_8)),
                tokens.lasts() == null ? null : OffsetDateTime.now().plus(tokens.lasts()), id);
    }

    /**
     * Adds the key we got by signing in, and renews it shortly before it ends. The row stays locked meanwhile: many services
     * make the old renewal key useless at once, so two renewals at the same time would sign us out.
     */
    private Connection withAccess(Connection connection) throws Exception {
        var signIn = connection.connector().signIn();
        if (signIn == null || connection.connector().personal()) return connection;
        record Kept(String access, String problem) {}
        var kept = transaction.execute(s -> {
            var row = db.fetchOne("SELECT tokens, tokens_until < now() + interval '1 minute' FROM platform.connection WHERE id = ?::uuid FOR UPDATE", connection.id());
            if (row == null || row.get(0) == null) return new Kept(null, "Sign in to this service first.");
            Map<String, String> tokens = json.readValue(secrets.decrypt(row.get(0, byte[].class)), new TypeReference<>() {});
            if (!Boolean.TRUE.equals(row.get(1, Boolean.class))) return new Kept(tokens.get("access"), null);
            if (tokens.get("renewal") == null) return new Kept(null, "The sign-in has ended. Sign in again.");
            try {
                var fresh = signIn.renew(connection.settings(), connection.live(), tokens.get("renewal"));
                keep(connection.id(), fresh, tokens.get("renewal"));
                return new Kept(fresh.access(), null);
            } catch (Connector.Refused e) {
                return new Kept(null, hide(connection, e));
            } catch (Exception e) {
                throw new java.io.UncheckedIOException(new java.io.IOException(hide(connection, e)));
            }
        });
        if (kept.problem() != null) throw new Connector.KeyRefused(kept.problem());
        var settings = new LinkedHashMap<>(connection.settings());
        settings.put(Connector.ACCESS, kept.access());
        return new Connection(connection.id(), connection.kind(), connection.connector(), connection.live(), connection.active(), connection.backup(), settings);
    }

    // Trying again

    /** Failed work and waiting work start now. */
    int again(String kind, String name, List<UUID> ids) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        if (ids == null || ids.isEmpty()) return 0;
        return transaction.execute(s -> db.execute("""
                UPDATE platform.job SET status = 'waiting', attempts = 0, run_at = now(), finished_at = NULL
                 WHERE company_id = ?::uuid AND kind = ? AND status IN ('waiting', 'failed') AND payload->>? = ANY(?::text[])""",
                Actor.current().companyId(), kind, name, ids.stream().map(UUID::toString).toArray(String[]::new)));
    }

    List<UUID> failedCalls() {
        return transaction.execute(s -> db.fetch("SELECT id FROM platform.connection_call WHERE status = 'failed' ORDER BY id DESC LIMIT 1000").getValues(0, UUID.class));
    }

    List<CallView> calls() {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        return transaction.execute(s -> db.resultQuery("""
                SELECT id, kind, operation, reference, status, attempts, request::text, answer::text, error, took_ms, created_at FROM platform.connection_call ORDER BY id DESC LIMIT 100
                """).fetch(r -> new CallView(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Integer.class),
                        json.readTree(r.get(6, String.class)), r.get(7) == null ? null : json.readTree(r.get(7, String.class)), r.get(8, String.class), r.get(9, Integer.class), r.get(10, OffsetDateTime.class))));
    }

    private Connection need(Kind kind) {
        var connection = active(kind);
        if (connection == null) throw Problem.invalid("Connect a service for this first, under Settings.");
        return connection;
    }

    Connection active(Kind kind) {
        var row = db.fetchOne("SELECT id FROM platform.connection WHERE kind = ? AND active AND NOT backup", kind.name());
        return row == null ? null : byId(row.get(0, UUID.class));
    }

    String name(UUID id) {
        var connector = connectors.get(db.fetchSingle("SELECT connector FROM platform.connection WHERE id = ?::uuid", id).get(0, String.class));
        return connector == null ? "A removed service" : connector.title();
    }

    Connection byId(UUID id) {
        var row = db.fetchOne("SELECT kind, connector, live, settings, active, backup FROM platform.connection WHERE id = ?::uuid", id);
        if (row == null) throw Problem.notFound();
        var connector = connectors.get(row.get(1, String.class));
        if (connector == null) throw Problem.invalid("This service is no longer part of the app.");
        return new Connection(id, Kind.valueOf(row.get(0, String.class)), connector, row.get(2, Boolean.class), row.get(4, Boolean.class), row.get(5, Boolean.class),
                json.readValue(secrets.decrypt(row.get(3, byte[].class)), new TypeReference<>() {}));
    }
}
