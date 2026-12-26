package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class GrowthTest extends IntegrationTest {

    private static final String ROAD = "/api/hr/growth";

    private static JsonNode page(Browser who) { return who.get(ROAD).ok().body(); }

    @Test
    void aReviewIsSeenOnlyByThoseItBelongsTo() {
        var owner = signUp("Reviews");
        var d = new HrDesk(owner);
        var boss = addMember(owner, "Staff");
        var worker = addMember(owner, "Staff");
        var friend = addMember(owner, "Staff");
        var bossId = d.person("Bea", boss);
        d.person("Will", worker, "managerId", bossId);
        d.person("Fay", friend);
        var round = d.make("hr.review_round", "name", "Year", "startsOn", "2026-01-01", "endsOn", "2026-06-30", "dueOn", "2026-07-15");
        d.act("hr.review_round", round, "start").ok();
        d.act("hr.review_round", round, "start").is(409);
        // Only Will has a manager.
        assertThat(everything().sql("SELECT count(*)::int FROM hr.review WHERE round_id = ?::uuid").param(round).query(Integer.class).single()).isEqualTo(1);
        var id = page(worker).get("reviews").get(0).get("id").asString();
        var one = ROAD + "/reviews/" + id;

        worker.put(one + "/self", Map.of("text", "I did well")).ok();
        friend.put(one + "/self", Map.of("text", "Me too")).is(404);
        friend.put(one, Map.of("text", "Hello")).is(404);
        worker.put(one, Map.of("text", "I am great")).is(404);
        boss.post(one + "/share").is(409);
        boss.put(one, Map.of("text", "Good work", "rating", 6)).is(422);
        boss.put(one, Map.of("text", "Good work", "rating", 4, "plan", "Come in time")).ok();
        assertThat(page(boss).get("writing").get(0).get("selfText").asString()).isEqualTo("I did well");
        // Nothing of it is known before it is shared, and neither lists nor the record itself tell it.
        assertThat(page(worker).toString()).doesNotContain("Good work").doesNotContain("Come in time");
        assertThat(worker.get("/api/records/hr.review/" + id).status()).isIn(403, 404);

        boss.post(one + "/ask", Map.of("person", worker.me().get("userId").asString(), "question", "How is Will?")).is(422);
        boss.post(one + "/ask", Map.of("person", friend.me().get("userId").asString(), "question", "How is Will?")).ok();
        boss.post(one + "/ask", Map.of("person", friend.me().get("userId").asString(), "question", "Again?")).is(422);
        var asked = page(friend).get("asked").get(0).get("id").asString();
        worker.put(ROAD + "/feedback/" + asked, Map.of("text", "Mine")).is(404);
        friend.put(ROAD + "/feedback/" + asked, Map.of("text", "Always helps")).ok();
        friend.put(ROAD + "/feedback/" + asked, Map.of("text", "Changed")).is(409);
        assertThat(page(boss).toString()).contains("Always helps");

        worker.post(one + "/seen", Map.of()).is(409);
        boss.post(one + "/share").ok();
        boss.put(one, Map.of("text", "Other words")).is(409);
        var mine = page(worker).get("reviews").get(0);
        assertThat(mine.get("text").asString()).isEqualTo("Good work");
        assertThat(mine.get("asked").asInt()).isEqualTo(1);
        assertThat(mine.toString()).doesNotContain("Always helps");
        worker.post(one + "/seen", Map.of("text", "Thank you")).ok();
        assertThat(page(boss).get("writing").get(0).get("answer").asString()).isEqualTo("Thank you");
        assertThat(d.values("hr.review", id).get("state").asString()).isEqualTo("SEEN");
        d.tryMake("hr.review", "employeeId", bossId, "reviewerId", boss.me().get("userId").asString(), "startsOn", "2026-01-01", "endsOn", "2026-02-01", "dueOn", "2026-02-10").is(422);
    }

    @Test
    void goalsBelongToAPersonAndTheirManagers() {
        var owner = signUp("Goals");
        var d = new HrDesk(owner);
        var boss = addMember(owner, "Staff");
        var worker = addMember(owner, "Staff");
        var bossId = d.person("Bea", boss);
        var workerId = d.person("Will", worker, "managerId", bossId);
        boss.post(ROAD + "/goals", Map.of("employeeId", workerId, "name", "Sell more")).ok();
        worker.post(ROAD + "/goals", Map.of("name", "Learn to drive", "dueOn", "2026-12-31")).ok();
        worker.post(ROAD + "/goals", Map.of("employeeId", bossId, "name", "Pay me more")).is(404);
        worker.post(ROAD + "/goals", Map.of("name", " ")).is(422);
        var goals = page(boss).get("teamGoals");
        assertThat(goals.findValuesAsString("name")).containsExactlyInAnyOrder("Sell more", "Learn to drive");
        assertThat(page(worker).get("teamGoals")).isEmpty();
        var id = page(worker).get("goals").valueStream().filter(g -> g.get("name").asString().equals("Sell more")).findFirst().orElseThrow().get("id").asString();
        worker.put(ROAD + "/goals/" + id, Map.of("name", "Sell more", "progress", 101)).is(422);
        worker.put(ROAD + "/goals/" + id, Map.of("name", "Sell more", "state", "DONE")).ok();
        assertThat(d.values("hr.goal", id).get("progress").asInt()).isEqualTo(100);
        addMember(owner, "Staff").put(ROAD + "/goals/" + id, Map.of("name", "Mine")).is(422);
        assertThat(List.of(403, 404)).contains(worker.get("/api/records/hr.goal/" + id).status());
    }

    @Test
    void aSurveyNeverTellsWhoSaidWhat() {
        var owner = signUp("Survey");
        var d = new HrDesk(owner);
        var people = new java.util.ArrayList<Browser>();
        for (int i = 0; i < 4; i++) {
            people.add(addMember(owner, "Staff"));
            d.person("Person " + i, people.get(i));
        }
        d.tryMake("hr.survey", "name", "Mood", "closesOn", "2099-01-01", "least", 2, "questions", List.of(Map.of("text", "Happy?"))).is(422);
        var questions = List.of(Map.of("text", "Happy?", "kind", "SCORE"), Map.of("text", "What is missing?", "kind", "TEXT"));
        var big = d.make("hr.survey", "name", "Too few", "closesOn", "2099-01-01", "questions", questions);
        d.act("hr.survey", big, "start").is(409);
        var id = d.make("hr.survey", "name", "Mood", "closesOn", "2099-01-01", "least", 3, "questions", questions);
        d.act("hr.survey", id, "start").ok();
        var asked = people.get(0).get("/api/hr/surveys").ok().body().get(0).get("questions");
        for (int i = 0; i < 3; i++) {
            var answers = Map.of("answers", List.of(Map.of("question", asked.get(0).get("id").asString(), "score", i + 3), Map.of("question", asked.get(1).get("id").asString(), "text", "Word " + (9 - i))));
            people.get(i).post("/api/hr/surveys/" + id, answers).ok();
            people.get(i).post("/api/hr/surveys/" + id, answers).is(409);
            assertThat(people.get(i).get("/api/hr/surveys").ok().body()).isEmpty();
        }
        people.get(3).post("/api/hr/surveys/" + id, Map.of("answers", List.of())).is(422);
        // Nothing before the end, then only sums and words in alphabetical order.
        assertThat(owner.get("/api/reports/hr.survey?survey=" + id).ok().body().get("result").toString()).contains("3 of 4 people").doesNotContain("Word");
        d.act("hr.survey", id, "close").ok();
        var result = owner.get("/api/reports/hr.survey?survey=" + id).ok().body().get("result").get("rows");
        assertThat(Books.number(result.get(0).get("values").get(2))).isEqualByComparingTo("4");
        assertThat(result.get(2).get("values").get(0).asString()).isEqualTo("Word 7");
        assertThat(people.get(0).get("/api/reports/hr.survey?survey=" + id).status()).isIn(403, 404);
        assertThat(everything().sql("SELECT string_agg(column_name, ' ') FROM information_schema.columns WHERE table_schema = 'hr' AND table_name = 'survey_answer'").query(String.class).single()).doesNotContain("created").doesNotContain("employee");
    }

    @Test
    void aShiftMovesOnlyWhenAManagerAgrees() {
        var owner = signUp("Swaps");
        var d = new HrDesk(owner);
        var boss = addMember(owner, "Staff");
        var giver = addMember(owner, "Staff");
        var taker = addMember(owner, "Staff");
        var bossId = d.person("Bea", boss);
        var giverId = d.person("Gil", giver, "managerId", bossId);
        var takerId = d.person("Tam", taker, "managerId", bossId);
        var day = java.time.LocalDate.now().plusDays(5).toString();
        d.make("hr.roster", "employeeId", giverId, "day", day, "shiftId", d.day);
        var off = new java.util.HashMap<String, Object>(Map.of("employeeId", takerId, "day", day));
        off.put("shiftId", null);
        Fill.add(owner, "hr.roster", off);
        var road = "/api/hr/swaps";
        taker.post(road + "/give", Map.of("day", day)).is(422);
        giver.post(road + "/give", Map.of("day", day, "note", "Wedding")).ok();
        giver.post(road + "/give", Map.of("day", day)).is(409);
        // Both are in no department, so the offer is for everybody.
        var id = taker.get(road).ok().body().get("offers").get(0).get("id").asString();
        giver.post(road + "/" + id + "/take").is(404);
        taker.post(road + "/" + id + "/take").ok();
        boss.post(road + "/" + id + "/take").is(409);
        for (var who : List.of(giver, taker)) who.post(road + "/" + id + "/decide", Map.of("yes", true)).is(404);
        assertThat(boss.get(road).ok().body().get("decide")).hasSize(1);
        boss.post(road + "/" + id + "/decide", Map.of("yes", false)).ok();
        taker.post(road + "/" + id + "/take").ok();
        boss.post(road + "/" + id + "/decide", Map.of("yes", true)).ok();
        boss.post(road + "/" + id + "/decide", Map.of("yes", true)).is(409);
        assertThat(giver.get(road).ok().body().get("shifts").findValuesAsString("day")).doesNotContain(day);
        assertThat(taker.get(road).ok().body().get("shifts").findValuesAsString("day")).contains(day);
        // An open shift is made by those who plan, and nobody works twice on a day.
        giver.post(road + "/open", Map.of("day", day, "shiftId", d.day)).is(404);
        boss.post(road + "/open", Map.of("day", day, "shiftId", d.day)).ok();
        var open = taker.get(road).ok().body().get("offers").get(0);
        assertThat(open.get("why").asString()).contains("already");
        taker.post(road + "/" + open.get("id").asString() + "/take").is(409);
        giver.post(road + "/" + open.get("id").asString() + "/take").ok();
        giver.post(road + "/" + open.get("id").asString() + "/drop").ok();
        assertThat(giver.get(road).ok().body().get("offers")).hasSize(1);
        assertThat(d.tryMake("hr.staff_case", "name", "Own", "kind", "GRIEVANCE", "employeeId", takerId, "about", "x", "handlerId", taker.me().get("userId").asString()).status()).isEqualTo(422);
    }

    @Test
    void benefitsCoverPeopleAndTheirFamily() {
        var d = new HrDesk(signUp("Benefits"));
        var ada = d.person("Ada");
        var health = d.make("hr.benefit", "name", "Health", "kind", "HEALTH", "family", true, "companyPays", 40, "employeePays", 10, "endsOn", java.time.LocalDate.now().plusDays(20).toString());
        var meals = d.make("hr.benefit", "name", "Lunch", "kind", "MEAL", "family", false, "companyPays", 25);
        var family = java.util.List.of(java.util.Map.of("person", "Kim", "relation", "CHILD"));
        d.make("hr.benefit_holder", "employeeId", ada, "benefitId", health, "startsOn", "2025-04-01", "family", family);
        assertThat(d.tryMake("hr.benefit_holder", "employeeId", ada, "benefitId", health, "startsOn", "2025-06-01").status()).isEqualTo(422);
        assertThat(d.tryMake("hr.benefit_holder", "employeeId", ada, "benefitId", meals, "startsOn", "2025-06-01", "family", family).status()).isEqualTo(422);
        var lunch = d.make("hr.benefit_holder", "employeeId", ada, "benefitId", meals, "startsOn", "2025-06-01");
        var rows = d.owner.get("/api/reports/hr.benefits").ok().body().get("result").get("rows");
        assertThat(rows).hasSize(3);
        assertThat(Books.number(rows.get(0).get("values").get(3))).isEqualByComparingTo("1");
        assertThat(Books.number(rows.get(2).get("values").get(4))).isEqualByComparingTo("65");
        d.act("hr.benefit_holder", lunch, "end").ok();
        assertThat(d.owner.get("/api/morning").ok().body().toString()).contains("Benefit agreements that end soon");
        assertThat(addMember(d.owner, "Staff").post("/api/records/hr.benefit_holder/find", java.util.Map.of("filters", java.util.List.of())).status()).isEqualTo(403);
    }
}
