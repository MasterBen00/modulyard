package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RiskTest extends IntegrationTest {

    private static final byte[] PDF = RiskFill.PDF;
    private static final String JPG = Base64.getEncoder().encodeToString(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1, 2, 3});

    private static LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Dhaka")); }

    private Browser company(String name) {
        var owner = signUp(name);
        return owner;
    }

    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    private static String add(Browser who, String type, Object... pairs) { return Fill.add(who, "risk." + type, with(pairs)); }
    private static String me(Browser who) { return who.me().get("userId").asString(); }
    private static JsonNode record(Browser who, String type, String id) { return who.get("/api/records/risk." + type + "/" + id).ok().body().get("record"); }
    private static String text(Browser who, String type, String id, String field) { return record(who, type, id).get("values").get(field).asString(); }
    private static Answer edit(Browser who, String type, String id, Object... pairs) { return who.put("/api/records/risk." + type + "/" + id, Map.of("version", record(who, type, id).get("version").asInt(), "values", with(pairs))); }
    private static Answer act(Browser who, String type, String id, String action) { return who.post("/api/records/risk." + type + "/" + id + "/actions/" + action); }
    private static List<JsonNode> tasks(Browser who, String duty) {
        return who.post("/api/records/risk.task/find", Map.of("size", 100, "sort", "dueOn", "filters", List.of(Map.of("field", "dutyId", "operator", "is", "value", duty)))).ok().body().get("rows").valueStream().toList();
    }
    private static int count(String sql, Object... values) { return everything().sql(sql).params(List.of(values)).query(Integer.class).single(); }

    private static List<Integer> together(int people, Callable<Integer> work) throws Exception {
        try (var pool = Executors.newFixedThreadPool(people)) {
            var found = new ArrayList<Integer>();
            for (var f : pool.invokeAll(java.util.Collections.nCopies(people, work))) found.add(f.get());
            return found;
        }
    }

    @Test
    void everyTimeADutyIsDueIsATaskThatStaysUntilItIsDoneWithProofOrExcused() throws Exception {
        var owner = company("Duties");
        var staff = addMember(owner, "Staff");
        var duty = add(owner, "duty", "name", "Test the alarm", "assigneeId", me(owner), "every", 1, "everyUnit", "WEEK", "startOn", today(), "countFrom", "FIXED", "daysBefore", 0, "proofNeeded", true);
        assertThat(tasks(owner, duty)).hasSize(1);
        // Three weeks in which nobody looked at it: each time is still there. Running the daily work twice makes no more.
        everything().sql("UPDATE risk.duty SET start_on = start_on - 21, next_on = start_on - 21 WHERE id = ?::uuid").param(duty).update();
        everything().sql("DELETE FROM risk.reminder WHERE record_id IN (SELECT id FROM risk.task WHERE duty_id = ?::uuid)").param(duty).update();
        everything().sql("DELETE FROM risk.task WHERE duty_id = ?::uuid").param(duty).update();
        owner.daily();
        owner.daily();
        var all = tasks(owner, duty);
        assertThat(all.stream().map(t -> t.get("values").get("dueOn").asString())).containsExactly(today().minusDays(21).toString(), today().minusDays(14).toString(), today().minusDays(7).toString(), today().toString());
        assertThat(text(owner, "duty", duty, "nextOn")).isEqualTo(today().plusDays(7).toString());

        var first = all.getFirst().get("id").asString();
        var second = all.get(1).get("id").asString();
        assertThat(owner.post("/api/risk/tasks/" + first + "/finish", with("text", "Rang")).status()).isEqualTo(422);
        owner.upload("/api/risk/proof/of/risk.task/" + first, "alarm.pdf", PDF).ok();
        owner.post("/api/risk/tasks/" + first + "/finish", with("text", "Rang")).ok();
        assertThat(text(owner, "task", first, "state")).isEqualTo("DONE");
        // It cannot be archived away, and an excuse needs a right and a reason.
        assertThat(owner.post("/api/records/risk.task/" + second + "/archive").status()).isNotEqualTo(200);
        assertThat(staff.post("/api/risk/tasks/" + second + "/excuse", with("text", "No time")).status()).isEqualTo(403);
        assertThat(owner.post("/api/risk/tasks/" + second + "/excuse", with("text", " ")).status()).isEqualTo(422);
        owner.post("/api/risk/tasks/" + second + "/excuse", with("text", "The building was closed")).ok();
        assertThat(text(owner, "task", second, "excuse")).isEqualTo("The building was closed");

        // Proof keeps its file, day and person, whatever the code tries.
        var proof = owner.get("/api/risk/proof/of/risk.task/" + first).ok().body().get("files").get(0);
        assertThat(proof.get("sha256").asString()).hasSize(64);
        assertThat(proof.get("person").asString()).isNotBlank();
        assertThat(count("SELECT count(*) FROM information_schema.role_table_grants WHERE grantee = 'modulyard_app' AND table_schema = 'risk' AND table_name IN ('proof', 'rating', 'licence_period') AND privilege_type IN ('UPDATE', 'DELETE')")).isZero();
        assertThat(company("Others").get("/api/risk/proof/" + proof.get("id").asString()).status()).isEqualTo(404);
        assertThat(owner.upload("/api/risk/proof/of/risk.task/" + first, "bad.pdf", "MZ program".getBytes()).status()).isEqualTo(422);
    }

    @Test
    void theLastDayOfAMonthDoesNotMoveAndADutyCanCountFromTheDayItWasDone() {
        var owner = company("Months");
        var end = add(owner, "duty", "name", "Month end", "assigneeId", me(owner), "every", 1, "everyUnit", "MONTH", "startOn", "2024-01-31", "countFrom", "FIXED", "daysBefore", 31, "proofNeeded", false);
        var due = LocalDate.parse(tasks(owner, end).getFirst().get("values").get("dueOn").asString());
        assertThat(due).isEqualTo(due.withDayOfMonth(Math.min(31, due.lengthOfMonth())));
        var done = add(owner, "duty", "name", "After done", "assigneeId", me(owner), "every", 10, "everyUnit", "DAY", "startOn", today(), "countFrom", "DONE", "proofNeeded", false);
        owner.daily();
        assertThat(tasks(owner, done)).hasSize(1);
        owner.post("/api/risk/tasks/" + tasks(owner, done).getFirst().get("id").asString() + "/finish", with("text", null)).ok();
        assertThat(text(owner, "duty", done, "nextOn")).isEqualTo(today().plusDays(10).toString());
    }

    @Test
    void aRenewalNeedsProofAndKeepsEveryEarlierPeriod() {
        var owner = company("Licences");
        var licence = add(owner, "licence", "name", "Trade licence", "kind", "LICENCE", "number", "A1", "validFrom", today().minusYears(1), "validUntil", today().plusDays(5), "assigneeId", me(owner), "steps", List.of(Map.of("text", "Pay the fee", "done", true)));
        owner.daily();
        owner.daily();
        assertThat(count("SELECT count(*) FROM platform.notification WHERE record_id = ?::uuid", licence)).isEqualTo(1);
        var path = "/api/risk/licences/" + licence + "/renew?validFrom=" + today().plusDays(6) + "&number=A2&validUntil=";
        assertThat(owner.upload(path + today().plusDays(5), "new.pdf", PDF).status()).isEqualTo(422);
        owner.upload(path + today().plusYears(1), "new.pdf", PDF).ok();
        var periods = owner.get("/api/risk/licences/" + licence).ok().body().get("periods");
        assertThat(periods.valueStream().map(p -> p.get("number").asString())).containsExactly("A2", "A1");
        assertThat(periods.get(0).get("proof").asString()).isEqualTo("new.pdf");
        assertThat(record(owner, "licence", licence).get("values").get("steps").get(0).get("done").asBoolean()).isFalse();
        assertThat(edit(owner, "licence", licence, "validUntil", today().plusYears(9)).status()).isEqualTo(422);
    }

    private static String question(JsonNode inspection, int at) { return inspection.get("questions").get(at).get("id").asString(); }

    @Test
    void anInspectionSentFromAPhoneTwiceCountsOnceAndNeverChangesAfterwards() throws Exception {
        var owner = company("Inspections");
        var list = add(owner, "checklist", "name", "Walk", "lines", List.of(Map.of("text", "Exit is free", "kind", "CHECK", "critical", true, "photo", true), Map.of("text", "Pressure", "kind", "NUMBER", "lowest", 10, "highest", 15), Map.of("text", "Lights work", "kind", "CHECK"), Map.of("text", "Else", "kind", "TEXT")));
        var duty = add(owner, "duty", "name", "Safety walk", "assigneeId", me(owner), "every", 1, "everyUnit", "MONTH", "startOn", today(), "countFrom", "FIXED", "proofNeeded", true, "checklistId", list);
        var phone = owner.get("/api/risk/phone").ok().body().get("inspections").get(0);
        var path = "/api/risk/inspections/" + phone.get("id").asString();
        var task = tasks(owner, duty).getFirst().get("id").asString();
        assertThat(owner.post("/api/risk/tasks/" + task + "/finish", with("text", "x")).status()).isEqualTo(422);
        // Changing the list now changes nothing for what was started.
        edit(owner, "checklist", list, "lines", List.of(Map.of("text", "Something else", "kind", "CHECK"))).ok();

        var early = OffsetDateTime.now().minusMinutes(9);
        var late = OffsetDateTime.now().minusMinutes(3);
        owner.post(path + "/answers", Map.of("answers", List.of(with("id", question(phone, 0), "answer", "BAD", "at", late), with("id", question(phone, 1), "number", "9.9", "at", late), with("id", question(phone, 2), "answer", "GOOD", "at", late)))).ok();
        // An older answer that arrives later does not win.
        owner.post(path + "/answers", Map.of("answers", List.of(with("id", question(phone, 0), "answer", "GOOD", "at", early)))).ok();
        assertThat(owner.post(path + "/finish", with("text", null)).body().toString()).contains("Question 1");
        var picture = with("key", UUID.randomUUID(), "answerId", question(phone, 0), "at", late, "content", JPG);
        assertThat(together(4, () -> owner.post(path + "/photos", picture).status())).contains(200).allMatch(s -> s == 200 || s == 409);
        owner.post(path + "/photos", picture).ok();
        assertThat(count("SELECT count(*) FROM risk.proof WHERE record_id = ?::uuid", phone.get("id").asString())).isEqualTo(1);
        assertThat(owner.post(path + "/finish", with("text", null)).body().toString()).contains("write down what is wrong");
        owner.post(path + "/answers", Map.of("answers", List.of(with("id", question(phone, 0), "answer", "BAD", "note", "A box", "at", OffsetDateTime.now()), with("id", question(phone, 3), "note", "Nothing", "at", OffsetDateTime.now())))).ok();
        assertThat(together(4, () -> owner.post(path + "/finish", with("text", null)).status())).containsOnly(200);

        var done = record(owner, "inspection", phone.get("id").asString()).get("values");
        assertThat(done.get("good").asInt()).isEqualTo(1);
        assertThat(done.get("bad").asInt()).isEqualTo(2);
        assertThat(Books.number(done.get("score"))).isEqualByComparingTo("33.3");
        assertThat(text(owner, "task", task, "state")).isEqualTo("DONE");
        assertThat(owner.post(path + "/answers", Map.of("answers", List.of(with("id", question(phone, 0), "answer", "GOOD")))).status()).isEqualTo(409);
        assertThat(owner.post(path + "/photos", with("key", UUID.randomUUID(), "answerId", question(phone, 0), "content", JPG)).status()).isEqualTo(409);
        assertThatThrownBy(() -> everything().sql("UPDATE risk.inspection_answer SET answer = 'GOOD' WHERE id = ?::uuid").param(question(phone, 0)).update()).hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> everything().sql("UPDATE risk.inspection SET score = 100 WHERE id = ?::uuid").param(phone.get("id").asString()).update()).hasMessageContaining("cannot be changed");
    }

    @Test
    void whoeverDidAnActionCannotConfirmItAndAnIncidentWaitsForThat() {
        var owner = company("Actions");
        var manager = addMember(owner, "Manager");
        var staff = addMember(owner, "Staff");
        var other = addMember(owner, "Staff");
        // Everyone can report, sees only their own report, and never who else was hurt.
        var incident = add(staff, "incident", "title", "Slipped", "kind", "ACCIDENT", "severity", "MEDIUM", "happenedAt", OffsetDateTime.now().minusHours(1));
        assertThat(other.get("/api/records/risk.incident/" + incident).status()).isEqualTo(404);
        edit(owner, "incident", incident, "people", List.of(Map.of("name", "Private Person", "daysAway", 2))).ok();
        assertThat(manager.get("/api/records/risk.incident/" + incident).ok().body().toString()).doesNotContain("Private Person");
        assertThat(manager.get("/api/records/risk.incident/" + incident + "/history").body() + "").doesNotContain("Private Person");
        act(manager, "incident", incident, "take").ok();
        assertThat(act(manager, "incident", incident, "close").status()).isEqualTo(422);
        edit(manager, "incident", incident, "cause", "No mat").ok();
        var action = add(manager, "action", "title", "Buy a mat", "kind", "CORRECT", "priority", "NORMAL", "assigneeId", me(staff), "dueOn", today(), "incidentId", incident);
        assertThat(act(manager, "incident", incident, "close").status()).isEqualTo(409);

        assertThat(staff.post("/api/risk/actions/" + action + "/finish", with("text", "")).status()).isEqualTo(422);
        // The manager says it is done, so neither the manager nor the person who had to do it can confirm it.
        manager.post("/api/risk/actions/" + action + "/finish", with("text", "It is there")).ok();
        assertThat(manager.post("/api/risk/actions/" + action + "/confirm", with("worked", true, "note", "Yes")).status()).isEqualTo(403);
        assertThat(staff.post("/api/risk/actions/" + action + "/confirm", with("worked", true, "note", "Yes")).status()).isEqualTo(403);
        assertThatThrownBy(() -> everything().sql("UPDATE risk.action SET state = 'CLOSED', checked_by_id = done_by_id, check_note = 'x' WHERE id = ?::uuid").param(action).update()).hasMessageContaining("someone_else_checked");
        owner.post("/api/risk/actions/" + action + "/confirm", with("worked", false, "note", "It slides")).ok();
        assertThat(text(owner, "action", action, "state")).isEqualTo("OPEN");
        staff.post("/api/risk/actions/" + action + "/finish", with("text", "Glued it")).ok();
        owner.post("/api/risk/actions/" + action + "/confirm", with("worked", true, "note", "Dry for a week")).ok();
        assertThat(text(owner, "action", action, "timesFailed")).isEqualTo("1");
        act(manager, "incident", incident, "close").ok();
        assertThat(text(owner, "incident", incident, "state")).isEqualTo("CLOSED");
        var report = owner.get("/api/reports/risk.incidents?from=" + today().minusDays(3).withDayOfMonth(1) + "&to=" + today()).ok().body().get("result").get("rows");
        assertThat(report.get(report.size() - 1).get("values").valueStream().map(JsonNode::asString).toList()).containsExactly("Total", "1", "0", "0", "0", "2");
    }

    @Test
    void aScoreShowsItsControlsTheirNewestProofAndHowItWasBefore() {
        var owner = company("Scores");
        var control = add(owner, "control", "name", "Sprinkler", "kind", "REPAIR", "works", "WELL");
        assertThat(owner.post("/api/records/risk.risk", with("name", "Fire", "category", "SAFETY", "chance", 4, "effect", 5, "chanceNow", 2, "effectNow", 5, "answer", "REDUCE")).body().toString()).contains("Say which controls");
        assertThat(owner.post("/api/records/risk.risk", with("name", "Fire", "category", "SAFETY", "chance", 2, "effect", 5, "chanceNow", 3, "answer", "REDUCE", "controls", List.of(Map.of("controlId", control)))).status()).isEqualTo(422);
        var risk = add(owner, "risk", "name", "Fire", "category", "SAFETY", "chance", 4, "effect", 5, "chanceNow", 2, "effectNow", 5, "answer", "REDUCE", "controls", List.of(Map.of("controlId", control)));
        assertThat(text(owner, "risk", risk, "level")).isEqualTo("HIGH");
        var duty = add(owner, "duty", "name", "Test it", "assigneeId", me(owner), "every", 1, "everyUnit", "YEAR", "startOn", today(), "countFrom", "FIXED", "proofNeeded", true, "controlId", control);
        var task = tasks(owner, duty).getFirst().get("id").asString();
        owner.upload("/api/risk/proof/of/risk.control/" + control, "old.pdf", PDF).ok();
        owner.upload("/api/risk/proof/of/risk.task/" + task, "test.pdf", PDF).ok();
        owner.post("/api/risk/tasks/" + task + "/finish", with("text", "Works")).ok();
        assertThat(owner.post("/api/risk/risks/" + risk + "/review", with("chanceNow", 1, "effectNow", 4, "note", "")).status()).isEqualTo(422);
        owner.post("/api/risk/risks/" + risk + "/review", with("chanceNow", 1, "effectNow", 4, "note", "Tested")).ok();

        var view = owner.get("/api/risk/risks/" + risk).ok().body();
        assertThat(view.get("before").asInt()).isEqualTo(20);
        assertThat(view.get("beforeLevel").asString()).isEqualTo("EXTREME");
        assertThat(view.get("now").asInt()).isEqualTo(4);
        assertThat(view.get("level").asString()).isEqualTo("LOW");
        assertThat(view.get("controls").get(0).get("proof").asString()).isEqualTo("test.pdf");
        assertThat(view.get("controls").get(0).get("lastDone").asString()).isEqualTo(today().toString());
        assertThat(view.get("ratings").valueStream().map(r -> r.get("level").asString())).containsExactly("LOW", "HIGH");
        // Other limits change the register, and not what was said before.
        owner.put("/api/risk/settings", with("mediumFrom", 2, "highFrom", 4, "extremeFrom", 9)).ok();
        assertThat(text(owner, "risk", risk, "level")).isEqualTo("HIGH");
        assertThat(owner.get("/api/risk/risks/" + risk).body().get("ratings").get(0).get("level").asString()).isEqualTo("LOW");
        assertThat(owner.get("/api/risk/map").ok().body().get("cells").valueStream().filter(c -> c.get("count").asInt() == 1).map(c -> c.get("chance").asInt() + "x" + c.get("effect").asInt())).containsExactly("1x4");
        assertThat(owner.put("/api/risk/settings", with("mediumFrom", 5, "highFrom", 5, "extremeFrom", 9)).status()).isEqualTo(422);
    }

    @Test
    void aReportedAuditStaysAsItWas() {
        var owner = company("Audits");
        var list = add(owner, "checklist", "name", "Questions", "lines", List.of(Map.of("text", "Is there a <plan>", "kind", "CHECK")));
        var audit = add(owner, "audit", "name", "Safety", "startsOn", today(), "assigneeId", me(owner), "checklistId", list);
        assertThat(owner.post("/api/records/risk.finding", with("title", "Early", "auditId", audit, "kind", "MINOR")).status()).isEqualTo(422);
        act(owner, "audit", audit, "start").ok();
        var finding = add(owner, "finding", "title", "No plan", "auditId", audit, "kind", "MAJOR");
        assertThat(owner.post("/api/risk/audits/" + audit + "/report", with("text", "Fine")).status()).isEqualTo(409);
        var inspection = owner.get("/api/risk/phone").ok().body().get("inspections").get(0);
        owner.post("/api/risk/inspections/" + inspection.get("id").asString() + "/answers", Map.of("answers", List.of(with("id", question(inspection, 0), "answer", "BAD")))).ok();
        owner.post("/api/risk/inspections/" + inspection.get("id").asString() + "/finish", with("text", null)).ok();
        // Nothing makes PDFs here, and without its paper an audit is not reported. The browser test makes a real one.
        owner.post("/api/risk/audits/" + audit + "/report", with("text", "One serious finding")).is(503);
        assertThat(text(owner, "audit", audit, "state")).isEqualTo("RUNNING");
        everything().sql("UPDATE risk.audit SET state = 'REPORTED', reported_at = now() WHERE id = ?::uuid").param(audit).update();
        assertThat(owner.post("/api/risk/audits/" + audit + "/report", with("text", "Again")).status()).isEqualTo(409);
        assertThat(owner.post("/api/records/risk.finding", with("title", "Late", "auditId", audit, "kind", "MINOR")).status()).isEqualTo(422);
        assertThat(edit(owner, "finding", finding, "title", "All fine").status()).isEqualTo(422);
        assertThatThrownBy(() -> everything().sql("UPDATE risk.finding SET title = 'x' WHERE id = ?::uuid").param(finding).update()).hasMessageContaining("cannot be changed");
        // An action for a finding can still be planned afterwards.
        add(owner, "action", "title", "Write a plan", "kind", "CORRECT", "priority", "HIGH", "assigneeId", me(owner), "dueOn", today().plusDays(9), "findingId", finding);
        assertThat(owner.get("/api/risk/audits/" + audit).ok().body().get("findings").get(0).get("open").asInt()).isEqualTo(1);
    }

    @Test
    void drillsEquipmentExceptionsAndUse() {
        var owner = signUp("Safety");
        var staff = addMember(owner, "Staff");
        var today = java.time.LocalDate.now();
        var plan = Fill.add(owner, "risk.plan", Map.of("name", "Fire in the store", "kind", "FIRE", "steps", "Leave", "drillMonths", 6));
        assertThat(owner.get("/api/morning").ok().body().toString()).contains("Fire in the store");
        staff.get("/api/records/risk.plan/" + plan).ok();
        Fill.add(owner, "risk.drill", Map.of("planId", plan, "went", "PARTLY", "people", 9, "learned", "Unlock the back door"));
        assertThat(owner.get("/api/morning").ok().body().toString()).doesNotContain("Fire in the store");

        var other = staff.me().get("userId").asString();
        var helmet = Fill.add(owner, "risk.gear", Map.of("name", "Helmet", "personId", other, "givenOn", today.minusYears(2), "replaceOn", today));
        var mine = Fill.add(owner, "risk.gear", Map.of("name", "Boots", "personId", owner.me().get("userId").asString()));
        assertThat(owner.get("/api/morning").ok().body().toString()).contains("Helmet, ");
        staff.get("/api/records/risk.gear/" + helmet).ok();
        staff.get("/api/records/risk.gear/" + mine).is(404);

        var type = "/api/records/risk.exception/";
        var asked = Fill.add(staff, "risk.exception", Map.of("name", "Work without gloves", "why", "Small parts", "untilOn", today.plusDays(3)));
        assertThat(staff.post(type + asked + "/actions/allow").status()).isIn(403, 409);
        owner.post(type + asked + "/actions/allow").ok();
        owner.post(type + asked + "/actions/refuse").is(409);
        owner.post(type + Fill.add(owner, "risk.exception", Map.of("name", "My own", "why", "So", "untilOn", today)) + "/actions/allow").is(409);
        everything().sql("UPDATE risk.exception SET until_on = current_date - 2 WHERE id = ?::uuid").params(asked).update();
        owner.daily();
        assertThat(owner.get(type + asked).ok().body().get("record").get("values").get("state").asString()).isEqualTo("ENDED");

        owner.post("/api/records/risk.reading", Map.of("kind", "ELECTRICITY", "amount", 100, "unit", "kWh", "factor", 0.5)).is(422);
        Fill.add(owner, "risk.reading", Map.of("kind", "ELECTRICITY", "amount", 150, "unit", "kWh", "factor", 0.5, "source", "Power company"));
        Fill.add(owner, "risk.reading", Map.of("kind", "ELECTRICITY", "amount", 100, "unit", "kWh", "date", today.minusYears(1)));
        var row = owner.get("/api/reports/risk.use?from=" + today.minusDays(5) + "&to=" + today).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(Books.number(row.get(2))).isEqualByComparingTo("150");
        assertThat(Books.number(row.get(4))).isEqualByComparingTo("50");
        assertThat(Books.number(row.get(5))).isEqualByComparingTo("75");
    }

    @Test
    void privacyRequestsAndBreachesHaveTheirDays() {
        var owner = signUp("Privacy");
        var today = java.time.LocalDate.now(java.time.ZoneId.of(owner.me().get("company").get("timeZone").asString()));
        var ask = Fill.add(owner, "risk.data_request", Map.of("name", "Ann Asker", "kind", "SEE", "receivedOn", today.minusDays(25)));
        var path = "/api/records/risk.data_request/" + ask;
        assertThat(owner.get(path).ok().body().get("record").get("values").get("answerBy").asString()).isEqualTo(today.minusDays(25).plusMonths(1).toString());
        owner.post(path + "/actions/done").is(409);
        owner.put(path, Map.of("version", 1, "values", Map.of("answer", "Sent the file"))).ok();
        // Still nobody looked at who is asking.
        owner.post(path + "/actions/done").is(409);
        owner.put(path, Map.of("version", 2, "values", Map.of("sure", true))).ok();
        owner.post(path + "/actions/done").ok();
        owner.put(path, Map.of("version", 4, "values", Map.of("answer", "Something else"))).is(422);

        var noticed = java.time.OffsetDateTime.now().minusHours(80).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var breach = Fill.add(owner, "risk.breach", Map.of("name", "Lost laptop", "noticedAt", noticed.toString(), "what", "Left in a train"));
        var place = "/api/records/risk.breach/" + breach;
        assertThat(java.time.OffsetDateTime.parse(owner.get(place).ok().body().get("record").get("values").get("tellBy").asString()).toInstant()).isEqualTo(noticed.plusHours(72).toInstant());
        owner.post(place + "/actions/close").is(409);
        owner.put(place, Map.of("version", 1, "values", Map.of("harm", "HIGH", "measures", "Disk was wiped", "officeToldAt", noticed.plusHours(75).toString()))).ok();
        owner.post(place + "/actions/close").is(409);
        owner.put(place, Map.of("version", 2, "values", Map.of("lateWhy", "It was a holiday"))).ok();
        owner.post(place + "/actions/close").is(409);
        owner.put(place, Map.of("version", 3, "values", Map.of("peopleToldOn", today))).ok();
        owner.post(place + "/actions/close").ok();
        addMember(owner, "Staff").get(place).is(403);
    }

    @Test
    void oneProofCountsForSeveralRequirementsAndAuditsReachSuppliers() {
        var owner = company("Proofs");
        var one = add(owner, "requirement", "name", "Fire door", "source", "LAW", "state", "MET");
        var two = add(owner, "requirement", "name", "Buyer code", "source", "BUYER");
        owner.post("/api/records/risk.paper", with("name", "Twice", "requirements", List.of(with("requirementId", one), with("requirementId", one)))).is(422);
        add(owner, "paper", "name", "Fire certificate", "validUntil", today().plusDays(10), "requirements", List.of(with("requirementId", one), with("requirementId", two, "part", "Chapter 3")));
        var rows = owner.get("/api/reports/risk.proofs").ok().body().get("result").get("rows");
        assertThat(rows).hasSize(2);
        assertThat(rows.toString()).contains("Chapter 3").doesNotContain("No proof");
        assertThat(owner.post("/api/records/risk.audit", with("name", "Visit", "kind", "SUPPLIER", "startsOn", today())).is(422).body().toString()).contains("who this audit is with");
        var supplier = Fill.add(owner, "contacts.contact", Map.of("name", "Cloth mill", "kind", "ORGANISATION"));
        var audit = add(owner, "audit", "name", "Visit", "kind", "SUPPLIER", "contactId", supplier, "startsOn", today());
        assertThat(record(owner, "audit", audit).get("labels").toString()).contains("Cloth mill");
        assertThat(owner.get("/api/reports/risk.review?from=" + today().minusDays(30) + "&to=" + today()).ok().body().toString()).contains("Requirements that are met");
    }

    @Test
    void theAppFindsWhoApprovedTheirOwnWork() {
        var owner = company("Alone");
        // Written the way the record engine does it, so this test needs no other module.
        var id = add(owner, "requirement", "name", "Own rule", "source", "COMPANY");
        everything().sql("INSERT INTO platform.record_history (company_id, record_type, record_id, action, user_id) SELECT company_id, record_type, record_id, 'approved', user_id FROM platform.record_history WHERE record_id = ?::uuid AND action = 'created'").param(id).update();
        var path = "/api/reports/risk.same_person?from=" + today().minusDays(1) + "&to=" + today().plusDays(1);
        assertThat(owner.get(path).ok().body().get("result").get("rows").toString()).contains("Own rule").contains("approved");
        everything().sql("UPDATE platform.record_history SET user_id = NULL WHERE record_id = ?::uuid AND action = 'approved'").param(id).update();
        assertThat(owner.get(path).ok().body().get("result").get("rows")).isEmpty();
    }

    @Test
    void anAuditorSeesOnlyTheChosenProofUntilTheRoomCloses() {
        var owner = signUp("Audited");
        var shown = Fill.add(owner, "risk.requirement", Map.of("name", "Fire doors", "source", "LAW", "state", "MET"));
        var hidden = Fill.add(owner, "risk.requirement", Map.of("name", "Our plans", "source", "COMPANY", "state", "UNKNOWN"));
        owner.upload("/api/risk/proof/of/risk.requirement/" + shown, "doors.pdf", RiskFill.PDF).ok();
        owner.upload("/api/risk/proof/of/risk.requirement/" + hidden, "plans.pdf", RiskFill.PDF).ok();
        var email = newEmail();
        var room = Fill.add(owner, "risk.room", Map.of("name", "Yearly audit", "auditor", "Ann", "email", email, "endsOn", java.time.LocalDate.now().plusDays(3).toString(), "requirements", List.of(Map.of("requirementId", shown))));
        owner.post("/api/records/risk.room/" + room + "/actions/open").ok();
        var token = everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ?").param(email).query(String.class).single().replaceAll("(?s).*/auditor/([A-Za-z0-9_-]+).*", "$1");
        var address = "/api/open/auditor/" + token;
        var auditor = new Browser();
        var page = auditor.get(address).ok().body();
        assertThat(page.get("requirements")).hasSize(1);
        var file = page.get("requirements").get(0).get("files").get(0);
        assertThat(file.get("name").asString()).isEqualTo("doors.pdf");
        assertThat(auditor.download("GET", address + "/files/" + file.get("id").asString(), null).statusCode()).isEqualTo(200);
        var other = everything().sql("SELECT id::text FROM risk.proof WHERE record_id = ?::uuid").param(hidden).query(String.class).single();
        auditor.get(address + "/files/" + other).is(404);
        assertThat(owner.get("/api/risk/rooms/" + room + "/visits").ok().body()).hasSize(2);
        everything().sql("UPDATE risk.room SET ends_on = current_date - 2 WHERE id = ?::uuid").param(room).update();
        auditor.get(address).is(404);
        everything().sql("UPDATE risk.room SET ends_on = current_date + 2 WHERE id = ?::uuid").param(room).update();
        auditor.get(address).ok();
        owner.post("/api/records/risk.room/" + room + "/actions/close").ok();
        auditor.get(address).is(404);
        auditor.get("/api/open/auditor/abc").is(404);
    }
}
