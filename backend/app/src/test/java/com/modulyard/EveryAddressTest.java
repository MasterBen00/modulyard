package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Calls every address of the app as somebody who may not use it. A new address that forgets to check the rights fails here. */
class EveryAddressTest extends IntegrationTest {

    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping routes;

    record Address(String method, String path, HandlerMethod handler) {
        @Override public String toString() { return method + " " + path; }
    }

    private List<Address> addresses() {
        var all = new TreeMap<String, Address>();
        routes.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getName().startsWith("com.modulyard.")) return;
            for (var path : info.getPatternValues()) for (var method : info.getMethodsCondition().getMethods()) {
                var a = new Address(method.name(), path, handler);
                all.put(a.toString(), a);
            }
        });
        return List.copyOf(all.values());
    }

    /** Open to everybody, signed in or not. Each checks its own key. */
    private static final List<String> OPEN = List.of("/api/open", "/s/", "/o/", "/api/auth", "/api/scim", "/api/system/status", "/.well-known/oauth-");

    /**
     * What everybody in a company may call without any right. Each gives or changes only the person's own things, shows only what the person's rights allow,
     * or tells what every colleague knows. Adding an address here needs a good reason.
     */
    private static final Set<String> FOR_EVERYBODY = Set.of(
            "DELETE /api/account/devices/{id}", "DELETE /api/crm/calendar", "DELETE /api/m/helpdesk/chats", "DELETE /api/own-calendar", "DELETE /api/projects/timer", "DELETE /api/push/{id}",
            "GET /api/account/devices", "GET /api/account/passkeys", "GET /api/accounting/months/{month}/steps", "GET /api/accounting/settings", "GET /api/chat/make", "GET /api/chat/translate",
            "GET /api/company/modules", "GET /api/dashboards", "GET /api/documents/policies", "GET /api/figure-alerts", "GET /api/figure-review", "GET /api/figures", "GET /api/figures/targets", "GET /api/goals",
            "GET /api/health-check", "GET /api/hr/team", "GET /api/m/documents/templates/gaps", "GET /api/m/documents/{document}/suggestions", "GET /api/m/helpdesk/staff", "GET /api/m/helpdesk/staff/articles",
            "GET /api/m/helpdesk/visits/mine", "GET /api/m/learning/marking", "GET /api/m/learning/question-drafts", "GET /api/map", "GET /api/morning", "GET /api/morning/focus", "GET /api/move-in",
            "GET /api/my-approvals", "GET /api/my-stand-in", "GET /api/my-tasks", "GET /api/notifications", "GET /api/notifications/emails", "GET /api/notifications/push", "GET /api/own-calendar", "GET /api/push",
            "GET /api/records", "GET /api/records/openapi.json", "GET /api/report-emails", "GET /api/report-emails/people", "GET /api/reports", "GET /api/risk/phone", "GET /api/sales/builds", "GET /api/saved-reports",
            "GET /api/undo", "POST /api/account/devices/end-others", "POST /api/bookings/calendar-feed/revoke", "POST /api/notifications/read", "POST /api/own-calendar/now", "POST /api/search",
            "PUT /api/notifications/emails", "PUT /api/notifications/push");

    @Test
    void withoutARightNothingAnswersAndNothingBreaks() {
        var owner = signUp("Every address");
        owner.post("/api/roles", Map.of("name", "Nothing", "permissions", Map.of())).ok();
        var member = addMember(owner, "Nothing");
        var stranger = new Browser();
        var broken = new ArrayList<String>();
        int refused = 0;
        for (var a : addresses()) {
            // The last one stays open as long as the page does.
            if (OPEN.stream().anyMatch(a.path()::startsWith) || a.path().equals("/api/chat/live")) continue;
            Object body = null;
            for (var p : a.handler().getMethodParameters()) if (p.hasParameterAnnotation(RequestBody.class)) body = sample(p.getGenericParameterType(), null, 0);
            int nobody = stranger.send(a.method(), filled(a), body).status(), status = member.send(a.method(), filled(a), body).status();
            if (nobody != 401) broken.add(a + " answers " + nobody + " to somebody who is not signed in");
            if (status >= 500) broken.add(a + " breaks with " + status);
            if (status < 300 && !FOR_EVERYBODY.contains(a.toString())) broken.add(a + " answers " + status + " to somebody without any right");
            if (status == 403 || status == 404) refused++;
        }
        assertThat(broken).isEmpty();
        // Otherwise the calls are made wrong and prove nothing.
        assertThat(refused).isGreaterThan(1300);
    }

    /** The owner may do everything, but these records are not there, and the values make little sense. The answer has to say so. */
    @Test
    void whatIsNotThereIsNoErrorOfTheServer() {
        var owner = signUp("Nothing there");
        var broken = new ArrayList<String>();
        for (var a : addresses()) {
            // Signing out would end the work here.
            if (OPEN.stream().anyMatch(a.path()::startsWith) || a.path().equals("/api/chat/live")) continue;
            Object body = null;
            for (var p : a.handler().getMethodParameters()) if (p.hasParameterAnnotation(RequestBody.class)) body = sample(p.getGenericParameterType(), null, 0);
            var answer = owner.send(a.method(), filled(a), body);
            // 503: a service that the tests leave out.
            if (answer.status() >= 500 && answer.status() != 503) broken.add(a + " breaks with " + answer.status());
        }
        assertThat(broken).isEmpty();
    }

    /** One value after the other is missing, far too long or far too large. The answer has to say what is wrong. */
    @Test
    void aWrongValueIsNoErrorOfTheServer() {
        var owner = signUp("Odd values");
        var broken = new ArrayList<String>();
        int asked = 0;
        for (var a : addresses()) {
            if (OPEN.stream().anyMatch(a.path()::startsWith) || a.path().equals("/api/chat/live")) continue;
            for (var p : a.handler().getMethodParameters()) {
                if (!p.hasParameterAnnotation(RequestBody.class)) continue;
                for (var body : odd(sample(p.getGenericParameterType(), null, 0))) {
                    asked++;
                    int status = owner.send(a.method(), filled(a), body).status();
                    if (status >= 500 && status != 503) broken.add(a + " breaks with " + status + " for " + String.valueOf(body).replaceAll("x{9,}", "xxx").replaceAll("9{9,}", "999"));
                }
            }
        }
        if (!broken.isEmpty()) try { java.nio.file.Files.write(java.nio.file.Path.of("target/broken.txt"), broken); } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        assertThat(broken).isEmpty();
        assertThat(asked).isGreaterThan(3000);
    }

    /** The same body again and again, each time with one value changed. */
    private static List<Object> odd(Object body) {
        var all = new ArrayList<Object>();
        if (body instanceof Map<?, ?> parts) {
            all.add(Map.of());
            parts.forEach((name, value) -> {
                var others = new ArrayList<Object>();
                others.add(null);
                if (value instanceof String s && s.equals("Something")) others.addAll(List.of("", "x".repeat(30_000), "\0"));
                else if (value instanceof Number || "1".equals(value)) others.addAll(List.of(-1, Integer.MAX_VALUE, "1E+40"));
                else if (value instanceof String s && s.startsWith("2027-01-04")) others.add(s.replace("2027", "9999"));
                else if (value instanceof Collection<?> c) { others.add(List.of()); others.add(java.util.Collections.singletonList(null)); c.stream().limit(1).forEach(x -> odd(x).forEach(y -> others.add(java.util.Collections.singletonList(y)))); }
                else if (value instanceof Map<?, ?> m && !m.isEmpty()) others.addAll(odd(m));
                for (var other : others) {
                    var next = new LinkedHashMap<Object, Object>(parts);
                    next.put(name, other);
                    all.add(next);
                }
            });
        } else if (body instanceof Collection<?> c) {
            all.add(java.util.Collections.singletonList(null));
            c.stream().limit(1).forEach(x -> odd(x).forEach(y -> all.add(List.of(y))));
        }
        return all;
    }

    @Test
    void openAddressesDoNotBreakOnWrongKeys() {
        var visitor = new Browser();
        var broken = new ArrayList<String>();
        for (var a : addresses()) {
            if (OPEN.stream().noneMatch(a.path()::startsWith)) continue;
            Object body = null;
            for (var p : a.handler().getMethodParameters()) if (p.hasParameterAnnotation(RequestBody.class)) body = sample(p.getGenericParameterType(), null, 0);
            for (var key : List.of("A".repeat(32), "%27%20OR%201%3D1%20--", "01900000-0000-7000-8000-000000000001")) {
                int status = visitor.send(a.method(), a.path().replaceAll("\\{[^}]+}", key), body).status();
                if (status >= 500 && status != 503) broken.add(a + " breaks with " + status + " for " + key);
            }
        }
        assertThat(broken).isEmpty();
    }

    /** The address with an id that nobody has, and with every question it needs. */
    private static String filled(Address a) {
        var path = a.path().replaceAll("\\{type[^}]*}", "contacts.contact");
        var ask = new StringBuilder();
        for (var p : a.handler().getMethodParameters()) {
            var q = p.getParameterAnnotation(RequestParam.class);
            p.initParameterNameDiscovery(new org.springframework.core.DefaultParameterNameDiscoverer());
            if (q != null && q.required() && q.defaultValue().equals(org.springframework.web.bind.annotation.ValueConstants.DEFAULT_NONE) && p.getParameterType() != Optional.class)
                ask.append(ask.isEmpty() ? "?" : "&").append(q.value().isEmpty() ? p.getParameterName() : q.value()).append("=").append(plain(p.getGenericParameterType()));
            var v = p.getParameterAnnotation(org.springframework.web.bind.annotation.PathVariable.class);
            if (v != null) path = path.replaceAll("\\{" + (v.value().isEmpty() ? p.getParameterName() : v.value()) + "(:[^}]*)?}", plain(p.getGenericParameterType()));
        }
        return path + ask;
    }

    private static String plain(Type type) {
        var s = sample(type, null, 0);
        return java.net.URLEncoder.encode(String.valueOf(s instanceof Collection<?> c && !c.isEmpty() ? c.iterator().next() : s), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Something this type accepts. */
    private static Object sample(Type type, AnnotatedElement at, int deep) {
        if (type instanceof ParameterizedType p) {
            var raw = (Class<?>) p.getRawType();
            if (Collection.class.isAssignableFrom(raw)) return deep > 4 ? List.of() : List.of(sample(p.getActualTypeArguments()[0], null, deep + 1));
            if (Map.class.isAssignableFrom(raw)) return Map.of();
            return raw == Optional.class ? sample(p.getActualTypeArguments()[0], at, deep) : null;
        }
        if (!(type instanceof Class<?> c)) return null;
        if (c.isRecord()) {
            var parts = new LinkedHashMap<String, Object>();
            if (deep < 5) for (RecordComponent part : c.getRecordComponents()) {
                var name = part.getAnnotation(com.fasterxml.jackson.annotation.JsonProperty.class);
                parts.put(name != null && !name.value().isEmpty() ? name.value() : part.getName(), sample(part.getGenericType(), part.getAccessor(), deep + 1));
            }
            return parts;
        }
        if (c.isEnum()) return ((Enum<?>) c.getEnumConstants()[0]).name();
        if (c.isArray()) return c == byte[].class ? "AAAA" : List.of();
        if (c == boolean.class || c == Boolean.class) return true;
        if (c == int.class || c == Integer.class || c == long.class || c == Long.class || c == short.class) return 1;
        if (c == double.class || c == Double.class) return 1.5;
        if (c == BigDecimal.class) return "1";
        if (c == UUID.class) return UUID.fromString("01900000-0000-7000-8000-000000000001").toString();
        if (c == java.time.LocalDate.class) return "2027-01-04";
        if (c == java.time.LocalTime.class) return "09:00";
        if (c == java.time.LocalDateTime.class) return "2027-01-04T09:00:00";
        if (c == java.time.YearMonth.class) return "2027-01";
        if (c == java.time.DayOfWeek.class) return "MONDAY";
        if (c == java.time.OffsetDateTime.class || c == java.time.Instant.class || c == java.time.ZonedDateTime.class) return "2027-01-04T09:00:00Z";
        if (c != String.class) return Map.of();
        if (at != null && at.isAnnotationPresent(jakarta.validation.constraints.Email.class)) return "somebody@example.test";
        return "Something";
    }
}
