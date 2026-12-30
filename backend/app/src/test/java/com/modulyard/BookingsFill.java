package com.modulyard;

import static com.modulyard.BookingsDesk.with;
import static com.modulyard.Fill.add;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class BookingsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var b = new BookingsDesk(owner);
        owner.post("/api/bookings/calendar-feed").ok();
        var branch = add(owner, "organisation.branch", Map.of("name", "London desk"));
        b.settings(10, branch, "Europe/London").ok();
        add(owner, "bookings.schedule", Map.of("name", "Special", "specials", List.of(Map.of("date", BookingsDesk.day(9), "name", "Holiday"))));
        add(owner, "bookings.day_off", Map.of("name", "Trip", "startsOn", BookingsDesk.day(50), "resourceId", b.ben));
        var rule = add(owner, "bookings.cancel_rule", Map.of("name", "A day before"));
        var lesson = b.service("cancelRuleId", rule, "depositPercent", 50, "questions", List.of(Map.of("question", "First time?")));
        var yoga = b.yoga(5);
        var session = b.session(yoga, BookingsDesk.day(4), "10:00");
        b.join(yoga, session, 1).ok();
        var booking = b.book(lesson, BookingsDesk.day(3), "10:00", "contactId", b.customer("Filled", "filled@example.test"));
        add(owner, "bookings.price_rule", with("name", "Weekend", "percent", 20, "days", List.of(Map.of("weekday", "SATURDAY")), "active", true));
        var ten = add(owner, "bookings.pass_type", with("name", "Ten lessons", "price", 900, "visits", 10, "days", 90, "services", List.of(Map.of("serviceId", lesson))));
        add(owner, "bookings.pass", with("typeId", ten, "contactId", b.customer("Regular", null)));
        add(owner, BookingsDesk.WAITING, with("serviceId", lesson, "contactId", b.customer("Waits", null), "fromDate", BookingsDesk.day(1), "toDate", BookingsDesk.day(5)));
        var page = "/api/open/bookings/page/" + owner.get("/api/bookings/settings").ok().body().get("values").get("code").asString();
        owner.post(page + "/hold", with("service", lesson, "date", BookingsDesk.day(5), "time", "10:00")).ok();
        // Another module may have set up the books already, or not yet.
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh"));
        var account = owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "code", "operator", "is", "value", "1000")))).ok().body().get("rows").get(0).get("id").asString();
        owner.post("/api/bookings/" + booking + "/payments", with("amount", 50, "accountId", account, "method", "CASH")).ok();
        IntegrationTest.everything().sql("INSERT INTO bookings.visit_form (company_id, booking_id, name, answers) SELECT company_id, id, 'Filled', '[]' FROM bookings.booking WHERE id = ?::uuid").param(booking).update();
        // A reminder is written by a job the day before. This one is as if it had run.
        IntegrationTest.everything().sql("INSERT INTO bookings.reminder (company_id, booking_id, starts_at) SELECT company_id, id, starts_at FROM bookings.booking WHERE id = ?::uuid").param(booking).update();
    }
}
