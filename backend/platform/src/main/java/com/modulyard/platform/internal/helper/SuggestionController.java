package com.modulyard.platform.internal.helper;

import com.modulyard.platform.Actor;
import com.modulyard.platform.internal.access.PlatformModule;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What the person's own assistants suggest. Only the person decides, here in the app. */
@RestController
@RequestMapping("/api/assistants/suggestions")
class SuggestionController {

    private final Helper helper;

    SuggestionController(Helper helper) { this.helper = helper; }

    private static UUID person() {
        Actor.current().require(PlatformModule.USE_ASSISTANTS);
        return Actor.current().userId();
    }

    @GetMapping
    List<Helper.OwnSuggestion> all() { return helper.ownSuggestions(person()); }

    @PostMapping("/{id}/accept")
    Helper.Done accept(@PathVariable UUID id) { return helper.accept(person(), id); }

    @PostMapping("/{id}/refuse")
    void refuse(@PathVariable UUID id) { helper.refuse(person(), id); }
}
