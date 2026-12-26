package com.modulyard.platform.internal.access;

import com.modulyard.platform.Kit;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class KitFile {

    @Bean
    Kit kit(JsonMapper json, @org.springframework.beans.factory.annotation.Value("${modulyard.kit-file:kit.json}") String name) throws IOException {
        var file = new ClassPathResource(name);
        if (!file.exists()) return Kit.NONE;
        try (var content = file.getInputStream()) {
            return json.readValue(content, Kit.class);
        }
    }
}
