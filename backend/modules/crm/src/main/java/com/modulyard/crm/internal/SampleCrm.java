package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Invented leads and deals at every step. */
@Component
class SampleCrm implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Pipelines pipelines;
    private final Leads leads;
    private final Deals deals;

    SampleCrm(Records records, DSLContext db, Company.Current companies, Pipelines pipelines, Leads leads, Deals deals) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.pipelines = pipelines;
        this.leads = leads;
        this.deals = deals;
    }

    @Override public int order() { return 60; }

    private UUID find(String table, String column, String value) {
        return db.fetchSingle("SELECT id FROM " + table + " WHERE " + column + " = ? ORDER BY id LIMIT 1", value).get(0, UUID.class);
    }

    private static Map<String, Object> values(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    /** A deal that has been in its stages for some days each. */
    private UUID deal(Map<String, Object> values, int days, String... stages) {
        var id = records.create(DEAL, values);
        for (var stage : stages) records.change(DEAL, id, records.get(DEAL, id).version(), Map.of("stageId", find("crm.stage", "name", stage)));
        int back = days * (stages.length + 1);
        db.execute("UPDATE crm.deal SET created_at = now() - make_interval(days => ?::int) WHERE id = ?::uuid", back, id);
        for (var visit : deals.visits(id)) {
            db.execute("UPDATE crm.stage_visit SET entered_at = now() - make_interval(days => ?::int), left_at = CASE WHEN left_at IS NOT NULL THEN now() - make_interval(days => ?::int) END WHERE deal_id = ?::uuid AND stage_id = ?::uuid", back, back - days, id, visit.stageId());
            back -= days;
        }
        return id;
    }

    private void activity(String kind, String name, LocalDate date, boolean done, Object... more) {
        var values = values(more);
        values.putAll(Map.of("kind", kind, "name", name, "date", date, "done", done));
        records.create(ACTIVITY, values);
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM crm.pipeline LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        var today = companies.get().today();
        var month = today.withDayOfMonth(1).plusMonths(1);
        int scale = wholesale ? 100 : 1;
        pipelines.start();
        var repeat = records.create(PIPELINE, Map.of("name", wholesale ? "Yearly contracts" : "Repeat work", "idleDays", 30));
        for (var stage : List.of(Map.of("label", "To discuss", "chance", 40), Map.of("label", "Terms sent", "chance", 70, "needsValue", true), Map.of("label", "Signing", "chance", 90))) {
            var values = new HashMap<String, Object>(stage);
            values.put("pipelineId", repeat);
            records.create(STAGE, values);
        }
        var website = find("crm.source", "name", "Website");
        var referral = find("crm.source", "name", "Referral");
        var event = find("crm.source", "name", "Event");
        var first = records.create(INTEREST, Map.of("name", wholesale ? "Snacks and drinks" : "Brand design"));
        var second = records.create(INTEREST, Map.of("name", wholesale ? "Packaging" : "Posters and print"));
        var area = records.create(AREA, Map.of("name", wholesale ? "South" : "North", "places", wholesale ? List.of("Chattogram", "Cumilla", "Feni") : List.of("Leeds", "York", "Bradford")));
        records.create(ASSIGN_RULE, Map.of("name", "Everyone in turn", "how", "TURN", "position", 9, "people", List.of(Map.of("personId", com.modulyard.platform.Actor.current().userId()))));
        records.create(EMAIL_TEMPLATE, Map.of("name", "First answer", "subject", "Thank you for asking, {first_name}", "text", "Hello {first_name},\n\nThank you for your interest in {company}. When can we call you to talk about what you need?\n\nKind regards,"));
        records.create(EMAIL_TEMPLATE, Map.of("name", "After sending an offer", "subject", "Our offer for {deal}", "text", "Hello {first_name},\n\nDid our offer reach you well? I am glad to answer any question about it.\n\nKind regards,"));
        records.create(WEB_FORM, Map.of("name", "Contact page", "title", wholesale ? "Ask for our prices" : "Tell us about your project", "intro", "We answer within one working day.", "sourceId", website));

        records.create(LEAD, values("name", wholesale ? "Rafi Example" : "Morgan Example", "organisation", wholesale ? "Lakeside Grocers" : "Hilltop Bakery", "email", "hello@lead-one.example", "phone", "+000 1000 2001", "city", wholesale ? "Feni" : "York", "sourceId", website, "interestId", first, "value", 900 * scale, "note", "Asked for a price list through the website."));
        records.create(LEAD, values("name", wholesale ? "Tania Example" : "Robin Example", "organisation", wholesale ? "Green Corner Shop" : "Canal Books", "email", "hello@lead-two.example", "phone", "+000 1000 2002", "sourceId", event, "interestId", second, "state", "WORKING", "value", 450 * scale));
        records.create(LEAD, values("name", wholesale ? "Imran Example" : "Jamie Example", "phone", "+000 1000 2003", "sourceId", referral, "state", "WORKING"));
        var lost = records.create(LEAD, values("name", wholesale ? "Shila Example" : "Casey Example", "email", "hello@lead-four.example", "sourceId", website));
        leads.close(lost, new Leads.Close(find("crm.reason", "name", "No answer"), "Called three times."));
        var ready = records.create(LEAD, values("name", wholesale ? "Farhan Example" : "Taylor Example", "organisation", wholesale ? "Riverside Hotel" : "Riverside Theatre", "jobTitle", "Manager", "email", "hello@lead-five.example", "phone", "+000 1000 2005", "city", wholesale ? "Chattogram" : "Leeds", "sourceId", website, "interestId", first, "state", "WORKING", "value", 2400 * scale));
        activity("CALL", "First call", today, true, "leadId", ready, "minutes", 15, "note", "They want to start next month.");
        var converted = leads.convert(ready, new Leads.Convert(null, true, wholesale ? "Drinks for the hotel" : "New season posters", null, month.plusDays(12), null));
        activity("MEETING", "Visit and walk through the offer", today.plusDays(3), false, "dealId", converted.dealId(), "time", "11:00", "minutes", 60, "place", "At their office");

        var regular = find("contacts.contact", "name", wholesale ? "Karim Traders" : "Oak and Ash Cafe");
        var other = find("contacts.contact", "name", wholesale ? "Meghna Stores" : "Northside Gym");
        var buyer = find("contacts.contact", "name", wholesale ? "Nadia Karim" : "Alex Turner");
        var offer = deal(values("name", wholesale ? "Snacks for two more shops" : "Menu redesign", "contactId", regular, "personId", buyer, "value", 1800 * scale, "expectedOn", month.plusDays(4), "nextStep", "Call about the offer", "nextStepOn", today.plusDays(2), "sourceId", referral, "interestId", first, "areaId", area, "competitors", List.of("Example Rival Ltd")), 4, "Sales / Talking", "Sales / Offer sent");
        activity("EMAIL", "Sent the offer", today.minusDays(1), true, "dealId", offer);
        deal(values("name", wholesale ? "Packaging for the season" : "Class timetable posters", "contactId", other, "value", 650 * scale, "expectedOn", month.plusMonths(1).plusDays(9), "sourceId", event, "interestId", second), 10, "Sales / Talking");
        deal(values("name", wholesale ? "Opening stock" : "Member handbook", "contactId", other, "value", 1200 * scale, "expectedOn", today.plusDays(6), "nextStep", "Agree on the delivery day", "nextStepOn", today.plusDays(1), "sourceId", website), 3, "Sales / Talking", "Sales / Offer sent", "Sales / Agreeing");
        deal(values("name", wholesale ? "Yearly supply" : "Monthly design help", "contactId", regular, "personId", buyer, "stageId", find("crm.stage", "name", (wholesale ? "Yearly contracts" : "Repeat work") + " / To discuss"), "value", 5200 * scale, "expectedOn", month.plusMonths(2), "nextStep", "Prepare the terms"), 6);
        var won = deal(values("name", wholesale ? "Trial order" : "Logo refresh", "contactId", regular, "personId", buyer, "value", 700 * scale, "expectedOn", today, "nextStep", "Sign", "sourceId", referral), 5, "Sales / Offer sent");
        deals.close(won, new Deals.Close(true, find("crm.reason", "name", "Trusted us"), null));
        var gone = deal(values("name", wholesale ? "Gift boxes" : "Shop window", "contactId", other, "value", 300 * scale, "sourceId", event), 8);
        deals.close(gone, new Deals.Close(false, find("crm.reason", "name", "Too expensive"), "They found it cheaper nearby."));
        records.create(ACTIVITY, Map.of("kind", "CALL", "name", "Ask how the new products sell", "date", today.plusDays(5), "contactId", regular));
    }
}
