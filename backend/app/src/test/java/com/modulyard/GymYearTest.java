package com.modulyard;

import static com.modulyard.GymDesk.MEMBER;
import static com.modulyard.SubscriptionsDesk.SUBSCRIPTION;
import static com.modulyard.Fill.with;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A gym for a year: members on the first and the fifth of a month, lockers by the month, and people who stop. */
class GymYearTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private record Member(String id, LocalDate since, boolean locker) {}

    @Test
    void membersAndLockers() {
        var owner = signUp("A year at the gym");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var g = new GymDesk(owner);
            var lockers = new ArrayList<String>();
            for (int i = 0; i < 8; i++) lockers.add(Fill.add(owner, "gym.locker", with("name", "L" + i, "price", 5)));
            var all = new ArrayList<Member>();
            y.live(day -> {
                worker.runWaiting();
                owner.post("/api/gym/lockers/charge").ok();
                for (var m : all) if (day.isAfter(m.since) && day.getDayOfMonth() == m.since.getDayOfMonth()) {
                    y.move("1100", "4000", 40);
                    if (!m.locker) continue;
                    y.pays(MEMBER, m.id, 5);
                    y.invoiced(MEMBER, m.id, 5);
                }
                if ((y.day(1) || y.day(5)) && all.size() < 8 && y.chance(60)) {
                    var id = g.member("Member " + day, "joinedOn", day);
                    y.move("1100", "4000", 40);
                    boolean locker = y.chance(60);
                    if (locker) {
                        Fill.add(owner, GymDesk.RENT, with("lockerId", lockers.removeFirst(), "memberId", id, "firstDay", day));
                        owner.post("/api/gym/lockers/charge").ok();
                        y.pays(MEMBER, id, 5);
                        y.invoiced(MEMBER, id, 5);
                    }
                    all.add(new Member(id, day, locker));
                }
                if (y.day(13)) for (var b : owner.post("/api/records/accounting.invoice/find", with("filters", List.of(with("field", "state", "operator", "is", "value", "OPEN")), "size", 200)).ok().body().get("rows")) if (y.chance(80)) y.paid(b.get("id").asString(), y.open(b.get("id").asString()));
                if (y.day(21) && all.size() > 3 && y.chance(50)) {
                    // The membership ends with the month that is paid, and the locker is free again.
                    var m = all.remove(y.some(0, all.size() - 1));
                    var contact = g.values(MEMBER, m.id).get("contactId").asString();
                    var subscription = owner.post("/api/records/" + SUBSCRIPTION + "/find", with("filters", List.of(with("field", "contactId", "operator", "is", "value", contact)))).ok().body().get("rows").get(0).get("id").asString();
                    g.subscriptions.ask(subscription, "cancel", "now", false, "reason", "Too far").ok();
                    owner.post("/api/gym/members/" + m.id + "/leave", with()).ok();
                }
            });
        }
    }
}
