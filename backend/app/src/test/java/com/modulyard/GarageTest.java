package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.Fill.with;
import static com.modulyard.GarageDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class GarageTest extends IntegrationTest {

    @Autowired List<Daily> mornings;
    @Autowired TransactionTemplate transaction;

    private void morning(Browser owner, LocalDate day) { try (var ignored = Actor.enter(Actor.system(owner.companyId()))) { transaction.executeWithoutResult(s -> mornings.stream().filter(m -> m.getClass().getPackageName().contains("garage")).forEach(m -> m.run(day))); } }
    private static int mails(String email) { return everything().sql("SELECT count(*) FROM platform.job WHERE kind = 'email' AND payload->>'to' = ?").param(email).query(Integer.class).single(); }
    private static String mail(String email) { return everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(email).query(String.class).single(); }
    private static BigDecimal n(JsonNode node) { return new BigDecimal(node.asString()); }
    private static Map<String, Object> booking(GarageDesk g, String plate, String at, String email, Object... more) {
        var v = with("kindId", g.kind, "faults", List.of(g.service), "at", at, "plate", plate, "brand", "Nova", "waits", false, "car", false, "name", "Bo", "email", email, "agreed", true);
        v.putAll(with(more));
        return v;
    }

    @Test
    void neverPlansTwoCarsOnOneLift() {
        var g = new GarageDesk(signUp("Lifts"));
        String a = g.take(g.car("AA 1")), b = g.take(g.car("BB 2"));
        g.plan(a, g.one, at(1, 9), at(1, 11)).ok();
        assertThat(g.plan(b, g.one, at(1, 10), at(1, 12)).is(422).body().toString()).contains("is on Lift 1 at that time");
        // One ends when the other begins, and another lift is free.
        var next = g.plan(b, g.one, at(1, 11), at(1, 12)).ok().body().get("id").asString();
        g.plan(b, g.two, at(1, 9), at(1, 10)).ok();
        g.plan(b, g.one, at(1, 10), at(1, 12), "id", next).is(422);
        g.plan(b, g.one, at(1, 12), at(1, 11)).is(422);
        g.owner.put("/api/records/" + BAY + "/" + g.two, with("version", g.owner.get("/api/records/" + BAY + "/" + g.two).ok().body().get("record").get("version").asInt(), "values", with("outOfUse", true))).ok();
        g.plan(a, g.two, at(1, 13), at(1, 14)).is(422);

        var plan = g.owner.get("/api/garage/plan?day=" + day(1)).ok().body();
        assertThat(plan.get("slots")).hasSize(3);
        assertThat(plan.get("waiting")).isEmpty();
        // A car that is ready does not need its lift tomorrow.
        g.owner.post("/api/repairs/jobs/" + a + "/ready", with("outcome", "FIXED")).ok();
        assertThat(g.owner.get("/api/garage/plan?day=" + day(1)).ok().body().get("slots")).hasSize(2);
        // Only one of many wins the same hour.
        g.act(CAR_JOB, a, "reopen").ok();
        assertThat(atOnce(6, () -> g.plan(a, g.one, at(5, 9), at(5, 10)))).isEqualTo(1);

        g.owner.post("/api/roles", with("name", "Looks only", "permissions", Map.of("repairs.job.view", "ALL"))).ok();
        var staff = addMember(g.owner, "Looks only");
        staff.post("/api/garage/slots", with("job", a, "bay", g.one, "startsAt", at(2, 9), "endsAt", at(2, 10))).is(403);
    }
    private static int atOnce(int people, Callable<Answer> work) {
        var start = new CyclicBarrier(people);
        try (var pool = Executors.newFixedThreadPool(people)) {
            var all = new ArrayList<Callable<Answer>>();
            for (int i = 0; i < people; i++) all.add(() -> { start.await(); return work.call(); });
            int good = 0;
            for (var f : pool.invokeAll(all)) if (f.get().status() < 300) good++;
            return good;
        } catch (Exception e) { throw new AssertionError(e); }
    }

    @Test
    void checksACarAndTheOwnerDecidesOnline() {
        var owner = signUp("Checks");
        var g = new GarageDesk(owner);
        var car = g.car("AA 1");
        var job = g.take(car);
        var check = g.found(job);
        assertThat(g.check(job)).as("one open check for one visit").isEqualTo(check);
        assertThat(g.line(check, "Front left").get("colour").asString()).isEqualTo("AMBER");
        assertThat(g.line(check, "Pads").get("colour").asString()).isEqualTo("RED");
        assertThat(n(g.line(check, "Pads").get("price"))).as("from the price list").isEqualByComparingTo("80");
        assertThat(g.line(check, "Play").get("colour").asString()).as("more play is worse").isEqualTo("GREEN");
        // The app writes these lines. What a form sends for them changes nothing.
        for (var lines : List.of(List.of(), List.of(Map.of())))
            owner.put("/api/records/" + CHECK + "/" + check, Map.of("version", owner.get("/api/records/" + CHECK + "/" + check).ok().body().get("record").get("version").asInt(), "values", Map.of("lines", lines))).ok();
        assertThat(g.line(check, "Play").get("colour").asString()).isEqualTo("GREEN");
        g.look(check, "Play", "value", 2.5);
        assertThat(g.line(check, "Play").get("colour").asString()).isEqualTo("RED");
        g.look(check, "Play", "value", 2.5, "colour", "AMBER");
        assertThat(g.line(check, "Play").get("colour").asString()).as("a person may know better").isEqualTo("AMBER");

        var file = owner.upload("/api/files/of/" + CHECK + "/" + check, "pads.png", java.util.Base64.getDecoder().decode(Fill.PNG)).ok().body().get("id").asString();
        String pads = g.line(check, "Pads").get("id").asString(), tyre = g.line(check, "Front left").get("id").asString();
        owner.post("/api/garage/checks/" + check + "/lines/" + pads + "/photos", with("file", file)).ok();

        var guest = new Browser();
        var page = g.page(job);
        assertThat(guest.get(page).ok().body().get("check").isNull()).as("nothing is shown while we still look").isTrue();
        guest.post(page + "/answer", with("answers", Map.of(), "name", "Ada", "agreed", true)).is(404);
        int before = mails(g.email);
        assertThat(owner.post("/api/garage/checks/" + check + "/send", with("tell", true)).ok().body().get("told").asBoolean()).isTrue();
        assertThat(mails(g.email)).isEqualTo(before + 1);
        assertThat(mail(g.email)).contains("1 thing needs work now", "2 things wear", "/car/");
        owner.put("/api/garage/checks/" + check, with("lines", List.of(), "meter", 1)).is(409);

        var seen = guest.get(page).ok().body().get("check");
        assertThat(seen.get("lines")).as("without what nobody looked at").hasSize(3);
        var photo = seen.get("lines").get(1).get("photos").get(0).asString();
        guest.get(page + "/photo/" + photo).ok();
        guest.get(page + "/photo/" + check).is(404);
        guest.post(page + "/answer", with("answers", with(pads, "YES"), "name", "Ada", "agreed", true)).is(409);
        guest.post(page + "/answer", with("answers", with(pads, "YES", tyre, "LATER"), "name", "Ada", "agreed", false)).is(422);
        guest.post(page + "/answer", with("answers", with(pads, "YES", tyre, "LATER"), "name", "Ada", "agreed", true)).ok();
        guest.post(page + "/answer", with("answers", with(pads, "YES", tyre, "YES"), "name", "Ada", "agreed", true)).is(409);

        // The yes is on the repair, agreed, on top of the service.
        var repair = g.values(CAR_JOB, job);
        assertThat(n(repair.get("total"))).isEqualByComparingTo("180");
        assertThat(n(repair.get("agreed"))).isEqualByComparingTo("180");
        assertThat(repair.get("lines")).hasSize(2);
        assertThat(n(g.values(CHECK, check).get("sold"))).isEqualByComparingTo("80");
        assertThat(n(g.values(CHECK, check).get("offered"))).isEqualByComparingTo("170");
        // The rest waits for the next visit.
        var later = g.rows(LATER);
        assertThat(later).hasSize(2);
        assertThat(later.toString()).contains("Front left", "Play", day(0).plusMonths(3).toString());
        g.act(CHECK, check, "reopen").is(409);
    }
    @Test
    void remembersWhatWasPutOff() {
        var owner = signUp("Later");
        var g = new GarageDesk(owner);
        var car = g.car("AA 1");
        var first = g.take(car);
        var check = g.found(first);
        owner.post("/api/garage/checks/" + check + "/send", with("tell", false)).ok();
        String pads = g.line(check, "Pads").get("id").asString(), tyre = g.line(check, "Front left").get("id").asString();
        owner.post("/api/garage/checks/" + check + "/answer", with("by", "Ada", "answers", with(pads, "NO", tyre, "LATER"))).ok();
        assertThat(g.rows(LATER)).hasSize(2);
        var no = everything().sql("SELECT remind_on IS NULL AND told LIKE 'Ada, %: does not want it' FROM garage.later WHERE name = 'Pads' AND device_id = ?::uuid").param(car).query(Boolean.class).single();
        assertThat(no).as("written down, and nobody asks again").isTrue();

        // While the car is here nobody gets a letter about it.
        owner.post("/api/repairs/jobs/" + first + "/ready", with("outcome", "FIXED")).ok();
        int before = mails(g.email);
        morning(owner, day(0).plusMonths(4));
        assertThat(mails(g.email)).isEqualTo(before);
        owner.post("/api/repairs/jobs/" + first + "/return", with("to", "Ada", "invoice", false, "serviced", false, "unpaid", true)).ok();
        before = mails(g.email);
        morning(owner, day(0).plusMonths(4));
        morning(owner, day(0).plusMonths(4));
        assertThat(mails(g.email)).as("one letter, not two").isEqualTo(before + 1);
        assertThat(mail(g.email)).contains("Front left", "/book-a-visit/").doesNotContain("Pads");

        // Next visit: both stand on top, one is done now and one looks fine.
        var second = g.take(car);
        var again = g.check(second);
        assertThat(g.line(again, "Pads").get("area").asString()).isEqualTo("From last time");
        g.look(again, "Pads", "colour", "RED", "price", 80, "faultId", g.pads);
        g.look(again, "Front left", "colour", "GREEN");
        owner.post("/api/garage/checks/" + again + "/send", with("tell", false)).ok();
        owner.post("/api/garage/checks/" + again + "/answer", with("by", "Ada", "answers", with(g.line(again, "Pads").get("id").asString(), "YES"))).ok();
        assertThat(everything().sql("SELECT count(*) FROM garage.later WHERE state = 'DONE' AND device_id = ?::uuid").param(car).query(Integer.class).single()).isEqualTo(2);
    }
    @Test
    void booksAVisitOnlineInFreeTimeOnly() {
        var owner = signUp("Booking");
        var g = new GarageDesk(owner);
        g.courtesy("LC 1");
        var guest = new Browser();
        assertThat(guest.get(g.open()).ok().body().get("work")).hasSize(2);
        var days = guest.get(g.open() + "/times?from=" + day(2) + "&faults=" + g.service).ok().body();
        // Open from 8 to 16, two hours of work, every half hour.
        assertThat(days.get(0).get("day").asString()).isEqualTo(day(2).toString());
        assertThat(days.get(0).get("times")).hasSize(13);

        var email = newEmail();
        var booked = guest.post(g.open() + "/book", booking(g, "ab-12 cd", at(2, 10), email, "car", true)).ok().body();
        assertThat(booked.get("car").asBoolean()).isTrue();
        assertThat(booked.get("address").asString()).contains("/car/");
        assertThat(mail(email)).contains("One of our cars is ready", "/car/", "/repair/");
        assertThat(g.rows(DRIVE)).hasSize(1);
        assertThat(guest.get(g.open() + "/times?from=" + day(2) + "&faults=" + g.service).ok().body().get(0).get("times")).as("8:00, and from 12:00 to 14:00").hasSize(6);
        guest.post(g.open() + "/book", booking(g, "EF 3", at(2, 11), newEmail())).is(422);
        guest.post(g.open() + "/book", booking(g, "EF 3", at(2, 12), newEmail(), "agreed", false)).is(422);
        // The same car twice: call us. And nobody learns the page of a car by typing its plate.
        guest.post(g.open() + "/book", booking(g, "AB12CD", at(2, 12), email)).is(409);
        var job = g.rows(DRIVE).get(0).get("values").get("jobId").asString();
        g.act(CAR_JOB, job, "cancel").ok();
        assertThat(guest.post(g.open() + "/book", booking(g, "AB12CD", at(3, 10), email)).ok().body().get("address").isNull()).isTrue();
        assertThat(g.rows(CAR)).hasSize(1);
        assertThat(guest.get(g.open() + "/times?from=" + day(2) + "&faults=" + g.service).ok().body().get(0).get("times")).as("the cancelled visit left its lift").hasSize(13);
        // A program that fills in every field gets nothing.
        guest.post(g.open() + "/book", booking(g, "ZZ 9", at(3, 12), newEmail(), "website", "x")).ok();
        assertThat(g.rows(CAR)).hasSize(1);

        assertThat(atOnce(4, () -> new Browser().post(g.open() + "/book", booking(g, "R" + java.util.UUID.randomUUID().toString().substring(0, 6), at(4, 9), newEmail())))).as("the last free lift goes to one").isEqualTo(1);
        g.settings("closed", List.of(day(5)), "onlineADay", 1);
        var open = guest.get(g.open() + "/times?from=" + day(3)).ok().body();
        assertThat(open.get(0).get("day").asString()).as("one a day is booked on the days before, and day 5 is closed").isEqualTo(day(6).toString());
        g.settings("pageOpen", false);
        guest.get(g.open()).is(404);
    }
    @Test
    void keepsTheDaysOfACar() {
        var owner = signUp("Days");
        var g = new GarageDesk(owner);
        var car = g.car("AA 1");
        var file = owner.post("/api/garage/files/" + car).ok().body().get("id").asString();
        assertThat(owner.post("/api/garage/files/" + car).ok().body().get("id").asString()).isEqualTo(file);
        java.util.function.Consumer<List<Map<String, Object>>> dates = l -> owner.put("/api/records/" + VEHICLE + "/" + file, with("version", owner.get("/api/records/" + VEHICLE + "/" + file).ok().body().get("record").get("version").asInt(), "values", with("dates", l))).ok();
        dates.accept(List.of(with("text", "Inspection", "onDate", day(20), "everyMonths", 12), with("text", "Timing belt", "atMeter", 900), with("text", "Far away", "onDate", day(200))));
        int before = mails(g.email);
        morning(owner, day(0));
        morning(owner, day(1));
        assertThat(mails(g.email)).isEqualTo(before + 1);
        assertThat(mail(g.email)).contains("Inspection").doesNotContain("Far away");
        var seen = owner.get("/api/garage/cars/" + file).ok().body().get("dates");
        assertThat(seen).hasSize(3);
        for (var d : seen) {
            assertThat(d.get("late").asBoolean()).isEqualTo(d.get("text").asString().equals("Timing belt"));
            if (!d.get("text").asString().equals("Far away")) owner.post("/api/garage/cars/" + file + "/dates/" + d.get("id").asString(), with("on", day(0))).ok();
        }
        var after = owner.get("/api/garage/cars/" + file).ok().body().get("dates");
        assertThat(after).as("the belt was a single thing").hasSize(2);
        assertThat(after.toString()).contains(day(0).plusMonths(12).toString()).doesNotContain("Timing belt");
        assertThat(owner.get("/api/garage/today").ok().body().get("dues")).isEmpty();
    }
    @Test
    void changesTyresAndKnowsWhereTheyStand() {
        var owner = signUp("Tyres");
        var g = new GarageDesk(owner);
        var car = g.car("AA 1");
        var winter = add(owner, TYRES, with("deviceId", car, "season", "WINTER", "state", "STORED", "place", "A1", "rims", "STEEL", "pieces", 4, "frontLeft", 6, "frontRight", 2.4));
        var summer = add(owner, TYRES, with("deviceId", car, "season", "SUMMER", "state", "ON_CAR", "rims", "ALLOY", "pieces", 4, "price", 30));
        owner.post("/api/records/" + TYRES, with("deviceId", car, "season", "SUMMER", "state", "STORED", "place", "a1", "rims", "STEEL")).is(422);
        owner.post("/api/records/" + TYRES, with("deviceId", car, "season", "ALL", "state", "ON_CAR", "rims", "STEEL")).is(422);

        int before = mails(g.email);
        assertThat(owner.post("/api/garage/tyres/invite", with("season", "WINTER")).ok().body().get("asked").asInt()).isEqualTo(1);
        assertThat(owner.post("/api/garage/tyres/invite", with("season", "WINTER")).ok().body().get("asked").asInt()).as("not again so soon").isZero();
        assertThat(mails(g.email)).isEqualTo(before + 1);

        var job = g.take(car);
        assertThat(owner.get("/api/garage/jobs/" + job).ok().body().get("tyres").toString()).contains("AMBER");
        owner.post("/api/garage/tyres/" + winter + "/swap", with("place", "A1", "frontLeft", 4, "job", job)).ok();
        assertThat(g.values(TYRES, winter).get("state").asString()).isEqualTo("ON_CAR");
        assertThat(g.values(TYRES, winter).get("place").isNull()).isTrue();
        assertThat(g.values(TYRES, summer).get("place").asString()).as("the free place is used at once").isEqualTo("A1");
        assertThat(n(g.values(TYRES, summer).get("frontLeft"))).isEqualByComparingTo("4");
        assertThat(n(g.values(CAR_JOB, job).get("total"))).as("service and storing").isEqualByComparingTo("130");
        owner.post("/api/garage/tyres/" + winter + "/swap", with("place", "B1")).is(409);
    }
    @Test
    void lendsACarAndChargesWhatIsMissing() {
        var owner = signUp("Courtesy");
        var g = new GarageDesk(owner);
        var car = g.courtesy("LC 1");
        var job = g.take(g.car("AA 1"));
        var drive = add(owner, DRIVE, with("courtesyId", car, "jobId", job, "fromAt", at(0, 0), "untilAt", at(2, 0)));
        assertThat(g.values(DRIVE, drive).get("contactId").asString()).isEqualTo(g.ada);
        assertThat(owner.post("/api/records/" + DRIVE, with("courtesyId", car, "contactId", g.ada, "fromAt", at(1, 0), "untilAt", at(3, 0))).is(422).body().toString()).contains("is promised until");
        var next = add(owner, DRIVE, with("courtesyId", car, "contactId", g.ada, "fromAt", at(2, 0), "untilAt", at(3, 0)));
        g.out(drive, "seen", false).is(422);
        g.out(drive, "licenceUntil", day(-1)).is(422);
        g.out(drive, "meter", 400).is(422);
        g.out(drive).ok();
        g.out(drive).is(409);
        g.out(next).is(409);
        assertThat(owner.get("/api/garage/drives/free?from=" + day(0) + "T10:00:00Z&until=" + day(0) + "T12:00:00Z").ok().body()).isEmpty();
        owner.post("/api/garage/drives/" + drive + "/back", with("meter", 499, "fuel", 8)).is(422);
        owner.post("/api/garage/drives/" + drive + "/back", with("meter", 620, "fuel", 6, "damage", "Dent in the door", "broken", true)).ok();
        // One day 10, twenty more than free 10, two eighths 14.
        assertThat(n(g.values(DRIVE, drive).get("total"))).isEqualByComparingTo("34");
        assertThat(n(owner.get("/api/accounting/running/" + DRIVE + "/" + drive).ok().body().get("charged"))).isEqualByComparingTo("34");
        assertThat(g.values(COURTESY, car).get("meter").asInt()).isEqualTo(620);
        assertThat(g.values(COURTESY, car).get("damage").asString()).contains("Dent in the door");
        assertThat(g.out(next, "meter", 620).is(409).body().toString()).contains("out of use");
        g.act(DRIVE, next, "cancel").ok();
        // A licence is not kept for ever.
        everything().sql("UPDATE garage.drive SET back_at = now() - interval '200 days', out_at = now() - interval '201 days' WHERE id = ?::uuid").param(drive).update();
        morning(owner, day(0));
        assertThat(g.values(DRIVE, drive).get("licence").isNull()).isTrue();

        g.courtesy("LC 2", "insuredUntil", day(1).toString());
        var bad = g.rows(COURTESY);
        for (var c : bad) if (c.get("values").get("plate").asString().equals("LC 2")) owner.post("/api/records/" + DRIVE, with("courtesyId", c.get("id").asString(), "contactId", g.ada, "fromAt", at(4, 9), "untilAt", at(5, 9))).is(422);
    }
    @Test
    void addsWorkOnlyOnTopOfWhatWasAgreed() {
        var owner = signUp("Agreed");
        var g = new GarageDesk(owner);
        // Nobody agreed to the service yet, so a yes to the pads is only a yes to the pads.
        var job = owner.post("/api/repairs/jobs", with("contactId", g.ada, "deviceId", g.car("AA 1"), "problem", "Service", "faults", List.of(g.service))).ok().body().get("id").asString();
        var check = g.found(job);
        owner.post("/api/garage/checks/" + check + "/send", with("tell", false)).ok();
        owner.post("/api/garage/checks/" + check + "/answer", with("by", "Ada", "answers", with(g.line(check, "Pads").get("id").asString(), "YES", g.line(check, "Front left").get("id").asString(), "YES"))).ok();
        var repair = g.values(CAR_JOB, job);
        assertThat(n(repair.get("total"))).isEqualByComparingTo("270");
        assertThat(n(repair.get("agreed"))).isEqualByComparingTo("170");
        owner.post("/api/repairs/jobs/" + job + "/ready", with("outcome", "FIXED")).is(409);
        owner.post("/api/repairs/jobs/" + job + "/yes", with("by", "Ada")).ok();
        owner.post("/api/repairs/jobs/" + job + "/ready", with("outcome", "FIXED")).ok();
        assertThat(n(owner.get("/api/accounting/running/" + CAR_JOB + "/" + job).ok().body().get("charged"))).isEqualByComparingTo("270");
        for (var report : List.of("bays", "checks", "hours", "drives", "dues")) owner.get("/api/reports/garage." + report + "?from=" + day(-30) + "&to=" + day(200)).ok();
        owner.get("/api/reports/garage.stored").ok();
    }
}
