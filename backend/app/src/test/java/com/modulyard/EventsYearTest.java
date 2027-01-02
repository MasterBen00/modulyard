package com.modulyard;

import static com.modulyard.EventsDesk.kind;
import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A small theatre sells tickets for a year. Some people give theirs back and get a part of the money, and after the evening the rest is settled. */
class EventsYearTest extends IntegrationTest {

    @Test
    void anEveningEachMonth() {
        var owner = signUp("A year of evenings");
        try (var y = new BusinessYear(owner).everyDays(3)) {
            y.capital(1000);
            var d = new EventsDesk(owner);
            var bank = y.books.account("1020");
            var event = new String[1];
            int[] anonymous = {0}, earned = {0};
            y.live(day -> {
                // The evening itself lies ahead by the real clock, as nobody sells tickets for what is over.
                if (y.day(1)) {
                    event[0] = d.event(10, List.of(kind("Place", 50)), "startsAt", java.time.OffsetDateTime.now().plusDays(10).toString(), "endsAt", java.time.OffsetDateTime.now().plusDays(10).plusHours(3).toString(), "cancelDays", 2);
                    earned[0] = 0;
                }
                if (y.chance(70)) {
                    int places = y.some(1, 4);
                    boolean named = y.chance(50);
                    var pay = with("accountId", bank, "method", "BANK", "requestId", UUID.randomUUID());
                    var b = (named ? d.sold(event[0], d.pick(event[0], "Place", places), "pay", pay, "name", "Ada", "email", newEmail()) : d.sold(event[0], d.pick(event[0], "Place", places), "pay", pay));
                    y.move("1020", "1100", 50 * places);
                    earned[0] += 50 * places;
                    if (!named) anonymous[0] += 50 * places;
                    else {
                        // The invoice is made at once for somebody with a name.
                        y.move("1100", "4000", 50 * places);
                        if (y.chance(30)) {
                            int keep = 10 * places;
                            owner.post("/api/events/bookings/" + b + "/cancel", with("keep", keep, "tell", true, "accountId", bank)).ok();
                            y.move("4000", "1100", 40 * places);
                            earned[0] -= 40 * places;
                        }
                    }
                }
            }, day -> {
                owner.post("/api/events/events/" + event[0] + "/settle").ok();
                y.move("1100", "4000", anonymous[0]);
                anonymous[0] = 0;
                assertThat(BusinessYear.money(d.view(event[0]).get("money").get("tickets"))).isEqualByComparingTo(new BigDecimal(earned[0]));
            });
        }
    }
}
