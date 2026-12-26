package com.modulyard.platform.internal.access;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
@RequestMapping("/api/api-keys")
class ApiKeyController {

    record NewKey(@NotBlank(message = "Enter a name.") @Size(max = 80, message = "Use at most 80 characters.") String name,
            @NotNull(message = "Choose a role.") UUID roleId, @Min(1) @Max(3650) Integer days) {}

    private final ApiKeys keys;

    ApiKeyController(ApiKeys keys) {
        this.keys = keys;
    }

    @GetMapping
    List<ApiKeys.View> list() {
        return keys.list();
    }

    @PostMapping
    Map<String, String> create(@Valid @RequestBody NewKey body) {
        return Map.of("key", keys.create(body.name(), body.roleId(), body.days()));
    }

    @DeleteMapping("/{id}")
    void remove(@PathVariable UUID id) {
        keys.remove(id);
    }
}
