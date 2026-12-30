package com.modulyard;

import static com.modulyard.BookingsDesk.BOOKING;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Reminders on the phone, only when the company wants them and the number can be read. */
class BookingTextTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void remindersAndCancellationsGoToThePhone() {
        var owner = signUp("Phone reminders");
        var b = new BookingsDesk(owner);
        var visit = b.service("price", 0);
        owner.post("/api/connections", Map.of("connector", "fake-sms", "settings", Map.of("account", "a", "key", "k"))).ok();
        var day = LocalDate.now().plusDays(14);
        while (day.getDayOfWeek().getValue() > 5) day = day.plusDays(1);
        // No email address, only a phone.
        var phone = Fill.add(owner, "contacts.contact", Map.of("name", "Phone only", "kind", "PERSON", "phone", "+880 1712-345678"));
        var odd = Fill.add(owner, "contacts.contact", Map.of("name", "Odd number", "kind", "PERSON", "phone", "+880 1234"));

        b.act(BOOKING, b.book(visit, day, "09:00", "contactId", phone), "cancel").ok();
        assertThat(texts(owner)).isEmpty();
        var values = new HashMap<String, Object>(Map.of("pageOn", false, "title", "Book", "holdMinutes", 10, "remindHours", 24, "offerHours", 12, "textCustomers", true));
        owner.put("/api/bookings/settings", Map.of("values", values)).ok();
        assertThat(owner.get("/api/bookings/settings").ok().body().get("values").get("textCustomers").asBoolean()).isTrue();

        var first = b.book(visit, day, "10:00", "contactId", phone);
        b.book(visit, day, "12:00", "contactId", odd);
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'bookings.remind' AND company_id = ?").param(owner.companyId()).update();
        worker.runWaiting();
        worker.runWaiting();
        assertThat(texts(owner)).singleElement().asString().startsWith("booking " + first + " reminder");
        b.act(BOOKING, first, "cancel").ok();
        worker.runWaiting();
        assertThat(texts(owner)).hasSize(2).contains("booking " + first + " cancelled");
    }

    private java.util.List<String> texts(Browser owner) {
        return everything().sql("SELECT reference FROM platform.connection_call WHERE company_id = ? AND kind = 'SMS' AND status = 'done' ORDER BY id").param(owner.companyId()).query(String.class).list();
    }
}
