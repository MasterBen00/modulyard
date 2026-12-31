package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.contacts.Contacts;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Members, their health questions, goals and lockers, people who come for a trial, and talks with those who stay away. */
@Component
class Members {

    record Question(String question, boolean stop) {}
    record Said(boolean yes, String text) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final RunningBills bills;
    private final Jobs jobs;
    private final Visits visits;
    private final Settings settings;
    /** Asked for later, because it works with records, which know our rules. */
    private final ObjectProvider<Visitors> visitors;
    private final String webUrl;

    Members(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, RunningBills bills, Jobs jobs, Visits visits, Settings settings, ObjectProvider<Visitors> visitors, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.bills = bills;
        this.jobs = jobs;
        this.visits = visits;
        this.settings = settings;
        this.visitors = visitors;
        this.webUrl = webUrl;
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    static String blank(String text) { return text == null || text.isBlank() ? null : text.strip(); }
    static String plain(BigDecimal n) { return n == null ? "" : n.stripTrailingZeros().toPlainString(); }
    private LocalDate today() { return companies.get().today(); }
    void set(String type, UUID id, Map<String, Object> values, String did) { records.getObject().set(type, id, values, did); }
    String nameOf(UUID member) { return db.fetchSingle("SELECT name FROM gym.member WHERE id = ?::uuid", member).get(0, String.class); }
    void mail(String to, String subject, String text) { if (to != null && !to.isBlank()) jobs.add(Email.KIND, new Email(to.strip(), subject, text + "\n\n" + companies.get().name())); }
    private String email(UUID member) { return db.fetchSingle("SELECT c.email FROM gym.member m JOIN contacts.contact c ON c.id = m.contact_id WHERE m.id = ?::uuid", member).get(0, String.class); }

    // ---- members

    void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("MEMBER", today()));
            d.set("state", "ACTIVE");
            d.set("healthState", "NONE");
            d.setIfEmpty("joinedOn", today());
        }
        var id = d.isNew() ? null : d.before().id();
        if (d.link("contactId") != null) {
            d.setIfEmpty("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0));
            if (db.fetchOne("SELECT 1 FROM gym.member WHERE contact_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("contactId"), id) != null) d.problem("contactId", "This person is a member already.");
        }
        if (d.link("cardId") != null) {
            if (db.fetchOne("SELECT 1 FROM gym.member WHERE card_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("cardId"), id) != null) d.problem("cardId", "Another member has this card.");
            d.set("subscriptionId", db.fetchSingle("SELECT subscription_id FROM subscriptions.card WHERE id = ?::uuid", d.link("cardId")).get(0, UUID.class));
        } else if (d.get("subscriptionId") == null && d.link("contactId") != null && d.isNew()) {
            var s = db.fetchOne("SELECT id FROM subscriptions.subscription WHERE contact_id = ?::uuid AND archived_at IS NULL AND state IN ('PLANNED', 'TRIAL', 'ACTIVE', 'PAUSED') AND NOT test ORDER BY id DESC LIMIT 1", d.link("contactId"));
            if (s != null) d.set("subscriptionId", s.get(0));
        }
        if (d.get("born") != null && d.date("born").isAfter(today())) d.problem("born", "This day has not come yet.");
        if (d.get("height") != null && d.number("height").signum() <= 0) d.problem("height", "Use more than 0.");
        if (d.get("daysAWeek") instanceof Integer n && (n < 1 || n > 7)) d.problem("daysAWeek", "Use 1 to 7.");
    }
    void left(UUID id, LocalDate on, String why) {
        var m = records.getObject().get(MEMBER, id);
        if (!m.is("state", "ACTIVE")) throw Problem.conflict("This person left already.");
        var day = on == null ? today() : on;
        if (day.isAfter(today())) throw Problem.invalidField("on", "Use today or a day before. A membership that ends later is ended on its subscription.");
        for (var r : db.fetch("SELECT id FROM gym.rent WHERE member_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", id).getValues(0, UUID.class)) endRent(records.getObject().get(RENT, r));
        for (var p : db.fetch("SELECT id FROM gym.plan WHERE member_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", id).getValues(0, UUID.class)) set(PLAN, p, with("state", "DONE"), "finished");
        db.execute("DELETE FROM gym.entry e USING gym.challenge c WHERE c.id = e.challenge_id AND c.last_day >= ?::date AND e.member_id = ?::uuid", today(), id);
        set(MEMBER, id, with("state", "LEFT", "leftOn", day, "leftWhy", blank(why)), "left");
    }
    void back(Rec m) {
        if (db.fetchOne("SELECT 1 FROM gym.member WHERE contact_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL LIMIT 1", m.link("contactId")) != null) throw Problem.conflict("This person is a member again already.");
        set(MEMBER, m.id(), with("state", "ACTIVE", "leftOn", null, "leftWhy", null), "came back");
    }
    /** The bill of a member is opened when the first thing goes on it. */
    void openBill(UUID member) {
        var m = db.fetchSingle("SELECT contact_id, number FROM gym.member WHERE id = ?::uuid", member);
        bills.open(MEMBER, member, m.get(0, UUID.class), m.get(1, String.class), null);
    }
    String page(UUID member) {
        db.execute("INSERT INTO gym.page_key (company_id, member_id) VALUES (?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), member);
        return webUrl + "/train/" + Actor.current().requireCompany() + "/" + db.fetchSingle("SELECT key FROM gym.page_key WHERE member_id = ?::uuid", member).get(0);
    }
    void sendPage(Rec m) {
        var to = email(m.id());
        if (to == null) throw Problem.conflict("This member has no email address.");
        mail(to, "Your training page", "Hello " + m.text("name") + ",\n\non your own page you see your training plan, write down what you did, and see how you get on:\n" + page(m.id()) + "\n\nThe address is only for you. Save it on your phone.");
        db.execute("UPDATE gym.page_key SET sent_at = now() WHERE member_id = ?::uuid", m.id());
    }
    void renewPage(UUID member) { db.execute("UPDATE gym.page_key SET key = gen_random_uuid(), sent_at = NULL WHERE member_id = ?::uuid", member); }

    // ---- health questions

    List<Question> questions() { return db.fetch("SELECT name, stop FROM gym.question WHERE archived_at IS NULL ORDER BY place, name").map(r -> new Question(r.get(0, String.class), r.get(1, Boolean.class))); }

    /** @param answers in the order of the questions; @param signed the name they typed */
    UUID health(UUID member, List<Said> answers, String signed, String text, boolean online) {
        var asked = questions();
        if (asked.isEmpty()) throw Problem.conflict("There are no health questions yet. Add them first.");
        if (answers == null || answers.size() != asked.size()) throw Problem.conflict("The questions have changed. Please load the page again.");
        var name = blank(signed);
        if (name == null || name.length() < 2) throw Problem.invalidField("signed", "Type your full name.");
        var lines = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < asked.size(); i++) lines.add(with("question", asked.get(i).question(), "stop", asked.get(i).stop(), "yes", answers.get(i).yes(), "text", cut(answers.get(i).text(), 500)));
        var stop = lines.stream().anyMatch(l -> (boolean) l.get("yes") && (boolean) l.get("stop"));
        var id = records.getObject().make(HEALTH, with("name", nameOf(member) + ", " + companies.get().date(today()), "memberId", member, "date", today(), "state", stop ? "ASK" : "OK", "signed", cut(name, 200), "text", cut(text, 2000), "online", online, "lines", lines));
        set(MEMBER, member, with("healthState", stop ? "ASK" : "OK", "healthOn", today()), "answered the health questions");
        return id;
    }
    static String cut(String text, int most) { var t = blank(text); return t != null && t.length() > most ? t.substring(0, most) : t; }
    void cleared(Rec h) {
        set(HEALTH, h.id(), with("state", "CLEARED", "clearedOn", today()), "a doctor said yes");
        if (db.fetchOne("SELECT 1 FROM gym.health WHERE member_id = ?::uuid AND archived_at IS NULL AND (date, id) > (?::date, ?::uuid) LIMIT 1", h.link("memberId"), h.date("date"), h.id()) == null) set(MEMBER, h.link("memberId"), with("healthState", "CLEARED", "healthOn", today()), "may train, says a doctor");
    }

    // ---- measurements and goals

    void checkMeasure(Draft d) {
        d.setIfEmpty("date", today());
        if (d.date("date").isAfter(today())) d.problem("date", "This day has not come yet.");
        int filled = 0;
        for (var f : List.of("weight", "fat", "muscle", "chest", "waist", "hips", "arm", "thigh")) if (d.get(f) != null) {
            filled++;
            if (d.number(f).signum() <= 0) d.problem(f, "Use more than 0.");
            else if (f.equals("fat") && d.number(f).compareTo(BigDecimal.valueOf(100)) > 0) d.problem(f, "Use up to 100.");
        }
        if (d.get("pulse") instanceof Integer p && (p < 20 || p > 250)) d.problem("pulse", "Use 20 to 250.");
        if (filled == 0 && d.get("pulse") == null && d.get("photo") == null) d.problem("weight", "Fill in at least one thing.");
        if (d.link("memberId") != null) d.set("name", nameOf(d.link("memberId")) + ", " + companies.get().date(d.date("date")));
    }

    /** A member typed other numbers on the same day. */
    void correct(UUID measure, Map<String, Object> values) { records.getObject().change(MEASURE, measure, records.getObject().get(MEASURE, measure).version(), values); }

    /** Where a member stands with a goal today, or null when we do not know. */
    private BigDecimal now(String kind, UUID member, UUID exercise, LocalDate since) {
        return switch (kind) {
            case "WEIGHT", "FAT", "WAIST" -> { var c = kind.toLowerCase(); var r = db.fetchOne("SELECT " + c + " FROM gym.measure WHERE member_id = ?::uuid AND archived_at IS NULL AND " + c + " IS NOT NULL ORDER BY date DESC, id DESC LIMIT 1", member); yield r == null ? null : r.get(0, BigDecimal.class); }
            case "LIFT" -> db.fetchSingle("SELECT max(l.weight) FROM gym.workout_line l JOIN gym.workout w ON w.id = l.parent_id WHERE w.member_id = ?::uuid AND w.archived_at IS NULL AND l.exercise_id = ?::uuid AND NOT l.warm_up AND l.reps > 0", member, exercise).get(0, BigDecimal.class);
            case "VISITS" -> BigDecimal.valueOf(visits.count(member, since, today()));
            default -> null;
        };
    }
    private static boolean reached(BigDecimal first, BigDecimal now, BigDecimal target) { return now != null && target != null && (first != null && first.compareTo(target) > 0 ? now.compareTo(target) <= 0 : now.compareTo(target) >= 0); }

    void checkGoal(Draft d) {
        d.setIfEmpty("startsOn", today());
        d.setIfEmpty("state", "OPEN");
        var kind = d.text("kind");
        if (kind == null || d.link("memberId") == null) return;
        if (kind.equals("LIFT") && d.link("exerciseId") == null) d.problem("exerciseId", "Choose the exercise.");
        if (!kind.equals("LIFT")) d.set("exerciseId", null);
        if (!kind.equals("OTHER") && (d.get("target") == null || d.number("target").signum() <= 0)) d.problem("target", "Enter a number, more than 0.");
        if (d.get("until") != null && d.date("until").isBefore(d.date("startsOn"))) d.problem("until", "This is before the first day.");
        if (!d.problems().isEmpty()) return;
        var now = now(kind, d.link("memberId"), d.link("exerciseId"), d.date("startsOn"));
        if (now != null) d.set("now", now);
        if (kind.equals("VISITS")) d.set("first", BigDecimal.ZERO);
        else d.setIfEmpty("first", d.get("now"));
        var what = switch (kind) { case "WEIGHT" -> "Weight"; case "FAT" -> "Body fat"; case "WAIST" -> "Waist"; case "LIFT" -> db.fetchSingle("SELECT name FROM gym.exercise WHERE id = ?::uuid", d.link("exerciseId")).get(0, String.class); case "VISITS" -> "Visits"; default -> "Goal"; };
        if (blank(d.text("name")) == null) d.set("name", what + (d.get("target") == null ? "" : " " + plain(d.number("target")) + (kind.equals("WEIGHT") || kind.equals("LIFT") ? " " + settings.get().weight() : kind.equals("FAT") ? "%" : kind.equals("WAIST") ? " " + settings.get().lengthUnit().toLowerCase() : "")));
        if (d.text("state").equals("OPEN") && !kind.equals("OTHER") && reached(d.number("first"), d.number("now"), d.number("target"))) { d.set("state", "REACHED"); d.set("reachedOn", today()); }
    }
    /** Looks at every open goal again after a workout, a measurement or a visit. @return the names of goals that were reached just now */
    List<String> goals(UUID member) {
        var reached = new ArrayList<String>();
        for (var g : db.fetch("SELECT id, kind, exercise_id, starts_on, first, target, now, name FROM gym.goal WHERE member_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL AND kind <> 'OTHER'", member)) {
            var now = now(g.get(1, String.class), member, g.get(2, UUID.class), g.get(3, LocalDate.class));
            if (now == null) continue;
            var first = g.get(4, BigDecimal.class) == null ? now : g.get(4, BigDecimal.class);
            var done = reached(first, now, g.get(5, BigDecimal.class));
            if (!done && g.get(6, BigDecimal.class) != null && now.compareTo(g.get(6, BigDecimal.class)) == 0) continue;
            db.execute("UPDATE gym.goal SET now = ?, first = ? WHERE id = ?::uuid", now, first, g.get(0));
            if (done) { set(GOAL, g.get(0, UUID.class), with("state", "REACHED", "reachedOn", today()), "reached"); reached.add(g.get(7, String.class)); }
        }
        return reached;
    }

    void reached(Rec g) { set(GOAL, g.id(), with("state", "REACHED", "reachedOn", today()), "reached"); }

    // ---- lockers

    void checkRent(Draft d) {
        d.setIfEmpty("state", "ACTIVE");
        d.setIfEmpty("firstDay", today());
        if (d.get("lastDay") != null && d.date("lastDay").isBefore(d.date("firstDay"))) d.problem("lastDay", "This is before the first day.");
        if (d.link("lockerId") == null || d.link("memberId") == null) return;
        // One after the other, so nobody gets a locker that was given away a moment ago.
        var l = db.fetchSingle("SELECT name, price, broken FROM gym.locker WHERE id = ?::uuid FOR UPDATE", d.link("lockerId"));
        if (d.isNew()) {
            if (l.get(2, Boolean.class)) d.problem("lockerId", "This locker is broken.");
            if (db.fetchOne("SELECT 1 FROM gym.rent WHERE locker_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL LIMIT 1", d.link("lockerId")) != null) d.problem("lockerId", "Somebody has this locker.");
        } else if (!d.link("lockerId").equals(d.before().link("lockerId")) || !d.link("memberId").equals(d.before().link("memberId"))) d.problem("lockerId", "End this rent and make a new one.");
        if (d.get("price") == null) d.set("price", l.get(1) == null ? BigDecimal.ZERO : l.get(1));
        if (d.number("price").signum() < 0) d.problem("price", "Use 0 or more.");
        d.set("name", l.get(0) + ", " + nameOf(d.link("memberId")));
    }
    void endRent(Rec r) { set(RENT, r.id(), with("state", "ENDED", "endedOn", today()), "ended"); }

    /** Puts the rent of every month that has begun on the bills. Nothing is charged twice, so it can run at any time. */
    int chargeLockers(LocalDate today) {
        int n = 0;
        for (var r : db.fetch("SELECT r.id, r.member_id, l.name, r.first_day, least(coalesce(r.last_day, ?::date), ?::date), r.price FROM gym.rent r JOIN gym.locker l ON l.id = r.locker_id WHERE r.state = 'ACTIVE' AND r.archived_at IS NULL AND r.price > 0 AND r.first_day <= ?::date ORDER BY r.id", today, today, today)) {
            openBill(r.get(1, UUID.class));
            var first = r.get(3, LocalDate.class);
            for (int k = 0; !first.plusMonths(k).isAfter(r.get(4, LocalDate.class)); k++) {
                var on = first.plusMonths(k);
                if (bills.charge(MEMBER, r.get(1, UUID.class), Charge.of("locker:" + r.get(0) + ":" + on, "Locker " + r.get(2) + " from " + companies.get().date(on), on, r.get(5, BigDecimal.class)))) n++;
            }
        }
        return n;
    }

    // ---- trial visits

    void checkTrial(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("TRIAL", today()));
            d.setIfEmpty("state", "NEW");
        }
        if (blank(d.text("email")) == null && blank(d.text("phone")) == null) d.problem("phone", "Enter an email address or a phone number.");
        if (d.text("state").equals("NEW") && d.get("visitAt") != null) d.set("state", "BOOKED");
        else if (d.text("state").equals("BOOKED") && d.get("visitAt") == null) d.set("state", "NEW");
    }
    /** Tells them when they are expected, once for each time that was agreed. */
    void savedTrial(Rec t) {
        if (t.is("state", "BOOKED") && t.get("visitAt") != null && ((OffsetDateTime) t.get("visitAt")).isAfter(OffsetDateTime.now()) && db.execute("UPDATE gym.trial SET told_for = visit_at WHERE id = ?::uuid AND told_for IS DISTINCT FROM visit_at", t.id()) > 0)
            mail(t.text("email"), "Your trial visit", "Hello " + t.text("name") + ",\n\nwe look forward to seeing you: " + companies.get().moment((OffsetDateTime) t.get("visitAt")) + ".\n\nBring clothes and shoes for sport, a towel and something to drink. If you cannot come, just answer this mail.");
    }
    void trial(Rec t, String state, String did) { set(TRIAL, t.id(), with("state", state), did); }
    /** @return the new member */
    UUID join(Rec t) {
        if (t.is("state", "JOINED")) throw Problem.conflict("This person is a member already.");
        return Actor.withModuleRights(() -> {
            var contact = t.text("email") != null ? visitors.getObject().customer(t.text("name"), t.text("email"), t.text("phone"), "joined the gym") : records.getObject().make(Contacts.CONTACT, with("name", t.text("name"), "kind", "PERSON", "customer", true, "phone", t.text("phone")));
            var known = db.fetchOne("SELECT id FROM gym.member WHERE contact_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", contact);
            var id = known != null ? known.get(0, UUID.class) : records.getObject().make(MEMBER, with("name", t.text("name"), "contactId", contact, "joinedOn", today(), "aim", t.text("aim"), "news", true, "note", t.text("wishes")));
            set(TRIAL, t.id(), with("state", "JOINED", "memberId", id), "joined");
            return id;
        });
    }

    // ---- talks

    void checkCare(Draft d) {
        d.setIfEmpty("date", today());
        if (d.date("date").isAfter(today())) d.problem("date", "This day has not come yet.");
        if (d.get("nextOn") != null && d.date("nextOn").isBefore(d.date("date"))) d.problem("nextOn", "This is before the talk.");
        if (d.link("memberId") != null) d.set("name", nameOf(d.link("memberId")) + ", " + companies.get().date(d.date("date")));
    }

    // ---- every morning

    void daily(LocalDate today) {
        var s = settings.get();
        if (s.autoCharge()) chargeLockers(today);
        for (var g : db.fetch("SELECT id, member_id FROM gym.goal WHERE state = 'OPEN' AND archived_at IS NULL AND kind = 'VISITS'")) goals(g.get(1, UUID.class));
        for (var g : db.fetch("SELECT id FROM gym.goal WHERE state = 'OPEN' AND archived_at IS NULL AND until < ?::date", today).getValues(0, UUID.class)) set(GOAL, g, with("state", "MISSED"), "the time is over");
        if (s.missMail()) for (var r : db.fetch("SELECT c.id, c.name, p.email, c.last FROM " + Visits.CARE + " c JOIN gym.member m ON m.id = c.id JOIN contacts.contact p ON p.id = c.contact_id WHERE m.news AND p.email IS NOT NULL AND c.last < ?::date - ?::int AND c.last > ?::date - 90 AND (m.missed_on IS NULL OR m.missed_on <= c.last)", today, today, today, today, today, today, s.riskDays(), today)) {
            mail(r.get(2, String.class), "We miss you", "Hello " + r.get(1) + ",\n\nwe have not seen you since " + companies.get().date(r.get(3, LocalDate.class)) + ". Is everything all right? A short visit is a good start, and we are happy to change your plan if it does not fit any more:\n" + page(r.get(0, UUID.class)));
            db.execute("UPDATE gym.member SET missed_on = ?::date WHERE id = ?::uuid", today, r.get(0));
        }
        if (s.birthdayMail()) for (var r : db.fetch("SELECT m.name, p.email FROM gym.member m JOIN contacts.contact p ON p.id = m.contact_id WHERE m.state = 'ACTIVE' AND m.archived_at IS NULL AND m.news AND p.email IS NOT NULL AND to_char(m.born, 'MMDD') = to_char(?::date, 'MMDD')", today)) mail(r.get(1, String.class), "Happy birthday", "Hello " + r.get(0) + ",\n\nall the best for your birthday from everybody at " + companies.get().name() + ".");
    }
}
