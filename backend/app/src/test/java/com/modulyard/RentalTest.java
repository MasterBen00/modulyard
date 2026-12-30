package com.modulyard;

import static com.modulyard.Fill.PNG;
import static com.modulyard.Fill.with;
import static com.modulyard.RentalDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RentalTest extends IntegrationTest {

    private static BigDecimal amount(JsonNode node, String field) { return new BigDecimal(node.get(field).asString()); }
    private static BigDecimal amount(String text) { return new BigDecimal(text); }
    private static List<String> kinds(JsonNode money) {
        var found = new ArrayList<String>();
        for (var c : money.get("charges")) found.add(c.get("kind").asString() + " " + amount(c, "amount").stripTrailingZeros().toPlainString());
        return found;
    }

    // ---- never twice

    @Test
    void aUnitIsNeverPromisedTwiceEvenWithSimultaneousClicks() throws Exception {
        var r = new RentalDesk(signUp("Clicks"));
        var ids = new ArrayList<String>();
        for (int i = 0; i < 6; i++) ids.add(r.quote(2 + i % 2, 5, List.of(line(r.camera, 1))));
        var start = new CyclicBarrier(6);
        var statuses = new ArrayList<Integer>();
        try (var pool = Executors.newFixedThreadPool(6)) {
            var all = new ArrayList<Callable<Integer>>();
            for (var id : ids) all.add(() -> {
                start.await();
                return r.act(CONTRACT, id, "reserve").status();
            });
            for (var f : pool.invokeAll(all)) statuses.add(f.get());
        }
        // Two cameras, so two customers.
        assertThat(statuses.stream().filter(s -> s == 200)).hasSize(2);
        assertThat(statuses).allMatch(s -> s == 200 || s == 409);
        assertThat(everything().sql("SELECT count(DISTINCT unit_id) FROM rental.taken WHERE item_id = ?::uuid").param(r.camera).query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void countedPiecesPreparationTimeAndBlocksAreRespected() {
        var r = new RentalDesk(signUp("Counted"));
        r.reserved(2, 4, List.of(line(r.chair, 7)));
        assertThat(r.act(CONTRACT, r.quote(3, 5, List.of(line(r.chair, 4))), "reserve").is(409).body().toString()).contains("Chair is not free");
        r.reserved(3, 5, List.of(line(r.chair, 3)));
        var offer = r.owner.get("/api/rental/offer?item=" + r.chair + "&startDate=" + day(3) + "&startTime=09:00&endDate=" + day(4) + "&endTime=09:00").ok().body();
        assertThat(offer.get("free").asInt()).isZero();
        assertThat(amount(offer, "price")).isEqualByComparingTo("100");

        // An hour is needed after each camera, so the next one starts an hour later.
        var line = with("itemId", r.camera, "unitId", r.one, "quantity", 1);
        r.reserved(2, 4, List.of(line));
        assertThat(r.act(CONTRACT, r.quote(4, 5, List.of(line), "startTime", "09:30"), "reserve").status()).isEqualTo(409);
        r.reserved(4, 5, List.of(line), "startTime", "10:00");

        var block = Fill.add(r.owner, BLOCK, Map.of("name", "Service", "itemId", r.camera, "unitId", r.two, "startsOn", day(2), "endsOn", day(8)));
        assertThat(r.act(CONTRACT, r.quote(2, 3, List.of(line(r.camera, 1))), "reserve").is(409).body().toString()).contains("No Camera is free");
        r.act(BLOCK, block, "end").ok();
        r.reserved(2, 3, List.of(line(r.camera, 1)));
        // A block cannot push a customer away.
        assertThat(r.owner.post("/api/records/" + BLOCK, Map.of("name", "Late service", "itemId", r.camera, "unitId", r.one, "startsOn", day(3), "endsOn", day(3))).is(409).body().toString()).contains("promised on RENT");
        // The number of pieces cannot fall below what is promised.
        var chairs = r.owner.get("/api/records/" + ITEM + "/" + r.chair).ok().body().get("record");
        assertThat(r.owner.put("/api/records/" + ITEM + "/" + r.chair, with("version", chairs.get("version").asInt(), "values", with("stock", 5))).is(422).body().toString()).contains("promised to customers");
    }

    @Test
    void aUnitOnRepairIsNotHandedOver() {
        var r = new RentalDesk(signUp("Repair"));
        var id = r.reserved(0, 2, List.of(with("itemId", r.camera, "unitId", r.one, "quantity", 1)));
        everything().sql("UPDATE rental.unit SET state = 'REPAIR' WHERE id = ?::uuid").param(r.one).update();
        assertThat(r.out(id).is(409).body().toString()).contains("repair");
        assertThat(r.state(id)).isEqualTo("RESERVED");
        // Another unit takes its place.
        var hire = r.view(id).get("lines").get(0).get("id").asString();
        r.post(id, "swap", "key", UUID.randomUUID(), "hire", hire, "unit", r.two, "reason", "The first is broken").ok();
        r.out(id).ok();
        assertThat(r.view(id).get("lines").get(0).get("text").asString()).contains("CAM-2");
    }

    // ---- quote and contract

    @Test
    void theCheapestPriceCountsAndTheContractKeepsIt() {
        var r = new RentalDesk(signUp("Prices"));
        // Nine days are a week and two days.
        var id = r.quote(1, 10, List.of(line(r.camera, 2)));
        var quote = r.values(CONTRACT, id);
        assertThat(quote.get("lines")).hasSize(2);
        assertThat(amount(quote, "rent")).isEqualByComparingTo("1400");
        assertThat(amount(quote, "deposit")).isEqualByComparingTo("400");
        r.act(CONTRACT, id, "reserve").ok();
        r.post(id, "sign", "signer", "Rena").ok();
        assertThat(r.post(id, "sign", "signer", "Rena").status()).isEqualTo(409);

        // The price list changes afterwards.
        var rate = r.owner.get("/api/records/" + RATE + "/" + r.rate).ok().body().get("record");
        r.owner.put("/api/records/" + RATE + "/" + r.rate, with("version", rate.get("version").asInt(), "values", with("prices", List.of(Map.of("per", "DAY", "price", 999))))).ok();
        r.post(id, "until", "endDate", day(11), "endTime", "09:00").ok();
        assertThat(kinds(r.money(id))).containsExactly("RENT 700", "RENT 700", "EXTENSION 100", "EXTENSION 100");
        assertThat(amount(r.money(id), "total")).isEqualByComparingTo("1600");
        r.post(id, "until", "endDate", day(2), "endTime", "09:00").ok();
        assertThat(amount(r.money(id), "total")).isEqualByComparingTo("200");
        assertThat(amount(r.values(CONTRACT, id), "rent")).isEqualByComparingTo("200");
        // Opened again, nothing is owed.
        r.act(CONTRACT, id, "again").ok();
        assertThat(amount(r.money(id), "total")).isZero();
        assertThat(r.state(id)).isEqualTo("QUOTE");
    }

    @Test
    void anExtensionStopsAtTheNextCustomer() {
        var r = new RentalDesk(signUp("Extend"));
        var line = List.of(with("itemId", r.camera, "unitId", r.one, "quantity", 1));
        var id = r.reserved(1, 3, line);
        r.reserved(5, 6, line);
        assertThat(r.post(id, "until", "endDate", day(5), "endTime", "09:00").is(409).body().toString()).contains("promised to someone else");
        r.post(id, "until", "endDate", day(5), "endTime", "08:00").ok();
        assertThat(amount(r.values(CONTRACT, id), "rent")).isEqualByComparingTo("400");
    }

    @Test
    void kitsBringTheirPartsForOnePrice() {
        var r = new RentalDesk(signUp("Kits"));
        var kit = Fill.add(r.owner, ITEM, with("name", "Film set", "kind", "KIT", "rateId", r.rate, "deposit", 300, "parts", List.of(Map.of("partId", r.camera, "quantity", 1, "included", true), Map.of("partId", r.chair, "quantity", 4, "included", true))));
        var id = r.reserved(0, 2, List.of(line(kit, 1)));
        var lines = r.values(CONTRACT, id).get("lines");
        assertThat(lines).hasSize(3);
        assertThat(lines.get(1).get("comesWith").asString()).isEqualTo("Film set");
        assertThat(lines.get(1).get("unitId").isNull()).isFalse();
        assertThat(amount(r.values(CONTRACT, id), "rent")).isEqualByComparingTo("200");
        r.out(id).ok();
        // The kit is back when its last part is.
        var pieces = r.pieces(id);
        assertThat(pieces).hasSize(2);
        r.back(id, List.of(pieces.get(0))).ok();
        assertThat(r.state(id)).isEqualTo("OUT");
        r.back(id, List.of(pieces.get(1))).ok();
        assertThat(r.state(id)).isEqualTo("BACK");
        r.back(id, List.of(pieces.get(1))).is(409);
        assertThat(r.owner.post("/api/records/" + ITEM, with("name", "Odd", "kind", "KIT", "rateId", r.rate, "parts", List.of(Map.of("partId", kit, "quantity", 1)))).is(422).body().toString()).contains("kit cannot be inside");
    }

    @Test
    void papersHaveToBeAcceptedOrSomebodyTakesTheRisk() {
        var owner = signUp("Papers");
        var r = new RentalDesk(owner);
        var licence = Fill.add(owner, KIND, Map.of("name", "Driving licence"));
        var van = Fill.add(owner, ITEM, with("name", "Van", "kind", "UNIT", "rateId", r.rate, "documents", List.of(Map.of("kindId", licence))));
        r.unit(van, "V-1");
        r.unit(van, "V-2");
        var id = r.reserved(1, 5, List.of(line(van, 1)));
        assertThat(r.state(id)).isEqualTo("WAITING");
        assertThat(r.view(id).get("missing").toString()).contains("Driving licence");
        r.out(id).is(409);
        // One that ends during the rental does not count.
        r.act(PAPER, Fill.add(owner, PAPER, Map.of("contactId", r.customer, "kindId", licence, "validUntil", day(3))), "accept").ok();
        r.act(CONTRACT, id, "reserve").is(409);
        var staff = addMember(owner, "Staff");
        assertThat(staff.post("/api/records/" + CONTRACT + "/" + id + "/actions/approve").status()).isIn(403, 404);
        r.act(CONTRACT, id, "approve").ok();
        assertThat(r.state(id)).isEqualTo("RESERVED");
        r.act(PAPER, Fill.add(owner, PAPER, Map.of("contactId", r.customer, "kindId", licence, "validUntil", day(30))), "accept").ok();
        assertThat(r.state(r.reserved(1, 5, List.of(line(van, 1))))).isEqualTo("RESERVED");
    }

    @Test
    void theCustomerAcceptsTheQuoteThroughTheLinkAndOldQuotesEnd() {
        var r = new RentalDesk(signUp("Quotes"));
        var id = r.quote(1, 3, List.of(line(r.camera, 1)));
        r.act(CONTRACT, id, "send").ok();
        var to = r.values("contacts.contact", r.customer).get("email").asString();
        var text = everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(to).query(String.class).single();
        assertThat(text).contains("You can accept it until", "http");

        var old = r.quote(1, 3, List.of(line(r.camera, 1)));
        everything().sql("UPDATE rental.contract SET valid_until = current_date - 2 WHERE id = ?::uuid").param(old).update();
        r.owner.daily();
        assertThat(r.state(old)).isEqualTo("CANCELLED");
        assertThat(r.state(id)).isEqualTo("QUOTE");
    }

    // ---- out and back

    @Test
    void lateFeesHaveLimitsAndAnEarlyReturnIsCheaper() {
        var r = new RentalDesk(signUp("Times"));
        var late = r.reserved(1, 2, List.of(line(r.camera, 1)));
        r.out(late).ok();
        r.earlier(late, "10 days");
        r.back(late, r.pieces(late)).ok();
        // Eight days late, 10 an hour, at most 50 a day and 120 in total.
        assertThat(kinds(r.money(late))).containsExactly("RENT 100", "LATE 120");
        assertThat(r.owner.get("/api/reports/rental.late?from=" + day(-30) + "&to=" + day(1)).ok().body().toString()).contains("Rena", "Back");

        // The first is being cleaned now, so this is the second.
        var early = r.reserved(1, 6, List.of(with("itemId", r.camera, "unitId", r.two, "quantity", 1)));
        r.out(early).ok();
        r.earlier(early, "3 days");
        r.back(early, r.pieces(early)).ok();
        var money = r.money(early);
        assertThat(kinds(money).getFirst()).isEqualTo("RENT 500");
        assertThat(kinds(money).get(1)).startsWith("EARLY -");
        assertThat(amount(money, "total")).isBetween(amount("100"), amount("300"));
        // The unit is free again for the days that were left.
        r.reserved(1, 2, List.of(line(r.camera, 2)));
    }

    @Test
    void checksPhotosAndTheSignatureAreAskedForAndSendingTwiceChangesNothing() {
        var owner = signUp("Checks");
        var r = new RentalDesk(owner);
        var saw = Fill.add(owner, ITEM, with("name", "Saw", "kind", "UNIT", "rateId", r.rate, "photos", true, "checks", List.of(Map.of("text", "Blade is sharp", "moment", "OUT"))));
        r.unit(saw, "S-1");
        var id = r.reserved(0, 1, List.of(line(saw, 1)));
        assertThat(r.out(id).is(422).body().toString()).contains("Blade is sharp");
        var bad = Map.of("about", "Saw, S-1", "text", "Blade is sharp", "good", false);
        assertThat(r.out(id, "checks", List.of(bad)).is(422).body().toString()).contains("what is wrong");
        var good = List.of(Map.of("about", "Saw, S-1", "text", "Blade is sharp", "good", true));
        assertThat(r.out(id, "checks", good).is(422).body().toString()).contains("photo");
        var photos = List.of(Map.of("content", PNG));
        assertThat(r.out(id, "checks", good, "photos", photos, "signature", null).is(422).body().toString()).contains("sign");
        assertThat(r.out(id, "checks", good, "photos", List.of(Map.of("content", "aGVsbG8gd29ybGQ="))).status()).isEqualTo(422);
        var key = UUID.randomUUID();
        r.out(id, "checks", good, "photos", photos, "key", key).ok();
        r.out(id, "checks", good, "photos", photos, "key", key).ok();
        var handovers = r.view(id).get("handovers");
        assertThat(handovers).hasSize(1);
        assertThat(handovers.get(0).get("pictures")).hasSize(2);
        var picture = "/api/rental/pictures/" + handovers.get(0).get("pictures").get(0).get("id").asString();
        assertThat(owner.download("GET", picture, null).statusCode()).isEqualTo(200);
        // Nobody else sees it.
        signUp("Stranger").get(picture).is(404);
        assertThat(kinds(r.money(id))).containsExactly("RENT 100");
    }

    // ---- money

    @Test
    void depositDamageAndInvoiceAddUpInTheBooks() {
        var owner = signUp("Money");
        var books = new Books(owner);
        var r = new RentalDesk(owner);
        var cash = books.account("1000");
        var id = r.reserved(1, 3, List.of(with("itemId", r.camera, "unitId", r.one, "quantity", 1)));
        r.post(id, "deposit/receive", "amount", 200, "accountId", cash).ok();
        books.check();
        assertThat(books.figure(books.report("trial_balance", "on=2099-12-31"), "Cash", 1)).isEqualByComparingTo("200");
        r.out(id).ok();
        // The customer keeps it one day longer, and pays for that day too.
        var rent = amount(r.values(CONTRACT, id), "rent");
        r.post(id, "until", "endDate", day(4), "endTime", "09:00").ok();
        assertThat(amount(r.values(CONTRACT, id), "rent")).isGreaterThan(rent);
        r.earlier(id, "2 days");
        var pieces = r.pieces(id);
        assertThat(r.back(id, List.of(with("hire", pieces.getFirst().get("hire"), "damaged", 1, "missing", 0))).is(422).body().toString()).contains("what is wrong");
        r.back(id, List.of(with("hire", pieces.getFirst().get("hire"), "damaged", 1, "missing", 0, "note", "The screen is broken"))).ok();
        assertThat(r.values(UNIT, r.one).get("state").asString()).isEqualTo("REPAIR");

        // A charge for damage needs an amount and proof.
        var damage = r.view(id).get("damages").get(0).get("id").asString();
        assertThat(r.act(DAMAGE, damage, "charge").is(409).body().toString()).contains("amount");
        var record = owner.get("/api/records/" + DAMAGE + "/" + damage).ok().body().get("record");
        owner.put("/api/records/" + DAMAGE + "/" + damage, with("version", record.get("version").asInt(), "values", with("amount", 80))).ok();
        assertThat(r.act(DAMAGE, damage, "charge").is(409).body().toString()).contains("photo");
        owner.post("/api/rental/damages/" + damage + "/pictures", Map.of("content", PNG)).ok();
        assertThat(r.act(CONTRACT, id, "close").is(409).body().toString()).contains("damage case is still open");
        r.act(DAMAGE, damage, "charge").ok();
        r.act(DAMAGE, damage, "again").ok();
        r.act(DAMAGE, damage, "charge").ok();
        assertThat(kinds(r.money(id))).endsWith("DAMAGE 80", "DAMAGE -80", "DAMAGE 80");

        r.post(id, "deposit/keep", "amount", 201, "reason", "Screen").is(422);
        assertThat(r.post(id, "deposit/keep", "amount", 80).is(422).body().toString()).contains("why");
        r.post(id, "deposit/keep", "amount", 80, "reason", "Screen").ok();
        r.post(id, "deposit/return", "amount", 121, "accountId", cash).is(422);
        r.post(id, "deposit/return", "amount", 120, "accountId", cash).ok();
        assertThat(amount(r.money(id), "held")).isZero();
        books.check();

        assertThat(r.act(CONTRACT, id, "close").is(409).body().toString()).contains("invoice");
        var total = amount(r.money(id), "total");
        var invoice = r.post(id, "invoice").ok().body().get("id").asString();
        r.post(id, "invoice").is(409);
        assertThat(amount(books.get("accounting.invoice", invoice), "total")).isEqualByComparingTo(total);
        books.act("accounting.invoice", invoice, "post").ok();
        // The kept deposit has paid its part.
        assertThat(amount(books.get("accounting.invoice", invoice), "balance")).isEqualByComparingTo(total.subtract(amount("80")));
        r.post(id, "payments", "amount", 9999, "accountId", cash).is(422);
        r.post(id, "payments", "amount", total.subtract(amount("80")), "accountId", cash, "method", "CASH").ok();
        assertThat(books.get("accounting.invoice", invoice).get("state").asString()).isEqualTo("PAID");
        assertThat(amount(r.money(id), "left")).isZero();
        r.act(CONTRACT, id, "close").ok();
        books.check();
        r.post(id, "charges", "text", "More", "amount", 5, "reason", "Late idea").is(409);
        for (var report : List.of("use", "income", "damages")) assertThat(owner.get("/api/reports/rental." + report + "?from=" + day(-10) + "&to=" + day(1)).ok().body().get("result").get("rows").toString()).contains("Camera");
    }

    @Test
    void aCorrectionAfterTheInvoiceBecomesACreditNote() {
        var owner = signUp("Credit");
        var books = new Books(owner);
        var r = new RentalDesk(owner);
        var id = r.reserved(1, 6, List.of(line(r.camera, 1)));
        r.post(id, "payments", "amount", 500, "accountId", books.account("1000"), "method", "CASH").ok();
        r.post(id, "sign", "signer", "Rena").ok();
        books.act("accounting.invoice", r.post(id, "invoice").ok().body().get("id").asString(), "post").ok();
        r.post(id, "until", "endDate", day(4), "endTime", "09:00").ok();
        var note = r.post(id, "invoice").ok().body().get("id").asString();
        assertThat(books.get("accounting.invoice", note).get("kind").asString()).isEqualTo("CREDIT");
        books.act("accounting.invoice", note, "post").ok();
        assertThat(amount(r.money(id), "left")).isEqualByComparingTo("-200");
        r.post(id, "refunds", "amount", 201, "accountId", books.account("1000")).is(422);
        r.post(id, "refunds", "amount", 200, "accountId", books.account("1000"), "method", "CASH").ok();
        assertThat(amount(r.money(id), "left")).isZero();
        books.check();
    }

    @Test
    void missingPiecesAreKeptBackAndChargedWithTheirWorth() {
        var r = new RentalDesk(signUp("Missing"));
        var id = r.reserved(0, 1, List.of(line(r.chair, 6)));
        r.out(id).ok();
        var hire = r.pieces(id).getFirst().get("hire");
        r.back(id, List.of(with("hire", hire, "damaged", 4, "missing", 3, "note", "Lost"))).is(422);
        r.back(id, List.of(with("hire", hire, "damaged", 1, "missing", 2, "note", "Lost in the rain"))).ok();
        assertThat(r.values(ITEM, r.chair).get("held").asInt()).isEqualTo(3);
        var cases = r.view(id).get("damages");
        assertThat(cases).hasSize(2);
        assertThat(amount(cases.get(1), "amount")).isEqualByComparingTo("80");
        assertThat(r.act(CONTRACT, r.quote(5, 6, List.of(line(r.chair, 8))), "reserve").status()).isEqualTo(409);
        r.reserved(5, 6, List.of(line(r.chair, 7)));
    }

    @Test
    void onlyThoseWhoMay() {
        var owner = signUp("May");
        var r = new RentalDesk(owner);
        var staff = addMember(owner, "Staff");
        var id = r.reserved(1, 2, List.of(line(r.camera, 1)));
        for (var path : List.of("payments", "deposit/receive", "deposit/keep", "charges", "invoice")) assertThat(staff.post("/api/rental/contracts/" + id + "/" + path, with("amount", 1)).status()).isIn(403, 404);
        staff.get("/api/rental/settings").is(403);
        staff.get("/api/reports/rental.income").is(403);
        staff.get("/api/rental/calendar?from=" + day(0)).ok();
        var stranger = signUp("Other");
        stranger.get("/api/rental/contracts/" + id).is(404);
        assertThat(stranger.get("/api/rental/calendar?from=" + day(0)).ok().body().get("rows")).isEmpty();
        assertThat(owner.get("/api/rental/calendar?from=" + day(0) + "&days=7").ok().body().get("rows").toString()).contains("CAM-1", "RENT", "Rena");
    }

    @Test
    void aVanCostsMoreForExtraKilometresAndMissingFuel() {
        var r = new RentalDesk(signUp("Vans"));
        r.owner.post("/api/records/rental.item", Fill.with("name", "Bad", "kind", "UNIT", "rateId", r.rate, "meter", "KM")).is(422);
        r.owner.post("/api/records/rental.item", Fill.with("name", "Bad", "kind", "COUNTED", "rateId", r.rate, "fuelPrice", 5)).is(422);
        var van = Fill.add(r.owner, "rental.item", Fill.with("name", "Van", "kind", "UNIT", "rateId", r.rate, "meter", "KM", "meterFree", 100, "meterPrice", 0.5, "fuelPrice", 10));
        var one = r.unit(van, "VAN-1");
        var two = r.unit(van, "VAN-2");
        var id = r.reserved(1, 2, List.of(RentalDesk.line(van, 1), RentalDesk.line(r.camera, 1)));
        var line = r.view(id).get("lines").get(0);
        var hire = line.get("id").asString();
        assertThat(line.get("meter").get("unit").asString()).isEqualTo("km");
        r.out(id).is(422);
        r.out(id, "readings", List.of(Map.of("hire", hire, "meter", 1000, "fuel", 8))).ok();
        var now = r.view(id).get("lines").get(0).get("unit").asString();
        var other = now.equals(one) ? two : one;
        r.post(id, "swap", "key", java.util.UUID.randomUUID(), "hire", hire, "unit", other, "reason", "Flat tyre", "came", Map.of("hire", hire, "meter", 1900, "fuel", 6)).is(422);
        r.post(id, "swap", "key", java.util.UUID.randomUUID(), "hire", hire, "unit", other, "reason", "Flat tyre", "came", Map.of("hire", hire, "meter", 1900, "fuel", 6), "left", Map.of("hire", hire, "meter", 50, "fuel", 4)).ok();
        r.back(id, r.pieces(id), "readings", List.of(Map.of("hire", hire, "meter", 49, "fuel", 8))).is(422);
        r.back(id, r.pieces(id), "readings", List.of(Map.of("hire", hire, "meter", 250, "fuel", 8))).ok();
        // 900 and 200 kilometres. A tank that comes back fuller does not make up for the other one.
        var charges = r.money(id).get("charges");
        var meter = java.util.stream.StreamSupport.stream(charges.spliterator(), false).filter(c -> c.get("kind").asString().equals("METER")).findFirst().orElseThrow();
        var step = meter.get("steps").get(0).get("text").asString();
        int free = Integer.parseInt(step.replaceAll(".* (\\d+) free in.*", "$1"));
        assertThat(step).contains("1100 used");
        assertThat(Books.number(meter.get("amount"))).isEqualByComparingTo(java.math.BigDecimal.valueOf(1100 - free).multiply(new java.math.BigDecimal("0.5")));
        var fuel = java.util.stream.StreamSupport.stream(charges.spliterator(), false).filter(c -> c.get("kind").asString().equals("FUEL")).findFirst().orElseThrow();
        assertThat(Books.number(fuel.get("amount"))).isEqualByComparingTo("20");
        r.post(id, "charges/" + meter.get("id").asString() + "/undo", "reason", "Read wrongly").ok();
    }

    @Test
    void theOwnerSeesWhatEachItemEarns() {
        var r = new RentalDesk(signUp("Profit"));
        var lamp = Fill.add(r.owner, "rental.item", Fill.with("name", "Lamp", "kind", "UNIT", "rateId", r.rate, "paid", 100));
        var one = r.unit(lamp, "L-1");
        Fill.add(r.owner, "rental.unit", Map.of("name", "L-2", "itemId", lamp, "state", "READY", "paid", 300));
        r.owner.post("/api/records/rental.upkeep", Map.of("name", "Wrong unit", "itemId", lamp, "unitId", r.one, "amount", 1)).is(422);
        Fill.add(r.owner, "rental.upkeep", Map.of("name", "New bulb", "itemId", lamp, "unitId", one, "amount", 15));
        var id = r.reserved(1, 2, List.of(RentalDesk.line(lamp, 1)));
        r.out(id).ok();
        var earned = Books.number(r.money(id).get("charges").get(0).get("amount"));
        assertThat(earned).isPositive();
        var report = r.owner.get("/api/reports/rental.profit?from=" + java.time.LocalDate.now().minusDays(1) + "&to=" + java.time.LocalDate.now().plusDays(1)).ok().body();
        var row = java.util.stream.StreamSupport.stream(report.get("result").get("rows").spliterator(), false).filter(x -> x.toString().contains("\"Lamp\"")).findFirst().orElseThrow().get("values");
        assertThat(Books.number(row.get(1))).isEqualByComparingTo(earned);
        assertThat(Books.number(row.get(2))).isEqualByComparingTo("15");
        assertThat(Books.number(row.get(3))).isEqualByComparingTo(earned.subtract(new java.math.BigDecimal("15")));
        assertThat(Books.number(row.get(4))).isEqualByComparingTo("400");
    }

    @Test
    void aCoverCostsAPartOfTheRentAndLimitsWhatTheCustomerPays() {
        var owner = signUp("Covered");
        var books = new Books(owner);
        var r = new RentalDesk(owner);
        var cover = Fill.add(owner, "rental.cover", Map.of("name", "Basic cover", "percent", 10, "most", 50));
        owner.post("/api/records/rental.cover", Map.of("name", "Too much", "percent", 101, "most", 0)).is(422);
        var id = r.reserved(1, 3, List.of(with("itemId", r.camera, "unitId", r.one, "quantity", 1)));
        r.act(CONTRACT, id, "again").ok();
        int version = owner.get("/api/records/" + CONTRACT + "/" + id).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/" + CONTRACT + "/" + id, with("version", version, "values", with("coverId", cover))).ok();
        r.act(CONTRACT, id, "reserve").ok();
        // What is written on the contract counts, not what the cover becomes later.
        owner.put("/api/records/rental.cover/" + cover, with("version", 1, "values", with("percent", 90, "most", 1))).ok();
        var rent = amount(r.values(CONTRACT, id), "rent");
        assertThat(amount(r.values(CONTRACT, id), "coverPrice")).isEqualByComparingTo(rent.movePointLeft(1));
        r.out(id).ok();
        assertThat(amount(r.money(id), "total")).isEqualByComparingTo(rent.add(rent.movePointLeft(1)));
        r.post(id, "until", "endDate", day(4), "endTime", "09:00").ok();
        rent = amount(r.values(CONTRACT, id), "rent");
        assertThat(amount(r.money(id), "total")).isEqualByComparingTo(rent.add(rent.movePointLeft(1)));

        r.earlier(id, "2 days");
        r.back(id, List.of(with("hire", r.pieces(id).getFirst().get("hire"), "damaged", 1, "missing", 0, "note", "The screen is broken"))).ok();
        var damage = r.view(id).get("damages").get(0).get("id").asString();
        var path = "/api/records/" + DAMAGE + "/" + damage;
        owner.put(path, with("version", owner.get(path).ok().body().get("record").get("version").asInt(), "values", with("amount", 80, "proof", "Bill 7"))).ok();
        r.act(DAMAGE, damage, "charge").ok();
        assertThat(kinds(r.money(id))).endsWith("DAMAGE 50");
        // Not when they broke the rules.
        r.act(DAMAGE, damage, "again").ok();
        owner.put(path, with("version", owner.get(path).ok().body().get("record").get("version").asInt(), "values", with("coverLost", true))).ok();
        r.act(DAMAGE, damage, "charge").ok();
        assertThat(kinds(r.money(id))).endsWith("DAMAGE 50", "DAMAGE -50", "DAMAGE 80");
        var total = amount(r.money(id), "total");
        assertThat(amount(books.get("accounting.invoice", r.post(id, "invoice").ok().body().get("id").asString()), "total")).isEqualByComparingTo(total);
    }

    @Test
    void aLongRentalIsBilledMonthByMonthAndAnEarlierEndTakesAwayTheLastMonths() {
        var owner = signUp("Monthly");
        new Books(owner);
        var r = new RentalDesk(owner);
        var id = r.reserved(0, 100, List.of(line(r.chair, 2)), "billed", "MONTHLY", "startTime", "00:00", "endTime", "00:00");
        r.post(id, "sign", "signer", "Rena").ok();
        java.util.function.Function<String, BigDecimal> sum = where -> everything().sql("SELECT coalesce(sum(amount), 0) FROM rental.charge WHERE contract_id = ?::uuid AND " + where).param(id).query(BigDecimal.class).single();
        var rent = Books.number(r.values(CONTRACT, id).get("rent"));
        assertThat(sum.apply("true")).isEqualByComparingTo(rent);
        assertThat(everything().sql("SELECT count(*) FROM rental.charge WHERE contract_id = ?::uuid").param(id).query(Integer.class).single()).isEqualTo(4);
        var first = sum.apply("due_on <= current_date + 1");
        owner.daily();
        owner.daily();
        assertThat(r.money(id).get("bills")).hasSize(1);
        assertThat(Books.number(r.money(id).get("bills").get(0).get("total"))).isEqualByComparingTo(first);
        assertThat(r.money(id).get("nextOn").asString()).isEqualTo(java.time.LocalDate.now().plusMonths(1).toString());
        assertThat(r.post(id, "invoice").is(409).body().toString()).contains("The next month is billed on");
        r.post(id, "until", "endDate", day(40), "endTime", "00:00").ok();
        var shorter = Books.number(r.values(CONTRACT, id).get("rent"));
        assertThat(sum.apply("true")).isEqualByComparingTo(shorter);
        // The last months are gone, and nothing is paid back from the first one.
        assertThat(sum.apply("due_on > current_date + 40")).isEqualByComparingTo("0");
        assertThat(sum.apply("bill_id IS NULL")).isEqualByComparingTo(shorter.subtract(first));
        assertThat(sum.apply("bill_id IS NULL AND due_on IS NULL")).isEqualByComparingTo("0");
    }

    @Test
    void anOperatorGoesAlongAndTheHoursAreCharged() {
        var owner = signUp("Cranes");
        var r = new RentalDesk(owner);
        var driver = addMember(owner, "Staff");
        var who = driver.me().get("userId").asString();
        var id = r.reserved(1, 5, List.of(line(r.camera, 1)));
        var other = r.reserved(3, 8, List.of(line(r.camera, 1)));
        var type = "rental.operator_job";
        assertThat(owner.post("/api/records/" + type, with("contractId", id, "personId", who, "startsOn", day(1), "endsOn", day(6), "hourPrice", 20)).status()).as("after the rental").isEqualTo(422);
        var job = Fill.add(owner, type, with("contractId", id, "personId", who, "startsOn", day(1), "endsOn", day(4), "hourPrice", 20, "leastHours", 8));
        assertThat(owner.post("/api/records/" + type, with("contractId", other, "personId", who, "startsOn", day(4), "endsOn", day(5), "hourPrice", 20)).body().toString()).contains("another rental");
        assertThat(driver.get("/api/notifications").ok().body().toString()).contains("You go along with a rental");
        r.act(type, job, "charge").is(409);
        owner.put("/api/records/" + type + "/" + job, Map.of("version", owner.get("/api/records/" + type + "/" + job).ok().body().get("record").get("version").asInt(), "values", Map.of("hours", 6))).ok();
        r.act(type, job, "charge").ok();
        assertThat(kinds(r.money(id))).as("8 hours were agreed").contains("OPERATOR 160");
        r.act(type, job, "again").ok();
        assertThat(kinds(r.money(id))).contains("OPERATOR -160");
        r.act(type, job, "charge").ok();
        assertThat(driver.post("/api/records/" + type + "/" + job + "/actions/again").status()).isGreaterThanOrEqualTo(403);
        r.act(CONTRACT, id, "cancel").ok();
        assertThat(r.values(type, job).get("state").asString()).isEqualTo("CANCELLED");
        Fill.add(owner, type, with("contractId", other, "personId", who, "startsOn", day(4), "endsOn", day(5), "hourPrice", 20));
        r.act(type, job, "again").is(409);
    }

    @Test
    void theCustomerMayKeepTheItemAndPartOfTheRentCounts() {
        var owner = signUp("Keep");
        new Books(owner);
        var r = new RentalDesk(owner);
        var piano = Fill.add(owner, ITEM, Fill.with("name", "Piano", "kind", "UNIT", "rateId", r.rate, "buyPrice", 500, "rentCounts", 50));
        var unit = r.unit(piano, "PIANO-1");
        var stool = Fill.add(owner, ITEM, Fill.with("name", "Stool", "kind", "COUNTED", "rateId", r.rate, "stock", 5, "buyPrice", 20));
        owner.post("/api/records/" + ITEM, Fill.with("name", "Harp", "kind", "UNIT", "rateId", r.rate, "rentCounts", 50)).is(422);
        var id = r.reserved(0, 3, List.of(Fill.with("itemId", piano, "unitId", unit, "quantity", 1), line(stool, 2), line(r.chair, 1)));
        r.post(id, "sign", "signer", "Rena").ok();
        r.out(id).ok();
        var hires = new java.util.HashMap<String, String>();
        r.view(id).get("lines").forEach(l -> hires.put(l.get("item").asString(), l.get("id").asString()));

        var price = owner.get("/api/rental/contracts/" + id + "/buy/" + hires.get(piano)).ok().body();
        var rent = Books.number(price.get("rent"));
        assertThat(rent).isPositive();
        assertThat(Books.number(price.get("counts"))).isEqualByComparingTo(rent.divide(BigDecimal.valueOf(2)));
        assertThat(Books.number(price.get("pay"))).isEqualByComparingTo(new BigDecimal(500).subtract(rent.divide(BigDecimal.valueOf(2))));
        // Looking at the price changes nothing.
        assertThat(r.values(UNIT, unit).get("state").asString()).isEqualTo("READY");
        owner.get("/api/rental/contracts/" + id + "/buy/" + hires.get(r.chair)).is(409);
        r.post(id, "buy", "hire", hires.get(piano), "pay", 1).is(409);
        r.post(id, "buy", "hire", hires.get(piano), "pay", price.get("pay").asString()).ok();
        assertThat(r.values(UNIT, unit).get("state").asString()).isEqualTo("RETIRED");
        r.post(id, "buy", "hire", hires.get(piano), "pay", price.get("pay").asString()).is(409);
        r.post(id, "buy", "hire", hires.get(stool), "pay", 40).ok();
        assertThat(r.values(ITEM, stool).get("stock").asInt()).isEqualTo(3);
        assertThat(r.state(id)).isEqualTo("OUT");
        var bought = everything().sql("SELECT sum(amount) FROM rental.charge WHERE contract_id = ?::uuid AND kind = 'BUY'").param(id).query(BigDecimal.class).single();
        assertThat(bought).isEqualByComparingTo(Books.number(price.get("pay")).add(new BigDecimal(40)));
        var staff = addMember(owner, "Staff");
        staff.get("/api/rental/contracts/" + id + "/buy/" + hires.get(stool)).is(403);
    }

    @Test
    void itemsOfAnotherCompanyCanBeRentedOnWhileTheyAreHere() {
        var owner = signUp("Hired in");
        new Books(owner);
        var r = new RentalDesk(owner);
        var type = "rental.hired_in";
        var other = Fill.add(owner, "contacts.contact", Fill.with("name", "Big Hire", "kind", "ORGANISATION", "supplier", true));
        r.act(CONTRACT, r.quote(3, 5, List.of(line(r.chair, 14))), "reserve").is(409);
        var chairs = Fill.add(owner, type, Fill.with("supplierId", other, "itemId", r.chair, "quantity", 5, "startsOn", RentalDesk.day(2), "endsOn", RentalDesk.day(6), "cost", 60));
        r.act(type, chairs, "agree").ok();
        var party = r.reserved(3, 5, List.of(line(r.chair, 14)));
        // Before and after those days there are only our own.
        var later = r.quote(7, 9, List.of(line(r.chair, 11)));
        r.act(CONTRACT, later, "reserve").is(409);
        r.act(CONTRACT, r.quote(0, 1, List.of(line(r.chair, 11))), "reserve").is(409);
        r.act(type, chairs, "return").is(409);
        var rec = owner.get("/api/records/" + type + "/" + chairs).ok().body().get("record");
        java.util.function.BiFunction<String, Object, Integer> edit = (field, value) -> {
            var now = owner.get("/api/records/" + type + "/" + chairs).ok().body().get("record").get("version").asInt();
            return owner.put("/api/records/" + type + "/" + chairs, Map.of("version", now, "values", Map.of(field, value))).status();
        };
        assertThat(rec.get("values").get("number").asString()).startsWith("HIN-");
        assertThat(edit.apply("quantity", 9)).isEqualTo(422);
        // A customer has them until day 5, so they cannot go back on day 3. They may stay longer.
        assertThat(edit.apply("endsOn", RentalDesk.day(3))).isEqualTo(409);
        assertThat(edit.apply("endsOn", RentalDesk.day(9))).isEqualTo(200);
        r.act(CONTRACT, later, "reserve").ok();
        r.act(CONTRACT, later, "cancel").ok();
        assertThat(edit.apply("cost", 75)).isEqualTo(200);
        assertThat(everything().sql("SELECT sum(amount) FROM rental.upkeep WHERE item_id = ?::uuid AND archived_at IS NULL").param(r.chair).query(BigDecimal.class).single()).isEqualByComparingTo("75");
        r.act(CONTRACT, party, "cancel").ok();
        r.act(type, chairs, "return").ok();
        assertThat(r.values(ITEM, r.chair).get("stock").asInt()).isEqualTo(10);

        var camera = Fill.add(owner, type, Fill.with("supplierId", other, "itemId", r.camera, "quantity", 2, "startsOn", RentalDesk.day(0), "endsOn", RentalDesk.day(4), "cost", 50));
        r.act(type, camera, "agree").ok();
        r.reserved(1, 3, List.of(line(r.camera, 1), line(r.camera, 1), line(r.camera, 1)));
        r.act(type, camera, "cancel").is(409);
    }

    @Test
    void wellUsedItemsGiveAnIdeaForAHigherPrice() {
        var owner = signUp("Ideas");
        new Books(owner);
        var r = new RentalDesk(owner);
        everything().sql("UPDATE rental.item SET archived_at = now() WHERE company_id = ?::uuid AND id <> ?::uuid").params(owner.companyId(), r.chair).update();
        java.util.function.IntFunction<tools.jackson.databind.JsonNode> row = days -> owner.get("/api/reports/rental.prices?from=" + RentalDesk.day(-days) + "&to=" + RentalDesk.day(0)).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.apply(40).toString()).contains("Usual", "Rarely rented", "day").contains("90");
        assertThat(row.apply(3).toString()).contains("4 weeks or more");
        var id = r.reserved(0, 1, List.of(line(r.chair, 9)));
        r.post(id, "sign", "signer", "Rena").ok();
        r.out(id).ok();
        r.earlier(id, "50 days");
        assertThat(row.apply(40).toString()).contains("Almost always rented").contains("110");
    }

    @Test
    void aPickerCanLeaveOutOneKind() {
        var owner = signUp("Not kits");
        var rate = Fill.add(owner, "rental.rate", Map.of("name", "Prices", "prices", List.of(Map.of("per", "DAY", "price", "50"))));
        Fill.add(owner, "rental.item", Map.of("name", "Tent", "kind", "UNIT", "rateId", rate));
        Fill.add(owner, "rental.item", Map.of("name", "Chairs", "kind", "COUNTED", "rateId", rate));
        assertThat(owner.get("/api/records/rental.item/options?where=kind!%3DUNIT").ok().body().findValuesAsString("label")).containsExactly("Chairs");
        assertThat(owner.get("/api/records/rental.item/options?where=kind%3DUNIT").ok().body().findValuesAsString("label")).containsExactly("Tent");
    }
}
