package com.modulyard;

import static com.modulyard.LearningDesk.content;
import static com.modulyard.LearningDesk.page;
import static com.modulyard.LearningDesk.read;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Today;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A course that everybody must repeat each year, over two years: it comes back before the certificate ends, and nobody is without one. */
class LearningYearTest extends IntegrationTest {

    @Test
    void theYearlyCourseComesBackInTime() throws Exception {
        var owner = signUp("Two years of courses");
        var first = LocalDate.of(2025, 1, 1);
        var people = List.of(addMember(owner, "Staff"), addMember(owner, "Staff"));
        var lesson = page("Read");
        String course;
        try (var ignored = Today.pretend(first)) {
            course = new LearningDesk(owner).course("Fire safety", content(true, lesson));
            Fill.add(owner, "learning.rule", Map.of("name", "Staff", "courseId", course, "who", "ROLE", "roleId", owner.roleId("Staff"), "days", 14, "renewBefore", 30, "active", true));
        }
        var done = new LocalDate[2];
        var times = new int[2];
        Mornings.live(owner, first, LocalDate.of(2026, 12, 31), 5, day -> {
            for (int i = 0; i < 2; i++) {
                var id = people.get(i).me().get("userId").asString();
                var open = everything().sql("SELECT id::text FROM learning.enrolment WHERE course_id = ?::uuid AND user_id = ?::uuid AND state = 'ACTIVE'").params(course, id).query(String.class).list();
                // At first at once, and later in the thirty days before the certificate ends.
                boolean expected = done[i] == null || !done[i].plusYears(1).minusDays(30).isAfter(day);
                assertThat(open).as("Courses of person " + i).hasSize(expected ? 1 : 0);
                // The second person takes ten days.
                if (expected && (i == 0 || day.getDayOfMonth() > 20)) {
                    read(people.get(i), open.getFirst(), lesson);
                    done[i] = day;
                    times[i]++;
                }
                var until = everything().sql("SELECT max(expires_on)::text FROM learning.certificate WHERE course_id = ?::uuid AND user_id = ?::uuid AND state = 'VALID'").params(course, id).query(String.class).optional().orElse(null);
                if (done[i] != null) assertThat(until).isEqualTo(done[i].plusYears(1).toString());
            }
        });
        assertThat(times).containsExactly(3, 3);
    }
}
