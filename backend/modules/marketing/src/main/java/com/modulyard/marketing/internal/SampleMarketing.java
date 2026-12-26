package com.modulyard.marketing.internal;

import static com.modulyard.contacts.Contacts.CONTACT;
import static com.modulyard.marketing.Marketing.*;

import com.modulyard.marketing.internal.Design.Block;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Invented people, and campaigns before, during and after sending. No mail really leaves. */
@Component
class SampleMarketing implements SampleData.Part {

    private static final String[] PEOPLE = {"Amina", "Bashir", "Chitra", "Dilip", "Esha", "Farid", "Gita", "Hasan", "Ila", "Jamal", "Kona", "Liton", "Mina", "Nabil", "Orpa", "Polash"};
    private static final String[] FRIENDS = {"Ada", "Ben", "Clara", "Dylan", "Edie", "Finn", "Grace", "Harvey", "Isla", "Jonah", "Katie", "Leo", "Maisie", "Noah", "Olive", "Patrick"};

    private final Records records;
    private final DSLContext db;
    private final Settings settings;
    private final Designs designs;
    private final Audiences audiences;
    private final Campaigns campaigns;
    private final Consents consents;
    private final Company.Current companies;

    SampleMarketing(Records records, DSLContext db, Settings settings, Designs designs, Audiences audiences, Campaigns campaigns, Consents consents, Company.Current companies) {
        this.records = records;
        this.db = db;
        this.settings = settings;
        this.designs = designs;
        this.audiences = audiences;
        this.campaigns = campaigns;
        this.consents = consents;
        this.companies = companies;
    }

    @Override public int order() { return 98; }

    private static Block block(String type, String text, String link) { return new Block(type, text, null, null, null, null, null, link, null, null); }

    private static List<Block> news(String title, String text, String button, String link) {
        return List.of(block("HEADING", title, null), block("TEXT", "Hello {first_name|there},\n\n" + text, null), block("BUTTON", button, link), block("DIVIDER", null, null),
                new Block("COLUMNS", null, null, null, null, null, null, null, List.of(new Block("HEADING", "Open longer", null, "SMALL", null, null, null, null, null, null), block("TEXT", "We are open until **7 in the evening** on Thursdays.", null)),
                        List.of(new Block("HEADING", "Questions?", null, "SMALL", null, null, null, null, null, null), block("TEXT", "Answer this mail, or look at [our answers](https://www.example.com/help).", null))));
    }

