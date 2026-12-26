package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.*;

import com.modulyard.marketing.internal.Design.Block;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Keeps the blocks of campaigns, templates and form pages. */
@Component
class Designs {

    /** @param letter A or B for a campaign, otherwise null */
    record Place(String type, UUID id, String letter) {}
    record Content(String subject, String preview, List<Block> blocks) {}

    private static final Content EMPTY = new Content("", "", List.of());

    private final DSLContext db;
    private final JsonMapper json;
    private final Access access;
    private final History history;
    private final Company.Current companies;
    private final Addresses addresses;
    private final Settings settings;

    Designs(DSLContext db, JsonMapper json, Access access, History history, Company.Current companies, Addresses addresses, Settings settings) {
        this.db = db;
        this.json = json;
        this.access = access;
        this.history = history;
        this.companies = companies;
        this.addresses = addresses;
        this.settings = settings;
    }

    private Content content(org.jooq.Record row) {
        return row == null ? EMPTY : new Content(row.get(0, String.class), row.get(1, String.class), List.of(json.readValue(row.get(2, String.class), Block[].class)));
    }

    /** Checks no permission. */
    Content get(Place at) {
        return content(switch (at.type()) {
            case CAMPAIGN -> db.fetchOne("SELECT subject, preview, blocks::text FROM marketing.campaign_version WHERE campaign_id = ?::uuid AND letter = ?", at.id(), at.letter());
            case TEMPLATE -> db.fetchOne("SELECT subject, preview, blocks::text FROM marketing.template WHERE id = ?::uuid", at.id());
            case FORM -> db.fetchOne("SELECT '', '', blocks::text FROM marketing.form WHERE id = ?::uuid", at.id());
            default -> throw Problem.notFound();
        });
    }

    /** Checks no permission. */
    void put(Place at, Content content) {
        var blocks = json.writeValueAsString(Design.clean(content.blocks()));
        String subject = short_(content.subject(), "subject"), preview = short_(content.preview(), "preview");
        switch (at.type()) {
            case CAMPAIGN -> {
                if (at.letter() == null || !at.letter().matches("[AB]")) throw Problem.notFound();
                db.execute("""
                        INSERT INTO marketing.campaign_version (company_id, campaign_id, letter, subject, preview, blocks) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::jsonb)
                        ON CONFLICT (company_id, campaign_id, letter) DO UPDATE SET subject = excluded.subject, preview = excluded.preview, blocks = excluded.blocks""", Actor.current().requireCompany(), at.id(), at.letter(), subject, preview, blocks);
            }
            case TEMPLATE -> db.execute("UPDATE marketing.template SET subject = ?, preview = ?, blocks = ?::jsonb WHERE id = ?::uuid", subject, preview, blocks, at.id());
            case FORM -> db.execute("UPDATE marketing.form SET blocks = ?::jsonb WHERE id = ?::uuid", blocks, at.id());
            default -> throw Problem.notFound();
        }
    }

    private static String short_(String text, String field) {
        var plain = Texts.line(text);
        if (plain != null && plain.length() > 200) throw Problem.invalidField(field, "Use at most 200 characters.");
        return plain == null ? "" : plain;
    }

    void save(Place at, Content content) {
        var record = access.edit(at.type(), at.id());
        if (at.type().equals(CAMPAIGN) && !record.is("state", "DRAFT")) throw Problem.conflict("This campaign is planned or was sent, so its mail stays as it is.");
        put(at, content);
        history.add(at.type(), at.id(), at.letter() == null ? "content changed" : "content of version " + at.letter() + " changed");
    }

    // Filling in

    /** What the personal fields say for a contact. */
    Map<String, String> person(UUID contact, String email) {
        var row = db.fetchOne("""
                SELECT c.name, c.kind = 'PERSON', c.job_title, coalesce(o.name, CASE WHEN c.kind = 'ORGANISATION' THEN c.name END), (SELECT a.city FROM contacts.address a WHERE a.parent_id = c.id AND a.city IS NOT NULL ORDER BY a.position LIMIT 1), c.email
                  FROM contacts.contact c LEFT JOIN contacts.contact o ON o.id = c.organisation_id WHERE c.id = ?::uuid""", contact);
        var words = new HashMap<String, String>();
        words.put("company", companies.get().name());
        if (row == null) return words;
        words.put("name", row.get(0, String.class));
        if (row.get(1, Boolean.class)) words.put("first_name", row.get(0, String.class).strip().split("\\s+")[0]);
        words.put("job_title", row.get(2, String.class));
        words.put("organisation", row.get(3, String.class));
        words.put("city", row.get(4, String.class));
        words.put("email", email == null ? row.get(5, String.class) : email);
        return words;
    }

    Design.Look look(boolean dark, UnaryOperator<String> link) {
        return new Design.Look(companies.get().brandColor(), dark, link, this::picture);
    }

    String picture(UUID id) { return addresses.api("picture/" + Actor.current().requireCompany() + "/" + id); }

    /** @param leave where the mail is stopped */
    Design.Foot foot(String why, String leave, String pixel) {
        var address = settings.get().postalAddress();
        return new Design.Foot(companies.get().name(), address == null ? "Your postal address goes here. Add it in the marketing settings." : address, why, leave, pixel);
    }

    /** As a mail that nobody was sent yet, for a real contact or for nobody in particular. */
    Design.Mail sample(Content content, UUID contact, boolean dark) {
        if (contact != null) access.see(com.modulyard.contacts.Contacts.CONTACT, contact);
        var words = contact == null ? Map.of("name", "Alex Example", "company", companies.get().name(), "email", "alex@example.com") : person(contact, null);
        return Design.mail(content.subject(), content.preview(), Design.clean(content.blocks()), words, look(dark, url -> url), foot("This is a test. The real mail says here when the person allowed it.", addresses.form("").replace("/form/", "/leave/test"), null));
    }

    List<Design.Issue> issues(UUID campaign, boolean test) {
        var found = new java.util.ArrayList<Design.Issue>();
        for (var letter : test ? List.of("A", "B") : List.of("A")) {
            var content = get(new Place(CAMPAIGN, campaign, letter));
            found.addAll(Design.issues(content.subject(), content.preview(), content.blocks(), letter, true));
        }
        return found;
    }
}
