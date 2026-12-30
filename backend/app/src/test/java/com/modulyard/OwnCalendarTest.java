package com.modulyard;

import static com.modulyard.BookingsDesk.BOOKING;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A person's own calendar outside keeps them from being booked, and gets their appointments. */
class OwnCalendarTest extends IntegrationTest {

    @Autowired JobWorker worker;
    @Autowired List<Connector> connectors;

    private void connect(Browser owner) { owner.post("/api/connections", Map.of("connector", "fake-calendar", "settings", Map.of("account", "a", "key", "k"))).ok(); }

    static void signIn(Browser who) {
        var state = who.post("/api/own-calendar/sign-in").ok().body().get("url").asString().replaceAll(".*state=([^&]+).*", "$1");
        who.post("/api/own-calendar/signed-in", Map.of("state", state, "code", "practice")).ok();
    }

    private void look(Browser who) {
        who.post("/api/own-calendar/now").ok();
        worker.runWaiting();
    }

    private Map<String, Object> practice(String operation, Map<String, Object> data, String reference) throws Exception {
        return connectors.stream().filter(c -> c.key().equals("fake-calendar")).findFirst().orElseThrow().call(new Connector.Call(operation, data, Map.of("account", "a", "key", "k"), false, reference));
    }

    private int count(Browser who, String table) { return everything().sql("SELECT count(*)::int FROM platform." + table + " WHERE company_id = ?").param(who.companyId()).query(Integer.class).single(); }

    @Test
    void nobodyIsBookedWhileTheirOwnCalendarIsBusy() throws Exception {
        var owner = signUp("Own calendar");
        var b = new BookingsDesk(owner);
        owner.post("/api/own-calendar/sign-in").is(409);
        connect(owner);
        // The registration of the app is for the company; the sign-in is for each person, so the company has none.
        assertThat(owner.get("/api/connections").ok().body().get("connections").get(0).get("signIn").isNull()).isTrue();
        b.edit(BookingsDesk.RESOURCE, b.ada, "userId", owner.me().get("userId").asString()).ok();
        var lesson = b.service();
        var day = LocalDate.now().plusDays(20);
        while (day.getDayOfWeek().getValue() > 5) day = day.plusDays(1);
        assertThat(b.free(lesson, day)).contains("10:00");
        var zone = ZoneId.of(everything().sql("SELECT time_zone FROM platform.company WHERE id = ?").param(owner.companyId()).query(String.class).single());
        var ten = day.atTime(10, 0).atZone(zone).toOffsetDateTime();
        var dentist = practice("put", Map.of("from", ten.toString(), "to", ten.plusHours(1).toString()), "dentist " + owner.companyId()).get("id");

        signIn(owner);
        worker.runWaiting();
        var mine = owner.get("/api/own-calendar").ok().body();
        assertThat(mine.get("service").asString()).contains("Practice");
        assertThat(mine.get("readAt").isNull()).isFalse();
        assertThat(b.free(lesson, day)).doesNotContain("10:00").contains("14:00");
        assertThat(b.tryBook(lesson, day, "10:00").is(422).body().toString()).contains("something else then");
        // The front desk may know better.
        b.act(BOOKING, b.book(lesson, day, "10:00", "outsideHours", true), "cancel").ok();

        // Our own appointment goes there, and is not read back as something that is in the way.
        var visit = b.book(lesson, day, "14:00");
        look(owner);
        assertThat(count(owner, "own_calendar_sent")).isEqualTo(1);
        b.edit(BOOKING, visit, "time", "15:00").ok();
        look(owner);
        assertThat(count(owner, "own_calendar_sent")).isEqualTo(1);
        assertThat(b.free(lesson, day)).contains("14:00").doesNotContain("15:00");
        b.act(BOOKING, visit, "cancel").ok();
        look(owner);
        assertThat(count(owner, "own_calendar_sent")).isZero();
        assertThat(b.free(lesson, day)).contains("15:00");

        practice("remove", Map.of("id", dentist), "gone");
        look(owner);
        assertThat(b.free(lesson, day)).contains("10:00");
        owner.delete("/api/own-calendar").ok();
        assertThat(count(owner, "own_calendar_busy")).isZero();
    }

    @Test
    void theSignInIsPrivateAndEndsWithTheConnection() {
        var owner = signUp("Private calendar");
        connect(owner);
        var url = owner.post("/api/own-calendar/sign-in").ok().body().get("url").asString();
        assertThat(url).contains("/settings/account");
        var state = url.replaceAll(".*state=([^&]+).*", "$1");
        signUp("Another").post("/api/own-calendar/signed-in", Map.of("state", state, "code", "practice")).is(422);
        owner.post("/api/own-calendar/signed-in", Map.of("state", state, "code", "practice")).ok();
        owner.post("/api/own-calendar/signed-in", Map.of("state", state, "code", "practice")).is(422);
        worker.runWaiting();
        // What a person has in their calendar is in no log that others can read.
        assertThat(owner.get("/api/connections/calls").ok().body()).isEmpty();
        var id = owner.get("/api/connections").ok().body().get("connections").get(0).get("id").asString();
        owner.post("/api/connections/" + id + "/test").ok();
        owner.post("/api/connections/" + id + "/sign-in").is(404);
        owner.delete("/api/connections/" + id).ok();
        assertThat(count(owner, "own_calendar")).isZero();
        assertThat(owner.get("/api/own-calendar").ok().body().get("service").isNull()).isTrue();
    }
}
