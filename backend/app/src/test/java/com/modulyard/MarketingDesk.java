package com.modulyard;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Marketing steps that several tests take. */
class MarketingDesk {

    static final String CAMPAIGN = "marketing.campaign", AUDIENCE = "marketing.audience", CONSENT = "marketing.consent", FORM = "marketing.form", ENTRY = "marketing.entry", LINK = "marketing.tracked_link";
    static final String API = "/api/m/marketing/", OPEN = "/api/open/marketing/", ADDRESS = "12 Example Road\nDhaka 1200, Bangladesh";
    final IntegrationTest.Browser owner;
    String topic;

    MarketingDesk(IntegrationTest.Browser owner) { this.owner = owner; }

    MarketingDesk start() {
        settings(Map.of("postalAddress", ADDRESS));
        topic = Fill.add(owner, "marketing.topic", Map.of("name", "Offers"));
        return this;
    }

    void settings(Map<String, Object> changes) {
        var all = new HashMap<String, Object>();
        for (var entry : owner.get(API + "settings").ok().body().get("settings").properties()) all.put(entry.getKey(), entry.getValue());
        all.putAll(changes);
        owner.put(API + "settings", all).ok();
    }

    String contact(String name, String email) { return Fill.add(owner, "contacts.contact", Map.of("name", name, "kind", "PERSON", "email", email, "customer", true)); }

    String permit(String email) { return Fill.add(owner, CONSENT, Map.of("email", email, "how", "WRITTEN", "wording", "Yes, send me offers.", "source", "Shop counter")); }

    /** Contacts who said yes. */
    List<String> people(String... emails) {
        var contacts = new ArrayList<String>();
        for (var email : emails) {
            contacts.add(contact("Rima " + email.substring(0, email.indexOf('@')), email));
            permit(email);
        }
        return contacts;
    }

    static Map<String, Object> text(String text) { return Map.of("type", "TEXT", "text", text); }
    static Map<String, Object> button(String text, String link) { return Map.of("type", "BUTTON", "text", text, "link", link); }

    String audience(Map<String, Object>... filters) {
        var id = Fill.add(owner, AUDIENCE, Map.of("name", "Customers", "kind", "LIVE"));
        owner.put(API + "audiences/" + id + "/filters", Map.of("filters", List.of(filters))).ok();
        return id;
    }

    void design(String campaign, String letter, String subject, Object... blocks) {
        owner.put(API + "designs/campaign/" + campaign + "?letter=" + letter, Map.of("subject", subject, "preview", "", "blocks", List.of(blocks))).ok();
    }

    /** Ready to start, for everybody. */
    String campaign(Map<String, Object> more) {
        var values = new HashMap<String, Object>(Map.of("name", "Spring", "audienceId", audience(), "topicId", topic));
        values.putAll(more);
        var id = Fill.add(owner, CAMPAIGN, values);
        design(id, "A", "Hello {first_name|friend}", text("Our news for **{first_name|friend}**"), button("See it", "https://shop.example.com/a"));
        if (Boolean.TRUE.equals(values.get("test"))) design(id, "B", "Other words", text("Our news"), button("See it", "https://shop.example.com/b"));
        return id;
    }

    IntegrationTest.Answer start(String campaign) { return owner.post(API + "campaigns/" + campaign + "/schedule", Map.of()); }

    /** Starts it and does the background work that can be done now. */
    void send(String campaign, JobWorker worker) {
        start(campaign).ok();
        worker.runWaiting();
    }

    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode view(String campaign) { return owner.get(API + "campaigns/" + campaign).ok().body(); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    String state(String campaign) { return view(campaign).get("state").asString(); }

    JsonNode person(String campaign, String email) {
        for (var p : owner.get(API + "campaigns/" + campaign + "/people").ok().body().get("rows")) if (email.equals(p.get("email").asString())) return p;
        throw new AssertionError("Not in the campaign: " + email);
    }

    String form(Map<String, Object> more) {
        var values = new HashMap<String, Object>(Map.of("name", "Newsletter", "title", "Get our news", "open", true, "askMessage", true, "wording", "Yes, email me offers.", "source", "Website"));
        values.putAll(more);
        return Fill.add(owner, FORM, values);
    }

    String code(String type, String id) { return values(type, id).get("code").asString(); }
}
