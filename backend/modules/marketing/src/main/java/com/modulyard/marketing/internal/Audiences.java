package com.modulyard.marketing.internal;

import static com.modulyard.contacts.Contacts.CONTACT;
import static com.modulyard.marketing.Marketing.AUDIENCE;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Groups of contacts, and why each of them can get a mail or not. */
@Component
class Audiences {

    /** The same filters as in the list of contacts. @param label readable text for a linked record */
    record Filter(String field, String operator, Object value, String label) {}
    record One(UUID id, String name, String kind, List<Filter> filters, OffsetDateTime workedOutAt) {}
    /** @param reason a fixed word, such as "LEFT"; @param detail a sentence for people */
    record Pick(UUID contact, String name, String email, boolean included, String reason, String detail, UUID consent) {}

    private static final int PAGE = 500, MOST_FILTERS = 20;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Consents consents;
    private final Company.Current companies;
    private final JsonMapper json;
    private final Access access;
    private final History history;

    Audiences(DSLContext db, ObjectProvider<Records> records, Consents consents, Company.Current companies, JsonMapper json, Access access, History history) {
        this.db = db;
        this.records = records;
        this.consents = consents;
        this.companies = companies;
        this.json = json;
        this.access = access;
        this.history = history;
    }

    One get(UUID id) {
        var row = db.fetchOne("SELECT id, name, kind, filters::text, worked_out_at FROM marketing.audience WHERE id = ?::uuid", id);
        if (row == null) throw Problem.notFound();
        return new One(id, row.get(1, String.class), row.get(2, String.class), List.of(json.readValue(row.get(3, String.class), Filter[].class)), row.get(4, OffsetDateTime.class));
    }

    private static Records.Query query(List<Filter> filters, int page, int size) {
        return new Records.Query(null, filters.stream().map(f -> new Records.Filter(f.field(), f.operator(), f.value())).toList(), "createdAt", false, page, size);
    }

    void save(UUID id, List<Filter> filters) {
        access.edit(AUDIENCE, id);
        Access.allContacts();
        if (filters == null || filters.size() > MOST_FILTERS) throw Problem.invalid("Use at most " + MOST_FILTERS + " filters.");
        for (var f : filters) if (f.field() == null || f.operator() == null) throw Problem.invalid("One of the filters is not complete.");
        // Says so now when a filter does not work, and not when a campaign starts.
        records.getObject().find(CONTACT, query(filters, 0, 1));
        db.execute("UPDATE marketing.audience SET filters = ?::jsonb, updated_at = now() WHERE id = ?::uuid", json.writeValueAsString(filters), id);
        history.add(AUDIENCE, id, "filters changed to: " + words(filters));
    }

    /** Keeps exactly the contacts that match now. */
    int fix(UUID id) {
        access.edit(AUDIENCE, id);
        Access.allContacts();
        var audience = get(id);
        if (!audience.kind().equals("FIXED")) throw Problem.conflict("This audience is live, so it works itself out each time.");
        var people = matching(audience.filters(), Integer.MAX_VALUE);
        db.execute("DELETE FROM marketing.audience_member WHERE audience_id = ?::uuid", id);
        var batch = db.batch("INSERT INTO marketing.audience_member (company_id, audience_id, contact_id) VALUES (?::uuid, ?::uuid, ?::uuid)");
        for (var person : people) batch = batch.bind(Actor.current().requireCompany(), id, person.id());
        if (!people.isEmpty()) batch.execute();
        db.execute("UPDATE marketing.audience SET worked_out_at = now() WHERE id = ?::uuid", id);
        history.add(AUDIENCE, id, "fixed with " + people.size() + " contacts");
        return people.size();
    }

    private record Person(UUID id, String name, String email, String phone, boolean archived) {}
    /** Somebody in an audience, with the phone as it was written down. */
    record Reach(UUID id, String name, String phone, boolean archived) {}

    /** Everybody in the audience, for something other than mail. */
    List<Reach> reach(One audience) { return members(audience, Integer.MAX_VALUE).stream().map(p -> new Reach(p.id(), p.name(), p.phone() == null || p.phone().isBlank() ? null : p.phone(), p.archived())).toList(); }

    private List<Person> matching(List<Filter> filters, int most) {
        var found = new ArrayList<Person>();
        // A few are read as one page, everybody in one go.
        if (most <= PAGE) for (Rec r : records.getObject().find(CONTACT, query(filters, 0, most)).rows()) found.add(person(r));
        else records.getObject().each(CONTACT, query(filters, 0, PAGE), r -> { if (found.size() < most) found.add(person(r)); });
        return found;
    }

    private static Person person(Rec r) {
        return new Person(r.id(), r.text("name"), Texts.email(r.text("email")), r.text("phone"), false);
    }

