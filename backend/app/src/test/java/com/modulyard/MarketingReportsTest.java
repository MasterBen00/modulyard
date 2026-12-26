package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** On its own, as an app without the reports module leaves out every test that names its addresses. */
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
}
