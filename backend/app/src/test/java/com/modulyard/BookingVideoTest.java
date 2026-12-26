package com.modulyard;

import static com.modulyard.BookingsDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BookingVideoTest extends IntegrationTest {

    private Answer settings(Browser owner, String url) {
        return owner.put("/api/bookings/settings", Map.of("values", with("pageOn", true, "title", "Book", "holdMinutes", 10, "remindHours", 24, "offerHours", 12, "meetingUrl", url), "branches", List.of()));
    }

    @Test
    void eachBookingHasARoomAndAClassSharesOne() {
        var owner = signUp("Video lessons");
        var desk = new BookingsDesk(owner);
        var values = with("name", "Talk", "kind", "ONE", "minutes", 60, "video", true, "needs", List.of(BookingsDesk.need("Teacher", desk.ada)));
        owner.post("/api/records/" + BookingsDesk.SERVICE, values).is(422);
        settings(owner, "javascript:alert(1)").is(422);
        settings(owner, "https://meet.test/?x=").is(422);
        settings(owner, "https://meet.test/rooms").ok();
        var talk = Fill.add(owner, BookingsDesk.SERVICE, values);
        settings(owner, "").is(422);

        var to = newEmail();
        var first = desk.book(talk, BookingsDesk.day(5), "10:00", "contactId", desk.customer("Zoe", to));
        var second = desk.book(talk, BookingsDesk.day(5), "11:00");
        var link = desk.text(first, "meetingLink");
        assertThat(link).matches("https://meet\\.test/rooms/[0-9a-f-]{36}").isNotEqualTo(desk.text(second, "meetingLink"));
        assertThat(everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ?").param(to).query(String.class).single()).contains("Video call: " + link);
        // The room stays when the time changes, and goes when it becomes something else.
        desk.edit(BookingsDesk.BOOKING, first, "time", "15:00").ok();
        assertThat(desk.text(first, "meetingLink")).isEqualTo(link);
        desk.edit(BookingsDesk.BOOKING, first, "serviceId", desk.service("name", "In person")).ok();
        assertThat(desk.values(first).get("meetingLink").isNull()).isTrue();

        var yoga = desk.service("name", "Online yoga", "kind", "CLASS", "capacity", 5, "video", true);
        var session = desk.session(yoga, BookingsDesk.day(6), "10:00");
        var room = desk.get(BookingsDesk.SESSION, session).get("values").get("meetingLink").asString();
        assertThat(room).startsWith("https://meet.test/rooms/");
        for (int i = 0; i < 2; i++) assertThat(desk.text(desk.join(yoga, session, 1).ok().body().get("id").asString(), "meetingLink")).isEqualTo(room);
    }
}
