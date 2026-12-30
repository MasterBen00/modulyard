package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GymReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    private static final String[] DAYS = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};
    private static final Map<String, String> SOURCES = Map.of("WALK_IN", "Walked in", "FRIEND", "A friend", "WEB", "Our website", "SOCIAL", "Social media", "PAPER", "Paper or poster", "OTHER", "Something else", "NONE", "Not known"),
            WHY = Map.of("NEVER", "Never came", "AWAY", "Stays away", "LESS", "Comes less than before");
    private final DSLContext db;

    GymReports(DSLContext db) { this.db = db; }

    private static BigDecimal n(Object value) { return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString()); }
    private static BigDecimal percent(BigDecimal part, BigDecimal all) { return all.signum() <= 0 ? null : part.movePointRight(2).divide(all, 1, RoundingMode.HALF_UP); }

    @Bean
    Report gymVisits() {
        return new Report("gym.visits", "Visits by weekday", "When members come. A member counts once a day. Each time of the day counts when they walked in.", GymTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Day"), number("Visits"), number("Before 9"), number("9 to 12"), number("12 to 16"), number("16 to 19"), number("After 19"), number("On an average day"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            var rows = db.fetch("SELECT extract(isodow FROM x.day)::int, count(*), count(*) FILTER (WHERE x.h < 9), count(*) FILTER (WHERE x.h BETWEEN 9 AND 11), count(*) FILTER (WHERE x.h BETWEEN 12 AND 15), count(*) FILTER (WHERE x.h BETWEEN 16 AND 18), count(*) FILTER (WHERE x.h >= 19) FROM (SELECT member_id, (at AT TIME ZONE c.time_zone)::date AS day, min(extract(hour FROM at AT TIME ZONE c.time_zone))::int AS h FROM " + Visits.ALL + " v, platform.company c WHERE c.id = platform.current_company() GROUP BY 1, 2) x WHERE x.day BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 1", a.date("from"), a.date("to")).intoMap(0);
            for (int d = 1; d <= 7; d++) {
                var r = rows.get(d);
                int day = d;
                long times = a.date("from").datesUntil(a.date("to").plusDays(1)).filter(x -> x.getDayOfWeek().getValue() == day).count();
                var count = r == null ? BigDecimal.ZERO : n(r.get(1));
                sheet.row(0, null, DAYS[d - 1], count, r == null ? 0 : r.get(2), r == null ? 0 : r.get(3), r == null ? 0 : r.get(4), r == null ? 0 : r.get(5), r == null ? 0 : r.get(6), times == 0 ? null : count.divide(BigDecimal.valueOf(times), 1, RoundingMode.HALF_UP));
                if (r != null) for (int i = 0; i < 6; i++) sum[i] = sum[i].add(n(r.get(i + 1)));
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3], sum[4], sum[5], null).done();
        });
    }

    @Bean
    Report gymMembers() {
        return new Report("gym.members", "Members by plan", "How many members each membership has, who joined, who left, and how often they come.", GymTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Membership"), number("Members"), number("New"), number("Left"), number("Visits"), number("Visits for each member"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT p.id, coalesce(p.name, 'No membership'), count(*) FILTER (WHERE m.state = 'ACTIVE'), count(*) FILTER (WHERE m.joined_on BETWEEN ?::date AND ?::date), count(*) FILTER (WHERE m.left_on BETWEEN ?::date AND ?::date), coalesce(sum(v.n), 0) FROM gym.member m LEFT JOIN subscriptions.subscription s ON s.id = m.subscription_id LEFT JOIN subscriptions.plan p ON p.id = s.plan_id LEFT JOIN (SELECT d.member_id, count(*) AS n FROM " + Visits.DAYS + " d WHERE d.day BETWEEN ?::date AND ?::date GROUP BY 1) v ON v.member_id = m.id"
                    + " WHERE m.archived_at IS NULL GROUP BY p.id, p.name ORDER BY 3 DESC, 2", a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.date("from"), a.date("to"))) {
                sheet.row(0, r.get(0) == null ? null : "/r/subscriptions.plan/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), n(r.get(2)).signum() == 0 ? null : n(r.get(5)).divide(n(r.get(2)), 1, RoundingMode.HALF_UP));
                for (int i = 0; i < 4; i++) sum[i] = sum[i].add(n(r.get(i + 2)));
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3], sum[0].signum() == 0 ? null : sum[3].divide(sum[0], 1, RoundingMode.HALF_UP)).done();
        });
    }

    @Bean
    Report gymRisk(Visits visits, Company.Current companies) {
        return new Report("gym.risk", "Members who may leave", "Who never came, stays away, or comes half as often as in the four weeks before. Those we talked with and agreed on a later day are left out until then.", GymTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Member"), text("Why"), date("Last visit"), number("Days ago"), number("Last 4 weeks"), number("4 weeks before"), text("Trainer"), date("Last talk"), text("Phone"));
            for (var r : visits.risks(companies.get().today(), null)) sheet.row(0, "/r/" + MEMBER + "/" + r.member(), r.name(), WHY.get(r.why()), r.last(), r.days(), r.lately(), r.earlier(), r.trainer(), r.talkedOn(), r.phone());
            return sheet.done();
        });
    }

    @Bean
    Report gymTrainers() {
        return new Report("gym.trainers", "Trainers", "How many members each trainer looks after, how many of them came and have a plan, and how much was written down.", GymTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Trainer"), number("Members"), number("Came"), number("Came, %"), number("With a plan"), number("Workouts"), number("Goals reached"));
            for (var r : db.fetch("SELECT coalesce(u.name, 'No trainer'), count(*), count(*) FILTER (WHERE EXISTS (SELECT 1 FROM " + Visits.DAYS + " d WHERE d.member_id = m.id AND d.day BETWEEN ?::date AND ?::date)), count(*) FILTER (WHERE EXISTS (SELECT 1 FROM gym.plan p WHERE p.member_id = m.id AND p.state = 'ACTIVE' AND p.archived_at IS NULL)), sum((SELECT count(*) FROM gym.workout w WHERE w.member_id = m.id AND w.archived_at IS NULL AND w.date BETWEEN ?::date AND ?::date)), sum((SELECT count(*) FROM gym.goal g WHERE g.member_id = m.id AND g.archived_at IS NULL AND g.reached_on BETWEEN ?::date AND ?::date))"
                    + " FROM gym.member m LEFT JOIN platform.app_user u ON u.id = m.trainer_id WHERE m.state = 'ACTIVE' AND m.archived_at IS NULL GROUP BY m.trainer_id, u.name ORDER BY u.name NULLS LAST", a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), percent(n(r.get(2)), n(r.get(1))), r.get(3), r.get(4), r.get(5));
            return sheet.done();
        });
    }

    @Bean
    Report gymTrials() {
        return new Report("gym.trials", "Trial visits", "How people found us, and how many of them became members.", GymTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Found us by"), number("Asked"), number("Came"), number("Members now"), number("Members, %"), number("Did not want to"), number("Still open"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT coalesce(came_from, 'NONE'), count(*), count(*) FILTER (WHERE state IN ('CAME', 'JOINED')), count(*) FILTER (WHERE state = 'JOINED'), count(*) FILTER (WHERE state = 'LOST'), count(*) FILTER (WHERE state IN ('NEW', 'BOOKED', 'CAME')) FROM gym.trial t JOIN platform.company c ON c.id = t.company_id WHERE t.archived_at IS NULL AND (t.created_at AT TIME ZONE c.time_zone)::date BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 2 DESC, 1", a.date("from"), a.date("to"))) {
                sheet.row(0, "/r/" + TRIAL, SOURCES.get(r.get(0, String.class)), r.get(1), r.get(2), r.get(3), percent(n(r.get(3)), n(r.get(1))), r.get(4), r.get(5));
                for (int i = 0; i < 5; i++) sum[i] = sum[i].add(n(r.get(i + 1)));
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], percent(sum[2], sum[0]), sum[3], sum[4]).done();
        });
    }

    @Bean
    Report gymExercises() {
        return new Report("gym.exercises", "Exercises and machines", "What members really use, to know which machine to buy or to move.", GymTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Exercise"), text("Machine"), number("Members"), number("Workouts"), number("Sets"), date("Last used"));
            for (var r : db.fetch("SELECT e.id, e.name, e.equipment, count(DISTINCT w.member_id), count(DISTINCT w.id), count(w.id), max(w.date) FROM gym.exercise e LEFT JOIN (gym.workout_line l JOIN gym.workout w ON w.id = l.parent_id AND w.archived_at IS NULL AND w.date BETWEEN ?::date AND ?::date) ON l.exercise_id = e.id WHERE e.archived_at IS NULL GROUP BY e.id ORDER BY 6 DESC, e.name LIMIT 1000", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + EXERCISE + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
            return sheet.done();
        });
    }

    @Bean
    Report gymLockers() {
        return new Report("gym.lockers", "Lockers", "How many lockers are rented, and what they bring in each month.", GymTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Where"), number("Lockers"), number("Rented"), number("Free"), number("Broken"), number("Rented, %"), money("Each month"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT coalesce(l.area, 'No place given'), count(*), count(r.id), count(*) FILTER (WHERE r.id IS NULL AND NOT l.broken), count(*) FILTER (WHERE l.broken AND r.id IS NULL), coalesce(sum(r.price), 0) FROM gym.locker l LEFT JOIN gym.rent r ON r.locker_id = l.id AND r.state = 'ACTIVE' AND r.archived_at IS NULL WHERE l.archived_at IS NULL GROUP BY l.area ORDER BY 1")) {
                sheet.row(0, "/gym/lockers", r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), percent(n(r.get(2)), n(r.get(1))), r.get(5));
                for (int i = 0; i < 5; i++) sum[i] = sum[i].add(n(r.get(i + 1)));
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3], percent(sum[1], sum[0]), sum[4]).done();
        });
    }

    @Bean
    Report gymLeft() {
        return new Report("gym.left", "Members who left", "Who left, how long they were here, and why.", GymTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Member"), date("Since"), date("Left on"), number("Months here"), text("Why"));
            for (var r : db.fetch("SELECT id, name, joined_on, left_on, (extract(year FROM age(left_on, joined_on)) * 12 + extract(month FROM age(left_on, joined_on)))::int, left_why FROM gym.member WHERE left_on BETWEEN ?::date AND ?::date AND archived_at IS NULL ORDER BY left_on DESC, name LIMIT 1000", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + MEMBER + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            return sheet.done();
        });
    }
}
