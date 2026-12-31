package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class SecurityOpenLinkTest extends IntegrationTest {

    @Test
    void twoVisitorsOpeningAtTheSameTimeSendOneNotice() throws Exception {
        var owner = signUp("Open link notices");
        var email = newEmail();
        var contact = Fill.add(owner, "contacts.contact", Map.of(
                "name", "Customer", "kind", "PERSON", "customer", true, "email", email));
        var today = com.modulyard.platform.Today.in(ZoneId.of("Asia/Dhaka")).toString();
        var books = new Books(owner);
        var invoice = books.post("accounting.invoice", Map.of("contactId", contact, "date", today, "dueOn", today,
                "lines", List.of(Map.of("description", "Work", "price", 100))));
        books.act("accounting.invoice", invoice, "send").ok();
        var seen = "/api/open/" + emailedToken(email) + "/seen";
        var first = new Browser();
        var second = new Browser();

        try (var pool = Executors.newFixedThreadPool(2);
             var connection = DriverManager.getConnection(databaseUrl(), "postgres", "test-only")) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement(
                    "SELECT id FROM platform.open_link WHERE company_id = ? AND record_id = ? FOR UPDATE")) {
                lock.setObject(1, owner.companyId());
                lock.setObject(2, UUID.fromString(invoice));
                try (var rows = lock.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                }
            }

            var firstRequest = pool.submit(() -> first.post(seen));
            var secondRequest = pool.submit(() -> second.post(seen));
            try {
                // Hold the link until both requests reach the update.
                long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
                while (waitingForTheLink() < 2 && System.nanoTime() < until) Thread.sleep(20);
                assertThat(waitingForTheLink()).isEqualTo(2);
            } finally {
                connection.rollback();
            }
            firstRequest.get(10, TimeUnit.SECONDS).ok();
            secondRequest.get(10, TimeUnit.SECONDS).ok();
        }

        var notices = everything().sql("""
                SELECT count(*)::int FROM platform.notification
                 WHERE company_id = ? AND record_id = ? AND text LIKE '%was opened by the person you sent it to'
                """).param(owner.companyId()).param(UUID.fromString(invoice)).query(Integer.class).single();
        assertThat(notices).isEqualTo(1);
    }

    private static int waitingForTheLink() {
        return everything().sql("""
                SELECT count(*)::int FROM pg_stat_activity
                 WHERE datname = current_database() AND wait_event_type = 'Lock'
                   AND query LIKE 'UPDATE platform.open_link SET seen_at = now()%'
                """).query(Integer.class).single();
    }
}
