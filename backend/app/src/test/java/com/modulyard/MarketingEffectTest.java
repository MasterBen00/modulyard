package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What a campaign brings is measured with invoices, so this needs accounting. */
@org.springframework.context.annotation.Import(MarketingTest.Post.class)
class MarketingEffectTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static int count(String sql, Object... values) { return everything().sql(sql).params(values).query(Integer.class).single(); }

    @Test
    void anotherPersonApprovesAndSomePeopleGetNothing() {
        var owner = signUp("Approval");
        var books = new Books(owner);
        var d = new MarketingDesk(owner).start();
        d.settings(Map.of("approval", true));
        for (int i = 0; i < 10; i++) { var email = newEmail(); d.contact("Person " + i, email); d.permit(email); }
        var campaign = d.campaign(Map.of("controlShare", 20));
        d.start(campaign).is(422);
        var manager = addMember(owner, "Manager");
        manager.post("/api/records/marketing.campaign/" + campaign + "/actions/approve").ok();
        // A changed email needs a new yes.
        d.design(campaign, "A", "Other words", MarketingDesk.text("Changed"));
        d.start(campaign).is(422);
        manager.post("/api/records/marketing.campaign/" + campaign + "/actions/approve").ok();
        manager.post(MarketingDesk.API + "campaigns/" + campaign + "/schedule", Map.of()).is(409);
        d.send(campaign, worker);
        assertThat(count("SELECT count(*) FROM marketing.message WHERE campaign_id = ?::uuid AND sent_at IS NOT NULL", campaign)).isEqualTo(8);
        assertThat(count("SELECT count(*) FROM marketing.selection WHERE campaign_id = ?::uuid AND reason = 'CONTROL' AND NOT included", campaign)).isEqualTo(2);
        var apart = everything().sql("SELECT contact_id::text FROM marketing.selection WHERE campaign_id = ?::uuid AND reason = 'CONTROL' LIMIT 1").param(campaign).query(String.class).single();
        books.post("accounting.invoice", Map.of("contactId", apart, "lines", List.of(Map.of("description", "Work", "price", 100))));
        var row = owner.get("/api/reports/marketing.effect").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.get(1).asInt()).isEqualTo(8);
        assertThat(row.get(4).asInt()).isEqualTo(2);
        assertThat(new java.math.BigDecimal(row.get(6).asString())).isEqualByComparingTo("50");
        assertThat(new java.math.BigDecimal(row.get(7).asString())).isEqualByComparingTo("-400");
    }

    @Test
    void brandFilesHaveARealColour() {
        var owner = signUp("Brand");
        owner.post("/api/records/marketing.brand_asset", java.util.Map.of("name", "Blue", "kind", "COLOUR", "value", "blue")).is(422);
        Fill.add(owner, "marketing.brand_asset", java.util.Map.of("name", "Blue", "kind", "COLOUR", "value", "#0A66FF"));
        Fill.add(owner, "marketing.brand_asset", java.util.Map.of("name", "Logo", "kind", "LOGO"));
    }
}
