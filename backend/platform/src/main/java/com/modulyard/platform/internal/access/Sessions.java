package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.internal.ActorLookup;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.WebUtils;

@Component
class Sessions implements ActorLookup {

    static final String COOKIE = "modulyard_session";
    private static final Duration LENGTH = Duration.ofDays(30);
    /** A company's sign-in service could say it is anybody, so it opens that company and nothing of the person's own account. */
    private static final List<String> NOT_THROUGH_A_COMPANY = List.of("/api/account/", "/api/operator", "/api/auth/confirm-email/again");
    private static final Duration TWO_STEP_LENGTH = Duration.ofMinutes(10);

    record Row(UUID id, UUID userId, UUID companyId, boolean needsTwoStep, UUID onlyCompany) {}

    record Device(UUID id, String device, OffsetDateTime createdAt, OffsetDateTime lastSeenAt, boolean current) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Secrets secrets;
    private final boolean secureCookies;

    Sessions(DSLContext db, TransactionTemplate transaction, Secrets secrets,
            @Value("${modulyard.secure-cookies}") boolean secureCookies) {
        this.db = db;
        this.transaction = transaction;
        this.secrets = secrets;
        this.secureCookies = secureCookies;
    }

    Row find(HttpServletRequest request) {
        var cookie = WebUtils.getCookie(request, COOKIE);
        if (cookie == null || cookie.getValue().isEmpty()) return null;
        return transaction.execute(status -> {
            var row = db.resultQuery("""
                    SELECT id, user_id, company_id, needs_two_step, only_company FROM platform.user_session
                     WHERE token_hash = ? AND expires_at > now()
                    """, Secrets.hash(cookie.getValue())).fetchOne(r -> new Row(r.get(0, UUID.class),
                            r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, Boolean.class), r.get(4, UUID.class)));
            if (row != null) db.execute("""
                    UPDATE platform.user_session SET last_seen_at = now()
                     WHERE id = ?::uuid AND last_seen_at < now() - interval '1 minute'""", row.id());
            return row;
        });
    }

    Actor actorFor(HttpServletRequest request) {
        var row = find(request);
        if (row == null || row.needsTwoStep()) return null;
        if (row.onlyCompany() != null && NOT_THROUGH_A_COMPANY.stream().anyMatch(request.getRequestURI()::startsWith)) throw Problem.notAllowed("You signed in through your company. Sign in with your password for this.");
        return actor(row.userId(), row.companyId(), row.id());
    }

    /** Someone who has left the company, or is suspended, keeps their account but loses the company. */
    @Override
    public Actor actor(UUID userId, UUID companyId, UUID sessionId) {
        var nobody = new Actor(userId, null, sessionId, false, Map.of());
        if (companyId == null) return nobody;
        try (var ignored = Actor.enter(new Actor(userId, companyId, sessionId, false, Map.of()))) {
            return transaction.execute(status -> {
                var rows = db.fetch("""
                        SELECT r.owner, p.permission, p.scope
                          FROM platform.membership m
                          LEFT JOIN platform.membership_role mr ON mr.membership_id = m.id
                          LEFT JOIN platform.role r ON r.id = mr.role_id
                          LEFT JOIN platform.role_permission p ON p.role_id = r.id
                         WHERE m.company_id = ?::uuid AND m.user_id = ?::uuid AND m.active
                           AND NOT EXISTS (SELECT 1 FROM platform.company c WHERE c.id = m.company_id AND c.trial_by <> m.user_id)
                        """, companyId, userId);
                if (rows.isEmpty() || sessionId != null && !mayEnter(companyId, sessionId, rows.stream().anyMatch(r -> Boolean.TRUE.equals(r.get(0, Boolean.class))))) return nobody;
                boolean owner = false;
                var permissions = new HashMap<String, Scope>();
                for (var row : rows) {
                    owner |= Boolean.TRUE.equals(row.get(0, Boolean.class));
                    if (row.get(1) != null) permissions.merge(row.get(1, String.class),
                            Scope.valueOf(row.get(2, String.class)), (a, b) -> a.covers(b) ? a : b);
                }
                var company = db.fetchSingle("SELECT c.modules_off || coalesce(p.modules_off, '{}'), c.held_at IS NOT NULL FROM platform.company c LEFT JOIN platform.plan p ON p.id = c.plan_id WHERE c.id = ?::uuid", companyId);
                return new Actor(userId, companyId, sessionId, owner, Map.copyOf(permissions), java.util.Set.copyOf(List.of(company.get(0, String[].class))), null, company.get(1, Boolean.class));
            });
        }
    }

    /** Whoever came through a company's service stays in that company and its copies. Where that service is a must, a password opens only for owners. */
    private boolean mayEnter(UUID companyId, UUID sessionId, boolean owner) {
        var row = db.fetchOne("SELECT s.only_company, c.trial_of, c.sso_only FROM platform.user_session s, platform.company c WHERE s.id = ?::uuid AND c.id = ?::uuid", sessionId, companyId);
        if (row == null) return false;
        var only = row.get(0, UUID.class);
        return only == null ? owner || !row.get(2, Boolean.class) : only.equals(companyId) || only.equals(row.get(1, UUID.class));
    }

    boolean throughCompany(UUID sessionId) {
        return sessionId != null && transaction.execute(s -> db.fetchOne("SELECT 1 FROM platform.user_session WHERE id = ?::uuid AND only_company IS NOT NULL LIMIT 1", sessionId) != null);
    }

    void startThrough(UUID userId, UUID companyId, HttpServletRequest request, HttpServletResponse response) { start(userId, companyId, companyId, false, request, response); }

    void start(UUID userId, UUID companyId, boolean needsTwoStep, HttpServletRequest request, HttpServletResponse response) { start(userId, companyId, null, needsTwoStep, request, response); }

    private void start(UUID userId, UUID companyId, UUID only, boolean needsTwoStep, HttpServletRequest request, HttpServletResponse response) {
        var token = secrets.token();
        var length = needsTwoStep ? TWO_STEP_LENGTH : LENGTH;
        transaction.executeWithoutResult(status -> {
            db.execute("DELETE FROM platform.user_session WHERE user_id = ?::uuid AND expires_at < now()", userId);
            db.execute("""
                    INSERT INTO platform.user_session (user_id, token_hash, company_id, needs_two_step, only_company, device, expires_at)
                    VALUES (?::uuid, ?, ?::uuid, ?, ?::uuid, ?, now() + make_interval(secs => ?))
                    """, userId, Secrets.hash(token), companyId, needsTwoStep, only, device(request), length.toSeconds());
        });
        setCookie(response, token, length);
    }

    void end(HttpServletRequest request, HttpServletResponse response) {
        var row = find(request);
        if (row != null) delete(row.id());
        setCookie(response, "", Duration.ZERO);
    }

    void delete(UUID id) {
        transaction.executeWithoutResult(s -> db.execute("DELETE FROM platform.user_session WHERE id = ?::uuid", id));
    }

    void chooseCompany(UUID sessionId, UUID companyId) {
        transaction.executeWithoutResult(s -> db.execute(
                "UPDATE platform.user_session SET company_id = ?::uuid WHERE id = ?::uuid", companyId, sessionId));
    }

    List<Device> devices(UUID userId, UUID currentId) {
        return transaction.execute(s -> db.resultQuery("""
                SELECT id, device, created_at, last_seen_at FROM platform.user_session
                 WHERE user_id = ?::uuid AND expires_at > now() AND NOT needs_two_step ORDER BY last_seen_at DESC
                """, userId).fetch(r -> new Device(r.get(0, UUID.class), r.get(1, String.class),
                        r.get(2, OffsetDateTime.class), r.get(3, OffsetDateTime.class),
                        r.get(0, UUID.class).equals(currentId))));
    }

    void endDevice(UUID userId, UUID id) {
        transaction.executeWithoutResult(s -> db.execute(
                "DELETE FROM platform.user_session WHERE id = ?::uuid AND user_id = ?::uuid", id, userId));
    }

    /** @param keep the session to leave open, or null to end every one */
    void endAll(UUID userId, UUID keep) {
        transaction.executeWithoutResult(s -> db.execute(
                "DELETE FROM platform.user_session WHERE user_id = ?::uuid AND id IS DISTINCT FROM ?::uuid", userId, keep));
    }

    private void setCookie(HttpServletResponse response, String value, Duration age) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, value)
                .httpOnly(true).secure(secureCookies).sameSite("Lax").path("/").maxAge(age).build().toString());
    }

    private static String device(HttpServletRequest request) {
        var agent = String.valueOf(request.getHeader(HttpHeaders.USER_AGENT));
        var browser = agent.startsWith("ModulyardApp") ? "Phone app" : agent.contains("Edg/") ? "Edge" : agent.contains("OPR/") ? "Opera"
                : agent.contains("Firefox/") ? "Firefox" : agent.contains("Chrome/") ? "Chrome"
                : agent.contains("Safari/") ? "Safari" : "Unknown browser";
        var system = agent.contains("Android") ? "Android" : agent.contains("iPhone") || agent.contains("iPad") ? "iOS"
                : agent.contains("Windows") ? "Windows" : agent.contains("Mac OS") ? "macOS"
                : agent.contains("Linux") ? "Linux" : "unknown device";
        return browser + " on " + system;
    }
}