    private List<Person> members(One audience, int most) {
        if (audience.kind().equals("LIVE")) return matching(audience.filters(), most);
        return db.resultQuery("SELECT c.id, c.name, c.email, c.phone, c.archived_at IS NOT NULL FROM marketing.audience_member m JOIN contacts.contact c ON c.id = m.contact_id WHERE m.audience_id = ?::uuid ORDER BY c.created_at, c.id LIMIT ?", audience.id(), most)
                .fetch(r -> new Person(r.get(0, UUID.class), r.get(1, String.class), Texts.email(r.get(2, String.class)), r.get(3, String.class), r.get(4, Boolean.class)));
    }

    /** Decides for every contact of the audience, with the reason. Each address is included at most once. */
    List<Pick> choose(One audience, UUID topic, int most) {
        var people = members(audience, most);
        var known = new HashMap<String, Consents.Status>();
        for (int i = 0; i < people.size(); i += PAGE) known.putAll(consents.of(people.subList(i, Math.min(i + PAGE, people.size())).stream().map(Person::email).filter(java.util.Objects::nonNull).distinct().toList()));
        var company = companies.get();
        var topicName = topic == null ? null : db.fetchSingle("SELECT name FROM marketing.topic WHERE id = ?::uuid", topic).get(0, String.class);
        var match = audience.kind().equals("LIVE") ? "Matches \"" + audience.name() + "\" (" + words(audience.filters()) + ")" : "Is in the fixed audience \"" + audience.name() + "\"";
        var taken = new HashMap<String, String>();
        var picks = new ArrayList<Pick>();
        for (var p : people) {
            var c = p.email() == null ? null : known.get(p.email());
            String reason, detail;
            if (p.archived()) { reason = "ARCHIVED"; detail = "This contact was archived."; }
            else if (p.email() == null) { reason = "NO_ADDRESS"; detail = "This contact has no email address."; }
            else if (c == null) { reason = "NO_PERMISSION"; detail = "No permission is recorded for " + p.email() + "."; }
            else if (c.state().equals("PENDING")) { reason = "NOT_CONFIRMED"; detail = "Was asked to confirm the address by email, and has not done so."; }
            else if (c.state().equals("LEFT")) { reason = "LEFT"; detail = "Left on " + company.moment(c.leftAt()) + "."; }
            else if ("BOUNCE".equals(c.blocked())) { reason = "BOUNCED"; detail = "Earlier mail to " + p.email() + " came back."; }
            else if ("COMPLAINT".equals(c.blocked())) { reason = "COMPLAINED"; detail = "Marked an earlier mail as spam."; }
            else if (!c.allows(topic)) { reason = "TOPIC"; detail = "Does not want mail about " + topicName + "."; }
            else if (taken.putIfAbsent(p.email(), p.name()) != null) { reason = "SAME_ADDRESS"; detail = "Has the same address as " + taken.get(p.email()) + ", who gets the one copy."; }
            else {
                picks.add(new Pick(p.id(), p.name(), p.email(), true, "INCLUDED", match + ", and said yes on " + company.date(c.givenOn()) + " (" + Consents.howTitle(c.how()) + ").", c.id()));
                continue;
            }
            picks.add(new Pick(p.id(), p.name(), p.email(), false, reason, detail, null));
        }
        return picks;
    }

    /** The filters in words, such as "Customer is Yes, Tags has any of New". */
    String words(List<Filter> filters) {
        if (filters.isEmpty()) return "all contacts";
        var fields = Actor.withModuleRights(() -> records.getObject().fields(CONTACT)).stream().collect(Collectors.toMap(Field::name, f -> f));
        return filters.stream().map(f -> words(f, fields)).collect(Collectors.joining(", "));
    }

    private static String words(Filter f, Map<String, Field> fields) {
        var field = fields.get(f.field());
        var rule = switch (f.operator()) {
            case "is" -> field != null && field.kind() == Field.Kind.TAGS ? "has any of" : "is"; case "not" -> "is not"; case "contains" -> "contains"; case "more" -> "is more than"; case "less" -> "is less than";
            case "at_least" -> "is at least"; case "at_most" -> "is at most"; case "empty" -> "is empty"; case "filled" -> "is filled in"; default -> "is one of";
        };
        var value = f.value() == null ? "" : f.label() != null ? f.label() : f.value() instanceof Boolean yes ? yes ? "Yes" : "No"
                : f.value() instanceof java.util.Collection<?> c ? c.stream().map(String::valueOf).collect(Collectors.joining(" or ")) : field == null ? f.value().toString()
                : field.choices().stream().filter(c -> c.value().equals(f.value().toString())).map(Field.Choice::title).findFirst().orElse(f.value().toString());
        return ((field == null ? f.field() : field.title()) + " " + rule + " " + value).strip();
    }
}
