package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** People who may become customers. */
@Component
class Leads {

    /** @param type "crm.lead" or "contacts.contact" */
    record Match(String type, UUID id, String name, String email, String phone, String why) {}
    /**
     * @param contactId an existing customer to use, or null to find or make one
     * @param makeDeal false for only a contact
     */
    record Convert(UUID contactId, Boolean makeDeal, String dealName, BigDecimal value, LocalDate expectedOn, UUID pipelineId) {}
    record Converted(UUID contactId, UUID dealId) {}
    record Close(UUID reasonId, String note) {}
    /** Someone wrote to us, by a web form or by email. */
    record Message(String name, String organisation, String email, String phone, String city, String subject, String text) {}
    record Landed(String type, UUID id, boolean added) {}

    private static final List<String> OPEN = List.of("NEW", "WORKING");

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Pipelines pipelines;
    private final Assigning assigning;
    private final Access access;
    private final Notifications notifications;
    private final Company.Current companies;
    private final Scores scores;
    private final Sequences sequences;

    Leads(DSLContext db, ObjectProvider<Records> records, Pipelines pipelines, Assigning assigning, Access access, Notifications notifications, Company.Current companies, Scores scores, Sequences sequences) {
        this.scores = scores;
        this.sequences = sequences;
        this.db = db;
        this.records = records;
        this.pipelines = pipelines;
        this.assigning = assigning;
        this.access = access;
        this.notifications = notifications;
        this.companies = companies;
    }

    void check(Draft draft) {
        draft.setIfEmpty("state", "NEW");
        var before = draft.isNew() ? null : draft.before().text("state");
        var state = draft.text("state");
        if (!state.equals(before) && state.equals("CONVERTED")) draft.problem("state", "Open the lead and use Convert, so its contact is made.");
        if (!state.equals(before) && state.equals("LOST")) draft.problem("state", "Open the lead and use Close, so the reason is kept.");
        if (draft.number("value") != null && draft.number("value").signum() < 0) draft.problem("value", "This cannot be below zero.");
        if (draft.get("areaId") == null) draft.set("areaId", assigning.areaOf(draft.text("city")));
        var me = Actor.current().userId();
        if (!draft.isNew()) {
            if (!java.util.Objects.equals(draft.before().get("ownerId"), draft.get("ownerId"))) draft.set("mine", false);
        } else if (!draft.yes("mine") && draft.problems().isEmpty() && java.util.Objects.equals(draft.get("ownerId"), me)) {
            assigning.choose(draft.link("areaId"), draft.link("interestId"), draft.link("sourceId")).ifPresent(owner -> draft.set("ownerId", owner));
        }
        if (draft.isNew() && !java.util.Objects.equals(draft.get("ownerId"), me)) draft.set("mine", false);
    }

    void saved(Rec lead) {
        scores.count(lead.id(), null);
        if (lead.version() == 1 && lead.link("ownerId") != null) notifications.send(Notifications.Kind.ALERT, List.of(lead.link("ownerId")), "New lead for you: " + lead.text("name"), LEAD, lead.id());
    }

    static Optional<String> locked(Rec lead) {
        return switch (lead.text("state")) {
            case "CONVERTED" -> Optional.of("This lead became a contact, so it stays as it was.");
            case "LOST" -> Optional.of("This lead is closed. Open it again to change it.");
            default -> Optional.empty();
        };
    }

