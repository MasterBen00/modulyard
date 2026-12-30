package com.modulyard;

import static com.modulyard.Fill.add;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class CrmFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        add(owner, "crm.target", Map.of("personId", owner.me().get("userId").asString(), "startsOn", "2026-01-01", "endsOn", "2026-03-31", "target", 1000));
        var c = new CrmDesk(owner);
        var me = owner.me().get("userId").asString();
        var area = add(owner, "crm.area", Map.of("name", "South", "places", List.of("Feni")));
        var interest = add(owner, "crm.interest", Map.of("name", "Printing"));
        add(owner, "crm.assign_rule", Map.of("name", "South", "areaId", area, "interestId", interest, "how", "TURN", "people", List.of(Map.of("personId", me))));
        add(owner, "crm.score_rule", Map.of("name", "Has an email", "what", "EMAIL", "points", 5));
        add(owner, "crm.email_template", Map.of("name", "Hello", "subject", "Hello {name}", "text", "Hello"));
        var page = add(owner, "crm.meeting_page", Map.of("name", "Call us", "title", "A short talk", "days", "ALL", "minutes", 30, "fromTime", "09:00", "toTime", "17:00", "kind", "CALL", "who", "ONE", "people", java.util.List.of(Map.of("userId", owner.me().get("userId").asString()))));
        var meet = "/api/open/crm/meet/" + owner.get("/api/records/crm.meeting_page/" + page).ok().body().get("record").get("values").get("code").asString();
        owner.post(meet, Map.of("at", owner.get(meet).ok().body().get("free").get(0).asString(), "name", "Visitor", "email", "visitor" + System.nanoTime() + "@example.test")).ok();
        add(owner, "crm.web_form", Map.of("name", "Site", "title", "Write to us"));
        var buyer = add(owner, "contacts.contact", Map.of("name", "Big buyer", "kind", "ORGANISATION"));
        add(owner, "crm.account_plan", Map.of("name", "This year", "contactId", buyer, "startsOn", "2026-01-01", "endsOn", "2026-12-31", "people", List.of(Map.of("contactId", buyer, "role", "DECIDES", "view", "FOR"))));
        add(owner, "crm.partner", Map.of("contactId", buyer, "percent", 5));
        add(owner, "crm.care", Map.of("contactId", buyer, "feeling", "GOOD", "renewsOn", java.time.LocalDate.now().plusDays(20).toString()));
        var sequence = add(owner, "crm.sequence", Map.of("name", "Three times", "steps", List.of(Map.of("afterDays", 3, "subject", "Hello", "text", "Hello {first_name}"))));
        var lead = c.lead("name", "Ada Example", "email", "ada@example.test", "city", "Feni", "interestId", interest);
        owner.post("/api/m/crm/emails", Map.of("type", "crm.lead", "id", lead, "subject", "Hello", "text", "Hello")).ok();
        owner.post("/api/m/crm/follow-ups", Map.of("type", "crm.lead", "id", lead, "sequenceId", sequence)).ok();
        owner.post("/api/m/crm/inbound-email", Map.of("messageId", "<fill@example.test>", "from", "ada@example.test", "subject", "Hi", "text", "Hi")).ok();
        owner.post("/api/crm/calendar").ok();
        var shared = c.deal("Shared", "ownerId", me, "shares", List.of());
        var plan = "/api/m/crm/deals/" + shared + "/plan";
        owner.post(plan, Map.of("title", "Confirm delivery", "dueOn", java.time.LocalDate.now().plusDays(7), "side", "CUSTOMER")).ok();
        owner.post(plan + "/share").ok();
        IntegrationTest.everything().sql("INSERT INTO crm.deal_share (company_id, parent_id, position, person_id, percent) SELECT company_id, id, 0, ?::uuid, 10 FROM crm.deal WHERE name = 'Shared' AND owner_id = ?::uuid").params(me, me).update();
        owner.put("/api/crm/own-mail", Map.of("share", "ALL", "skip", List.of())).ok();
        IntegrationTest.everything().sql("INSERT INTO crm.own_email (company_id, activity_id, user_id, message_id, sent, address, share, at) SELECT company_id, id, ?::uuid, '<own@example.test>', false, 'ada@example.test', 'ALL', now() FROM crm.activity WHERE company_id = ? ORDER BY id LIMIT 1").param(me).param(owner.companyId()).update();
        IntegrationTest.everything().sql("INSERT INTO crm.deal_quote (company_id, deal_id, quote_id) SELECT company_id, id, gen_random_uuid() FROM crm.deal WHERE name = 'Shared' AND company_id = ?").param(owner.companyId()).update();
        c.convert(lead).ok();
        owner.daily();
    }
}
