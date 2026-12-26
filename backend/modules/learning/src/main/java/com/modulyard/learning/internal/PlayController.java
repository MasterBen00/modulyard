package com.modulyard.learning.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gives a learner's browser the files of a package, and hears what the course says. Such a course is a program that somebody else wrote. So
 * it never runs as a part of this app: it gets another host name, or else the browser is told to seal it off. It has no sign-in, only the
 * long secret in its address, which opens this one package for this one learner.
 */
@RestController
@RequestMapping("/api/open/learning/play/{token}")
@CrossOrigin(origins = "*", allowedHeaders = "*", exposedHeaders = "*", methods = {RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT, RequestMethod.DELETE})
class PlayController {

    private static final int REQUESTS = 20_000;
    private static final String SEALED = "sandbox allow-scripts allow-forms allow-popups allow-modals; ";
    private static final String LIMITS = "default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval'; img-src 'self' data: blob: https:; media-src 'self' data: blob: https:; frame-src 'self' data: blob: https:; object-src 'none'; frame-ancestors *";
    private static final Map<String, String> TYPES = Map.ofEntries(Map.entry("html", "text/html"), Map.entry("htm", "text/html"), Map.entry("js", "text/javascript"), Map.entry("mjs", "text/javascript"), Map.entry("css", "text/css"),
            Map.entry("json", "application/json"), Map.entry("xml", "application/xml"), Map.entry("txt", "text/plain"), Map.entry("vtt", "text/vtt"), Map.entry("svg", "image/svg+xml"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"), Map.entry("gif", "image/gif"), Map.entry("webp", "image/webp"), Map.entry("ico", "image/x-icon"), Map.entry("mp4", "video/mp4"), Map.entry("webm", "video/webm"), Map.entry("mp3", "audio/mpeg"),
            Map.entry("m4a", "audio/mp4"), Map.entry("wav", "audio/wav"), Map.entry("ogg", "audio/ogg"), Map.entry("woff", "font/woff"), Map.entry("woff2", "font/woff2"), Map.entry("ttf", "font/ttf"), Map.entry("otf", "font/otf"),
            Map.entry("wasm", "application/wasm"), Map.entry("pdf", "application/pdf"));
    private static final Map<String, String> CHILDREN = Map.of("cmi.core._children", "student_id,student_name,lesson_location,credit,lesson_status,entry,score,total_time,lesson_mode,exit,session_time", "cmi.core.score._children", "raw,min,max",
            "cmi.score._children", "scaled,raw,min,max", "cmi.objectives._children", "id,score,status,success_status,completion_status,description", "cmi.interactions._children", "id,type,objectives,timestamp,time,correct_responses,weighting,student_response,learner_response,result,latency,description",
            "cmi.student_data._children", "mastery_score,max_time_allowed,time_limit_action");

    private final TransactionTemplate transaction;
    private final Settings settings;
    private final Packages packages;
    private final Throttle throttle;
    private final JsonMapper json;
    private final String script;

    PlayController(TransactionTemplate transaction, Settings settings, Packages packages, Throttle throttle, JsonMapper json) throws IOException {
        this.transaction = transaction;
        this.settings = settings;
        this.packages = packages;
        this.throttle = throttle;
        this.json = json;
        this.script = new ClassPathResource("learning/play.js").getContentAsString(StandardCharsets.UTF_8);
    }

    private <T> T inside(String token, HttpServletRequest request, Function<Packages.Play, T> work) {
        throttle.use("learning play", request.getRemoteAddr(), REQUESTS);
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return transaction.execute(s -> {
                if (settings.off()) throw Problem.notFound();
                return work.apply(packages.play(token));
            });
        }
    }

    private static <T> ResponseEntity<T> answer(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Experience-API-Version", "1.0.3").body(body); }

    // ---- files

    private record Found(Packages.Play play, Zip.Entry entry, String script) {}

    @GetMapping("/x/**")
    ResponseEntity<StreamingResponseBody> file(@PathVariable String token, HttpServletRequest request) {
        var address = request.getRequestURI();
        var path = Zip.path(URLDecoder.decode(address.substring(address.indexOf("/x/") + 3).replace("+", "%2B"), StandardCharsets.UTF_8));
        if (path == null) throw Problem.notFound();
        var type = TYPES.getOrDefault(path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT), "application/octet-stream");
        boolean page = type.equals("text/html");
        var found = inside(token, request, p -> new Found(p, packages.entry(p, path), page && !p.standard().equals("XAPI") ? script(token, p, path) : null));
        var company = Tokens.company(token);
        var bytes = found.script() == null ? null : found.script().getBytes(StandardCharsets.US_ASCII);
        var answer = ResponseEntity.ok().contentType(MediaType.parseMediaType(type)).cacheControl(page ? CacheControl.noStore() : CacheControl.maxAge(Duration.ofHours(12)).cachePrivate())
                .header("Content-Security-Policy", (sealed(request) ? SEALED : "") + LIMITS).header("X-Content-Type-Options", "nosniff").header("X-Robots-Tag", "noindex").header("Referrer-Policy", "no-referrer").header("X-Frame-Options", "ALLOWALL");
        if (bytes == null) answer.contentLength(found.entry().size());
        return answer.body(out -> {
            try (var ignored = Actor.enter(Actor.system(company)); var in = packages.content(found.play(), found.entry())) {
                if (bytes != null) {
                    var start = in.readNBytes(20_000);
                    int at = head(start);
                    out.write(start, 0, at);
                    out.write(bytes);
                    out.write(start, at, start.length - at);
                }
                in.transferTo(out);
            }
        });
    }

