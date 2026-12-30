package com.modulyard;

import static com.modulyard.GymDesk.*;
import static com.modulyard.RentalDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GymTest extends IntegrationTest {

    private static int mails(String to, String subject) { return everything().sql("SELECT count(*)::int FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE ?").param(to).param(subject + "%").query(Integer.class).single(); }

    @Test
    void theDeskWarnsAndStopsPeopleWithoutAMembership() {
        var g = new GymDesk(signUp("Desk"));
        var ada = g.member("Ada", "born", day(0).minusYears(30));
        assertThat(g.values(MEMBER, ada).get("name").asString()).isEqualTo("Ada");
        assertThat(g.values(MEMBER, ada).get("subscriptionId").asString()).as("found by itself").isNotEmpty();
        var in = g.enter(ada, null);
        assertThat(in.get("in").asBoolean()).isTrue();
        assertThat(in.get("warnings").toString()).contains("birthday").contains("health questions").doesNotContain("no membership");
        assertThat(g.enter(ada, null).get("again").asBoolean()).as("two presses make one visit").isTrue();
        var ben = g.guest("Ben");
        assertThat(g.enter(ben, null).get("in").asBoolean()).isFalse();
        assertThat(g.enter(ben, " ").get("in").asBoolean()).isFalse();
        assertThat(g.enter(ben, "Pays tomorrow").get("in").asBoolean()).isTrue();
        var desk = g.owner.get("/api/gym/desk").ok().body();
        assertThat(texts(desk.get("inside"), "name")).containsExactlyInAnyOrder("Ada", "Ben");
        assertThat(desk.get("today").asInt()).isEqualTo(2);
        assertThat(texts(desk.get("birthdays"), "name")).containsExactly("Ada");
        g.owner.post("/api/gym/visits/" + in.get("visit").asString() + "/out").ok();
        assertThat(g.owner.get("/api/gym/desk").ok().body().get("inside")).hasSize(1);
        assertThat(g.owner.get("/api/gym/find?q=ada").ok().body().get(0).get("state").asString()).isEqualTo("ACTIVE");
        // Somebody who only trains members does not work at the desk.
        var other = addMember(g.owner, "Staff");
        other.post("/api/gym/members/" + ada + "/in", with("why", null)).is(403);

        // One contact is a member once, and one card belongs to one member.
        var contact = g.values(MEMBER, ada).get("contactId").asString();
        assertThat(g.owner.post("/api/records/gym.member", with("contactId", contact)).is(422).body().toString()).contains("a member already");
        g.owner.post("/api/gym/members/" + ada + "/leave", with("on", day(1))).is(422);
        g.owner.post("/api/gym/members/" + ada + "/leave", with("on", day(0), "why", "Moved away")).ok();
        assertThat(g.enter(ada, null).get("warnings").toString()).contains("not a member any more");
        g.act(MEMBER, ada, "back").ok();
        assertThat(g.values(MEMBER, ada).get("state").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void aCardAtTheDoorCountsAsAVisitAndADayCountsOnce() {
        var g = new GymDesk(signUp("Doors"));
        var ada = g.member("Ada");
        var membership = g.values(MEMBER, ada).get("subscriptionId").asString();
        var card = Fill.add(g.owner, "subscriptions.card", with("name", "Ada", "subscriptionId", membership));
        g.owner.put("/api/records/gym.member/" + ada, with("version", g.owner.get("/api/records/gym.member/" + ada).ok().body().get("record").get("version").asInt(), "values", with("cardId", card))).ok();
        var door = Fill.add(g.owner, "subscriptions.door", with("name", "Front", "plans", List.of(with("planId", g.plan))));
        var code = g.values("subscriptions.card", card).get("code").asString();
        g.owner.post("/api/m/subscriptions/doors/" + door + "/check", with("code", code)).ok();
        assertThat(texts(g.owner.get("/api/gym/desk").ok().body().get("inside"), "name")).containsExactly("Ada");
        assertThat(g.owner.get("/api/gym/find?q=" + code).ok().body().get(0).get("name").asString()).isEqualTo("Ada");
        g.enter(ada, null);
        assertThat(g.about(ada).get("month").asInt()).isEqualTo(1);
        g.came(ada, 7, 14, 28);
        assertThat(g.about(ada).get("month").asInt()).isEqualTo(4);
        assertThat(g.about(ada).get("weeks").asInt()).as("three weeks in a row, then a week without").isEqualTo(3);
    }

    @Test
    void thePlanSaysWhatComesNextAndWhenToAddWeight() {
        var g = new GymDesk(signUp("Training"));
        var ada = g.member("Ada");
        var first = g.owner.post("/api/gym/programmes/" + g.programme + "/give", with("member", ada, "startsOn", day(-10))).ok().body().get("id").asString();
        assertThat(g.values(PLAN, first).get("name").asString()).isEqualTo("Start for Ada");
        assertThat(g.values(PLAN, first).get("endsOn").asString()).isEqualTo(day(17).toString());
        var today = g.owner.get("/api/gym/members/" + ada + "/today").ok().body();
        assertThat(today.get("day").asString()).isEqualTo("A");
        assertThat(today.get("week").asInt()).isEqualTo(2);
        assertThat(today.get("weeks").asInt()).isEqualTo(4);
        assertThat(today.get("tasks").get(0).get("weight").isNull()).isTrue();

        // Not all sets reached ten, so the weight stays.
        assertThat(g.log(ada, -6, "A", set(g.squat, 40, 10), set(g.squat, 40, 9)).ok().body().get("bests").isNull()).as("the first time is no record").isTrue();
        assertThat(g.owner.get("/api/gym/members/" + ada + "/today").ok().body().get("day").asString()).isEqualTo("B");
        assertThat(new java.math.BigDecimal(g.owner.get("/api/gym/members/" + ada + "/today?day=A").ok().body().get("tasks").get(0).get("weight").asString())).isEqualByComparingTo("40");
        g.log(ada, -4, "B", with("exercise", g.plank, "seconds", 35, "warmUp", false)).ok();
        var better = g.log(ada, -2, "A", with("exercise", g.squat, "weight", 60, "reps", 5, "warmUp", true), set(g.squat, 40, 10), set(g.squat, 40, 11)).ok().body();
        assertThat(better.get("bests").asString()).isEqualTo("Squat 40 kg x 11");
        var again = g.owner.get("/api/gym/members/" + ada + "/today?day=A").ok().body().get("tasks").get(0);
        assertThat(new java.math.BigDecimal(again.get("weight").asString())).as("all sets reached ten").isEqualByComparingTo("42.5");
        assertThat(again.get("why").asString()).contains("2.5 kg more");
        var w = g.values(WORKOUT, better.get("id").asString());
        assertThat(new java.math.BigDecimal(w.get("volume").asString())).as("without the warm-up").isEqualByComparingTo("840");
        assertThat(g.log(ada, 1, "A", set(g.squat, 40, 10)).is(422).body().toString()).contains("not come yet");
        assertThat(g.log(ada, 0, "A", set(g.squat, 40, null)).is(422).body().toString()).contains("How many");
        assertThat(g.owner.get("/api/gym/members/" + ada + "/progress?exercise=" + g.squat).ok().body()).hasSize(2);

        // A new plan finishes the one before.
        g.owner.post("/api/gym/programmes/" + g.programme + "/give", with("member", ada)).ok();
        assertThat(g.values(PLAN, first).get("state").asString()).isEqualTo("DONE");
    }

    @Test
    void goalsAreLookedAtAgainAfterEveryStep() {
        var g = new GymDesk(signUp("Goals"));
        var ada = g.member("Ada");
        Fill.add(g.owner, MEASURE, with("memberId", ada, "date", day(-20), "weight", 80));
        var less = Fill.add(g.owner, GOAL, with("memberId", ada, "kind", "WEIGHT", "target", 75));
        assertThat(new java.math.BigDecimal(g.values(GOAL, less).get("first").asString())).isEqualByComparingTo("80");
        assertThat(g.values(GOAL, less).get("name").asString()).isEqualTo("Weight 75 kg");
        var lift = Fill.add(g.owner, GOAL, with("memberId", ada, "kind", "LIFT", "exerciseId", g.squat, "target", 50));
        Fill.add(g.owner, MEASURE, with("memberId", ada, "date", day(-3), "weight", 76));
        assertThat(new java.math.BigDecimal(g.values(GOAL, less).get("now").asString())).isEqualByComparingTo("76");
        assertThat(g.values(GOAL, less).get("state").asString()).isEqualTo("OPEN");
        Fill.add(g.owner, MEASURE, with("memberId", ada, "weight", 74.8));
        assertThat(g.values(GOAL, less).get("state").asString()).isEqualTo("REACHED");
        g.log(ada, -1, null, set(g.squat, 45, 5)).ok();
        assertThat(g.values(GOAL, lift).get("state").asString()).isEqualTo("OPEN");
        assertThat(g.log(ada, 0, null, set(g.squat, 50, 1)).ok().body().get("goals")).hasSize(1);
        assertThat(g.values(GOAL, lift).get("state").asString()).isEqualTo("REACHED");
        g.owner.post("/api/records/gym.goal", with("memberId", ada, "kind", "LIFT", "target", 5)).is(422);
        g.owner.post("/api/records/gym.measure", with("memberId", ada)).is(422);
        g.owner.post("/api/records/gym.measure", with("memberId", ada, "fat", 120)).is(422);
    }

    @Test
    void healthQuestionsCanStopSomebodyUntilADoctorAgrees() {
        var g = new GymDesk(signUp("Health"));
        var ada = g.member("Ada");
        var url = "/api/gym/members/" + ada + "/health";
        g.owner.post(url, with("answers", List.of(with("yes", true)), "signed", "Ada Berg")).is(409);
        g.owner.post(url, with("answers", List.of(with("yes", true), with("yes", false)), "signed", " ")).is(422);
        var id = g.owner.post(url, with("answers", List.of(with("yes", true, "text", "Sometimes"), with("yes", false)), "signed", "Ada Berg")).ok().body().get("id").asString();
        assertThat(g.values(MEMBER, ada).get("healthState").asString()).isEqualTo("ASK");
        assertThat(g.enter(ada, null).get("in").asBoolean()).isFalse();
        var page = new Browser();
        assertThat(page.get(g.page(ada)).ok().body().get("session").isNull()).isTrue();
        page.post(g.page(ada) + "/workouts", with("sets", List.of(set(g.squat, 40, 5)))).is(409);
        page.post(g.page(ada) + "/health", with("answers", List.of(with("yes", false), with("yes", false)), "signed", "Ada Berg")).is(409);
        g.act("gym.health", id, "cleared").ok();
        assertThat(g.values(MEMBER, ada).get("healthState").asString()).isEqualTo("CLEARED");
        assertThat(g.enter(ada, null).get("in").asBoolean()).isTrue();
    }

    @Test
    void lockersAreRentedOnceAndChargedByTheMonth() {
        var g = new GymDesk(signUp("Lockers"));
        var ada = g.member("Ada");
        var ben = g.member("Ben");
        var locker = Fill.add(g.owner, "gym.locker", with("name", "7", "area", "Women", "price", 5));
        var broken = Fill.add(g.owner, "gym.locker", with("name", "8", "broken", true));
        var rent = Fill.add(g.owner, RENT, with("lockerId", locker, "memberId", ada, "firstDay", day(0).minusMonths(2), "keyNumber", "K7"));
        assertThat(g.owner.post("/api/records/gym.rent", with("lockerId", locker, "memberId", ben)).is(422).body().toString()).contains("Somebody has this locker");
        assertThat(g.owner.post("/api/records/gym.rent", with("lockerId", broken, "memberId", ben)).is(422).body().toString()).contains("broken");
        assertThat(g.owner.post("/api/gym/lockers/charge").ok().body().get("count").asInt()).isEqualTo(3);
        assertThat(g.owner.post("/api/gym/lockers/charge").ok().body().get("count").asInt()).isZero();
        assertThat(g.charged(ada)).isEqualByComparingTo("15");
        assertThat(g.enter(ada, null).get("warnings").toString()).contains("Still to pay");
        g.owner.post("/api/accounting/running/" + MEMBER + "/" + ada + "/payments", with("amount", 15, "accountId", RestaurantDesk.account(g.owner), "method", "CASH")).ok();
        g.owner.post("/api/accounting/running/" + MEMBER + "/" + ada + "/invoice", with()).ok();
        g.owner.post("/api/records/gym.locker/" + locker + "/archive").is(409);
        var map = g.owner.get("/api/gym/lockers").ok().body().get("lockers");
        assertThat(map.get(1).get("memberName").asString() + map.get(0).get("name").asString()).isEqualTo("Ada8");
        g.act(RENT, rent, "end").ok();
        Fill.add(g.owner, RENT, with("lockerId", locker, "memberId", ben));
        // Leaving gives the locker back.
        g.owner.post("/api/gym/members/" + ben + "/leave", with()).ok();
        assertThat(g.owner.get("/api/gym/desk").ok().body().get("freeLockers").asInt()).isEqualTo(1);
    }

    @Test
    void membersWhoStayAwayAreFoundUntilWeTalkWithThem() {
        var g = new GymDesk(signUp("Care"));
        var away = g.member("Away");
        g.came(away, 20, 25);
        g.member("Never");
        var less = g.member("Less");
        g.came(less, 2, 30, 32, 34, 36, 40);
        var fine = g.member("Fine");
        g.came(fine, 1, 5, 9);
        g.member("Brand new", "joinedOn", day(-2));
        var list = g.owner.get("/api/gym/care").ok().body();
        assertThat(texts(list, "name")).containsExactlyInAnyOrder("Away", "Never", "Less");
        for (var r : list) assertThat(r.get("why").asString()).isEqualTo(r.get("name").asString().toUpperCase());
        var talk = Fill.add(g.owner, CARE, with("memberId", away, "how", "CALL", "result", "LATER", "nextOn", day(5)));
        assertThat(texts(g.owner.get("/api/gym/care").ok().body(), "name")).containsExactlyInAnyOrder("Never", "Less");
        g.act(CARE, talk, "done").ok();
        assertThat(texts(g.owner.get("/api/gym/care").ok().body(), "name")).contains("Away");
        assertThat(g.owner.post("/api/gym/desk").status()).isGreaterThan(399);
        for (var r : List.of("gym.visits", "gym.members", "gym.risk", "gym.trainers", "gym.trials", "gym.exercises", "gym.lockers", "gym.left")) g.owner.get("/api/reports/" + r + "?from=" + day(-30) + "&to=" + day(0)).ok();
    }

    @Test
    void visitorsAskForATrialAndBecomeMembers() {
        var g = new GymDesk(signUp("Trials"));
        var url = "/api/open/gym/" + g.owner.companyId();
        var visitor = new Browser();
        g.came(g.member("Ada"), 7);
        g.enter(g.member("Ben"), null);
        var page = visitor.get(url).ok().body();
        assertThat(page.get("full").asInt()).as("one of ten").isEqualTo(10);
        assertThat(page.toString()).doesNotContain("Ben").doesNotContain("Ada");
        var to = newEmail();
        var form = with("name", "Zoe Lind", "email", to, "phone", "0123", "aim", "Fit", "cameFrom", "FRIEND", "agreed", true);
        visitor.post(url + "/trial", with("name", "Zoe Lind", "email", to, "agreed", false)).is(422);
        assertThat(visitor.post(url + "/trial", form).ok().body().get("number").asString()).startsWith("TRIAL-");
        visitor.post(url + "/trial", form).is(409);
        assertThat(mails(to, "Your trial visit")).isEqualTo(1);
        var id = everything().sql("SELECT id::text FROM gym.trial WHERE email = ?").param(to).query(String.class).single();
        var version = g.owner.get("/api/records/gym.trial/" + id).ok().body().get("record").get("version").asInt();
        g.owner.put("/api/records/gym.trial/" + id, with("version", version, "values", with("visitAt", OffsetDateTime.now().plusDays(1).toString()))).ok();
        assertThat(g.values(TRIAL, id).get("state").asString()).isEqualTo("BOOKED");
        assertThat(mails(to, "Your trial visit")).as("with the time").isEqualTo(2);
        g.act(TRIAL, id, "came").ok();
        assertThat(mails(to, "Your trial visit")).isEqualTo(2);
        var member = g.owner.post("/api/gym/trials/" + id + "/join").ok().body().get("id").asString();
        assertThat(g.values(MEMBER, member).get("aim").asString()).isEqualTo("Fit");
        assertThat(g.email(member)).isEqualTo(to);
        g.owner.post("/api/gym/trials/" + id + "/join").is(409);
        g.settings("pageOpen", false);
        visitor.get(url).is(404);
    }

    @Test
    void membersTrainOnTheirOwnPage() {
        var g = new GymDesk(signUp("Page"));
        var ada = g.member("Ada");
        var ben = g.member("Ben");
        g.owner.post("/api/gym/programmes/" + g.programme + "/give", with("member", ada)).ok();
        var url = g.page(ada);
        var phone = new Browser();
        var me = phone.get(url).ok().body();
        assertThat(me.get("questions")).hasSize(2);
        assertThat(me.get("session").get("tasks").get(0).get("name").asString()).isEqualTo("Squat");
        phone.post(url + "/health", with("answers", List.of(with("yes", false), with("yes", true)), "signed", "Ada Berg")).ok();
        var log = with("request", UUID.randomUUID().toString(), "day", "A", "date", day(0), "minutes", 40, "feeling", 4, "text", "Knee hurts", "sets", List.of(set(g.squat, 40, 10), set(g.squat, 40, 10)));
        var id = phone.post(url + "/workouts", log).ok().body().get("id").asString();
        assertThat(phone.post(url + "/workouts", log).ok().body().get("id").asString()).as("sent twice, written once").isEqualTo(id);
        phone.post(url + "/workouts", with("date", day(-20), "sets", List.of(set(g.squat, 40, 10)))).is(422);
        phone.post(url + "/workouts", with("sets", List.of())).is(409);
        assertThat(texts(g.owner.get("/api/gym/train").ok().body().get("workouts"), "text")).containsExactly("Knee hurts");
        g.owner.post("/api/gym/workouts/" + id + "/reply", with("text", "Less deep next time")).ok();
        phone.post(url + "/measures", with("weight", 70)).ok();
        assertThat(phone.post(url + "/measures", with("weight", 71)).ok().body()).as("the same day is corrected").hasSize(1);
        phone.post(url + "/measures", with()).is(422);

        var contest = Fill.add(g.owner, CHALLENGE, with("name", "Workouts", "kind", "WORKOUTS", "lastDay", day(10), "target", 4, "open", true));
        g.owner.post("/api/gym/challenges/" + contest + "/join", with("member", ben)).ok();
        phone.post(url + "/challenges/" + contest).ok();
        me = phone.get(url).ok().body();
        assertThat(me.get("workouts").get(0).get("reply").asString()).isEqualTo("Less deep next time");
        var board = me.get("challenges").get(0);
        assertThat(board.get("me").get("percent").asInt()).isEqualTo(25);
        assertThat(board.get("board")).hasSize(2);
        assertThat(me.toString()).as("Ben did not agree to be shown").doesNotContain("Ben");
        phone.post(url + "/pay").is(409);

        // A new address closes the old one, and somebody who left has no page.
        g.owner.post("/api/gym/members/" + ada + "/new-page").ok();
        phone.get(url).is(404);
        var next = g.page(ada);
        phone.get(next).ok();
        g.owner.post("/api/gym/members/" + ada + "/leave", with()).ok();
        phone.get(next).is(404);
        phone.get("/api/open/gym/" + signUp("Other").companyId() + next.substring(next.indexOf("/me/"))).is(404);
    }

    @Test
    void trainersWorkWithTheirOwnMembers() {
        var g = new GymDesk(signUp("Trainers"));
        var ada = g.member("Ada");
        var trainer = addMember(g.owner, "Staff");
        trainer.post("/api/gym/members/" + ada + "/workouts", with("sets", List.of(set(g.squat, 40, 5)))).is(403);
        assertThat(g.owner.post("/api/gym/starter").ok().body().get("count").asInt()).isGreaterThan(25);
        assertThat(g.owner.post("/api/gym/starter").ok().body().get("count").asInt()).isZero();
        trainer.post("/api/gym/starter").is(403);
    }

    @Test
    void theMorningChargesClosesGoalsAndWritesOnce() {
        var g = new GymDesk(signUp("Morning"));
        g.settings("missMail", true, "birthdayMail", true, "autoCharge", true);
        var ada = g.member("Ada", "news", true, "born", day(0).minusYears(20));
        g.came(ada, 20, 22);
        var locker = Fill.add(g.owner, "gym.locker", with("name", "1", "price", 6));
        Fill.add(g.owner, RENT, with("lockerId", locker, "memberId", ada));
        var goal = Fill.add(g.owner, GOAL, with("memberId", ada, "kind", "VISITS", "target", 10, "startsOn", day(-40), "until", day(0)));
        everything().sql("UPDATE gym.goal SET until = current_date - 2 WHERE id = ?::uuid").param(goal).update();
        g.owner.daily();
        g.owner.daily();
        assertThat(g.values(GOAL, goal).get("state").asString()).isEqualTo("MISSED");
        assertThat(new java.math.BigDecimal(g.values(GOAL, goal).get("now").asString())).isEqualByComparingTo("2");
        assertThat(g.charged(ada)).isEqualByComparingTo("6");
        assertThat(mails(g.email(ada), "We miss you")).isEqualTo(1);
        assertThat(mails(g.email(ada), "Happy birthday")).isPositive();
    }
}
