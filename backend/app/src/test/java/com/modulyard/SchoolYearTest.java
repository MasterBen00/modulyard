package com.modulyard;

import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A school for a year: fees every month, books every term, a brother who pays less, families who pay late, and a pupil who leaves. */
class SchoolYearTest extends IntegrationTest {

    private static final class Pupil {
        String student, enrolment;
        int month, charged, billed, paid;
    }

    @Test
    void feesForAWholeYear() {
        var owner = signUp("A year at school");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var s = new SchoolDesk(owner, y.first, y.first.plusMonths(6).minusDays(1), y.first.plusYears(1).minusDays(1));
            var all = new ArrayList<Pupil>();
            for (int i = 0; i < 2; i++) {
                var p = new Pupil();
                p.student = s.student("Pupil " + i, "born", y.first.minusDays(4500 - 400 * i));
                p.enrolment = s.enrol(p.student);
                // The second child of a family pays a tenth less for the school, and the same for books.
                p.month = i == 0 ? 100 : 90;
                p.charged = 50;
                all.add(p);
            }
            y.live(day -> {
                if (y.day(1)) {
                    owner.post("/api/school/fees", with()).ok();
                    assertThat(owner.post("/api/school/fees", with()).ok().body().get("count").asInt()).as("nothing is charged twice").isZero();
                    for (var p : all) {
                        p.charged += p.month + (day.getMonthValue() % 6 == 1 ? 30 : 0);
                        assertThat(s.charged(p.enrolment)).isEqualByComparingTo(new BigDecimal(p.charged));
                    }
                }
                if (y.day(5)) for (var p : all) {
                    y.invoiced(SchoolDesk.YEAR, p.enrolment, p.charged - p.billed);
                    p.billed = p.charged;
                }
                for (var p : all) if (p.billed > p.paid && y.chance(25)) {
                    int much = y.chance(70) ? p.billed - p.paid : (p.billed - p.paid + 1) / 2;
                    y.pays(SchoolDesk.YEAR, p.enrolment, much);
                    p.paid += much;
                }
            }, day -> {
                if (day.getMonthValue() == 8) {
                    // The younger one leaves, and is charged no more.
                    owner.post("/api/school/students/" + all.get(1).student + "/leave", with("on", day, "reason", "Moved away")).ok();
                    all.remove(1);
                }
            });
        }
    }
}
