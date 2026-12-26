package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.RecordType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Keeps web/src/core/records/names.ts the same as the record types, so a screen that uses a field that is gone does not compile. */
class WebTypesTest extends IntegrationTest {

    private static final Path FILE = Path.of("../../web/src/core/records/names.ts");

    @Autowired List<RecordType> types;

    private static String kind(Field f) {
        return switch (f.kind()) {
            case WHOLE_NUMBER -> "number";
            case YES_NO -> "boolean";
            case TAGS -> "string[]";
            case CHOICE -> f.choices().stream().map(c -> "'" + c.value() + "'").collect(Collectors.joining(" | "));
            case LINES -> "(LineId & { " + fields(f.lines()) + " })[]";
            // Amounts and dates are text, so nothing is rounded on the way.
            default -> "string";
        };
    }

    private static String fields(List<Field> fields) {
        return fields.stream().map(f -> f.name() + ": " + kind(f) + (f.kind() == Field.Kind.LINES || f.kind() == Field.Kind.YES_NO ? "" : " | null")).collect(Collectors.joining("; "));
    }

    @Test
    void theWebAppKnowsEveryField() throws Exception {
        var text = new StringBuilder("""
                // Written by WebTypesTest when the backend tests run. Change the record types in Java instead.
                interface LineId { id: string }
                export interface RecordNames {
                """);
        types.stream().filter(t -> Files.exists(Path.of("../../web/src/modules", t.key().split("[.]")[0]))).sorted(Comparator.comparing(RecordType::key))
                .forEach(t -> text.append("  '").append(t.key()).append("': { ").append(fields(t.fields())).append(" }\n"));
        var wanted = text.append("}\n").toString();
        var now = Files.exists(FILE) ? Files.readString(FILE).replace("\r\n", "\n") : "";
        if (now.equals(wanted)) return;
        assertThat(System.getenv("CI")).as("names.ts is out of date. Run: node dev.mjs types").isNull();
        Files.writeString(FILE, wanted);
        assertThat(Arrays.asList(Files.readString(FILE).split("\n"))).isNotEmpty();
    }
}
