package com.modulyard;

import static com.modulyard.MarketingDesk.API;
import static com.modulyard.MarketingDesk.OPEN;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Campaigns by text: only with a yes for texts, one copy for each number, and a way to stop in each one. */
class TextCampaignTest extends IntegrationTest {

    static final String TEXTS = "marketing.text_campaign", YES = "marketing.text_consent";

    @Autowired JobWorker worker;

    private MarketingDesk desk(String company) {
        var d = new MarketingDesk(signUp(company)).start();
        d.owner.post("/api/connections", Map.of("connector", "fake-sms", "settings", Map.of("account", "a", "key", "k"))).ok();
        return d;
    }

    private String contact(MarketingDesk d, String name, String phone) { return Fill.add(d.owner, "contacts.contact", Map.of("name", name, "kind", "PERSON", "phone", phone)); }
    private Map<String, Object> yes(String phone) { return Map.of("phone", phone, "how", "WRITTEN", "wording", "Yes, text me offers.", "source", "Shop counter"); }
    private String campaign(MarketingDesk d, String text) { return Fill.add(d.owner, TEXTS, Map.of("name", "Sale", "audienceId", d.audience(), "text", text)); }

    /** The practice service does not answer numbers that end in 999, so those texts still wait here with their words. */
    private List<String> sent(MarketingDesk d) {
        return everything().sql("SELECT payload #>> '{data,text}' FROM platform.job WHERE company_id = ? AND payload #>> '{data,text}' IS NOT NULL ORDER BY id").param(d.owner.companyId()).query(String.class).list();
    }

    @Test
    void textsGoOnlyToThoseWhoSaidYesAndCanBeStopped() {
        var d = desk("Text shop");
        var rima = contact(d, "Rima Khan", "+880 1712-345999");
        contact(d, "Rima at work", "+8801712345999");
        contact(d, "Never asked", "+880 1712-345679");
        contact(d, "Odd number", "+880 12");
        var permission = Fill.add(d.owner, YES, yes("+880 1712 345999"));
        assertThat(d.values(YES, permission).get("phone").asString()).isEqualTo("+8801712345999");
        assertThat(d.owner.post("/api/records/" + YES, Map.of("values", yes("+8801712345999"))).status()).isEqualTo(422);
        assertThat(d.owner.post("/api/records/" + YES, Map.of("values", yes("12"))).status()).isEqualTo(422);

        var id = campaign(d, "Hello {first_name}, everything is 20% off today.");
        var before = d.owner.get(API + "text-campaigns/" + id).ok().body();
        assertThat(before.get("ready").asBoolean()).isTrue();
        assertThat(before.get("people").get("WAITING").asInt()).isEqualTo(1);
        d.act(TEXTS, id, "start").ok();
        worker.runWaiting();
        worker.runWaiting();
        assertThat(d.values(TEXTS, id).get("state").asString()).isEqualTo("SENT");
        var text = sent(d);
        assertThat(text).singleElement().asString().startsWith("Text shop: Hello Rima, everything is 20% off today.").contains("/open/marketing/text/");
        var after = d.owner.get(API + "text-campaigns/" + id).ok().body();
        assertThat(after.get("people").get("SENT").asInt()).isEqualTo(1);
        assertThat(after.get("people").get("LEFT_OUT").asInt()).isEqualTo(before.get("people").get("LEFT_OUT").asInt()).isGreaterThanOrEqualTo(3);
        assertThat(after.toString()).contains("No permission for texts is recorded for +8801712345679.", "Somebody else with the same number gets the one copy.", "cannot be reached");

        var stop = OPEN + text.getFirst().substring(text.getFirst().indexOf("/open/marketing/") + "/open/marketing/".length());
        var visitor = new Browser();
        // Looking changes nothing, as programs that check links do that too.
        var page = visitor.get(stop).ok().body();
        assertThat(page.get("left").asBoolean()).isFalse();
        assertThat(page.get("phone").asString()).doesNotContain("1712345999");
        assertThat(visitor.post(stop, Map.of()).ok().body().get("left").asBoolean()).isTrue();
        assertThat(visitor.get(stop.substring(0, stop.length() - 2) + "xx").status()).isEqualTo(404);
        var next = campaign(d, "Again");
        d.act(TEXTS, next, "start").ok();
        worker.runWaiting();
        assertThat(sent(d)).hasSize(1);
        assertThat(visitor.post(stop + "/back", Map.of()).ok().body().get("left").asBoolean()).isFalse();
        assertThat(d.values(YES, permission).get("how").asString()).isEqualTo("PAGE");
        assertThat(d.values(YES, permission).get("contactId").toString()).isNotEqualTo("null");
        assertThat(rima).isNotNull();
    }

    @Test
    void somebodyWhoLeavesAfterTheStartGetsNothingAndQuietHoursHold() {
        var d = desk("Quiet shop");
        contact(d, "Late", "+8801712345999");
        var permission = Fill.add(d.owner, YES, yes("+8801712345999"));
        var zone = java.time.ZoneId.of(d.owner.get(API + "settings").ok().body().get("timeZone").asString());
        var now = LocalTime.now(zone);
        d.settings(Map.of("quietFrom", now.minusHours(2).toString().substring(0, 5), "quietTo", now.plusHours(2).toString().substring(0, 5)));
        var id = campaign(d, "Good night");
        d.act(TEXTS, id, "start").ok();
        worker.runWaiting();
        assertThat(sent(d)).isEmpty();
        assertThat(d.values(TEXTS, id).get("state").asString()).isEqualTo("SENDING");
        d.act(YES, permission, "leave").ok();
        var all = new java.util.HashMap<String, Object>();
        all.put("quietFrom", null);
        all.put("quietTo", null);
        d.settings(all);
        d.act(TEXTS, id, "pause").ok();
        d.act(TEXTS, id, "resume").ok();
        worker.runWaiting();
        assertThat(sent(d)).isEmpty();
        assertThat(d.owner.get(API + "text-campaigns/" + id).ok().body().toString()).contains("Left before this one was sent.");
    }

    @Test
    void anotherPersonApprovesTheWordsThatAreSent() {
        var d = desk("Careful shop");
        d.settings(Map.of("approval", true));
        var id = campaign(d, "Hello");
        assertThat(d.act(TEXTS, id, "start").status()).isEqualTo(409);
        d.act(TEXTS, id, "approve").ok();
        assertThat(d.act(TEXTS, id, "start").status()).isEqualTo(409);
        assertThat(d.values(TEXTS, id).get("approvedById").toString()).isNotEqualTo("null");
        var version = d.owner.get("/api/records/" + TEXTS + "/" + id).ok().body().get("record").get("version").asInt();
        d.owner.put("/api/records/" + TEXTS + "/" + id, Map.of("version", version, "values", Map.of("text", "Other words"))).ok();
        assertThat(d.values(TEXTS, id).get("approvedById").toString()).isEqualTo("null");
    }
}
