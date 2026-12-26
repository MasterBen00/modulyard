package com.modulyard;

import static com.modulyard.AssetsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.Today;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class AssetsTest extends IntegrationTest {

    private static LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Dhaka")); }
    /** The first day of a month so many months ago. */
    private static LocalDate first(int monthsAgo) { return today().withDayOfMonth(1).minusMonths(monthsAgo); }
    private static String month(int monthsAgo) { return YearMonth.from(first(monthsAgo)).toString(); }
    private static BigDecimal n(String text) { return new BigDecimal(text); }

    /** Everyone starts at the same moment. Gives the status of each answer. */
    private static List<Integer> together(int people, IntFunction<Integer> work) throws Exception {
        var start = new CyclicBarrier(people);
        try (var pool = Executors.newFixedThreadPool(people)) {
            var all = new ArrayList<Callable<Integer>>();
            for (int i = 0; i < people; i++) {
                int me = i;
                all.add(() -> {
                    start.await();
                    return work.apply(me);
                });
            }
            var found = new ArrayList<Integer>();
            for (var f : pool.invokeAll(all)) found.add(f.get());
            return found;
        }
    }

    private static int count(String sql, Object... values) { return everything().sql(sql).params(List.of(values)).query(Integer.class).single(); }

    // ---- one holder and place at a time

    @Test
    void anAssetHasOneHolderAndPlaceEvenWhenTwoPeopleHandItOverAtOnce() throws Exception {
        var a = new AssetsDesk(signUp("Holders"));
        var asset = a.asset("Laptop", "serial", "SN 77/A");
        var people = new ArrayList<String>();
        for (int i = 0; i < 6; i++) people.add(a.add("contacts.contact", "name", "Person " + i, "kind", "PERSON"));
        var now = a.holding(asset).get("now").get("id").asString();
        var statuses = together(6, i -> a.handOver(asset, "from", now, "holderContactId", people.get(i), "placeId", a.store).status());
        assertThat(statuses).containsOnlyOnce(200).allMatch(s -> s == 200 || s == 409);
        assertThat(count("SELECT count(*) FROM assets.assignment WHERE asset_id = ?::uuid AND ended_at IS NULL", asset)).isEqualTo(1);
        var holder = a.holding(asset).get("now").get("holder").asString();
        assertThat(a.record(AssetsDesk.ASSET, asset).get("labels").get("holderContactId").asString()).isEqualTo(holder);

        // Without saying what they looked at they come one after another, and still only the last one counts.
        assertThat(together(6, i -> a.handOver(asset, "holderContactId", people.get(i)).status())).allMatch(s -> s == 200);
        assertThat(count("SELECT count(*) FROM assets.assignment WHERE asset_id = ?::uuid AND ended_at IS NULL", asset)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM assets.assignment WHERE asset_id = ?::uuid", asset)).isEqualTo(8);

        // Even code that forgets every rule is stopped by the database.
        assertThatThrownBy(() -> everything().sql("INSERT INTO assets.assignment (company_id, name, asset_id, kind) SELECT company_id, 'x', id, 'MOVE' FROM assets.asset WHERE id = ?::uuid").param(asset).update()).hasMessageContaining("one_holder_and_place_at_a_time");
        assertThatThrownBy(() -> everything().sql("UPDATE assets.asset SET holder_id = (SELECT id FROM platform.app_user LIMIT 1) WHERE id = ?::uuid").param(asset).update()).hasMessageContaining("one_holder");
    }

    @Test
    void givingReturningAndMovingKeepsConditionSignatureAndHistory() throws Exception {
        var a = new AssetsDesk(signUp("Handing"));
        var me = a.owner.me().get("userId").asString();
        var asset = a.asset("Camera");
        a.handOver(asset, "holderId", me, "placeId", a.office, "dueBackOn", today().plusDays(2), "condition", "GOOD", "note", "For the fair", "signedBy", "Rina", "signature", SIGNATURE).ok();
        assertThat(a.text(AssetsDesk.ASSET, asset, "state")).isEqualTo("GIVEN");
        var now = a.holding(asset).get("now");
        assertThat(now.get("signed").asBoolean()).isTrue();
        var picture = a.owner.download("GET", "/api/assets/assignments/" + now.get("id").asString() + "/signature", null);
        assertThat(picture.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(picture.body()).startsWith((byte) 0x89, (byte) 'P');
        a.handOver(asset, "holderId", me, "signedBy", "Rina", "signature", "data:text/html;base64,PHNjcmlwdD4=").is(422);
        a.handOver(asset, "holderId", me, "signature", SIGNATURE).is(422);
        a.handOver(asset).is(422);
        a.edit(AssetsDesk.ASSET, asset, "placeId", a.store).is(422);

        // It should have come back: whoever has it and those who hand over hear it once.
        try (var later = Today.pretend(today().plusDays(3))) {
            a.owner.daily();
            a.owner.daily();
        }
        assertThat(count("SELECT count(*) FROM platform.notification WHERE record_id = ?::uuid AND text LIKE '%expected back%'", asset)).isEqualTo(1);

        a.handOver(asset, "placeId", a.store, "condition", "WORN").ok();
        a.handOver(asset, "placeId", a.office).ok();
        assertThat(a.text(AssetsDesk.ASSET, asset, "state")).isEqualTo("FREE");
        assertThat(a.text(AssetsDesk.ASSET, asset, "condition")).isEqualTo("WORN");
        assertThat(a.holding(asset).get("history").valueStream().map(h -> h.get("kind").asString()).toList()).containsExactly("MOVE", "RETURN", "GIVE", "START");
    }

    @Test
    void partsGoWhereverTheirAssetGoes() throws Exception {
        var a = new AssetsDesk(signUp("Parts"));
        var machine = a.asset("Machine");
        var motor = a.asset("Motor", "placeId", a.store);
        var gear = a.asset("Gear", "parentId", motor, "placeId", null);
        a.edit(AssetsDesk.ASSET, motor, "parentId", machine).ok();
        assertThat(a.holding(gear).get("partOf").get("name").asString()).isEqualTo("Machine");
        assertThat(a.holding(gear).get("now").get("place").asString()).isEqualTo("Office");
        a.handOver(motor, "placeId", a.store).is(409);
        a.edit(AssetsDesk.ASSET, machine, "parentId", gear).is(422);
        a.edit(AssetsDesk.ASSET, machine, "parentId", machine).is(422);
        a.handOver(machine, "placeId", a.store).ok();
        a.edit(AssetsDesk.ASSET, motor, "parentId", null).ok();
        assertThat(a.holding(motor).get("now").get("place").asString()).isEqualTo("Store room");
        assertThat(a.report("location", "").toString()).contains("Gear");

        // Two that become part of each other at the same moment cannot both win.
        var one = a.asset("One");
        var two = a.asset("Two");
        for (int round = 0; round < 5; round++) {
            assertThat(together(2, i -> a.edit(AssetsDesk.ASSET, i == 0 ? one : two, "parentId", i == 0 ? two : one).status())).allMatch(s -> s == 200 || s == 409 || s == 422);
            assertThat(count("SELECT count(*) FROM assets.asset WHERE id IN (?::uuid, ?::uuid) AND parent_id IS NOT NULL", one, two)).isLessThanOrEqualTo(1);
            for (var id : List.of(one, two)) a.edit(AssetsDesk.ASSET, id, "parentId", null).ok();
        }
    }

    // ---- what it is worth

    @Test
    void straightLineByWholeMonthsAndByDaysMatchesTheSumsByHand() throws Exception {
        var a = new AssetsDesk(signUp("Straight"));
        // 1000 less 100 over 7 months is 128.571..., so six times 128.57 and the rest, 128.58, in the last month.
        var whole = a.asset("Whole");
        a.value(whole, 1000, first(3).plusDays(14), "method", "STRAIGHT", "lifeMonths", 7, "residual", 100, "startRule", "MONTH").ok();
        assertThat(a.plan(whole)).containsExactly("128.57", "128.57", "128.57", "128.57", "128.57", "128.57", "128.58");

        // 1200 over 4 months is 300 a month. From 16 April 15 of 30 days count, which is half, and the other half comes after the last month.
        var days = a.asset("Days");
        a.value(days, 1200, LocalDate.of(2025, 4, 1), "method", "STRAIGHT", "lifeMonths", 4, "residual", 0, "startRule", "DAYS", "depreciateFrom", LocalDate.of(2025, 4, 16)).ok();
        assertThat(a.plan(days)).containsExactly("150", "300", "300", "300", "150");
        assertThat(a.value(days).get("plan").get(0).get("month").asString()).isEqualTo("2025-04-01");
        a.check();
    }

    @Test
    void decliningBalanceSwitchesToEvenAmountsAndEndsOnTheResidualValue() throws Exception {
        var a = new AssetsDesk(signUp("Declining"));
        // 40% of 12000 is 4800, 400 a month. Then 40% of 7200, 240 a month, and of 4320, 144 a month. Of the 2592 that is left 40% would be
        // 86.40 a month, but over two years evenly it is 108, so it stays with that.
        var asset = a.asset("Press");
        a.value(asset, 12000, first(1), "method", "DECLINING", "ratePercent", 40, "lifeMonths", 60, "residual", 0).ok();
        var expected = new ArrayList<String>();
        for (var amount : List.of("400", "240", "144", "108", "108")) expected.addAll(Collections.nCopies(12, amount));
        assertThat(a.plan(asset)).containsExactlyElementsOf(expected);

        // With 5000 as the end, 4800 fits in the first year and 2200 is left. At 240 a month that takes nine months and 40.
        var stops = a.asset("Stops");
        a.value(stops, 12000, first(1), "method", "DECLINING", "ratePercent", 40, "lifeMonths", 60, "residual", 5000).ok();
        var plan = a.plan(stops);
        assertThat(plan.subList(0, 12)).allMatch("400"::equals);
        assertThat(plan.subList(12, 21)).allMatch("240"::equals);
        assertThat(plan.subList(21, plan.size())).containsExactly("40");
        assertThat(n(a.value(stops).get("plan").get(plan.size() - 1).get("bookValue").asString())).isEqualByComparingTo("5000");
    }

    @Test
    void depreciationByUseFollowsTheMeterAndNeverPassesTheEnd() throws Exception {
        var a = new AssetsDesk(signUp("Units"));
        var asset = a.asset("Van");
        var meter = a.add(METER, "name", "Odometer", "assetId", asset, "unit", "km");
        // The meter has to say where the count starts.
        a.value(asset, 9000, first(3), "method", "UNITS", "meterId", meter, "lifeUnits", 10000, "residual", 1000).is(422);
        a.read(meter, 500, first(4)).ok();
        a.value(asset, 9000, first(3), "method", "UNITS", "meterId", meter, "lifeUnits", 10000, "residual", 1000).ok();
        a.read(meter, 1750, first(3).plusDays(9)).ok();
        // The first month 1250 of 10000 km, so 8000 x 0.125 = 1000. The second nothing.
        a.depreciate(month(2)).ok();
        assertThat(a.money(asset, "depreciated")).isEqualByComparingTo("1000");
        // Then far more than its whole life: only the 7000 that is left.
        a.read(meter, 99999, first(1).plusDays(3)).ok();
        a.depreciate(month(1)).ok();
        assertThat(a.money(asset, "bookValue")).isEqualByComparingTo("1000");
        assertThat(a.value(asset).get("note").asString()).contains("fully depreciated");
        a.check();
    }

    @Test
    void eachMonthIsPostedOnceAlsoWhenTheDailyWorkRunsTwiceAndTheRegisterEqualsTheBooks() throws Exception {
        var a = new AssetsDesk(signUp("Months"));
        var asset = a.asset("Oven");
        var other = a.asset("Fridge");
        a.value(asset, 1200, first(3), "lifeMonths", 12).ok();
        a.value(other, 600, first(2), "lifeMonths", 6).ok();
        var owner = a.owner.companyId();
        together(4, i -> {
            if (i % 2 == 0) return a.depreciate(month(1)).status();
            try (var ignored = com.modulyard.platform.Actor.enter(com.modulyard.platform.Actor.system(owner))) {
                dailyTransaction.executeWithoutResult(s -> dailyWork.stream().filter(d -> d.getClass().getSimpleName().startsWith("AssetsDepreciation")).forEach(d -> d.run(today())));
            }
            return 200;
        }).forEach(s -> assertThat(s).isEqualTo(200));
        assertThat(count("SELECT count(*) FROM assets.value_change WHERE asset_id = ?::uuid AND kind = 'DEPRECIATION'", asset)).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM accounting.entry WHERE source_id = ?::uuid AND journal = 'GENERAL'", asset)).isEqualTo(3);
        assertThat(a.money(asset, "bookValue")).isEqualByComparingTo("900");
        assertThat(a.money(other, "bookValue")).isEqualByComparingTo("400");
        a.check();
        var books = a.report("books", "on=" + first(1).minusDays(1));
        assertThat(books.get("problem").isNull()).as("also on an earlier day").isTrue();
        assertThat(a.report("value", "on=" + first(1).minusDays(1)).get("rows").toString()).contains("1000", "500");
        assertThat(a.depreciate(month(1)).ok().body().get("posted").asInt()).isZero();
        a.depreciate(month(0)).is(422);
        assertThatThrownBy(() -> everything().sql("UPDATE assets.asset SET depreciated = 1201, book_value = -1 WHERE id = ?::uuid").param(asset).update()).hasMessageContaining("never_below_residual");
        assertThatThrownBy(() -> everything().sql("INSERT INTO assets.value_change (company_id, asset_id, kind, date, month, about) SELECT company_id, id, 'DEPRECIATION', ?::date, ?::date, 'x' FROM assets.asset WHERE id = ?::uuid").params(first(1).toString(), first(1).toString(), asset).update()).hasMessageContaining("one_depreciation_a_month");

        // The value explains itself: the start and each entry, with its number in the books.
        var changes = a.value(asset).get("changes");
        assertThat(changes.valueStream().map(c -> c.get("kind").asString()).toList()).containsExactly("OPENING", "DEPRECIATION", "DEPRECIATION", "DEPRECIATION");
        assertThat(changes.get(3).get("entry").asString()).startsWith("JE-");
        assertThat(n(changes.get(3).get("bookValue").asString())).isEqualByComparingTo("900");

        // All of it lands exactly on the end, a year on, and then stops.
        try (var later = Today.pretend(today().plusYears(2))) {
            a.depreciate(YearMonth.from(today()).plusMonths(20).toString()).ok();
        }
        assertThat(a.money(asset, "bookValue")).isEqualByComparingTo("0");
        assertThat(count("SELECT count(*) FROM assets.value_change WHERE asset_id = ?::uuid AND kind = 'DEPRECIATION'", asset)).isEqualTo(12);
        a.check();
    }

    @Test
    void aClosedMonthStopsDepreciationWithAClearMessage() throws Exception {
        var a = new AssetsDesk(signUp("Closed"));
        var asset = a.asset("Desk");
        a.value(asset, 1200, first(3), "lifeMonths", 12).ok();
        everything().sql("UPDATE accounting.settings SET locked_until = ?::date WHERE company_id = ?").params(first(2).minusDays(1).toString(), a.owner.companyId()).update();
        assertThat(a.owner.get("/api/assets/depreciation?month=" + month(1)).ok().body().get("problem").asString()).contains("The books are closed until");
        assertThat(a.depreciate(month(1)).is(422).body().get("fields").get("month").asString()).contains("closed until", "choose a later day");
        a.owner.daily();
        a.owner.daily();
        assertThat(a.money(asset, "depreciated")).isEqualByComparingTo("0");
        assertThat(count("SELECT count(*) FROM platform.notification WHERE record_id = ?::uuid AND text LIKE 'Depreciation was not posted.%'", asset)).isEqualTo(1);
        a.depreciate(month(1), "postOn", first(3)).is(422);
        // The closed month goes on the chosen day. The open ones keep their own.
        a.depreciate(month(1), "postOn", first(1)).ok();
        assertThat(everything().sql("SELECT date::text FROM accounting.entry WHERE source_id = ?::uuid AND journal = 'GENERAL' ORDER BY id").param(asset).query(String.class).list()).containsExactly(first(1).toString(), first(1).minusDays(1).toString(), first(0).minusDays(1).toString());
        a.check();
    }

    @Test
    void aPurchaseComesFromABillLineAndTwoAssetsCannotShareTheSameMoney() throws Exception {
        var a = new AssetsDesk(signUp("Bills"));
        var supplier = a.add("contacts.contact", "name", "Machine Shop", "kind", "ORGANISATION", "supplier", true);
        var bill = a.books.post(BILL, with("contactId", supplier, "date", first(2), "reference", "M-1", "lines", List.of(Map.of("description", "Two saws", "quantity", 2, "price", 500), Map.of("description", "Bench", "quantity", 1, "price", 300, "accountId", a.books.account("1500")))));
        var lines = a.owner.get("/api/assets/bill-lines?search=machine").ok().body();
        assertThat(lines.valueStream().map(l -> l.get("description").asString()).toList()).containsExactly("Two saws", "Bench");
        var saws = lines.get(0).get("id").asString();
        var assets = new ArrayList<String>();
        for (int i = 0; i < 4; i++) assets.add(a.asset("Saw " + i));
        assertThat(together(4, i -> a.owner.post("/api/assets/" + assets.get(i) + "/value", with("from", "BILL", "billLineId", saws, "cost", 500)).status())).containsOnly(200, 422).filteredOn(s -> s == 200).hasSize(2);
        assertThat(a.books.figure(a.report("books", "on=2099-12-31"), "Furniture and equipment", 3)).as("the bench is not in the register yet").isEqualByComparingTo("300");
        assertThat(a.books.report("trial_balance", "on=2099-12-31").toString()).as("all of it moved to the asset account").doesNotContain("Purchases");

        // The bench was on the asset account already, so nothing has to move, and undoing leaves the bill alone.
        var bench = a.asset("Bench");
        a.owner.post("/api/assets/" + bench + "/value", with("from", "BILL", "billLineId", lines.get(1).get("id").asString())).ok();
        assertThat(count("SELECT count(*) FROM accounting.entry WHERE source_id = ?::uuid", bench)).isZero();
        assertThat(a.text(AssetsDesk.ASSET, bench, "supplierId")).isEqualTo(supplier);
        assertThat(a.text(AssetsDesk.ASSET, bench, "boughtOn")).isEqualTo(first(2).toString());
        assertThat(a.value(bench).get("changes").get(0).get("billId").asString()).isEqualTo(bill);
        a.check();
        a.owner.post("/api/assets/" + bench + "/value/undo", Map.of()).ok();
        assertThat(a.report("books", "on=2099-12-31").get("problem").asString()).contains("without the register");
        a.owner.post("/api/assets/" + bench + "/value", with("from", "BILL", "billLineId", lines.get(1).get("id").asString())).ok();
        a.check();
    }

    @Test
    void anOpeningValueCanCarryEarlierDepreciationAndCanBeUndone() throws Exception {
        var a = new AssetsDesk(signUp("Opening"));
        var asset = a.asset("Lathe");
        a.owner.post("/api/assets/" + asset + "/value", with("from", "OPENING", "cost", 5000, "date", first(1))).is(422);
        a.owner.post("/api/assets/" + asset + "/value", with("from", "OPENING", "cost", 5000, "date", first(1), "againstId", a.books.account("1100"))).is(422);
        a.owner.post("/api/assets/" + asset + "/value", with("from", "OPENING", "cost", 5000, "depreciated", 2000, "date", first(1), "againstId", a.books.account("3900"), "terms", with("lifeMonths", 10))).ok();
        assertThat(a.plan(asset)).hasSize(10).allMatch("300"::equals);
        a.check();
        a.depreciate(month(1)).ok();
        // Changing the rules after the first month would make the posted ones wrong.
        a.owner.put("/api/assets/" + asset + "/value", with("lifeMonths", 20)).is(409);
        a.owner.post("/api/assets/" + asset + "/value/undo", Map.of()).ok();
        assertThat(a.money(asset, "depreciated")).isEqualByComparingTo("2000");
        a.check();
        a.owner.put("/api/assets/" + asset + "/value", with("lifeMonths", 20)).ok();
        assertThat(a.plan(asset)).hasSize(20).allMatch("150"::equals);
        a.owner.post("/api/assets/" + asset + "/value/undo", Map.of()).ok();
        assertThat(a.money(asset, "cost")).isEqualByComparingTo("0");
        a.check();
        assertThat(a.owner.post("/api/assets/" + asset + "/value/undo", Map.of()).status()).isEqualTo(409);
    }

    // ---- the end

    @Test
    void sellingPostsTheGainAndTheAssetCannotBeUsedAnyMore() throws Exception {
        var a = new AssetsDesk(signUp("Selling"));
        var asset = a.asset("Truck");
        a.value(asset, 12000, first(3), "lifeMonths", 24, "residual", 0).ok();
        a.owner.post("/api/assets/" + asset + "/leave", with("kind", "SOLD", "amount", 11000)).is(422);
        a.owner.post("/api/assets/" + asset + "/leave", with("kind", "SOLD")).is(422);
        // Three months of 500 are posted on the way out, none for the month it leaves. 11000 - 10500 is a gain of 500.
        var disposal = a.owner.post("/api/assets/" + asset + "/leave", with("kind", "SOLD", "amount", 11000, "accountId", a.books.account("1000"))).ok().body().get("id").asString();
        assertThat(Books.number(a.get(DISPOSAL, disposal).get("bookValue"))).isEqualByComparingTo("10500");
        assertThat(Books.number(a.get(DISPOSAL, disposal).get("gain"))).isEqualByComparingTo("500");
        var trial = a.books.report("trial_balance", "on=2099-12-31");
        assertThat(a.books.figure(trial, "Gain or loss on assets sold", 2)).isEqualByComparingTo("500");
        assertThat(a.books.figure(trial, "Cash", 1)).isEqualByComparingTo("11000");
        a.check();

        assertThat(a.text(AssetsDesk.ASSET, asset, "state")).isEqualTo("DISPOSED");
        assertThat(a.get(AssetsDesk.ASSET, asset).get("placeId").isNull()).isTrue();
        assertThat(a.handOver(asset, "placeId", a.store).is(409).body().toString()).contains("sold or disposed");
        a.value(asset, 5, today()).is(409);
        a.owner.post("/api/assets/" + asset + "/leave", with("kind", "LOST")).is(409);
        a.owner.post("/api/records/" + REQUEST, with("title", "Broken", "assetId", asset, "priority", "LOW")).is(422);
        assertThat(a.depreciate(month(1)).ok().body().get("posted").asInt()).isZero();
        assertThatThrownBy(() -> everything().sql("INSERT INTO assets.assignment (company_id, name, asset_id, kind) SELECT company_id, 'x', id, 'MOVE' FROM assets.asset WHERE id = ?::uuid").param(asset).update()).hasMessageContaining("disposed asset cannot be assigned or depreciated");
        assertThatThrownBy(() -> everything().sql("INSERT INTO assets.value_change (company_id, asset_id, kind, date, month, about) SELECT company_id, id, 'DEPRECIATION', '2090-01-31', '2090-01-01', 'x' FROM assets.asset WHERE id = ?::uuid").param(asset).update()).hasMessageContaining("disposed asset cannot be assigned or depreciated");

        // A mistake is taken back in full.
        a.act(DISPOSAL, disposal, "undo").ok();
        assertThat(a.money(asset, "bookValue")).isEqualByComparingTo("10500");
        assertThat(a.holding(asset).get("now").get("place").asString()).isEqualTo("Office");
        a.act(DISPOSAL, disposal, "undo").is(409);
        a.check();
        // Now the buyer still owes it, and it is a loss.
        var buyer = a.add("contacts.contact", "name", "Buyer", "kind", "PERSON", "customer", true);
        a.owner.post("/api/assets/" + asset + "/leave", with("kind", "SOLD", "amount", 10000, "buyerId", buyer)).ok();
        assertThat(count("SELECT count(*) FROM accounting.open_item WHERE contact_id = ?::uuid AND balance = 10000", buyer)).isEqualTo(1);
        assertThat(a.books.figure(a.books.report("trial_balance", "on=2099-12-31"), "Gain or loss on assets sold", 1)).isEqualByComparingTo("500");
        a.check();
    }

    @Test
    void byDaysTheMonthItLeavesCountsInPart() throws Exception {
        var a = new AssetsDesk(signUp("Scrap"));
        var asset = a.asset("Kiln");
        // 3000 over 10 months from 1 April 2025. Gone on 11 June: April and May in full, and 10 of the 30 days of June, 100.
        a.value(asset, 3000, LocalDate.of(2025, 4, 1), "lifeMonths", 10, "startRule", "DAYS").ok();
        var part = a.asset("Door", "parentId", asset, "placeId", null);
        assertThat(a.owner.post("/api/assets/" + asset + "/leave", with("kind", "SCRAPPED", "date", "2025-06-11")).is(409).body().toString()).contains("Other assets are part of this one");
        a.edit(AssetsDesk.ASSET, part, "parentId", null).ok();
        var disposal = a.owner.post("/api/assets/" + asset + "/leave", with("kind", "SCRAPPED", "date", "2025-06-11", "reason", "Cracked")).ok().body().get("id").asString();
        assertThat(Books.number(a.get(DISPOSAL, disposal).get("bookValue"))).isEqualByComparingTo("2300");
        assertThat(Books.number(a.get(DISPOSAL, disposal).get("gain"))).isEqualByComparingTo("-2300");
        a.check();
    }

    // ---- meters and maintenance

    @Test
    void aMeterNeverGoesBackWithoutARecordedReset() throws Exception {
        var a = new AssetsDesk(signUp("Meters"));
        var asset = a.asset("Generator");
        var meter = a.add(METER, "name", "Hours", "assetId", asset, "unit", "h");
        a.read(meter, 100, today().minusDays(5)).ok();
        assertThat(a.read(meter, 90, today()).is(422).body().get("fields").get("value").asString()).contains("last reading was 100 h", "record a reset");
        a.read(meter, 120, today().minusDays(6)).is(422);
        a.read(meter, 0, today(), "reset", "RESTARTED").is(422);
        a.read(meter, 5, today().minusDays(1), "reset", "RESTARTED", "reason", "New counter fitted").ok();
        a.read(meter, 25, today().minusDays(1)).ok();
        assertThat(Books.number(a.get(METER, meter).get("total"))).as("100 before, 20 after").isEqualByComparingTo("120");
        a.read(meter, 2500, today().minusDays(1)).ok();
        a.read(meter, 30, today().minusDays(1), "reset", "MISTAKE", "reason", "Typed two zeros too many").ok();
        assertThat(Books.number(a.get(METER, meter).get("total"))).isEqualByComparingTo("125");
        assertThat(a.owner.get("/api/assets/meters/" + meter + "/readings").ok().body().get(0).get("reason").asString()).contains("two zeros");

        together(6, i -> a.read(meter, 40 + 10 * i, today()).status());
        assertThat(count("SELECT count(*) FROM (SELECT value, lag(value) OVER (ORDER BY created_at, id) AS before, reset FROM assets.meter_reading WHERE meter_id = ?::uuid) x WHERE value < before AND reset IS NULL", meter)).isZero();
        assertThatThrownBy(() -> everything().sql("INSERT INTO assets.meter_reading (company_id, meter_id, read_on, value, total) SELECT company_id, id, '2090-01-01', 1, 9999 FROM assets.meter WHERE id = ?::uuid").param(meter).update()).hasMessageContaining("cannot go backwards");
    }

    @Test
    void eachDueDateMakesOneWorkOrderAlsoWhenTheDailyWorkRunsTwiceAtOnce() throws Exception {
        var a = new AssetsDesk(signUp("Due"));
        var plans = new ArrayList<String>();
        for (int i = 0; i < 4; i++) plans.add(a.add(PLAN, "name", "Service " + i, "assetId", a.asset("Pump " + i), "dueBy", "DATE", "every", 1, "everyUnit", "MONTH", "nextOn", today().plusDays(3), "daysBefore", i == 3 ? 0 : 5, "countFrom", i == 1 ? "FIXED" : "DONE"));
        var company = a.owner.companyId();
        for (int round = 0; round < 2; round++) together(4, i -> {
            try (var ignored = com.modulyard.platform.Actor.enter(com.modulyard.platform.Actor.system(company))) {
                dailyTransaction.executeWithoutResult(s -> dailyWork.stream().filter(d -> d.getClass().getSimpleName().startsWith("AssetsMaintenance")).forEach(d -> d.run(today())));
            }
            return 200;
        });
        assertThat(count("SELECT count(*) FROM assets.work_order WHERE company_id = ?", company)).isEqualTo(3);
        assertThat(a.find(ORDER, "planId", plans.get(3))).isEmpty();
        assertThatThrownBy(() -> everything().sql("INSERT INTO assets.work_order (company_id, number, title, asset_id, kind, plan_id, round, state) SELECT company_id, 'X', title, asset_id, kind, plan_id, round, 'DONE' FROM assets.work_order WHERE plan_id = ?::uuid").param(plans.get(0)).update()).hasMessageContaining("one_order_for_each_time_it_is_due");

        // Done today: a month from today, or a month from the day it was due.
        for (int i = 0; i < 2; i++) {
            var order = a.find(ORDER, "planId", plans.get(i)).get(0);
            assertThat(order.get("values").get("dueOn").asString()).isEqualTo(today().plusDays(3).toString());
            a.start(order.get("id").asString()).ok();
            a.finish(order.get("id").asString()).ok();
        }
        assertThat(a.text(PLAN, plans.get(0), "nextOn")).isEqualTo(today().plusMonths(1).toString());
        assertThat(a.text(PLAN, plans.get(1), "nextOn")).isEqualTo(today().plusDays(3).plusMonths(1).toString());
        a.owner.daily();
        assertThat(count("SELECT count(*) FROM assets.work_order WHERE company_id = ?", company)).isEqualTo(3);
        a.act(PLAN, plans.get(0), "order").ok();
        a.act(PLAN, plans.get(0), "order").is(409);
    }

    @Test
    void maintenanceByMeterAndByEitherComesWithTheReadingThatReachesIt() throws Exception {
        var a = new AssetsDesk(signUp("Use"));
        var asset = a.asset("Van");
        var meter = a.add(METER, "name", "Odometer", "assetId", asset, "unit", "km");
        a.read(meter, 1000, today().minusDays(9)).ok();
        var plan = a.add(PLAN, "name", "Oil", "assetId", asset, "dueBy", "EITHER", "every", 1, "everyUnit", "YEAR", "nextOn", today().plusDays(200), "meterId", meter, "everyUse", 5000);
        assertThat(Books.number(a.get(PLAN, plan).get("nextAt"))).isEqualByComparingTo("6000");
        a.owner.post("/api/records/" + PLAN, with("name", "Wrong", "assetId", a.asset("Other"), "dueBy", "METER", "meterId", meter, "everyUse", 10)).is(422);
        assertThat(a.read(meter, 5999, today().minusDays(2)).ok().body().get("orders")).isEmpty();
        assertThat(together(3, i -> a.read(meter, 6100, today()).status())).allMatch(s -> s == 200);
        assertThat(a.find(ORDER, "planId", plan)).hasSize(1);
        var order = a.find(ORDER, "planId", plan).get(0).get("id").asString();
        a.act(ORDER, order, "cancel").ok();
        assertThat(Books.number(a.get(PLAN, plan).get("nextAt"))).isEqualByComparingTo("11100");
        // The date can come first too.
        try (var later = Today.pretend(today().plusYears(1))) {
            a.owner.daily();
        }
        assertThat(count("SELECT count(*) FROM assets.work_order WHERE plan_id = ?::uuid", plan)).isEqualTo(2);
    }

    @Test
    void aBreakdownBecomesAWorkOrderWithChecksHoursPartsCostsAndDowntime() throws Exception {
        var a = new AssetsDesk(signUp("Repair"));
        var staff = addMember(a.owner, "Staff");
        a.owner.put("/api/assets/settings", with("hourlyRate", 20, "alertUserId", a.owner.me().get("userId").asString(), "autoDepreciation", true)).ok();
        var asset = a.asset("Mixer", "supplierId", a.add("contacts.contact", "name", "Mixers Ltd", "kind", "ORGANISATION", "supplier", true), "boughtOn", today().minusDays(30), "warrantyUntil", today().plusDays(60));
        var request = staff.post("/api/records/" + REQUEST, with("title", "Smells burnt", "assetId", asset, "priority", "URGENT", "stopped", true)).ok().body().get("id").asString();
        staff.upload("/api/files/of/" + REQUEST + "/" + request, "photo.png", java.util.Base64.getDecoder().decode(SIGNATURE.substring(SIGNATURE.indexOf(',') + 1))).ok();
        assertThat(a.owner.get("/api/notifications").ok().body().toString()).contains("Urgent breakdown: Smells burnt, Mixer");
        staff.post("/api/records/" + REQUEST + "/" + request + "/actions/take", Map.of()).is(403);
        everything().sql("UPDATE assets.request SET reported_at = now() - interval '3 hours' WHERE id = ?::uuid").param(request).update();
        a.act(REQUEST, request, "take").ok();
        a.act(REQUEST, request, "order").ok();
        a.act(REQUEST, request, "order").is(409);
        var order = a.find(ORDER, "requestId", request).get(0).get("id").asString();

        // The warranty is shown, and someone has to say who pays before the repair starts.
        var before = a.owner.get("/api/assets/orders/" + order).ok().body();
        assertThat(before.get("ask").asBoolean()).isTrue();
        assertThat(before.get("supplier").asString()).isEqualTo("Mixers Ltd");
        assertThat(a.start(order).is(422).body().get("fields").get("warranty").asString()).contains("under warranty until", "Mixers Ltd");
        a.finish(order).is(409);
        a.start(order, "warranty", "CLAIM").ok();

        var list = a.add(CHECKLIST, "name", "Electric", "lines", List.of(Map.of("text", "Earth measured", "needed", true), Map.of("text", "Cleaned", "needed", false)));
        var item = a.add("catalogue.item", "unitId", a.add("catalogue.unit", "name", "Piece " + System.nanoTime(), "symbol", "pc", "decimals", 0), "name", "Fuse check", "kind", "SERVICE", "state", "ACTIVE", "cost", "7.5");
        a.edit(ORDER, order, "checklistId", list, "labour", List.of(Map.of("hours", "2.5"), Map.of("hours", 1)), "parts", List.of(Map.of("itemId", item, "quantity", 2)), "costs", List.of(Map.of("description", "Motor shop", "amount", 100))).ok();
        assertThat(a.finish(order).is(422).body().get("fields").get("checks").asString()).contains("Earth measured");
        var checks = a.get(ORDER, order).get("checks");
        a.edit(ORDER, order, "checks", List.of(Map.of("id", checks.get(0).get("id").asString(), "text", "Earth measured", "needed", true, "done", true), Map.of("text", "Cleaned"))).ok();
        assertThat(a.finish(order).is(422).body().get("fields").get("costs").asString()).contains("say that we pay");
        a.owner.post("/api/assets/orders/" + order + "/payer", with("warranty", "PAID")).ok();
        a.finish(order, "result", "New motor", "cause", "MAGIC").is(422);
        a.finish(order, "result", "New motor", "cause", "PART").ok();
        var failures = a.owner.get("/api/reports/assets.failures").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(failures.get(2).asInt()).isEqualTo(1);
        assertThat(failures.get(5).asString()).isEqualTo("Bad part");
        assertThat(Books.number(a.owner.get("/api/reports/assets.replace").ok().body().get("result").get("rows").get(0).get("values").get(5))).isEqualByComparingTo("185");

        // 3.5 hours x 20 = 70, parts 15, outside 100. Stopped for three hours.
        var done = a.get(ORDER, order);
        assertThat(Books.number(done.get("labourCost"))).isEqualByComparingTo("70");
        assertThat(Books.number(done.get("partsCost"))).isEqualByComparingTo("15");
        assertThat(Books.number(done.get("totalCost"))).isEqualByComparingTo("185");
        assertThat(Books.number(done.get("downtimeHours"))).isBetween(n("2.9"), n("3.2"));
        assertThat(a.text(REQUEST, request, "state")).isEqualTo("DONE");
        assertThat(staff.get("/api/notifications").ok().body().toString()).contains("solved");
        a.edit(ORDER, order, "title", "x").is(422);
        assertThat(a.report("cost", "").get("rows").toString()).contains("Mixer", "185");
        assertThat(a.report("downtime", "").get("rows").toString()).contains("Mixer");
        a.add(ORDER, "title", "Late one", "assetId", asset, "kind", "OTHER", "dueOn", today().minusDays(3));
        assertThat(a.report("overdue", "").get("rows").toString()).contains("Late one", "3");
        assertThat(a.owner.post("/api/assets/" + asset + "/leave", with("kind", "LOST")).is(409).body().toString()).contains("still work open");
    }

    // ---- looking around

    @Test
    void anAuditFindsWhatIsMissingAndUnexpectedAndCorrectsItWithOnePress() throws Exception {
        var a = new AssetsDesk(signUp("Audit"));
        var shelf = a.add(PLACE, "name", "Shelf", "parentId", a.store);
        a.edit(PLACE, a.store, "parentId", shelf).is(422);
        var here = a.asset("Here", "placeId", a.store);
        var below = a.asset("Below", "placeId", shelf);
        var gone = a.asset("Gone", "placeId", a.store);
        var moved = a.asset("Moved later", "placeId", a.store);
        var stray = a.asset("Stray", "serial", "ST-9");
        var lid = a.asset("Lid", "parentId", here, "placeId", null);
        var audit = a.add(AUDIT, "placeId", a.store, "placesBelow", true);
        var path = "/api/assets/audits/" + audit;
        assertThat(a.owner.get(path).ok().body().get("expected").asInt()).isEqualTo(4);
        // A part counts for the whole. The code can be the address in the QR picture, a number or a serial number.
        assertThat(a.owner.post(path + "/found", with("assetId", lid)).ok().body().get("marked").asString()).isEqualTo(here);
        a.owner.post(path + "/found", with("code", "http://web.test/asset/find/" + a.text(AssetsDesk.ASSET, below, "number"))).ok();
        a.owner.post(path + "/found", with("code", "st-9")).ok();
        a.owner.post(path + "/found", with("code", "nothing")).is(422);
        a.owner.post(path + "/correct", Map.of()).is(409);
        a.owner.post(path + "/finish", Map.of()).ok();
        var result = a.owner.get(path).ok().body();
        assertThat(List.of(result.get("found").asInt(), result.get("missing").asInt(), result.get("unexpected").asInt())).containsExactly(2, 2, 1);
        a.owner.post(path + "/found", with("assetId", gone)).is(409);

        // What someone handed over after the count is known better than the count.
        a.handOver(moved, "placeId", a.office).ok();
        assertThat(a.owner.post(path + "/correct", Map.of()).ok().body().get("changed").asInt()).isEqualTo(2);
        assertThat(a.holding(stray).get("now").get("place").asString()).isEqualTo("Store room");
        assertThat(a.get(AssetsDesk.ASSET, gone).get("placeId").isNull()).isTrue();
        assertThat(a.text(AssetsDesk.ASSET, gone, "missingSince")).isEqualTo(today().toString());
        assertThat(a.holding(moved).get("now").get("place").asString()).isEqualTo("Office");
        assertThat(a.owner.post(path + "/correct", Map.of()).ok().body().get("changed").asInt()).isZero();
        a.handOver(gone, "placeId", a.office).ok();
        assertThat(a.get(AssetsDesk.ASSET, gone).get("missingSince").isNull()).isTrue();
    }

    @Test
    void staffReportAndLookButSeeNoMoneyAndChangeNothingElse() throws Exception {
        var a = new AssetsDesk(signUp("Rights"));
        var staff = addMember(a.owner, "Staff");
        var asset = a.asset("Projector", "serial", "PJ-1");
        a.value(asset, 100, first(1)).ok();
        var meter = a.add(METER, "name", "Lamp", "assetId", asset, "unit", "h");
        var seen = staff.get("/api/records/" + AssetsDesk.ASSET + "/" + asset).ok().body().get("record").get("values");
        assertThat(seen.has("bookValue")).isFalse();
        assertThat(seen.has("cost")).isFalse();
        assertThat(staff.get("/api/assets/find?code=pj-1").ok().body().get("id").asString()).isEqualTo(asset);
        staff.get("/api/assets/" + asset + "/holding").ok();
        staff.get("/api/assets/" + asset + "/care").ok();
        staff.post("/api/assets/meters/" + meter + "/readings", with("value", 5)).ok();
        staff.post("/api/records/" + REQUEST, with("title", "Dark", "assetId", asset, "priority", "LOW")).ok();
        for (var path : List.of("/value", "/value/undo", "/leave", "/hand-over")) staff.post("/api/assets/" + asset + path, with("kind", "LOST", "placeId", a.store)).is(403);
        for (var path : List.of("/api/assets/" + asset + "/value", "/api/assets/bill-lines", "/api/assets/depreciation", "/api/assets/settings", "/api/reports/assets.value", "/api/reports/assets.overdue")) staff.get(path).is(403);
        staff.post("/api/assets/depreciation", Map.of()).is(403);
        staff.post("/api/records/" + AssetsDesk.ASSET, with("name", "Mine", "categoryId", a.tools)).is(403);
        staff.post("/api/records/" + ORDER, with("title", "Mine", "assetId", asset, "kind", "OTHER")).is(403);

        // Their own work order they may do, without seeing what it costs. Not that of someone else.
        var me = staff.me().get("userId").asString();
        var mine = a.add(ORDER, "title", "New lamp", "assetId", asset, "kind", "OTHER", "assigneeId", me, "costs", List.of(Map.of("description", "Lamp", "amount", 9)));
        var other = a.add(ORDER, "title", "Screen", "assetId", asset, "kind", "OTHER");
        assertThat(staff.get("/api/records/" + ORDER + "/" + mine).ok().body().get("record").get("values").has("costs")).isFalse();
        staff.post("/api/assets/orders/" + other + "/start", Map.of()).is(403);
        staff.post("/api/assets/orders/" + mine + "/start", Map.of()).ok();
        staff.put("/api/records/" + ORDER + "/" + mine, Map.of("version", a.record(ORDER, mine).get("version").asInt(), "values", with("labour", List.of(Map.of("hours", 1))))).ok();
        staff.post("/api/assets/orders/" + mine + "/finish", Map.of()).ok();
        assertThat(Books.number(a.get(ORDER, mine).get("outsideCost"))).as("what they do not see stays").isEqualByComparingTo("9");
    }

    @Test
    void figuresAndWatchesTellTheSameAsTheReports() throws Exception {
        var a = new AssetsDesk(signUp("Figures"));
        var asset = a.asset("Boiler", "warrantyUntil", today().plusDays(10));
        a.value(asset, 1200, first(2), "lifeMonths", 12).ok();
        a.depreciate(month(1)).ok();
        a.add(REQUEST, "title", "Leaks", "assetId", asset, "priority", "HIGH");
        a.add(ORDER, "title", "Sweep", "assetId", asset, "kind", "OTHER", "dueOn", today().minusDays(1));
        var plan = a.report("depreciation_plan", "from=" + first(2) + "&last=" + first(2).plusMonths(11));
        assertThat(last(plan).get(3).asString()).satisfies(t -> assertThat(n(t)).isEqualByComparingTo("1200"));
        assertThat(n(last(plan).get(1).asString())).isEqualByComparingTo("200");
        assertThat(n(last(a.report("value", "")).get(5).asString())).isEqualByComparingTo("1000");
        assertThat(a.report("depreciation_plan", "by=ASSET").get("rows").toString()).contains("Boiler");
        // Someone goes around the register.
        a.books.post("accounting.entry", Map.of("date", today(), "lines", List.of(Map.of("accountId", a.books.account("1500"), "debit", 7), Map.of("accountId", a.books.account("1000"), "credit", 7))));
        assertThat(a.report("books", "").get("problem").asString()).contains("without the register");
    }

    private static JsonNode last(JsonNode report) { return report.get("rows").get(report.get("rows").size() - 1).get("values"); }

    @Test
    void aVehicleKeepsItsKilometresAndShowsWhatItUses() {
        var a = new AssetsDesk(signUp("Vehicles"));
        var today = java.time.LocalDate.now();
        var asset = a.asset("White van");
        var car = a.add("assets.vehicle", "plate", "dh 77", "assetId", asset, "firstKm", 1000, "papers", List.of(with("kind", "FITNESS", "untilOn", today.plusDays(5).toString())));
        a.owner.post("/api/records/assets.vehicle", with("plate", "DH 77")).is(422);
        a.add("assets.trip", "name", "Client", "vehicleId", car, "toKm", 1100, "date", today.minusDays(3).toString());
        var next = a.add("assets.trip", "name", "Home", "vehicleId", car, "toKm", 1150, "private", true, "date", today.minusDays(2).toString());
        assertThat(Books.number(a.get("assets.trip", next).get("fromKm"))).isEqualByComparingTo("1100");
        a.owner.post("/api/records/assets.trip", with("name", "Again", "vehicleId", car, "fromKm", 1050, "toKm", 1120)).is(422);
        a.owner.post("/api/records/assets.trip", with("name", "Back", "vehicleId", car, "toKm", 900)).is(422);
        a.add("assets.fuel", "vehicleId", car, "km", 1000, "amount", 40, "cost", 400, "fullTank", true, "date", today.minusDays(4).toString());
        a.add("assets.fuel", "vehicleId", car, "km", 1100, "amount", 5, "cost", 50, "fullTank", false, "date", today.minusDays(3).toString());
        a.add("assets.fuel", "vehicleId", car, "km", 1150, "amount", 7, "cost", 70, "fullTank", true, "date", today.minusDays(2).toString());
        a.owner.post("/api/records/assets.fuel", with("vehicleId", car, "km", 1200, "amount", 7, "date", today.minusDays(3).toString())).is(422);
        a.add("assets.incident", "name", "Too fast", "kind", "FINE", "vehicleId", car, "cost", 30, "payUntil", today.toString());
        a.add("assets.incident", "name", "Scratch", "kind", "ACCIDENT", "vehicleId", car, "cost", 500, "paidBy", "INSURANCE");
        var row = a.owner.get("/api/reports/assets.vehicles?from=" + today.minusDays(30) + "&to=" + today).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(Books.number(row.get(2))).isEqualByComparingTo("150");
        assertThat(Books.number(row.get(3))).isEqualByComparingTo("50");
        // 12 litres for the 150 km between the two full tanks.
        assertThat(Books.number(row.get(5))).isEqualByComparingTo("8");
        assertThat(Books.number(row.get(8))).isEqualByComparingTo("30");
        assertThat(Books.number(row.get(9))).isEqualByComparingTo("3.67");
        assertThat(a.owner.get("/api/morning").ok().body().toString()).contains("fitness check").contains("Too fast");

        a.edit("assets.asset", asset, "stoppedBecause", "Brakes").ok();
        assertThat(a.owner.post("/api/records/assets.trip", with("name", "Go", "vehicleId", car, "toKm", 1300)).is(422).body().toString()).contains("Brakes");
        a.handOver(asset, "personId", a.owner.me().get("userId").asString()).is(409);
    }

    @Test
    void dangerousWorkWaitsForAPermit() {
        var a = new AssetsDesk(signUp("Permits"));
        var worker = addMember(a.owner, "Staff").me().get("userId").asString();
        var order = a.add(ORDER, "title", "Weld the tank", "assetId", a.asset("Tank"), "needsPermit", true);
        assertThat(a.start(order).is(409).body().toString()).contains("work permit");
        var now = java.time.OffsetDateTime.now();
        var steps = new ArrayList<Map<String, Object>>(List.of(new HashMap<>(Map.of("step", "Tank is empty", "done", false))));
        var wish = new HashMap<String, Object>(Map.of("name", "Weld", "kind", "HOT", "place", "Tank 1", "workOrderId", order, "startsAt", now.minusHours(1).toString(), "endsAt", now.minusHours(2).toString(), "dangers", "Fire", "steps", steps));
        a.owner.post("/api/records/assets.permit", wish).is(422);
        wish.put("endsAt", now.plusHours(4).toString());
        a.owner.post("/api/records/assets.permit", wish).is(422);
        wish.put("workerId", worker);
        var open = Fill.add(a.owner, "assets.permit", wish);
        assertThat(a.owner.post("/api/records/assets.permit/" + open + "/actions/approve").is(409).body().toString()).contains("Tank is empty");
        a.owner.post("/api/records/assets.permit/" + open + "/actions/refuse").ok();
        steps.getFirst().put("done", true);
        // Nobody says yes to their own work.
        wish.put("workerId", a.owner.me().get("userId").asString());
        a.owner.post("/api/records/assets.permit/" + Fill.add(a.owner, "assets.permit", wish) + "/actions/approve").is(409);
        a.start(order).is(409);
        wish.put("workerId", worker);
        var permit = Fill.add(a.owner, "assets.permit", wish);
        a.owner.post("/api/records/assets.permit/" + permit + "/actions/approve").ok();
        a.start(order).ok();
        a.owner.post("/api/records/assets.permit/" + permit + "/actions/close").ok();
    }

    // ---- changes after the first value

    private static IntegrationTest.Answer adjust(AssetsDesk a, String asset, Object... pairs) { return a.owner.post("/api/assets/" + asset + "/value/adjust", with(pairs)); }

    @Test
    void anImprovementAndALossStartThePlanAnewAndCanBeUndone() {
        var a = new AssetsDesk(signUp("Improved"));
        var asset = a.asset("Lathe");
        // 12 months of 100, three of them gone when it changes.
        a.value(asset, 1200, first(3)).ok();
        adjust(a, asset, "kind", "IMPROVEMENT", "amount", 180, "date", LocalDate.now().toString()).is(422);
        adjust(a, asset, "kind", "IMPROVEMENT", "amount", 180, "againstId", a.books.account("6700")).ok();
        assertThat(a.money(asset, "cost")).isEqualByComparingTo("1380");
        assertThat(a.money(asset, "bookValue")).isEqualByComparingTo("1080");
        assertThat(a.plan(asset)).hasSize(9).allMatch("120"::equals);
        a.check();
        a.owner.put("/api/assets/" + asset + "/value", with("lifeMonths", 20)).is(409);
        adjust(a, asset, "kind", "LOSS", "amount", 2000, "reason", "Water").is(422);
        adjust(a, asset, "kind", "LOSS", "amount", 600).is(422);
        adjust(a, asset, "kind", "LOSS", "amount", 600, "reason", "Water", "terms", with("lifeMonths", 6)).ok();
        assertThat(a.plan(asset)).hasSize(6).allMatch("100"::equals);
        a.check();
        a.owner.post("/api/assets/" + asset + "/value/undo", Map.of()).ok();
        assertThat(a.plan(asset)).hasSize(9).allMatch("120"::equals);
        a.owner.post("/api/assets/" + asset + "/value/undo", Map.of()).ok();
        assertThat(a.plan(asset)).hasSize(9).allMatch("100"::equals);
        a.check();
    }

    @Test
    void aNewValueGoesToEquityUnlessItMakesGoodALoss() {
        var a = new AssetsDesk(signUp("Revalued"));
        var asset = a.asset("Shop");
        a.value(asset, 1000, first(0)).ok();
        adjust(a, asset, "kind", "LOSS", "amount", 700, "reason", "Flood").ok();
        adjust(a, asset, "kind", "REVALUED", "amount", 1500, "reason", "Valuer").ok();
        // 300 make good the loss, 500 are new.
        assertThat(Books.number(a.value(asset).get("surplus"))).isEqualByComparingTo("500");
        adjust(a, asset, "kind", "REVALUED", "amount", 900, "reason", "Valuer").ok();
        // 500 come out of equity, 100 are a loss again.
        assertThat(Books.number(a.value(asset).get("surplus"))).isEqualByComparingTo("0");
        assertThat(count("SELECT sum(loss)::int FROM assets.value_change WHERE asset_id = ?::uuid", asset)).isEqualTo(100);
        adjust(a, asset, "kind", "REVALUED", "amount", 1200, "reason", "Valuer").ok();
        assertThat(Books.number(a.value(asset).get("surplus"))).isEqualByComparingTo("200");
        a.check();
        var left = a.owner.post("/api/assets/" + asset + "/leave", with("kind", "SCRAPPED")).ok().body().get("id").asString();
        assertThat(Books.number(a.get(DISPOSAL, left).get("gain"))).isEqualByComparingTo("-1200");
        assertThat(Books.number(a.value(asset).get("surplus"))).isEqualByComparingTo("0");
        a.check();
        a.act(DISPOSAL, left, "undo").ok();
        assertThat(Books.number(a.value(asset).get("surplus"))).isEqualByComparingTo("200");
        a.check();
    }

    @Test
    void somethingUnderConstructionCollectsCostsUntilItIsReady() {
        var a = new AssetsDesk(signUp("Built"));
        var asset = a.asset("Shed");
        a.owner.post("/api/assets/" + asset + "/value", with("building", true, "from", "OPENING", "cost", 400, "date", first(2), "againstId", a.books.account("3900"))).ok();
        assertThat(a.plan(asset)).isEmpty();
        a.owner.put("/api/assets/" + asset + "/value", with("lifeMonths", 20)).is(409);
        adjust(a, asset, "kind", "IMPROVEMENT", "amount", 200, "againstId", a.books.account("6000")).ok();
        a.check();
        adjust(a, asset, "kind", "READY", "terms", with("method", "STRAIGHT", "lifeMonths", 6)).ok();
        assertThat(a.plan(asset)).hasSize(6).allMatch("100"::equals);
        a.check();
        adjust(a, asset, "kind", "READY").is(409);
        a.owner.post("/api/assets/" + asset + "/value/undo", Map.of()).ok();
        assertThat(a.plan(asset)).isEmpty();
        assertThat(a.value(asset).get("building").asBoolean()).isTrue();
        a.check();
    }

    @Test
    void aSecondBookFollowsItsOwnRules() {
        var d = new AssetsDesk(signUp("Tax book"));
        d.add("assets.book", "name", "Tax", "rules", List.of(Map.of("categoryId", d.tools, "way", "REDUCING", "rate", 20, "firstYear", 50, "mostCost", 1000)));
        var saw = d.asset("Saw", "boughtOn", "2024-03-10");
        d.value(saw, 1200, LocalDate.now(), "lifeMonths", 24).ok();
        // Only 1000 of the 1200 count: 10% in the first year, then 20% of what is left.
        var first = d.report("second_book", "on=2024-03-10").get("rows").get(0).get("values");
        assertThat(Books.number(first.get(3))).isEqualByComparingTo("1000");
        assertThat(Books.number(first.get(4))).isEqualByComparingTo("100");
        var second = d.report("second_book", "on=2025-03-10").get("rows").get(0).get("values");
        assertThat(Books.number(second.get(2))).isEqualByComparingTo("900");
        assertThat(Books.number(second.get(4))).isEqualByComparingTo("180");
        assertThat(Books.number(second.get(6))).isEqualByComparingTo("720");
        assertThat(d.report("second_book", "on=2023-03-10").get("rows").size()).isZero();
        d.owner.post("/api/assets/" + saw + "/leave", AssetsDesk.with("kind", "SCRAPPED")).ok();
        var last = d.report("second_book", "on=" + LocalDate.now()).get("rows").get(0).get("values");
        assertThat(Books.number(last.get(4))).as("nothing in the year it leaves").isZero();
        assertThat(Books.number(last.get(6))).isZero();
    }

    @Test
    void partsArePlannedAheadOfMaintenance() {
        var d = new AssetsDesk(signUp("Spare parts"));
        var unit = d.add("catalogue.unit", "name", "Piece", "symbol", "pc", "decimals", 0);
        var filter = d.add("catalogue.item", "name", "Filter", "kind", "GOODS", "state", "ACTIVE", "unitId", unit);
        var truck = d.asset("Truck");
        var today = LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"));
        var plan = d.add("assets.plan", "name", "Service", "assetId", truck, "dueBy", "DATE", "every", 30, "everyUnit", "DAY", "nextOn", today.plusDays(10).toString(), "parts", List.of(Map.of("itemId", filter, "quantity", 2)));
        // In 90 days it comes round on day 10, 40 and 70.
        var row = d.report("spare_parts", "days=90").get("rows").get(0).get("values");
        assertThat(Books.number(row.get(3))).isEqualByComparingTo("6");
        d.act("assets.plan", plan, "order").ok();
        row = d.report("spare_parts", "days=90").get("rows").get(0).get("values");
        assertThat(Books.number(row.get(2))).as("its order has the parts").isEqualByComparingTo("2");
        assertThat(Books.number(row.get(3))).isEqualByComparingTo("4");
    }

    @Test
    void aValueOutsideTheNormalRangeReportsOneBreakdown() {
        var owner = signUp("Cold");
        var a = new AssetsDesk(owner);
        var freezer = a.asset("Freezer");
        owner.post("/api/records/assets.condition", Map.of("name", "Temperature", "assetId", freezer, "unit", "°C")).is(422);
        var warmth = a.add("assets.condition", "name", "Temperature", "assetId", freezer, "unit", "°C", "high", "-15", "inARow", 2, "breakdown", true, "silentHours", 2);
        java.util.function.BiFunction<Object, Integer, IntegrationTest.Answer> send = (value, minutesAgo) -> owner.post("/api/m/assets/conditions/" + warmth + "/values", Map.of("value", value, "at", java.time.OffsetDateTime.now().minusMinutes(minutesAgo).toString()));
        assertThat(send.apply(-18, 50).ok().body().get("state").asString()).isEqualTo("NORMAL");
        // One warm moment, such as an open door, is not enough here.
        assertThat(send.apply(-9, 40).ok().body().get("state").asString()).isEqualTo("NORMAL");
        var second = send.apply(-8, 30).ok().body();
        assertThat(second.get("state").asString()).isEqualTo("HIGH");
        assertThat(a.text("assets.request", second.get("breakdown").asString(), "title")).startsWith("Temperature too high");
        assertThat(send.apply(-7, 20).ok().body().get("breakdown").isNull()).isTrue();
        // An old value that comes late changes the picture, not the state.
        assertThat(send.apply(-18, 45).ok().body().get("state").asString()).isEqualTo("HIGH");
        assertThat(send.apply(-18, 10).ok().body().get("state").asString()).isEqualTo("NORMAL");
        send.apply(-18, -60).is(422);
        assertThat(owner.get("/api/m/assets/conditions/" + warmth + "/values?days=1").ok().body()).hasSizeBetween(5, 6);
        assertThat(owner.get("/api/assets/" + freezer + "/conditions").ok().body().get(0).get("silent").asBoolean()).isFalse();
        everything().sql("UPDATE assets.condition SET last_at = now() - interval '3 hours' WHERE id = ?::uuid").param(warmth).update();
        assertThat(owner.get("/api/assets/" + freezer + "/conditions").ok().body().get(0).get("silent").asBoolean()).isTrue();
        signUp("Other").get("/api/m/assets/conditions/" + warmth + "/values").is(404);
    }

    @Test
    void aSensorSendsItsValuesWithAKey() throws Exception {
        var owner = signUp("Sensor");
        var category = Fill.add(owner, "assets.category", Map.of("name", "Cold", "method", "NONE"));
        var asset = Fill.add(owner, "assets.asset", Map.of("name", "Freezer", "categoryId", category));
        var condition = Fill.add(owner, "assets.condition", Map.of("name", "Temperature", "assetId", asset, "unit", "C", "low", -25, "high", -15, "inARow", 1));
        var key = owner.post("/api/api-keys", Map.of("name", "Sensor", "roleId", owner.roleId("Manager"))).ok().body().get("key").asString();
        var send = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + "/api/m/assets/conditions/" + condition + "/values")).header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"value\": -20}")).build();
        assertThat(java.net.http.HttpClient.newHttpClient().send(send, java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode()).isBetween(200, 299);
    }
}
