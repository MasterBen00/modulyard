package com.modulyard.reports.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class UnusualTest {

    private static List<BigDecimal> weeks(int... values) { return Arrays.stream(values).mapToObj(BigDecimal::valueOf).toList(); }

    @Test
    void onlyWhatIsFarFromTheUsualWeeksIsUnusual() {
        var usual = weeks(100, 110, 90, 105, 95, 100, 108, 92);
        assertThat(Alerts.unusual(BigDecimal.valueOf(115), usual)).isNull();
        assertThat(Alerts.unusual(BigDecimal.valueOf(200), usual)).isEqualTo("higher");
        assertThat(Alerts.unusual(BigDecimal.ZERO, usual)).isEqualTo("lower");
        // Always equal: a small step is still normal.
        var equal = weeks(100, 100, 100, 100, 100, 100, 100, 100);
        assertThat(Alerts.unusual(BigDecimal.valueOf(109), equal)).isNull();
        assertThat(Alerts.unusual(BigDecimal.valueOf(111), equal)).isEqualTo("higher");
        // Nothing to compare with, or a company that is new.
        assertThat(Alerts.unusual(null, equal)).isNull();
        assertThat(Alerts.unusual(BigDecimal.valueOf(500), weeks(1, 2))).isNull();
    }
}
