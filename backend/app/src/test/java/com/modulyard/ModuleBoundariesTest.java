package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModuleBoundariesTest {

    @Test
    void modulesUseOnlyEachOthersPublicCode() {
        var modules = ApplicationModules.of(ModulyardApplication.class);

        // Without this, the check would also pass if it found no modules at all.
        assertThat(modules.getModuleByName("platform")).isPresent();
        modules.verify();
    }

    /** jOOQ stops with an error when two rows answer such a question, and two of something often do exist. */
    @Test
    void askingWhetherSomethingExistsReadsOneRow() throws IOException {
        var asks = Pattern.compile("fetch(?:One|Optional)\\(\"SELECT (?:1|true) (?:[^\"\\n]*)\"\\s*,");
        var wrong = new ArrayList<String>();
        try (var files = Files.walk(Path.of(".."))) {
            for (var file : files.filter(f -> f.toString().endsWith(".java") && f.toString().replace('\\', '/').contains("src/main/java")).toList()) {
                asks.matcher(Files.readString(file)).results().map(java.util.regex.MatchResult::group)
                        .filter(sql -> !sql.contains("LIMIT 1") && !sql.contains("FOR UPDATE") && !sql.contains("FOR SHARE")).forEach(sql -> wrong.add(file.getFileName() + ": " + sql));
            }
        }
        assertThat(wrong).as("Add LIMIT 1 to these questions").isEmpty();
    }
}
