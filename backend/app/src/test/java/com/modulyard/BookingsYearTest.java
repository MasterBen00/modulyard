package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A teacher gives lessons for a year. Half is paid ahead. Some call off in time, some do not come, and the rest is paid after the lesson. */
class BookingsYearTest extends IntegrationTest {

    private record Lesson(String id, LocalDate day) {}

    @Test
    void lessonsAreBookedGivenAndPaid() {
        var owner = signUp("A year of lessons");
        try (var y = new BusinessYear(owner).everyDays(2)) {
            y.capital(1000);
            var b = new BookingsDesk(owner);
            var tax = y.books.tax("VAT 15%");
            var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Visit", "symbol", "v"));
            var item = Fill.add(owner, "catalogue.item", Map.of("name", "Lesson", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", 230, "taxGroupId", tax));
            var lesson = b.service("price", null, "itemId", item, "depositPercent", 50);
            var bank = y.books.account("1020");
            var ahead = new ArrayList<Lesson>();
            y.live(day -> {
                for (var l : List.copyOf(ahead)) if (!l.day.isAfter(day)) {
                    var url = "/api/bookings/" + l.id;
                    ahead.remove(l);
                    if (y.chance(15)) {
                        b.act(BookingsDesk.BOOKING, l.id, "cancel").ok();
                        owner.post(url + "/refunds", Map.of("amount", 115, "accountId", bank)).ok();
                        y.move("1100", "1020", 115);
                        continue;
                    }
                    b.act(BookingsDesk.BOOKING, l.id, "finish").ok();
                    y.invoice(owner.post(url + "/invoice").ok().body().get("id").asString(), 230);
                    y.move("1100", "4000", 200);
                    y.move("1100", "TAX_OUT", 30);
                    if (y.chance(80)) {
                        owner.post(url + "/payments", Map.of("amount", 115, "accountId", bank, "method", "BANK")).ok();
                        y.move("1020", "1100", 115);
                        assertThat(BusinessYear.money(owner.get(url + "/money").ok().body().get("left"))).isEqualByComparingTo(BigDecimal.ZERO);
                    }
                }
                if (y.chance(60)) {
                    var on = day.plusDays(y.some(1, 20));
                    if (ahead.stream().anyMatch(l -> l.day.equals(on))) return;
                    var id = b.book(lesson, on, "10:00");
                    owner.post("/api/bookings/" + id + "/payments", Map.of("amount", 115, "accountId", bank, "method", "BANK")).ok();
                    y.move("1020", "1100", 115);
                    ahead.add(new Lesson(id, on));
                }
            });
        }
    }
}
