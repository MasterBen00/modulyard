package com.modulyard.learning.internal;

import com.modulyard.learning.internal.Progress.Enrolment;
import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Emails to learners, with an address that opens exactly what they are about, and notices to trainers. */
@Component
class Messages {

    private static final int LINK_DAYS = 400;

    private final DSLContext db;
    private final Jobs jobs;
    private final Company.Current companies;
    private final Notifications notifications;
    private final String webUrl;

    Messages(DSLContext db, Jobs jobs, Company.Current companies, Notifications notifications, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.jobs = jobs;
        this.companies = companies;
        this.notifications = notifications;
        this.webUrl = webUrl;
    }

    /** A new private link for somebody outside. Older ones keep working until they end or are stopped. */
    String link(UUID contact) {
        var token = Tokens.make();
        db.execute("INSERT INTO learning.link (company_id, contact_id, token_hash, ends_at) VALUES (?::uuid, ?::uuid, ?, now() + make_interval(days => ?))", Actor.current().requireCompany(), contact, Tokens.hash(token), LINK_DAYS);
        return token;
    }

    /** Also those that were made for a contact card that became part of this one. */
    void stopLinks(UUID contact) {
        db.execute("WITH RECURSIVE card (id) AS (SELECT ?::uuid UNION SELECT c.id FROM contacts.contact c JOIN card ON c.merged_into_id = card.id) DELETE FROM learning.link WHERE contact_id IN (SELECT id FROM card)", contact);
    }

    String address(Who who, UUID enrolment) { return webUrl + (who.user() != null ? "/learning/my/" : "/open/learning/" + link(who.contact()) + "/") + enrolment; }

    /** Null when they have no address that works, or no longer sign in here. */
    String email(Who who) {
        var row = who.user() != null ? db.fetchOne("SELECT u.email FROM platform.app_user u JOIN platform.membership m ON m.user_id = u.id WHERE u.id = ?::uuid AND m.company_id = platform.current_company() AND m.active AND u.email_confirmed_at IS NOT NULL", who.user())
                : db.fetchOne("SELECT email FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL", who.contact());
        return row == null ? null : row.get(0, String.class);
    }

    void mail(String to, String name, String subject, String text) {
        if (to != null) jobs.add(Email.KIND, new Email(to, subject.replaceAll("\\s+", " "), "Hello " + name + ",\n\n" + text + "\n\n" + companies.get().name()));
    }

    /** @return whether there was an address to send it to */
    boolean tell(Enrolment e, String subject, String text) {
        var to = email(e.who());
        if (to != null) mail(to, e.learner(), subject, text + "\n\n" + address(e.who(), e.id()) + (e.who().user() == null ? "\n\nThis link is only for you. Everybody who has it can open your courses." : ""));
        return to != null;
    }

    private String by(LocalDate due) { return due == null ? "" : " Please finish it by " + companies.get().date(due) + "."; }

    void enrolled(Enrolment e) { tell(e, "New course: " + e.courseName(), "You can start the course “" + e.courseName() + "”." + by(e.due()) + "\n\nOpen it here:"); }

    void due(Enrolment e, boolean before, List<String> missing) {
        var open = missing.stream().limit(10).map(m -> "- " + m).toList();
        tell(e, (before ? "Due soon: " : "Overdue: ") + e.courseName(), "The course “" + e.courseName() + "” " + (before ? "is due on " : "was due on ") + companies.get().date(e.due()) + ".\n\nStill to do:\n" + String.join("\n", open)
                + (missing.size() > open.size() ? "\n- and " + (missing.size() - open.size()) + " more" : "") + "\n\nGo on here:");
    }

    void finished(Enrolment e, boolean certificate) { tell(e, "Finished: " + e.courseName(), "Well done. You have finished the course “" + e.courseName() + "”." + (certificate ? " Your certificate is ready." : "") + "\n\nSee it here:"); }

    void later(Enrolment e) { tell(e, "Did it help? " + e.courseName(), "Some weeks ago you finished the course “" + e.courseName() + "”. Does it help you in your work? It takes one minute to tell us."); }

    void marked(Enrolment e, String what, boolean passed, String feedback) {
        tell(e, (passed ? "Passed: " : "Marked: ") + what, "Your trainer looked at “" + what + "” in the course “" + e.courseName() + "”. " + (passed ? "You passed." : "It is not passed yet.") + (feedback == null ? "" : "\n\n" + feedback) + "\n\nSee it here:");
    }

    void session(Enrolment e, String subject, String text) { tell(e, subject + ": " + e.courseName(), text + "\n\nYour course:"); }

    /** Tells the trainer of the course. */
    void trainer(Enrolment e, String text, String type, UUID id) {
        if (e.owner() != null) notifications.send(Notifications.Kind.ALERT, List.of(e.owner()), text, type, id);
    }
}
