package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.BADGE;
import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** A little praise for learning, when the company wants it. Learners see only their own. */
@Configuration
class Badges implements Daily {

    record Mine(String name, String about, LocalDate givenOn) {}
    record Praise(int points, List<Mine> badges) {}

    /** Each course counts once, with its best score: 100 for finishing it, and the score in percent on top. */
    private static final String SUMS = """
            (SELECT user_id, contact_id, count(*) AS courses, sum(100 + round(best)) AS points, count(*) FILTER (WHERE best = 100) AS complete
               FROM (SELECT user_id, contact_id, course_id, max(coalesce(score, 0)) AS best FROM learning.enrolment WHERE state = 'DONE' AND archived_at IS NULL GROUP BY user_id, contact_id, course_id) e GROUP BY user_id, contact_id)""";

    private final DSLContext db;
    private final Company.Current companies;
    private final Notifications notifications;

    Badges(DSLContext db, Company.Current companies, Notifications notifications) {
        this.db = db;
        this.companies = companies;
        this.notifications = notifications;
    }

    @Bean
    RecordType learningBadge() {
        return RecordType.forSetUp(BADGE, "Badge", "Badges", "learning.badge", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("about", "What it praises"),
                Field.choice("needs", "Given for", "COURSES", "Finishing so many courses", "POINTS", "Reaching so many points", "FULL", "So many courses with 100%", "COURSE", "Finishing one course").asRequired().startingWith("COURSES"),
                Field.of("amount", "How many", Kind.WHOLE_NUMBER), Field.link("courseId", "Which course", COURSE).hiddenInList()).beforeSave(Badges::check);
    }

    private static void check(Draft d) {
        if ("COURSE".equals(d.text("needs"))) {
            d.set("amount", null);
            if (d.link("courseId") == null) d.problem("courseId", "Choose the course.");
        } else {
            d.set("courseId", null);
            if (!(d.get("amount") instanceof Number n) || n.longValue() < 1 || n.longValue() > 1_000_000) d.problem("amount", "Enter a number from 1 to 1,000,000.");
        }
    }

    private boolean on() { return db.fetchOne("SELECT 1 FROM learning.settings WHERE points LIMIT 1") != null; }

    /** Gives what was earned and not given yet. @param who only this person, or null for all */
    void give(Progress.Who who, LocalDate today) {
        if (!on()) return;
        for (var r : db.fetch("""
                WITH new AS (INSERT INTO learning.badge_given (company_id, badge_id, user_id, contact_id, given_on)
                    SELECT ?::uuid, b.id, s.user_id, s.contact_id, ?::date FROM learning.badge b CROSS JOIN """ + SUMS + """
                     s WHERE b.archived_at IS NULL AND (?::boolean OR s.user_id = ?::uuid OR s.contact_id = ?::uuid)
                       AND CASE b.needs WHEN 'COURSES' THEN s.courses >= b.amount WHEN 'POINTS' THEN s.points >= b.amount WHEN 'FULL' THEN s.complete >= b.amount
                                ELSE EXISTS (SELECT 1 FROM learning.enrolment e WHERE e.course_id = b.course_id AND e.state = 'DONE' AND e.archived_at IS NULL AND (e.user_id = s.user_id OR e.contact_id = s.contact_id)) END
                    ON CONFLICT DO NOTHING RETURNING badge_id, user_id)
                SELECT n.user_id, b.name, b.id FROM new n JOIN learning.badge b ON b.id = n.badge_id WHERE n.user_id IS NOT NULL""", Actor.current().requireCompany(), today, who == null, who == null ? null : who.user(), who == null ? null : who.contact()))
            notifications.remind(Notifications.Kind.ALERT, List.of(r.get(0, UUID.class)), "You earned the badge " + r.get(1) + ".", BADGE, r.get(2, UUID.class));
    }

    @Override
    public void run(LocalDate today) { give(null, today); }

    /** Null when the company does not use points. */
    Praise of(Progress.Who who) {
        if (!on()) return null;
        var points = db.fetchOne("SELECT points::int FROM " + SUMS + " s WHERE s.user_id = ?::uuid OR s.contact_id = ?::uuid", who.user(), who.contact());
        return new Praise(points == null ? 0 : points.get(0, Integer.class), db.resultQuery("SELECT b.name, b.about, g.given_on FROM learning.badge_given g JOIN learning.badge b ON b.id = g.badge_id WHERE g.user_id = ?::uuid OR g.contact_id = ?::uuid ORDER BY g.given_on DESC, b.name", who.user(), who.contact())
                .fetch(r -> new Mine(r.get(0, String.class), r.get(1, String.class), r.get(2, LocalDate.class))));
    }

    @Bean
    Report learningPoints() {
        return new Report("learning.points", "Points and badges", "What learners earned: 100 points for each finished course, and their best score in percent on top.", LearningTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Learner"), number("Courses finished"), number("Points"), text("Badges"));
            for (var r : db.fetch("SELECT coalesce(u.name, c.name), s.courses, s.points, (SELECT string_agg(b.name, ', ' ORDER BY g.given_on, b.name) FROM learning.badge_given g JOIN learning.badge b ON b.id = g.badge_id WHERE g.user_id = s.user_id OR g.contact_id = s.contact_id), s.contact_id FROM "
                    + SUMS + " s LEFT JOIN platform.app_user u ON u.id = s.user_id LEFT JOIN contacts.contact c ON c.id = s.contact_id ORDER BY s.points DESC, 1 LIMIT 5000"))
                sheet.row(0, r.get(4) == null ? null : "/r/contacts.contact/" + r.get(4), r.get(0), r.get(1), r.get(2), r.get(3));
            return on() ? sheet.done() : sheet.note("Points are switched off in the learning settings, so learners do not see them.").done();
        });
    }
}
