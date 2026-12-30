package com.modulyard.platform.internal.access;

import com.modulyard.platform.Problem;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * A public server where anybody may try the sample companies without an account. Everybody shares one sample owner, so nobody may
 * shut others out, see who else is there, or leave files. {@link com.modulyard.platform.Trial} keeps everything inside.
 */
@RestController
@ConditionalOnProperty(name = "modulyard.demo", havingValue = "true")
class Demo {

    private final Accounts accounts;
    private final RateLimit limit;

    Demo(Accounts accounts, RateLimit limit, @Value("${modulyard.sign-up-open}") boolean signUpOpen, @Value("${modulyard.fake-connectors:false}") boolean fake) {
        // Real people would share the server with visitors who come in without a password.
        if (signUpOpen) throw new IllegalStateException("A demo has no accounts of its own. Set MODULYARD_SIGN_UP_OPEN=false.");
        if (fake) throw new IllegalStateException("A demo has no pretend services. Set MODULYARD_FAKE_CONNECTORS=false.");
        this.accounts = accounts;
        this.limit = limit;
    }

    @PostMapping("/api/auth/demo")
    void enter(HttpServletRequest request, HttpServletResponse response) {
        limit.use("demo", request.getRemoteAddr());
        var owner = accounts.findUser(SampleCompanies.EMAIL);
        if (owner == null) throw Problem.conflict("The demo is being put back. Try again in a few minutes.");
        accounts.finishSignIn(owner, request, response);
    }

    /** Before everything else, so that nothing of a request that is not allowed is read. */
    @Component
    @Order(Ordered.HIGHEST_PRECEDENCE + 50)
    @ConditionalOnProperty(name = "modulyard.demo", havingValue = "true")
    static class Limits extends OncePerRequestFilter {

        /** Not even to look at: who else is there, and what would open the server from outside. */
        private static final List<String> CLOSED = List.of("/api/account/devices", "/api/operator", "/api/api-keys", "/api/scim");
        private static final List<String> OPEN = List.of("/api/auth/demo", "/api/auth/sign-out", "/api/companies/choose");
        private static final List<String> FIXED = List.of("/api/auth", "/api/account", "/api/companies", "/api/company", "/api/members", "/api/invitations", "/api/roles",
                "/api/connections", "/api/mailboxes", "/api/automations", "/api/custom-fields", "/api/own-types", "/api/form-layouts", "/api/my-stand-in", "/api/trials", "/api/notifications",
                "/api/imports", "/api/files", "/api/first-steps", "/api/own-mailboxes", "/api/own-calendar", "/api/push", "/api/hooks", "/api/jobs");

        static boolean stops(String method, String path, String contentType) {
            if (under(CLOSED, path)) return true;
            if (method.equals("GET") || method.equals("HEAD") || method.equals("OPTIONS") || under(OPEN, path)) return false;
            return under(FIXED, path) || contentType != null && contentType.toLowerCase(java.util.Locale.ROOT).startsWith("multipart/");
        }

        private static boolean under(List<String> places, String path) { return places.stream().anyMatch(p -> path.equals(p) || path.startsWith(p + "/")); }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
            // The path as the controllers see it, not as it was typed.
            var path = org.springframework.web.util.UrlPathHelper.defaultInstance.getPathWithinApplication(request);
            if (!stops(request.getMethod(), path, request.getContentType())) {
                chain.doFilter(request, response);
                return;
            }
            response.setStatus(403);
            response.setContentType("application/problem+json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"status\":403,\"title\":\"Forbidden\",\"detail\":\"This is switched off in the demo, because everybody shares it. It works in your own app.\",\"fields\":{}}");
        }
    }
}
