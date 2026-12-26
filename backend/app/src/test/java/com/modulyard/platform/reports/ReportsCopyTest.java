package com.modulyard.platform.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.OffsetDateTime;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class ReportsCopyTest {

    /** @param beat what the copy shows, or null for a database that is away */
    private static DataSource database(String name, OffsetDateTime beat) {
        return fake(DataSource.class, (method, given) -> {
            if (beat == null) throw new SQLException("away");
            return fake(Connection.class, (m, g) -> m.equals("createStatement") ? fake(Statement.class, (m2, g2) -> fake(ResultSet.class, (m3, g3) -> m3.equals("getObject") ? beat : true)) : m.equals("getCatalog") ? name : null);
        });
    }

    private interface Does { Object call(String method, Object[] given) throws Throwable; }

    private static <T> T fake(Class<T> type, Does does) { return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (p, m, g) -> does.call(m.getName(), g))); }

    private static String used(ReportsCopy both) {
        try {
            return both.getConnection().getCatalog();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void onlyReportsReadTheCopyAndOnlyWhileItIsFresh() {
        var now = OffsetDateTime.now();
        var main = database("main", now);
        var fresh = new ReportsCopy(main, database("copy", now.minusSeconds(8)), Duration.ofSeconds(60));
        assertThat(used(fresh)).isEqualTo("main");
        assertThat(ReportsCopy.reading(() -> used(fresh) + " " + ReportsCopy.moment().equals(now.minusSeconds(8)))).isEqualTo("copy true");
        assertThat(used(fresh)).isEqualTo("main");
        assertThat(ReportsCopy.moment()).isAfterOrEqualTo(now);

        var late = new ReportsCopy(main, database("copy", now.minusMinutes(5)), Duration.ofSeconds(60));
        assertThat(ReportsCopy.reading(() -> used(late) + " " + ReportsCopy.moment().isBefore(now))).isEqualTo("main false");
        assertThat(ReportsCopy.reading(() -> used(new ReportsCopy(main, database("copy", null), Duration.ofSeconds(60))))).isEqualTo("main");
    }
}
