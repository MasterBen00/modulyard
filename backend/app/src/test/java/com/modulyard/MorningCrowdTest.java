package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** A whole company opens its first page at nine. */
class MorningCrowdTest extends IntegrationTest {

    @Test
    void everybodyGetsTheirOwnCompanysMorning() throws Exception {
        var companies = new ArrayList<Browser>();
        for (var name : new String[] {"Early", "Late"}) {
            var owner = signUp(name);
            Fill.add(owner, "catalogue.item", Map.of("name", name + " thing without a price", "kind", "SERVICE", "state", "ACTIVE",
                    "unitId", Fill.add(owner, "catalogue.unit", Map.of("name", "Visit", "symbol", "v"))));
            companies.add(owner);
        }
        var alone = new ArrayList<String>();
        for (var c : companies) alone.add(c.get("/api/health-check").ok().body().toString());
        assertThat(alone.get(0)).isNotEqualTo(alone.get(1));
        try (var people = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = new ArrayList<Future<String>>();
            for (int i = 0; i < 60; i++) {
                var who = companies.get(i % 2);
                answers.add(people.submit(() -> who.get("/api/health-check").ok().body().toString()));
            }
            for (int i = 0; i < 60; i++) assertThat(answers.get(i).get()).isEqualTo(alone.get(i % 2));
        }
    }
}
