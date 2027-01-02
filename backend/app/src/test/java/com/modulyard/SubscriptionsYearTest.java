package com.modulyard;

import static com.modulyard.SubscriptionsDesk.SUBSCRIPTION;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A service with subscribers for a year: they come on any day, pay late, move to a bigger plan, leave at the end of what they paid or at once. */
class SubscriptionsYearTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static final class Subscriber {
        String id, contact;
        LocalDate anchor, next, ends;
        int price, rounds;
    }

    @Test
    void subscribersComePayChangeAndLeave() {
        var owner = signUp("A year of subscribers");
        try (var y = new BusinessYear(owner)) {
            y.capital(1000);
            var d = new SubscriptionsDesk(owner);
            String small = d.fixed("Small", 30), big = d.fixed("Big", 90);
            var all = new ArrayList<Subscriber>();
            y.live(day -> {
                // The morning has billed whoever begins a new month today.
                worker.runWaiting();
                for (var s : List.copyOf(all)) {
                    if (day.equals(s.ends)) { all.remove(s); continue; }
                    if (!day.equals(s.next)) continue;
                    s.next = s.anchor.plusMonths(++s.rounds + 1);
                    y.move("1100", "4000", s.price);
                }
                if (y.chance(12) && all.size() < 12) {
                    var s = new Subscriber();
                    s.contact = d.customer();
                    s.anchor = day;
                    s.next = day.plusMonths(1);
                    s.price = y.chance(30) ? 90 : 30;
                    s.id = d.draft(s.price == 90 ? big : small, day.toString(), "contactId", s.contact);
                    d.act(s.id, "start").ok();
                    y.move("1100", "4000", s.price);
                    all.add(s);
                } else if (!all.isEmpty() && y.chance(6)) {
                    var s = all.get(y.some(0, all.size() - 1));
                    if (s.ends != null || day.equals(s.next.minusMonths(1))) return;
                    var from = s.rounds == 0 ? s.anchor : s.anchor.plusMonths(s.rounds);
                    int month = (int) ChronoUnit.DAYS.between(from, s.next), left = (int) ChronoUnit.DAYS.between(day, s.next);
                    if (day.equals(from)) return;
                    if (s.price == 30 && y.chance(60)) {
                        // The rest of the month at the new price, less the rest at the old one.
                        d.change(s.id, "planId", big).ok();
                        y.move("1100", "4000", BusinessYear.share(new BigDecimal(90), left, month).subtract(BusinessYear.share(new BigDecimal(30), left, month)));
                        s.price = 90;
                    } else if (y.chance(50)) {
                        d.ask(s.id, "cancel", "now", false, "reason", "Too dear").ok();
                        s.ends = s.next;
                    } else {
                        d.ask(s.id, "cancel", "now", true, "credit", true, "reason", "Moving").ok();
                        y.move("4000", "1100", BusinessYear.share(new BigDecimal(s.price), left, month));
                        all.remove(s);
                    }
                }
                if (day.getDayOfWeek().getValue() == 5) {
                    // Most of what is open is paid on Fridays.
                    var rows = owner.post("/api/records/accounting.invoice/find", Map.of("filters", List.of(Map.of("field", "state", "operator", "is", "value", "OPEN")), "size", 200)).ok().body().get("rows");
                    for (var r : rows) if (y.chance(60)) {
                        var v = r.get("values");
                        if (!v.get("kind").asString().equals("NORMAL")) continue;
                        y.books.post("accounting.receipt", Map.of("contactId", v.get("contactId").asString(), "accountId", y.books.account("1020"), "amount", v.get("balance").asString(), "lines", List.of(Map.of("documentId", r.get("id").asString(), "amount", v.get("balance").asString()))));
                        y.move("1020", "1100", v.get("balance").asString());
                    }
                }
            }, day -> {
                // Nearly everybody has paid by now.
                assertThat(y.expected.get("1100")).isBetween(new BigDecimal(-500), new BigDecimal(1200));
                assertThat(d.owner.post("/api/records/" + SUBSCRIPTION + "/find", Map.of("filters", List.of(Map.of("field", "state", "operator", "is", "value", "ACTIVE")))).ok().body().get("total").asInt()).isEqualTo(all.size());
            });
        }
    }
}
