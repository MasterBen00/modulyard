package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.PosDesk.line;
import static com.modulyard.PosDesk.pay;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Gift cards, points and discount codes at the till. */
class PosRewardsTest extends IntegrationTest {

    private static String method(PosDesk p, String kind) { return p.start().get("methods").valueStream().filter(m -> m.get("kind").asString().equals(kind)).findFirst().orElseThrow().get("id").asString(); }
    private static Map<String, Object> with(Map<String, Object> payment, String reference) { var all = new HashMap<>(payment); all.put("reference", reference); return all; }
    private static void same(JsonNode actual, Object expected) { assertThat(Books.number(actual)).isEqualByComparingTo(expected.toString()); }

    /** A card worth 50, points for every 10 spent, and one discount code. */
    static void fill(Browser owner, PosDesk p, String item, String unit) {
        var gift = add(owner, "catalogue.item", Map.of("name", "Gift card", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit));
        owner.put("/api/pos/settings", Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true, "giftItemId", gift, "giftMonths", 12, "pointsPer", 10, "pointValue", 0.5)).ok();
        add(owner, "pos.coupon", Map.of("name", "Opening", "code", "open10", "percent", 10, "minimum", 20, "mostUses", 2));
        var ann = add(owner, "contacts.contact", Map.of("name", "Ann", "kind", "PERSON", "customer", true));
        add(owner, "pos.loyalty_level", Map.of("name", "Silver", "spent", 1000, "times", 1.5));
        add(owner, "pos.loyalty_reward", Map.of("name", "Coffee", "points", 5, "open", true));
        p.open(0);
        p.send(p.sale(68, List.of(line(gift, 1, 50, "cardCode", "CARD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase()), line(item, 2, 10, "discount", 10)), List.of(pay(p.cash, 68)), "contactId", ann, "coupon", "OPEN10")).ok();
        p.close(68).ok();
    }

    @Test
    void cardsPointsAndCodesPayOnceAndTheBooksKnowWhatIsOwed() {
        var owner = signUp("Rewards");
        var books = new Books(owner);
        var p = new PosDesk(owner);
        var unit = add(owner, "catalogue.unit", Map.of("name", "Reward piece", "symbol", "rp", "decimals", 0));
        var item = add(owner, "catalogue.item", Map.of("name", "Scarf", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", 100));
        var gift = add(owner, "catalogue.item", Map.of("name", "Gift card", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit));
        owner.put("/api/pos/settings", Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true, "pointsPer", 1, "pointValue", 2)).is(422);
        owner.put("/api/pos/settings", Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true, "giftItemId", gift, "giftMonths", 12, "pointsPer", 10, "pointValue", 0.5)).ok();
        String card = method(p, "GIFT"), points = method(p, "POINTS");
        var ann = add(owner, "contacts.contact", Map.of("name", "Ann", "kind", "PERSON", "customer", true));
        p.open(0);

        // A sold card is money we owe, not income, and gives no points.
        var sold = p.receipt(p.send(p.sale(150, List.of(line(gift, 1, 150, "cardCode", "aaaa-bbbb-cccc")), List.of(pay(p.cash, 150)), "contactId", ann)).ok().body().get("id").asString());
        assertThat(books.figure(books.report("trial_balance", "on=2099-12-31"), "Gift cards not used yet", 2)).isEqualByComparingTo("150");
        same(owner.get("/api/pos/customers/" + ann).ok().body().get("points"), 0);
        p.send(p.sale(150, List.of(line(gift, 1, 150, "cardCode", "AAAA-BBBB-CCCC")), List.of(pay(p.cash, 150)))).is(409);
        p.send(p.sale(150, List.of(line(gift, 1, 150)), List.of(pay(p.cash, 150)))).is(409);

        // Pays a part, never more than is left, and never twice.
        p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(with(pay(card, 100), "aaaa-bbbb-cccc")), "contactId", ann)).ok();
        same(owner.get("/api/pos/gift-cards/aaaa-bbbb-cccc").ok().body().get("balance"), 50);
        p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(with(pay(card, 100), "AAAA-BBBB-CCCC")))).is(422);
        p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(with(pay(card, 30), "AAAA-BBBB-CCCC"), with(pay(card, 30), "AAAA-BBBB-CCCC"), pay(p.cash, 40)))).is(422);
        p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(with(pay(card, 100), "NOT-A-CARD")))).is(422);
        p.send(p.sale(-150, List.of(p.back(sold, 0, 1)), List.of(pay(p.cash, -150)), "approvalId", p.approval())).is(409);

        // 100 spent gave 10 points, worth 5.
        same(owner.get("/api/pos/customers/" + ann).ok().body().get("points"), 10);
        p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(pay(points, 6), pay(p.cash, 94)), "contactId", ann)).is(422);
        p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(pay(points, 5), pay(p.cash, 95)))).is(422);
        var paid = p.receipt(p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(pay(points, 5), pay(p.cash, 95)), "contactId", ann)).ok().body().get("id").asString());
        same(owner.get("/api/pos/customers/" + ann).ok().body().get("points"), 9);
        // Coming back takes away what the sale gave.
        p.send(p.sale(-100, List.of(p.back(paid, 0, 1)), List.of(pay(points, -5), pay(p.cash, -95)), "approvalId", p.approval(), "contactId", ann)).ok();
        same(owner.get("/api/pos/customers/" + ann).ok().body().get("points"), 10);

        // The code comes on top of what a cashier may give: 10% and then 20% is 28% off.
        add(owner, "pos.coupon", Map.of("name", "Winter", "code", "winter-20", "percent", 20, "minimum", 100, "mostUses", 1, "oneEach", true));
        owner.post("/api/records/pos.coupon", Map.of("name", "Twice", "code", "WINTER-20", "percent", 5)).is(422);
        p.send(p.sale(72, List.of(line(item, 1, 100, "discount", 28)), List.of(pay(p.cash, 72)))).is(403);
        p.send(p.sale(72, List.of(line(item, 1, 100, "discount", 28)), List.of(pay(p.cash, 72)), "coupon", "WINTER-20")).is(422);
        p.send(p.sale(70, List.of(line(item, 1, 100, "discount", 30)), List.of(pay(p.cash, 70)), "coupon", "WINTER-20", "contactId", ann)).is(403);
        p.send(p.sale(72, List.of(line(item, 1, 100, "discount", 28)), List.of(pay(p.cash, 72)), "coupon", "winter-20", "contactId", ann)).ok();
        p.send(p.sale(72, List.of(line(item, 1, 100, "discount", 28)), List.of(pay(p.cash, 72)), "coupon", "WINTER-20", "contactId", ann)).is(422);

        // A blocked card pays nothing, and what is on it is still owed.
        var id = owner.post("/api/records/pos.gift_card/find", Map.of("filters", List.of())).ok().body().get("rows").get(0).get("id").asString();
        owner.post("/api/records/pos.gift_card/" + id + "/actions/block").ok();
        owner.get("/api/pos/gift-cards/AAAA-BBBB-CCCC").is(422);
        assertThat(books.figure(books.report("trial_balance", "on=2099-12-31"), "Gift cards not used yet", 2)).isEqualByComparingTo("50");
        books.check();
    }

    @Test
    void levelsMultiplyPointsRewardsTakeThemAndOldOnesEnd() {
        var owner = signUp("Loyal");
        new Books(owner);
        var p = new PosDesk(owner);
        var unit = add(owner, "catalogue.unit", Map.of("name", "Loyal piece", "symbol", "lp", "decimals", 0));
        var item = add(owner, "catalogue.item", Map.of("name", "Hat", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", 100));
        owner.put("/api/pos/settings", Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true, "pointsPer", 10, "pointValue", 0.5, "pointMonths", 200)).is(422);
        owner.put("/api/pos/settings", Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true, "pointsPer", 10, "pointValue", 0.5, "pointMonths", 12)).ok();
        add(owner, "pos.loyalty_level", Map.of("name", "Gold", "spent", 100, "times", 2, "benefit", "Free delivery"));
        var coffee = add(owner, "pos.loyalty_reward", Map.of("name", "Coffee", "points", 15, "open", true));
        var ann = add(owner, "contacts.contact", Map.of("name", "Ann", "kind", "PERSON", "customer", true));
        var path = "/api/m/pos/points/" + ann;
        p.open(0);
        p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(pay(p.cash, 100)), "contactId", ann)).ok();
        same(owner.get(path).ok().body().get("points"), 10);
        assertThat(owner.get("/api/pos/customers/" + ann).ok().body().get("level").asString()).isEqualTo("Gold");
        // The first 100 made this customer Gold, so now points count twice.
        var second = p.receipt(p.send(p.sale(100, List.of(line(item, 1, 100)), List.of(pay(p.cash, 100)), "contactId", ann)).ok().body().get("id").asString());
        same(owner.get(path).ok().body().get("points"), 30);
        p.send(p.sale(-100, List.of(p.back(second, 0, 1)), List.of(pay(p.cash, -100)), "approvalId", p.approval(), "contactId", ann)).ok();
        same(owner.get(path).ok().body().get("points"), 10);

        owner.post(path + "/reward", Map.of("reward", coffee)).is(409);
        owner.post(path + "/correct", Map.of("points", 10)).is(422);
        owner.post(path + "/correct", Map.of("points", -11, "why", "Wrong")).is(422);
        owner.post(path + "/correct", Map.of("points", 10, "why", "Sorry for the wait")).ok();
        same(owner.post(path + "/reward", Map.of("reward", coffee)).ok().body().get("points"), 5);
        var seller = addMember(owner, "Staff");
        seller.post(path + "/reward", Map.of("reward", coffee)).is(403);

        // The 10 of the first sale were used first, so 5 of the 20 of the same day go when they are too old.
        everything().sql("UPDATE pos.point SET date = date - 400 WHERE company_id = ? AND kind = 'SALE'").param(owner.companyId()).update();
        owner.daily();
        owner.daily();
        same(owner.get(path).ok().body().get("points"), 5);
        everything().sql("UPDATE pos.point SET date = date - 400 WHERE company_id = ?").param(owner.companyId()).update();
        owner.daily();
        owner.daily();
        var view = owner.get(path).ok().body();
        same(view.get("points"), 0);
        assertThat(view.get("moves").toString()).contains("Not used in time", "Coffee", "Sorry for the wait");
    }

    @Test
    void theRoomIsDrawn() {
        var owner = signUp("Drawn room");
        var table = add(owner, "pos.table", Map.of("name", "T1", "shape", "ROUND"));
        owner.put("/api/pos/tables", List.of(Map.of("id", table, "left", 12.5, "top", 101))).is(422);
        owner.put("/api/pos/tables", List.of(Map.of("id", table, "left", 12.5, "top", 40))).ok();
        var kept = owner.get("/api/pos/tables").ok().body().get("tables").get(0);
        same(kept.get("left"), "12.5");
        assertThat(kept.get("shape").asString()).isEqualTo("ROUND");
        addMember(owner, "Staff").put("/api/pos/tables", List.of()).is(403);
    }
}
