package com.modulyard;

import static com.modulyard.BookingsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class BookingsTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static String mail(String address) {
        return everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(address).query(String.class).single();
    }
    private static int mails(String address) {
        return everything().sql("SELECT count(*) FROM platform.job WHERE payload->>'to' = ?").param(address).query(Integer.class).single();
    }
    private static String link(String address) { return mail(address).replaceAll("(?s).*/open/bookings/(?:my|offer)/(\\S+).*", "$1"); }

    /** Everyone starts at the same moment. Gives the status of each answer. */
    private static List<Integer> together(int people, java.util.function.IntFunction<Answer> work) throws Exception {
        var start = new CyclicBarrier(people);
        try (var pool = Executors.newFixedThreadPool(people)) {
            var all = new ArrayList<Callable<Integer>>();
            for (int i = 0; i < people; i++) {
                int me = i;
                all.add(() -> {
                    start.await();
                    return work.apply(me).status();
                });
            }
            var found = new ArrayList<Integer>();
            for (var f : pool.invokeAll(all)) found.add(f.get());
            return found;
        }
    }

    // ---- never twice

    @Test
    void staffCalendarSharesOnlyOwnTimesAndCanBeReplacedOrRevoked() {
        var desk = new BookingsDesk(signUp("Staff calendar"));
        var user = desk.owner.me().get("userId").asString();
        desk.edit(RESOURCE, desk.ada, "userId", user).ok();
        var day = day(4);
        var service = desk.service();
        var own = desk.book(service, day, "09:00", "contactId", desk.customer("Private customer", null));
        var other = desk.book(desk.service("needs", List.of(need("Place", desk.room))), day, "09:00");
        var open = new Browser();
        var base = "/api/bookings/calendar-feed";
        var first = java.net.URI.create(desk.owner.post(base).ok().body().get("address").asString()).getPath();
        var file = open.download("GET", first, null);
        assertThat(file.statusCode()).isEqualTo(200);
        assertThat(file.headers().firstValue("content-type")).hasValueSatisfying(type -> assertThat(type).startsWith("text/calendar"));
        var before = new String(file.body(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(before).contains("UID:" + own + "@modulyard", "DTSTART:" + day.toString().replace("-", "") + "T030000Z")
                .doesNotContain(other, "Private customer");
        desk.edit(BOOKING, own, "time", "11:00").ok();
        var after = new String(open.download("GET", first, null).body(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(after).contains("UID:" + own + "@modulyard", "DTSTART:" + day.toString().replace("-", "") + "T050000Z")
                .doesNotContain("T030000Z");
        var second = java.net.URI.create(desk.owner.post(base).ok().body().get("address").asString()).getPath();
        assertThat(open.download("GET", first, null).statusCode()).isEqualTo(404);
        assertThat(open.download("GET", second, null).statusCode()).isEqualTo(200);
        desk.owner.post(base + "/revoke").ok();
        assertThat(open.download("GET", second, null).statusCode()).isEqualTo(404);
    }

    @Test
    void onePersonIsNeverBookedTwiceEvenWithSimultaneousClicks() throws Exception {
        var b = new BookingsDesk(signUp("Clicks"));
        // Two services that share Ada but not the room, so nothing but Ada herself is in the way.
        var one = b.service();
        var two = b.service("name", "Long lesson", "minutes", 90, "needs", List.of(need("Room", b.room), need("Teacher", b.ada)));
        var customer = b.customer("Quick", null);
        var statuses = together(8, i -> b.tryBook(i % 2 == 0 ? one : two, day(3), i % 2 == 0 ? "10:00" : "10:30", "contactId", customer));
        assertThat(statuses).containsOnlyOnce(200).allMatch(s -> s == 200 || s == 422 || s == 409);
        assertThat(everything().sql("SELECT count(*) FROM bookings.taken WHERE resource_id = ?::uuid").param(b.ada).query(Integer.class).single()).isEqualTo(1);

        // The public page and the desk at the same time.
        var page = b.page();
        var mixed = together(6, i -> i % 2 == 0 ? b.tryBook(one, day(4), "10:00", "contactId", customer) : new Browser().post(page + "/hold", with("service", one, "date", day(4), "time", "10:00")));
        assertThat(mixed).containsOnlyOnce(200);

        // Even code that forgets every rule is stopped by the database.
        assertThatThrownBy(() -> everything().sql("""
                INSERT INTO bookings.taken (company_id, resource_id, during, starts_at, ends_at, booking_id)
                SELECT company_id, resource_id, tstzrange(ends_at - interval '1 minute', ends_at + interval '1 hour'), ends_at, ends_at + interval '1 hour', booking_id FROM bookings.taken WHERE resource_id = ?::uuid AND booking_id IS NOT NULL LIMIT 1""").param(b.ada).update())
                .hasMessageContaining("never_twice");
    }

    @Test
    void aClassNeverPassesItsCapacity() throws Exception {
        var b = new BookingsDesk(signUp("Class"));
        var yoga = b.yoga(5);
        var session = b.session(yoga, day(3), "10:00");
        var customer = b.customer("Group", null);
        var statuses = together(8, i -> b.owner.post("/api/records/" + BOOKING, with("serviceId", yoga, "sessionId", session, "people", 2, "contactId", customer)));
        assertThat(statuses.stream().filter(s -> s == 200).count()).isEqualTo(2);
        assertThat(b.get(SESSION, session).get("values").get("booked").asInt()).isEqualTo(4);
        assertThat(b.join(yoga, session, 2).is(422).body().toString()).contains("Only 1 of 5 places is left.");
        var last = b.join(yoga, session, 1).ok().body().get("id").asString();
        assertThat(b.join(yoga, session, 1).is(422).body().toString()).contains("All 5 places are taken.");
        assertThat(b.edit(BOOKING, last, "people", 2).is(422).body().toString()).contains("Only 1 of 5");
        assertThat(b.edit(SESSION, session, "capacity", 4).is(422).body().toString()).contains("5 places are booked already");
        assertThatThrownBy(() -> everything().sql("UPDATE bookings.session SET booked = 6 WHERE id = ?::uuid").param(session).update()).hasMessageContaining("never_over_capacity");

        // A place that is given back can be used again, and the class keeps its teacher and room.
        b.act(BOOKING, last, "cancel").ok();
        assertThat(b.get(SESSION, session).get("values").get("booked").asInt()).isEqualTo(4);
        assertThat(b.reasons(b.service(), day(3), "10:30")).singleElement().asString().startsWith("TAKEN Ada is booked for Yoga");
        // Moving the class moves everyone in it.
        b.edit(SESSION, session, "time", "15:00").ok();
        assertThat(everything().sql("SELECT DISTINCT time FROM bookings.booking WHERE session_id = ?::uuid AND state = 'BOOKED'").param(session).query(String.class).list()).containsExactly("15:00");
        b.act(SESSION, session, "cancel").ok();
        assertThat(everything().sql("SELECT DISTINCT state FROM bookings.booking WHERE session_id = ?::uuid").param(session).query(String.class).list()).containsExactly("CANCELLED");
        b.book(b.service(), day(3), "15:00");
    }

    @Test
    void preparationCleaningBreaksAndDaysOffAreRespectedAndExplained() {
        var b = new BookingsDesk(signUp("Why"));
        var lesson = b.service("prepareMinutes", 10, "cleanMinutes", 20, "stepMinutes", 30);
        var first = b.book(lesson, day(3), "10:00");
        var number = b.text(first, "number");

        assertThat(b.reasons(lesson, day(3), "10:30")).containsExactly("TAKEN Ada is booked for " + number + " from 10:00 to 11:00.");
        assertThat(b.reasons(lesson, day(3), "11:00")).containsExactly("PREPARE Ada needs 30 minutes to clean up and prepare after " + number + ", which ends at 11:00.");
        assertThat(b.reasons(lesson, day(3), "11:30")).isEmpty();
        assertThat(b.reasons(lesson, day(3), "12:30")).containsExactly("BREAK Ada has a break, Lunch, from 13:00 to 14:00.");
        assertThat(b.reasons(lesson, day(3), "16:30")).containsExactly("HOURS Ada works 09:00 to 17:00 that day.");
        assertThat(b.free(lesson, day(3))).containsExactly("11:30", "12:00", "14:00", "14:30", "15:00", "15:30", "16:00");
        assertThat(b.tryBook(lesson, day(3), "11:00").is(422).body().get("fields").get("time").asString()).contains("clean up and prepare after");
        b.book(lesson, day(3), "11:30");

        Fill.add(b.owner, "bookings.day_off", Map.of("name", "Dentist", "startsOn", day(5), "resourceId", b.ada));
        assertThat(b.reasons(lesson, day(5), "10:00")).containsExactly("DAY_OFF Ada is off: Dentist.");
        assertThat(b.free(lesson, day(5))).isEmpty();
        b.edit(SCHEDULE, b.schedule, "specials", List.of(Map.of("date", day(6), "name", "Stock count", "opens", "10:00", "closes", "12:00"), Map.of("date", day(7), "name", "New year"))).ok();
        assertThat(b.free(lesson, day(6))).containsExactly("10:00", "10:30", "11:00");
        assertThat(b.reasons(lesson, day(7), "10:00")).containsExactly("SPECIAL Ada is closed that day: New year.");

        // Someone who may, books outside working hours on purpose. Nobody books over another booking.
        b.book(lesson, day(3), "18:00", "outsideHours", true);
        b.tryBook(lesson, day(3), "18:30", "outsideHours", true).is(422);
        // A cancelled booking gives its time back.
        b.act(BOOKING, first, "cancel").ok();
        b.book(lesson, day(3), "10:00");
    }

    @Test
    void peopleRoomsAndThingsAreBookedTogether() {
        var b = new BookingsDesk(signUp("Together"));
        var both = b.service("needs", List.of(need("Teacher", b.ada), need("Teacher", b.ben), need("Room", b.room)));
        var first = b.book(both, day(3), "10:00");
        assertThat(b.values(first).get("resources")).extracting(l -> l.get("resourceId").asString()).containsExactly(b.ada, b.room);
        // Ben is free, but the only room is not.
        assertThat(b.reasons(both, day(3), "10:00")).singleElement().asString().startsWith("TAKEN Blue room");
        var alone = b.service("needs", List.of(need("Teacher", b.ada), need("Teacher", b.ben)));
        var second = b.book(alone, day(3), "10:00");
        assertThat(b.values(second).get("resources").get(0).get("resourceId").asString()).isEqualTo(b.ben);
        assertThat(b.reasons(alone, day(3), "10:00")).hasSize(2);
        // Asking for one person by name, and adding a thing that the service does not list.
        var screen = b.resource("Screen", "THING");
        var third = b.book(alone, day(3), "15:00", "resources", List.of(Map.of("resourceId", b.ben), Map.of("resourceId", screen)));
        assertThat(b.values(third).get("resources")).extracting(l -> l.get("resourceId").asString()).containsExactly(b.ben, screen);
        // Dragging it to Ada's column.
        b.owner.post("/api/bookings/booking/" + third + "/move", with("version", b.get(BOOKING, third).get("version").asInt(), "date", day(4), "time", "09:00", "fromResource", b.ben, "toResource", b.ada)).ok();
        assertThat(b.values(third).get("resources")).extracting(l -> l.get("resourceId").asString()).containsExactly(b.ada, screen);
        assertThat(b.text(third, "date")).isEqualTo(day(4).toString());

        var room = b.service("name", "Room", "kind", "GROUP", "capacity", 8, "perPerson", true, "price", 5, "needs", List.of(need("Room", b.room)));
        assertThat(b.tryBook(room, day(5), "10:00", "people", 9).is(422).body().toString()).contains("There is room for 8.");
        var group = b.book(room, day(5), "10:00", "people", 6);
        assertThat(new BigDecimal(b.text(group, "price"))).isEqualByComparingTo("30");
        b.edit(BOOKING, group, "people", 4).ok();
        assertThat(new BigDecimal(b.text(group, "price"))).isEqualByComparingTo("20");

        // The calendar shows the same.
        var calendar = b.owner.get("/api/bookings/calendar?from=" + day(3)).ok().body();
        assertThat(calendar.get("resources")).hasSize(4);
        assertThat(calendar.get("blocks")).filteredOn(x -> x.get("kind").asString().equals("BOOKING")).hasSize(3);
        assertThat(calendar.get("resources").get(0).get("days").get(0).get("open")).hasSize(2);
    }

    // ---- time

    private static LocalDate lastSunday(int month) {
        var day = LocalDate.of(LocalDate.now().getYear() + (LocalDate.now().getMonthValue() >= month - 1 ? 1 : 0), month, 1).with(java.time.temporal.TemporalAdjusters.lastDayOfMonth());
        while (day.getDayOfWeek() != java.time.DayOfWeek.SUNDAY) day = day.minusDays(1);
        return day;
    }

    @Test
    void aClockChangeNeverMovesTheAgreedLocalTime() {
        var b = new BookingsDesk(signUp("Clocks"));
        var branch = Fill.add(b.owner, "organisation.branch", Map.of("name", "London"));
        b.settings(10, branch, "Europe/London").ok();
        assertThat(b.settings(10, branch, "Mars/Base").is(422).body().toString()).contains("Choose a time zone");
        var nights = Fill.add(b.owner, SCHEDULE, Map.of("name", "Nights", "hours", List.of(Map.of("weekday", "SUNDAY", "opens", "00:00", "closes", "24:00"), Map.of("weekday", "SATURDAY", "opens", "00:00", "closes", "24:00"), Map.of("weekday", "MONDAY", "opens", "00:00", "closes", "12:00"))));
        var guard = Fill.add(b.owner, RESOURCE, Map.of("name", "Guard", "kind", "PERSON", "scheduleId", nights, "branchId", branch));
        var watch = b.service("name", "Watch", "branchId", branch, "windowDays", 730, "needs", List.of(need("Guard", guard)));
        var london = ZoneId.of("Europe/London");

        // Weekly at 10:00 across the change in spring: always 10:00 there, though the moment moves by an hour.
        var spring = lastSunday(3);
        var first = b.book(watch, spring.minusWeeks(1), "10:00");
        assertThat(b.owner.post("/api/bookings/booking/" + first + "/repeat", with("step", "WEEK", "every", 1, "times", 2)).ok().body().get("made").asInt()).isEqualTo(2);
        var moments = everything().sql("SELECT starts_at FROM bookings.booking WHERE service_id = ?::uuid AND time = '10:00' AND time_zone = 'Europe/London' ORDER BY starts_at").param(watch).query(OffsetDateTime.class).list();
        assertThat(moments).extracting(m -> m.toInstant()).containsExactly(ZonedDateTime.of(spring.minusWeeks(1).atTime(10, 0), london).toInstant(), ZonedDateTime.of(spring.atTime(10, 0), london).toInstant(), ZonedDateTime.of(spring.plusWeeks(1).atTime(10, 0), london).toInstant());
        assertThat(java.time.Duration.between(moments.get(0), moments.get(1)).toHours()).isEqualTo(167);
        assertThat(java.time.Duration.between(moments.get(1), moments.get(2)).toHours()).isEqualTo(168);

        // 01:30 is skipped that night, and comes twice in autumn, when it is offered once.
        assertThat(b.reasons(watch, spring, "01:30")).singleElement().asString().contains("does not exist on that day");
        b.tryBook(watch, spring, "01:30").is(422);
        assertThat(b.free(watch, spring)).contains("00:00", "00:30", "02:00").doesNotContain("01:00", "01:30");
        var autumn = lastSunday(10);
        assertThat(b.free(watch, autumn)).containsOnlyOnce("01:00", "01:30");
        // Over the change an hour of work is still an hour: from 01:30 the first time to 01:30 the second time.
        var night = b.book(watch, autumn, "01:30");
        assertThat(java.time.Duration.between(OffsetDateTime.parse(b.text(night, "startsAt")), OffsetDateTime.parse(b.text(night, "endsAt"))).toMinutes()).isEqualTo(60);

        // The agreed time stays with the booking when the branch gets another zone.
        b.settings(10, branch, "Asia/Dhaka").ok();
        b.edit(BOOKING, first, "note", "Bring a torch").ok();
        assertThat(b.text(first, "time")).isEqualTo("10:00");
        assertThat(b.text(first, "timeZone")).isEqualTo("Europe/London");
        assertThat(OffsetDateTime.parse(b.text(first, "startsAt")).toInstant()).isEqualTo(moments.getFirst().toInstant());

        // Dhaka has no clock changes: every week is a whole week.
        var lesson = b.service("windowDays", 400);
        var here = b.book(lesson, day(3), "09:00");
        b.owner.post("/api/bookings/booking/" + here + "/repeat", with("step", "MONTH", "every", 1, "times", 3)).ok();
        assertThat(everything().sql("SELECT DISTINCT to_char(starts_at AT TIME ZONE 'Asia/Dhaka', 'HH24:MI') FROM bookings.booking WHERE service_id = ?::uuid").param(lesson).query(String.class).list()).containsExactly("09:00");
        assertThat(OffsetDateTime.parse(b.text(here, "startsAt")).toInstant()).isEqualTo(day(3).atTime(3, 0).toInstant(java.time.ZoneOffset.UTC));
    }

    @Test
    void bookingsRepeatAllOrNothingUnlessAskedAndCanBeCancelledTogether() {
        var b = new BookingsDesk(signUp("Repeats"));
        var lesson = b.service();
        var email = newEmail();
        var first = b.book(lesson, day(3), "10:00", "contactId", b.customer("Weekly", email));
        var other = b.book(lesson, day(17), "10:00");
        var url = "/api/bookings/booking/" + first + "/repeat";
        assertThat(b.owner.post(url, with("step", "WEEK", "every", 1, "times", 4)).is(409).body().toString()).contains("Nothing was planned").contains(b.text(other, "number"));
        assertThat(b.values(first).get("series").isNull()).isTrue();
        var made = b.owner.post(url, with("step", "WEEK", "every", 1, "times", 4, "skip", true)).ok().body();
        assertThat(made.get("made").asInt()).isEqualTo(3);
        assertThat(made.get("skipped")).hasSize(1);
        assertThat(mail(email)).contains("3 more bookings were made").contains("10:00 (Asia/Dhaka time)");
        b.owner.post(url, with("step", "YEAR", "every", 1, "times", 4)).is(422);

        assertThat(b.owner.get("/api/bookings/" + first + "/now").ok().body().get("later").asInt()).isEqualTo(3);
        var second = everything().sql("SELECT id::text FROM bookings.booking WHERE series IS NOT NULL AND company_id = ? ORDER BY starts_at OFFSET 1 LIMIT 1").param(b.owner.companyId()).query(String.class).single();
        assertThat(b.owner.post("/api/bookings/" + second + "/cancel", with("later", true, "reason", "Moving away")).ok().body().get("count").asInt()).isEqualTo(3);
        assertThat(b.text(first, "state")).isEqualTo("BOOKED");

        var yoga = b.yoga(5);
        var session = b.session(yoga, day(4), "15:00");
        assertThat(b.owner.post("/api/bookings/session/" + session + "/repeat", with("step", "DAY", "every", 7, "times", 2)).ok().body().get("made").asInt()).isEqualTo(2);
        assertThat(b.owner.get("/api/bookings/free?service=" + yoga + "&from=" + day(1)).ok().body().get("sessions")).hasSize(3);
    }

    // ---- the public page

    @Test
    void aHoldKeepsThePlaceAndFreesItByItself() {
        var b = new BookingsDesk(signUp("Holds"));
        var lesson = b.service();
        var page = b.page();
        var visitor = new Browser();
        var hold = visitor.post(page + "/hold", with("service", lesson, "date", day(3), "time", "10:00")).ok().body().get("hold").asString();
        assertThat(b.reasons(lesson, day(3), "10:00")).singleElement().asString().startsWith("HOLD Ada is kept for someone");
        b.tryBook(lesson, day(3), "10:00").is(422);
        new Browser().post(page + "/hold", with("service", lesson, "date", day(3), "time", "10:30")).is(409);

        // Choosing another time gives the first one back at once.
        var next = visitor.post(page + "/hold", with("service", lesson, "date", day(3), "time", "15:00", "before", hold)).ok().body().get("hold").asString();
        assertThat(b.free(lesson, day(3))).contains("10:00").doesNotContain("15:00");

        // Nothing cleans up here: the time is simply over.
        everything().sql("UPDATE bookings.hold SET ends_at = now() - interval '1 second' WHERE service_id = ?::uuid").param(lesson).update();
        assertThat(b.free(lesson, day(3))).contains("15:00");
        assertThat(everything().sql("SELECT count(*) FROM bookings.taken WHERE hold_id IS NOT NULL AND resource_id = ?::uuid").param(b.ada).query(Integer.class).single()).isEqualTo(1);
        assertThat(visitor.post(page + "/book", with("hold", next, "name", "Late", "email", newEmail())).is(409).body().toString()).contains("is over");
        b.book(lesson, day(3), "15:00");

        var yoga = b.yoga(1);
        var session = b.session(yoga, day(4), "10:00");
        visitor.post(page + "/hold", with("service", yoga, "session", session)).ok();
        new Browser().post(page + "/hold", with("service", yoga, "session", session)).is(409);
        b.join(yoga, session, 1).is(422);
        everything().sql("UPDATE bookings.hold SET ends_at = now() - interval '1 second' WHERE session_id = ?::uuid").param(session).update();
        b.join(yoga, session, 1).ok();
    }

    @Test
    void thePublicPageShowsOnlyFreeTimesAndNothingAboutOthers() {
        var b = new BookingsDesk(signUp("Outside"));
        var secret = b.customer("Secret Customer", newEmail());
        var lesson = b.service("noticeHours", 48, "windowDays", 10, "about", "Learn it", "depositPercent", 25);
        var hidden = b.service("name", "Hidden", "online", false);
        var taken = b.book(lesson, day(4), "10:00", "contactId", secret);
        var page = b.page();
        var visitor = new Browser();

        var shown = visitor.get(page).ok().body();
        assertThat(shown.get("services")).singleElement().satisfies(s -> {
            assertThat(s.get("price").asString()).isEqualTo("BDT 100.00");
            assertThat(s.get("deposit").asString()).isEqualTo("BDT 25.00");
        });
        var free = visitor.get(page + "/free?service=" + lesson + "&from=" + day(4)).ok().body();
        assertThat(times(free, day(4))).contains("09:00", "11:00").doesNotContain("10:00", "10:30", "13:00");
        // Notice time and booking window.
        assertThat(times(visitor.get(page + "/free?service=" + lesson).ok().body(), day(1))).isEmpty();
        assertThat(visitor.post(page + "/hold", with("service", lesson, "date", day(1), "time", "10:00")).is(409).body().toString()).contains("at least 48 hours ahead");
        assertThat(visitor.post(page + "/hold", with("service", lesson, "date", day(13), "time", "10:00")).is(409).body().toString()).contains("at most 10 days ahead");
        // The reason is neutral here, and exact at the desk.
        var why = visitor.get(page + "/why?service=" + lesson + "&date=" + day(4) + "&time=10:00").ok().body().toString();
        assertThat(why).contains("already taken");
        assertThat(why + free + shown + visitor.post(page + "/hold", with("service", lesson, "date", day(4), "time", "10:00")).is(409).body()).doesNotContain("Secret", "Ada", b.text(taken, "number"), taken);
        assertThat(b.reasons(lesson, day(4), "10:00").getFirst()).contains("Ada", b.text(taken, "number"));

        // Nothing that is not offered, and nothing of the inside.
        visitor.get(page + "/free?service=" + hidden).is(404);
        visitor.post(page + "/hold", with("service", hidden, "date", day(4), "time", "15:00")).is(404);
        visitor.get("/api/open/bookings/page/nonsense").is(404);
        visitor.get("/api/bookings/calendar?from=" + day(1)).is(401);
        // Inside another website browsers keep the token cookie away, so this page works without it. The private link does not.
        visitor.send("POST", page + "/release", with(), () -> "wrong").ok();
        visitor.send("POST", "/api/open/bookings/my/" + "A".repeat(64) + "/cancel", with(), () -> "wrong").is(403);
        // Another website can only send a plain form, and that is not taken.
        assertThat(plainForm(page + "/hold")).isEqualTo(415);
        visitor.get(page + "/why?service=" + lesson + "&date=" + day(4) + "&time=" + "now").is(422);

        // Input is checked, and the trap catches programs.
        var hold = visitor.post(page + "/hold", with("service", lesson, "date", day(4), "time", "15:00")).ok().body().get("hold").asString();
        var wrong = visitor.post(page + "/book", with("hold", hold, "name", " ", "email", "not-an-address", "phone", "call me")).is(422).body().get("fields");
        assertThat(wrong.has("name") && wrong.has("email") && wrong.has("phone")).isTrue();
        visitor.post(page + "/book", with("hold", hold, "name", "Robot", "email", "robot-visitor@example.test", "website", "http://spam.test")).ok();
        assertThat(mails("robot-visitor@example.test")).isZero();
        var email = newEmail();
        var made = visitor.post(page + "/book", with("hold", hold, "name", "Nora New", "email", email, "phone", "+880 1700 000000", "note", "<b>First time</b>")).ok().body();
        assertThat(made.get("number").asString()).startsWith("BKG-");
        assertThat(mail(email)).contains("Hello Nora New", "Lesson", "15:00 (Asia/Dhaka time)", "Price: BDT 100.00", "Deposit: BDT 25.00", "/open/bookings/my/");
        visitor.post(page + "/book", with("hold", hold, "name", "Nora New", "email", email)).is(409);

        // Typing the address of a customer we know adds a booking, but shows and changes nothing of theirs.
        var known = b.get(CONTACT, secret).get("values").get("email").asString();
        hold = visitor.post(page + "/hold", with("service", lesson, "date", day(4), "time", "16:00")).ok().body().get("hold").asString();
        assertThat(visitor.post(page + "/book", with("hold", hold, "name", "Someone Else", "email", known.toUpperCase())).ok().body().toString()).doesNotContain("Secret", "/open/");
        assertThat(b.get(CONTACT, secret).get("values").get("name").asString()).isEqualTo("Secret Customer");

        // Switched off means gone.
        b.owner.put("/api/bookings/settings", Map.of("values", with("pageOn", false, "title", "Closed", "holdMinutes", 10, "remindHours", 24, "offerHours", 12))).ok();
        visitor.get(page).is(404);
    }

    @Test
    void onePublicAddressCannotFillTheWholeCalendar() {
        var b = new BookingsDesk(signUp("Greedy"));
        var lesson = b.service();
        var page = b.page();
        var visitor = new Browser();
        int last = 0;
        for (int i = 0; i < 20 && last != 429; i++) last = visitor.post(page + "/hold", with("service", lesson, "date", day(2 + i), "time", "10:00")).status();
        assertThat(last).isEqualTo(429);
        assertThat(everything().sql("SELECT count(*) FROM bookings.hold WHERE service_id = ?::uuid").param(lesson).query(Integer.class).single()).isEqualTo(15);
    }

    @Test
    void customersMoveAndCancelThroughTheirPrivateLinkWithinTheRules() {
        var b = new BookingsDesk(signUp("Mine"));
        var strict = Fill.add(b.owner, "bookings.cancel_rule", Map.of("name", "Two days", "freeHours", 48, "late", "ASK", "mostMoves", 1));
        var lesson = b.service("cancelRuleId", strict, "windowDays", 20, "needs", List.of(need("Teacher", b.ada), need("Teacher", b.ben)));
        var email = newEmail();
        var id = b.book(lesson, day(5), "10:00", "contactId", b.customer("Mina", email));
        var mine = "/api/open/bookings/my/" + link(email);
        var visitor = new Browser();
        var shown = visitor.get(mine).ok().body();
        assertThat(shown.get("serviceName").asString()).isEqualTo("Lesson");
        assertThat(shown.get("noMove").isNull() && shown.get("noCancel").isNull()).isTrue();
        assertThat(shown.get("rule").asString()).contains("until 48 hours before");

        // Its own time does not stand in its own way.
        assertThat(times(visitor.get(mine + "/free?from=" + day(5)).ok().body(), day(5))).contains("10:00", "10:30");
        visitor.post(mine + "/move", with("date", day(5), "time", "13:00")).is(409);
        visitor.post(mine + "/move", with("date", day(40), "time", "10:00")).is(409);
        visitor.post(mine + "/move", with("date", day(6), "time", "11:00")).ok();
        assertThat(b.text(id, "date") + " " + b.text(id, "time")).isEqualTo(day(6) + " 11:00");
        assertThat(mail(email)).contains("has a new time").contains("11:00");
        // The link in the first email still works, but this rule allows one move.
        assertThat(visitor.get(mine).ok().body().get("noMove").asString()).contains("cannot be moved again");
        visitor.post(mine + "/move", with("date", day(7), "time", "11:00")).is(409);
        visitor.post(mine + "/cancel").ok();
        assertThat(b.text(id, "state")).isEqualTo("CANCELLED");
        assertThat(mail(email)).contains("Your booking is cancelled.");
        visitor.post(mine + "/cancel").is(409);
        b.book(lesson, day(6), "11:00", "resources", List.of(Map.of("resourceId", b.ada)));

        // Too late online. The desk can still do it.
        var late = newEmail();
        var soon = b.book(lesson, day(1), "16:00", "contactId", b.customer("Lars", late));
        var his = "/api/open/bookings/my/" + link(late);
        assertThat(visitor.post(his + "/cancel").is(409).body().toString()).contains("too late to cancel online");
        visitor.post(his + "/move", with("date", day(6), "time", "15:00")).is(409);
        b.owner.post("/api/bookings/" + soon + "/cancel", with("reason", "He called")).ok();
        assertThat(b.values(soon).get("late").asBoolean()).isTrue();

        visitor.get("/api/open/bookings/my/" + "A".repeat(64)).is(404);
        visitor.get("/api/open/bookings/my/x").is(404);
        // A new link ends the older one.
        var again = b.book(lesson, day(8), "10:00", "contactId", b.customer("Lost it", newEmail()));
        var one = b.owner.post("/api/bookings/" + again + "/link").ok().body().get("url").asString();
        var two = b.owner.post("/api/bookings/" + again + "/link").ok().body().get("url").asString();
        visitor.get("/api/open/bookings/my/" + one.substring(one.lastIndexOf('/') + 1)).is(404);
        visitor.get("/api/open/bookings/my/" + two.substring(two.lastIndexOf('/') + 1)).ok();
    }

    @Test
    void theNextPersonOnTheWaitingListGetsThePlace() {
        var b = new BookingsDesk(signUp("Waiting"));
        var yoga = b.yoga(1);
        var session = b.session(yoga, day(5), "10:00");
        var first = b.join(yoga, session, 1).ok().body().get("id").asString();
        var page = b.page();
        String anna = newEmail(), bert = newEmail();
        for (var email : List.of(anna, bert, anna)) new Browser().post(page + "/wait", with("service", yoga, "session", session, "name", "Waits " + email, "email", email)).ok();
        assertThat(everything().sql("SELECT count(*) FROM bookings.waiting WHERE session_id = ?::uuid").param(session).query(Integer.class).single()).isEqualTo(2);

        b.act(BOOKING, first, "cancel").ok();
        worker.runWaiting();
        assertThat(mail(anna)).contains("this is free now").contains("Yoga");
        assertThat(mails(bert)).isZero();
        // It is kept for her, so nobody else can take it meanwhile.
        b.join(yoga, session, 1).is(422);
        var offer = "/api/open/bookings/offer/" + link(anna);
        assertThat(new Browser().get(offer).ok().body().get("service").asString()).isEqualTo("Yoga");

        // She does not answer. Then it is Bert's turn.
        everything().sql("UPDATE bookings.hold SET ends_at = now() - interval '1 second' WHERE session_id = ?::uuid").param(session).update();
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'bookings.offer_ended' AND status = 'waiting'").update();
        worker.runWaiting();
        new Browser().post(offer).is(409);
        assertThat(mail(bert)).contains("this is free now");
        var his = "/api/open/bookings/offer/" + link(bert);
        assertThat(new Browser().post(his).ok().body().get("number").asString()).startsWith("BKG-");
        new Browser().post(his).is(409);
        assertThat(everything().sql("SELECT state FROM bookings.waiting WHERE session_id = ?::uuid ORDER BY created_at").param(session).query(String.class).list()).containsExactly("CLOSED", "BOOKED");

        // The same for a free time of a person, on any day they asked for.
        var lesson = b.service();
        var booked = b.book(lesson, day(6), "15:00");
        var cora = newEmail();
        new Browser().post(page + "/wait", with("service", lesson, "from", day(5), "to", day(8), "name", "Cora", "email", cora)).ok();
        b.edit(BOOKING, booked, "time", "11:00").ok();
        worker.runWaiting();
        assertThat(mail(cora)).contains("15:00 (Asia/Dhaka time)");
        b.tryBook(lesson, day(6), "15:00").is(422);
    }

    @Test
    void customersGetOneReminderForTheAgreedTime() {
        var b = new BookingsDesk(signUp("Reminders"));
        var lesson = b.service();
        var email = newEmail();
        var id = b.book(lesson, day(5), "10:00", "contactId", b.customer("Rita", email));
        b.edit(BOOKING, id, "time", "15:00").ok();
        assertThat(mails(email)).isEqualTo(2);
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'bookings.remind' AND company_id = ?").param(b.owner.companyId()).update();
        worker.runWaiting();
        // The reminder for the old time stayed silent.
        assertThat(mails(email)).isEqualTo(3);
        assertThat(mail(email)).contains("We look forward to seeing you.").contains("15:00").contains("use the link in our first email");
        everything().sql("UPDATE platform.job SET status = 'waiting', run_at = now(), payload = jsonb_build_object('booking', ?, 'startsAt', (SELECT to_char(starts_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') FROM bookings.booking WHERE id = ?::uuid)) WHERE kind = 'bookings.remind' AND company_id = ?")
                .params(id, id, b.owner.companyId()).update();
        worker.runWaiting();
        assertThat(mails(email)).isEqualTo(3);
    }

    // ---- the desk

    /** As if this booking had been made for a time that has passed. */
    private static void past(String booking) {
        everything().sql("UPDATE bookings.booking SET date = date - 10, starts_at = starts_at - interval '10 days', ends_at = ends_at - interval '10 days' WHERE id = ?::uuid").param(booking).update();
    }

    @Test
    void walkInsCheckInNoShowAndFinished() {
        var b = new BookingsDesk(signUp("Desk"));
        var lesson = b.service("noticeHours", 24);
        var walk = b.owner.post("/api/bookings/walk-in", with("serviceId", lesson, "name", "Off the street", "outsideHours", true)).ok().body().get("id").asString();
        assertThat(b.text(walk, "state")).isEqualTo("ARRIVED");
        assertThat(b.text(walk, "channel")).isEqualTo("WALK_IN");
        b.owner.post("/api/bookings/walk-in", with("serviceId", lesson, "name", "Another", "outsideHours", true)).is(422);
        b.act(BOOKING, walk, "finish").ok();
        b.edit(BOOKING, walk, "people", 1).is(422);

        var later = b.book(lesson, day(3), "10:00");
        b.act(BOOKING, later, "no_show").is(409);
        b.act(BOOKING, later, "arrive").ok();
        b.act(BOOKING, later, "back").ok();
        past(later);
        b.act(BOOKING, later, "no_show").ok();
        assertThat(b.text(later, "state")).isEqualTo("NO_SHOW");
        b.act(BOOKING, later, "back").ok();
        b.act(BOOKING, later, "finish").ok();
        assertThat(b.owner.post("/api/records/" + BOOKING + "/" + later + "/archive").status()).isNotEqualTo(200);
    }

    @Test
    void onlyThoseWhoMayGoAroundTheRules() {
        var b = new BookingsDesk(signUp("Rules"));
        var staff = addMember(b.owner, "Staff");
        var lesson = b.service("noticeHours", 72, "windowDays", 10);
        assertThat(b.tryBook(staff, lesson, day(1), "10:00").is(422).body().toString()).contains("at least 72 hours ahead");
        assertThat(b.tryBook(staff, lesson, day(20), "10:00").is(422).body().toString()).contains("at most 10 days ahead");
        assertThat(b.tryBook(staff, lesson, day(5), "20:00", "outsideHours", true).is(422).body().toString()).contains("do not have permission");
        var theirs = b.tryBook(staff, lesson, day(5), "10:00").ok().body().get("id").asString();
        b.book(lesson, day(1), "10:00");
        b.book(lesson, day(20), "10:00");
        assertThat(staff.get("/api/bookings/free?service=" + lesson + "&from=" + day(1) + "&days=1").ok().body().get("days").get(0).get("times")).isEmpty();
        // Staff change their own bookings only, and touch no money or settings.
        var others = b.book(lesson, day(6), "10:00");
        staff.post("/api/bookings/" + others + "/cancel", with()).is(403);
        staff.post("/api/bookings/" + theirs + "/cancel", with("keepNothing", true)).is(403);
        staff.post("/api/bookings/" + theirs + "/payments", with("amount", 5)).is(403);
        staff.post("/api/bookings/" + theirs + "/invoice").is(403);
        staff.get("/api/bookings/settings").is(403);
        staff.get("/api/reports/bookings.income").is(403);
        staff.post("/api/bookings/" + theirs + "/cancel", with()).ok();
        assertThat(staff.get("/api/bookings/calendar?from=" + day(6)).ok().body().get("blocks")).isNotEmpty();
        // Another company sees nothing of it.
        var stranger = signUp("Stranger");
        stranger.get("/api/records/" + BOOKING + "/" + others).is(404);
        stranger.get("/api/bookings/" + others + "/money").is(404);
        assertThat(stranger.get("/api/bookings/calendar?from=" + day(6)).ok().body().get("blocks")).isEmpty();
    }

    @Test
    void anImportOrTheApiFollowsTheSameRules() {
        var b = new BookingsDesk(signUp("Same rules"));
        var lesson = b.service();
        var customer = b.customer("Api", null);
        assertThat(b.owner.post("/api/records/" + BOOKING, with("serviceId", lesson, "contactId", customer)).is(422).body().get("fields").has("time")).isTrue();
        assertThat(b.tryBook(lesson, day(3), "9 am").is(422).body().toString()).contains("Enter a time such as");
        // What the system decides cannot be sent along.
        var id = b.book(lesson, day(3), "10:00", "contactId", customer, "state", "DONE", "kept", 500, "timeZone", "Mars");
        assertThat(b.text(id, "state")).isEqualTo("BOOKED");
        assertThat(b.text(id, "timeZone")).isEqualTo("Asia/Dhaka");
        assertThat(b.tryBook(b.yoga(3), day(3), "10:00").is(422).body().toString()).contains("Choose which date of this class.");
        b.owner.put("/api/records/" + CONTACT + "/" + customer, Map.of("version", b.get(CONTACT, customer).get("version").asInt(), "values", Map.of("blocked", true, "blockReason", "Does not pay"))).ok();
        assertThat(b.tryBook(lesson, day(4), "10:00", "contactId", customer).is(422).body().toString()).contains("Does not pay");
    }

    // ---- money

    private static BigDecimal amount(JsonNode node, String field) { return new BigDecimal(node.get(field).asString()); }

    @Test
    void theCustomerPaysOnTheirPageAndMoneyGoesBackToTheCard() {
        var owner = signUp("Card visits");
        var books = new Books(owner);
        var b = new BookingsDesk(owner);
        var lesson = b.service("price", 200, "depositPercent", 25);
        var email = newEmail();
        var id = b.book(lesson, day(3), "10:00", "contactId", b.customer("Card payer", email));
        var page = "/api/open/bookings/my/" + link(email);
        var guest = new Browser();
        assertThat(guest.get(page).ok().body().get("pay").isNull()).isTrue();
        owner.post("/api/connections", Map.of("connector", "fake-payment", "settings", Map.of("account", "a", "key", "k"))).ok();
        assertThat(guest.get(page).ok().body().get("pay").asString()).isEqualTo("BDT 50.00");
        assertThat(guest.get(page).ok().body().get("payAll").asString()).isEqualTo("BDT 200.00");
        var url = guest.post(page + "/pay", Map.of("all", false)).ok().body().get("url").asString();
        assertThat(guest.download("GET", java.net.URI.create(url).getPath(), null).headers().firstValue("Location").orElseThrow()).contains("/open/bookings/my/").endsWith("paid=yes");
        assertThat(guest.get(page).ok().body().get("paid").asString()).isEqualTo("BDT 50.00");
        assertThat(guest.get(page).ok().body().get("pay").asString()).isEqualTo("BDT 150.00");

        b.act(BOOKING, id, "cancel").ok();
        var clearing = books.account("1040");
        owner.post("/api/bookings/" + id + "/refunds", with("amount", 50, "accountId", clearing, "method", "CARD")).ok();
        worker.runWaiting();
        assertThat(amount(owner.get("/api/bookings/" + id + "/money").ok().body(), "paid")).isEqualByComparingTo("0");
        assertThat(books.report("trial_balance", "on=2099-12-31").toString()).doesNotContain("Online payments on their way");
        books.check();
    }

    @Test
    void depositsPaymentsAndInvoicesAreInTheBooks() {
        var owner = signUp("Money");
        var books = new Books(owner);
        var b = new BookingsDesk(owner);
        var tax = books.tax("VAT 15%");
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Visit", "symbol", "v"));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Lesson item", "code", "LESSON", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", 230, "taxGroupId", tax));
        var lesson = b.service("price", null, "itemId", item, "depositPercent", 50);
        var customer = b.customer("Payer", newEmail());
        var id = b.book(lesson, day(3), "10:00", "contactId", customer);
        var url = "/api/bookings/" + id;
        assertThat(amount(b.values(id), "price")).isEqualByComparingTo("230");
        assertThat(amount(b.values(id), "deposit")).isEqualByComparingTo("115");

        assertThat(watch(owner, "bookings.deposits")).contains("Payer");
        owner.post(url + "/payments", with("amount", 500, "accountId", books.account("1000"))).is(422);
        owner.post(url + "/payments", with("amount", 115)).is(422);
        var partial = with("amount", 55, "accountId", books.account("1000"), "method", "CASH", "requestId", UUID.randomUUID());
        var receipt = owner.post(url + "/payments", partial).ok().body().get("id").asString();
        assertThat(owner.post(url + "/payments", partial).ok().body().get("id").asString()).isEqualTo(receipt);
        owner.post(url + "/payments", with("amount", 56, "accountId", books.account("1000"), "method", "CASH", "requestId", partial.get("requestId"))).is(409);
        assertThat(amount(owner.get(url + "/money").ok().body(), "depositDue")).isEqualByComparingTo("60");
        b.edit(BOOKING, id, "time", "11:00").ok();
        assertThat(amount(owner.get(url + "/money").ok().body(), "depositDue")).isEqualByComparingTo("60");
        owner.post(url + "/payments", with("amount", 60, "accountId", books.account("1000"), "method", "CASH")).ok();
        assertThat(watch(owner, "bookings.deposits")).doesNotContain("Payer");
        // The deposit is money we owe the customer until the invoice uses it.
        var until = "on=2099-12-31";
        assertThat(books.figure(books.report("trial_balance", until), "Cash", 1)).isEqualByComparingTo("115");
        books.check();
        owner.post(url + "/invoice").is(409);

        past(id);
        b.act(BOOKING, id, "finish").ok();
        var invoice = owner.post(url + "/invoice").ok().body().get("id").asString();
        owner.post(url + "/invoice").is(409);
        assertThat(amount(books.get("accounting.invoice", invoice), "total")).isEqualByComparingTo("230");
        assertThat(amount(books.get("accounting.invoice", invoice), "tax")).isEqualByComparingTo("30");
        books.act("accounting.invoice", invoice, "post").ok();
        assertThat(amount(books.get("accounting.invoice", invoice), "balance")).isEqualByComparingTo("115");
        // The rest is paid to the invoice itself.
        owner.post(url + "/payments", with("amount", 115, "accountId", books.account("1020"), "method", "BANK", "reference", "TRX 1")).ok();
        assertThat(books.get("accounting.invoice", invoice).get("state").asString()).isEqualTo("PAID");
        var money = owner.get(url + "/money").ok().body();
        assertThat(amount(money, "left")).isZero();
        assertThat(money.get("payments")).hasSize(3);
        assertThat(owner.post(url + "/refunds", with("amount", 10, "accountId", books.account("1000"))).is(422).body().toString()).contains("nothing to give back");
        b.act(BOOKING, id, "back").is(409);
        books.check();

        assertThat(owner.get("/api/reports/bookings.income?from=" + day(-30) + "&to=" + day(30)).ok().body().get("result").get("rows").toString()).contains("Lesson", "230");
    }

    private static String watch(Browser owner, String key) {
        for (var w : owner.get("/api/morning").ok().body()) if (w.get("key").asString().equals(key)) return w.toString();
        return "";
    }

    @Test
    void aLateCancellationKeepsThePartOfTheDepositThatTheRuleSays() {
        var owner = signUp("Late");
        var books = new Books(owner);
        var b = new BookingsDesk(owner);
        var rule = Fill.add(owner, "bookings.cancel_rule", Map.of("name", "Half", "freeHours", 72, "keepPercent", 50));
        var lesson = b.service("cancelRuleId", rule, "depositPercent", 40);
        var cash = books.account("1000");

        // In time: everything goes back.
        var early = b.book(lesson, day(10), "10:00");
        owner.post("/api/bookings/" + early + "/payments", with("amount", 40, "accountId", cash)).ok();
        b.act(BOOKING, early, "cancel").ok();
        assertThat(amount(owner.get("/api/bookings/" + early + "/money").ok().body(), "giveBack")).isEqualByComparingTo("40");
        owner.post("/api/bookings/" + early + "/refunds", with("amount", 41, "accountId", cash)).is(422);
        owner.post("/api/bookings/" + early + "/refunds", with("amount", 40, "accountId", cash)).ok();
        assertThat(amount(owner.get("/api/bookings/" + early + "/money").ok().body(), "giveBack")).isZero();
        owner.post("/api/bookings/" + early + "/refunds", with("amount", 1, "accountId", cash)).is(422);

        // Late, by the customer: half of the paid deposit stays, and becomes income with an invoice.
        var email = newEmail();
        var late = b.book(lesson, day(2), "10:00", "contactId", b.customer("Late one", email));
        owner.post("/api/bookings/" + late + "/payments", with("amount", 40, "accountId", cash)).ok();
        var mine = "/api/open/bookings/my/" + link(email);
        assertThat(new Browser().get(mine).ok().body().get("keeps").asString()).isEqualTo("BDT 20.00");
        new Browser().post(mine + "/cancel").ok();
        assertThat(mail(email)).contains("we keep BDT 20.00 of the deposit");
        var money = owner.get("/api/bookings/" + late + "/money").ok().body();
        assertThat(amount(money, "kept")).isEqualByComparingTo("20");
        assertThat(amount(money, "giveBack")).isEqualByComparingTo("20");
        var invoice = owner.post("/api/bookings/" + late + "/invoice").ok().body().get("id").asString();
        books.act("accounting.invoice", invoice, "post").ok();
        assertThat(books.get("accounting.invoice", invoice).get("state").asString()).isEqualTo("PAID");
        owner.post("/api/bookings/" + late + "/refunds", with("amount", 20, "accountId", cash)).ok();
        books.check();
        assertThat(books.figure(books.report("trial_balance", "on=2099-12-31"), "Cash", 1)).isEqualByComparingTo("20");

        // Someone who may, lets it go.
        var kind = b.book(lesson, day(2), "15:00");
        owner.post("/api/bookings/" + kind + "/payments", with("amount", 40, "accountId", cash)).ok();
        owner.post("/api/bookings/" + kind + "/cancel", with("keepNothing", true)).ok();
        assertThat(amount(b.values(kind), "kept")).isZero();

        // Without a payment there is nothing to keep.
        var unpaid = b.book(lesson, day(2), "11:00");
        past(unpaid);
        b.act(BOOKING, unpaid, "no_show").ok();
        assertThat(amount(b.values(unpaid), "kept")).isZero();
        var report = owner.get("/api/reports/bookings.no_shows?from=" + day(-30) + "&to=" + day(30)).ok().body().get("result").get("rows");
        assertThat(report.get(0).get("values")).extracting(v -> v.asString()).containsExactly("Lesson", "0", "1", "100.0", "3", "2");
    }

    @Test
    void reportsCountHoursAndUse() {
        var b = new BookingsDesk(signUp("Use"));
        var lesson = b.service();
        b.book(lesson, day(3), "10:00");
        b.book(lesson, day(3), "11:00");
        b.act(BOOKING, b.book(lesson, day(3), "12:00"), "cancel").ok();
        var range = "from=" + day(3) + "&to=" + day(3);
        var use = b.owner.get("/api/reports/bookings.use?" + range).ok().body().get("result").get("rows");
        // Seven hours open without lunch, two booked.
        assertThat(use.get(0).get("values")).extracting(v -> v.asString()).startsWith("Ada", "2", "7.00", "2.00", "28.6");
        var busy = b.owner.get("/api/reports/bookings.busy_hours?" + range).ok().body().get("result").get("rows");
        assertThat(busy).hasSize(3);
        assertThat(busy.get(0).get("values").get(0).asString()).isEqualTo("10:00");
        assertThat(busy.get(2).get("values").get(1).asString()).isEqualTo("2");
    }

    @Test
    void aPassIsNeverUsedMoreOftenThanItWasBoughtFor() throws Exception {
        var owner = signUp("Passes");
        var b = new BookingsDesk(owner);
        var books = new Books(owner);
        String lesson = b.service("depositPercent", 50), other = b.service("name", "Other"), rima = b.customer("Rima", null);
        var kind = Fill.add(owner, "bookings.pass_type", with("name", "Two lessons", "price", 150, "visits", 2, "days", 30, "services", List.of(Map.of("serviceId", lesson))));
        var pass = Fill.add(owner, "bookings.pass", with("typeId", kind, "contactId", rima));
        assertThat(b.get("bookings.pass", pass).get("values").get("endsOn").asString()).isEqualTo(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka")).plusDays(29).toString());
        String one = b.book(lesson, day(2), "09:00", "contactId", rima), two = b.book(lesson, day(2), "10:00", "contactId", rima), three = b.book(lesson, day(2), "11:00", "contactId", rima);
        b.act(BOOKING, b.book(other, day(3), "09:00", "contactId", rima), "use_pass").is(409);
        assertThat(owner.get("/api/records/bookings.booking/" + one).ok().body().get("actions").valueStream().map(x -> x.get("key").asString()).toList()).as("the button is on the page").contains("use_pass");
        b.act(BOOKING, b.book(lesson, day(3), "10:00"), "use_pass").is(409);
        b.act(BOOKING, b.book(lesson, day(40), "10:00", "contactId", rima), "use_pass").is(409);

        // Three at the same moment, and two visits.
        var pool = java.util.concurrent.Executors.newFixedThreadPool(3);
        try {
            var done = new ArrayList<Integer>();
            for (var f : pool.invokeAll(java.util.stream.Stream.of(one, two, three).<java.util.concurrent.Callable<Integer>>map(id -> () -> b.act(BOOKING, id, "use_pass").status()).toList())) done.add(f.get());
            assertThat(done).containsExactlyInAnyOrder(200, 200, 409);
        } finally {
            pool.shutdown();
        }
        var paid = java.util.stream.Stream.of(one, two, three).filter(id -> b.values(id).hasNonNull("passId")).toList();
        var left = java.util.stream.Stream.of(one, two, three).filter(id -> !paid.contains(id)).findFirst().orElseThrow();
        assertThat(used(b, pass)).isEqualTo(2);
        assertThat(Books.number(b.values(paid.getFirst()).get("price"))).isZero();
        b.edit(BOOKING, paid.getFirst(), "date", day(40), "time", "09:00").is(422);
        b.edit(BOOKING, paid.getFirst(), "price", 10).is(422);
        b.act("bookings.pass", pass, "cancel").is(409);

        // Cancelled in time gives the visit back, and taking the pass off gives the price back.
        b.act(BOOKING, paid.getFirst(), "cancel").ok();
        assertThat(used(b, pass)).isEqualTo(1);
        b.act(BOOKING, left, "use_pass").ok();
        b.act(BOOKING, left, "drop_pass").ok();
        assertThat(Books.number(b.values(left).get("price"))).isEqualByComparingTo("100");
        assertThat(Books.number(b.values(left).get("deposit"))).isEqualByComparingTo("50");
        assertThat(used(b, pass)).isEqualTo(1);

        b.act("bookings.pass", pass, "bill").ok();
        b.act("bookings.pass", pass, "bill").is(409);
        var invoice = b.get("bookings.pass", pass).get("values").get("invoiceId").asString();
        assertThat(Books.number(b.get("accounting.invoice", invoice).get("values").get("total"))).isEqualByComparingTo("150");
        books.check();
    }

    @Test
    void aCustomerUsesTheirOwnPassFromThePrivateLink() {
        var owner = signUp("Own pass");
        var b = new BookingsDesk(owner);
        String lesson = b.service("depositPercent", 50), email = newEmail(), rima = b.customer("Rima", email);
        var kind = Fill.add(owner, "bookings.pass_type", with("name", "Two lessons", "price", 150, "visits", 1, "days", 30, "services", List.of(Map.of("serviceId", lesson))));
        var one = b.book(lesson, day(2), "09:00", "contactId", rima);
        var mine = "/api/open/bookings/my/" + link(email);
        var visitor = new Browser();
        assertThat(visitor.get(mine).ok().body().get("pass").isNull()).isTrue();
        visitor.post(mine + "/pass").is(409);
        var pass = Fill.add(owner, "bookings.pass", with("typeId", kind, "contactId", rima));
        assertThat(visitor.get(mine).ok().body().get("pass").asString()).startsWith("Two lessons, 1 visit left, until ");
        var after = visitor.post(mine + "/pass").ok().body();
        assertThat(after.get("withPass").asBoolean()).isTrue();
        assertThat(after.get("pass").isNull() && after.get("price").isNull()).isTrue();
        visitor.post(mine + "/pass").is(409);
        assertThat(used(b, pass)).isEqualTo(1);
        // Cancelled in time gives the visit back.
        visitor.post(mine + "/cancel").ok();
        assertThat(used(b, pass)).isZero();
        assertThat(b.values(one).get("state").asString()).isEqualTo("CANCELLED");
    }

    @Test
    void thePriceOfAPassCountsWhileItIsUsed() {
        var owner = signUp("Pass income");
        var b = new BookingsDesk(owner);
        var books = new Books(owner);
        String lesson = b.service(), rima = b.customer("Rima", null);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"));
        var ids = new java.util.HashMap<String, String>();
        for (var way : List.of("DAYS", "VISITS", "INVOICE")) {
            var kind = Fill.add(owner, "bookings.pass_type", with("name", "Pass " + way, "price", 400, "visits", 4, "days", 100, "income", way, "services", List.of(Map.of("serviceId", lesson))));
            ids.put(way, Fill.add(owner, "bookings.pass", with("typeId", kind, "contactId", rima)));
            b.act("bookings.pass", ids.get(way), "bill").ok();
            b.act("accounting.invoice", b.get("bookings.pass", ids.get(way)).get("values").get("invoiceId").asString(), "post").ok();
        }
        assertThat(waiting(owner)).isEqualByComparingTo("800");
        assertThat(b.get("bookings.pass", ids.get("INVOICE")).get("values").get("setAside").isNull()).isTrue();
        books.check();

        // As if 100 days had begun long enough ago that a month end lies inside. One visit was before it.
        var month = today.equals(today.with(java.time.temporal.TemporalAdjusters.lastDayOfMonth())) ? today : today.withDayOfMonth(1).minusDays(1);
        everything().sql("UPDATE bookings.pass SET starts_on = ?::date, ends_on = ?::date WHERE company_id = ?").param(month.minusDays(24).toString()).param(month.plusDays(75).toString()).param(owner.companyId()).update();
        var visit = b.book(lesson, day(2), "09:00", "contactId", rima);
        everything().sql("UPDATE bookings.booking SET pass_id = ?::uuid, pass_visits = 1, date = ?::date WHERE id = ?::uuid").param(ids.get("VISITS")).param(month.toString()).param(visit).update();
        owner.daily();
        assertThat(Books.number(b.get("bookings.pass", ids.get("DAYS")).get("values").get("earned"))).isEqualByComparingTo("100");
        assertThat(Books.number(b.get("bookings.pass", ids.get("VISITS")).get("values").get("earned"))).isEqualByComparingTo("100");
        assertThat(waiting(owner)).isEqualByComparingTo("600");
        owner.daily();
        assertThat(waiting(owner)).as("a month counts once").isEqualByComparingTo("600");

        // One ends, and the other is credited in full: 300 still waited, 100 had counted already.
        everything().sql("UPDATE bookings.pass SET ends_on = ?::date WHERE id = ?::uuid").param(today.minusDays(1).toString()).param(ids.get("DAYS")).update();
        b.act("accounting.invoice", b.get("bookings.pass", ids.get("VISITS")).get("values").get("invoiceId").asString(), "credit").ok();
        var credit = everything().sql("SELECT id::text FROM accounting.invoice WHERE kind = 'CREDIT' AND company_id = ?").param(owner.companyId()).query(String.class).single();
        b.act("accounting.invoice", credit, "post").ok();
        assertThat(waiting(owner)).as("only the pass by day still waits").isEqualByComparingTo("300");
        owner.daily();
        assertThat(waiting(owner)).isZero();
        // Two passes of 400 are income, the credited one left nothing.
        assertThat(everything().sql("SELECT sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' JOIN accounting.account a ON a.id = l.account_id WHERE a.kind = 'INCOME' AND l.company_id = ?")
                .param(owner.companyId()).query(java.math.BigDecimal.class).single()).isEqualByComparingTo("800");
        books.check();
    }

    private java.math.BigDecimal waiting(Browser owner) {
        return everything().sql("SELECT coalesce(sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)), 0) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id WHERE a.role = 'DEFERRED' AND l.company_id = ?").param(owner.companyId()).query(java.math.BigDecimal.class).single();
    }

    private static int used(BookingsDesk b, String pass) { return b.get("bookings.pass", pass).get("values").get("used").asInt(); }

    @Test
    void someTimesCostMoreOrLess() {
        var b = new BookingsDesk(signUp("Prices by time"));
        var cut = b.service("name", "Cut", "price", 100);
        var day = day(5);
        Fill.add(b.owner, "bookings.price_rule", with("name", "Every morning", "percent", 50, "fromTime", "09:00", "toTime", "11:00", "active", true));
        Fill.add(b.owner, "bookings.price_rule", with("name", "Cheap cut", "serviceId", cut, "percent", -10, "fromTime", "10:00", "toTime", "11:00", "days", List.of(Map.of("weekday", day.getDayOfWeek().name())), "active", true));
        b.owner.post("/api/records/bookings.price_rule", with("name", "Wrong", "percent", 0)).is(422);
        b.owner.post("/api/records/bookings.price_rule", with("name", "Wrong", "percent", 10, "fromTime", "12:00", "toTime", "09:00")).is(422);
        var early = b.book(cut, day, "09:00");
        assertThat(amount(b.values(early), "price")).isEqualByComparingTo("150");
        // The rule of the service itself goes first.
        assertThat(amount(b.values(b.book(cut, day, "10:00")), "price")).isEqualByComparingTo("90");
        assertThat(amount(b.values(b.book(cut, day, "14:00")), "price")).isEqualByComparingTo("100");
        b.edit(BOOKING, early, "time", "15:00").ok();
        assertThat(amount(b.values(early), "price")).isEqualByComparingTo("100");
    }

    @Test
    void customersCheckInThemselvesAndTheWaitingRoomShowsWhoIsCalled() {
        var b = new BookingsDesk(signUp("Waiting room"));
        var service = b.service("name", "Check", "needs", List.of(need("Place", b.room)));
        var customer = b.customer("Rosa Maria Lind", null);
        var id = b.book(service, day(3), "10:00", "contactId", customer);
        var link = b.owner.post("/api/bookings/" + id + "/link").ok().body().get("url").asString();
        var mine = "/api/open/bookings/my/" + link.substring(link.lastIndexOf('/') + 1);
        var outside = new Browser();
        assertThat(outside.get(mine).ok().body().get("mayArrive").asBoolean()).isFalse();
        outside.post(mine + "/arrive").is(409);
        everything().sql("UPDATE bookings.booking SET starts_at = now() + interval '10 minutes', ends_at = now() + interval '40 minutes' WHERE id = ?::uuid").param(id).update();
        assertThat(b.owner.get("/api/bookings/waiting-room").ok().body().get("waiting")).isEmpty();
        assertThat(outside.post(mine + "/arrive").ok().body().get("state").asString()).isEqualTo("ARRIVED");
        outside.post(mine + "/arrive").is(409);
        var waiting = b.owner.get("/api/bookings/waiting-room").ok().body().get("waiting").get(0);
        assertThat(waiting.get("name").asString()).isEqualTo("Rosa L.");
        assertThat(waiting.get("calledAt").isNull()).isTrue();
        b.act(BOOKING, id, "call").ok();
        waiting = b.owner.get("/api/bookings/waiting-room").ok().body().get("waiting").get(0);
        assertThat(waiting.get("calledAt").isNull()).isFalse();
        assertThat(waiting.get("place").asString()).isEqualTo("Blue room");
        outside.get("/api/bookings/waiting-room").is(401);
    }

    @Test
    void whoDoesNotComePaysOnlyWhatTheyAgreedTo() {
        var b = new BookingsDesk(signUp("No show"));
        b.owner.post("/api/records/bookings.cancel_rule", Map.of("name", "Bad", "noShowFee", 0)).is(422);
        var rule = Fill.add(b.owner, "bookings.cancel_rule", Map.of("name", "Fee", "noShowFee", 40));
        var lesson = b.service("cancelRuleId", rule, "depositPercent", 20);
        var page = b.page();
        var visitor = new Browser();
        var held = visitor.post(page + "/hold", with("service", lesson, "date", day(4), "time", "15:00")).ok().body();
        assertThat(held.get("fee").asString()).isEqualTo("BDT 40.00");
        var hold = held.get("hold").asString();
        b.edit("bookings.cancel_rule", rule, "noShowFee", 65).ok();
        assertThat(visitor.post(page + "/book", with("hold", hold, "name", "Nora", "email", newEmail())).is(422).body().get("fields").has("agreed")).isTrue();
        var number = visitor.post(page + "/book", with("hold", hold, "name", "Nora", "email", newEmail(), "agreed", true)).ok().body().get("number").asString();
        var id = everything().sql("SELECT id::text FROM bookings.booking WHERE company_id = ? AND number = ?").params(b.owner.companyId(), number).query(String.class).single();
        var cash = new Books(b.owner).account("1000");
        b.owner.post("/api/bookings/" + id + "/payments", with("amount", 20, "accountId", cash, "method", "CASH")).ok();
        var secondHold = visitor.post(page + "/hold", with("service", lesson, "date", day(4), "time", "16:00")).ok().body().get("hold").asString();
        var waiver = visitor.post(page + "/book", with("hold", secondHold, "name", "Ada", "email", newEmail(), "agreed", true)).ok().body().get("number").asString();
        var waivedId = everything().sql("SELECT id::text FROM bookings.booking WHERE company_id = ? AND number = ?").params(b.owner.companyId(), waiver).query(String.class).single();
        past(waivedId);
        b.act(BOOKING, waivedId, "no_show").ok();
        b.act(BOOKING, waivedId, "waive_fee").ok();
        b.act(BOOKING, waivedId, "waive_fee").is(409);
        var waived = b.owner.get("/api/bookings/" + waivedId + "/money").ok().body();
        assertThat(amount(waived.get("consent"), "agreedFee")).isEqualByComparingTo("65");
        assertThat(waived.get("consent").get("waivedAt").isString()).isTrue();
        b.owner.post("/api/bookings/" + waivedId + "/invoice").is(409);
        var desk = b.book(lesson, day(4), "11:00", "contactId", b.customer("At the desk", null));
        everything().sql("UPDATE bookings.booking SET starts_at = now() - interval '2 hours', ends_at = now() - interval '1 hour' WHERE id = ?::uuid").param(id).update();
        everything().sql("UPDATE bookings.booking SET starts_at = now() - interval '4 hours', ends_at = now() - interval '3 hours' WHERE id = ?::uuid").param(desk).update();
        b.act(BOOKING, id, "no_show").ok();
        b.act(BOOKING, desk, "no_show").ok();
        // Nobody agreed to a fee for the booking that we made ourselves.
        b.owner.post("/api/bookings/" + desk + "/invoice").is(409);
        b.act(BOOKING, desk, "waive_fee").is(409);
        var invoice = b.owner.post("/api/bookings/" + id + "/invoice").ok().body().get("id").asString();
        var values = b.owner.get("/api/records/accounting.invoice/" + invoice).ok().body().get("record").get("values");
        assertThat(Books.number(values.get("total"))).isEqualByComparingTo("40");
        assertThat(values.get("lines").get(0).get("description").asString()).startsWith("Fee for not coming");
        b.owner.post("/api/bookings/" + id + "/invoice").is(409);
        b.act("accounting.invoice", invoice, "post").ok();
        var open = b.owner.get("/api/bookings/" + id + "/money").ok().body();
        assertThat(amount(open.get("invoice"), "balance")).isEqualByComparingTo("20");
        b.act(BOOKING, id, "waive_fee").is(409);
    }

    @Test
    void theCustomerAnswersQuestionsBeforeTheVisit() {
        var b = new BookingsDesk(signUp("Forms"));
        b.owner.post("/api/records/bookings.service", with("name", "Bad", "minutes", 60, "needs", List.of(BookingsDesk.need("Teacher", b.ada)), "questions", List.of(Map.of("question", "Size?", "kind", "CHOICE", "choices", "S")))).is(422);
        var lesson = b.service("questions", List.of(Map.of("question", "Any allergies?", "needed", true), Map.of("question", "Size?", "kind", "CHOICE", "choices", "S, M, L")), "agreement", "I come on my own risk.");
        var visitor = new Browser();
        var page = b.page();
        var hold = visitor.post(page + "/hold", with("service", lesson, "date", day(4), "time", "15:00")).ok().body().get("hold").asString();
        var email = newEmail();
        visitor.post(page + "/book", with("hold", hold, "name", "Nora", "email", email)).ok();
        assertThat(mail(email)).contains("a few questions");
        var mine = "/api/open/bookings/my/" + link(email);
        var questions = visitor.get(mine).ok().body().get("form").get("questions");
        String allergies = questions.get(0).get("id").asString(), size = questions.get(1).get("id").asString();
        var wrong = visitor.post(mine + "/form", with("name", "", "answers", Map.of(size, "XL"))).is(422).body().get("fields");
        assertThat(java.util.stream.Stream.of("name", "agreed", allergies, size).allMatch(wrong::has)).isTrue();
        assertThat(visitor.post(mine + "/form", with("name", "Nora", "agreed", true, "answers", Map.of(allergies, "Peanuts"))).ok().body().get("form").get("sentAt").isNull()).isFalse();

        // Other questions later change nothing about what was answered.
        b.edit("bookings.service", lesson, "questions", List.of(), "agreement", "Something else").ok();
        var id = everything().sql("SELECT id::text FROM bookings.booking WHERE company_id = ?").param(b.owner.companyId()).query(String.class).single();
        var filled = b.owner.get("/api/bookings/" + id + "/form").ok().body().get("filled");
        assertThat(filled.get("agreement").asString()).isEqualTo("I come on my own risk.");
        assertThat(filled.get("answers").get(0).get("answer").asString()).isEqualTo("Peanuts");
        assertThat(filled.get("answers").get(1).get("answer").isNull()).isTrue();
        assertThat(b.owner.get("/api/records/bookings.booking/" + id + "/history").ok().body().toString()).contains("form filled in").doesNotContain("Peanuts");
    }

    private int plainForm(String path) {
        try {
            return java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + path)).header("Content-Type", "text/plain")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build(), java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void othersTakeOverWhenSomebodyIsAway() {
        var owner = signUp("Stand in");
        var b = new BookingsDesk(owner);
        var bea = b.resource("Bea", "PERSON");
        var cut = b.service("name", "Cut", "needs", List.of(need("Stylist", b.ada), need("Stylist", bea)));
        var alone = b.service("name", "Only Ada", "needs", List.of(need("Expert", b.ada)));
        var day = day(3);
        var ann = b.book(cut, day, "10:00", "resources", List.of(Map.of("resourceId", b.ada)));
        var only = b.book(alone, day, "14:00");
        // At this time Bea is busy herself.
        b.book(cut, day, "12:00", "resources", List.of(Map.of("resourceId", bea)));
        var busy = b.book(cut, day, "12:00", "resources", List.of(Map.of("resourceId", b.ada)));
        var road = "/api/bookings/stand-ins?resource=" + b.ada + "&from=" + day + "&to=" + day;
        var jobs = owner.get(road).ok().body().get("jobs");
        assertThat(jobs.valueStream().map(j -> j.get("id").asString()).toList()).containsExactly(ann, busy, only);
        assertThat(jobs.get(0).get("suggested").asString()).isEqualTo(bea);
        assertThat(jobs.get(1).get("options")).isEmpty();
        assertThat(jobs.get(2).get("suggested").isNull()).isTrue();
        var change = Map.of("type", "booking", "id", ann, "version", jobs.get(0).get("version").asInt(), "to", bea);
        owner.post("/api/bookings/stand-ins", Map.of("resource", b.ada, "from", day, "to", day, "changes", List.of(change), "away", "Ill")).is(409);
        assertThat(b.values(ann).get("resources").toString()).contains(b.ada);
        owner.post("/api/bookings/stand-ins", Map.of("resource", b.ada, "from", day, "to", day, "changes", List.of(change))).ok();
        assertThat(b.values(ann).get("resources").toString()).contains(bea).doesNotContain(b.ada);
        for (var id : List.of(only, busy)) b.act(BOOKING, id, "cancel").ok();
        owner.post("/api/bookings/stand-ins", Map.of("resource", b.ada, "from", day, "to", day, "changes", List.of(), "away", "Ill")).ok();
        assertThat(b.free(alone, day)).isEmpty();
    }

    @Test
    void oneSpecialistCannotBeBookedAcrossBranchesAtTheSameMoment() throws Exception {
        var owner = signUp("Salon branches");
        var b = new BookingsDesk(owner);
        var north = Fill.add(owner, "organisation.branch", Map.of("name", "North"));
        var south = Fill.add(owner, "organisation.branch", Map.of("name", "South"));
        var person = owner.me().get("userId").asString();
        b.edit(RESOURCE, b.ada, "userId", person, "branchId", north).ok();
        var alias = b.resource("Ada at South", "PERSON");
        b.edit(RESOURCE, alias, "userId", person, "branchId", south).ok();
        var northCut = b.service("name", "North cut", "branchId", north);
        var southCut = b.service("name", "South cut", "branchId", south, "needs", List.of(need("Stylist", alias)));
        var date = day(3);
        assertThat(together(2, i -> b.tryBook(i == 0 ? northCut : southCut, date, "10:00"))).containsExactlyInAnyOrder(200, 422);
        assertThat(b.free(northCut, date)).doesNotContain("10:00");
        assertThat(b.free(southCut, date)).doesNotContain("10:00");
        var move = b.book(northCut, date, "14:00");
        var queue = owner.get("/api/bookings/stand-ins?resource=" + b.ada + "&from=" + date + "&to=" + date).ok().body().get("jobs");
        assertThat(queue.valueStream().filter(row -> row.get("id").asString().equals(move)).findFirst().orElseThrow().get("branch").asString()).isEqualTo("North");
        var path = "/api/bookings/booking/" + move + "/move";
        var version = b.get(BOOKING, move).get("version").asInt();
        owner.post(path, with("version", version, "serviceId", southCut, "time", "10:00")).is(422);
        owner.post(path, with("version", version, "serviceId", southCut, "time", "15:00")).ok();
        assertThat(b.text(move, "branchId")).isEqualTo(south);
        assertThat(b.free(northCut, date)).contains("14:00").doesNotContain("15:00");
    }

    @Test
    void regularCustomersWhoAreDueAreSuggestedForFreeTimes() {
        var owner = signUp("Due");
        var b = new BookingsDesk(owner);
        var cut = b.service("name", "Cut", "needs", List.of(need("Stylist", b.ada)));
        var ann = b.customer("Regular Ann", newEmail());
        for (int i = 0; i < 3; i++) {
            var id = b.book(cut, day(1 + i), "10:00", "contactId", ann);
            everything().sql("ALTER TABLE bookings.booking DISABLE TRIGGER USER; UPDATE bookings.booking SET state = 'DONE', date = current_date - " + (30 * (3 - i)) + " WHERE id = '" + id + "'; ALTER TABLE bookings.booking ENABLE TRIGGER USER").update();
        }
        var found = owner.get("/api/bookings/free-times?service=" + cut + "&days=7").ok().body();
        assertThat(found.get("days")).isNotEmpty();
        assertThat(found.get("guests")).hasSize(1);
        assertThat(found.get("guests").get(0).get("everyDays").asInt()).isEqualTo(30);
        b.book(cut, day(5), "11:00", "contactId", ann);
        assertThat(owner.get("/api/bookings/free-times?service=" + cut + "&days=7").ok().body().get("guests")).isEmpty();
    }

    @Test
    void aSeniorCostsMoreThanAJunior() {
        var owner = signUp("Senior");
        var b = new BookingsDesk(owner);
        var senior = Fill.add(owner, RESOURCE, Map.of("name", "Sena", "kind", "PERSON", "scheduleId", b.schedule, "percent", 20));
        var cut = b.service("name", "Cut", "price", 50, "needs", List.of(need("Stylist", b.ada), need("Stylist", senior)));
        var usual = b.book(cut, day(2), "10:00", "resources", List.of(Map.of("resourceId", b.ada)));
        var dear = b.book(cut, day(2), "10:00", "resources", List.of(Map.of("resourceId", senior)));
        assertThat(Books.number(b.values(usual).get("price"))).isEqualByComparingTo("50");
        assertThat(Books.number(b.values(dear).get("price"))).isEqualByComparingTo("60");
        // When we send somebody else, the agreed price stays.
        b.act(BOOKING, usual, "cancel").ok();
        b.edit(BOOKING, dear, "resources", List.of(Map.of("resourceId", b.ada))).ok();
        assertThat(Books.number(b.values(dear).get("price"))).isEqualByComparingTo("60");
    }

    @Test
    void severalServicesFitInOneVisit() {
        var owner = signUp("Visits");
        var desk = new BookingsDesk(owner);
        // Ada cuts, and needs ten minutes to clean up. Ben does nails.
        String cut = Fill.add(owner, BookingsDesk.SERVICE, Map.of("name", "Cut", "kind", "ONE", "minutes", 60, "cleanMinutes", 10, "stepMinutes", 30, "needs", List.of(BookingsDesk.need("Who", desk.ada))));
        String nails = Fill.add(owner, BookingsDesk.SERVICE, Map.of("name", "Nails", "kind", "ONE", "minutes", 30, "stepMinutes", 30, "needs", List.of(BookingsDesk.need("Who", desk.ben))));
        var day = BookingsDesk.day(3);
        String person = Fill.add(owner, "contacts.contact", Map.of("name", "Nora", "kind", "PERSON", "email", newEmail()));
        // Ben is taken until 10:30, so the cut goes first.
        Fill.add(owner, BookingsDesk.BOOKING, Map.of("serviceId", nails, "contactId", person, "date", day.toString(), "time", "09:00"));
        Fill.add(owner, BookingsDesk.BOOKING, Map.of("serviceId", nails, "contactId", person, "date", day.toString(), "time", "09:30"));
        var plans = owner.get("/api/bookings/visit-times?services=" + nails + "," + cut + "&date=" + day).ok().body().get("plans");
        var first = plans.get(0);
        assertThat(first.get("starts").asString()).isEqualTo("09:00");
        assertThat(first.get("steps").findValuesAsString("name")).containsExactly("Cut", "Nails");
        assertThat(first.get("waiting").asInt()).isZero();
        assertThat(first.get("ends").asString()).isEqualTo("10:30");

        var steps = first.get("steps").valueStream().map(s -> Map.of("service", s.get("service").asString(), "time", s.get("time").asString())).toList();
        String visit = owner.post("/api/bookings/visit", Map.of("contactId", person, "date", day.toString(), "steps", steps)).ok().body().get("visit").asString();
        var made = owner.post("/api/records/bookings.booking/find", Map.of("filters", List.of(Map.of("field", "visit", "operator", "is", "value", visit)))).ok().body().get("rows");
        assertThat(made).hasSize(2);
        assertThat(owner.get("/api/bookings/" + made.get(0).get("id").asString() + "/visit").ok().body()).hasSize(1);
        // The same again is taken, and nothing is left half booked.
        owner.post("/api/bookings/visit", Map.of("contactId", person, "date", day.toString(), "steps", steps)).is(409);
        owner.get("/api/bookings/visit-times?services=" + cut + "&date=" + day).is(422);
    }

    @Test
    void anOnlineVisitCannotAcceptAChangedNoShowFee() {
        var b = new BookingsDesk(signUp("Visit fees"));
        var rule = Fill.add(b.owner, "bookings.cancel_rule", with("name", "Visit fee", "noShowFee", 20));
        var cut = b.service("name", "Cut", "cancelRuleId", rule);
        var nails = b.service("name", "Nails", "needs", List.of(need("Stylist", b.ben)));
        var page = b.page();
        var visitor = new Browser();
        var day = day(4);
        var choices = page + "/visit-times?services=" + cut + "," + nails + "&date=" + day;
        var plan = visitor.get(choices).ok().body().get("plans").get(0);
        assertThat(plan.get("fee").asString()).isEqualTo("BDT 20.00");
        var wishes = plan.get("steps").valueStream().map(s -> with("service", s.get("service").asString(), "time", s.get("time").asString())).toList();
        var ask = with("steps", wishes, "date", day, "name", "Guest", "email", newEmail(), "agreed", true, "price", plan.get("price").asString(), "fee", plan.get("fee").asString());
        b.edit("bookings.cancel_rule", rule, "noShowFee", 30).ok();
        visitor.post(page + "/visit", ask).is(409);
        var newPlan = visitor.get(choices).ok().body().get("plans").get(0);
        ask.put("fee", newPlan.get("fee").asString());
        ask.put("agreed", false);
        visitor.post(page + "/visit", ask).is(422);
        ask.put("agreed", true);
        var visit = visitor.post(page + "/visit", ask).ok().body().get("number").asString();
        var agreed = everything().sql("SELECT no_show_fee FROM bookings.booking WHERE visit = ? AND company_id = ? AND agreed_at IS NOT NULL").params(visit, b.owner.companyId()).query(BigDecimal.class).single();
        assertThat(agreed).isEqualByComparingTo("30");
    }

    @Test
    void thePriceFollowsHowFullTheDayIs() {
        var owner = signUp("Demand");
        var desk = new BookingsDesk(owner);
        String cut = Fill.add(owner, BookingsDesk.SERVICE, Map.of("name", "Cut", "kind", "ONE", "minutes", 60, "stepMinutes", 60, "price", "100", "needs", List.of(BookingsDesk.need("Who", desk.ada))));
        String person = Fill.add(owner, "contacts.contact", Map.of("name", "Nora", "kind", "PERSON"));
        Fill.add(owner, "bookings.price_rule", Map.of("name", "Busy", "percent", "20", "fullFrom", 25, "active", true));
        Fill.add(owner, "bookings.price_rule", Map.of("name", "Early", "percent", "-10", "daysLeast", 14, "active", true));
        owner.post("/api/records/bookings.price_rule", Map.of("name", "Never", "percent", "5", "daysLeast", 14, "daysMost", 3)).is(422);
        java.util.function.BiFunction<Integer, String, String> price = (ahead, time) -> owner.get("/api/records/bookings.booking/" + Fill.add(owner, BookingsDesk.BOOKING, Map.of("serviceId", cut, "contactId", person, "date", BookingsDesk.day(ahead).toString(), "time", time)))
                .ok().body().get("record").get("values").get("price").asString();
        // Seven open hours, so two bookings are 28 %.
        assertThat(price.apply(3, "09:00")).startsWith("100");
        assertThat(price.apply(3, "10:00")).startsWith("100");
        assertThat(price.apply(3, "11:00")).startsWith("120");
        assertThat(price.apply(20, "09:00")).startsWith("90");
    }
}