    /** Other open leads and contacts that look like the same person or business. */
    List<Match> duplicates(UUID id) {
        records.getObject().get(LEAD, id);
        var actor = Actor.current();
        boolean leads = actor.scopeOf(LEAD + ".view").equals(Optional.of(Scope.ALL)), contacts = actor.scopeOf(Contacts.CONTACT + ".view").equals(Optional.of(Scope.ALL));
        return db.resultQuery("""
                WITH me AS (SELECT id, name, organisation, lower(email) AS email, nullif(right(regexp_replace(phone, '\\D', '', 'g'), 10), '') AS phone FROM crm.lead WHERE id = ?::uuid),
                     others AS (SELECT 'crm.lead' AS type, l.id, l.name, l.organisation, l.email, l.phone FROM crm.lead l, me WHERE ? AND l.id <> me.id AND l.archived_at IS NULL AND l.state IN ('NEW', 'WORKING')
                                UNION ALL SELECT 'contacts.contact', c.id, c.name, NULL, c.email, c.phone FROM contacts.contact c WHERE ? AND c.archived_at IS NULL)
                SELECT o.type, o.id, o.name, o.email, o.phone,
                       CASE WHEN lower(o.email) = me.email THEN 'Same email' WHEN right(regexp_replace(o.phone, '\\D', '', 'g'), 10) = me.phone THEN 'Same phone' WHEN platform.similarity(o.name, me.organisation) > 0.6 THEN 'Similar organisation' ELSE 'Similar name' END
                  FROM others o, me
                 WHERE lower(o.email) = me.email OR right(regexp_replace(o.phone, '\\D', '', 'g'), 10) = me.phone OR platform.similarity(o.name, me.name) > 0.6 OR platform.similarity(o.name, me.organisation) > 0.6
                 ORDER BY lower(o.email) = me.email DESC NULLS LAST, right(regexp_replace(o.phone, '\\D', '', 'g'), 10) = me.phone DESC NULLS LAST, platform.similarity(o.name, me.name) DESC, o.id LIMIT 8
                """, id, leads, contacts).fetch(r -> new Match(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class)));
    }

    /** Makes the contact and the deal together. Asking again gives the same contact and deal. */
    Converted convert(UUID id, Convert wish) {
        var all = records.getObject();
        // Others who convert this lead wait here, and then find it done.
        var lead = all.lock(LEAD, id);
        if (lead.text("state").equals("CONVERTED")) return made(lead);
        access.edit(LEAD, lead);
        if (!OPEN.contains(lead.text("state"))) throw Problem.conflict("This lead is closed. Open it again first.");
        var people = people(lead, wish.contactId());
        UUID deal = null;
        if (wish.makeDeal() == null || wish.makeDeal()) {
            var values = new HashMap<String, Object>(Map.of("leadId", id, "contactId", people.customer(), "stageId", pipelines.first(wish.pipelineId()).id(),
                    "name", wish.dealName() == null || wish.dealName().isBlank() ? lead.get("organisation") == null ? lead.text("name") : lead.text("organisation") : wish.dealName()));
            values.put("personId", people.person());
            values.put("value", wish.value() == null ? lead.get("value") : wish.value());
            values.put("expectedOn", wish.expectedOn());
            for (var name : List.of("sourceId", "interestId", "areaId", "note", "ownerId")) values.put(name, lead.get(name));
            deal = all.make(DEAL, values);
        }
        all.set(LEAD, id, Map.of("state", "CONVERTED", "contactId", people.customer(), "closedOn", companies.get().today()), "converted");
        db.execute("UPDATE crm.activity SET deal_id = ?::uuid, contact_id = coalesce(contact_id, ?::uuid), version = version + 1, updated_at = now() WHERE lead_id = ?::uuid", deal, people.customer(), id);
        return new Converted(people.customer(), deal);
    }

    private Converted made(Rec lead) {
        var deal = db.fetchOne("SELECT id FROM crm.deal WHERE lead_id = ?::uuid", lead.id());
        return new Converted(lead.link("contactId"), deal == null ? null : deal.get(0, UUID.class));
    }

    /** @param customer the organisation, or the person when there is none; @param person null when the customer is all we know */
    private record People(UUID customer, UUID person) {}

    private People people(Rec lead, UUID chosen) {
        var all = records.getObject();
        var email = lead.text("email");
        // Two leads of the same person, converted at the same moment, must not make two contacts either.
        if (email != null) db.execute("SELECT pg_advisory_xact_lock(hashtextextended('crm.contact ' || ?::text || ' ' || lower(?::text), 0))", Actor.current().requireCompany().toString(), email);
        boolean seesAll = Actor.current().require(Contacts.CONTACT + ".view") == Scope.ALL;
        UUID person = null, organisation = null;
        if (chosen == null && seesAll) chosen = find("lower(email) = lower(?)", email);
        if (chosen != null) {
            var contact = all.get(Contacts.CONTACT, chosen);
            if (contact.archived()) throw Problem.invalidField("contactId", "This contact is archived. Restore it, or choose another.");
            if (contact.text("kind").equals("PERSON")) {
                person = chosen;
                organisation = contact.link("organisationId");
            } else organisation = chosen;
        }
        if (person == null) {
            if (organisation == null && lead.get("organisation") != null) {
                organisation = seesAll ? find("kind = 'ORGANISATION' AND lower(name) = lower(?)", lead.text("organisation")) : null;
                if (organisation == null) organisation = all.create(Contacts.CONTACT, contact(lead, "ORGANISATION", lead.text("organisation")));
            }
            if (organisation != null && seesAll) person = db.fetch("SELECT id FROM contacts.contact WHERE organisation_id = ?::uuid AND archived_at IS NULL AND lower(name) = lower(?) ORDER BY id LIMIT 1", organisation, lead.text("name")).getValues(0, UUID.class).stream().findFirst().orElse(null);
            if (person == null) {
                var values = contact(lead, "PERSON", lead.text("name"));
                values.put("organisationId", organisation);
                for (var name : List.of("jobTitle", "email", "phone")) values.put(name, lead.get(name));
                person = all.create(Contacts.CONTACT, values);
            }
        }
        var customer = organisation == null ? person : organisation;
        if (!Actor.withModuleRights(() -> records.getObject().get(Contacts.CONTACT, customer)).yes("customer")) all.set(Contacts.CONTACT, customer, Map.of("customer", true), "became a customer");
        return new People(customer, person);
    }

    private UUID find(String where, String value) {
        if (value == null) return null;
        return db.fetch("SELECT id FROM contacts.contact WHERE archived_at IS NULL AND " + where + " ORDER BY kind = 'PERSON' DESC, id LIMIT 1", value).getValues(0, UUID.class).stream().findFirst().orElse(null);
    }

    private static Map<String, Object> contact(Rec lead, String kind, String name) {
        var values = new HashMap<String, Object>(Map.of("kind", kind, "name", name));
        if (lead.get("city") != null && (kind.equals("ORGANISATION") || lead.get("organisation") == null)) values.put("addresses", List.of(Map.of("purpose", "OFFICE", "line1", lead.text("city"))));
        if (lead.get("ownerId") != null) values.put("ownerId", lead.get("ownerId"));
        return values;
    }

    void close(UUID id, Close body) {
        var lead = records.getObject().lock(LEAD, id);
        access.edit(LEAD, lead);
        if (!OPEN.contains(lead.text("state"))) throw Problem.conflict("This lead is already closed.");
        var values = reason(body.reasonId(), "LOST", true, body.note());
        values.putAll(Map.of("state", "LOST", "closedOn", companies.get().today()));
        records.getObject().set(LEAD, id, values, "closed");
    }

    /** Checks a won or lost reason, for leads and deals. */
    Map<String, Object> reason(UUID reason, String kind, boolean required, String note) {
        if (reason == null && required) throw Problem.invalidField("reasonId", "Choose why.");
        if (reason != null && db.fetchOne("SELECT 1 FROM crm.reason WHERE id = ?::uuid AND kind = ? AND archived_at IS NULL LIMIT 1", reason, kind) == null) throw Problem.invalidField("reasonId", "Choose one from the list.");
        var values = new HashMap<String, Object>();
        values.put("reasonId", reason);
        values.put("closeNote", note);
        return values;
    }

    void reopen(Rec lead) {
        access.edit(LEAD, lead);
        var values = new HashMap<String, Object>(Map.of("state", "WORKING"));
        for (var name : List.of("reasonId", "closeNote", "closedOn")) values.put(name, null);
        records.getObject().set(LEAD, lead.id(), values, "opened again");
    }

    /**
     * A message from outside. Someone we already talk to does not become a second lead: the message goes to the open lead or deal.
     *
     * @param owner who gets the lead when no rule fits, or null
     */
    Landed receive(Message message, String kind, UUID source, UUID interest, UUID owner) {
        return Actor.withModuleRights(() -> {
            var company = Actor.current().requireCompany().toString();
            if (message.email() != null) {
                sequences.replied(message.email());
                db.execute("SELECT pg_advisory_xact_lock(hashtextextended('crm.message ' || ?::text || ' ' || lower(?::text), 0))", company, message.email());
                var known = db.fetchOne("SELECT 'crm.lead' AS type, id, owner_id FROM crm.lead WHERE lower(email) = lower(?) AND state IN ('NEW', 'WORKING') AND archived_at IS NULL ORDER BY id DESC LIMIT 1", message.email());
                if (known == null) known = db.fetchOne("""
                        SELECT 'crm.deal', d.id, d.owner_id FROM crm.deal d WHERE d.state = 'OPEN' AND d.archived_at IS NULL
                           AND EXISTS (SELECT 1 FROM contacts.contact c WHERE c.id IN (d.person_id, d.contact_id) AND lower(c.email) = lower(?)) ORDER BY d.id DESC LIMIT 1""", message.email());
                if (known != null) {
                    var type = known.get(0, String.class);
                    var id = known.get(1, UUID.class);
                    note(message, kind, type, id, known.get(2, UUID.class));
                    if (known.get(2) != null) notifications.remind(Notifications.Kind.ALERT, List.of(known.get(2, UUID.class)), message.name() + " wrote again", type, id);
                    return new Landed(type, id, false);
                }
            }
            var area = assigning.areaOf(message.city());
            var values = new HashMap<String, Object>(Map.of("name", message.name()));
            values.put("organisation", message.organisation());
            values.put("email", message.email());
            values.put("phone", message.phone());
            values.put("city", message.city());
            values.put("areaId", area);
            values.put("sourceId", source);
            values.put("interestId", interest);
            values.put("ownerId", assigning.choose(area, interest, source).orElse(owner));
            values.put("mine", true);
            var id = records.getObject().create(LEAD, values);
            note(message, kind, LEAD, id, records.getObject().get(LEAD, id).link("ownerId"));
            return new Landed(LEAD, id, true);
        });
    }

    private void note(Message message, String kind, String type, UUID id, UUID owner) {
        if (message.text() == null && message.subject() == null) return;
        var values = new HashMap<String, Object>(Map.of("name", message.subject() == null ? "Message from " + message.name() : message.subject(), "kind", kind, "done", true, type.equals(LEAD) ? "leadId" : "dealId", id));
        values.put("note", message.text());
        values.put("ownerId", owner);
        records.getObject().create(ACTIVITY, values);
    }

    static String clean(String text, int most) {
        if (text == null || text.isBlank()) return null;
        var plain = text.strip();
        return plain.length() > most ? plain.substring(0, most) : plain;
    }

    static String email(String text) {
        var found = clean(text, 254);
        return found == null ? null : found.toLowerCase(Locale.ROOT);
    }
}
