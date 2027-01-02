package com.modulyard.platform.reports;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Lets reports read from a second, read-only copy of the database that PostgreSQL keeps up to date, so heavy ones do not slow down daily work.
 * Without the setting everything reads the main database. The same is true when the copy is away or too far behind: a report is never made from
 * old figures without anybody knowing.
 */
public class ReportsCopy extends DelegatingDataSource {

    private static final Duration LOOK_EVERY = Duration.ofSeconds(5);
    private static final ThreadLocal<Boolean> READING = new ThreadLocal<>();
    private static final ThreadLocal<OffsetDateTime> MOMENT = new ThreadLocal<>();

    private final DataSource copy;
    private final Duration oldest;
    private volatile OffsetDateTime beat;
    private volatile long lookedAt = System.nanoTime() - LOOK_EVERY.toNanos();
    private volatile boolean told;

    ReportsCopy(DataSource main, DataSource copy, Duration oldest) {
        super(main);
        this.copy = copy;
        this.oldest = oldest;
    }

    static <T> T reading(Supplier<T> work) {
        READING.set(true);
        try {
            return work.get();
        } finally {
            READING.remove();
            MOMENT.remove();
        }
    }

    /** Which moment the figures show that are being read now. */
    public static OffsetDateTime moment() {
        var moment = MOMENT.get();
        return moment == null ? OffsetDateTime.now() : moment;
    }

    @Override
    public Connection getConnection() throws SQLException {
        MOMENT.remove();
        if (READING.get() == null) return super.getConnection();
        if (!fresh()) return super.getConnection();
        try {
            var connection = copy.getConnection();
            MOMENT.set(beat);
            return connection;
        } catch (SQLException e) {
            away(e.getMessage());
            return super.getConnection();
        }
    }

    private boolean fresh() {
        if (System.nanoTime() - lookedAt >= LOOK_EVERY.toNanos()) look();
        var last = beat;
        return last != null && last.isAfter(OffsetDateTime.now().minus(oldest));
    }

    /** One at a time. The others go on with what was known. */
    private synchronized void look() {
        if (System.nanoTime() - lookedAt < LOOK_EVERY.toNanos()) return;
        try (var c = copy.getConnection(); var s = c.createStatement(); var r = s.executeQuery("SELECT at FROM platform.heartbeat")) {
            r.next();
            beat = r.getObject(1, OffsetDateTime.class);
            if (!beat.isAfter(OffsetDateTime.now().minus(oldest))) away("it last heard from the main database at " + beat);
            else if (told) {
                told = false;
                LoggerFactory.getLogger(ReportsCopy.class).info("Reports read from the copy again");
            }
        } catch (SQLException e) {
            beat = null;
            away(e.getMessage());
        }
        lookedAt = System.nanoTime();
    }

    private void away(String why) {
        beat = null;
        if (told) return;
        told = true;
        LoggerFactory.getLogger(ReportsCopy.class).warn("Reports read from the main database, as the copy cannot be used: {}", why);
    }

    /** Puts the copy in front of the main database, when there is one. */
    @Component
    static class Setting implements BeanPostProcessor, DisposableBean {

        private final Environment settings;
        private HikariDataSource copy;

        Setting(Environment settings) { this.settings = settings; }

        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            var url = settings.getProperty("modulyard.reports-db-url", "");
            if (url.isBlank() || copy != null || !(bean instanceof HikariDataSource main) || !name.equals("dataSource")) return bean;
            var c = new HikariConfig();
            c.setPoolName("reports");
            c.setJdbcUrl(url);
            c.setUsername(main.getUsername());
            c.setPassword(main.getPassword());
            c.setMaximumPoolSize(5);
            c.setMinimumIdle(1);
            c.setConnectionTimeout(3000);
            c.setReadOnly(true);
            c.setDataSourceProperties(main.getDataSourceProperties());
            // The app starts without the copy too.
            c.setInitializationFailTimeout(-1);
            copy = new HikariDataSource(c);
            return new ReportsCopy(main, copy, Duration.ofSeconds(settings.getProperty("modulyard.reports-db-oldest-seconds", Integer.class, 60)));
        }

        @Override public void destroy() { if (copy != null) copy.close(); }
    }

    @Component
    static class Beating {

        private final DataSource main;

        Beating(DataSource main) { this.main = main; }

        @Scheduled(fixedDelay = 5000)
        void beat() {
            if (!(main instanceof ReportsCopy both)) return;
            try (var c = both.getTargetDataSource().getConnection(); var s = c.createStatement()) {
                s.executeUpdate("UPDATE platform.heartbeat SET at = now()");
            } catch (SQLException e) {
                LoggerFactory.getLogger(ReportsCopy.class).warn("The time for the copy was not written: {}", e.getMessage());
            }
        }
    }
}
