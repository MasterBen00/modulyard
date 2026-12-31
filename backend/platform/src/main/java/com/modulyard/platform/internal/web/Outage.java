package com.modulyard.platform.internal.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The database is away for a moment, or has no room left. That is nobody's mistake and passes, so the answer is 503: a till, a phone and the web app
 * keep their work and send it again. This filter is for what happens before a request reaches its method, such as finding out who is signed in.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class Outage extends OncePerRequestFilter {

    private static final String AWAY = "The app cannot reach its database at the moment. Try again in a minute.";

    /** What to tell the person, or null when it is something else. */
    static String said(Throwable e) {
        for (var cause = e; cause != null; cause = cause.getCause()) {
            // The connection broke in the middle, so not even giving up worked.
            if (cause instanceof TransactionSystemException) return AWAY;
            if (!(cause instanceof SQLException sql)) continue;
            var state = String.valueOf(sql.getSQLState());
            if (state.equals("53100")) return "The disk of the server is full, so nothing can be saved. Tell the person who looks after the app.";
            // 08: the connection broke. 57P01 to 57P03: the database stops or starts. 53300: it takes no more connections.
            if (state.startsWith("08") || state.startsWith("57P0") || state.equals("53300") || sql instanceof SQLTransientConnectionException) return AWAY;
        }
        return null;
    }

    /** One line. Where in the code it happened helps nobody, and there can be thousands. */
    static void log(String said, Throwable e) {
        var last = e;
        while (last.getCause() != null) last = last.getCause();
        LoggerFactory.getLogger(Outage.class).error("{} ({})", said, String.valueOf(last.getMessage()).lines().findFirst().orElse(""));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (ServletException | RuntimeException e) {
            var said = said(e);
            if (said == null || response.isCommitted()) throw e;
            log(said, e);
            response.reset();
            response.setStatus(503);
            response.setHeader("Retry-After", "60");
            response.setHeader("Cache-Control", "no-store");
            boolean api = request.getRequestURI().startsWith("/api/");
            response.setContentType(api ? "application/problem+json" : "text/plain;charset=UTF-8");
            response.getOutputStream().write((api ? "{\"title\":\"Service Unavailable\",\"status\":503,\"detail\":\"" + said + "\",\"fields\":{}}" : "This page is back in a minute. Please try again.").getBytes(StandardCharsets.UTF_8));
        }
    }
}
