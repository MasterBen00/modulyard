package com.modulyard;

import static com.modulyard.RestaurantDesk.EVENT;
import static com.modulyard.RestaurantDesk.RESERVATION;
import static com.modulyard.Fill.with;

import com.modulyard.platform.Today;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A restaurant gives parties for a year: a quote, a yes, money ahead, more guests than they said, and a bill. At ordinary tables somebody may not come, and the deposit stays. */
class RestaurantYearTest extends IntegrationTest {

    private record Party(String id, int people, int more, LocalDate on) {}

    @Test
    void partiesAndGuestsWhoDoNotCome() {
        var owner = signUp("A year of parties");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var r = new RestaurantDesk(owner);
            r.settings();
            var menu = Fill.add(owner, "restaurant.set_menu", with("name", "Family menu", "price", 40, "least", 10, "dishes", List.of(with("course", "MAIN", "dish", "Rice", "eachMakes", 2))));
            var parties = new ArrayList<Party>();
            y.live(day -> {
                for (var p : List.copyOf(parties)) if (!p.on.isAfter(day)) {
                    parties.remove(p);
                    int people = p.people + p.more;
                    y.invoiced(EVENT, p.id, 40 * people);
                    y.pays(EVENT, p.id, 40 * people - 10 * p.people);
                    if (y.chance(25)) {
                        // Something was cold, and a part goes back.
                        owner.post(y.bill(EVENT, p.id) + "/charges", with("text", "Cold food", "price", -30, "reason", "Complaint")).ok();
                        y.invoice(owner.post(y.bill(EVENT, p.id) + "/invoice", Map.of()).ok().body().get("id").asString(), 30);
                        y.move("4000", "1100", 30);
                        owner.post(y.bill(EVENT, p.id) + "/refunds", with("amount", 30, "accountId", y.books.account("1020"), "method", "BANK")).ok();
                        y.move("1100", "1020", 30);
                    }
                }
                if (y.chance(30)) {
                    int people = y.some(10, 30);
                    var on = day.plusDays(y.some(3, 25));
                    var id = Fill.add(owner, EVENT, with("name", "Party", "contactId", r.guest, "kind", "HERE", "date", on, "time", "12:00", "people", people, "depositPercent", 25, "menus", List.of(Map.of("menuId", menu))));
                    r.act(EVENT, id, "send").ok();
                    r.act(EVENT, id, "agree").ok();
                    y.pays(EVENT, id, 10 * people);
                    int more = y.some(0, 3);
                    if (more > 0) owner.put("/api/records/" + EVENT + "/" + id, Map.of("version", owner.get("/api/records/" + EVENT + "/" + id).ok().body().get("record").get("version").asInt(), "values", Map.of("people", people + more))).ok();
                    parties.add(new Party(id, people, more, on));
                }
                if (y.chance(15)) {
                    // A table is booked ahead by the real clock, and then their time is over.
                    Today.pretend(null);
                    var id = r.book(3, "19:00", 2, "deposit", 20);
                    everything().sql("UPDATE restaurant.reservation SET date = ?, starts_at = ?::timestamptz WHERE id = ?::uuid").params(day, day + "T19:00:00+06:00", id).update();
                    Today.pretend(day);
                    y.pays(RESERVATION, id, 20);
                    r.act(RESERVATION, id, "no_show").ok();
                    r.act(RESERVATION, id, "keep_deposit").ok();
                    y.invoiced(RESERVATION, id, 20);
                }
            });
        }
    }
}
