package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Finds who is behind the session cookie or API key. Access is read again on every request. */
class SessionFilter extends OncePerRequestFilter {

    private final Sessions sessions;
    private final ApiKeys keys;
    private final Assistants assistants;

    SessionFilter(Sessions sessions, ApiKeys keys, Assistants assistants) {
        this.assistants = assistants;
        this.keys = keys;
        this.sessions = sessions;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Actor actor;
        try {
            // A browser's cookie does not count at the address for assistants, so another website cannot use it.
            if (assistants.isRequest(request)) {
                actor = assistants.actorFor(request);
                if (actor == null && keys.isKeyRequest(request)) actor = keys.actorFor(request);
            } else actor = keys.isKeyRequest(request) ? keys.actorFor(request) : sessions.actorFor(request);
        } catch (Problem tooMany) {
            // Controllers have not started yet, so the usual problem handler cannot answer.
            response.setStatus(tooMany.status());
            response.setHeader("Retry-After", "60");
            response.setContentType("application/problem+json");
            response.getWriter().write("{\"status\":" + tooMany.status() + ",\"detail\":\"" + tooMany.getMessage() + "\"}");
            return;
        }
        if (actor == null) {
            chain.doFilter(request, response);
            return;
        }
        var path = request.getRequestURI();
        if (path.startsWith("/api/auth/") || path.startsWith("/api/companies") || path.startsWith("/api/operator")) actor = actor.notHeld();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor.userId(), null, List.of()));
        SecurityContextHolder.setContext(context);
        try (var ignored = Actor.enter(actor)) {
            chain.doFilter(request, response);
        }
    }
}
