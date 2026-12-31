package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Records;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Writes to leads and customers from templates, and never to someone who asked us to stop. */
@Component
class Emails {

    static final String SEND = "crm.email.send";
    private static final Pattern WORD = Pattern.compile("\\{([a-z_]+)}");
    private static final List<String> WORDS = List.of("name", "first_name", "organisation", "deal", "value", "me", "company");

    /** @param type "crm.lead" or "crm.deal" */
    record About(String type, UUID id, UUID templateId) {}
    /** @param stopped this person asked for no more emails */
    record Filled(String to, String subject, String text, boolean stopped) {}
    record Send(String type, UUID id, String subject, String text) {}
    private record Reader(String name, String organisation, String email, String deal, java.math.BigDecimal value) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Access access;
    private final Jobs jobs;
    private final Company.Current companies;
    private final String webUrl;

    Emails(DSLContext db, ObjectProvider<Records> records, Access access, Jobs jobs, Company.Current companies, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.access = access;
        this.jobs = jobs;
        this.companies = companies;
        this.webUrl = webUrl;
    }

    /** @return what is wrong, or null */
    static String unknownWord(String text) {
        var words = WORD.matcher(text);
        while (words.find()) if (!WORDS.contains(words.group(1))) return "{" + words.group(1) + "} is not known. Use " + String.join(", ", WORDS.stream().map(w -> "{" + w + "}").toList()) + ".";
        return null;
    }

    void checkTemplate(Draft draft) {
        for (var field : List.of("subject", "text")) {
            if (draft.get(field) == null) continue;
            var wrong = unknownWord(draft.text(field));
            if (wrong != null) draft.problem(field, wrong);
        }
    }

    private Reader reader(String type, UUID id) {
        if (type == null || !type.equals(LEAD) && !type.equals(DEAL)) throw Problem.notFound();
        var record = records.getObject().get(type, id);
        if (type.equals(LEAD)) return new Reader(record.text("name"), record.text("organisation"), record.text("email"), record.text("name"), record.number("value"));
        var customer = Actor.withModuleRights(() -> records.getObject().get(Contacts.CONTACT, record.link("contactId")));
        var person = record.get("personId") == null ? customer : Actor.withModuleRights(() -> records.getObject().get(Contacts.CONTACT, record.link("personId")));
        return new Reader(person.text("name"), customer.text("name"), person.get("email") == null ? customer.text("email") : person.text("email"), record.text("name"), record.number("value"));
    }

    String address(String type, UUID id) { return Actor.withModuleRights(() -> reader(type, id)).email(); }

    boolean stopped(String email) {
        return email != null && db.fetchOne("SELECT 1 FROM crm.email_choice WHERE email = lower(?) AND stopped_at IS NOT NULL LIMIT 1", email) != null;
    }

    Filled fill(About about) {
        Actor.current().require(SEND);
        var reader = reader(about.type(), about.id());
        if (about.templateId() == null) return new Filled(reader.email(), "", "", stopped(reader.email()));
        var template = records.getObject().get(EMAIL_TEMPLATE, about.templateId());
        var words = words(reader, Actor.current().userId());
        return new Filled(reader.email(), fill(template.text("subject"), words), fill(template.text("text"), words), stopped(reader.email()));
    }

    private Map<String, String> words(Reader reader, UUID user) {
        var company = companies.get();
        var words = new HashMap<String, String>();
        words.put("name", reader.name());
        words.put("first_name", reader.name().split("\\s+")[0]);
        words.put("organisation", reader.organisation());
        words.put("deal", reader.deal());
        words.put("value", reader.value() == null ? null : company.currencyCode() + " " + company.money(reader.value()));
        words.put("me", me(user).get(0, String.class));
        words.put("company", company.name());
        return words;
    }

    private static String fill(String text, Map<String, String> words) {
        return WORD.matcher(text).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(java.util.Objects.requireNonNullElse(words.get(m.group(1)), "")));
    }

    private org.jooq.Record me(UUID user) {
        return db.fetchSingle("SELECT name, email FROM platform.app_user WHERE id = ?::uuid", user);
    }

    /** @return the activity that keeps the email */
    UUID send(Send email) {
        Actor.current().require(SEND);
        var reader = reader(email.type(), email.id());
        access.edit(email.type(), records.getObject().get(email.type(), email.id()));
        var subject = Leads.clean(email.subject(), 200);
        var text = Leads.clean(email.text(), 20_000);
        if (subject == null) throw Problem.invalidField("subject", "Write a subject.");
        if (text == null) throw Problem.invalidField("text", "Write something first.");
        if (reader.email() == null) throw Problem.invalid("There is no email address yet. Add one first.");
        return post(email.type(), email.id(), reader, subject, text, Actor.current().userId());
    }

    /** One email of a sequence, in the name of the person who started it. */
    void follow(String type, UUID id, String subject, String text, UUID user) {
        var reader = Actor.withModuleRights(() -> reader(type, id));
        var words = words(reader, user);
        post(type, id, reader, fill(subject, words), fill(text, words), user);
    }

    private UUID post(String type, UUID id, Reader reader, String subject, String text, UUID user) {
        // The lock waits for someone who is pressing "stop" at this moment.
        var choice = db.fetchSingle("INSERT INTO crm.email_choice (company_id, email, code) VALUES (?::uuid, lower(?), ?) ON CONFLICT (company_id, email) DO UPDATE SET email = excluded.email RETURNING code, stopped_at", Actor.current().requireCompany(), reader.email(), Tokens.make());
        if (choice.get(1) != null) throw Problem.invalid("This person asked for no more emails, so nothing was sent.");
        var me = me(user);
        var company = companies.get();
        jobs.add(Email.KIND, new Email(reader.email(), subject.replaceAll("\\s+", " "), text + "\n\n" + me.get(0) + "\n" + company.name() + "\nTo answer, write to " + me.get(1)
                + "\n\n--\nNo more emails from us? Open " + webUrl + "/open/crm/stop/" + choice.get(0)));
        var values = new HashMap<String, Object>(Map.of("name", subject, "kind", "EMAIL", "done", true, "note", text, type.equals(LEAD) ? "leadId" : "dealId", id, "ownerId", user));
        return Actor.withModuleRights(() -> records.getObject().create(ACTIVITY, values));
    }

    /** For someone outside the company, with the secret address from an email. */
    boolean stop(String code, boolean now) {
        var choice = now ? db.fetchOne("UPDATE crm.email_choice SET stopped_at = coalesce(stopped_at, now()) WHERE code = ? RETURNING stopped_at", code) : db.fetchOne("SELECT stopped_at FROM crm.email_choice WHERE code = ?", code);
        if (choice == null) throw Problem.notFound();
        return choice.get(0) != null;
    }
}
