package com.modulyard.platform.internal.trials;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/trials")
class TrialController {

    record Ask(String name) {}

    private final Trials trials;

    TrialController(Trials trials) { this.trials = trials; }

    @GetMapping
    List<Trials.Copy> all() { return trials.all(); }

    @PostMapping
    Map<String, UUID> make(@RequestBody Ask ask) { return Map.of("id", trials.make(ask.name())); }

    @DeleteMapping("/{id}")
    void remove(@PathVariable UUID id) { trials.remove(id); }

    @GetMapping("/{id}/compare")
    List<Trials.Line> compare(@PathVariable UUID id, @RequestParam LocalDate from, @RequestParam LocalDate to) { return trials.compare(id, from, to); }
}
