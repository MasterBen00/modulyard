package com.modulyard;

import static com.modulyard.HotelDesk.STAY;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A small hotel for a year. Guests come, take something from the minibar, stay a night less than they said, pay and go, and some do not come. */
class HotelYearTest extends IntegrationTest {

    private record Stay(String id, String room, int nights, int extras, LocalDate leaves) {}

    @Test
    void guestsComeStayPayAndGo() {
        var owner = signUp("A year of guests");
        try (var y = new BusinessYear(owner)) {
            y.capital(1000);
            var h = new HotelDesk(owner);
            h.settings();
            var free = new ArrayList<>(List.of(h.one, h.two));
            for (var room : free) owner.post("/api/hotel/cleaning/" + room, Map.of("state", "DONE")).ok();
            var here = new ArrayList<Stay>();
            y.live(day -> {
                for (var s : List.copyOf(here)) if (s.leaves.equals(day)) {
                    // 100 for the room, 10 for two breakfasts and 4 of city tax a night.
                    int total = 114 * s.nights + s.extras;
                    assertThat(BusinessYear.money(h.bill(STAY, s.id).get("left"))).isEqualByComparingTo(new BigDecimal(total));
                    y.pays(STAY, s.id, total);
                    h.leave(s.id, false, false).ok();
                    y.invoiced(STAY, s.id, total);
                    owner.post("/api/hotel/cleaning/" + s.room, Map.of("state", "DONE")).ok();
                    here.remove(s);
                    free.add(s.room);
                }
                if (!free.isEmpty() && y.chance(35)) {
                    int nights = y.some(1, 3), minibar = y.chance(40) ? y.some(1, 9) : 0;
                    var id = h.book(0, nights);
                    var room = free.removeFirst();
                    h.arrive(id, room).ok();
                    if (minibar > 0) owner.post(y.bill(STAY, id) + "/charges", Map.of("text", "Minibar", "quantity", 1, "price", minibar)).ok();
                    here.add(new Stay(id, room, nights, minibar, day.plusDays(nights)));
                }
                owner.post("/api/hotel/closing", Map.of("noShows", false)).ok();
                for (var s : here) {
                    int slept = s.nights - (int) java.time.temporal.ChronoUnit.DAYS.between(day, s.leaves) + 1;
                    assertThat(y.charged(STAY, s.id)).as("one night for each evening").isEqualByComparingTo(new BigDecimal(114 * slept + s.extras));
                }
            });
        }
    }
}
