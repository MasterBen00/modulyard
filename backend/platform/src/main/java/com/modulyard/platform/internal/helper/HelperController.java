package com.modulyard.platform.internal.helper;

import com.modulyard.platform.Actor;
import com.modulyard.platform.internal.access.PlatformModule;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/helper")
class HelperController {

    /** @param talk null starts a new conversation; @param type and id the record that is open, or null */
    record Ask(UUID talk, String text, String type, UUID id) {}
    /** @param ready whether a service is connected */
    record Overview(boolean ready, List<Helper.Heading> talks) {}

    private final Helper helper;

    HelperController(Helper helper) { this.helper = helper; }

    private static UUID person() {
        Actor.current().require(PlatformModule.USE_HELPER);
        return Actor.current().userId();
    }

    @GetMapping
    Overview all() { return new Overview(helper.ready(), helper.talks(person())); }

    /** What it cost this month. For those who look after the connections. */
    @GetMapping("/cost")
    Helper.Cost cost() {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        return helper.cost();
    }

    @PostMapping("/ask")
    Map<String, UUID> ask(@RequestBody Ask ask) { return Map.of("id", helper.ask(person(), ask.talk(), ask.text(), ask.type(), ask.id())); }

    @GetMapping("/talks/{id}")
    Helper.View one(@PathVariable UUID id) { return helper.view(person(), id); }

    @PostMapping("/talks/{id}/stop")
    void stop(@PathVariable UUID id) { helper.stop(person(), id); }

    @DeleteMapping("/talks/{id}")
    void delete(@PathVariable UUID id) { helper.delete(person(), id); }

    @PostMapping("/suggestions/{id}/accept")
    Helper.Done accept(@PathVariable UUID id) { return helper.accept(person(), id); }

    @PostMapping("/suggestions/{id}/refuse")
    void refuse(@PathVariable UUID id) { helper.refuse(person(), id); }
}
