package com.modulyard.charity.internal;

import com.modulyard.charity.Charity;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** What givers, volunteers and people who asked for help read in their mail. Each one is about something they did themselves. */
@Component
class Letters {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d MMM yyyy, HH:mm", Locale.ENGLISH), TIME = DateTimeFormatter.ofPattern("HH:mm");
    static final Map<String, String> EVERY = Map.of("MONTH", "every month", "QUARTER", "every three months", "YEAR", "every year");

    private final DSLContext db;
    private final Company.Current companies;
    private final Jobs jobs;
    private final Settings settings;
    private final Notifications notifications;
    private final String webUrl;

    Letters(DSLContext db, Company.Current companies, Jobs jobs, Settings settings, Notifications notifications, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.companies = companies;
        this.jobs = jobs;
        this.settings = settings;
        this.notifications = notifications;
        this.webUrl = webUrl;
    }

    private String page(String path, Object id) { return webUrl + "/" + path + "/" + Actor.current().requireCompany() + (id == null ? "" : "/" + id); }
    private Object key(String table, UUID id) { return db.fetchSingle("SELECT key FROM charity." + table + " WHERE id = ?::uuid", id).get(0); }
    String give() { return page("give", null); }
    String appeal(UUID id) { return page("give", id); }
    String fundraiser(Rec f) { return page("give", f.link("appealId")) + "?for=" + f.id(); }
    /** With the name and the address of the giver, so this link is only for their mail and for people who sign in. */
    String gift(Rec g) { return page("gift", db.fetchSingle("SELECT receipt_key FROM charity.gift WHERE id = ?::uuid", g.id()).get(0)); }
    /** For the browser that gives. It shows the gift and not who the giver is. */
    String paying(Rec g) { return page("gift", key("gift", g.id())); }
    String giver(Rec g) { return page("giving", key("giver", g.id())); }
    String shifts() { return page("helping", null); }
    String volunteer(UUID id) { return page("helping", key("volunteer", id)); }
    String help() { return page("ask-for-help", null); }

