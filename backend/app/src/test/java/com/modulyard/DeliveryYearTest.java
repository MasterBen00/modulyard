package com.modulyard;

import static com.modulyard.DeliveryDesk.send;
import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A courier for a year: parcels are paid at the door, the driver brings the cash in, the bank shows it, and the shops get it less the fees. */
class DeliveryYearTest extends IntegrationTest {

    @Test
    void cashFromTheDoorToTheShops() {
        var owner = signUp("A year of parcels");
        try (var y = new BusinessYear(owner).everyDays(5)) {
            y.capital(1000);
            var d = new DeliveryDesk(owner);
            var bank = y.books.account("1020");
            var shop = Fill.add(owner, "delivery.merchant", with("contactId", Fill.add(owner, "contacts.contact", with("name", "Senders Ltd", "kind", "ORGANISATION", "customer", true)), "cashPercent", 10, "settleInBooks", true));
            var driver = d.driver("Ann", owner);
            var held = new int[2];
            var out = new String[1];
            y.live(day -> {
                if (out[0] != null) send(owner, "END", "routeId", out[0]).ok();
                int cash = y.some(1, 30) * 10;
                var job = d.job("merchantId", shop, "charge", 20, "cashDue", cash);
                var route = out[0] = d.route(driver, job);
                send(owner, "START", "routeId", route).ok();
                if (y.chance(15)) {
                    send(owner, "FAILED", "stopId", d.stop(route, job), "reasonId", d.reason).ok();
                    d.step(DeliveryDesk.JOB, job, "back").ok();
                    d.step(DeliveryDesk.JOB, job, "cancel").ok();
                    return;
                }
                send(owner, "DONE", "stopId", d.stop(route, job), "cash", cash).ok();
                // The phone of the driver writes down the real moment, so this parcel is moved to its day.
                everything().sql("UPDATE delivery.job SET done_at = ?::date + interval '12 hours' WHERE id = ?::uuid").params(day.toString(), job).update();
                held[0] += cash;
                held[1]++;
            }, day -> {
                if (held[1] == 0) return;
                assertThat(d.purse(driver).get("held").asInt()).isEqualTo(held[0]);
                // The cash of the month goes to the bank in one go, and the bank shows it.
                var handover = owner.post("/api/delivery/handovers", with("driver", driver, "amount", held[0], "key", UUID.randomUUID())).ok().body().get("id").asString();
                var entry = owner.post("/api/delivery/handovers/" + handover + "/deposit", with("bankId", bank, "version", version(owner, "delivery.handover", handover))).ok().body().get("id").asString();
                y.move("1020", "COURIER_CASH_OWED", held[0]);
                owner.upload("/api/accounting/bank/" + bank + "/import", "bank.csv", ("Date,Description,Amount\n" + day + ",Deposit " + day + "," + held[0] + "\n").getBytes(StandardCharsets.UTF_8)).ok();
                var line = owner.get("/api/accounting/bank/" + bank).ok().body().get("lines").valueStream().filter(l -> l.get("description").asString().equals("Deposit " + day)).findFirst().orElseThrow();
                owner.post("/api/accounting/bank/lines/" + line.get("id").asString() + "/match", with("type", "accounting.entry", "id", entry)).ok();
                // 20 for each parcel, and a tenth of the cash.
                var payout = Fill.add(owner, "delivery.payout", with("merchantId", shop, "untilDate", day));
                owner.post("/api/delivery/payouts/" + payout + "/post", with("bankId", bank, "version", version(owner, "delivery.payout", payout))).ok();
                int fees = 20 * held[1] + held[0] / 10;
                y.move("COURIER_CASH_OWED", "COURIER_FEES", fees);
                y.move("COURIER_CASH_OWED", "1020", held[0] - fees);
                held[0] = held[1] = 0;
            });
        }
    }

    private static int version(Browser owner, String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(); }
}
