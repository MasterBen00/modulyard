package com.modulyard;

import static com.modulyard.BuildDesk.*;
import static com.modulyard.Fill.add;
import static com.modulyard.RentalDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class ConstructionModuleTest extends IntegrationTest {

    @Autowired List<Daily> mornings;
    @Autowired TransactionTemplate transaction;

    /** All at the same moment. @return how many went through; the others were refused politely */
    private int atOnce(int times, Callable<Answer> ask) throws Exception {
        var start = new CyclicBarrier(times);
        try (var pool = Executors.newFixedThreadPool(times)) {
            int went = 0;
            for (var f : pool.invokeAll(java.util.Collections.nCopies(times, (Callable<Integer>) () -> { start.await(); return ask.call().status(); }))) {
                assertThat(f.get()).isIn(200, 409, 422);
                if (f.get() == 200) went++;
            }
            return went;
        }
    }

    @Test
    void aPriceIsBuiltFromWhatThingsCost() {
        var b = new BuildDesk(signUp("Builder"));
        // One hour at 20, and 60 bricks at 0.50 with 10% waste.
        assertThat(b.number(RATE, b.wall, "cost")).isEqualByComparingTo("53");
        assertThat(b.number(RATE, b.wall, "hours")).isEqualByComparingTo("1");
        var e = b.estimate();
        var line = b.values(ESTIMATE, e).get("lines").get(0);
        assertThat(line.get("code").asString()).isEqualTo("1.1");
        assertThat(line.get("section").asString()).isEqualTo("Walls");
        assertThat(new BigDecimal(line.get("price").asString())).isEqualByComparingTo("63.60");
        // The extra does not count until it is chosen.
        assertThat(b.number(ESTIMATE, e, "total")).isEqualByComparingTo("6360");
        assertThat(b.number(ESTIMATE, e, "cost")).isEqualByComparingTo("5300");
        b.change(RESOURCE, b.mason, with("cost", 30)).ok();
        assertThat(b.number(RATE, b.wall, "cost")).isEqualByComparingTo("63");
        assertThat(b.number(ESTIMATE, e, "cost")).isEqualByComparingTo("5300");
        b.act(ESTIMATE, e, "reprice").ok();
        assertThat(b.number(ESTIMATE, e, "cost")).isEqualByComparingTo("6300");
        b.owner.post("/api/construction/estimates/" + e + "/add", List.of(with("rateId", b.wall, "quantity", 5, "section", "Garage"))).ok();
        assertThat(b.values(ESTIMATE, e).get("lines").get(2).get("code").asString()).isEqualTo("2.1");
        b.owner.post("/api/records/" + RESOURCE + "/" + b.mason + "/archive", null).is(409);
    }

    @Test
    void theClientSaysYesAndTheProjectBegins() throws Exception {
        var b = new BuildDesk(signUp("Builder"));
        var e = b.estimate();
        var page = b.open("estimate", e);
        var guest = new Browser();
        guest.get(page).is(404);
        b.act(ESTIMATE, e, "send").ok();
        var seen = guest.get(page).ok().body();
        assertThat(seen.get("asks").asBoolean()).isTrue();
        assertThat(seen.toString()).contains("Garden wall").doesNotContain("overhead").doesNotContain("5300");
        assertThat(b.owner.get("/api/construction/pages/estimate/" + e).ok().body().get("seenAt").isNull()).isFalse();
        var extra = seen.get("parts").get(0).get("lines").get(1).get("id").asString();
        guest.post(page + "/yes", with("name", "Tom", "agreed", false)).is(422);
        assertThat(atOnce(4, () -> guest.post(page + "/yes", with("name", "Tom", "agreed", true, "chosen", List.of(extra))))).isEqualTo(1);
        assertThat(b.text(ESTIMATE, e, "state")).isEqualTo("WON");
        assertThat(b.number(ESTIMATE, e, "total")).isEqualByComparingTo("6996");
        assertThat(atOnce(4, () -> b.owner.post("/api/construction/estimates/" + e + "/start", with("billing", "FIXED")))).isEqualTo(1);
        var project = b.text(ESTIMATE, e, "projectId");
        assertThat(b.number(PROJECT, project, "price")).isEqualByComparingTo("6996");
        assertThat(b.number(PROJECT, project, "budget")).isEqualByComparingTo("5830");
        assertThat(b.number(PROJECT, project, "holdPercent")).isEqualByComparingTo("5");
        assertThat(b.number(WORK, b.item(project, "1.2"), "quantity")).isEqualByComparingTo("10");
        b.act(ESTIMATE, e, "open").is(409);
        guest.get(page.substring(0, page.length() - 4) + "0000").is(404);

        // Too late to say yes.
        var old = b.estimate();
        b.act(ESTIMATE, old, "send").ok();
        everything().sql("UPDATE construction.estimate SET valid_until = ? WHERE id = ?::uuid").params(day(-1), old).update();
        guest.post(b.open("estimate", old) + "/yes", with("name", "Tom", "agreed", true)).is(409);
        guest.post(b.open("estimate", old) + "/no", with("name", "Tom", "why", "Too late")).ok();
        assertThat(b.text(ESTIMATE, old, "lostWhy")).isEqualTo("Too late");
        var copy = b.owner.post("/api/construction/estimates/" + old + "/copy").ok().body().get("id").asString();
        assertThat(b.text(ESTIMATE, copy, "state")).isEqualTo("DRAFT");
        assertThat(b.text(ESTIMATE, copy, "beforeId")).isEqualTo(old);
    }

    @Test
    void daySheetsBecomeTheDiaryAMeasurementAndCosts() {
        var b = new BuildDesk(signUp("Builder"));
        var project = b.won("MEASURED");
        var mixer = add(b.owner, MACHINE, with("name", "Mixer", "hourCost", 10, "idleCost", 2, "projectId", project));
        var sheet = b.sheet(project, 3, "machines", List.of(with("machineId", mixer, "hours", 5, "idle", 3)));
        // 16 hours at 20, five hours at 10, three at 2.
        assertThat(b.number(SHEET, sheet, "cost")).isEqualByComparingTo("376");
        b.owner.post("/api/construction/projects/" + project + "/measure").is(409);
        b.act(SHEET, sheet, "approve").ok();
        assertThat(b.owner.post("/api/records/projects.site_day/find", with("filters", List.of(with("field", "projectId", "operator", "is", "value", project)))).ok().body().get("rows").get(0).toString()).contains("16");
        assertThat(b.project(project).get("unmeasured").asInt()).isEqualTo(1);
        var measurement = b.owner.post("/api/construction/projects/" + project + "/measure").ok().body().get("id").asString();
        b.owner.post("/api/construction/projects/" + project + "/measure").is(409);
        b.act(SHEET, sheet, "open").is(409);
        b.act("projects.measurement", measurement, "approve").ok();
        assertThat(b.number(WORK, b.item(project, "1.1"), "measured")).isEqualByComparingTo("12");
        var cost = b.owner.get("/api/construction/projects/" + project + "/cost").ok().body();
        assertThat(new BigDecimal(cost.get("value").asString())).isEqualByComparingTo("6360");
        assertThat(new BigDecimal(cost.get("earned").asString())).isEqualByComparingTo("636");
        assertThat(new BigDecimal(cost.get("spent").asString())).isEqualByComparingTo("376");
        assertThat(new BigDecimal(cost.get("toCome").asString())).isEqualByComparingTo("4664");
        assertThat(new BigDecimal(cost.get("expected").asString())).isEqualByComparingTo("5040");
        assertThat(b.owner.get("/api/construction/sites").ok().body()).hasSize(1);
        b.owner.post("/api/records/" + SHEET, with("values", with("projectId", project, "date", day(-1), "machines", List.of(with("machineId", mixer, "hours", 20, "idle", 5))))).is(422);
        for (var report : List.of("output", "costs", "machines", "safety", "defects", "estimates")) b.owner.get("/api/reports/construction." + report + "?from=" + day(-100) + "&to=" + day(1)).ok();
    }

    @Test
    void aVariationChangesTheProjectOnce() throws Exception {
        var b = new BuildDesk(signUp("Builder"));
        var project = b.won("FIXED");
        var wall = b.item(project, "1.1");
        var v = add(b.owner, VARIATION, with("projectId", project, "name", "Gate", "reason", "CLIENT", "days", 3, "lines", List.of(with("workItemId", wall, "quantity", -10), with("name", "Gate", "unit", "piece", "quantity", 1, "price", 900, "cost", 700))));
        assertThat(b.number(VARIATION, v, "total")).isEqualByComparingTo("264");
        b.act(VARIATION, v, "send").ok();
        var page = b.open("variation", v);
        assertThat(new Browser().get(page).ok().body().toString()).contains("Gate").doesNotContain("700");
        assertThat(atOnce(4, () -> new Browser().post(page + "/yes", with("name", "Tom", "agreed", true)))).isEqualTo(1);
        assertThat(b.number(WORK, wall, "quantity")).isEqualByComparingTo("90");
        assertThat(b.number(PROJECT, project, "price")).isEqualByComparingTo("6624");
        assertThat(b.text(PROJECT, project, "endsOn")).isEqualTo(day(43).toString());
        assertThat(b.project(project).get("variations")).hasSize(1);
        b.act(VARIATION, v, "open").is(409);
        // Less than what was measured is not possible.
        b.act(SHEET, b.sheet(project, 2), "approve").ok();
        b.act("projects.measurement", b.owner.post("/api/construction/projects/" + project + "/measure").ok().body().get("id").asString(), "approve").ok();
        var less = add(b.owner, VARIATION, with("projectId", project, "name", "Less", "reason", "CLIENT", "lines", List.of(with("workItemId", wall, "quantity", -85))));
        b.owner.post("/api/construction/variations/" + less + "/yes", with("by", "Tom")).is(409);
        b.owner.post("/api/construction/variations/" + less + "/no", with("by", "Tom", "why", "Keep it")).ok();
    }

    @Test
    void questionsAndDefectsComeBackFromOutside() throws Exception {
        var b = new BuildDesk(signUp("Builder"));
        var project = b.won("MEASURED");
        var first = b.owner.upload("/api/construction/projects/" + project + "/drawings?code=A1&name=Floor&revision=A", "a.png", PNG).ok().body().get("id").asString();
        var second = b.owner.upload("/api/construction/projects/" + project + "/drawings?code=a1&name=Floor&revision=B", "b.png", PNG).ok().body().get("id").asString();
        b.owner.upload("/api/construction/projects/" + project + "/drawings?code=A1&name=Floor&revision=b", "b.png", PNG).is(422);
        assertThat(b.text(DRAWING, first, "state")).isEqualTo("REPLACED");
        assertThat(b.project(project).get("drawings")).hasSize(1);

        var q = add(b.owner, QUESTION, with("projectId", project, "name", "Colour", "text", "Which colour?", "contactId", b.other, "drawingId", second, "neededBy", day(2)));
        var guest = new Browser();
        guest.get(b.open("question", q)).is(404);
        b.act(QUESTION, q, "send").ok();
        assertThat(guest.get(b.open("question", q)).ok().body().get("drawing").get("revision").asString()).isEqualTo("B");
        assertThat(guest.download("GET", b.open("question", q) + "/file/drawing", null).statusCode()).isEqualTo(200);
        assertThat(guest.download("GET", b.open("question", q) + "/file/photo", null).statusCode()).isEqualTo(404);
        guest.post(b.open("question", q) + "/yes", with("name", "Eva", "agreed", true)).is(404);
        guest.post(b.open("question", q) + "/answer", with("name", "Eva", "text", "Grey", "extraDays", 2, "changesCost", true)).ok();
        guest.post(b.open("question", q) + "/answer", with("name", "Eva", "text", "White")).is(409);
        assertThat(b.text(QUESTION, q, "answer")).isEqualTo("Grey");

        var d = b.owner.upload("/api/construction/projects/" + project + "/defects?name=Crack&place=Hall&contactId=" + b.other + "&drawingId=" + first + "&x=0.25&y=0.5&send=true&dueOn=" + day(0), "crack.png", PNG).ok().body().get("id").asString();
        assertThat(b.owner.get("/api/construction/drawings/" + second).ok().body().get("pins")).hasSize(1);
        assertThat(guest.download("GET", b.open("defect", d) + "/file/photo", null).statusCode()).isEqualTo(200);
        assertThat(atOnce(3, () -> new Browser().upload(b.open("defect", d) + "/fixed?name=Max&note=Filled", "after.png", PNG))).isEqualTo(1);
        assertThat(b.text(DEFECT, d, "state")).isEqualTo("FIXED");
        b.act(DEFECT, d, "back").ok();
        assertThat(b.text(DEFECT, d, "state")).isEqualTo("OPEN");
        try (var ignored = Actor.enter(Actor.system(b.owner.companyId()))) { transaction.executeWithoutResult(s -> mornings.stream().filter(m -> m.getClass().getSimpleName().startsWith("Talks")).forEach(m -> m.run(LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"))))); }
        assertThat(everything().sql("SELECT count(*)::int FROM platform.job WHERE company_id = ? AND payload::text LIKE '%Reminder: Crack%'").param(b.owner.companyId()).query(Integer.class).single()).isEqualTo(1);
        // A photo that is chosen in the usual form, and one that belongs to something else.
        var near = add(b.owner, INCIDENT, with("projectId", project, "name", "Board fell", "kind", "NEAR_MISS"));
        var photo = b.owner.upload("/api/files/of/" + INCIDENT + "/" + near, "board.png", PNG).ok().body().get("id").asString();
        b.change(INCIDENT, near, with("photo", photo)).ok();
        assertThat(b.text(INCIDENT, near, "photo")).isEqualTo(photo);
        b.change(INCIDENT, near, java.util.Collections.singletonMap("photo", null)).ok();
        // A new address, and the old one is over.
        var before = b.open("defect", d);
        b.owner.post("/api/construction/pages/defect/" + d).ok();
        guest.get(before).is(404);
        b.owner.post("/api/construction/pages/machine/" + d).is(404);
    }

    @Test
    void anInspectionMakesDefectsAndSafetyIsPrivate() {
        var b = new BuildDesk(signUp("Builder"));
        var project = b.won("MEASURED");
        var list = add(b.owner, CHECKLIST, with("name", "Walls", "kind", "QUALITY", "lines", List.of(with("text", "Level", "must", true), with("text", "Clean", "must", false))));
        var i = add(b.owner, INSPECTION, with("projectId", project, "checklistId", list, "place", "Hall"));
        b.act(INSPECTION, i, "finish").is(409);
        b.owner.put("/api/construction/inspections/" + i + "/lines/0", with("result", "BAD", "note", "2 cm off")).ok();
        b.act(INSPECTION, i, "finish").ok();
        b.act(INSPECTION, i, "open").ok();
        b.act(INSPECTION, i, "finish").ok();
        assertThat(b.project(project).get("defects")).hasSize(1);
        assertThat(b.project(project).get("defects").get(0).get("about").asString()).isEqualTo("Hall");

        var incident = add(b.owner, INCIDENT, with("projectId", project, "name", "Fall", "kind", "ACCIDENT", "date", day(-5), "people", "Karim, left arm", "lostDays", 4));
        b.act(INCIDENT, incident, "close").is(409);
        assertThat(b.project(project).get("safeDays").asInt()).isEqualTo(5);
        b.owner.post("/api/roles", with("name", "Foreman", "permissions", with("projects.project.view", "ALL", "construction.incident.view", "ALL", "construction.defect.view", "ALL", "construction.sheet.view", "ALL", "construction.estimate.view", "ALL"))).ok();
        var foreman = addMember(b.owner, "Foreman");
        assertThat(foreman.get("/api/records/" + INCIDENT + "/" + incident).ok().body().toString()).contains("Fall").doesNotContain("Karim");
        var sheet = b.sheet(project, 1);
        assertThat(foreman.get("/api/records/" + SHEET + "/" + sheet).ok().body().get("record").get("values").has("cost")).isFalse();
        foreman.get("/api/construction/projects/" + project + "/cost").is(403);
        foreman.post("/api/records/" + SHEET + "/" + sheet + "/actions/approve").is(403);
        foreman.get("/api/construction/projects/" + project).ok();
        assertThat(b.owner.post("/api/construction/starter").ok().body().get("count").asInt()).isGreaterThan(20);
        assertThat(b.owner.post("/api/construction/starter").ok().body().get("count").asInt()).isZero();
        var stranger = signUp("Stranger");
        stranger.get("/api/construction/projects/" + project).is(404);
    }
}
