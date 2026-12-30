package com.modulyard;

import static com.modulyard.PharmacyDesk.*;
import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** From the prescription to the counter: the checks, the shelf, the book of controlled medicines, insurers and the page of the patient. */
class PharmacyTest extends IntegrationTest {

    @Autowired List<Daily> mornings;
    @Autowired TransactionTemplate transaction;
    @Autowired DSLContext db;

    private void morning(Browser owner, LocalDate day) {
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) {
            transaction.executeWithoutResult(s -> mornings.stream().filter(m -> m.getClass().getName().contains("PharmacyTypes")).forEach(m -> m.run(day)));
        }
    }
    private int reminders(Browser owner) {
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) {
            return transaction.execute(s -> db.fetchSingle("SELECT count(*)::int FROM platform.job WHERE payload::text LIKE '%used up soon%' AND payload::text LIKE ?", "%" + owner.companyId() + "%").get(0, Integer.class));
        }
    }
    private int atOnce(List<Callable<Answer>> all) throws Exception {
        var start = new CyclicBarrier(all.size());
        try (var pool = Executors.newFixedThreadPool(all.size())) {
            var tries = all.stream().map(a -> (Callable<Integer>) () -> { start.await(); return a.call().status(); }).toList();
            int went = 0;
            for (var f : pool.invokeAll(tries)) {
                assertThat(f.get()).isIn(200, 409);
                if (f.get() == 200) went++;
            }
            return went;
        }
    }
    private static void same(BigDecimal value, String expected) { assertThat(value).isEqualByComparingTo(expected); }
    private List<String> kinds(PharmacyDesk p, String fill) { return p.fill(fill).get("findings").get("list").valueStream().map(f -> f.get("kind").asString()).toList(); }

    @Test
    void aPrescriptionGoesFromPaperToTheCounterAndComesBackForMore() {
        var p = new PharmacyDesk(signUp("Corner pharmacy"));
        var pills = p.medicine("Warfarin 5", p.warfarin, "0.50");
        var rx = p.rx(p.patient("Ada"), line(pills, 30, 30, 1));
        var fill = p.prepared(rx);
        same(p.number(FILL, fill, "total"), "15");
        p.prepare(rx).is(409);
        p.give(fill).is(409);
        same(p.shelf(pills), "100");
        p.act(FILL, fill, "check").ok();
        same(p.shelf(pills), "70");
        // Not paid, and nobody said that they pay later.
        p.give(fill, "later", false).is(409);
        p.give(fill, "to", "").is(422);
        p.give(fill, "explained", false).is(422);
        p.give(fill).ok();
        p.give(fill).is(409);
        assertThat(p.text(FILL, fill, "state")).isEqualTo("GIVEN");
        assertThat(p.text(RX, rx, "nextOn")).isEqualTo(day(30).toString());
        assertThat(p.text(RX, rx, "state")).isEqualTo("OPEN");

        // Two medicines that come back at different times: the first one that is used up counts.
        var two = p.rx(p.patient("Bo"), line(p.medicine("Ibuprofen", p.ibuprofen, 1), 10, 10, 2), line(p.medicine("Amoxicillin", p.amoxicillin, 1), 20, 20, 2));
        p.give(p.ready(two)).ok();
        assertThat(p.text(RX, two, "nextOn")).isEqualTo(day(10).toString());

        // The second time is early, and then the prescription is used up.
        var second = p.prepared(rx);
        assertThat(kinds(p, second)).containsExactly("EARLY");
        p.act(FILL, second, "check").is(409);
        var finding = p.fill(second).get("findings").get("list").get(0).get("id").asString();
        p.owner.post("/api/pharmacy/fills/" + second + "/findings/" + finding, with("text", " ")).is(422);
        p.owner.post("/api/pharmacy/fills/" + second + "/findings/" + finding, with("text", "Goes on a long journey")).ok();
        p.act(FILL, second, "check").ok();
        p.give(second).ok();
        assertThat(p.text(RX, rx, "state")).isEqualTo("DONE");
        same(p.shelf(pills), "40");
        p.prepare(rx).is(409);
    }

    @Test
    void cancellingAndOpeningAgainPutsTheGoodsBackOnce() throws Exception {
        var p = new PharmacyDesk(signUp("Back on the shelf"));
        var pills = p.medicine("Warfarin 5", p.warfarin, 1);
        var rx = p.rx(p.patient("Ada"), line(pills, 20, 20, 0));
        var fill = p.prepared(rx);
        assertThat(atOnce(List.of(() -> p.act(FILL, fill, "check"), () -> p.act(FILL, fill, "check"), () -> p.act(FILL, fill, "check")))).isEqualTo(1);
        same(p.shelf(pills), "80");
        p.act(FILL, fill, "open").ok();
        same(p.shelf(pills), "100");
        same(new BigDecimal(p.fill(fill).get("toPay").asString()), "0");
        p.act(FILL, fill, "check").ok();
        same(p.shelf(pills), "80");
        same(new BigDecimal(p.fill(fill).get("toPay").asString()), "20");
        p.act(FILL, fill, "cancel").ok();
        same(p.shelf(pills), "100");
        // Everything may be handed out again, and only one of two people starts it.
        assertThat(atOnce(List.of(() -> p.prepare(rx), () -> p.prepare(rx)))).isEqualTo(1);
        // More than there is on the shelf.
        var many = p.rx(p.patient("Bo"), line(pills, 500, 90, 0));
        var big = p.prepared(many);
        assertThat(p.act(FILL, big, "check").is(409).body().toString()).contains("500 needed").contains("100 there");
    }

    @Test
    void theChecksFindWhatDoesNotGoTogether() {
        var p = new PharmacyDesk(signUp("Careful"));
        Fill.add(p.owner, INTERACTION, with("firstId", p.warfarin, "secondId", p.ibuprofen, "severity", "AVOID", "text", "More risk of bleeding"));
        p.owner.post("/api/records/" + INTERACTION, with("firstId", p.ibuprofen, "secondId", p.warfarin, "severity", "CARE", "text", "Again")).is(422);
        var pain = p.medicine("Ibuprofen 400", p.ibuprofen, 1, "minAge", 12);
        var antibiotic = p.medicine("Amoxicillin 500", p.amoxicillin, 1);
        var old = p.patient("Ada", "noAllergies", false, "allergies", List.of(with("substanceId", p.penicillin, "text", "Rash")), "takes", List.of(with("substanceId", p.warfarin)));
        // Another substance of the same family, however the family is written.
        assertThat(kinds(p, p.prepared(p.rx(old, line(antibiotic, 10, 10, 0))))).containsExactly("ALLERGY");
        assertThat(kinds(p, p.prepared(p.rx(old, line(pain, 10, 10, 0))))).containsExactly("TOGETHER");
        var child = p.patient("Kim", "bornOn", day(-365 * 5).toString());
        assertThat(kinds(p, p.prepared(p.rx(child, line(pain, 10, 10, 0))))).containsExactly("AGE");
        var unknown = p.patient("Lee", "noAllergies", false);
        var fill = p.prepared(p.rx(unknown, line(antibiotic, 10, 10, 0)));
        assertThat(kinds(p, fill)).containsExactly("UNKNOWN");
        // The patient answers, and the question goes away.
        var v = p.owner.get("/api/records/" + PATIENT + "/" + unknown).ok().body().get("record");
        p.owner.put("/api/records/" + PATIENT + "/" + unknown, Map.of("version", v.get("version").asInt(), "values", Map.of("noAllergies", true))).ok();
        p.owner.post("/api/pharmacy/fills/" + fill + "/look").ok();
        assertThat(kinds(p, fill)).isEmpty();
        // Twice the same, in two medicines.
        var other = p.medicine("Pain gel", p.ibuprofen, 1, "form", "Gel");
        assertThat(kinds(p, p.prepared(p.rx(p.patient("Mo"), line(pain, 10, 10, 0), line(other, 1, 10, 0))))).containsExactly("DOUBLE");
    }

    @Test
    void anotherMakeIsGivenOnlyWhenItIsTheSame() {
        var p = new PharmacyDesk(signUp("Swaps"));
        var brand = p.medicine("Brand", p.warfarin, 3);
        var cheap = p.medicine("Cheap", p.warfarin, 1);
        var gel = p.medicine("Gel", p.warfarin, 1, "form", "Gel");
        var rx = p.rx(p.patient("Ada"), line(brand, 10, 10, 0));
        var fill = p.prepared(rx);
        var line = p.fill(fill).get("lines").get(0);
        assertThat(line.get("same").valueStream().map(s -> s.get("id").asString())).containsExactly(brand, cheap);
        var path = "/api/pharmacy/fills/" + fill + "/lines";
        p.owner.put(path, List.of(with("id", line.get("id").asString(), "medicine", gel))).is(409);
        p.owner.put(path, List.of(with("id", line.get("id").asString(), "quantity", 11))).is(409);
        p.owner.put(path, List.of(with("id", line.get("id").asString(), "medicine", cheap, "quantity", 8))).ok();
        same(p.number(FILL, fill, "total"), "8");
        var fixed = p.prepared(p.rx(p.patient("Bo"), line(brand, 10, 10, 0, "noSwap", true)));
        p.owner.put("/api/pharmacy/fills/" + fixed + "/lines", List.of(with("id", p.fill(fixed).get("lines").get(0).get("id").asString(), "medicine", cheap))).is(409);
    }

    @Test
    void theBookOfControlledMedicinesFollowsEveryPill() {
        var p = new PharmacyDesk(signUp("Safe"));
        var strong = p.medicine("Morphine", p.opioid, 1, "controlled", true);
        // What came in with the delivery is in the book already.
        same(p.book(strong), "100");
        var fill = p.ready(p.rx(p.patient("Ada"), line(strong, 10, 10, 0)));
        same(p.book(strong), "100");
        same(new BigDecimal(p.owner.get("/api/pharmacy/books").ok().body().get(0).get("stock").asString()), "100");
        p.give(fill).is(422);
        p.give(fill, "proof", "Passport").ok();
        same(p.book(strong), "90");
        p.act(FILL, fill, "notGiven").ok();
        same(p.book(strong), "100");
        p.give(fill, "proof", "Passport").ok();
        var path = "/api/pharmacy/books/" + strong;
        p.owner.post(path, with("kind", "COUNT", "quantity", 88, "witness", "Kim")).is(422);
        p.owner.post(path, with("kind", "COUNT", "quantity", 88, "text", "Two broke", "witness", "Kim")).ok();
        p.owner.post(path, with("kind", "DESTROYED", "quantity", 5, "text", "Too old")).is(422);
        p.owner.post(path, with("kind", "DESTROYED", "quantity", 500, "text", "Too old", "witness", "Kim")).is(409);
        same(p.book(strong), "88");
    }

    @Test
    void insurersPayTheirPartAndMayRefuse() {
        var p = new PharmacyDesk(signUp("Insured"));
        var pills = p.medicine("Warfarin 5", p.warfarin, 2);
        var free = p.medicine("Vitamin", p.amoxicillin, 1);
        var plan = Fill.add(p.owner, PLAN, with("name", "Fund", "contactId", p.room.contact, "patientPercent", 25, "patientFixed", 1, "claimDays", 30, "lines", List.of(with("medicineId", free, "covered", false))));
        var ada = p.patient("Ada", "planId", plan, "memberNumber", "M-1");
        var first = p.ready(p.rx(ada, line(pills, 10, 10, 0), line(free, 5, 5, 0)));
        // 20 for the pills: 15 less the fixed 1 from the insurer. The vitamins are for the patient.
        same(p.number(FILL, first, "planPays"), "14");
        same(p.number(FILL, first, "patientPays"), "11");
        p.give(first).ok();
        var second = p.ready(p.rx(p.patient("Bo", "planId", plan, "memberNumber", "M-2"), line(pills, 10, 10, 0)));
        p.give(second).ok();
        var claim = p.owner.post("/api/pharmacy/claims", with("planId", plan, "until", day(0))).ok().body().get("id").asString();
        same(p.number(CLAIM, claim, "total"), "28");
        p.owner.post("/api/pharmacy/claims", with("planId", plan, "until", day(0))).is(409);
        p.act(FILL, first, "notGiven").is(409);
        p.owner.post("/api/pharmacy/claims/" + claim + "/refuse", with("fill", second, "why", "Unknown member", "patientPays", true)).ok();
        same(p.number(CLAIM, claim, "total"), "14");
        same(new BigDecimal(p.fill(second).get("toPay").asString()), "20");
        p.act(CLAIM, claim, "send").ok();
        var invoice = p.owner.get("/api/records/accounting.invoice/" + p.text(CLAIM, claim, "invoiceId")).ok().body().get("record").get("values");
        same(new BigDecimal(invoice.get("total").asString()), "14");
        assertThat(invoice.toString()).contains("M-1").doesNotContain("Warfarin").doesNotContain("Ada");
        // Refused after it was sent: a credit note is started.
        p.owner.post("/api/pharmacy/claims/" + claim + "/refuse", with("fill", first, "why", "Too late", "patientPays", false)).ok();
        p.owner.post("/api/pharmacy/claims/" + claim + "/refuse", with("fill", first, "why", "Too late", "patientPays", false)).is(409);
        same(new BigDecimal(p.fill(first).get("toPay").asString()), "11");
    }

    @Test
    void patientsSeeTheirPageOnlyWithTheirBirthday() {
        var p = new PharmacyDesk(signUp("Page"));
        var pills = p.medicine("Warfarin 5", p.warfarin, 1);
        var ada = p.patient("Ada");
        var rx = p.rx(ada, line(pills, 10, 10, 2));
        var page = p.open(ada);
        var guest = new Browser();
        var hello = guest.get(page).ok().body();
        assertThat(hello.toString()).doesNotContain("Ada").doesNotContain("Warfarin");
        guest.post(page + "/look", with("bornOn", "1980-05-18")).is(422);
        var seen = guest.post(page + "/look", with("bornOn", "1980-05-17")).ok().body();
        assertThat(seen.get("prescriptions").get(0).get("medicines").get(0).get("name").asString()).contains("Warfarin");
        guest.post(page + "/ask", with("bornOn", "1980-05-18", "prescription", rx)).is(422);
        guest.post(page + "/ask", with("bornOn", "1980-05-17", "prescription", rx)).ok();
        guest.post(page + "/ask", with("bornOn", "1980-05-17", "prescription", rx)).is(409);
        // The prescription of somebody else.
        guest.post(page + "/ask", with("bornOn", "1980-05-17", "prescription", p.rx(p.patient("Bo"), line(pills, 10, 10, 0)))).is(409);
        var asked = p.owner.get("/api/pharmacy/board").ok().body().get("requests").get(0).get("id").asString();
        var fill = p.owner.post("/api/pharmacy/requests/" + asked + "/prepare").ok().body().get("id").asString();
        p.owner.post("/api/pharmacy/requests/" + asked + "/prepare").is(409);
        p.act(FILL, fill, "check").ok();
        assertThat(guest.post(page + "/look", with("bornOn", "1980-05-17")).ok().body().get("ready")).hasSize(1);
        // Somebody who guesses is stopped soon, and a new address ends the old one.
        int status = 422;
        for (int i = 0; i < 12 && status == 422; i++) status = guest.post(page + "/look", with("bornOn", "1970-01-0" + (i % 9 + 1))).status();
        assertThat(status).isEqualTo(429);
        p.owner.post("/api/pharmacy/patients/" + ada + "/page").ok();
        guest.get(page).is(404);
        guest.get(p.open(ada)).ok();
    }

    @Test
    void peopleSeeOnlyWhatTheirWorkNeeds() {
        var p = new PharmacyDesk(signUp("Team"));
        var pills = p.medicine("Warfarin 5", p.warfarin, 1);
        var strong = p.medicine("Morphine", p.opioid, 1, "controlled", true);
        var ada = p.patient("Ada", "conditions", "Weak heart", "noAllergies", false);
        p.owner.post("/api/roles", with("name", "Assistant", "permissions", with("pharmacy.fill.view", "ALL", "pharmacy.fill.edit", "ALL", "pharmacy.prescription.view", "ALL", "pharmacy.patient.view", "ALL", "pharmacy.medicine.view", "ALL", "pharmacy.fill.give", "ALL", "contacts.contact.view", "ALL"))).ok();
        var kim = addMember(p.owner, "Assistant");
        var plain = addMember(p.owner, "Staff");
        plain.get("/api/pharmacy/board").is(403);
        plain.get("/api/records/" + PATIENT + "/" + ada).is(403);
        assertThat(kim.get("/api/records/" + PATIENT + "/" + ada).ok().body().toString()).doesNotContain("Weak heart");
        var fill = kim.post("/api/pharmacy/prescriptions/" + p.rx(ada, line(pills, 5, 5, 0)) + "/prepare", List.of()).ok().body().get("id").asString();
        var seen = kim.get("/api/pharmacy/fills/" + fill).ok().body();
        assertThat(seen.get("findings").get("open").asInt()).isEqualTo(1);
        assertThat(seen.get("findings").get("list")).isEmpty();
        kim.post("/api/records/" + FILL + "/" + fill + "/actions/check").is(403);
        kim.put("/api/pharmacy/fills/" + fill + "/lines", List.of(with("id", seen.get("lines").get(0).get("id").asString(), "price", 0))).is(403);
        kim.get("/api/pharmacy/books").is(403);
        // Controlled ones are handed out by the pharmacist.
        var safe = p.ready(p.rx(p.patient("Bo"), line(strong, 5, 5, 0)));
        kim.post("/api/pharmacy/fills/" + safe + "/give", with("to", "Bo", "proof", "Passport", "explained", true, "later", false)).is(403);
        // Whoever prepares may not check, when the pharmacy wants two people.
        p.owner.put("/api/pharmacy/settings", with("validDays", 180, "remindDays", 5, "warehouseId", p.room.main, "secondPerson", true, "fee", 0, "remind", true, "texts", false)).ok();
        p.act(FILL, p.prepared(p.rx(p.patient("Cy"), line(pills, 5, 5, 0))), "check").is(409);
        for (var report : List.of("medicines", "insurers", "checks", "book", "cold")) p.owner.get("/api/reports/pharmacy." + report + "?from=" + day(-30) + "&to=" + day(1)).ok();
    }

    @Test
    void remindersGoOutOnceAndFridgesAreWatched() {
        var p = new PharmacyDesk(signUp("Morning"));
        var pills = p.medicine("Warfarin 5", p.warfarin, 1);
        var rx = p.rx(p.patient("Ada"), line(pills, 10, 10, 2));
        p.give(p.ready(rx)).ok();
        morning(p.owner, day(1));
        assertThat(reminders(p.owner)).isZero();
        morning(p.owner, day(6));
        morning(p.owner, day(6));
        assertThat(reminders(p.owner)).isEqualTo(1);
        var fridge = Fill.add(p.owner, FRIDGE, with("name", "Cold", "lowest", 2, "highest", 8, "everyHours", 24));
        var path = "/api/pharmacy/fridges/" + fridge + "/readings";
        p.owner.post(path, with("degrees", 11)).is(422);
        p.owner.post(path, with("degrees", 11, "note", "Door closed")).ok();
        assertThat(p.owner.get("/api/pharmacy/fridges").ok().body().get(0).get("good").asBoolean()).isFalse();
        p.owner.post("/api/pharmacy/starter").ok();
        assertThat(p.owner.post("/api/pharmacy/starter").ok().body().get("count").asInt()).isZero();
    }
}
