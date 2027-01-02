package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A laundry for a year: shirts come in, go through every step, are paid and handed out. Some customers buy a package first and use it up. */
class LaundryYearTest extends IntegrationTest {

    private static final String TICKET = "laundry.ticket";

    private static final class Order {
        String id;
        int pieces, pays;
        List<String> tags = new ArrayList<>();
    }

    @Test
    void shirtsAreWashed() {
        var owner = signUp("A year of shirts");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var l = new LaundryDesk(owner);
            var here = new ArrayList<Order>();
            var pack = new String[1];
            int[] left = {0};
            y.live(day -> {
                for (var o : List.copyOf(here)) {
                    o.tags.forEach(l::ready);
                    if (o.pays > 0) y.pays(TICKET, o.id, o.pays);
                    l.post(LaundryDesk.ORDER + "/" + o.id + "/hand-out", "all", true).ok();
                    assertThat(l.order(o.id).get("state").asString()).isEqualTo("OUT");
                    if (o.pays > 0) y.invoiced(TICKET, o.id, o.pays);
                    here.remove(o);
                }
                if (left[0] == 0 && y.chance(20)) {
                    pack[0] = LaundryDesk.id(l.post("/packages", "requestId", UUID.randomUUID(), "contactId", l.contact, "rateId", l.shirt, "pieces", 10, "expiresOn", day.plusYears(1), "price", 800, "accountId", y.books.account("1020")));
                    left[0] = 10;
                    y.move("1020", "4000", 800);
                }
                if (y.chance(70)) {
                    var o = new Order();
                    o.pieces = y.some(1, 5);
                    boolean prepaid = left[0] >= o.pieces;
                    var line = prepaid ? l.line(o.pieces, "prepaidId", pack[0]) : l.line(o.pieces);
                    var made = owner.post(LaundryDesk.API + LaundryDesk.ORDER, l.take(List.of(line))).ok().body();
                    o.id = made.get("id").asString();
                    for (var p : made.get("pieces")) o.tags.add(p.get("tag").asString());
                    if (prepaid) left[0] -= o.pieces;
                    o.pays = prepaid ? 0 : 100 * o.pieces;
                    here.add(o);
                }
            });
        }
    }
}
