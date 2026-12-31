package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;
import static com.modulyard.gym.internal.Members.with;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.Subscriptions;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small gym with twelve members, eight weeks of visits, plans, workouts, lockers and a challenge. */
@Component
class SampleGym implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Starter starter;
    private final Members members;
    private final Training training;

    SampleGym(Records records, DSLContext db, Company.Current companies, Settings settings, Starter starter, Members members, Training training) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.starter = starter;
        this.members = members;
        this.training = training;
    }

    @Override public int order() { return 101; }

    private UUID plan(String name, int price, String about) {
        var id = records.create(Subscriptions.PLAN, with("name", name, "kind", "PLAN", "every", 1, "unit", "MONTH", "online", true, "trialDays", 0, "about", about));
        records.create(Subscriptions.PRICE, with("planId", id, "kind", "FIXED", "basePrice", price, "startsOn", companies.get().today().minusDays(400)));
        return id;
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM gym.member LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = companies.get().today();
        // No email goes out to people who do not exist.
        settings.save(new Settings.Values(true, "A friendly gym with trainers who know your name. Come for a free visit and try everything.", 40, 75, 14, "KG", "CM", true, false, false, false));
        starter.add();
        var staff = db.fetch("SELECT m.user_id FROM platform.membership m WHERE m.company_id = platform.current_company() ORDER BY (m.user_id = ?::uuid) DESC, m.created_at, m.user_id LIMIT 3", Actor.current().userId()).getValues(0, UUID.class);
        var all = plan("Gym, every day", 45, "Train when you like, all machines and all classes.");
        var some = plan("Gym, mornings", 29, "Every weekday until 14:00.");
        // Name, born, sex, days a week they come, days since they were here, height, weight, aim.
        Object[][] people = {{"Alice Morgan", 1990, "WOMAN", 3, 0, 168, 68, "Getting stronger"}, {"Brian Osei", 1985, "MAN", 4, 0, 182, 88, "Strength"}, {"Carla Mendez", 1998, "WOMAN", 2, 1, 160, 57, "Feeling fit"}, {"Dmitri Volkov", 1979, "MAN", 2, 2, 176, 95, "Losing weight"}, {"Elif Kaya", 1993, "WOMAN", 3, 0, 171, 64, "Half marathon"},
                {"Finn Larsen", 2001, "MAN", 3, 1, 188, 80, "More muscle"}, {"Grace Okafor", 1988, "WOMAN", 2, 24, 165, 72, "A healthy back"}, {"Hugo Martin", 1996, "MAN", 2, 31, 179, 77, "Strength"}, {"Ines Duarte", 1970, "WOMAN", 1, 3, 163, 70, "Staying active"}, {"Jack Turner", 1992, "MAN", 0, -1, 174, 83, "Losing weight"}, {"Kavya Rao", 1999, "WOMAN", 3, 0, 158, 54, "Getting stronger"}, {"Liam Byrne", 1983, "MAN", 1, 5, 185, 99, "A healthy back"}};
        var ids = new ArrayList<UUID>();
        int n = 0;
        for (var p : people) {
            var name = (String) p[0];
            var contact = records.create(Contacts.CONTACT, with("name", name, "kind", "PERSON", "customer", true, "email", name.toLowerCase().replace(' ', '.') + "@example.com", "phone", "+880 1800 " + (100000 + Math.floorMod(name.hashCode(), 899999))));
            var membership = records.create(Subscriptions.SUBSCRIPTION, with("contactId", contact, "planId", n % 4 == 3 ? some : all, "people", 1, "startsOn", today));
            records.act(Subscriptions.SUBSCRIPTION, membership, "start");
            var card = records.create(Subscriptions.CARD, with("name", name, "subscriptionId", membership));
            var joined = today.minusDays(n == 9 ? 12 : 90 + n * 17);
            var born = n == 2 ? today.withYear((int) p[1]) : LocalDate.of((int) p[1], 1 + n, 3 + n);
            ids.add(records.create(MEMBER, with("name", name, "contactId", contact, "cardId", card, "subscriptionId", membership, "trainerId", staff.isEmpty() ? null : staff.get(n % staff.size()), "joinedOn", joined, "born", born, "sex", p[2], "height", p[5], "aim", p[7], "level", n % 3 == 0 ? "NEW" : n % 3 == 1 ? "GOOD" : "SOME", "daysAWeek", Math.max(1, (int) p[3]), "news", true, "board", n % 4 != 3, "emergency", n % 2 == 0 ? "Partner, +880 1900 100200" : null, "health", n == 6 ? "Old injury of the lower back. No heavy deadlifts." : null)));
            n++;
        }
        // Eight weeks of visits. The same days whenever the samples are loaded.
        int[][] week = {{}, {2}, {1, 4}, {0, 2, 4}, {0, 1, 3, 5}};
        int[] hours = {7, 18, 17, 9, 19, 6, 12, 18, 10, 17, 18, 8};
        for (int m = 0; m < ids.size(); m++) for (int back = 56; back >= 0; back--) {
            var day = today.minusDays(back);
            int last = (int) people[m][4];
            boolean comes = back == last || back > last && last >= 0 && java.util.Arrays.stream(week[(int) people[m][3]]).anyMatch(d -> d == day.getDayOfWeek().getValue() - 1);
            if (!comes) continue;
            // Today some of them are here right now.
            var at = back == 0 ? "now() - interval '" + (5 + m * 5) + " minutes'" : "'" + day.atTime(hours[m], (m * 13 + back * 7) % 60).atZone(companies.get().timeZone()).toOffsetDateTime() + "'::timestamptz";
            db.execute("INSERT INTO gym.visit (company_id, member_id, at, left_at) VALUES (?::uuid, ?::uuid, " + at + ", " + (back == 0 ? "NULL" : at + " + interval '65 minutes'") + ")", Actor.current().requireCompany(), ids.get(m));
        }
        var strong = db.fetchSingle("SELECT id FROM gym.programme WHERE name = 'Stronger in ten weeks'").get(0, UUID.class);
        var first = db.fetchSingle("SELECT id FROM gym.programme WHERE name = 'First steps'").get(0, UUID.class);
        records.create(GOAL, with("memberId", ids.get(0), "kind", "LIFT", "exerciseId", starter.exercise("Squat"), "first", 40, "target", 60, "until", today.plusDays(40), "startsOn", today.minusDays(42)));
        records.create(GOAL, with("memberId", ids.get(1), "kind", "VISITS", "target", 40, "until", today.plusDays(30), "startsOn", today.minusDays(42)));
        for (int m : new int[] {0, 1, 5, 10}) records.create(PLAN, with("memberId", ids.get(m), "programmeId", strong, "startsOn", today.minusDays(42)));
        for (int m : new int[] {2, 3, 8}) records.create(PLAN, with("memberId", ids.get(m), "programmeId", first, "startsOn", today.minusDays(38)));
        // Six weeks of training in which the weights slowly go up.
        String[][] days = {{"A", "Squat", "Bench press", "Dumbbell row"}, {"B", "Deadlift", "Shoulder press", "Lat pulldown"}, {"C", "Leg press", "Dumbbell press", "Seated row"}};
        double[][] starts = {{40, 25, 12}, {50, 10, 30}, {80, 10, 30}};
        for (int m : new int[] {0, 1, 5}) for (int k = 0; k < 15; k++) {
            var day = days[k % 3];
            var sets = new ArrayList<Training.Did>();
            for (int e = 1; e < 4; e++) {
                var weight = BigDecimal.valueOf(starts[k % 3][e - 1] * (m == 0 ? 1 : m == 1 ? 1.6 : 1.3) + k / 3 * 2.5).setScale(0, java.math.RoundingMode.HALF_UP);
                for (int s = 0; s < 3; s++) sets.add(new Training.Did(starter.exercise(day[e]), weight, e == 1 ? 5 : 8 + (k + s) % 3, null, null, false));
            }
            training.log(ids.get(m), new Training.Log(null, day[0], today.minusDays(42 - k * 3 + (m == 0 ? 0 : 1)), 50 + (k * 7 + m) % 20, 2 + (k + m) % 4, m == 0 && k == 14 ? "The last squats felt heavy. Should I stay at this weight?" : null, sets), true);
        }
        int[] start = {68, 88, 57, 95};
        for (int m = 0; m < 4; m++) for (int k = 0; k < 6; k++) records.create(MEASURE, with("memberId", ids.get(m), "date", today.minusDays(50 - k * 10L), "weight", BigDecimal.valueOf(start[m] - k * (m == 3 ? 0.9 : 0.3)), "fat", BigDecimal.valueOf(28 - m * 2 - k * 0.4), "waist", BigDecimal.valueOf(80 + m * 6 - k * 0.5)));
        records.create(GOAL, with("memberId", ids.get(3), "kind", "WEIGHT", "first", 95, "target", 85, "until", today.plusDays(90), "startsOn", today.minusDays(50)));
        int questions = members.questions().size();
        for (int m = 0; m < 9; m++) {
            var answers = new ArrayList<Members.Said>();
            for (int q = 0; q < questions; q++) answers.add(new Members.Said(m == 6 && q == 4 || m == 8 && q == 0, m == 8 && q == 0 ? "High blood pressure" : null));
            members.health(ids.get(m), answers, (String) people[m][0], null, m % 2 == 0);
        }
        for (int i = 1; i <= 24; i++) records.create(LOCKER, with("name", String.valueOf(i), "area", i <= 12 ? "Women" : "Men", "size", i % 4 == 0 ? "Large" : "Small", "price", i % 4 == 0 ? 8 : 5, "broken", i == 7));
        int[][] rents = {{0, 1}, {2, 4}, {4, 5}, {1, 13}, {5, 16}, {7, 18}};
        for (var r : rents) records.create(RENT, with("lockerId", db.fetchSingle("SELECT id FROM gym.locker WHERE name = ?", String.valueOf(r[1])).get(0), "memberId", ids.get(r[0]), "firstDay", today.minusDays(40), "lastDay", r[0] == 7 ? today.minusDays(2) : null, "keyNumber", "K" + r[1]));
        members.chargeLockers(today);
        var contest = records.create(CHALLENGE, with("name", "Twelve visits in a month", "kind", "VISITS", "firstDay", today.minusDays(20), "lastDay", today.plusDays(10), "target", 12, "prize", "A gym towel and a coffee", "about", "Come on twelve days in a month. Every day counts once.", "open", true));
        for (int m : new int[] {0, 1, 2, 4, 5, 10}) training.enter(contest, ids.get(m));
        records.create(CARE, with("memberId", ids.get(7), "date", today.minusDays(9), "how", "CALL", "result", "LATER", "text", "Was on a long work trip. Wants to come again next week.", "nextOn", today));
        // The time of a visit goes out by mail, so these people have only a phone.
        records.create(TRIAL, with("name", "Mona Said", "phone", "+880 1700 555101", "cameFrom", "FRIEND", "aim", "Getting stronger", "visitAt", today.atTime(18, 0).atZone(companies.get().timeZone()).toOffsetDateTime()));
        records.create(TRIAL, with("name", "Noah Klein", "phone", "+880 1700 555102", "cameFrom", "WEB", "wishes", "Is there a place to leave a bike?"));
        records.act(TRIAL, records.create(TRIAL, with("name", "Olga Petrova", "phone", "+880 1700 555103", "cameFrom", "SOCIAL", "visitAt", today.minusDays(5).atTime(17, 0).atZone(companies.get().timeZone()).toOffsetDateTime())), "came");
        records.act(TRIAL, records.create(TRIAL, with("name", "Peter Hahn", "phone", "+880 1700 555104", "cameFrom", "WALK_IN", "lostWhy", "Too far from home")), "lost");
    }
}
