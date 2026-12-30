package com.modulyard.platform.internal.automation;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.access.Secrets;
import com.modulyard.platform.internal.automation.AutomationController.Asked;
import com.modulyard.platform.internal.automation.AutomationController.Saved;
import com.modulyard.platform.internal.automation.Automations.Settings;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** For programs with an API key, such as Zapier and n8n: they say which records they want to hear about, and stop it again. */
@RestController
@RequestMapping("/api/hooks")
class Hooks {

    /** @param when CREATED, CHANGED or SAVED for both */
    record Wish(String name, String type, String when, String address) {}

    private final AutomationController automations;
    private final DSLContext db;
    private final History history;

    Hooks(AutomationController automations, DSLContext db, History history) {
        this.automations = automations;
        this.db = db;
        this.history = history;
    }

    private static void byKey() { if (Actor.current().keyRole() == null) throw Problem.notAllowed("This is only for programs with an API key. Use automation in the settings."); }

    /** @return its number and the key that signs its messages, which is shown only now */
    @PostMapping
    @Transactional
    public Saved start(@RequestBody Wish wish, HttpServletRequest request) {
        byKey();
        if ("DAILY".equals(wish.when())) throw Problem.invalidField("when", "Use CREATED, CHANGED or SAVED.");
        var name = wish.name() == null || wish.name().isBlank() ? "Another program" : wish.name().strip();
        var saved = automations.insert(new Asked(name.substring(0, Math.min(120, name.length())), wish.type(), wish.when(), List.of(), "WEBHOOK", new Settings(null, null, null, null, null, null, null, null, wish.address(), Automations.HOOK), false, true));
        // Without its key the hook stops, see Automations.
        db.execute("UPDATE platform.automation SET api_key_id = (SELECT id FROM platform.api_key WHERE token_hash = ?) WHERE id = ?::uuid",
                Secrets.hash(request.getHeader("Authorization").substring("Bearer mk_".length())), saved.id());
        return saved;
    }

    /** Only one that a key of the same person made. */
    @DeleteMapping("/{id}")
    @Transactional
    public Map<String, Object> stop(@PathVariable UUID id) {
        byKey();
        if (db.fetchOne("SELECT 1 FROM platform.automation WHERE id = ?::uuid AND settings ->> 'label' = ? AND works_as = ?::uuid LIMIT 1", id, Automations.HOOK, Actor.current().userId()) == null) throw Problem.notFound();
        history.add("platform.automation", id, "removed");
        db.execute("DELETE FROM platform.automation WHERE id = ?::uuid", id);
        return Map.of();
    }
}
