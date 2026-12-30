package com.modulyard;

import static com.modulyard.CharityDesk.*;
import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/** Gifts on the page of a payment service, and regular ones from the card that was kept there. */
@Import(OnlinePaymentsTest.Service.class)
class CharityOnlineTest extends IntegrationTest {

    @Autowired List<Daily> mornings;
    @Autowired JobWorker worker;
    @Autowired TransactionTemplate transaction;
    @Autowired DSLContext db;

    private void in(Browser owner, Runnable work) { try (var ignored = Actor.enter(Actor.system(owner.companyId()))) { transaction.executeWithoutResult(s -> work.run()); } }
    private void morning(Browser owner, LocalDate day) {
        in(owner, () -> mornings.stream().filter(m -> m.getClass().getPackageName().contains("charity")).forEach(m -> m.run(day)));
        for (int i = 0; i < 3; i++) worker.runWaiting();
    }
    private void pay(CharityDesk d, String key, String amount, String card) {
        var address = new Browser().post(d.open() + "/gift/" + key + "/pay").ok().body().get("address").asString();
        var page = address.substring(address.lastIndexOf('/') + 1);
        OnlinePaymentsTest.KNOWN.put(page, card == null ? Map.of("state", "PAID", "amount", amount, "currency", "BDT", "payment", "pi_" + key) : Map.of("state", "PAID", "amount", amount, "currency", "BDT", "payment", "pi_" + key, "payRef", card));
        new Browser().send("GET", "/api/open/paid/" + d.owner.companyId() + "/" + page.substring(5), null);
        for (int i = 0; i < 3; i++) worker.runWaiting();
    }

    @Test
    void aCardIsKeptAndAskedAgainAndARefusedOneStops() {
        OnlinePaymentsTest.KNOWN.remove("no refunds");
        var d = new CharityDesk(signUp("Cards"));
        d.settings();
        d.owner.post("/api/connections", Map.of("connector", "test-payments", "settings", Map.of("key", UUID.randomUUID().toString().substring(0, 8)))).ok();
        var guest = new Browser();
        var once = guest.post(d.open() + "/give", d.give(30, "later", false)).ok().body().get("key").asString();
        pay(d, once, "30", null);
        assertThat(guest.get(d.open() + "/gift/" + once).ok().body().get("state").asString()).isEqualTo("RECEIVED");
        d.owner.post("/api/charity/gifts/" + d.idOf("gift", once) + "/back", with("why", "Wrong charity")).ok();
        for (int i = 0; i < 3; i++) worker.runWaiting();
        assertThat(d.balance("DONATIONS")).isEqualByComparingTo("0");
        assertThat(d.balance("RECEIVABLE")).isEqualByComparingTo("0");

        var first = guest.post(d.open() + "/give", d.give(12, "later", false, "every", "MONTH")).ok().body().get("key").asString();
        var promise = d.rows(PROMISE).get(0).get("id").asString();
        assertThat(d.text(PROMISE, promise, "state")).isEqualTo("NEW");
        pay(d, first, "12", "good-card");
        assertThat(d.text(PROMISE, promise, "state")).isEqualTo("ACTIVE");
        assertThat(d.text(PROMISE, promise, "payBy")).isEqualTo("CARD");
        var due = LocalDate.parse(d.text(PROMISE, promise, "nextOn"));
        morning(d.owner, due);
        morning(d.owner, due);
        assertThat(d.balance("DONATIONS")).as("taken once").isEqualByComparingTo("-24");

        in(d.owner, () -> db.execute("UPDATE charity.promise SET pay_ref = 'bad-card' WHERE id = ?::uuid", promise));
        var next = LocalDate.parse(d.text(PROMISE, promise, "nextOn"));
        morning(d.owner, next);
        assertThat(d.text(PROMISE, promise, "state")).isEqualTo("ACTIVE");
        for (int ahead = 1; ahead < 12; ahead++) morning(d.owner, next.plusDays(ahead));
        assertThat(d.text(PROMISE, promise, "state")).isEqualTo("PAUSED");
        assertThat(everything().sql("SELECT tries FROM charity.gift WHERE promise_id = ?::uuid AND state = 'CANCELLED'").param(promise).query(Integer.class).single()).isEqualTo(3);
        assertThat(d.balance("DONATIONS")).isEqualByComparingTo("-24");

        var giver = d.key("giver", everything().sql("SELECT g.id::text FROM charity.giver g JOIN charity.promise p ON p.contact_id = g.contact_id WHERE p.id = ?::uuid").param(promise).query(String.class).single());
        var again = guest.post(d.open() + "/giver/" + giver + "/promise/" + promise + "/card").ok().body().get("key").asString();
        pay(d, again, "12", "new-card");
        assertThat(d.text(PROMISE, promise, "state")).isEqualTo("ACTIVE");
        assertThat(d.text(PROMISE, promise, "payRef")).isEqualTo("new-card");
        assertThat(d.balance("DONATIONS")).isEqualByComparingTo("-36");
    }
}
