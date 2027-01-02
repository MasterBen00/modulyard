package com.modulyard;

import static com.modulyard.Fill.with;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

class LawDesk {
    static final String MATTER = "law.matter", RULE = "law.deadline_rule", TEMPLATE = "law.template";
    final IntegrationTest.Browser owner;
    final String client;

    LawDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        Books.account(owner);
        client = client("Kite Studio", IntegrationTest.newEmail());
        settings(List.of());
    }

    static LocalDate day(int offset) { return com.modulyard.platform.Today.in(ZoneId.of("Asia/Dhaka")).plusDays(offset); }
    static String path(String id) { return "/api/law/matters/" + id; }
    static String key() { return UUID.randomUUID().toString(); }
    static String id(IntegrationTest.Answer a) { return a.ok().body().get("id").asString(); }
    void settings(List<LocalDate> holidays) { owner.put("/api/law/settings", with("step", 6, "hourly", "1200", "workDays", List.of(1, 2, 3, 4, 5), "holidays", holidays)).ok(); }
    String client(String name, String email) { return Fill.add(owner, "contacts.contact", with("name", name, "email", email, "kind", "ORGANISATION", "customer", true)); }

    String ask(String name, String contact, Object... more) {
        var form = with("name", name, "clientId", contact, "field", "Commercial", "scopeChecked", true, "identityChecked", true, "termsChecked", true, "note", "Private research");
        form.putAll(with(more));
        return Fill.add(owner, MATTER, form);
    }
    String open(String name, String contact, Object... more) {
        var id = ask(name, contact, more);
        state(id, "OPEN").ok();
        return id;
    }
    IntegrationTest.Answer state(String matter, String state) { return owner.post(path(matter) + "/state", with("state", state)); }
    JsonNode details(String matter) { return owner.get(path(matter)).ok().body(); }
    String rule() { return Fill.add(owner, RULE, with("name", "Serve a response", "days", 2, "working", true, "critical", true, "warningDays", 3)); }
    String template() { return Fill.add(owner, TEMPLATE, with("name", "Engagement", "body", "Dear {{client}}, we will help with {{matter}}. File {{number}}.")); }
    String file(String matter, String name) { return id(owner.upload(path(matter) + "/files", name, "A private note".getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
    String route(IntegrationTest.Answer answer, String page) {
        var link = answer.ok().body().get("url").asString();
        return "/api/open/law/" + owner.companyId() + "/" + page + "/" + link.substring(link.lastIndexOf('/') + 1);
    }
    IntegrationTest.Answer time(String matter, int minutes, String key) {
        return owner.post(path(matter) + "/work/TIME", with("key", key, "name", "Review the agreement", "minutes", minutes, "date", day(0)));
    }
    String bill(String matter, String adjustment) { return id(owner.post(path(matter) + "/bills", with("key", key(), "adjustment", adjustment, "reason", "Agreed fee change"))); }
    String issue(String matter, String bill) { return id(owner.post(path(matter) + "/bills/" + bill + "/issue")); }
    String trust(String matter, String kind, String amount, Object... more) {
        var form = with("key", key(), "kind", kind, "amount", amount, "reason", "Client instruction");
        form.putAll(with(more));
        return id(owner.post(path(matter) + "/trust", form));
    }
}
