package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GymInsights {

    private static final String HERE = " m.state = 'ACTIVE' AND m.archived_at IS NULL ";

    @Bean
    Insights gymFigures(DSLContext db, Visits visits) {
        var see = GymTypes.REPORTS;
        return new Insights("gym", List.of(
                new Watch("gym.risk", "Members who may leave", Watch.Kind.UNUSUAL, "They never came, stay away, or come half as often as before. A short call often helps.", CARE + ".view", day -> visits.risks(day, null).stream().map(r -> new Watch.Finding(r.name() + (r.days() == null ? ", never came" : ", " + r.days() + " days ago"), "/r/" + MEMBER + "/" + r.member(), r.member(), null)).toList()),
                new Watch("gym.doctor", "Waiting for a doctor", Watch.Kind.CHECK, "These members answered yes to an important health question. Ask them for the word of their doctor.", HEALTH + ".view", day -> Watch.rows(db, MEMBER, "SELECT m.name, m.id FROM gym.member m WHERE" + HERE + "AND m.health_state = 'ASK' ORDER BY m.name")),
                new Watch("gym.no_health", "Health questions not answered", Watch.Kind.CHECK, "These members train, and we do not know about their health.", MEMBER + ".view", day -> Watch.rows(db, MEMBER, "SELECT m.name, m.id FROM gym.member m WHERE" + HERE + "AND m.health_state = 'NONE' AND (SELECT coalesce(bool_and(s.need_health), true) FROM gym.settings s) AND EXISTS (SELECT 1 FROM gym.question q WHERE q.archived_at IS NULL) AND EXISTS (SELECT 1 FROM " + Visits.DAYS + " d WHERE d.member_id = m.id) ORDER BY m.name")),
                new Watch("gym.no_membership", "Coming without a membership", Watch.Kind.UNUSUAL, "They were here in the last 14 days, and no membership is running.", MEMBER + ".view", day -> Watch.rows(db, MEMBER, "SELECT m.name, m.id FROM gym.member m WHERE" + HERE + "AND NOT EXISTS (SELECT 1 FROM subscriptions.subscription s WHERE s.id = m.subscription_id AND s.state IN ('ACTIVE', 'TRIAL')) AND EXISTS (SELECT 1 FROM gym.visit v WHERE v.member_id = m.id AND v.at > ?::date - 14) ORDER BY m.name", day)),
                new Watch("gym.plan_over", "Plans that end", Watch.Kind.LATE, "The time of these plans is over or ends within a week. Make the next one.", PLAN + ".view", day -> Watch.rows(db, PLAN, "SELECT p.name || ', ' || to_char(p.ends_on, 'FMDD Mon'), p.id FROM gym.plan p JOIN gym.member m ON m.id = p.member_id WHERE p.state = 'ACTIVE' AND p.archived_at IS NULL AND" + HERE + "AND p.ends_on < ?::date + 7 ORDER BY p.ends_on", day)),
                new Watch("gym.no_plan", "New members without a plan", Watch.Kind.CHECK, "They joined in the last 60 days, and nobody made a plan for them.", PLAN + ".view", day -> Watch.rows(db, MEMBER, "SELECT m.name, m.id FROM gym.member m WHERE" + HERE + "AND m.joined_on BETWEEN ?::date - 60 AND ?::date - 3 AND NOT EXISTS (SELECT 1 FROM gym.plan p WHERE p.member_id = m.id AND p.archived_at IS NULL) ORDER BY m.joined_on", day, day)),
                new Watch("gym.answers", "Members who wrote to their trainer", Watch.Kind.CHECK, "They wrote something with a workout, and nobody answered yet.", WORKOUT + ".view", day -> Watch.rows(db, WORKOUT, "SELECT w.name, w.id FROM gym.workout w WHERE w.archived_at IS NULL AND w.online AND w.text IS NOT NULL AND w.reply IS NULL AND w.date > ?::date - 30 ORDER BY w.date", day)),
                new Watch("gym.trials", "People who asked for a visit", Watch.Kind.LATE, "They asked more than a day ago, and there is no time for them yet.", TRIAL + ".view", day -> Watch.rows(db, TRIAL, "SELECT number || ', ' || name, id FROM gym.trial WHERE state = 'NEW' AND archived_at IS NULL AND created_at < ?::date - 1 ORDER BY number", day)),
                new Watch("gym.trial_after", "Trial visits without an end", Watch.Kind.LATE, "Their visit was three days ago or more. Do they become a member?", TRIAL + ".view", day -> Watch.rows(db, TRIAL, "SELECT number || ', ' || name, id FROM gym.trial WHERE state IN ('BOOKED', 'CAME') AND archived_at IS NULL AND visit_at < ?::date - 3 ORDER BY visit_at", day)),
                new Watch("gym.talk", "Talk with them again", Watch.Kind.LATE, "You wanted to ask these members again by now.", CARE + ".view", day -> Watch.rows(db, CARE, "SELECT name, id FROM gym.care WHERE next_on <= ?::date AND NOT done AND archived_at IS NULL ORDER BY next_on, id", day)),
                new Watch("gym.locker", "Lockers to empty", Watch.Kind.LATE, "The last day of the rent is over, and the locker is still in use.", RENT + ".view", day -> Watch.rows(db, RENT, "SELECT name, id FROM gym.rent WHERE state = 'ACTIVE' AND archived_at IS NULL AND last_day < ?::date ORDER BY last_day, id", day))),
                List.of(
                        new Figure("gym.visits", "Visits", "Days on which a member came. Twice a day counts once.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/gym.visits?from={from}&to={to}", between(db, "SELECT count(*) FROM " + Visits.DAYS + " d WHERE d.day BETWEEN ?::date AND ?::date")),
                        new Figure("gym.came", "Members who came", "Different members who came at least once.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/gym.members?from={from}&to={to}", between(db, "SELECT count(DISTINCT d.member_id) FROM " + Visits.DAYS + " d WHERE d.day BETWEEN ?::date AND ?::date")),
                        new Figure("gym.joined", "New members", "Members who joined in this time.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/r/" + MEMBER, between(db, "SELECT count(*) FROM gym.member WHERE archived_at IS NULL AND joined_on BETWEEN ?::date AND ?::date")),
                        new Figure("gym.left", "Members who left", "Members who left in this time.", see, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/gym.left?from={from}&to={to}", between(db, "SELECT count(*) FROM gym.member WHERE archived_at IS NULL AND left_on BETWEEN ?::date AND ?::date")),
                        new Figure("gym.workouts", "Workouts written down", "By members on their page and by trainers.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/r/" + WORKOUT, between(db, "SELECT count(*) FROM gym.workout WHERE archived_at IS NULL AND date BETWEEN ?::date AND ?::date")),
                        new Figure("gym.trials", "Trial visits asked for", "People who asked to try the gym.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/gym.trials?from={from}&to={to}", between(db, "SELECT count(*) FROM gym.trial WHERE archived_at IS NULL AND created_at::date BETWEEN ?::date AND ?::date")),
                        new Figure("gym.charged", "Charged on bills of members", "Lockers and other things, with tax. Memberships are with the subscriptions.", see, Kind.MONEY, Better.MORE, false, "/reports/gym.lockers", between(db, "SELECT coalesce(sum(k.amount), 0) FROM accounting.running_charge k JOIN accounting.running_bill b ON b.id = k.bill_id WHERE b.record_type = 'gym.member' AND k.on_date BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(MEMBER, r -> r.is("state", "LEFT") ? Step.by("back", "They are a member again. Their locker and their plan are not given back.") : Step.never("Use Leaves the gym when a member goes.")),
                        new Undo(PLAN, r -> r.is("state", "DONE") ? Step.never("Make a new plan. The old one stays for the history.") : Step.by("finish", "The plan is finished, and the workouts stay.")),
                        new Undo(GOAL, r -> r.is("state", "OPEN") ? Step.never("The goal is still open.") : Step.by("again", "The goal is open again.")),
                        new Undo(TRIAL, r -> r.is("state", "LOST") ? Step.by("again", "The trial visit is open again.") : Step.never("Say that they do not want to, or archive it."))),
                new Dashboard("Gym", List.of(number("gym.visits"), number("gym.came"), number("gym.joined"), number("gym.left"), trend("gym.visits", "LINE"), report("gym.visits", "TABLE", Map.of()), report("gym.members", "TABLE", Map.of()))));
    }
}