    /** On its own host name nobody signs in. When a browser is signed in there all the same, the package is sealed like anywhere else. */
    private boolean sealed(HttpServletRequest request) { return !packages.apart(request.getServerName()) || request.getCookies() != null; }

    /** Right behind the opening of the head, before any script of the course. */
    static int head(byte[] page) {
        var text = new String(page, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        for (var tag : List.of("<head", "<html", "<!doctype")) {
            int at = text.indexOf(tag);
            if (tag.equals("<head") && at >= 0 && text.startsWith("<header", at)) at = -1;
            int end = at < 0 ? -1 : text.indexOf('>', at);
            if (end >= 0) return end + 1;
        }
        return 0;
    }

    private String script(String token, Packages.Play p, String page) {
        var data = json.writeValueAsString(Map.of("old", p.standard().equals("SCORM_12"), "values", packages.values(p, page), "children", CHILDREN, "send", "/api/open/learning/play/" + token + "/said"));
        // Only plain letters, so it fits a page in any encoding, and nothing a learner is called can end the script.
        var safe = new StringBuilder();
        for (char c : data.toCharArray()) {
            if (c < 127 && c != '<' && c != '>' && c != '&') safe.append(c);
            else safe.append(String.format("\\u%04x", (int) c));
        }
        return "<script>" + script.replace("__DATA__", safe) + "</script>";
    }

    // ---- SCORM

    @PostMapping("/said")
    ResponseEntity<Void> said(@PathVariable String token, HttpServletRequest request) throws IOException {
        Map<String, String> values = read(body(request), new TypeReference<>() {});
        inside(token, request, p -> {
            if (p.standard().equals("XAPI")) throw Problem.notFound();
            packages.said(p, values);
            return null;
        });
        return answer(null);
    }

    private static String body(HttpServletRequest request) throws IOException {
        var bytes = request.getInputStream().readNBytes(Packages.MOST_DATA + 1);
        if (bytes.length > Packages.MOST_DATA) throw Problem.invalid("This is too much at once.");
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private <T> T read(String text, TypeReference<T> type) {
        try {
            var value = json.readValue(text, type);
            if (value != null) return value;
        } catch (tools.jackson.core.JacksonException e) { /* said below */ }
        throw Problem.invalid("This cannot be read.");
    }

    // ---- the small part of xAPI that courses need to go on where somebody stopped, and to say that they are finished

    @GetMapping("/xapi/about")
    ResponseEntity<Map<String, List<String>>> about(@PathVariable String token) { return answer(Map.of("version", List.of("1.0.3"))); }

    @RequestMapping(path = "/xapi/statements", method = {RequestMethod.POST, RequestMethod.PUT})
    ResponseEntity<List<String>> statements(@PathVariable String token, @RequestParam(required = false) String statementId, HttpServletRequest request) throws IOException {
        JsonNode sent = read(body(request), new TypeReference<>() {});
        var all = new ArrayList<JsonNode>();
        if (sent.isArray()) sent.forEach(all::add); else all.add(sent);
        if (all.size() > 500) throw Problem.invalid("This is too much at once.");
        return answer(inside(token, request, p -> {
            all.forEach(s -> packages.statement(p, s));
            return all.stream().map(s -> statementId != null ? statementId : s.path("id").asString(UUID.randomUUID().toString())).toList();
        }));
    }

    /** What was said before is not told again. */
    @GetMapping("/xapi/statements")
    ResponseEntity<Map<String, Object>> statements(@PathVariable String token, HttpServletRequest request) {
        return answer(inside(token, request, p -> {
            var none = new HashMap<String, Object>();
            none.put("statements", List.of());
            none.put("more", "");
            return none;
        }));
    }

    private static String key(String kind, String id) {
        if (id == null || id.length() > 200) throw Problem.invalid("This name is too long.");
        return kind + ":" + id;
    }

    @GetMapping("/xapi/activities/{kind:state|profile}")
    ResponseEntity<byte[]> state(@PathVariable String token, @PathVariable String kind, @RequestParam(required = false) String stateId, @RequestParam(required = false) String profileId, HttpServletRequest request) {
        var id = stateId == null ? profileId : stateId;
        var text = id == null ? null : inside(token, request, p -> packages.kept(p, key(kind, id)));
        if (text == null) return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore()).header("X-Experience-API-Version", "1.0.3").build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Experience-API-Version", "1.0.3").header("X-Content-Type-Options", "nosniff").contentType(MediaType.APPLICATION_OCTET_STREAM).body(text.getBytes(StandardCharsets.UTF_8));
    }

    @RequestMapping(path = "/xapi/activities/{kind:state|profile}", method = {RequestMethod.POST, RequestMethod.PUT})
    ResponseEntity<Void> keep(@PathVariable String token, @PathVariable String kind, @RequestParam(required = false) String stateId, @RequestParam(required = false) String profileId, HttpServletRequest request) throws IOException {
        var text = body(request).replace("\0", "");
        inside(token, request, p -> { packages.keep(p, key(kind, stateId == null ? profileId : stateId), text); return null; });
        return ResponseEntity.noContent().header("X-Experience-API-Version", "1.0.3").build();
    }

    @DeleteMapping("/xapi/activities/{kind:state|profile}")
    ResponseEntity<Void> forget(@PathVariable String token, @PathVariable String kind, @RequestParam(required = false) String stateId, @RequestParam(required = false) String profileId, HttpServletRequest request) {
        inside(token, request, p -> { packages.keep(p, key(kind, stateId == null ? profileId : stateId), null); return null; });
        return ResponseEntity.noContent().header("X-Experience-API-Version", "1.0.3").build();
    }
}
