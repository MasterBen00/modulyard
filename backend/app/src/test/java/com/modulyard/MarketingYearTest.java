package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** A newsletter each month for a year, while people join and leave: each one goes to everybody who allows it on that day, once, and to nobody else. */
@Import(MarketingTest.Post.class)
class MarketingYearTest extends IntegrationTest {

    @Autowired JobWorker worker;
    @Autowired MarketingTest.Mailbox mailbox;

    @Test
    void aLetterEachMonth() {
        var owner = signUp("A year of letters");
        var d = new MarketingDesk(owner).start();
        d.settings(Map.of("perPerson", 50, "perHour", 20000));
        var random = new Random(7);
        var allowed = new TreeMap<String, String>();
        var letters = new HashMap<String, Integer>();
        Mornings.live(owner, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31), 10, day -> {
            for (int i = random.nextInt(3); i >= 0; i--) {
                var email = newEmail();
                d.contact("Reader", email);
                letters.put(email, 0);
                if (random.nextInt(100) < 70) allowed.put(email, d.permit(email));
            }
            if (!allowed.isEmpty() && random.nextInt(100) < 30) {
                var email = List.copyOf(allowed.keySet()).get(random.nextInt(allowed.size()));
                d.act(MarketingDesk.CONSENT, allowed.remove(email), "leave").ok();
            }
            if (day.getDayOfMonth() == 1 && !allowed.isEmpty()) {
                var campaign = d.campaign(Map.of("name", "News of " + day));
                d.send(campaign, worker);
                everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'marketing.send' AND status = 'waiting' AND payload->>'campaign' = ?").param(campaign).update();
                worker.runWaiting();
                assertThat(d.view(campaign).get("all").get("sent").asInt()).isEqualTo(allowed.size());
                allowed.keySet().forEach(email -> letters.merge(email, 1, Integer::sum));
            }
            letters.forEach((email, many) -> assertThat(mailbox.to(email)).as(email).hasSize(many));
        });
    }
}
