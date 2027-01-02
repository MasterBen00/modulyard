package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** A help desk over a year: requests come in, are answered, wait for the customer, are solved and opened again, and the report counts each one once. */
class HelpdeskYearTest extends IntegrationTest {

    @Test
    void everyRequestIsCountedOnce() {
        var owner = signUp("A year of questions");
        var d = new HelpdeskDesk(owner).start();
        var random = new Random(7);
        var states = new HashMap<String, String>();
        Mornings.live(owner, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31), 5, day -> {
            states.put(d.ticket("Question of " + day, newEmail()), "NEW");
            for (var ticket : Map.copyOf(states).entrySet()) {
                if (ticket.getValue().equals("SOLVED") ? random.nextInt(100) >= 3 : random.nextInt(100) >= 40) continue;
                var then = ticket.getValue().equals("SOLVED") ? "OPEN" : random.nextBoolean() ? "SOLVED" : "WAITING";
                d.reply(ticket.getKey(), "About your question", then).ok();
                states.put(ticket.getKey(), then);
                assertThat(d.state(ticket.getKey())).isEqualTo(then);
            }
            var rows = owner.get("/api/reports/helpdesk.volume?from=2000-01-01&to=2099-01-01&by=PRIORITY").ok().body().get("result").get("rows");
            var total = rows.get(rows.size() - 1).get("values");
            int solved = (int) states.values().stream().filter("SOLVED"::equals).count();
            assertThat(total.get(1).asInt()).isEqualTo(states.size());
            assertThat(total.get(2).asInt()).isEqualTo(solved);
            assertThat(total.get(3).asInt()).isEqualTo(states.size() - solved);
        });
    }
}
