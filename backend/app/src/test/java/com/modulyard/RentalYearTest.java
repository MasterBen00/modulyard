package com.modulyard;

import static com.modulyard.RentalDesk.line;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Chairs and cameras are hired out by the month. Deposits come and go back, and some of them stay for what was broken. */
class RentalYearTest extends IntegrationTest {

    private record Hire(String id, int rent, int deposit, java.time.LocalDate ends) {}

    @Test
    void thingsAreHiredOut() {
        var owner = signUp("A year of rentals");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var r = new RentalDesk(owner);
            var rate = Fill.add(owner, RentalDesk.RATE, Map.of("name", "By month", "prices", List.of(Map.of("per", "MONTH", "price", 300))));
            var tent = Fill.add(owner, RentalDesk.ITEM, Map.of("name", "Tent", "kind", "COUNTED", "rateId", rate, "stock", 200, "worth", 40, "deposit", 50));
            var bank = y.books.account("1020");
            var out = new ArrayList<Hire>();
            y.live(day -> {
                for (var h : List.copyOf(out)) if (!h.ends.isAfter(day)) {
                    // It is over. The deposit goes back, less what was broken, and the rent is billed and paid.
                    int broken = y.chance(30) ? 20 : 0;
                    if (broken > 0) {
                        r.post(h.id, "deposit/keep", "amount", broken, "reason", "A hole in it").ok();
                        y.move("RENTAL_DEPOSITS", "1100", broken);
                    }
                    r.post(h.id, "deposit/return", "amount", h.deposit - broken, "accountId", bank).ok();
                    y.move("RENTAL_DEPOSITS", "1020", h.deposit - broken);
                    var left = BusinessYear.money(r.money(h.id).get("left"));
                    assertThat(left).isEqualByComparingTo(new BigDecimal(h.rent - broken));
                    r.post(h.id, "payments", "amount", left, "accountId", bank, "method", "BANK").ok();
                    y.move("1020", "1100", left);
                    out.remove(h);
                }
                if (day.getDayOfMonth() == 5 || day.getDayOfMonth() == 17) {
                    int many = y.some(1, 5), months = y.some(1, 3);
                    var ends = day.plusMonths(months);
                    var id = owner.post("/api/records/" + RentalDesk.CONTRACT, Map.of("contactId", r.customer, "startDate", day, "startTime", "00:00", "endDate", ends, "endTime", "00:00", "lines", List.of(line(tent, many)))).ok().body().get("id").asString();
                    r.act(RentalDesk.CONTRACT, id, "reserve").ok();
                    r.post(id, "deposit/receive", "amount", 50 * many, "accountId", bank).ok();
                    y.move("1020", "RENTAL_DEPOSITS", 50 * many);
                    r.post(id, "sign", "signer", "Rena").ok();
                    var bill = r.post(id, "invoice").ok().body().get("id").asString();
                    y.invoice(bill, 300 * many * months);
                    y.move("1100", "4000", 300 * many * months);
                    out.add(new Hire(id, 300 * many * months, 50 * many, ends));
                }
            });
        }
    }
}
