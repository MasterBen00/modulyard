package com.modulyard;

import static com.modulyard.PharmacyDesk.MEDICINE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The till sells medicines, and only those that may be sold there. */
class PharmacyTillTest extends IntegrationTest {

    @Test
    void theTillRefusesWhatNeedsAPrescription() {
        var p = new PharmacyDesk(signUp("Till"));
        var strict = p.text(MEDICINE, p.medicine("Warfarin 5", p.warfarin, 1), "itemId");
        var mild = p.text(MEDICINE, p.medicine("Ibuprofen 400", p.ibuprofen, 1, "supply", "FREE", "most", 20), "itemId");
        var till = new PosDesk(p.owner).open(0);
        assertThat(till.send(till.sale(1, List.of(PosDesk.line(strict, 1, 1)), List.of(PosDesk.pay(till.cash, 1)))).is(409).body().toString()).contains("needs a prescription");
        till.sequence--;
        assertThat(till.send(till.sale(21, List.of(PosDesk.line(mild, 21, 1)), List.of(PosDesk.pay(till.cash, 21)))).is(409).body().toString()).contains("At most 20");
        till.sequence--;
        till.sell(20, PosDesk.line(mild, 20, 1));
        // Without a connection the customer has it already, so somebody has to look at it.
        var offline = till.send(till.sale(1, List.of(PosDesk.line(strict, 1, 1)), List.of(PosDesk.pay(till.cash, 1)), "offline", true)).ok().body().get("id").asString();
        assertThat(till.record("pos.sale", offline).get("toCheck").asString()).contains("needs a prescription");
    }
}
