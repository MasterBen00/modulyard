package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class PageTestTest extends IntegrationTest {

    @Test
    void halfOfTheVisitorsSeeTheChanges() {
        var d = new WebsiteDesk(signUp("Page tester"), port, json);
        String page = d.live("Offer", "offer", Map.of("kind", "TEXT", "text", "Old words")), at = "/api/website/pages/" + page;
        d.live("Contact", "contact", Map.of("kind", "TEXT", "text", "Call us"));
        d.owner.post(at + "/tests", Map.of("goal", "PAGE", "path", "contact")).is(409);
        d.blocks(page, Map.of("kind", "TEXT", "text", "New words")).ok();
        d.owner.post(at + "/tests", Map.of("goal", "PAGE")).is(422);
        d.owner.post(at + "/tests", Map.of("goal", "PAGE", "path", "contact")).ok();
        d.owner.post(at + "/tests", Map.of("goal", "ORDER")).is(409);

        int fresh = 0;
        for (int i = 0; i < 40; i++) {
            var s = d.shopper();
            s.agent = WebsiteDesk.READER + " v" + i;
            boolean sees = s.see("/offer").is(200).text().contains("New words");
            // The same visitor sees the same version again.
            assertThat(s.see("/offer").text().contains("New words")).isEqualTo(sees);
            if (sees) fresh++;
            if (sees) s.see("/contact").is(200);
        }
        assertThat(fresh).isBetween(5, 35);
        var robot = d.shopper();
        robot.agent = "Googlebot/2.1";
        assertThat(robot.see("/offer").text()).contains("Old words");
        var test = d.owner.get(at + "/tests").ok().body().get(0);
        assertThat(test.get("seenA").asInt() + test.get("seenB").asInt()).isEqualTo(40);
        assertThat(test.get("doneB").asInt()).isEqualTo(fresh);
        assertThat(test.get("doneA").asInt()).isZero();
        assertThat(test.get("verdict").asString()).isEqualTo("EARLY");
        everything().sql("UPDATE website.page_test SET seen_a = 1000, seen_b = 1000, done_a = 50, done_b = 80 WHERE page_id = ?::uuid").param(page).update();
        var later = d.owner.get(at + "/tests").ok().body().get(0);
        assertThat(later.get("verdict").asString()).isEqualTo("B");
        assertThat(later.get("sure").asInt()).isEqualTo(99);

        addMember(d.owner, "Staff").post(at + "/tests/" + test.get("id").asString() + "/end", Map.of("use", "B")).is(403);
        d.owner.post(at + "/tests/" + test.get("id").asString() + "/end", Map.of("use", "B")).ok();
        assertThat(robot.see("/offer").text()).contains("New words");
        d.owner.daily();
        assertThat(d.get("website.page", page).get("state").asString()).isEqualTo("LIVE");
    }
}
