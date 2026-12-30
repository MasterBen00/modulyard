package com.modulyard;

import static com.modulyard.EventsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/** Tickets paid on the page of a payment service, kept while somebody pays, and given back to the same card. */
@Import(OnlinePaymentsTest.Service.class)
class EventsOnlineTest extends IntegrationTest {

    @Autowired JobWorker worker;
    @Autowired TransactionTemplate transaction;
    @Autowired DSLContext db;

    @Test
    void placesAreKeptWhileSomebodyPaysAndTheMoneyGoesBack() {
        OnlinePaymentsTest.KNOWN.remove("no refunds");
        var owner = signUp("Tickets online");
        var d = new EventsDesk(owner);
        var e = d.event(10, List.of(kind("Place", 50, "places", 2)), "payLater", false, "cancelDays", 1);
        d.buy(e, d.buyer(List.of(d.pick(e, "Place", 1)))).is(409);
        owner.post("/api/connections", Map.of("connector", "test-payments", "settings", Map.of("key", UUID.randomUUID().toString().substring(0, 8)))).ok();
        var guest = new Browser();
        var key = d.buy(e, d.buyer(List.of(d.pick(e, "Place", 2)))).ok().body().get("key").asString();
        var booking = d.open() + "/booking/" + key;
        assertThat(guest.get(booking).ok().body().get("canPay").asBoolean()).isTrue();
        var address = guest.post(booking + "/pay").ok().body().get("address").asString();
        var page = address.substring(address.lastIndexOf('/') + 1);
        // The time is over, but somebody is on the payment page.
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) { transaction.executeWithoutResult(s -> db.execute("UPDATE events.booking SET hold_until = now() - interval '1 minute' WHERE key = ?::uuid", key)); }
        d.buy(e, d.buyer(List.of(d.pick(e, "Place", 1)))).is(409);
        assertThat(guest.get(booking).ok().body().get("state").asString()).isEqualTo("HELD");
        OnlinePaymentsTest.KNOWN.put(page, Map.of("state", "PAID", "amount", "100", "currency", "BDT", "payment", "pi_" + key));
        guest.send("GET", "/api/open/paid/" + owner.companyId() + "/" + page.substring(5), null);
        for (int i = 0; i < 3; i++) worker.runWaiting();
        var sold = guest.get(booking).ok().body();
        assertThat(sold.get("state").asString()).isEqualTo("CONFIRMED");
        assertThat(sold.get("tickets").get(0).get("code").asString()).hasSize(14);
        guest.post(booking + "/cancel").ok();
        for (int i = 0; i < 3; i++) worker.runWaiting();
        assertThat(guest.get(booking).ok().body().get("paid").isNull()).isTrue();
        assertThat(d.kindOf(e, "Place").get("left").asInt()).isEqualTo(2);
    }
}