    String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }
    private void mail(String to, String name, String subject, String text) {
        if (to != null) jobs.add(Email.KIND, new Email(to, subject.replaceAll("[\\s\\p{Cntrl}]+", " "), "Hello " + name + ",\n\n" + text + "\n\n" + companies.get().name()));
    }
    private String email(UUID contact) { return db.fetchSingle("SELECT email FROM contacts.contact WHERE id = ?::uuid", contact).get(0, String.class); }
    private void tell(String owned, UUID by, String text, String type, UUID id) {
        var person = db.fetchSingle("SELECT owner_id FROM charity." + owned + " WHERE id = ?::uuid", by).get(0, UUID.class);
        if (person != null) notifications.send(Notifications.Kind.ALERT, List.of(person), text, type, id);
    }

    /** @param mail false when a person writes or calls. The receipt goes out all the same. */
    void thanks(Rec g, Rec giver, boolean mail) {
        var appeal = g.link("appealId") == null ? null : db.fetchSingle("SELECT name, thanks FROM charity.appeal WHERE id = ?::uuid", g.link("appealId"));
        var words = appeal != null && appeal.get(1) != null ? appeal.get(1, String.class) : settings.get().thanks();
        boolean goods = g.is("kind", "GOODS");
        if (mail || g.is("channel", "ONLINE")) mail(email(g.link("contactId")), giver.text("name"), "Thank you", "thank you for your gift" + (goods ? "" : " of " + money(g.number("amount"))) + (appeal == null ? "" : " for " + appeal.get(0)) + ".\n\n" + (words == null ? "" : words + "\n\n")
                + (goods ? "We received: " + g.text("what") + "\n\n" : "") + "Your receipt " + g.text("number") + " is here:\n" + gift(g) + "\n\nAll your gifts, and the statement of each year:\n" + giver(giver));
        if (g.link("fundraiserId") == null) return;
        var f = db.fetchSingle("SELECT person, contact_id, name FROM charity.fundraiser WHERE id = ?::uuid", g.link("fundraiserId"));
        mail(email(f.get(1, UUID.class)), f.get(0, String.class), "A gift for " + f.get(2), (g.yes("anonymous") ? "somebody" : giver.text("name")) + " gave " + money(g.number("amount")) + " on your page." + (g.text("message") == null ? "" : "\n\n\"" + g.text("message") + "\"") + "\n\nPlease thank them too.");
    }
    /** Somebody gives with their bank. */
    void expected(Rec g, Rec giver) {
        var how = settings.get().howToPay();
        mail(email(g.link("contactId")), giver.text("name"), "How to give", "thank you for wanting to give " + money(g.number("amount")) + ".\n\n" + (how == null ? "Please ask us where to send it." : how) + "\n\nPlease write this number with it: " + g.text("number") + "\n\nThis page shows when it arrived:\n" + gift(g));
    }
    void reminder(Rec g, Rec giver) {
        var how = settings.get().howToPay();
        mail(email(g.link("contactId")), giver.text("name"), "Your gift " + g.text("number"), "you wanted to give " + money(g.number("amount")) + " on " + companies.get().date(g.date("dueOn")) + ", and we did not find it yet. If it is on its way, thank you, and forget this mail. If you changed your mind, that is fine too."
                + (how == null ? "" : "\n\n" + how) + "\n\n" + gift(g));
    }
    void promised(Rec p, Rec giver) {
        var how = settings.get().howToPay();
        mail(email(p.link("contactId")), giver.text("name"), "Thank you for giving " + EVERY.get(p.text("every")), "you give " + money(p.number("amount")) + " " + EVERY.get(p.text("every")) + ". " + (p.is("payBy", "CARD") ? "We take it from your card, the next time on " + companies.get().date(p.date("nextOn")) + "." : "Please set this up with your bank." + (how == null ? "" : "\n\n" + how))
                + "\n\nYou can change the amount, pause or stop at any time:\n" + giver(giver));
    }
    /** @param again when we try once more, or null when we stopped */
    void refused(Rec g, Rec giver, LocalDate again) {
        mail(email(g.link("contactId")), giver.text("name"), "We could not take your gift", "your card was not accepted for your gift of " + money(g.number("amount")) + ". " + (again == null ? "We do not try again. If you want to go on giving, open this page and use a card that works:" : "We try again on " + companies.get().date(again) + ". You can also give it now, with another card:") + "\n" + (again == null ? giver(giver) : gift(g)));
        if (again == null) tell("promise", g.link("promiseId"), "The card of " + giver.text("name") + " was refused three times. The regular gift is paused.", Charity.PROMISE, g.link("promiseId"));
    }
    void statement(Rec giver, int year) { mail(email(giver.link("contactId")), giver.text("name"), "Your gifts in " + year, "thank you for your help in " + year + ". The statement with all your gifts of that year is here, to print or to keep:\n" + giver(giver) + "?year=" + year); }
    void giverPage(Rec giver) { mail(email(giver.link("contactId")), giver.text("name"), "Your gifts", "here you see all your gifts, and change the ones that come again and again:\n" + giver(giver)); }

    void fundraiserOpen(Rec f) { mail(email(f.link("contactId")), f.text("person"), "Your page is open", "thank you for collecting for us. Your page is ready, so tell everybody:\n" + fundraiser(f)); }
    void fundraiserWaits(Rec f) { tell("appeal", f.link("appealId"), f.text("person") + " wants to collect for you. Look at their page before it opens.", Charity.FUNDRAISER, f.id()); }

    void helpAnswer(Rec h) {
        mail(h.text("email"), h.text("name"), "Your request " + h.text("number"), h.is("state", "REFUSED") ? "we looked at your request, and we are sorry that we cannot help you with it." + (h.text("reason") == null ? "" : "\n\n" + h.text("reason")) : "we can help you. We get in touch with you about the next steps." + (h.text("reason") == null ? "" : "\n\n" + h.text("reason")));
    }
    void helpArrived(Rec h) { mail(h.text("email"), h.text("name"), "We got your request", "we received your request. Its number is " + h.text("number") + ". Somebody reads it and answers you."); }

    // ---- volunteers

    String when(Rec shift) {
        var zone = companies.get().timeZone();
        var from = ((OffsetDateTime) shift.get("startsAt")).atZoneSameInstant(zone);
        var to = ((OffsetDateTime) shift.get("endsAt")).atZoneSameInstant(zone);
        return WHEN.format(from) + " to " + (from.toLocalDate().equals(to.toLocalDate()) ? TIME.format(to) : WHEN.format(to));
    }
    private String facts(Rec shift) { return shift.text("name") + "\n" + when(shift) + (shift.text("place") == null ? "" : "\n" + shift.text("place")) + (shift.text("about") == null ? "" : "\n\n" + shift.text("about")); }
    private void volunteer(UUID id, String subject, String text) {
        var v = db.fetchSingle("SELECT name, email FROM charity.volunteer WHERE id = ?::uuid", id);
        mail(v.get(1, String.class), v.get(0, String.class), subject, text + "\n\nYour page, with all your times:\n" + volunteer(id));
    }
    void welcome(UUID volunteer, boolean active) { volunteer(volunteer, active ? "Welcome" : "Thank you for wanting to help", active ? "it is good to have you. You can choose when you help now." : "we get in touch with you soon. After that you can choose when you help."); }
    void volunteerPage(UUID volunteer) { volunteer(volunteer, "Your page", "here you choose when you help."); }
    void joined(UUID volunteer, Rec shift) { volunteer(volunteer, "You help: " + shift.text("name"), "thank you. This is what you take on:\n\n" + facts(shift)); }
    void tomorrow(UUID volunteer, Rec shift) { volunteer(volunteer, "Tomorrow: " + shift.text("name"), "we count on you.\n\n" + facts(shift) + "\n\nIf you cannot come, please tell us on your page now."); }
    void calledOff(UUID volunteer, Rec shift) { volunteer(volunteer, "Does not take place: " + shift.text("name"), "this does not take place:\n\n" + facts(shift)); }
    void moved(UUID volunteer, Rec shift) { volunteer(volunteer, "New time or place: " + shift.text("name"), "something changed. This is what counts now:\n\n" + facts(shift)); }
    void left(Rec shift, String name) { tell("shift", shift.id(), name + " cannot come to " + shift.text("name") + ".", Charity.SHIFT, shift.id()); }
}
