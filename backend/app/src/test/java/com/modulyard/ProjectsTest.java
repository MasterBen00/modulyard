package com.modulyard;

import static com.modulyard.ProjectsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.records.RecordType;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class ProjectsTest extends IntegrationTest {

    @Autowired List<OpenDocument> openDocuments;
    @Autowired OpenLinks openLinks;
    @Autowired List<RecordType> types;
    @Autowired TransactionTemplate transaction;

    private static void same(JsonNode actual, Object expected) { assertThat(Books.number(actual)).isEqualByComparingTo(expected.toString()); }
    private static String text(JsonNode values, String field) { return values.get(field).asString(); }
    private static String message(Answer answer, int status) { return answer.is(status).body().toString(); }

    private static void settings(ProjectsDesk p, Object rate, Object cost, boolean approveOwn) {
        var values = new HashMap<String, Object>(Map.of("weekHours", 40, "approveOwn", approveOwn));
        values.put("rate", rate);
        values.put("costRate", cost);
        p.owner.put("/api/projects/settings", values).ok();
    }

    private static List<Integer> together(List<Callable<Answer>> work) throws Exception {
        var found = new ArrayList<Integer>();
        try (var people = Executors.newFixedThreadPool(work.size())) {
            for (var done : people.invokeAll(work)) found.add(done.get().status());
        }
        return found;
    }

    // ---- an hour is billed once

    @Test
    void anHourIsBilledOnceEvenWhenEveryoneBillsAtTheSameMoment() throws Exception {
        var p = new ProjectsDesk(signUp("Bill once"));
        settings(p, 100, 40, false);
        var project = p.project("Site", Map.of());
        for (int i = 1; i <= 5; i++) p.approved(p.owner, project, null, i, 2);
        var answers = together(java.util.Collections.nCopies(8, () -> p.bill(project)));
        assertThat(answers.stream().filter(s -> s == 200).count()).isEqualTo(1);
        assertThat(answers.stream().filter(s -> s != 200)).allMatch(s -> s == 409);
        assertThat(everything().sql("SELECT count(*) FROM projects.charge WHERE company_id = ? AND active").param(p.owner.companyId()).query(Integer.class).single()).isEqualTo(5);
        var invoices = p.find(p.owner, INVOICE, "state", "DRAFT");
        assertThat(invoices.size()).isEqualTo(1);
        same(invoices.get(0).get("values").get("net"), 1000);
        same(p.ready(project).get("amount"), 0);
        // The invoice is listed with the project, and the project with the invoice.
        assertThat(p.owner.get("/api/accounting/order-documents/projects.project/" + project).ok().body().size()).isEqualTo(1);
        assertThat(p.owner.get("/api/accounting/order-documents/accounting.invoice/" + invoices.get(0).get("id").asString()).ok().body().get(0).get("number").asString()).isEqualTo("Site");
    }

    @Test
    void anArchivedDraftFreesItsHoursAndCannotBillThemAfterwards() {
        var p = new ProjectsDesk(signUp("Archived draft"));
        new Books(p.owner);
        settings(p, 100, 40, false);
        var project = p.project("Site", Map.of());
        p.approved(p.owner, project, null, 1, 3);
        var first = p.billed(project);
        p.bill(project).is(409);
        p.owner.post("/api/records/" + INVOICE + "/" + first + "/archive").ok();
        same(p.ready(project).get("amount"), 300);
        // Brought back before anyone else billed, it still holds its hours.
        p.owner.post("/api/records/" + INVOICE + "/" + first + "/restore").ok();
        p.bill(project).is(409);
        p.owner.post("/api/records/" + INVOICE + "/" + first + "/archive").ok();
        var second = p.billed(project);
        p.owner.post("/api/records/" + INVOICE + "/" + first + "/restore").ok();
        assertThat(message(p.act(INVOICE, first, "post"), 409)).contains("was billed or corrected elsewhere");
        p.act(INVOICE, second, "post").ok();
        assertThat(message(p.act(INVOICE, first, "post"), 409)).contains("was billed or corrected elsewhere");
        same(p.money(project).get("income"), 300);
    }

    @Test
    void aLineTakenOffADraftFreesOnlyItsOwnHours() {
        var p = new ProjectsDesk(signUp("Taken off"));
        settings(p, 100, 40, false);
        var project = p.project("Site", Map.of());
        var a = p.task(project, "Walls", Map.of());
        var b = p.task(project, "Floor", Map.of());
        p.approved(p.owner, project, a, 1, 3);
        p.approved(p.owner, project, b, 2, 5);
        var invoice = p.owner.post("/api/projects/" + project + "/bill", Map.of("by", "TASK")).ok().body().get("id").asString();
        var lines = p.get(INVOICE, invoice).get("lines");
        assertThat(lines.size()).isEqualTo(2);
        var floor = lines.get(0).get("description").asString().contains("Floor") ? lines.get(0) : lines.get(1);
        p.change(INVOICE, invoice, Map.of("lines", List.of(Map.of("id", floor.get("id").asString(), "description", "Floor", "quantity", 5, "price", 100)))).ok();
        same(p.ready(project).get("amount"), 300);
        p.billed(project);
        p.bill(project).is(409);
    }

    @Test
    void aCreditNoteForTheWholeLineFreesItsHoursAndAPartDoesNot() {
        var p = new ProjectsDesk(signUp("Credit"));
        new Books(p.owner);
        settings(p, 100, 40, false);
        var project = p.project("Site", Map.of());
        var hour = p.approved(p.owner, project, null, 1, 4);
        var invoice = p.billed(project);
        p.act(INVOICE, invoice, "post").ok();

        p.act(INVOICE, invoice, "credit").ok();
        var part = p.find(p.owner, INVOICE, "state", "DRAFT").get(0).get("id").asString();
        var line = p.get(INVOICE, part).get("lines").get(0);
        p.change(INVOICE, part, Map.of("lines", List.of(Map.of("id", line.get("id").asString(), "description", "One hour", "quantity", 1, "price", 100, "costCentreId", text(line, "costCentreId"))))).ok();
        p.act(INVOICE, part, "post").ok();
        p.bill(project).is(409);
        same(p.money(project).get("income"), 300);
        p.owner.post("/api/projects/time/" + hour + "/correct", Map.of("hours", 3)).is(409);

        p.act(INVOICE, invoice, "credit").ok();
        var rest = p.find(p.owner, INVOICE, "state", "DRAFT").get(0).get("id").asString();
        line = p.get(INVOICE, rest).get("lines").get(0);
        p.change(INVOICE, rest, Map.of("lines", List.of(Map.of("id", line.get("id").asString(), "description", "The rest", "quantity", 3, "price", 100, "costCentreId", text(line, "costCentreId"))))).ok();
        p.act(INVOICE, rest, "post").ok();
        same(p.money(project).get("income"), 0);
        same(p.ready(project).get("amount"), 400);
        p.act(INVOICE, p.billed(project), "post").ok();
        same(p.money(project).get("income"), 400);
        new ArrayList<>(List.of("trial_balance?on=2099-12-31")).forEach(r -> assertThat(p.owner.get("/api/reports/accounting." + r).ok().body().get("result").get("problem").isNull()).isTrue());
    }

    @Test
    void fixedPricesAndMilestonesAreNeverBilledTwiceEither() throws Exception {
        var p = new ProjectsDesk(signUp("Fixed"));
        var fixed = p.project("Fixed", Map.of("billing", "FIXED", "price", 1000));
        p.owner.post("/api/projects/" + fixed + "/bill", Map.of("amount", 400)).ok();
        assertThat(message(p.owner.post("/api/projects/" + fixed + "/bill", Map.of("amount", 600.01)), 422)).contains("Only 600.00 of the price is left");
        var answers = together(java.util.Collections.nCopies(4, () -> p.owner.post("/api/projects/" + fixed + "/bill", Map.of("amount", 400))));
        assertThat(answers.stream().filter(s -> s == 200).count()).isEqualTo(1);
        same(p.ready(fixed).get("left"), 200);
        p.billed(fixed);
        p.bill(fixed).is(409);

        var steps = p.project("Steps", Map.of("billing", "MILESTONE"));
        var one = p.task(steps, "Plan agreed", Map.of("milestone", true, "amount", 300, "state", "DONE"));
        var two = p.task(steps, "Opened", Map.of("milestone", true, "amount", 700));
        p.owner.post("/api/projects/" + steps + "/bill", Map.of("milestones", List.of(two))).is(409);
        answers = together(java.util.Collections.nCopies(4, () -> p.owner.post("/api/projects/" + steps + "/bill", Map.of("milestones", List.of(one)))));
        assertThat(answers.stream().filter(s -> s == 200).count()).isEqualTo(1);
        assertThat(answers).allMatch(s -> s == 200 || s == 409);
        assertThat(message(p.change(TASK, one, Map.of("amount", 500)), 422)).contains("This milestone is on a draft invoice");
        p.owner.post("/api/records/" + TASK + "/" + one + "/archive").is(409);
        assertThat(p.ready(steps).get("milestones").size()).isEqualTo(1);
        // An amount needs a milestone, and a project without billing makes no invoice.
        p.owner.post("/api/records/" + TASK, Map.of("name", "Small job", "projectId", steps, "amount", 5)).is(422);
        p.bill(p.project("Ours", Map.of("billing", "NONE"))).is(422);
    }

    // ---- approved time and rates

    @Test
    void approvedTimeChangesOnlyThroughACorrection() {
        var p = new ProjectsDesk(signUp("Correct"));
        new Books(p.owner);
        settings(p, 100, 40, false);
        var staff = addMember(p.owner, "Staff");
        var project = p.project("Site", Map.of());
        var entry = p.approved(staff, project, null, 1, 8);
        assertThat(message(change(staff, TIME, entry, Map.of("hours", 6)), 422)).contains("only changes through a correction");
        p.change(TIME, entry, Map.of("hours", 6)).is(422);
        p.owner.post("/api/records/" + TIME + "/" + entry + "/archive").is(409);
        p.act(TIME, entry, "back").is(409);

        settings(p, 500, 90, false);
        var correction = staff.post("/api/projects/time/" + entry + "/correct", Map.of("hours", 6, "note", "Two hours were a mistake")).ok().body().get("id").asString();
        staff.post("/api/projects/time/" + entry + "/correct", Map.of("hours", 5)).is(409);
        assertThat(text(p.get(TIME, entry), "state")).isEqualTo("APPROVED");
        same(p.money(project).get("hours"), 8);
        same(p.money(project).get("waitingHours"), 0);
        act(staff, TIME, correction, "approve").is(403);
        p.act(TIME, correction, "approve").ok();
        assertThat(text(p.get(TIME, entry), "state")).isEqualTo("CORRECTED");
        same(p.get(TIME, entry).get("hours"), 8);
        same(p.money(project).get("hours"), 6);
        // The same work keeps the price that was agreed.
        same(p.get(TIME, correction).get("rate"), 100);
        same(p.get(TIME, correction).get("costRate"), 40);
        same(p.ready(project).get("amount"), 600);

        // Nothing at all was worked, also when the project is closed by now.
        p.change(PROJECT, project, Map.of("state", "DONE")).ok();
        var none = p.owner.post("/api/projects/time/" + correction + "/correct", Map.of("hours", 0)).ok().body().get("id").asString();
        p.act(TIME, none, "approve").ok();
        same(p.money(project).get("hours"), 0);
        same(p.ready(project).get("amount"), 0);
        staff.post("/api/records/" + TIME, time(project, null, 2, 1)).is(422);
    }

    @Test
    void billedTimeNeedsItsInvoiceCreditedFirst() throws Exception {
        var p = new ProjectsDesk(signUp("Billed and corrected"));
        new Books(p.owner);
        settings(p, 100, 40, false);
        for (int round = 0; round < 5; round++) {
            var project = p.project("Site " + round, Map.of());
            var entry = p.approved(p.owner, project, null, 1, 2);
            var correction = p.owner.post("/api/projects/time/" + entry + "/correct", Map.of("hours", 1)).ok().body().get("id").asString();
            // Whoever comes first wins: the invoice has two hours, or the correction counts and it has one.
            var answers = together(List.of(() -> p.bill(project), () -> p.act(TIME, correction, "approve")));
            assertThat(answers).allMatch(s -> s == 200 || s == 409);
            boolean corrected = text(p.get(TIME, entry), "state").equals("CORRECTED");
            if (answers.get(0) == 409) p.billed(project);
            var billed = everything().sql("SELECT coalesce(sum(l.quantity), 0) FROM accounting.invoice_line l WHERE l.description LIKE ?").param("Site " + round + ":%").query(java.math.BigDecimal.class).single();
            assertThat(billed).isEqualByComparingTo(corrected ? "1" : "2");
        }
    }

    @Test
    void aRestoredDraftCannotBillHoursThatWereCorrectedMeanwhile() {
        var p = new ProjectsDesk(signUp("Restored"));
        new Books(p.owner);
        settings(p, 100, 40, false);
        var project = p.project("Site", Map.of());
        var entry = p.approved(p.owner, project, null, 1, 2);
        var invoice = p.billed(project);
        p.owner.post("/api/projects/time/" + entry + "/correct", Map.of("hours", 1)).is(409);
        p.owner.post("/api/records/" + INVOICE + "/" + invoice + "/archive").ok();
        p.act(TIME, p.owner.post("/api/projects/time/" + entry + "/correct", Map.of("hours", 1)).ok().body().get("id").asString(), "approve").ok();
        p.owner.post("/api/records/" + INVOICE + "/" + invoice + "/restore").ok();
        p.act(INVOICE, invoice, "post").is(409);
        same(p.ready(project).get("amount"), 100);
    }

    @Test
    void theMostExactRateCountsAndLaterChangesDoNotReachBack() {
        var p = new ProjectsDesk(signUp("Rates"));
        var staff = addMember(p.owner, "Staff");
        var role = Fill.add(p.owner, "projects.role", Map.of("name", "Designer"));
        var project = p.project("Site", Map.of("members", List.of(Map.of("userId", id(staff), "roleId", role))));
        var task = p.task(project, "Logo", Map.of());
        // Without any price the hour cannot be billed later, so it is asked for now.
        var first = p.sent(staff, project, task, 1, 1);
        assertThat(message(p.act(TIME, first, "approve"), 422)).contains("There is no price per hour for Staff person on Site");
        settings(p, 100, 40, false);
        p.act(TIME, first, "approve").ok();
        var entries = new HashMap<String, Object[]>();
        entries.put(first, new Object[] {100, 40, "Company rate"});
        var steps = List.<Map<String, Object>>of(Map.of("roleId", role, "rate", 120, "costRate", 50), Map.of("userId", id(staff), "rate", 80), Map.of("projectId", project, "rate", 150),
                Map.of("projectId", project, "roleId", role, "rate", 155), Map.of("projectId", project, "userId", id(staff), "rate", 160), Map.of("taskId", task, "rate", 200, "costRate", 60));
        var costs = List.of(50, 50, 50, 50, 50, 60);
        for (int i = 0; i < steps.size(); i++) {
            Fill.add(p.owner, RATE, steps.get(i));
            var entry = p.approved(staff, project, task, 2 + i, 1);
            entries.put(entry, new Object[] {steps.get(i).get("rate"), costs.get(i), null});
        }
        // A rate for other days does not count.
        Fill.add(p.owner, RATE, Map.of("taskId", task, "rate", 999, "startsOn", day(-1)));
        entries.put(p.approved(staff, project, task, 9, 1), new Object[] {200, 60, "Logo, Site"});
        for (var rate : p.owner.post("/api/records/" + RATE + "/find", Map.of("filters", List.of())).ok().body().get("rows")) p.change(RATE, rate.get("id").asString(), Map.of("rate", 1, "costRate", 1)).ok();
        settings(p, 1, 1, false);
        entries.forEach((entry, wanted) -> {
            var stored = p.get(TIME, entry);
            same(stored.get("rate"), wanted[0]);
            same(stored.get("costRate"), wanted[1]);
            if (wanted[2] != null) assertThat(text(stored, "rateFrom")).isEqualTo(wanted[2]);
        });
        p.owner.post("/api/records/" + RATE, Map.of("rate", 5)).is(422);
    }

    // ---- tasks

    @Test
    void tasksNeverWaitForEachOtherInACircle() throws Exception {
        var p = new ProjectsDesk(signUp("Circle"));
        var project = p.project("Site", Map.of());
        String a = p.task(project, "A", Map.of()), b = p.task(project, "B", Map.of()), c = p.task(project, "C", Map.of());
        p.waits(b, a).ok();
        p.waits(c, b).ok();
        assertThat(message(p.waits(a, c), 422)).contains("This would make a circle");
        assertThat(message(p.waits(a, a), 422)).contains("This would make a circle");
        p.waits(c, b, b).is(422);
        p.change(TASK, b, Map.of("partOfId", a)).ok();
        assertThat(message(p.change(TASK, a, Map.of("partOfId", b)), 422)).contains("This would make a circle");
        p.waits(a, p.task(p.project("Other", Map.of()), "Elsewhere", Map.of())).is(422);
        p.change(TASK, a, Map.of("projectId", p.project("Third", Map.of()))).is(422);

        // Two people each make half of a circle at the same moment.
        for (int i = 0; i < 12; i++) {
            String x = p.task(project, "X" + i, Map.of()), y = p.task(project, "Y" + i, Map.of());
            var answers = together(List.of(() -> p.waits(x, y), () -> p.waits(y, x)));
            assertThat(answers).allMatch(s -> s == 200 || s == 409 || s == 422);
            assertThat(answers.stream().filter(s -> s == 200).count()).isLessThanOrEqualTo(1);
        }
        assertThat(everything().sql("SELECT count(*) FROM projects.task_wait m JOIN projects.task_wait n ON n.parent_id = m.task_id AND n.task_id = m.parent_id").query(Integer.class).single()).isZero();

        assertThat(message(p.change(TASK, b, Map.of("state", "DONE")), 422)).contains("Finish \\\"A\\\" first");
        p.change(TASK, a, Map.of("state", "DONE")).ok();
        p.change(TASK, b, Map.of("state", "DONE")).ok();
        assertThat(p.get(TASK, b).get("doneOn").isNull()).isFalse();
    }

    @Test
    void aRepeatingTaskMakesTheNextOneOnce() {
        var p = new ProjectsDesk(signUp("Repeat"));
        var project = p.project("Site", Map.of());
        p.owner.post("/api/records/" + TASK, Map.of("name", "Report", "projectId", project, "repeats", "WEEKLY")).is(422);
        var task = p.task(project, "Report", Map.of("repeats", "WEEKLY", "every", 2, "startsOn", day(-3), "dueOn", day(-5), "people", List.of(Map.of("userId", p.me)), "checklist", List.of(Map.of("text", "Send it", "done", true))));
        p.change(TASK, task, Map.of("state", "DONE")).ok();
        var next = text(p.get(TASK, task), "nextId");
        var made = p.get(TASK, next);
        assertThat(text(made, "dueOn")).isEqualTo(day(-5).plusWeeks(2).toString());
        assertThat(text(made, "startsOn")).isEqualTo(day(-3).plusWeeks(2).toString());
        assertThat(text(made, "state")).isEqualTo("TODO");
        assertThat(made.get("checklist").get(0).get("done").asBoolean()).isFalse();
        p.change(TASK, task, Map.of("state", "DOING")).ok();
        p.change(TASK, task, Map.of("state", "DONE")).ok();
        assertThat(p.find(p.owner, TASK, "projectId", project).size()).isEqualTo(2);
        p.change(TASK, next, Map.of("repeatUntil", day(-20))).ok();
        p.change(TASK, next, Map.of("state", "DONE")).ok();
        assertThat(p.get(TASK, next).get("nextId").isNull()).isTrue();
    }

    @Test
    void aTemplateMakesTheTasksWithTheirDatesAndOrder() {
        var p = new ProjectsDesk(signUp("Template"));
        p.owner.post("/api/records/projects.template", Map.of("name", "Wrong", "lines", List.of(Map.of("name", "One", "waitsFor", 1)))).is(422);
        var template = Fill.add(p.owner, "projects.template", Map.of("name", "Website", "billing", "FIXED", "budgetHours", 30, "lines", List.of(Map.of("name", "Design", "days", 3, "plannedHours", 12),
                Map.of("name", "Sketch", "partOf", 1), Map.of("name", "Live", "startDay", 5, "waitsFor", 1, "milestone", true))));
        var project = p.project("Shop", Map.of("templateId", template, "startsOn", "2026-03-02"));
        same(p.get(PROJECT, project).get("budgetHours"), 30);
        assertThat(text(p.get(PROJECT, project), "billing")).isEqualTo("FIXED");
        var bars = p.owner.get("/api/projects/" + project + "/timeline").ok().body().get("tasks");
        assertThat(bars.size()).isEqualTo(3);
        var live = bars.get(2);
        assertThat(text(live, "name")).isEqualTo("Live");
        assertThat(text(live, "startsOn")).isEqualTo("2026-03-07");
        assertThat(live.get("waitsFor").get(0).asString()).isEqualTo(bars.valueStream().filter(b -> text(b, "name").equals("Design")).findFirst().orElseThrow().get("id").asString());
        p.act(PROJECT, project, "template").ok();
        var copy = p.get("projects.template", p.find(p.owner, "projects.template", "name", "Shop").get(0).get("id").asString()).get("lines");
        assertThat(copy.size()).isEqualTo(3);
        assertThat(copy.get(2).get("startDay").asInt()).isEqualTo(5);
        assertThat(copy.get(2).get("waitsFor").asInt()).isEqualTo(copy.get(0).get("name").asString().equals("Design") ? 1 : 2);
    }

    // ---- who may do what

    @Test
    void peopleSeeTheirOwnTimeAndNoMoney() {
        var p = new ProjectsDesk(signUp("Own time"));
        settings(p, 100, 40, false);
        Browser one = addMember(p.owner, "Staff"), two = addMember(p.owner, "Staff");
        var project = p.project("Site", Map.of("price", 5000, "budget", 900));
        var entry = p.approved(one, project, null, 1, 3);
        two.get("/api/records/" + TIME + "/" + entry).is(404);
        assertThat(two.post("/api/records/" + TIME + "/find", Map.of("filters", List.of())).ok().body().get("total").asInt()).isZero();
        two.post("/api/projects/time/" + entry + "/correct", Map.of("hours", 1)).is(404);
        var mine = one.get("/api/records/" + TIME + "/" + entry).ok().body().get("record").get("values");
        for (var hidden : List.of("rate", "rateFrom", "costRate", "costFrom")) assertThat(mine.has(hidden)).as(hidden).isFalse();
        var seen = one.get("/api/records/" + PROJECT + "/" + project).ok().body().get("record").get("values");
        for (var hidden : List.of("price", "budget")) assertThat(seen.has(hidden)).as(hidden).isFalse();
        // Nobody can enter or move time for somebody else.
        one.post("/api/records/" + TIME, with(time(project, null, 1, 1), "userId", id(two))).is(422);
        var draft = Fill.add(one, TIME, with(time(project, null, 2, 1), "ownerId", id(two)));
        assertThat(two.post("/api/records/" + TIME + "/find", Map.of("filters", List.of())).ok().body().get("total").asInt()).isZero();
        change(one, TIME, draft, Map.of("userId", id(two))).is(422);
        // The person who approves can.
        var given = Fill.add(p.owner, TIME, with(time(project, null, 1, 1), "userId", id(two)));
        two.get("/api/records/" + TIME + "/" + given).ok();
    }

    private static Map<String, Object> with(Map<String, Object> values, String name, Object value) {
        values.put(name, value);
        return values;
    }

    @Test
    void everyActionNeedsItsPermission() {
        var p = new ProjectsDesk(signUp("Permissions"));
        settings(p, 100, 40, false);
        var staff = addMember(p.owner, "Staff");
        var project = p.project("Site", Map.of());
        var sent = p.sent(p.owner, project, null, 1, 1);
        staff.get("/api/projects/" + project + "/money").is(403);
        staff.get("/api/projects/" + project + "/bill").is(403);
        staff.post("/api/projects/" + project + "/bill", Map.of()).is(403);
        staff.get("/api/projects/settings").is(403);
        staff.put("/api/projects/settings", Map.of("weekHours", 1)).is(403);
        staff.post("/api/projects/time/approve", Map.of("ids", List.of(sent))).is(403);
        staff.post("/api/projects/time/return", Map.of("ids", List.of(sent))).is(403);
        staff.post("/api/records/" + RATE + "/find", Map.of("filters", List.of())).is(403);
        staff.post("/api/records/" + RATE, Map.of("projectId", project, "rate", 1)).is(403);
        staff.post("/api/records/" + PROJECT, Map.of("name", "Mine")).is(403);
        for (var report : List.of("workload?", "late?", "hours?", "profit?", "profit_detail?project=" + project)) staff.get("/api/reports/projects." + report).is(403);

        p.owner.post("/api/roles", Map.of("name", "Reader", "permissions", Map.of("projects.project.view", "ALL", "projects.task.view", "ALL"))).ok();
        var reader = addMember(p.owner, "Reader");
        reader.get("/api/projects/week?from=" + day(3)).is(403);
        reader.put("/api/projects/week", Map.of("date", day(1), "project", project, "hours", 1)).is(403);
        reader.post("/api/projects/week/send", Map.of("from", day(3))).is(403);
        reader.get("/api/projects/timer").is(403);
        reader.post("/api/projects/timer", Map.of("projectId", project)).is(403);
        reader.post("/api/records/" + TIME, time(project, null, 1, 1)).is(403);
        reader.post("/api/records/" + TASK, Map.of("name", "T", "projectId", project)).is(403);
        reader.get("/api/projects/" + project + "/timeline").ok();
        var none = addMember(p.owner, role(p.owner, "Nothing", Map.of("contacts.contact.view", "ALL")));
        none.get("/api/projects/" + project + "/timeline").is(403);
        // Another company does not find any of it.
        var stranger = signUp("Stranger");
        for (var path : List.of("money", "bill", "timeline")) stranger.get("/api/projects/" + project + "/" + path).is(404);
        stranger.post("/api/projects/" + project + "/bill", Map.of()).is(404);
        stranger.post("/api/projects/timer", Map.of("projectId", project)).is(404);
        stranger.post("/api/projects/time/" + sent + "/correct", Map.of("hours", 1)).is(404);
    }

    private static String role(Browser owner, String name, Map<String, Object> permissions) {
        owner.post("/api/roles", Map.of("name", name, "permissions", permissions)).ok();
        return name;
    }

    @Test
    void nobodyApprovesTheirOwnTimeUnlessTheCompanyAllowsIt() {
        var p = new ProjectsDesk(signUp("Own approval"));
        settings(p, 100, 40, false);
        Browser one = addMember(p.owner, "Manager"), two = addMember(p.owner, "Manager");
        var project = p.project("Site", Map.of());
        var entry = p.sent(one, project, null, 1, 1);
        assertThat(message(act(one, TIME, entry, "approve"), 403)).contains("Someone else has to approve your time");
        one.post("/api/projects/time/approve", Map.of("ids", List.of(entry))).is(403);
        two.post("/api/projects/time/return", Map.of("ids", List.of(entry), "reason", "Which room?")).ok();
        assertThat(one.get("/api/notifications").body().toString()).contains("Which room?");
        act(one, TIME, entry, "send").ok();
        two.post("/api/projects/time/approve", Map.of("ids", List.of(entry))).ok();
        two.post("/api/projects/time/approve", Map.of("ids", List.of(entry))).is(409);
        settings(p, 100, 40, true);
        act(one, TIME, p.sent(one, project, null, 2, 1), "approve").ok();
    }

    @Test
    void onlyMembersEnterTimeAndPeopleOnATaskSayHowFarItIs() {
        var p = new ProjectsDesk(signUp("Members"));
        Browser in = addMember(p.owner, "Staff"), out = addMember(p.owner, "Staff");
        var project = p.project("Site", Map.of("members", List.of(Map.of("userId", id(in)))));
        var task = p.task(project, "Paint", Map.of("people", List.of(Map.of("userId", id(in))), "checklist", List.of(Map.of("text", "Walls"), Map.of("text", "Doors"))));
        Fill.add(in, TIME, time(project, task, 1, 2));
        assertThat(message(out.post("/api/records/" + TIME, time(project, task, 1, 2)), 422)).contains("You are not a member");
        out.post("/api/projects/timer", Map.of("projectId", project)).is(422);
        assertThat(in.get("/api/notifications").body().toString()).contains("You are on the task");
        var one = p.one(TASK, task);
        var walls = one.get("values").get("checklist").get(0).get("id").asString();
        var progress = Map.of("version", one.get("version").asInt(), "state", "DOING", "done", List.of(walls));
        out.put("/api/projects/tasks/" + task, progress).is(404);
        in.put("/api/projects/tasks/" + task, progress).ok();
        in.put("/api/projects/tasks/" + task, progress).is(409);
        assertThat(text(p.get(TASK, task), "state")).isEqualTo("DOING");
        assertThat(p.get(TASK, task).get("checklist").get(0).get("done").asBoolean()).isTrue();
        assertThat(p.get(TASK, task).get("checklist").get(1).get("done").asBoolean()).isFalse();
    }

    @Test
    void clientsSeeNothingThatIsNotShared() {
        var p = new ProjectsDesk(signUp("Clients"));
        var project = p.project("Site", Map.of());
        assertThat(openDocuments).noneMatch(d -> d.type().startsWith("projects."));
        // Even a secret address made by mistake opens nothing.
        try (var ignored = Actor.enter(Actor.system(p.owner.companyId()))) {
            var token = transaction.execute(s -> openLinks.make(PROJECT, UUID.fromString(project), java.time.Duration.ofDays(1)));
            new Browser().get("/api/open/" + token.substring(token.lastIndexOf('/') + 1).replaceAll(".*#", "")).is(404);
        }
        // What we print for them has no costs, rates or budgets on it.
        for (var type : types) if (type.key().startsWith("projects.") && !type.key().equals(RATE)) for (var field : type.fields()) if (field.viewPermission() != null) assertThat(type.printed(field.name())).as(type.key() + "." + field.name()).isFalse();
    }

    // ---- the week and the timer

    @Test
    void theWeekSheetAndTheTimerMakeOrdinaryEntries() throws Exception {
        var p = new ProjectsDesk(signUp("Week"));
        settings(p, 100, 40, false);
        var staff = addMember(p.owner, "Staff");
        var project = p.project("Site", Map.of());
        var monday = LocalDate.now().minusWeeks(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var tuesday = new HashMap<String, Object>(Map.of("date", monday.plusDays(1), "project", project, "hours", "7.25"));
        // Two windows at once still make one entry.
        assertThat(together(java.util.Collections.nCopies(4, () -> staff.put("/api/projects/week", tuesday)))).containsOnly(200);
        var week = staff.get("/api/projects/week?from=" + monday).ok().body();
        assertThat(week.get("lines").size()).isEqualTo(1);
        same(week.get("lines").get(0).get("days").get(1).get("hours"), "7.25");
        assertThat(staff.post("/api/records/" + TIME + "/find", Map.of("filters", List.of())).ok().body().get("total").asInt()).isEqualTo(1);
        staff.put("/api/projects/week", with(tuesday, "hours", 0)).ok();
        assertThat(staff.get("/api/projects/week?from=" + monday).ok().body().get("lines").size()).isZero();
        staff.put("/api/projects/week", with(tuesday, "hours", 25)).is(422);
        staff.put("/api/projects/week", with(tuesday, "hours", "1.234")).is(422);
        staff.put("/api/projects/week", with(tuesday, "hours", 20)).ok();
        assertThat(message(staff.post("/api/records/" + TIME, with(time(project, null, 1, 5), "date", monday.plusDays(1))), 422)).contains("more than 24 hours");
        staff.put("/api/projects/week", Map.of("date", LocalDate.now().plusDays(3), "project", project, "hours", 1)).is(422);
        assertThat(staff.post("/api/projects/week/send", Map.of("from", monday)).ok().body().get("count").asInt()).isEqualTo(1);
        staff.post("/api/projects/week/send", Map.of("from", monday)).is(422);
        staff.put("/api/projects/week", with(tuesday, "hours", 3)).is(409);
        assertThat(p.owner.get("/api/notifications").body().toString()).contains("sent the week of");
        assertThat(staff.get("/api/projects/week?from=" + monday.plusWeeks(1)).ok().body().get("before").size()).isEqualTo(1);

        staff.post("/api/projects/timer/stop", Map.of()).is(409);
        staff.post("/api/projects/timer", Map.of("projectId", project, "note", "Call")).ok();
        staff.post("/api/projects/timer", Map.of("projectId", project)).is(409);
        everything().sql("UPDATE projects.timer SET started_at = started_at - interval '90 minutes' WHERE company_id = ?").param(p.owner.companyId()).update();
        var entry = p.get(TIME, staff.post("/api/projects/timer/stop", Map.of()).ok().body().get("id").asString());
        same(entry.get("hours"), "1.5");
        assertThat(text(entry, "note")).isEqualTo("Call");
        staff.post("/api/projects/timer", Map.of("projectId", project)).ok();
        everything().sql("UPDATE projects.timer SET started_at = started_at - interval '3 days' WHERE company_id = ?").param(p.owner.companyId()).update();
        assertThat(message(staff.post("/api/projects/timer/stop", Map.of()), 422)).contains("Enter the hours you really worked");
        assertThat(staff.get("/api/projects/timer").ok().body().get("timer").isNull()).isFalse();
        staff.post("/api/projects/timer/stop", Map.of("hours", 4)).ok();
        assertThat(staff.get("/api/projects/timer").ok().body().get("timer").isNull()).isTrue();
    }

    // ---- profit

    @Test
    void profitOpensToEachHourCostAndInvoiceAndAddsUp() {
        var owner = signUp("Profit");
        var p = new ProjectsDesk(owner);
        var books = new Books(owner);
        settings(p, 100, 40, false);
        var staff = addMember(owner, "Staff");
        var project = p.project("Site", Map.of("budget", 1000));
        var other = p.project("Quiet", Map.of());
        var task = p.task(project, "Build", Map.of("plannedHours", 10));
        p.approved(staff, project, task, 1, "3.5");
        p.approved(staff, project, task, 2, "2.25");
        var free = Fill.add(staff, TIME, with(time(project, task, 3, 1), "notBillable", true));
        act(staff, TIME, free, "send").ok();
        p.act(TIME, free, "approve").ok();
        p.sent(staff, project, task, 4, 2);
        var label = text(p.get(PROJECT, project), "costCentreId");
        var invoice = p.billed(project);
        same(p.money(project).get("income"), 0);
        p.act(INVOICE, invoice, "post").ok();
        var cash = books.post("accounting.cash_entry", Map.of("direction", "SPENT", "date", day(2), "bankId", books.account("1000"), "accountId", books.account("6200"), "description", "Paint", "amount", 120, "costCentreId", label));
        var supplier = Fill.add(owner, "contacts.contact", Map.of("name", "Wood works", "kind", "ORGANISATION", "supplier", true));
        books.post("accounting.bill", Map.of("contactId", supplier, "date", day(3), "reference", "W-1", "lines", List.of(Map.of("description", "Wood", "quantity", 1, "price", 200, "costCentreId", label), Map.of("description", "For the office", "quantity", 1, "price", 77))));

        // By hand: 3.5 + 2.25 = 5.75 billable hours at 100 are 575. With the free hour, 6.75 hours cost 40 each, 270.
        // Paint 120 and wood 200 make 320. So 575 - 270 - 320 = -15, and 590 of the budget of 1,000 is used.
        // Of 10 planned hours, 6.75 are worked and 2 wait, so 1.25 are left: 50 more, and 640 in the end.
        var f = p.money(project);
        same(f.get("income"), 575);
        same(f.get("hoursCost"), 270);
        same(f.get("otherCosts"), 320);
        same(f.get("profit"), -15);
        same(f.get("margin"), "-2.6");
        same(f.get("budgetUsed"), 59);
        same(f.get("waitingHours"), 2);
        same(f.get("toFinishHours"), "1.25");
        same(f.get("toFinish"), 50);
        same(f.get("expectedCost"), 640);

        var detail = owner.get("/api/reports/projects.profit_detail?project=" + project).ok().body().get("result");
        same(row(detail, "Profit").get("values").get(8), -15);
        var sum = java.math.BigDecimal.ZERO;
        int hours = 0;
        for (var r : detail.get("rows")) if (text(r, "look").equals("NORMAL")) {
            sum = sum.add(Books.number(r.get("values").get(8)));
            assertThat(r.get("link").asString()).startsWith("/r/");
            if (r.get("link").asString().contains(TIME)) {
                hours++;
                assertThat(r.get("values").get(6).asString()).contains("Company rate");
                if (!r.get("values").get(6).asString().contains("Not billable")) assertThat(r.get("values").get(7).asString()).startsWith("INV-");
            }
        }
        assertThat(sum).isEqualByComparingTo("-15");
        assertThat(hours).isEqualTo(3);
        var all = owner.get("/api/reports/projects.profit").ok().body().get("result");
        same(row(all, "Site").get("values").get(5), -15);
        same(row(all, "Quiet").get("values").get(5), 0);
        same(p.money(other).get("profit"), 0);

        books.act("accounting.cash_entry", cash, "reverse").ok();
        same(p.money(project).get("otherCosts"), 200);
        same(p.money(project).get("profit"), 105);
        var worked = owner.get("/api/reports/projects.hours?from=" + day(10) + "&to=" + day(0)).ok().body().get("result");
        same(row(worked, "Total").get("values").get(1), "8.75");
        same(row(worked, "Total").get("values").get(3), 1);
        same(row(worked, "Total").get("values").get(5), 2);
        books.check();
    }

    private static JsonNode row(JsonNode report, String name) {
        for (var r : report.get("rows")) if (r.get("values").get(0) != null && r.get("values").get(0).asString("").equals(name) && r.get("values").size() > 1) return r;
        throw new AssertionError("No row " + name + " in " + report);
    }

    @Test
    void workloadAndLateTasksCountOpenWork() {
        var p = new ProjectsDesk(signUp("Workload"));
        var staff = addMember(p.owner, "Staff");
        var project = p.project("Site", Map.of());
        var people = List.of(Map.of("userId", id(staff)), Map.of("userId", p.me));
        var late = p.task(project, "Old", Map.of("dueOn", day(3), "plannedHours", 12, "people", people));
        p.task(project, "Finished", Map.of("dueOn", day(3), "plannedHours", 50, "people", people, "state", "DONE"));
        p.task(project, "Soon", Map.of("dueOn", day(-3), "plannedHours", 5, "people", List.of(Map.of("userId", id(staff)))));
        Fill.add(staff, TIME, time(project, late, 1, 2));
        var load = p.owner.get("/api/reports/projects.workload").ok().body().get("result");
        // Ten hours are left of the old task, five for each. The staff person also has the new one.
        same(row(load, "Staff person").get("values").get(3), 10);
        same(row(load, "Staff person").get("values").get(2), 1);
        same(row(load, "Owner of Workload").get("values").get(3), 5);
        var found = p.owner.get("/api/reports/projects.late?person=" + id(staff)).ok().body().get("result").get("rows");
        assertThat(found.size()).isEqualTo(1);
        assertThat(found.get(0).get("values").get(0).asString()).isEqualTo("Old");
        assertThat(found.get(0).get("link").asString()).isEqualTo("/r/projects.task/" + late);
        var today = LocalDate.parse(p.owner.get("/api/projects/week?from=" + day(3)).ok().body().get("today").asString());
        same(found.get(0).get("values").get(4), java.time.temporal.ChronoUnit.DAYS.between(day(3), today));
    }

    @Test
    void prepaidHoursAreUsedOnceAndExtraHoursBilledOnce() {
        var owner = signUp("Prepaid");
        var p = new ProjectsDesk(owner);
        var books = new Books(owner);
        owner.put("/api/projects/settings", Map.of("rate", 100, "weekHours", 40, "approveOwn", true)).ok();
        var normal = p.project("Normal", Map.of());
        owner.post("/api/records/projects.hour_pack", Map.of("projectId", normal, "hours", 5, "price", 1)).is(422);
        var project = p.project("Support", Map.of("billing", "PREPAID"));
        // Hours that end first are used first, whatever was added first.
        var year = Fill.add(owner, "projects.hour_pack", Map.of("projectId", project, "hours", 4, "price", 300, "startsOn", ProjectsDesk.day(20), "endsOn", ProjectsDesk.day(-300)));
        var small = Fill.add(owner, "projects.hour_pack", Map.of("projectId", project, "hours", 3, "price", 200, "startsOn", ProjectsDesk.day(20), "endsOn", ProjectsDesk.day(8)));
        p.approved(owner, project, null, 10, 2);
        p.approved(owner, project, null, 5, 5);
        p.sent(owner, project, null, 4, 7);
        var state = owner.get("/api/projects/" + project + "/prepaid").ok().body();
        assertThat(used(state, small)).isEqualByComparingTo("2");
        assertThat(used(state, year)).isEqualByComparingTo("4");
        assertThat(Books.number(state.get("extra"))).isEqualByComparingTo("1");
        assertThat(Books.number(state.get("extraPrice"))).isEqualByComparingTo("100");
        p.bill(project).is(422);
        assertThat(owner.get("/api/insights").status()).isLessThan(500);

        var pack = owner.post("/api/projects/" + project + "/prepaid/extra", Map.of()).ok().body().get("id").asString();
        owner.post("/api/projects/" + project + "/prepaid/extra", Map.of()).is(409);
        var invoice = books.get("projects.hour_pack", pack).get("invoiceId").asString();
        assertThat(Books.number(books.get("accounting.invoice", invoice).get("net"))).isEqualByComparingTo("100");
        assertThat(Books.number(owner.get("/api/projects/" + project + "/prepaid").ok().body().get("extra"))).isZero();
        owner.post("/api/records/projects.hour_pack/" + pack + "/archive").is(409);
        books.act("projects.hour_pack", year, "bill").ok();
        books.act("projects.hour_pack", year, "bill").is(409);
        books.act("accounting.invoice", invoice, "post").ok();
        assertThat(Books.number(owner.get("/api/projects/" + project + "/money").ok().body().get("income"))).isEqualByComparingTo("100");
        books.check();
    }

    @Test
    void aMonthlyPackComesBackAndUnusedHoursLastOneMonthLonger() {
        var owner = signUp("Retainer");
        var p = new ProjectsDesk(owner);
        new Books(owner);
        owner.put("/api/projects/settings", Map.of("rate", 100, "weekHours", 40, "approveOwn", true)).ok();
        var project = p.project("Retainer", Map.of("billing", "PREPAID"));
        var today = com.modulyard.platform.Today.in(java.time.ZoneId.of("Asia/Dhaka"));
        var first = today.withDayOfMonth(1).minusMonths(2);
        var one = Fill.add(owner, "projects.hour_pack", Map.of("projectId", project, "hours", 10, "price", 800, "startsOn", first, "monthly", true, "carry", true));
        owner.daily();
        owner.daily();
        var state = owner.get("/api/projects/" + project + "/prepaid").ok().body();
        assertThat(state.get("packs").size()).isEqualTo(3);
        for (int i = 0; i < 3; i++) {
            assertThat(state.get("packs").get(i).get("startsOn").asString()).isEqualTo(first.plusMonths(i).toString());
            assertThat(state.get("packs").get(i).get("usableUntil").asString()).isEqualTo(first.plusMonths(i + 2).minusDays(1).toString());
            assertThat(state.get("packs").get(i).get("invoiceId").isNull()).isEqualTo(i == 0);
        }
        // Last month's hours can still be used, those of the month before cannot.
        assertThat(Books.number(state.get("left"))).isEqualByComparingTo("20");
        assertThat(used(state, one)).isZero();
    }

    private static java.math.BigDecimal used(tools.jackson.databind.JsonNode state, String pack) {
        for (var k : state.get("packs")) if (k.get("id").asString().equals(pack)) return Books.number(k.get("used"));
        throw new AssertionError(pack);
    }

    @Test
    void anAcceptedChangeMovesTheProjectAndStays() {
        var owner = signUp("Log");
        var p = new ProjectsDesk(owner);
        var project = p.project("Site", Map.of("billing", "FIXED", "price", 1000, "budgetHours", 10));
        var risk = Fill.add(owner, "projects.log", Map.of("projectId", project, "name", "Rain", "likelihood", "HIGH", "impact", "MEDIUM"));
        assertThat(owner.get("/api/records/projects.log/" + risk).ok().body().get("record").get("values").get("weight").asInt()).isEqualTo(6);
        assertThat(owner.post("/api/records/projects.log", Map.of("projectId", project, "name", "Rain", "price", 5)).status()).isEqualTo(422);
        var change = Fill.add(owner, "projects.log", Map.of("projectId", project, "name", "Another page", "kind", "CHANGE", "price", 250, "hours", 4, "newEnd", ProjectsDesk.day(-60)));
        ProjectsDesk.act(owner, "projects.log", change, "close").is(409);
        var staff = addMember(owner, "Staff");
        assertThat(ProjectsDesk.act(staff, "projects.log", change, "accept").status()).isIn(403, 404);
        ProjectsDesk.act(owner, "projects.log", change, "accept").ok();
        ProjectsDesk.act(owner, "projects.log", change, "accept").is(409);
        var values = owner.get("/api/records/projects.project/" + project).ok().body().get("record").get("values");
        assertThat(Books.number(values.get("price"))).isEqualByComparingTo("1250");
        assertThat(Books.number(values.get("budgetHours"))).isEqualByComparingTo("14");
        assertThat(values.get("endsOn").asString()).isEqualTo(ProjectsDesk.day(-60).toString());
        var other = Fill.add(owner, "projects.log", Map.of("projectId", p.project("By time", Map.of()), "name", "More", "kind", "CHANGE", "price", 5));
        ProjectsDesk.act(owner, "projects.log", other, "accept").is(409);
        var row = owner.get("/api/reports/projects.portfolio").ok().body().get("result").get("rows").valueStream().map(r -> r.get("values")).filter(v -> v.get(0).asString().equals("Site")).findFirst().orElseThrow();
        assertThat(row.get(7).asInt()).isEqualTo(1);
        assertThat(row.get(8).asInt()).isEqualTo(6);
        assertThat(row.get(9).asInt()).isZero();
    }

    @Test
    void aDelayMovesEverythingThatWaits() {
        var owner = signUp("Path");
        var p = new ProjectsDesk(owner);
        var project = p.project("Build", Map.of());
        ProjectsDesk.act(owner, "projects.project", project, "save_plan").is(409);
        // Walls wait for the floor, and paint can slip a little.
        var floor = p.task(project, "Floor", Map.of("startsOn", ProjectsDesk.day(-10), "dueOn", ProjectsDesk.day(-14)));
        p.task(project, "Walls", Map.of("startsOn", ProjectsDesk.day(-15), "dueOn", ProjectsDesk.day(-24), "waits", List.of(Map.of("taskId", floor))));
        p.task(project, "Garden", Map.of("startsOn", ProjectsDesk.day(-10), "dueOn", ProjectsDesk.day(-20)));
        ProjectsDesk.act(owner, "projects.project", project, "save_plan").ok();
        var version = owner.get("/api/records/projects.task/" + floor).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/projects.task/" + floor, Map.of("version", version, "values", Map.of("dueOn", ProjectsDesk.day(-17)))).ok();
        var rows = new HashMap<String, tools.jackson.databind.JsonNode>();
        var result = owner.get("/api/reports/projects.path?project=" + project).ok().body().get("result");
        for (var r : result.get("rows")) if (r.get("values").size() > 1) rows.put(r.get("values").get(0).asString(), r.get("values"));
        assertThat(rows.get("Floor").get(4).asInt()).isZero();
        assertThat(rows.get("Floor").get(6).asInt()).isEqualTo(3);
        assertThat(rows.get("Walls").get(2).asString()).isEqualTo(ProjectsDesk.day(-27).toString());
        assertThat(rows.get("Walls").get(3).asInt()).isEqualTo(3);
        assertThat(rows.get("Walls").get(4).asInt()).isZero();
        assertThat(rows.get("Garden").get(4).asInt()).isEqualTo(7);
        assertThat(result.toString()).contains("3 days later than planned");
    }
}
