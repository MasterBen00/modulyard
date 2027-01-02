package com.modulyard.platform.internal.access;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;

@Configuration
class SecurityConfig {

    /** Everything needs a signed-in person unless it is listed here. */
    private static final String[] PUBLIC = {
        "/actuator/health", "/api/system/status",
        "/api/auth/start", "/api/auth/sign-up", "/api/auth/sign-in", "/api/auth/demo", "/api/auth/two-step", "/api/auth/passkey", "/api/auth/passkey/start", "/api/auth/sign-out",
        "/api/auth/forgot-password", "/api/auth/reset-password", "/api/auth/confirm-email",
        "/api/auth/invitation", "/api/auth/invitation/accept", "/api/open/**", "/api/scim/**", "/.well-known/oauth-*/**",
    };

    @Bean
    @ConditionalOnWebApplication
    SecurityFilterChain security(HttpSecurity http, Sessions sessions, ApiKeys keys, Assistants assistants) throws Exception {
        return http
                .authorizeHttpRequests(r -> r.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(PUBLIC).permitAll().anyRequest().authenticated())
                // Another site cannot make a browser send an API key, so key requests need no cross-site token.
                // Sign-in is worked out again on each request, which Spring would take for a new sign-in and replace the
                // token every time. Requests sent at the same moment would then be refused, so the token is left alone.
                .csrf(c -> c.spa().ignoringRequestMatchers(keys::isKeyRequest).ignoringRequestMatchers(assistants::isRequest).ignoringRequestMatchers("/api/open/assistants/**").ignoringRequestMatchers("/api/open/incoming/**")
                        // The booking page and the chat window may stand inside another website, where browsers keep the token cookie away. They use no sign-in, so there is nothing to misuse.
                        // Some payment services send the customer back with a form. It only makes us ask the service what happened.
                        .ignoringRequestMatchers("/api/open/paid/**")
                        // The sign-in service of a company answers with a form too. What it says is signed.
                        .ignoringRequestMatchers("/api/open/sso/*/back")
                        .ignoringRequestMatchers("/api/open/bookings/page/**", "/api/open/helpdesk/**", "/api/open/chat/**", "/api/open/learning/play/**")
                        .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new SessionFilter(sessions, keys, assistants), AnonymousAuthenticationFilter.class)
                .exceptionHandling(e -> e.authenticationEntryPoint((request, response, problem) -> {
                    // This tells an assistant where the person can allow it in.
                    if (assistants.isRequest(request)) response.setHeader("WWW-Authenticate", "Bearer resource_metadata=\"" + assistants.issuer() + "/.well-known/oauth-protected-resource/mcp\"");
                    new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED).commence(request, response, problem);
                }))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    /** Signing in is done by Accounts. This stops Spring Boot from creating a default user. */
    @Bean
    AuthenticationManager authenticationManager() {
        return authentication -> {
            throw new UnsupportedOperationException();
        };
    }
}
