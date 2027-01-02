package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Lets other programs in. A key has the access of one role, never more than its creator has,
 * and stops working when that person leaves. Keys only reach business data, not accounts or access settings.
 */
@Component
class ApiKeys {

    private static final String PREFIX = "Bearer mk_";
    private static final List<String> REACHABLE = List.of("/api/records", "/api/files", "/api/search", "/api/hooks", "/api/m/", Assistants.PLACE);

    record View(UUID id, String name, String role, String person, OffsetDateTime createdAt, OffsetDateTime lastUsedAt, OffsetDateTime expiresAt) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Secrets secrets;
    private final Sessions sessions;
    private final History history;
    private final RateLimit limit;
    private final int perMinute;

    ApiKeys(DSLContext db, TransactionTemplate transaction, Secrets secrets, Sessions sessions, History history, RateLimit limit,
            @Value("${modulyard.api-requests-per-minute:600}") int perMinute) {
        this.limit = limit;
        this.perMinute = perMinute;
        this.db = db;
        this.transaction = transaction;
        this.secrets = secrets;
        this.sessions = sessions;
        this.history = history;
    }

    boolean isKeyRequest(HttpServletRequest request) {
        var header = request.getHeader("Authorization");
        return header != null && header.startsWith("Bearer ");
    }

    /** Reporting tools fetch a saved report. They can neither change nor remove one. */
    private static boolean readsReport(HttpServletRequest request) { return request.getMethod().equals("GET") && request.getRequestURI().matches("/api/saved-reports/[0-9a-f-]{36}/(file|made)"); }

    Actor actorFor(HttpServletRequest request) {
        var header = request.getHeader("Authorization");
        if (!header.startsWith(PREFIX) || REACHABLE.stream().noneMatch(request.getRequestURI()::startsWith) && !readsReport(request)) return null;
        var token = header.substring(PREFIX.length());
        UUID company;
        try {
            company = UUID.fromString(token.split("\\.", 2)[0]);
        } catch (IllegalArgumentException e) {
            return null;
        }
        record Found(UUID id, UUID user, UUID role, Map<String, Scope> permissions) {}
        Found found;
        try (var ignored = Actor.enter(Actor.system(company))) {
            found = transaction.execute(s -> {
                var row = db.fetchOne("SELECT id, user_id, role_id FROM platform.api_key WHERE token_hash = ? AND (expires_at IS NULL OR expires_at > now())", Secrets.hash(token));
                if (row == null) return null;
                db.execute("UPDATE platform.api_key SET last_used_at = now() WHERE id = ?::uuid AND (last_used_at IS NULL OR last_used_at < now() - interval '1 minute')", row.get(0));
                var permissions = new HashMap<String, Scope>();
                db.fetch("SELECT permission, scope FROM platform.role_permission WHERE role_id = ?::uuid", row.get(2))
                        .forEach(p -> permissions.put(p.get(0, String.class), Scope.valueOf(p.get(1, String.class))));
                return new Found(row.get(0, UUID.class), row.get(1, UUID.class), row.get(2, UUID.class), permissions);
            });
        }
        if (found == null) return null;
        limit.use("api", company + " " + found.id(), perMinute, 60_000);
        var person = sessions.actor(found.user(), company, null);
        if (person.companyId() == null) return null;
        var allowed = new HashMap<String, Scope>();
        found.permissions().forEach((key, scope) -> person.scopeOf(key).ifPresent(own -> allowed.put(key, own.covers(scope) ? scope : own)));
        return new Actor(found.user(), company, null, false, Map.copyOf(allowed), java.util.Set.of(), found.role(), person.held());
    }

    List<View> list() {
        Actor.current().require(PlatformModule.MANAGE_KEYS);
        return transaction.execute(s -> db.resultQuery("""
                SELECT k.id, k.name, r.name, u.name, k.created_at, k.last_used_at, k.expires_at FROM platform.api_key k
                  JOIN platform.role r ON r.id = k.role_id JOIN platform.app_user u ON u.id = k.user_id ORDER BY k.name, k.id
                """).fetch(r -> new View(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                        r.get(4, OffsetDateTime.class), r.get(5, OffsetDateTime.class), r.get(6, OffsetDateTime.class))));
    }

    /** @return the key itself, which is never shown again */
    String create(String name, UUID roleId, Integer days) {
        var actor = Actor.current();
        actor.require(PlatformModule.MANAGE_KEYS);
        var token = actor.companyId() + "." + secrets.token();
        transaction.executeWithoutResult(s -> {
            var role = db.fetchOne("SELECT owner FROM platform.role WHERE id = ?::uuid", roleId);
            if (role == null) throw Problem.invalidField("roleId", "Choose a role from the list.");
            if (role.get(0, Boolean.class)) throw Problem.invalidField("roleId", "Choose a role other than owner, so the key has only the access it needs.");
            var id = db.fetchSingle("""
                    INSERT INTO platform.api_key (company_id, user_id, role_id, name, token_hash, expires_at)
                    VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, now() + make_interval(days => ?::int)) RETURNING id
                    """, actor.companyId(), actor.userId(), roleId, name.strip(), Secrets.hash(token), days).get(0, UUID.class);
            history.add("api_key", id, "created", Map.of("name", new History.Change(null, name)));
        });
        return "mk_" + token;
    }

    void remove(UUID id) {
        Actor.current().require(PlatformModule.MANAGE_KEYS);
        transaction.executeWithoutResult(s -> {
            if (db.execute("DELETE FROM platform.api_key WHERE id = ?::uuid", id) == 0) throw Problem.notFound();
            history.add("api_key", id, "removed");
        });
    }
}
