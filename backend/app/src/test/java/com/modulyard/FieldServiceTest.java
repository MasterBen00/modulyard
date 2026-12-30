package com.modulyard;

import static com.modulyard.FieldDesk.*;
import static com.modulyard.RentalDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.fieldservice.FieldService;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class FieldServiceTest extends IntegrationTest {

    @Autowired List<Daily> mornings;
    @Autowired TransactionTemplate transaction;

    private void morning(Browser owner, LocalDate day) {
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) {
            transaction.executeWithoutResult(s -> mornings.stream().filter(m -> m.getClass().getSimpleName().startsWith("FieldMorning")).forEach(m -> m.run(day)));
        }
    }
    /** All at the same moment. @return how many went through; the others were refused politely */
    private int atOnce(List<Callable<Answer>> all) throws Exception {
        var start = new CyclicBarrier(all.size());
        try (var pool = Executors.newFixedThreadPool(all.size())) {
            var tries = all.stream().map(a -> (Callable<Integer>) () -> { start.await(); return a.call().status(); }).toList();
            int went = 0;
            for (var f : pool.invokeAll(tries)) {
                assertThat(f.get()).isIn(200, 409, 422);
                if (f.get() == 200) went++;
            }
            return went;
        }
    }
    private Browser member(Browser owner, String role, String... permissions) {
        owner.post("/api/roles", with("name", role, "permissions", with((Object[]) permissions))).ok();
        return addMember(owner, role);
    }

    @Test
    void aVisitGoesFromTheCallToTheReport() {
        var f = new FieldDesk(signUp("Warm"));
        var visit = f.visit();
        var v = f.values(VISIT, visit);
        assertThat(v.get("state").asString()).isEqualTo("ASKED");
        assertThat(v.get("contactId").asString()).isEqualTo(f.ada);
        assertThat(new BigDecimal(v.get("total").asString())).isEqualByComparingTo("40");
        assertThat(v.get("checks")).hasSize(2);
        f.post(visit, "arrive").is(409);
        f.plan(visit, 0, 23).ok();
        assertThat(f.state(visit)).isEqualTo("PLANNED");
        f.post(visit, "way", "minutes", 20).ok();
        f.post(visit, "arrive").ok();
        f.post(visit, "used", "itemId", f.pump, "quantity", 2).ok();
        assertThat(new BigDecimal(f.values(VISIT, visit).get("total").asString())).isEqualByComparingTo("160");
        // The checklist, the yes of the customer and the words come first.
        assertThat(f.finish(visit).is(409).body().toString()).contains("Tight");
        f.tick(visit);
        assertThat(f.finish(visit).is(409).body().toString()).contains("not agreed");
        f.post(visit, "yes", "by", " ").is(422);
        f.post(visit, "yes", "by", "Ada", "signature", RentalDesk.PNG).ok();
        f.finish(visit, "found", " ").is(422);
        f.finish(visit, "signedBy", "Ada", "signature", RentalDesk.PNG).ok();
        // 40 for coming, two pumps, and 50 minutes counted as an hour.
        assertThat(f.charged(VISIT, visit)).isEqualByComparingTo("210");
        assertThat(f.onHand()).isEqualByComparingTo("3");
        assertThat(f.values(EQUIPMENT, f.boiler).get("servicedOn").asString()).isEqualTo(day(0).toString());
        assertThat(f.values(VISIT, visit).get("warrantyUntil").asString()).isEqualTo(day(90).toString());
        f.finish(visit).is(409);
        var invoice = f.post(visit, "invoice").ok().body().get("id").asString();
        assertThat(f.values("accounting.invoice", invoice).get("contactId").asString()).isEqualTo(f.ada);
        f.post(visit, "invoice").is(409);
        // The same fault is back: our warranty pays.
        var again = f.post(visit, "again", "text", "Cold again").ok().body().get("id").asString();
        assertThat(f.values(VISIT, again).get("pays").asString()).isEqualTo("WARRANTY");
    }

    @Test
    void openedAgainTakesTheChargesBackAndFinishesOnce() throws Exception {
        var f = new FieldDesk(signUp("Again"));
        var visit = f.visit();
        f.begin(visit);
        f.post(visit, "used", "itemId", f.pump, "quantity", 1).ok();
        f.post(visit, "yes", "by", "Ada").ok();
        var ends = new ArrayList<Callable<Answer>>();
        for (int i = 0; i < 4; i++) ends.add(() -> f.finish(visit));
        assertThat(atOnce(ends)).isEqualTo(1);
        assertThat(f.charged(VISIT, visit)).isEqualByComparingTo("150");
        assertThat(f.onHand()).isEqualByComparingTo("4");
        f.act(VISIT, visit, "reopen").ok();
        assertThat(f.charged(VISIT, visit)).isEqualByComparingTo("0");
        f.post(visit, "used/1/remove").ok();
        f.finish(visit, "worked", 0).ok();
        assertThat(f.charged(VISIT, visit)).isEqualByComparingTo("40");
        assertThat(f.onHand()).isEqualByComparingTo("5");
        // More than there is in the van.
        var big = f.visit();
        f.begin(big);
        f.post(big, "used", "itemId", f.pump, "quantity", 9).ok();
        f.post(big, "yes", "by", "Ada").ok();
        assertThat(f.finish(big).is(409).body().toString()).contains("Not enough");
        assertThat(f.state(big)).isEqualTo("WORKING");
    }

    @Test
    void nobodyIsAtTwoPlacesAndFreeTimesFit() throws Exception {
        var f = new FieldDesk(signUp("Plan"));
        String a = f.visit(), b = f.visit(), c = f.visit();
        var both = new ArrayList<Callable<Answer>>();
        for (var v : List.of(a, b, c)) both.add(() -> f.plan(v, 3, 10));
        assertThat(atOnce(both)).isEqualTo(1);
        var open = java.util.stream.Stream.of(a, b, c).filter(v -> f.state(v).equals("ASKED")).findFirst().orElseThrow();
        assertThat(f.plan(open, 3, 10).is(422).body().toString()).contains("at that time");
        // The form keeps the same rule.
        var record = f.owner.get("/api/records/" + VISIT + "/" + open).ok().body().get("record");
        f.owner.put("/api/records/" + VISIT + "/" + open, with("version", record.get("version").asInt(), "values", with("workerId", f.worker, "startsAt", at(3, 10)))).is(422);
        var times = f.owner.get("/api/fieldservice/visits/" + open + "/times?from=" + day(3)).ok().body();
        assertThat(times).isNotEmpty();
        for (var t : times) {
            assertThat(t.get("skilled").asBoolean()).isTrue();
            var from = java.time.OffsetDateTime.parse(t.get("at").asString());
            assertThat(from.isBefore(at(3, 11).plusMinutes(30)) && from.plusMinutes(60).isAfter(at(3, 9).plusMinutes(30))).isFalse();
        }
        f.owner.post("/api/fieldservice/visits/" + open + "/plan", with("workerId", f.worker, "startsAt", times.get(0).get("at").asString())).ok();
        var board = f.owner.get("/api/fieldservice/board?from=" + day(3) + "&days=14").ok().body();
        assertThat(board.get("planned")).hasSize(2);
        assertThat(board.get("waiting")).hasSize(1);
        f.post(open, "cancel", "text", "Moved away").ok();
        assertThat(f.act(VISIT, open, "restore").ok().status()).isBetween(200, 299);
        assertThat(f.state(open)).isEqualTo("ASKED");
    }

    @Test
    void aPlanMakesItsVisitsAndChargesOnce() {
        var f = new FieldDesk(signUp("Plans"));
        f.owner.post("/api/records/" + PLAN, with("siteId", f.site, "kindId", f.kind, "startsOn", day(0), "endsOn", day(-3), "everyMonths", 6)).is(422);
        var plan = Fill.add(f.owner, PLAN, with("siteId", f.site, "equipmentId", f.boiler, "kindId", f.kind, "startsOn", day(0), "everyMonths", 6, "price", 120, "billMonths", 12, "partsFree", true, "callsFree", true));
        morning(f.owner, day(0));
        morning(f.owner, day(0));
        assertThat(f.charged(PLAN, plan)).isEqualByComparingTo("120");
        var made = f.owner.post("/api/records/" + VISIT + "/find", with("filters", List.of(with("field", "planId", "operator", "is", "value", plan)))).ok().body();
        assertThat(made.get("total").asInt()).isEqualTo(1);
        var visit = made.get("rows").get(0).get("id").asString();
        assertThat(new BigDecimal(f.values(VISIT, visit).get("total").asString())).isEqualByComparingTo("0");
        assertThat(new BigDecimal(f.values(VISIT, visit).get("worth").asString())).isEqualByComparingTo("40");
        // Work and parts are in the price of the plan, for a call in between too.
        var call = f.visit();
        assertThat(f.values(VISIT, call).get("pays").asString()).isEqualTo("PLAN");
        f.plan(call, 0, 23).ok();
        f.post(call, "arrive").ok();
        f.tick(call);
        f.post(call, "used", "itemId", f.pump, "quantity", 1).ok();
        f.finish(call).ok();
        assertThat(f.charged(VISIT, call)).isEqualByComparingTo("0");
        morning(f.owner, day(0).plusMonths(12));
        assertThat(f.charged(PLAN, plan)).isEqualByComparingTo("240");
        f.act(PLAN, plan, "pause").ok();
        morning(f.owner, day(0).plusMonths(24));
        assertThat(f.charged(PLAN, plan)).isEqualByComparingTo("240");
        f.act(PLAN, plan, "end").ok();
        f.act(PLAN, plan, "resume").is(409);
    }

    @Test
    void customersAskAnswerAndFollowWithoutAPassword() {
        var f = new FieldDesk(signUp("Open"));
        var guest = new Browser();
        var root = "/api/open/fieldservice/" + f.owner.companyId();
        assertThat(guest.get(root).ok().body().get("kinds").get(0).get("name").asString()).isEqualTo("Repair");
        var ask = with("kindId", f.kind, "problem", "It drips", "address", "9 Hill Lane", "name", "Bo", "email", newEmail(), "phone", "0171", "wishOn", day(2), "wishPart", "MORNING", "agreed", true);
        guest.post(root + "/ask", with("kindId", f.kind, "problem", "x", "address", "y", "name", "Bo", "email", newEmail(), "wishOn", day(-2), "agreed", true)).is(422);
        var asked = guest.post(root + "/ask", ask).ok().body();
        var key = asked.get("address").asString().replaceAll(".*/", "");
        var page = root + "/visit/" + key;
        var id = f.owner.post("/api/records/" + VISIT + "/find", with("filters", List.of(with("field", "number", "operator", "is", "value", asked.get("number").asString())))).ok().body().get("rows").get(0).get("id").asString();
        assertThat(guest.get(page).ok().body().get("total").isNull()).isTrue();
        guest.post(page + "/yes", with("name", "Bo", "agreed", true)).is(409);
        f.act(VISIT, id, "quote").ok();
        assertThat(guest.get(page).ok().body().get("asks").asBoolean()).isTrue();
        guest.post(page + "/yes", with("name", "Bo", "agreed", true)).ok();
        assertThat(new BigDecimal(f.values(VISIT, id).get("agreed").asString())).isEqualByComparingTo("40");
        guest.post(page + "/other", with("wishOn", day(5), "wishPart", "AFTERNOON", "text", "At work in the morning")).ok();
        assertThat(f.about(id).get("unseen").asInt()).isEqualTo(1);
        guest.post(page + "/stars", with("stars", 5)).is(409);
        f.plan(id, 0, 23).ok();
        f.post(id, "arrive").ok();
        guest.post(page + "/cancel", with("text", "No")).is(409);
        f.tick(id);
        f.finish(id, "worked", 0).ok();
        guest.post(page + "/stars", with("stars", 5, "text", "Quick")).ok();
        // What only we know stays with us.
        f.post(id, "say", "text", "Rude dog", "open", false).ok();
        var shown = guest.get(page).ok().body().toString();
        assertThat(shown).doesNotContain("Rude dog").doesNotContain("Key at the porter").contains("New pump");
        f.owner.post("/api/fieldservice/visits/" + id + "/new-page").ok();
        guest.get(page).is(404);
        f.settings("pageOpen", false);
        guest.get(root).is(404);
    }

    @Test
    void whoGoesThereSeesItAndOthersDoNotTouchIt() {
        var f = new FieldDesk(signUp("Team"));
        String[] works = {"fieldservice.visit.view", "ALL", "fieldservice.visits.work", "ALL", "catalogue.item.view", "ALL"};
        var kim = member(f.owner, "Kim", works);
        var lee = member(f.owner, "Lee", works);
        var worker = Fill.add(f.owner, WORKER, with("personId", kim.me().get("userId").asString(), "days", ALL_DAYS, "starts", "08:00", "ends", "17:00"));
        var visit = f.visit();
        f.owner.post("/api/fieldservice/visits/" + visit + "/plan", with("workerId", worker, "startsAt", at(0, 12))).ok();
        assertThat(kim.get("/api/fieldservice/day").ok().body().get("visits")).hasSize(1);
        assertThat(lee.get("/api/fieldservice/day").ok().body().get("visits")).isEmpty();
        assertThat(kim.get("/api/fieldservice/visits/" + visit).ok().body().get("access").asString()).contains("porter");
        assertThat(lee.get("/api/fieldservice/visits/" + visit).ok().body().get("access").isNull()).isTrue();
        lee.post("/api/fieldservice/visits/" + visit + "/arrive").is(403);
        kim.post("/api/fieldservice/visits/" + visit + "/arrive").ok();
        lee.put("/api/fieldservice/visits/" + visit + "/checks/0", with("result", "GOOD")).is(403);
        kim.put("/api/fieldservice/visits/" + visit + "/checks/0", with("result", "GOOD")).ok();
        kim.post("/api/fieldservice/visits/" + visit + "/plan", with("workerId", worker, "startsAt", at(1, 12))).is(403);
        kim.post("/api/fieldservice/visits/" + visit + "/yes", with("by", "Ada")).ok();
        kim.post("/api/fieldservice/visits/" + visit + "/finish", with("outcome", "AGAIN", "found", "Part missing", "worked", 30)).is(422);
        var next = kim.post("/api/fieldservice/visits/" + visit + "/finish", with("outcome", "AGAIN", "found", "Part missing", "next", "Bring a pump", "worked", 30)).ok().body().get("id").asString();
        assertThat(f.values(VISIT, next).get("againId").asString()).isEqualTo(visit);
        kim.post("/api/fieldservice/visits/" + visit + "/invoice").is(403);
        assertThat(FieldService.VISIT).isEqualTo(VISIT);
        for (var report : List.of("kinds", "people", "plans", "equipment", "parts")) f.owner.get("/api/reports/fieldservice." + report + "?from=" + day(-30) + "&to=" + day(1)).ok();
    }
}
