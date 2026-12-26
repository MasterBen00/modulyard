package com.modulyard.platform.internal.developer;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;

/** Shows an owner what the last requests and jobs of their company did, on a computer where the app is built. */
@RestController
class DeveloperPanel {

    record View(boolean on, List<WorkWatch.Seen> works) {}

    DeveloperPanel(@Value("${modulyard.developer:false}") boolean on) {
        WorkWatch.on = on;
    }

    @GetMapping("/api/developer/work")
    View work() {
        var actor = Actor.current();
        var company = actor.requireCompany();
        if (!actor.everything()) throw Problem.notAllowed("Only an owner can see this.");
        return new View(WorkWatch.on, WorkWatch.of(company));
    }

    /** Around everything else, so the time includes finding out who asks. */
    @Component
    @Order(Ordered.HIGHEST_PRECEDENCE + 10)
    @ConditionalOnProperty("modulyard.developer")
    static class Requests extends OncePerRequestFilter {
        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            var path = request.getRequestURI();
            return path.startsWith("/api/developer") || !path.startsWith("/api/") && !path.startsWith("/s/");
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
            try (var work = WorkWatch.start("REQUEST", request.getMethod() + " " + withoutSecrets(request.getRequestURI()))) {
                chain.doFilter(request, response);
                if (work != null) work.ended(String.valueOf(response.getStatus()), response.getStatus() < 400);
            }
        }

        /** Private links hold their key in the address. */
        private static String withoutSecrets(String path) {
            return path.startsWith("/api/open/") ? path.replaceAll("[A-Za-z0-9_-]{30,}", "…") : path;
        }
    }

    @Configuration
    @ConditionalOnProperty("modulyard.developer")
    static class Ears {
        @Bean
        DefaultExecuteListenerProvider developerQueries() {
            return new DefaultExecuteListenerProvider(new Queries());
        }

        /** What modules tell each other. Spring's own events are of no use here. */
        @Bean
        ApplicationListener<PayloadApplicationEvent<Object>> developerEvents() {
            return e -> WorkWatch.event(e.getPayload().getClass().getSimpleName());
        }
    }

    private static class Queries implements ExecuteListener {
        private static final String START = "modulyard.start";

        @Override
        public void executeStart(ExecuteContext c) {
            c.data(START, System.nanoTime());
        }

        @Override
        public void executeEnd(ExecuteContext c) {
            // The rows of a question are counted when they have been read.
            if (c.resultSet() == null) note(c, c.rows());
        }

        @Override
        public void fetchEnd(ExecuteContext c) {
            note(c, c.result() == null ? 0 : c.result().size());
        }

        @Override
        public void exception(ExecuteContext c) {
            note(c, 0);
        }

        private void note(ExecuteContext c, int rows) {
            if (c.data(START) instanceof Long start && c.sql() != null) {
                c.data(START, null);
                WorkWatch.query(c.sql().strip(), WorkWatch.since(start), Math.max(rows, 0));
            }
        }
    }
}