    private UUID campaign(String name, UUID audience, UUID topic, Map<String, Object> more, String subject, List<Block> blocks) {
        var values = new HashMap<String, Object>(Map.of("name", name, "audienceId", audience, "topicId", topic));
        values.putAll(more);
        var id = records.create(CAMPAIGN, values);
        designs.put(new Designs.Place(CAMPAIGN, id, "A"), new Designs.Content(subject, "A short read", blocks));
        return id;
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM marketing.topic LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        var shop = "https://www.example.com/";
        settings.save(new Settings.All(company, null, company + "\n" + (wholesale ? "14 Example Road\nDhaka 1200\nBangladesh" : "3 Example Street\nLondon EX1 1EX\nUnited Kingdom"), 500, null, null, 10, null, false, null, 0));
        var offers = records.create(TOPIC, Map.of("name", "Offers", "about", "Discounts and new products, about once a month."));
        records.create(TOPIC, Map.of("name", "Events", "about", "Open days and fairs, a few times a year."));

        var contacts = new ArrayList<UUID>();
        var names = wholesale ? PEOPLE : FRIENDS;
        for (int i = 0; i < names.length; i++) {
            var email = names[i].toLowerCase() + (wholesale ? "@shop.example.com" : "@studio.example.com");
            contacts.add(records.create(CONTACT, Map.of("name", names[i] + " Example", "kind", "PERSON", "customer", i % 3 != 0, "email", email, "tags", List.of("Newsletter"))));
            // Two never said yes, so the lists show why they get nothing.
            if (i < 14) records.create(CONSENT, Map.of("email", email, "how", i % 2 == 0 ? "WRITTEN" : "SPOKEN", "wording", "Yes, " + company + " may email me about offers and events.", "source", i % 2 == 0 ? "Card at the counter" : "Phone call", "givenOn", companies.get().today().minusDays(40 + i)));
        }
        var filter = List.of(new Audiences.Filter("tags", "is", List.of("Newsletter"), null));
        var readers = records.create(AUDIENCE, Map.of("name", "Newsletter readers", "kind", "LIVE", "about", "Everybody with the tag Newsletter."));
        audiences.save(readers, filter);
        var customers = records.create(AUDIENCE, Map.of("name", "Customers", "kind", "LIVE"));
        audiences.save(customers, List.of(new Audiences.Filter("customer", "is", true, null)));
        var guests = records.create(AUDIENCE, Map.of("name", "Guests of the open day", "kind", "FIXED"));
        audiences.save(guests, filter);
        audiences.fix(guests);

        var template = records.create(TEMPLATE, Map.of("name", "Monthly news", "about", "A title, a short text, one button and two columns."));
        designs.put(new Designs.Place(TEMPLATE, template, null), new Designs.Content("News from {company}", "What is new this month", news("What is new", "Here is what we have been working on this month.", "Read more", shop + "news")));

        var sent = campaign(wholesale ? "New snacks for your shop" : "Autumn poster offer", readers, offers, Map.of("cost", wholesale ? 2500 : 45), wholesale ? "New snacks for your shop, {first_name|friend}" : "Posters for the new season, {first_name|friend}",
                news(wholesale ? "Twelve new snacks" : "New season, new posters", "We have something new for you, and the first order is 10% less this month.", "See the offer", shop + "offer"));
        sent(sent);
        campaign(wholesale ? "Festival stock" : "Spring look book", customers, offers, Map.of("test", true, "testShare", 30, "testHours", 4, "testBy", "CLICKS", "cost", wholesale ? 1800 : 30), "Order early, {first_name|friend}", news("Order early", "The busy weeks are coming. Order now and we keep it ready for you.", "Order now", shop + "order"));
        var second = db.fetchSingle("SELECT id FROM marketing.campaign WHERE state = 'DRAFT' ORDER BY id DESC LIMIT 1").get(0, UUID.class);
        designs.put(new Designs.Place(CAMPAIGN, second, "B"), new Designs.Content("Only two weeks left", "A short read", news("Two weeks left", "The busy weeks are coming. Order now and we keep it ready for you.", "Keep mine ready", shop + "order")));

        var form = records.create(FORM, Map.of("name", "Newsletter page", "title", wholesale ? "Prices and news for shops" : "Ideas for your brand", "open", true, "askMessage", true, "askOrganisation", true, "source", "Website",
                "wording", "Yes, " + company + " may email me about offers and events. I can stop this at any time.", "thanks", "Thank you. We will answer within one working day."));
        var survey = records.create(SURVEY, Map.of("name", "After an event", "title", "How was it?", "open", true, "questions", List.of(Map.of("question", "Would you tell a friend about us?", "kind", "SCORE", "needed", true),
                Map.of("question", "What did you like most?", "kind", "CHOICE", "choices", "The talks, The people, The food"), Map.of("question", "What should we do better?", "kind", "TEXT"))));
        var evening = java.time.OffsetDateTime.now().plusDays(12).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        records.create(EVENT, Map.of("name", wholesale ? "Tasting evening for shops" : "Open studio evening", "startsAt", evening, "endsAt", evening.plusHours(3), "place", "At our place", "seats", 30, "open", true, "about", "Look around, try things and meet the team.",
                "thanks", "Thank you for coming. It was good to meet you.", "surveyId", survey));
        designs.put(new Designs.Place(FORM, form, null), new Designs.Content("", "", List.of(block("TEXT", "Leave your address and we send you **our news once a month**. Ask us anything in the message.", null))));
        entry(form, contacts.get(14), names[14] + " Example", 4, "NEW", wholesale ? "Do you deliver to Cumilla?" : "Can you also do menus?", null, "Website");
        entry(form, contacts.get(2), names[2] + " Example", 9, "DONE", "Please call me about the offer.", sent, "Email campaign");
        var link = records.create(TRACKED_LINK, Map.of("name", "Poster at the counter", "url", shop + "welcome", "source", "Poster"));
        for (int i = 0; i < 9; i++) db.execute("INSERT INTO marketing.click (company_id, tracked_link_id, visitor, person, why_not, at) VALUES (?::uuid, ?::uuid, ?, ?, ?, now() - make_interval(days => ?))",
                Actor.current().requireCompany(), link, new byte[] {(byte) i}, i < 7, i < 7 ? null : "Opened by a program that checks links.", i);
    }

