package com.modulyard.platform.internal.access;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Connecting one's own AI assistant. What is under /api/open is spoken by the assistant, the rest by the person. */
@RestController
class AssistantController {

    record Mine(String address, List<Assistants.View> assistants) {}

    private final Assistants assistants;
    private final RateLimit limit;

    AssistantController(Assistants assistants, RateLimit limit) {
        this.assistants = assistants;
        this.limit = limit;
    }

    @GetMapping({"/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/mcp"})
    Map<String, Object> resource() { return assistants.aboutResource(); }

    @GetMapping("/.well-known/oauth-authorization-server")
    Map<String, Object> signIn() { return assistants.aboutSignIn(); }

    @PostMapping("/api/open/assistants/register")
    ResponseEntity<Map<String, Object>> register(@RequestBody JsonNode body, HttpServletRequest request) {
        limit.use("assistant register", request.getRemoteAddr());
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(assistants.register(body));
    }

    @PostMapping(path = "/api/open/assistants/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<Assistants.Tokens> token(@RequestParam Map<String, String> given, HttpServletRequest request) {
        limit.use("assistant token", request.getRemoteAddr(), 300, 600_000);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assistants.exchange(given));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> no(Assistants.No e) { return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(Map.of("error", e.getMessage())); }

    @GetMapping("/api/assistants")
    Mine mine() { return new Mine(assistants.resource(), assistants.list()); }

    @PostMapping("/api/assistants/question")
    Assistants.Question question(@RequestBody Assistants.Asked asked) { return assistants.question(asked); }

    @PostMapping("/api/assistants/allow")
    Map<String, String> allow(@RequestBody Assistants.Asked asked) { return Map.of("to", assistants.allow(asked)); }

    @DeleteMapping("/api/assistants/{id}")
    void remove(@PathVariable UUID id) { assistants.remove(id); }
}
