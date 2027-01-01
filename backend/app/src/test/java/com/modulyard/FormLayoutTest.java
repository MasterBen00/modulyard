package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class FormLayoutTest extends IntegrationTest {

    private static JsonNode layout(Browser who) {
        return who.get("/api/records").ok().body().valueStream().filter(t -> t.get("key").asString().equals("organisation.branch")).findFirst().orElseThrow().get("layout");
    }

    @Test
    void aCompanyArrangesAForm() {
        var owner = signUp("Forms");
        var at = "/api/form-layouts/organisation.branch";
        assertThat(layout(owner).isNull()).isTrue();
        owner.put(at, List.of(Map.of("heading", " Where "), Map.of("field", "name", "wide", true), Map.of("field", "name"), Map.of("field", "gone"))).ok();
        assertThat(layout(owner)).hasSize(2);
        assertThat(layout(owner).get(0).get("heading").asString()).isEqualTo("Where");
        assertThat(layout(owner).get(1).get("wide").asBoolean()).isTrue();
        // A field that has to be filled in cannot disappear.
        owner.put(at, List.of(Map.of("field", "name", "hidden", true))).is(422);
        owner.put(at, List.of(Map.of("heading", " "))).is(422);
        // Too many parts are refused, and the form stays as it was.
        owner.put(at, java.util.Collections.nCopies(501, Map.of("heading", "More"))).is(422);
        assertThat(layout(owner)).hasSize(2);
        addMember(owner, "Staff").put(at, List.of()).is(403);
        assertThat(layout(signUp("Others")).isNull()).isTrue();
        owner.delete(at).ok();
        assertThat(layout(owner).isNull()).isTrue();
    }
}