    private void entry(UUID form, UUID contact, String name, int days, String state, String message, UUID campaign, String source) {
        var values = new HashMap<String, Object>(Map.of("formId", form, "contactId", contact, "name", name, "email", records.get(CONTACT, contact).text("email"), "message", message, "state", state, "source", source));
        values.put("campaignId", campaign);
        var id = records.make(ENTRY, values);
        db.execute("UPDATE marketing.entry SET created_at = now() - make_interval(days => ?) WHERE id = ?::uuid", days, id);
    }

    /** A campaign that was finished 12 days ago, with what came of it. */
    private void sent(UUID id) {
        records.set(CAMPAIGN, id, Map.of("state", "SCHEDULED"), "planned");
        campaigns.begin(id);
        db.execute("UPDATE marketing.message SET state = 'SENT', claimed_at = now() - interval '12 days', sent_at = now() - interval '12 days' + make_interval(mins => place) WHERE campaign_id = ?::uuid", id);
        db.execute("UPDATE marketing.message SET opened_at = sent_at + interval '2 hours' WHERE campaign_id = ?::uuid AND place < 9", id);
        db.execute("INSERT INTO marketing.click (company_id, mail_link_id, message_id, person, at) SELECT m.company_id, l.id, m.id, true, m.sent_at + interval '3 hours' FROM marketing.message m JOIN marketing.mail_link l ON l.campaign_id = m.campaign_id WHERE m.campaign_id = ?::uuid AND (m.place < 5 AND l.url LIKE '%offer' OR m.place = 5 AND l.url LIKE '%help')", id);
        db.execute("UPDATE marketing.message m SET clicked_at = (SELECT min(at) FROM marketing.click k WHERE k.message_id = m.id) WHERE campaign_id = ?::uuid", id);
        db.execute("UPDATE marketing.message SET replied_at = sent_at + interval '5 hours' WHERE campaign_id = ?::uuid AND place IN (1, 6)", id);
        var last = db.fetch("SELECT id, consent_id, email FROM marketing.message WHERE campaign_id = ?::uuid AND place >= 12 ORDER BY place", id);
        consents.leave(last.get(0).get(1, UUID.class), last.get(0).get(0, UUID.class), "PAGE");
        consents.bounced(last.get(1).get(2, String.class), true, last.get(1).get(0, UUID.class));
        db.execute("UPDATE marketing.message SET bounced_at = sent_at WHERE id = ?::uuid", last.get(1).get(0));
        records.set(CAMPAIGN, id, Map.of("state", "SENT"), "all sent");
        db.execute("UPDATE marketing.campaign SET run = NULL, created_at = now() - interval '13 days', send_at = now() - interval '12 days', started_at = now() - interval '12 days', finished_at = now() - interval '12 days' + interval '20 minutes' WHERE id = ?::uuid", id);
    }
}
