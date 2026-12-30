package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** On its own, as an app without the reports module leaves out every test that names its addresses. */
@Import(MarketingTest.Post.class)
class MarketingReportsTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void aSentCampaignIsInTheReport() {
        var d = new MarketingDesk(signUp("Report")).start();
        d.people(newEmail());
        assertThat(d.owner.get("/api/reports/marketing.campaigns").ok().body().toString()).doesNotContain("Spring");
        d.send(d.campaign(Map.of()), worker);
        assertThat(d.owner.get("/api/reports/marketing.campaigns").ok().body().toString()).contains("Spring");
        new Browser().get("/api/reports/marketing.campaigns").is(401);
    }

    @Test
    void aHoldoutAndAnOptOutStayUnsentAndAnActualReturnChangesContribution() {
        var owner = signUp("Campaign contribution");
        new Books(owner);
        var stock = new Stockroom(owner);
        var d = new MarketingDesk(owner).start();
        d.people(newEmail(), newEmail(), newEmail(), newEmail());
        var optedOut = newEmail();
        d.contact("Opted out", optedOut);
        d.act(MarketingDesk.CONSENT, d.permit(optedOut), "leave").ok();
        var campaign = d.campaign(Map.of("controlShare", 50, "cost", 10));
        d.send(campaign, worker);
        var sent = everything().sql("""
                SELECT contact_id::text FROM marketing.message WHERE campaign_id = ?::uuid AND sent_at IS NOT NULL ORDER BY id
                """).param(campaign).query(String.class).list();
        assertThat(sent).hasSize(2);
        var holdouts = everything().sql("""
                SELECT contact_id::text FROM marketing.selection WHERE campaign_id = ?::uuid AND reason = 'CONTROL'
                """).param(campaign).query(String.class).list();
        assertThat(holdouts).hasSize(2).doesNotContainAnyElementsOf(sent);
        assertThat(everything().sql("SELECT count(*) FROM marketing.message WHERE campaign_id = ?::uuid AND email = ?")
                .params(campaign, optedOut).query(Integer.class).single()).isZero();

        var item = stock.item("Campaign goods", 40);
        stock.receive(Stockroom.line(item, 10, "cost", 40));
        var sales = new SalesGoodsDesk(owner);
        var order = Fill.add(owner, SalesDesk.ORDER, Map.of("contactId", sent.getFirst(), "warehouseId", stock.main,
                "lines", List.of(Stockroom.line(item, 2, "price", 100))));
        sales.act(SalesDesk.ORDER, order, "confirm").ok();
        sales.deliver(2);
        sales.bill(order);
        sales.giveBack(order, 1, Map.of(), "GOOD");
        var rows = owner.get("/api/reports/marketing.contribution").ok().body().get("result").get("rows");
        var audience = rows.valueStream().map(r -> r.get("values")).filter(v -> "Sent".equals(v.get(1).asString())).findFirst().orElseThrow();
        assertThat(Books.number(audience.get(3))).isEqualByComparingTo("200");
        assertThat(Books.number(audience.get(4))).isEqualByComparingTo("100");
        assertThat(Books.number(audience.get(5))).isEqualByComparingTo("100");
        assertThat(Books.number(audience.get(6))).isEqualByComparingTo("40");
        assertThat(Books.number(audience.get(7))).isEqualByComparingTo("60");
        assertThat(Books.number(audience.get(9))).isEqualByComparingTo("50");
    }
}
