package com.modulyard;

import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A charity for a year: gifts for two funds, one that goes back, help for people, and money that moves from one fund to the other. */
class CharityYearTest extends IntegrationTest {

    @Test
    void giftsAndHelp() {
        var owner = signUp("A year of gifts");
        try (var y = new BusinessYear(owner).everyDays(3)) {
            y.capital(1000);
            var d = new CharityDesk(owner);
            d.settings();
            var bank = y.books.account("1020");
            var funds = new String[] {d.fund("Winter", true), d.fund("School", true)};
            var left = new int[2];
            y.live(day -> {
                int i = y.some(0, 1);
                if (y.chance(70)) {
                    int much = y.some(5, 200);
                    var id = owner.post("/api/charity/gifts", with("accountId", bank, "method", "BANK", "rows", List.of(d.row(much, "name", "Giver", "fundId", funds[i])))).ok().body().get("ids").get(0).asString();
                    y.move("1020", "DONATIONS", much);
                    left[i] += much;
                    if (y.chance(10)) {
                        owner.post("/api/charity/gifts/" + id + "/back", with("accountId", bank, "why", "By mistake")).ok();
                        y.move("DONATIONS", "1020", much);
                        left[i] -= much;
                    }
                }
                if (y.chance(25) && left[i] > 100) {
                    int much = y.some(20, 100);
                    var path = "/api/charity/help/" + Fill.add(owner, "charity.help", with("name", "Maria", "email", newEmail(), "needs", "Heating", "asked", much, "fundId", funds[i]));
                    owner.post(path + "/decide", with("yes", true, "amount", much, "tell", true, "reason", "Welcome")).ok();
                    owner.post(path + "/give", with("kind", "MONEY", "what", "Gas", "amount", much, "accountId", bank)).ok();
                    y.move("HELP_GIVEN", "1020", much);
                    left[i] -= much;
                }
                if (y.day(13) && left[0] > 50) {
                    owner.post("/api/charity/funds/" + funds[0] + "/move", with("to", funds[1], "amount", 50, "why", "The givers agreed")).ok();
                    left[0] -= 50;
                    left[1] += 50;
                }
            }, day -> {
                for (int i = 0; i < 2; i++) assertThat(d.left(funds[i])).isEqualByComparingTo(new BigDecimal(left[i]));
            });
        }
    }
}
