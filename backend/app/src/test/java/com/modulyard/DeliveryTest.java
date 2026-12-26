package com.modulyard;

import static com.modulyard.DeliveryDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class DeliveryTest extends IntegrationTest {

    @Autowired JobWorker worker;

    /** Runs all of them at the same moment and gives the answers. */
    private static List<Answer> together(List<Callable<Answer>> all) throws Exception {
        try (var pool = Executors.newFixedThreadPool(all.size())) {
            var found = new ArrayList<Answer>();
            for (var f : pool.invokeAll(all)) found.add(f.get());
            return found;
        }
    }

    private static BigDecimal n(tools.jackson.databind.JsonNode node) { return new BigDecimal(node.asString()); }

    private static List<String> mails(String to) { return everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? ORDER BY id").param(to).query(String.class).list(); }

    @Test
    void areasGiveTheChargeAndSayWhenTheyAreFull() {
        var d = new DeliveryDesk(signUp("Areas"));
        var town = Fill.add(d.owner, AREA, Map.of("name", "Town", "places", "Banani", "dailyCapacity", 1, "freeFrom", 1000, "lat", "23.79", "lng", "90.40",
                "charges", List.of(Map.of("upToKg", 5, "charge", "60.50"), Map.of("upToKg", 20, "charge", 120)), "windows", List.of(Map.of("starts", "09:00", "ends", "12:00", "capacity", 1))));
        var block = Fill.add(d.owner, AREA, Map.of("name", "Block", "places", "Banani Block C,1213", "charges", List.of(Map.of("charge", 10))));
        var light = d.job("weight", 5);
        assertThat(d.text(light, "areaId")).isEqualTo(town);
        assertThat(n(d.values(JOB, light).get("charge"))).isEqualByComparingTo("60.5");
        assertThat(n(d.values(JOB, d.job("weight", "5.1")).get("charge"))).isEqualByComparingTo("120");
        assertThat(d.values(JOB, d.job("weight", 21)).get("charge").isNull()).isTrue();
        assertThat(n(d.values(JOB, d.job("weight", 21, "goodsValue", 1000)).get("charge"))).isZero();
        // The longer name wins, and part of a word is no match.
        assertThat(d.text(d.job("address", "7 Lane, banani block c"), "areaId")).isEqualTo(block);
        assertThat(d.values(JOB, d.job("address", "Bananipur 12134")).get("areaId").isNull()).isTrue();
        // A charge typed by hand stays.
        assertThat(n(d.values(JOB, d.job("weight", 5, "charge", 7)).get("charge"))).isEqualByComparingTo("7");
        var view = d.view(light);
        assertThat(view.get("warnings").toString()).contains("Town is full on this day").contains("1 places");
        var at = d.job("windowFrom", "10:00", "windowTo", "11:00");
        assertThat(d.view(at).get("warnings").toString()).contains("not one of the times of Town: 09:00 to 12:00");
        // Without its own place the job is shown in the middle of its area.
        var near = d.job("lat", null, "lng", null, "address", "Somewhere, 1213 Banani");
        assertThat(d.values(JOB, near).get("lat").isNull()).isTrue();
        // The same address again is found on the map.
        assertThat(d.values(JOB, d.job("lat", null, "lng", null)).get("lat").asString()).startsWith("23.79");
        d.owner.post("/api/records/" + JOB, with("recipient", "A", "address", "B", "windowFrom", "12:00", "windowTo", "9")).is(422);
        d.owner.post("/api/records/" + JOB, with("recipient", "A", "address", "B", "cashDue", "0.001")).is(422);
        d.owner.post("/api/records/" + JOB, with("recipient", "A", "address", "B", "lat", 91, "lng", 1)).is(422);
    }

    @Test
    void theContactFillsInTheDoor() {
        var d = new DeliveryDesk(signUp("Contacts"));
        var contact = Fill.add(d.owner, "contacts.contact", Map.of("name", "Nila Roy", "kind", "PERSON", "customer", true, "phone", "+880 1700 1", "email", "nila@example.test",
                "addresses", List.of(Map.of("purpose", "BILLING", "line1", "Bank Street", "city", "Dhaka"), Map.of("purpose", "DELIVERY", "line1", "Lake Road 4", "city", "Dhaka"))));
        var id = Fill.add(d.owner, JOB, Map.of("contactId", contact));
        var job = d.values(JOB, id);
        assertThat(List.of(job.get("recipient").asString(), job.get("phone").asString(), job.get("email").asString(), job.get("address").asString())).containsExactly("Nila Roy", "+880 1700 1", "nila@example.test", "Lake Road 4, Dhaka");
        assertThat(job.get("number").asString()).startsWith("DRP");
        assertThat(d.view(id).get("parcels")).hasSize(1);
        assertThat(d.view(id).get("parcels").get(0).get("place").asString()).isEqualTo("DEPOT");
    }

    @Test
    void aDriverSeesOnlyTheirOwnWork() {
        var d = new DeliveryDesk(signUp("Own work"));
        Browser ann = addMember(d.owner, "Staff"), bob = addMember(d.owner, "Staff"), none = addMember(d.owner, "Staff");
        String a = d.driver("Ann Lee", ann), b = d.driver("Bob Ray", bob), one = d.job("proof", "CODE"), two = d.job();
        String first = d.route(a, one), second = d.route(b, two);
        var mine = ann.get("/api/delivery/drive").ok().body();
        assertThat(mine.get("routes")).hasSize(1);
        assertThat(mine.get("routes").get(0).get("stops")).hasSize(1);
        assertThat(mine.toString()).doesNotContain(two).doesNotContain("doorCode");
        ann.get("/api/records/" + JOB + "/" + one).ok();
        ann.get("/api/records/" + JOB + "/" + two).is(404);
        ann.get("/api/delivery/jobs/" + two).is(404);
        assertThat(ann.get("/api/delivery/jobs/" + one).ok().body().get("code").isNull()).isTrue();
        assertThat(ann.get("/api/delivery/jobs/" + one).ok().body().get("track").isNull()).isTrue();
        assertThat(d.view(one).get("code").asString()).matches("[0-9]{4}");
        for (var path : List.of("board", "cash", "cash/" + a, "settings")) ann.get("/api/delivery/" + path).is(403);
        ann.post("/api/delivery/assign", with("driver", a, "date", d.today(), "jobs", List.of(two), "handed", false)).is(403);
        ann.get("/api/reports/delivery.on_time").is(403);
        ann.put("/api/records/" + JOB + "/" + one, Map.of("version", 1, "values", Map.of("cashDue", 0))).is(403);
        send(bob, "START", "routeId", second).ok();
        send(ann, "START", "routeId", second).is(404);
        send(ann, "DONE", "stopId", d.stop(second, two)).is(404);
        assertThat(none.get("/api/delivery/drive").ok().body().get("me").isNull()).isTrue();
        send(none, "START", "routeId", first).is(403);
        // Taken off the route, the driver no longer sees it.
        d.owner.post("/api/delivery/jobs/" + one + "/off", Map.of("back", false)).ok();
        ann.get("/api/records/" + JOB + "/" + one).is(404);
    }

    @Test
    void aWholeDay() {
        var d = new DeliveryDesk(signUp("Whole day"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann Lee", ann);
        var email = newEmail();
        String one = d.job("email", email, "cashDue", 250, "parcels", 2, "windowTo", "23:30"), two = d.job("recipient", "Omar", "lat", "23.75"), three = d.job("recipient", "Never reached");
        var route = d.route(driver, one, two, three);
        assertThat(mails(email)).containsExactly("Your delivery is planned: " + d.text(one, "number"));
        send(ann, "ARRIVE", "stopId", d.stop(route, one)).is(409);
        send(ann, "ACCEPT", "routeId", route).ok();
        send(ann, "START", "routeId", route).ok();
        assertThat(d.text(one, "state")).isEqualTo("OUT");
        assertThat(d.count("parcel", "driver_id = ?::uuid", driver)).isEqualTo(4);
        assertThat(mails(email)).hasSize(2);
        send(ann, "ARRIVE", "stopId", d.stop(route, one)).ok();
        send(ann, "DONE", "stopId", d.stop(route, one)).is(422);
        send(ann, "DONE", "stopId", d.stop(route, one), "cash", 251).is(422);
        send(ann, "DONE", "stopId", d.stop(route, one), "cash", 200).is(422);
        send(ann, "DONE", "stopId", d.stop(route, one), "cash", 200, "note", "The rest tomorrow", "receivedBy", "Her brother").ok();
        send(ann, "FAILED", "stopId", d.stop(route, two)).is(422);
        send(ann, "FAILED", "stopId", d.stop(route, two), "reasonId", d.reason, "note", "Dark house").ok();
        assertThat(d.text(two, "state")).isEqualTo("FAILED");
        // Failed, but the parcel is still in the bag.
        assertThat(d.view(two).get("parcels").get(0).get("place").asString()).isEqualTo("DRIVER");
        assertThat(send(ann, "END", "routeId", route).ok().body().get("note").asString()).contains("1 job was not done");
        assertThat(d.count("parcel", "driver_id IS NOT NULL")).isZero();
        assertThat(d.text(three, "state")).isEqualTo("NEW");
        assertThat(d.text(one, "receivedBy")).isEqualTo("Her brother");
        assertThat(mails(email)).hasSize(3);
        // The next step for the failed one.
        d.step(JOB, two, "again").ok();
        assertThat(d.text(two, "state")).isEqualTo("NEW");
        var next = d.route(driver, two);
        assertThat(next).isNotEqualTo(route);
        d.step(JOB, one, "cancel").is(409);
        d.owner.put("/api/records/" + JOB + "/" + one, Map.of("version", d.owner.get("/api/records/" + JOB + "/" + one).ok().body().get("record").get("version").asInt(), "values", Map.of("cashDue", 0))).is(422);
    }

    @Test
    void theSameActionCountsOnce() throws Exception {
        var d = new DeliveryDesk(signUp("Once"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann Lee", ann);
        var job = d.job("cashDue", 90);
        var route = d.route(driver, job);
        var start = act("START", "routeId", route);
        for (var a : together(List.of(() -> send(ann, start), () -> send(ann, start), () -> send(ann, start)))) a.ok();
        var stop = d.stop(route, job);
        var done = act("DONE", "stopId", stop, "cash", 90, "photos", List.of(PNG));
        for (var a : together(List.of(() -> send(ann, done), () -> send(ann, done), () -> send(ann, done), () -> send(ann, done)))) a.ok();
        assertThat(send(ann, done).ok().body().get("again").asBoolean()).isTrue();
        // Two phones, so two keys for the same stop.
        assertThat(send(ann, "DONE", "stopId", stop, "cash", 90).ok().body().get("note").asString()).contains("finished already");
        send(ann, "FAILED", "stopId", stop, "reasonId", d.reason).is(409);
        assertThat(d.count("attempt", "job_id = ?::uuid", job)).isEqualTo(1);
        assertThat(d.count("cash_entry", "job_id = ?::uuid", job)).isEqualTo(1);
        assertThat(d.count("proof", "job_id = ?::uuid", job)).isEqualTo(1);
        assertThat(n(d.purse(driver).get("held"))).isEqualByComparingTo("90");
        var picture = d.view(job).get("attempts").get(0).get("proofs").get(0).get("id").asString();
        assertThat(ann.download("GET", "/api/delivery/proofs/" + picture, null).body()).isEqualTo(java.util.Base64.getDecoder().decode(PNG));
        var bob = addMember(d.owner, "Staff");
        d.driver("Bob Ray", bob);
        bob.get("/api/delivery/proofs/" + picture).is(404);
        signUp("Other company").get("/api/delivery/proofs/" + picture).is(404);
        // A key of one driver is no way to learn about another.
        send(bob, done).is(409);
    }

    @Test
    void workFromAPhoneWithoutAConnectionKeepsItsTimes() {
        var d = new DeliveryDesk(signUp("Offline"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann Lee", ann);
        String email = newEmail(), one = d.job("email", email), two = d.job(), three = d.job();
        var route = d.route(driver, one, two, three);
        String first = d.stop(route, one), second = d.stop(route, two), third = d.stop(route, three);
        send(ann, "START", "routeId", route, "at", ago(180)).ok();
        // Nobody hears three hours later that the driver has just left.
        assertThat(mails(email)).hasSize(1);
        var at = ago(150);
        send(ann, "ARRIVE", "stopId", first, "at", at).ok();
        send(ann, "DONE", "stopId", first, "at", ago(140)).ok();
        // Clocks that are far off.
        send(ann, "DONE", "stopId", second, "at", "2041-01-01T00:00:00Z").ok();
        send(ann, "DONE", "stopId", third, "at", "1999-01-01T00:00:00Z").ok();
        assertThat(d.count("stop", "id = ?::uuid AND arrived_at = ?::timestamptz", first, at)).isEqualTo(1);
        assertThat(d.count("attempt", "stop_id = ?::uuid AND at > now() - interval '1 minute' AND at <= now()", second)).isEqualTo(1);
        assertThat(d.count("attempt", "stop_id = ?::uuid AND at > now() - interval '181 minutes'", third)).isEqualTo(1);
        assertThat(d.count("phone_action", "phone_at LIKE '1999%'")).isEqualTo(1);
        boolean late = false;
        for (var e : d.view(one).get("events")) late |= e.get("kind").asString().equals("DONE") && e.get("late").asBoolean();
        assertThat(late).isTrue();
    }

    @Test
    void whatReallyHappenedWinsOverALaterPlan() {
        var d = new DeliveryDesk(signUp("Changes"));
        Browser ann = addMember(d.owner, "Staff"), bob = addMember(d.owner, "Staff");
        String a = d.driver("Ann Lee", ann), b = d.driver("Bob Ray", bob), one = d.job("cashDue", 30), two = d.job(), three = d.job();
        String route = d.route(a, one, two, three), first = d.stop(route, one), second = d.stop(route, two), third = d.stop(route, three);
        send(ann, "START", "routeId", route, "at", ago(60)).ok();
        // The office moves things while the phone of the driver has no connection.
        d.owner.post("/api/delivery/jobs/" + one + "/off", Map.of("back", false)).is(409);
        d.owner.post("/api/delivery/jobs/" + one + "/off", Map.of("back", true)).ok();
        var other = d.route(b, one);
        assertThat(d.count("stop", "job_id = ?::uuid AND state = 'OPEN'", one)).isEqualTo(1);
        // But the driver was at the door already.
        assertThat(send(ann, "DONE", "stopId", first, "cash", 30, "at", ago(30)).ok().body().get("note").asString()).contains("taken this stop off");
        assertThat(d.text(one, "state")).isEqualTo("DONE");
        assertThat(d.values(JOB, one).get("driverId").asString()).isEqualTo(a);
        assertThat(d.count("stop", "job_id = ?::uuid AND state = 'OPEN'", one)).isZero();
        send(bob, "START", "routeId", other).is(409);
        assertThat(n(d.purse(a).get("held"))).isEqualByComparingTo("30");

        // Failed at the door, but moved meanwhile: the new plan stays.
        d.owner.post("/api/delivery/jobs/" + two + "/off", Map.of("back", true)).ok();
        d.route(b, two);
        send(ann, "FAILED", "stopId", second, "reasonId", d.reason).ok();
        assertThat(d.text(two, "state")).isEqualTo("PLANNED");
        // Delivered by the second driver, so the first one cannot have done it too.
        send(bob, "START", "routeId", other).ok();
        send(bob, "DONE", "stopId", d.stop(other, two)).ok();
        d.owner.post("/api/delivery/jobs/" + three + "/off", Map.of("back", true)).ok();
        var running = d.route(b, three);
        assertThat(running).isEqualTo(other);
        assertThat(d.text(three, "state")).isEqualTo("OUT");
        send(bob, "DONE", "stopId", d.stop(other, three)).ok();
        var refused = send(ann, "DONE", "stopId", third).is(409);
        assertThat(refused.body().toString()).contains("was delivered by Bob Ray already");
        assertThat(d.count("attempt", "job_id = ?::uuid", three)).isEqualTo(1);
        // Nothing of a refused action is kept, so it can be sent again after a talk with the office.
        assertThat(d.count("phone_action", "kind = 'DONE' AND driver_id = ?::uuid", a)).isEqualTo(1);
    }

    @Test
    void aParcelIsWithOneDriver() throws Exception {
        var d = new DeliveryDesk(signUp("One place"));
        Browser ann = addMember(d.owner, "Staff"), bob = addMember(d.owner, "Staff");
        String a = d.driver("Ann Lee", ann), b = d.driver("Bob Ray", bob), one = d.job(), two = d.job(), three = d.job();
        // Everybody wants the same job at the same moment.
        var answers = together(List.of(() -> d.assign(a, one), () -> d.assign(b, one), () -> d.assign(a, one), () -> d.assign(b, one)));
        assertThat(answers).allMatch(x -> x.status() == 200 || x.status() == 409);
        assertThat(d.count("stop", "job_id = ?::uuid AND state = 'OPEN'", one)).isEqualTo(1);
        assertThat(d.count("route", "date = ?::date", d.today())).isLessThanOrEqualTo(2);

        d.route(a, one);
        var from = d.route(a, two);
        send(ann, "START", "routeId", from).ok();
        assertThat(d.assign(b, two).is(409).body().toString()).contains("on the way with Ann Lee");
        var hand = with("driver", b, "date", d.today(), "jobs", List.of(two), "handed", true);
        d.owner.post("/api/delivery/assign", hand).is(409);
        d.route(b, three);
        send(bob, "START", "routeId", d.text(three, "routeId")).ok();
        d.owner.post("/api/delivery/assign", hand).ok();
        assertThat(d.count("parcel", "job_id = ?::uuid AND driver_id = ?::uuid", two, b)).isEqualTo(1);
        assertThat(d.text(two, "driverId")).isEqualTo(b);
        // The database itself refuses two places, and rewriting what happened.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> everything().sql("UPDATE delivery.parcel SET place = 'DEPOT' WHERE job_id = ?::uuid").param(two).update()).hasMessageContaining("one_place");
        assertThat(everything().sql("SELECT has_table_privilege('modulyard_app', 'delivery.cash_entry', 'UPDATE') OR has_table_privilege('modulyard_app', 'delivery.cash_entry', 'DELETE')").query(Boolean.class).single()).isFalse();
    }

    @Test
    void theOrderOfStopsIsCheckedAndShortened() {
        var d = new DeliveryDesk(signUp("Order"));
        var driver = d.driver("Ann Lee", null);
        String far = d.job("lat", "23.60", "lng", "90.40"), near = d.job("lat", "23.78", "lng", "90.40"), middle = d.job("lat", "23.70", "lng", "90.40", "windowTo", "09:05");
        var route = d.route(driver, far, near, middle);
        var before = d.owner.get("/api/delivery/routes/" + route).ok().body();
        assertThat(before.get("stops").toString()).contains("the customer expects it before 09:05");
        d.owner.post("/api/delivery/routes/" + route + "/shortest").ok();
        var after = d.owner.get("/api/delivery/routes/" + route).ok().body();
        assertThat(n(after.get("km"))).isLessThanOrEqualTo(n(before.get("km"))).isBetween(new BigDecimal("44"), new BigDecimal("45"));
        var ids = new ArrayList<String>();
        after.get("stops").forEach(s -> ids.add(s.get("id").asString()));
        d.owner.post("/api/delivery/routes/" + route + "/order", Map.of("stops", ids.reversed())).ok();
        assertThat(d.owner.get("/api/delivery/routes/" + route).ok().body().get("stops").get(0).get("id").asString()).isEqualTo(ids.getLast());
        // Someone else added a stop after this screen was opened.
        d.route(driver, d.job());
        d.owner.post("/api/delivery/routes/" + route + "/order", Map.of("stops", ids)).is(409);
        d.owner.post("/api/delivery/routes/" + route + "/order", Map.of("stops", List.of(ids.get(0), ids.get(0), ids.get(1)))).is(409);
        d.step(ROUTE, route, "cancel").is(409);
        for (var j : List.of(far, near, middle)) d.owner.post("/api/delivery/jobs/" + j + "/off", Map.of("back", false)).ok();
    }

    @Test
    void theBestDriverIsSuggestedWithReasons() {
        var d = new DeliveryDesk(signUp("Suggest"));
        var bike = Fill.add(d.owner, VEHICLE, Map.of("name", "Bike", "mostKg", 10));
        var van = Fill.add(d.owner, VEHICLE, Map.of("name", "Van", "mostKg", 500));
        d.driver("Off today", null, "off", List.of(Map.of("fromDate", d.today(), "why", "Holiday")));
        String small = d.driver("Small bike", null, "vehicleId", bike), big = d.driver("Big van", null, "vehicleId", van);
        var heavy = d.job("weight", 80);
        var found = d.owner.get("/api/delivery/jobs/" + heavy + "/drivers?date=" + d.today()).ok().body();
        assertThat(found.get(0).get("driver").asString()).isEqualTo(big);
        assertThat(found.toString()).contains("Too heavy for Bike: 80 of 10 kg").contains("Is off on this day: Holiday").contains("Has room in Van");
        // It is allowed all the same, with a warning.
        var route = d.route(small, heavy);
        assertThat(d.owner.get("/api/delivery/routes/" + route).ok().body().get("warnings").toString()).contains("Too heavy: 80 kg on board, and Bike may carry 10 kg");
        d.owner.post("/api/delivery/assign", with("driver", small, "date", d.today().minusDays(1), "jobs", List.of(d.job()), "handed", false)).is(422);
    }

    @Test
    void proofIsAsked() {
        var d = new DeliveryDesk(signUp("Proof"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann Lee", ann);
        String photo = d.job("proof", "PHOTO"), signature = d.job("proof", "SIGNATURE"), code = d.job("proof", "CODE"), barcode = d.job("proof", "BARCODE", "parcels", 2), any = d.job("proof", "ANY");
        var route = d.route(driver, photo, signature, code, barcode, any);
        send(ann, "START", "routeId", route).ok();
        for (var j : List.of(photo, signature, code, barcode, any)) send(ann, "DONE", "stopId", d.stop(route, j)).is(422);
        send(ann, "DONE", "stopId", d.stop(route, photo), "signature", PNG).is(422);
        send(ann, "DONE", "stopId", d.stop(route, photo), "photos", List.of("bm90IGEgcGljdHVyZQ==")).is(422);
        send(ann, "DONE", "stopId", d.stop(route, photo), "photos", List.of(JPEG)).ok();
        send(ann, "DONE", "stopId", d.stop(route, signature), "signature", PNG).ok();
        var right = d.view(code).get("code").asString();
        send(ann, "DONE", "stopId", d.stop(route, code), "code", right.equals("0000") ? "0001" : "0000").is(422);
        send(ann, "DONE", "stopId", d.stop(route, code), "code", right).ok();
        var number = d.text(barcode, "number");
        send(ann, "DONE", "stopId", d.stop(route, barcode), "barcodes", List.of(number + "-1")).is(422);
        send(ann, "DONE", "stopId", d.stop(route, barcode), "barcodes", List.of(number + "-1", number.toLowerCase() + "-2")).ok();
        // The office may finish it later without a proof, and it shows.
        d.owner.post("/api/delivery/routes/" + route + "/act", act("DONE", "stopId", d.stop(route, any))).ok();
        assertThat(d.view(any).get("events").toString()).contains("saved by the office");
        assertThat(d.count("proof", "true")).isEqualTo(4);
    }

    @Test
    void cashAlwaysAddsUp() throws Exception {
        var d = new DeliveryDesk(signUp("Cash"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann Lee", ann);
        String one = d.job("cashDue", "100.25"), two = d.job("cashDue", 50);
        var route = d.route(driver, one, two);
        send(ann, "START", "routeId", route).ok();
        send(ann, "DONE", "stopId", d.stop(route, one), "cash", "100.25").ok();
        d.owner.post("/api/delivery/handovers", Map.of("driver", driver, "amount", 101, "key", UUID.randomUUID())).is(422);
        d.owner.post("/api/delivery/handovers", Map.of("driver", driver, "amount", 0, "key", UUID.randomUUID())).is(422);
        ann.post("/api/delivery/handovers", Map.of("driver", driver, "amount", 1, "key", UUID.randomUUID())).is(403);
        // Clicked twice, and two people at once: only what is there can be taken.
        var same = Map.of("driver", driver, "amount", 60, "key", UUID.randomUUID());
        var answers = together(List.of(() -> d.owner.post("/api/delivery/handovers", same), () -> d.owner.post("/api/delivery/handovers", same), () -> d.owner.post("/api/delivery/handovers", Map.of("driver", driver, "amount", 60, "key", UUID.randomUUID())),
                () -> send(ann, "DONE", "stopId", d.stop(route, two), "cash", 50)));
        assertThat(answers).allMatch(x -> x.status() == 200 || x.status() == 422);
        add(d, driver, "150.25");
        long taken = d.count("handover", "state = 'DONE'");
        assertThat(taken).isBetween(1L, 2L);
        assertThat(n(d.purse(driver).get("held"))).isEqualByComparingTo(new BigDecimal("150.25").subtract(BigDecimal.valueOf(60 * taken)));

        // The driver typed too much.
        d.owner.post("/api/delivery/jobs/" + one + "/cash", Map.of("amount", 90, "why", "")).is(422);
        d.owner.post("/api/delivery/jobs/" + one + "/cash", Map.of("amount", 90, "why", "Typed wrong")).ok();
        add(d, driver, "140");
        assertThat(n(d.values(JOB, one).get("cashCollected"))).isEqualByComparingTo("90");
        var rest = d.purse(driver).get("held").asString();
        var last = d.owner.post("/api/delivery/handovers", Map.of("driver", driver, "amount", rest, "key", UUID.randomUUID())).ok().body().get("id").asString();
        assertThat(d.owner.post("/api/delivery/jobs/" + one + "/cash", Map.of("amount", 10, "why", "Less")).is(409).body().toString()).contains("Cancel the handover first");
        d.owner.delete("/api/records/" + DRIVER + "/" + driver);
        d.step(HANDOVER, last, "cancel").ok();
        d.step(HANDOVER, last, "cancel").is(409);
        assertThat(n(d.purse(driver).get("held"))).isEqualByComparingTo(rest);
        add(d, driver, "140");
        var report = d.owner.get("/api/reports/delivery.cash?from=" + d.today() + "&to=" + d.today()).ok().body().toString();
        assertThat(report).contains("Ann Lee").contains("140");
    }

    /** Collected is handed over plus still held, in our answers and in the rows. */
    private static void add(DeliveryDesk d, String driver, String collected) {
        var p = d.purse(driver);
        assertThat(n(p.get("collected"))).isEqualByComparingTo(collected).isEqualByComparingTo(n(p.get("handedOver")).add(n(p.get("held"))));
        assertThat(everything().sql("SELECT sum(amount) FILTER (WHERE kind = 'COLLECTED') FROM delivery.cash_entry WHERE driver_id = ?::uuid").param(driver).query(BigDecimal.class).single()).isEqualByComparingTo(collected);
        assertThat(everything().sql("SELECT sum(cash_collected) FROM delivery.job WHERE driver_id = ?::uuid").param(driver).query(BigDecimal.class).single()).isEqualByComparingTo(collected);
    }

    @Test
    void placesAreKeptOnlyDuringARouteAndNotForLong() {
        var d = new DeliveryDesk(signUp("Places"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann Lee", ann);
        var job = d.job();
        var route = d.route(driver, job);
        var spot = with("route", route, "spots", List.of(with("at", ago(20), "lat", 23.8, "lng", 90.4), with("at", ago(10), "lat", 23.81, "lng", 90.4), with("at", ago(90), "lat", 23.9, "lng", 90.4), with("at", "2040-01-01T00:00:00Z", "lat", 1, "lng", 1), with("at", ago(5), "lat", 200, "lng", 1), with("at", "x", "lat", 1, "lng", 1)));
        ann.put("/api/delivery/drive/share", Map.of("on", true)).ok();
        assertThat(ann.post("/api/delivery/drive/spots", spot).ok().body().get("kept").asInt()).isZero();
        send(ann, "START", "routeId", route, "at", ago(30)).ok();
        ann.put("/api/delivery/drive/share", Map.of("on", false)).ok();
        assertThat(ann.post("/api/delivery/drive/spots", spot).ok().body().get("kept").asInt()).isZero();
        ann.put("/api/delivery/drive/share", Map.of("on", true)).ok();
        assertThat(ann.post("/api/delivery/drive/spots", spot).ok().body().get("kept").asInt()).isEqualTo(2);
        assertThat(ann.post("/api/delivery/drive/spots", spot).ok().body().get("kept").asInt()).isZero();
        assertThat(d.board().get("here").get(0).get("lat").asDouble()).isEqualTo(23.81);
        // Nobody else can switch it on.
        d.owner.put("/api/records/" + DRIVER + "/" + driver, Map.of("version", d.owner.get("/api/records/" + DRIVER + "/" + driver).ok().body().get("record").get("version").asInt(), "values", Map.of("shareLocation", true)));
        send(ann, "DONE", "stopId", d.stop(route, job), "lat", "23.79", "lng", "90.41").ok();
        send(ann, "END", "routeId", route).ok();
        assertThat(n(d.values(ROUTE, route).get("phoneKm"))).isEqualByComparingTo("1.1");
        assertThat(ann.post("/api/delivery/drive/spots", with("route", route, "spots", List.of(with("at", java.time.Instant.now().plusSeconds(60).toString(), "lat", 1, "lng", 1)))).ok().body().get("kept").asInt()).isZero();

        everything().sql("UPDATE delivery.location SET at = at - interval '13 days' WHERE route_id = ?::uuid").param(route).update();
        d.owner.daily();
        assertThat(d.count("location", "true")).isEqualTo(2);
        everything().sql("UPDATE delivery.location SET at = at - interval '2 days' WHERE route_id = ?::uuid").param(route).update();
        everything().sql("UPDATE delivery.attempt SET at = at - interval '15 days' WHERE route_id = ?::uuid").param(route).update();
        d.owner.daily();
        assertThat(d.count("location", "true")).isZero();
        assertThat(d.count("attempt", "lat IS NOT NULL")).isZero();
        assertThat(n(d.values(ROUTE, route).get("phoneKm"))).isEqualByComparingTo("1.1");
    }

    @Test
    void theTrackingLinkShowsOneParcelOnly() {
        var d = new DeliveryDesk(signUp("Tracking"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann Secretname", ann, "phone", "+880 555");
        String mine = d.job("recipient", "Rima Das", "address", "Hidden Street 9", "phone", "+880 777", "cashDue", 40, "note", "Difficult customer", "proof", "CODE"), other = d.job("recipient", "Omar Neighbour");
        var route = d.route(driver, mine, other);
        var link = d.view(mine).get("track").asString();
        assertThat(link).startsWith("http://web.test/open/delivery/");
        var path = "/api/open/delivery/" + link.substring(link.lastIndexOf('/') + 1);
        var visitor = new Browser();
        assertThat(visitor.get(path).ok().body().get("driver").isNull()).isTrue();
        send(ann, "START", "routeId", route).ok();
        var seen = visitor.get(path).ok().body();
        assertThat(seen.get("driver").asString()).isEqualTo("Ann");
        assertThat(seen.get("cash").asString()).contains("40");
        assertThat(seen.get("expected").asString()).matches("[0-9]{2}:[0-9]{2}");
        assertThat(seen.toString()).doesNotContain("Omar", "Secretname", "Hidden", "555", "777", "Difficult", d.view(mine).get("code").asString() + "\"", d.text(other, "number"), "Rima");
        assertThat(visitor.download("GET", path, null).headers().firstValue("X-Robots-Tag")).hasValue("noindex, nofollow");
        for (var wrong : List.of("x", "A".repeat(54), link.substring(link.lastIndexOf('/') + 1, link.length() - 2) + "zz")) visitor.get("/api/open/delivery/" + wrong).is(404);
        send(ann, "DONE", "stopId", d.stop(route, other)).ok();
        send(ann, "FAILED", "stopId", d.stop(route, mine), "reasonId", d.reason, "note", "Rude man at the door").ok();
        assertThat(visitor.get(path).ok().body().get("because").asString()).isEqualTo("Nobody at home");
        assertThat(visitor.get(path).ok().body().toString()).doesNotContain("Rude");
        // Some time after the end the link stops.
        d.step(JOB, mine, "back").ok();
        d.step(JOB, mine, "return").ok();
        assertThat(visitor.get(path).ok().body().get("state").asString()).isEqualTo("RETURNED");
        everything().sql("UPDATE delivery.event SET saved_at = saved_at - interval '31 days' WHERE job_id = ?::uuid").param(mine).update();
        visitor.get(path).is(404);
        // A transfer has no customer.
        var move = d.view(d.job("kind", "TRANSFER")).get("track").asString();
        visitor.get("/api/open/delivery/" + move.substring(move.lastIndexOf('/') + 1)).is(404);
    }

    @Test
    void aLateDeliverySaysWhy() {
        var d = new DeliveryDesk(signUp("Late"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann Lee", ann);
        var time = java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(d.zone);
        var now = java.time.Instant.now();
        d.settings("startTime", time.format(now.minusSeconds(120 * 60))).ok();
        String slow = d.job("recipient", "Slow shop", "lat", "23.80", "lng", "90.40"), mine = d.job("lat", "23.80", "lng", "90.40", "windowTo", time.format(now.minusSeconds(60 * 60)));
        var route = d.route(driver, slow, mine);
        send(ann, "START", "routeId", route, "at", ago(120)).ok();
        send(ann, "ARRIVE", "stopId", d.stop(route, slow), "at", ago(120)).ok();
        send(ann, "DONE", "stopId", d.stop(route, slow), "at", ago(40)).ok();
        send(ann, "ARRIVE", "stopId", d.stop(route, mine), "at", ago(38)).ok();
        send(ann, "DONE", "stopId", d.stop(route, mine), "at", ago(35)).ok();
        var delay = d.view(mine).get("delay");
        assertThat(delay.get("minutes").asInt()).isBetween(24, 27);
        assertThat(delay.get("summary").asString()).contains("Slow shop) took 80 minutes instead of 5");
        assertThat(d.view(slow).get("delay").isNull()).isTrue();

        // Added on the way and done first.
        var bob = addMember(d.owner, "Staff");
        var second = d.driver("Bob Ray", bob);
        String waits = d.job("windowTo", time.format(now.minusSeconds(30 * 60)), "lat", "23.80", "lng", "90.40");
        var other = d.route(second, waits);
        send(bob, "START", "routeId", other, "at", ago(119)).ok();
        var extra = d.job("recipient", "Extra stop", "lat", "23.80", "lng", "90.40");
        d.route(second, extra);
        send(bob, "ARRIVE", "stopId", d.stop(other, extra), "at", ago(60)).ok();
        send(bob, "DONE", "stopId", d.stop(other, extra), "at", ago(20)).ok();
        send(bob, "DONE", "stopId", d.stop(other, waits), "at", ago(15)).ok();
        assertThat(d.view(waits).get("delay").get("summary").asString()).contains("Extra stop) was added after the route had started");
        // Never on a route at all.
        var forgotten = d.job("windowTo", time.format(now.minusSeconds(10 * 60)));
        assertThat(d.view(forgotten).get("delay").get("summary").asString()).isEqualTo("It is not on a route yet.");
        var report = d.owner.get("/api/reports/delivery.on_time?from=" + d.today() + "&to=" + d.today() + "&by=DRIVER").ok().body().toString();
        assertThat(report).contains("Ann Lee").contains("Bob Ray");
        for (var r : List.of("failed", "cost", "distance", "cash")) d.owner.get("/api/reports/delivery." + r + "?from=" + d.today() + "&to=" + d.today()).ok();
        for (var by : List.of("AREA", "DAY")) d.owner.get("/api/reports/delivery.on_time?by=" + by).ok();
        for (var by : List.of("AREA", "DRIVER")) d.owner.get("/api/reports/delivery.failed?by=" + by).ok();
        for (var by : List.of("DRIVER", "VEHICLE")) d.owner.get("/api/reports/delivery.cost?by=" + by).ok();
    }

    @Test
    void aReturnIsCollected() {
        var d = new DeliveryDesk(signUp("Collect"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann Lee", ann);
        var job = d.job("kind", "COLLECT");
        assertThat(d.view(job).get("parcels").get(0).get("place").asString()).isEqualTo("CUSTOMER");
        var route = d.route(driver, job);
        send(ann, "START", "routeId", route).ok();
        assertThat(d.view(job).get("parcels").get(0).get("place").asString()).isEqualTo("CUSTOMER");
        send(ann, "DONE", "stopId", d.stop(route, job)).ok();
        assertThat(d.view(job).get("parcels").get(0).get("driver").asString()).isEqualTo("Ann Lee");
        send(ann, "END", "routeId", route).ok();
        assertThat(d.view(job).get("parcels").get(0).get("place").asString()).isEqualTo("DEPOT");
    }

    @Test
    void jobsComeFromAFileAndCompaniesStayApart() {
        var d = new DeliveryDesk(signUp("Files"));
        var other = new DeliveryDesk(signUp("Files too"));
        var job = d.job();
        other.owner.get("/api/delivery/jobs/" + job).is(404);
        other.owner.post("/api/delivery/assign", with("driver", other.driver("Bob", null), "date", other.today(), "jobs", List.of(job), "handed", false)).is(404);
        var many = new HashMap<String, Object>(Map.of("recipient", "Row", "address", "Road 1"));
        for (int i = 0; i < 3; i++) Fill.add(other.owner, JOB, many);
        assertThat(other.board().get("waiting")).hasSize(3);
        assertThat(d.board().get("waiting")).hasSize(1);
        assertThat(d.owner.get("/api/delivery/sources/inventory.unknown/" + job).status()).isEqualTo(404);
        worker.runWaiting();
    }

    @Test
    void customersChooseAnotherDayWhileNobodyIsOnTheWay() {
        var d = new DeliveryDesk(signUp("Another day"));
        var ann = addMember(d.owner, "Staff");
        var driver = d.driver("Ann", ann);
        var day = d.today().plusDays(2);
        var area = Fill.add(d.owner, DeliveryDesk.AREA, Map.of("name", "Banani", "places", "Banani", "windows", List.of(Map.of("weekday", day.getDayOfWeek().name(), "starts", "09:00", "ends", "12:00", "capacity", 1), Map.of("weekday", day.getDayOfWeek().name(), "starts", "14:00", "ends", "18:00"))));
        var job = d.job();
        assertThat(d.text(job, "areaId")).isEqualTo(area);
        var route = d.route(driver, job);
        var link = d.view(job).get("track").asString();
        var path = "/api/open/delivery/" + link.substring(link.lastIndexOf('/') + 1);
        var visitor = new Browser();
        // The company decides whether customers may do this.
        assertThat(visitor.get(path).ok().body().get("canNote").asBoolean()).isFalse();
        visitor.post(path + "/wish", Map.of("note", "At the gate")).is(409);
        d.settings("pickDay", true).ok();
        var seen = visitor.get(path).ok().body();
        assertThat(seen.get("days").size()).isGreaterThanOrEqualTo(1);
        assertThat(seen.get("days").get(0).get("date").asString()).isEqualTo(day.toString());
        assertThat(seen.get("days").get(0).get("windows").toString()).isEqualTo("[\"09:00 to 12:00\",\"14:00 to 18:00\"]");
        visitor.post(path + "/wish", Map.of("date", day.plusDays(1))).is(409);
        visitor.post(path + "/wish", Map.of("date", day)).is(422);
        var after = visitor.post(path + "/wish", Map.of("date", day, "window", "09:00 to 12:00", "note", "At the gate")).ok().body();
        assertThat(after.get("state").asString()).isEqualTo("NEW");
        assertThat(after.get("note").asString()).isEqualTo("At the gate");
        assertThat(d.text(job, "date")).isEqualTo(day.toString());
        assertThat(d.text(job, "windowFrom")).isEqualTo("09:00");
        assertThat(d.values(DeliveryDesk.JOB, job).get("routeId").isNull()).isTrue();
        assertThat(d.owner.get("/api/delivery/routes/" + route).ok().body().get("stops").size()).isZero();
        // The place is taken now, so the next customer sees only the other time.
        var other = d.view(d.job()).get("track").asString();
        assertThat(visitor.get("/api/open/delivery/" + other.substring(other.lastIndexOf('/') + 1)).ok().body().get("days").get(0).get("windows").toString()).isEqualTo("[\"14:00 to 18:00\"]");
        // Three times is enough.
        visitor.post(path + "/wish", Map.of("date", day, "window", "14:00 to 18:00")).ok();
        visitor.post(path + "/wish", Map.of("date", day.plusDays(7), "window", "14:00 to 18:00")).ok();
        assertThat(visitor.get(path).ok().body().get("days").size()).isZero();
        // Nothing changes any more once the driver has left.
        var last = d.job("areaId", null, "address", "Somewhere else");
        var second = d.route(driver, last);
        send(ann, "START", "routeId", second).ok();
        var gone = d.view(last).get("track").asString();
        visitor.post("/api/open/delivery/" + gone.substring(gone.lastIndexOf('/') + 1) + "/wish", Map.of("note", "Too late")).is(409);
    }

    @Test
    void theVehicleIsCheckedBeforeTheRouteStarts() {
        var d = new DeliveryDesk(signUp("Vehicle check"));
        var ann = addMember(d.owner, "Staff");
        var van = Fill.add(d.owner, DeliveryDesk.VEHICLE, Map.of("name", "Van"));
        var driver = d.driver("Ann", ann, "vehicleId", van);
        d.settings("checkPoints", List.of("Tyres", " Lights ", "")).ok();
        var route = d.route(driver, d.job());
        send(ann, "START", "routeId", route).is(409);
        var mine = ann.get("/api/delivery/drive").ok().body().get("routes").get(0);
        assertThat(mine.get("checkPoints").toString()).isEqualTo("[\"Tyres\",\"Lights\"]");
        assertThat(mine.get("checked").asBoolean()).isFalse();
        send(ann, "CHECK", "routeId", route, "wrong", List.of("Tyres"), "note", "Left mirror is loose").ok();
        assertThat(ann.get("/api/delivery/drive").ok().body().get("routes").get(0).get("checked").asBoolean()).isTrue();
        var check = d.owner.post("/api/records/delivery.vehicle_check/find", Map.of()).ok().body().get("rows").get(0);
        assertThat(check.get("values").get("problems").asString()).isEqualTo("Tyres\nLeft mirror is loose");
        assertThat(d.owner.get("/api/delivery/routes/" + route).ok().body().get("warnings").toString()).contains("problem with Van");
        send(ann, "START", "routeId", route).ok();
        d.step("delivery.vehicle_check", check.get("id").asString(), "solve").ok();
        d.step("delivery.vehicle_check", check.get("id").asString(), "solve").is(409);
        // The office can start a route after a phone call. Without a vehicle there is nothing to check.
        var ben = d.driver("Ben", null, "vehicleId", van);
        var byOffice = d.route(ben, d.job());
        assertThat(d.owner.get("/api/delivery/routes/" + byOffice).ok().body().get("warnings").toString()).doesNotContain("problem with Van");
        d.owner.post("/api/delivery/routes/" + byOffice + "/act", DeliveryDesk.act("START")).ok();
    }

    @Test
    void driversEarnByTheirOwnRateAndClaimsAreAnswered() {
        var owner = signUp("Pay and claims");
        var d = new DeliveryDesk(owner);
        var ann = addMember(owner, "Staff");
        var driver = d.driver("Ann", ann);
        var email = newEmail();
        String one = d.job("email", email), two = d.job();
        Fill.add(owner, "delivery.pay_rate", Map.of("name", "Everybody", "fromDate", d.today().minusDays(9), "perStop", 100));
        Fill.add(owner, "delivery.pay_rate", Map.of("name", "Ann", "driverId", driver, "fromDate", d.today().minusDays(5), "perStop", 3, "perFailed", 1, "perRoute", 10));
        owner.post("/api/records/delivery.pay_rate", Map.of("name", "Later", "driverId", driver, "fromDate", d.today().minusDays(5), "perStop", 9)).is(422);
        owner.post("/api/records/delivery.pay_rate", Map.of("name", "Nothing", "fromDate", d.today())).is(422);
        var route = d.route(driver, one, two);
        send(ann, "START", "routeId", route).ok();
        send(ann, "DONE", "stopId", d.stop(route, one)).ok();
        send(ann, "FAILED", "stopId", d.stop(route, two), "reasonId", d.reason).ok();
        everything().sql("UPDATE delivery.route SET state = 'DONE', ended_at = started_at WHERE id = ?::uuid").param(route).update();
        var row = owner.get("/api/reports/delivery.pay?from=" + d.today() + "&to=" + d.today()).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(new java.math.BigDecimal(row.get(7).asString())).isEqualByComparingTo("14");
        ann.get("/api/reports/delivery.pay").is(403);
        ann.post("/api/records/delivery.pay_rate/find", Map.of()).is(403);

        var claim = Fill.add(owner, "delivery.claim", Map.of("jobId", one, "kind", "DAMAGED", "cause", "PACKING", "cameOn", d.today(), "story", "The cup is broken", "asked", 20));
        var path = "/api/records/delivery.claim/" + claim;
        owner.post(path + "/actions/accept").is(409);
        owner.post(path + "/actions/refuse").is(409);
        owner.put(path, Map.of("version", 1, "values", Map.of("agreed", 15))).ok();
        owner.post(path + "/actions/accept").ok();
        assertThat(everything().sql("SELECT payload->>'text' FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(email).query(String.class).single()).contains("We accept your claim");
        owner.post(path + "/actions/paid").ok();
        owner.post(path + "/actions/again").is(409);
        assertThat(new java.math.BigDecimal(owner.get("/api/reports/delivery.claims?from=" + d.today() + "&to=" + d.today()).ok().body().get("result").get("rows").get(0).get("values").get(6).asString())).isEqualByComparingTo("15");
    }

    @Test
    void goodsThatGetTooWarmAreNoticedOnce() {
        var owner = signUp("Cold");
        var d = new DeliveryDesk(owner);
        var ann = addMember(owner, "Staff");
        var vehicle = Fill.add(owner, "delivery.vehicle", Map.of("name", "Cold van"));
        var driver = d.driver("Ann", ann, "vehicleId", vehicle);
        owner.post("/api/records/delivery.job", Map.of("recipient", "A", "address", "B", "keepFrom", 8, "keepTo", 2)).is(422);
        String fish = d.job("keepFrom", 0, "keepTo", 4, "handling", java.util.List.of("Fragile")), box = d.job();
        var route = d.route(driver, fish, box);
        send(ann, "START", "routeId", route).ok();
        assertThat(ann.get("/api/delivery/drive").ok().body().get("routes").get(0).get("cold").asBoolean()).isTrue();
        assertThat(send(ann, "TEMPERATURE", "routeId", route, "celsius", "3.5").ok().body().get("note").isNull()).isTrue();
        assertThat(send(ann, "TEMPERATURE", "routeId", route, "celsius", "6").ok().body().get("note").asString()).contains(d.text(fish, "number")).doesNotContain(d.text(box, "number"));
        var road = "/api/m/delivery/vehicles/" + vehicle + "/temperatures";
        assertThat(owner.post(road, Map.of("values", java.util.List.of(Map.of("celsius", 7), Map.of("at", DeliveryDesk.ago(600), "celsius", 30)))).ok().body().get("kept").asInt()).isEqualTo(1);
        ann.post(road, Map.of("values", java.util.List.of(Map.of("celsius", 7)))).is(403);
        assertThat(everything().sql("SELECT count(*) FROM platform.notification WHERE company_id = ? AND text LIKE 'It is % in the vehicle%'").param(owner.companyId()).query(Integer.class).single()).isEqualTo(1);
        var ride = owner.get("/api/delivery/jobs/" + fish + "/temperatures").ok().body();
        assertThat(ride.get("outside").asInt()).isEqualTo(2);
        assertThat(new java.math.BigDecimal(ride.get("highest").asString())).isEqualByComparingTo("7");
        assertThat(owner.get("/api/delivery/jobs/" + box + "/temperatures").ok().body().get("outside").asInt()).isZero();
    }

    @Test
    void aDayIsPlannedByItself() {
        var d = new DeliveryDesk(signUp("Day plan"));
        var van = Fill.add(d.owner, VEHICLE, Map.of("name", "Van", "mostKg", 100, "mostParcels", 50));
        var bike = Fill.add(d.owner, VEHICLE, Map.of("name", "Bike", "mostKg", 10, "mostParcels", 5));
        var a = d.driver("Asif", null, "vehicleId", van, "skills", List.of("Lift"));
        var b = d.driver("Bina", null, "vehicleId", bike);
        var day = d.today().plusDays(1);
        var heavy = d.job("recipient", "Heavy", "date", day, "weight", 50);
        var lift = d.job("recipient", "Lift", "date", day, "weight", 5, "needs", List.of("lift"));
        var crane = d.job("recipient", "Crane", "date", day, "needs", List.of("crane"));
        var early = d.job("recipient", "Early", "date", day, "lat", "23.83", "windowTo", "09:40");
        var ask = Map.of("date", day);
        var plan = d.owner.post("/api/delivery/day-plan/try", ask).ok().body();
        assertThat(d.owner.get("/api/delivery/board?date=" + day).ok().body().get("waiting")).as("nothing changed yet").hasSize(4);
        assertThat(plan.get("left")).hasSize(1);
        assertThat(plan.get("left").get(0).get("why").asString()).contains("crane");
        var routes = new ArrayList<Map<String, Object>>();
        var where = new HashMap<String, String>();
        for (var r : plan.get("routes")) {
            var jobs = new ArrayList<String>();
            for (var j : r.get("jobs")) { jobs.add(j.get("id").asString()); where.put(j.get("id").asString(), r.get("driver").asString()); assertThat(j.get("late").asBoolean()).isFalse(); }
            routes.add(Map.of("driver", r.get("driver").asString(), "jobs", jobs));
        }
        assertThat(where).containsEntry(heavy, a).containsEntry(lift, a).containsKey(early).doesNotContainKey(crane);
        d.owner.post("/api/delivery/day-plan/use", Map.of("date", day, "routes", routes)).ok();
        assertThat(d.owner.get("/api/delivery/board?date=" + day).ok().body().get("waiting")).hasSize(1);

        // Asif is ill. The proposal gives away what Bina can carry, and says what is left.
        var row = d.owner.get("/api/records/" + DRIVER + "/" + a).ok().body().get("record");
        d.owner.put("/api/records/" + DRIVER + "/" + a, Map.of("version", row.get("version").asInt(), "values", Map.of("off", List.of(Map.of("fromDate", day, "toDate", day))))).ok();
        var again = d.owner.post("/api/delivery/day-plan/try", Map.of("date", day, "move", true)).ok().body();
        assertThat(again.get("routes")).hasSize(1);
        assertThat(again.get("routes").get(0).get("driver").asString()).isEqualTo(b);
        assertThat(again.get("left").toString()).contains("Heavy", "Lift", "Crane").doesNotContain("Early");
        d.owner.post("/api/delivery/day-plan/try", Map.of("date", d.today().minusDays(1))).is(422);
        d.settings("slowTimes", List.of(Map.of("from", "10:00", "to", "09:00", "percent", 50))).is(422);
        d.settings("slowTimes", List.of(Map.of("from", "08:00", "to", "10:00", "percent", 50))).ok();
        addMember(d.owner, "Staff").post("/api/delivery/day-plan/try", ask).is(403);
    }

    @Test
    void theDriversCanOnlyDoSoMuch() {
        var d = new DeliveryDesk(signUp("Room"));
        var day = d.today().plusDays(1);
        assertThat(d.owner.get("/api/delivery/board?date=" + day).ok().body().get("room").isNull()).as("nobody drives, so nothing to say").isTrue();
        // Half an hour a day is room for two stops of 15 minutes: 5 at the door and 10 for the way.
        var hours = List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY").stream().map(w -> Map.of("weekday", w, "starts", "10:00", "ends", "10:30")).toList();
        var van = Fill.add(d.owner, VEHICLE, Map.of("name", "Van", "mostKg", 100));
        d.driver("Asif", null, "vehicleId", van, "hours", hours, "off", List.of(Map.of("fromDate", day.plusDays(1), "toDate", day.plusDays(1))));
        var one = d.job("date", day);
        d.job("date", day);
        assertThat(d.view(one).get("warnings")).isEmpty();
        d.job("date", day);
        assertThat(d.view(one).get("warnings").get(0).asString()).startsWith("The drivers of this day have time for about 2 stops, and there are 3 jobs. The next day with room is ");
        var room = d.owner.get("/api/delivery/board?date=" + day).ok().body().get("room");
        assertThat(room.get("jobs").asInt()).isEqualTo(3);
        assertThat(room.get("most").asInt()).isEqualTo(2);
        var off = d.job("date", day.plusDays(1));
        assertThat(d.view(off).get("warnings").get(0).asString()).startsWith("No driver works on this day.");
        var heavy = d.job("date", day.plusDays(2), "weight", 150);
        assertThat(d.view(heavy).get("warnings").get(0).asString()).isEqualTo("The vehicles of this day carry 100 kg, and the jobs weigh 150 kg.");
    }

    @Test
    void couriersAreComparedAndSettled() {
        var d = new DeliveryDesk(signUp("Couriers"));
        var cheap = Fill.add(d.owner, "delivery.courier", Map.of("name", "Cheap", "usualDays", 4, "cashPercent", 1, "trackUrl", "https://cheap.test/{number}", "charges", List.of(Map.of("upToKg", 5, "charge", 50), Map.of("charge", 90))));
        var fast = Fill.add(d.owner, "delivery.courier", Map.of("name", "Fast", "usualDays", 1, "charges", List.of(Map.of("charge", 80))));
        var job = d.job("weight", 2, "cashDue", 1000, "email", "rima@example.test");
        var offers = d.owner.get("/api/delivery/jobs/" + job + "/couriers").ok().body().get("offers");
        assertThat(offers.get(0).get("name").asString()).isEqualTo("Cheap");
        assertThat(n(offers.get(0).get("price"))).as("50, and one percent of the cash").isEqualByComparingTo("60");
        assertThat(offers.get(0).get("good").toString()).contains("Cheapest").doesNotContain("Fastest");
        assertThat(offers.get(1).get("good").toString()).contains("Fastest");

        d.owner.post("/api/delivery/jobs/" + job + "/courier", Map.of("courier", cheap, "number", "C 1")).ok();
        d.owner.post("/api/delivery/jobs/" + job + "/courier", Map.of("courier", fast)).is(409);
        d.assign(d.driver("Asif", null), job).is(409);
        d.step(JOB, job, "cancel").is(409);
        assertThat(everything().sql("SELECT payload->>'text' FROM platform.job WHERE company_id = ? AND payload->>'text' LIKE '%Cheap brings your order%'").param(d.owner.companyId()).query(String.class).single()).contains("https://cheap.test/C+1");
        d.owner.post("/api/delivery/jobs/" + job + "/courier-result", Map.of("arrived", false)).is(422);
        d.owner.post("/api/delivery/jobs/" + job + "/courier-result", Map.of("arrived", false, "why", "Nobody at home")).ok();
        assertThat(d.text(job, "state")).isEqualTo("FAILED");
        d.step(JOB, job, "again").ok();
        d.owner.post("/api/delivery/jobs/" + job + "/courier", Map.of("courier", fast)).ok();
        d.owner.post("/api/delivery/jobs/" + job + "/courier-result", Map.of("arrived", true)).ok();
        assertThat(d.text(job, "state")).isEqualTo("DONE");
        assertThat(d.count("parcel", "place = 'CUSTOMER'")).isEqualTo(1);

        var account = d.owner.get("/api/delivery/couriers/" + fast + "/account").ok().body();
        assertThat(n(account.get("toGet"))).isEqualByComparingTo("920");
        var ids = Map.of("ids", List.of(account.get("open").get(0).get("id").asString()));
        d.owner.post("/api/delivery/couriers/" + fast + "/settle", ids).ok();
        d.owner.post("/api/delivery/couriers/" + fast + "/settle", ids).is(409);
        var rows = d.owner.get("/api/reports/delivery.couriers?from=" + d.today() + "&to=" + d.today()).ok().body().get("result").get("rows");
        assertThat(rows).hasSize(2);
        addMember(d.owner, "Staff").get("/api/delivery/couriers/" + fast + "/account").is(403);
    }
}
