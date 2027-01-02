package com.modulyard;

import static com.modulyard.Fill.add;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class FirstStepsTest extends IntegrationTest {

    @Test
    void aStepIsDoneWithItsFirstRecordAndOnlyInThatCompany() {
        var other = signUp("Has contacts");
        add(other, "contacts.contact", Map.of("name", "Rahim", "kind", "PERSON"));
        var owner = signUp("New here");
        var path = "/api/first-steps?types=contacts.contact,organisation.branch";
        var before = owner.get(path).ok().body();
        assertThat(before.get("begun")).isEmpty();
        assertThat(before.get("hidden").asBoolean()).isFalse();
        assertThat(before.get("people").asBoolean()).isFalse();
        add(owner, "contacts.contact", Map.of("name", "Karim", "kind", "PERSON"));
        assertThat(owner.get(path).ok().body().get("begun").toString()).isEqualTo("[\"contacts.contact\"]");

        var staff = addMember(owner, "Staff");
        assertThat(owner.get(path).ok().body().get("people").asBoolean()).isTrue();
        staff.get(path).is(403);
        staff.post("/api/first-steps/hide", Map.of("hidden", true)).is(403);
        owner.post("/api/first-steps/hide", Map.of("hidden", true)).ok();
        assertThat(owner.get(path).ok().body().get("hidden").asBoolean()).isTrue();
        assertThat(other.get(path).ok().body().get("hidden").asBoolean()).isFalse();
        owner.get("/api/first-steps?types=contacts.nothing").is(404);
    }

    /** A kind of record that every new company gets by itself would look done at once. */
    @Test
    void aNewCompanyHasDoneNoneOfTheStepsOfTheModules() throws Exception {
        var types = new TreeSet<String>();
        try (var files = Files.walk(Path.of("../../web/src/modules"), 2)) {
            for (var file : files.filter(f -> f.endsWith("index.ts")).toList()) {
                var steps = Pattern.compile("firstSteps: \\[(.*?)\\n  ]", Pattern.DOTALL).matcher(Files.readString(file));
                if (steps.find()) Pattern.compile("type: '([a-z_.]+)'").matcher(steps.group(1)).results().forEach(m -> types.add(m.group(1)));
            }
        }
        assertThat(types).as("an app may have only a few modules").isNotEmpty();
        var owner = signUp("Empty");
        var known = new TreeSet<String>();
        owner.get("/api/records").ok().body().forEach(t -> { if (t.get("canCreate").asBoolean()) known.add(t.get("key").asString()); });
        assertThat(known).containsAll(types);
        assertThat(owner.get("/api/first-steps?types=" + types.stream().collect(Collectors.joining(","))).ok().body().get("begun")).isEmpty();
    }
}
