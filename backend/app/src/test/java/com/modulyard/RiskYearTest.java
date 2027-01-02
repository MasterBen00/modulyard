package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Today;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** Duties over a year: one each week, one on the last day of each month, and one ten days after it was done. None is forgotten and none comes twice. */
class RiskYearTest extends IntegrationTest {

    @Test
    void everyDutyComesOnItsDay() throws Exception {
        var owner = signUp("A year of duties");
        var me = owner.me().get("userId").asString();
        var first = LocalDate.of(2025, 1, 1);
        String week, month, after;
        try (var ignored = Today.pretend(first)) {
            week = Fill.add(owner, "risk.duty", duty(me, "Test the alarm", 1, "WEEK", "2025-01-02", "FIXED"));
            month = Fill.add(owner, "risk.duty", duty(me, "Month end", 1, "MONTH", "2025-01-31", "FIXED"));
            after = Fill.add(owner, "risk.duty", duty(me, "Clean the filter", 10, "DAY", "2025-01-01", "DONE"));
        }
        var random = new Random(7);
        var weeks = new TreeSet<String>();
        var months = new TreeSet<String>();
        var filters = new TreeSet<String>();
        var next = new LocalDate[] {first};
        var open = new HashMap<String, Integer>();
        Mornings.live(owner, first, LocalDate.of(2025, 12, 31), 3, day -> {
            for (var d = LocalDate.of(2025, 1, 2); !d.isAfter(day); d = d.plusWeeks(1)) weeks.add(d.toString());
            for (var d = LocalDate.of(2025, 1, 31); !d.isAfter(day); d = d.plusDays(1).plusMonths(1).minusDays(1)) months.add(d.toString());
            if (next[0] != null && !next[0].isAfter(day)) {
                filters.add(next[0].toString());
                next[0] = null;
            }
            assertThat(due(week)).containsExactlyElementsOf(weeks);
            assertThat(due(month)).containsExactlyElementsOf(months);
            assertThat(due(after)).containsExactlyElementsOf(filters);
            for (var duty : new String[] {week, month, after}) for (var task : everything().sql("SELECT id::text FROM risk.task WHERE duty_id = ?::uuid AND state = 'OPEN'").param(duty).query(String.class).list()) {
                if (random.nextInt(100) >= 40) continue;
                owner.post("/api/risk/tasks/" + task + "/finish", Map.of("text", "Done")).ok();
                open.merge(duty, 1, Integer::sum);
                if (duty.equals(after)) next[0] = day.plusDays(10);
            }
            for (var duty : new String[] {week, month, after}) assertThat(everything().sql("SELECT count(*) FROM risk.task WHERE duty_id = ?::uuid AND state = 'DONE'").param(duty).query(Integer.class).single()).isEqualTo(open.getOrDefault(duty, 0));
        });
        assertThat(weeks).hasSize(52);
        assertThat(months).hasSize(12);
    }

    private static Map<String, Object> duty(String person, String name, int every, String unit, String start, String from) {
        return Map.of("name", name, "assigneeId", person, "every", every, "everyUnit", unit, "startOn", start, "countFrom", from, "daysBefore", 0, "proofNeeded", false);
    }

    private static java.util.List<String> due(String duty) { return everything().sql("SELECT due_on::text FROM risk.task WHERE duty_id = ?::uuid ORDER BY due_on").param(duty).query(String.class).list(); }
}
