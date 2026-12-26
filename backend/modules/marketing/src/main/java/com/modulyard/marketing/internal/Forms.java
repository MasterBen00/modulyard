package com.modulyard.marketing.internal;

import static com.modulyard.contacts.Contacts.CONTACT;
import static com.modulyard.marketing.Marketing.ENTRY;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Records;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Forms on pages of our own, which anybody can fill in. */
@Component
class Forms {

    record Form(UUID id, String name, String title, boolean open, boolean askPhone, boolean askOrganisation, boolean askMessage, String wording, UUID campaign, String source, String button, String thanks, boolean makeLead, UUID owner) {}
    /** @param from the signed word that a link of ours added, or null; @param website a trap: people never see this field, but programs that fill in everything do */
    record Sent(String name, String email, String phone, String organisation, String message, boolean agreed, String from, String website) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Consents consents;
    private final Addresses addresses;
    private final CrmLink crm;
    private final Notifications notifications;

    Forms(DSLContext db, ObjectProvider<Records> records, Consents consents, Addresses addresses, CrmLink crm, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.consents = consents;
        this.addresses = addresses;
        this.crm = crm;
        this.notifications = notifications;
    }

    void check(Draft d) {
        if (d.isNew()) d.set("code", Addresses.code());
        d.setIfEmpty("button", "Send");
        d.setIfEmpty("thanks", "Thank you. We have got your answer.");
    }

    Form open(String code) {
        var form = db.resultQuery("SELECT id, name, title, open, ask_phone, ask_organisation, ask_message, wording, campaign_id, source, button, thanks, make_lead, owner_id FROM marketing.form WHERE code = ? AND archived_at IS NULL", code)
                .fetchOne(r -> new Form(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, Boolean.class), r.get(5, Boolean.class), r.get(6, Boolean.class), r.get(7, String.class),
                        r.get(8, UUID.class), r.get(9, String.class), r.get(10, String.class), r.get(11, String.class), r.get(12, Boolean.class), r.get(13, UUID.class)));
        if (form == null || !form.open()) throw Problem.notFound();
        return form;
    }

    /** Checks and cleans everything, as anybody can send anything. */
    static Sent clean(Form form, Sent sent) {
        var problems = new LinkedHashMap<String, String>();
        String name = Texts.line(sent.name()), email = Texts.email(sent.email()), phone = form.askPhone() ? Texts.line(sent.phone()) : null, organisation = form.askOrganisation() ? Texts.line(sent.organisation()) : null,
                message = form.askMessage() ? Texts.lines(sent.message()) : null;
        if (name == null) problems.put("name", "Enter your name.");
        else if (name.length() > 200) problems.put("name", "Use at most 200 characters.");
        if (email == null || !Texts.isEmail(email)) problems.put("email", "Enter a complete email address.");
        if (phone != null && !phone.matches("[+0-9 ()\\-./x]{3,40}")) problems.put("phone", "Enter a phone number.");
        if (organisation != null && organisation.length() > 200) problems.put("organisation", "Use at most 200 characters.");
        if (message != null && message.length() > 5000) problems.put("message", "Use at most 5,000 characters.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        return new Sent(name, email, phone, organisation, message, sent.agreed() && form.wording() != null, sent.from(), null);
    }

    /** @param sent already cleaned */
    void receive(Form form, Sent sent) {
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('marketing.form ' || ? || ' ' || ?, 0))", Actor.current().requireCompany().toString(), sent.email());
        var campaign = form.campaign();
        var source = form.source() == null ? form.name() : form.source();
        UUID message = null, link = null;
        var fromMail = addresses.find(Addresses.FROM_MAIL, sent.from()).filter(p -> p.company().equals(Actor.current().companyId()));
        var fromLink = addresses.find(Addresses.FROM_LINK, sent.from()).filter(p -> p.company().equals(Actor.current().companyId()));
        if (fromMail.isPresent()) {
            var m = db.fetchOne("SELECT m.id, m.campaign_id, c.name FROM marketing.message m JOIN marketing.campaign c ON c.id = m.campaign_id WHERE m.id = ?::uuid", fromMail.get().first());
            if (m != null) {
                message = m.get(0, UUID.class);
                campaign = m.get(1, UUID.class);
                source = "Email campaign";
            }
        } else if (fromLink.isPresent()) {
            var l = db.fetchOne("SELECT id, campaign_id, source FROM marketing.tracked_link WHERE id = ?::uuid", fromLink.get().first());
            if (l != null) {
                link = l.get(0, UUID.class);
                if (l.get(1) != null) campaign = l.get(1, UUID.class);
                if (l.get(2) != null) source = l.get(2, String.class);
            }
        }
        // What strangers type never changes a contact we already have. It is only kept with the answer.
        var known = consents.contactOf(sent.email());
        var person = new HashMap<String, Object>(Map.of("name", sent.name(), "kind", "PERSON", "email", sent.email()));
        person.put("phone", sent.phone());
        person.put("ownerId", form.owner());
        UUID contact = known != null ? known : Actor.withModuleRights(() -> records.getObject().make(CONTACT, person)), lead = null;
        if (form.makeLead() && crm.here()) lead = crm.lead(sent.name(), sent.email(), sent.phone(), sent.organisation(), sent.message(), source, form.owner());

        var values = new HashMap<String, Object>(Map.of("formId", form.id(), "contactId", contact, "name", sent.name(), "email", sent.email(), "agreed", sent.agreed(), "source", source));
        values.put("phone", sent.phone());
        values.put("organisation", sent.organisation());
        values.put("message", sent.message());
        values.put("campaignId", campaign);
        values.put("ownerId", form.owner());
        var entry = Actor.withModuleRights(() -> records.getObject().make(ENTRY, values));
        db.execute("UPDATE marketing.entry SET message_id = ?::uuid, tracked_link_id = ?::uuid, lead_id = ?::uuid WHERE id = ?::uuid", message, link, lead, entry);
        if (sent.agreed()) consents.ask(sent.email(), contact, form.wording(), "Form: " + form.name());
        if (form.owner() != null) notifications.remind(Notifications.Kind.ALERT, List.of(form.owner()), sent.name() + " filled in \"" + form.name() + "\"", ENTRY, entry);
    }
}
