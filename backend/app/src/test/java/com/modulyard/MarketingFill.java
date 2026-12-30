package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.MarketingDesk.*;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class MarketingFill implements Fill {

    private final JobWorker worker;

    MarketingFill(JobWorker worker) { this.worker = worker; }

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var d = new MarketingDesk(owner).start();
        d.people("fill" + System.nanoTime() + "@example.test");
        add(owner, "marketing.template", Map.of("name", "News"));
        var fixed = add(owner, AUDIENCE, Map.of("name", "Fair", "kind", "FIXED"));
        owner.post(API + "audiences/" + fixed + "/fix").ok();
        d.send(d.campaign(Map.of()), worker);
        var link = add(owner, LINK, Map.of("name", "Poster", "url", "https://shop.example.com/", "source", "Poster"));
        owner.download("GET", OPEN + "l/" + d.code(LINK, link), null);
        var email = "answer" + System.nanoTime() + "@example.test";
        owner.post(OPEN + "form/" + d.code(FORM, d.form(Map.of())), Map.of("name", "Rima", "email", email, "agreed", true)).ok();
        var consent = d.permit("off" + System.nanoTime() + "@example.test");
        owner.put(API + "consents/" + consent + "/topics", Map.of("off", List.of(d.topic))).ok();
        owner.post(API + "results", List.of(Map.of("id", "fill-" + email, "email", email, "kind", "BOUNCE", "permanent", false))).ok();
        owner.upload(API + "pictures", "dot.gif", java.util.Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")).ok();
        var survey = add(owner, "marketing.survey", Map.of("name", "Fair", "title", "How was it?", "open", true, "questions", List.of(Map.of("question", "Again?", "kind", "SCORE"))));
        var page = owner.get(OPEN + "survey/" + d.code("marketing.survey", survey)).ok().body();
        owner.post(OPEN + "survey/" + d.code("marketing.survey", survey), Map.of("answers", Map.of(page.get("questions").get(0).get("id").asString(), "9"))).ok();
        var journey = add(owner, "marketing.journey", Map.of("name", "Walk", "audienceId", d.audience(), "steps", List.of(Map.of("name", "Look", "kind", "IF", "question", "CLICKED", "otherwise", "Out"), Map.of("name", "Out", "kind", "END"))));
        d.act("marketing.journey", journey, "start").ok();
        worker.runWaiting();
        add(owner, "marketing.brand_asset", Map.of("name", "Blue", "kind", "COLOUR", "value", "#0a66ff"));
        add(owner, "marketing.post", Map.of("name", "Hello", "text", "Hello world", "places", List.of(Map.of("network", "X"))));
        var event = add(owner, "marketing.event", Map.of("name", "Open day", "startsAt", "2099-05-01T10:00:00Z", "endsAt", "2099-05-01T12:00:00Z", "open", true));
        owner.post(API + "events/" + event + "/guests", Map.of("name", "Rima", "email", email)).ok();
        var service = owner.post("/api/connections", Map.of("connector", "fake-sms", "settings", Map.of("account", "a", "key", "k"))).ok().body().get("id").asString();
        var phone = "+88017" + String.format("%08d", System.nanoTime() % 100_000_000);
        add(owner, "contacts.contact", Map.of("name", "Texted", "kind", "PERSON", "phone", phone));
        add(owner, "marketing.text_consent", Map.of("phone", phone, "how", "WRITTEN", "wording", "Yes", "source", "Shop"));
        d.act("marketing.text_campaign", add(owner, "marketing.text_campaign", Map.of("name", "Sale", "audienceId", d.audience(), "text", "Sale today")), "start").ok();
        worker.runWaiting();
        owner.delete("/api/connections/" + service).ok();
        var programme = add(owner, "marketing.referral_programme", Map.of("name", "Friends", "forFriend", "A cake", "forCustomer", "A coffee", "open", true));
        var code = add(owner, "marketing.referral_code", Map.of("programmeId", programme, "contactId", d.contact("Bringer", "bringer@example.test"), "open", true));
        owner.post(OPEN + "invite/" + d.code("marketing.referral_code", code), Map.of("name", "Friend", "email", "friend@example.test")).ok();
    }
}
