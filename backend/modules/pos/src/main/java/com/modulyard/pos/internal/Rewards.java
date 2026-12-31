package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.GIFT_CARD;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Gift cards, points and discount codes. All of it happens inside the sale it belongs to. */
@Component
class Rewards {

    record Card(UUID id, String code, BigDecimal value, BigDecimal balance, LocalDate expiresOn) {}
    record Coupon(UUID id, String code, String name, BigDecimal percent, LocalDate startsOn, LocalDate endsOn, BigDecimal minimum) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;
    private final PosRules rules;
    private final Loyalty loyalty;

    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.catalogue.SharedCodes> shared;

    Rewards(DSLContext db, Records records, Company.Current companies, PosRules rules, Loyalty loyalty, org.springframework.beans.factory.ObjectProvider<com.modulyard.catalogue.SharedCodes> shared) {
        this.shared = shared;
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.rules = rules;
        this.loyalty = loyalty;
    }

    // ---- gift cards

    static String tidy(String code) { return code == null ? "" : code.strip().toUpperCase(Locale.ROOT).replace(" ", ""); }

    /** What a gift card can pay on this day. @throws Problem in words a cashier can say to the customer */
    Card card(String code, LocalDate on) {
        var row = db.fetchOne("SELECT id, code, value, balance, expires_on, blocked FROM pos.gift_card WHERE code = ? AND archived_at IS NULL FOR UPDATE", tidy(code));
        if (row == null) throw Problem.invalid("There is no gift card with this code.");
        if (row.get(5, Boolean.class)) throw Problem.invalid("This gift card is blocked.");
        var ends = row.get(4, LocalDate.class);
        if (ends != null && ends.isBefore(on)) throw Problem.invalid("This gift card was valid until " + companies.get().date(ends) + ".");
        return new Card(row.get(0, UUID.class), row.get(1, String.class), row.get(2, BigDecimal.class), row.get(3, BigDecimal.class), ends);
    }

    void sellCard(UUID sale, LocalDate date, String code, BigDecimal value, UUID contact) {
        var months = rules.settings().giftMonths();
        var values = new HashMap<String, Object>();
        values.put("code", code);
        values.put("value", value);
        values.put("balance", value);
        values.put("soldOn", date);
        values.put("expiresOn", months == null ? null : date.plusMonths(months));
        values.put("blocked", false);
        values.put("contactId", contact);
        if (db.fetchOne("SELECT 1 FROM pos.gift_card WHERE code = ? LIMIT 1", code) != null) throw Problem.conflict("Another gift card has this code. Remove the card from the bill and add it again.");
        UUID card = Actor.withModuleRights(() -> records.make(GIFT_CARD, values));
        move(card, sale, date, value);
    }

    /** The card comes back: only while nothing was paid with it. */
    void takeCardBack(UUID sale, LocalDate date, String code) {
        var card = card(code, date);
        if (card.balance().compareTo(card.value()) != 0) throw Problem.conflict("Something was paid with this gift card already, so it cannot come back.");
        changeCard(card, sale, date, card.balance().negate());
    }

    /** @param amount below zero when it pays, above zero when money goes back on the card */
    void changeCard(Card card, UUID sale, LocalDate date, BigDecimal amount) {
        if (amount.signum() == 0) return;
        db.execute("UPDATE pos.gift_card SET balance = balance + ?, updated_at = now(), version = version + 1 WHERE id = ?::uuid", amount, card.id());
        move(card.id(), sale, date, amount);
    }

    UUID giftAccount() {
        var row = db.fetchOne("SELECT account_id FROM pos.method WHERE kind = 'GIFT' ORDER BY archived_at NULLS FIRST LIMIT 1");
        if (row == null) throw Problem.conflict("Add a way to pay of the kind Gift card first.");
        return row.get(0, UUID.class);
    }

    private void move(UUID card, UUID sale, LocalDate date, BigDecimal amount) { move(card, sale, date, amount, null); }

    /** @param sale or null when it happened elsewhere, and then @param note says where */
    void move(UUID card, UUID sale, LocalDate date, BigDecimal amount, String note) {
        db.execute("INSERT INTO pos.gift_move (company_id, parent_id, position, sale_id, date, amount, note) SELECT ?::uuid, ?::uuid, count(*), ?::uuid, ?::date, ?, ? FROM pos.gift_move WHERE parent_id = ?::uuid", Actor.current().requireCompany(), card, sale, date, amount, note, card);
    }

    // ---- points

    int points(UUID contact) { return loyalty.points(contact); }

    String level(UUID contact) {
        var level = loyalty.level(contact, companies.get().today(), null);
        return level == null ? null : level.name();
    }

    /** How many points this amount takes. Below zero gives them back. */
    int cost(BigDecimal amount) {
        var value = rules.settings().pointValue();
        if (value == null) throw Problem.invalid("Under Till settings, say first what a point is worth.");
        return amount.divide(value, 0, RoundingMode.UP).intValueExact();
    }

    /** Whole points only. What comes back takes away what it gave. */
    private int earned(BigDecimal spent, BigDecimal times) {
        var per = rules.settings().pointsPer();
        return per == null ? 0 : spent.multiply(times).divide(per, 0, RoundingMode.DOWN).intValueExact();
    }

    /** @param original the sale that came back. It takes points away as it gave them, whatever the level is now. */
    void points(UUID contact, UUID sale, UUID original, LocalDate date, BigDecimal spent, int used) {
        var gave = original == null ? null : db.fetchOne("SELECT times FROM pos.point WHERE sale_id = ?::uuid", original);
        var level = original != null ? null : loyalty.level(contact, date, sale);
        var times = gave != null ? gave.get(0, BigDecimal.class) : level == null ? BigDecimal.ONE : level.times();
        int earned = earned(spent, times);
        if (earned != 0 || used != 0) db.execute("INSERT INTO pos.point (company_id, contact_id, sale_id, date, earned, used, times) VALUES (?::uuid, ?::uuid, ?::uuid, ?::date, ?, ?, ?)", Actor.current().requireCompany(), contact, sale, date, earned, used, times);
    }

    // ---- discount codes

    List<Coupon> coupons(LocalDate today) {
        var own = db.resultQuery("SELECT id, code, name, percent, starts_on, ends_on, minimum FROM pos.coupon WHERE archived_at IS NULL AND coalesce(ends_on >= ?::date, true) AND coalesce(uses < most_uses, true) ORDER BY code", today)
                .fetch(r -> new Coupon(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, LocalDate.class), r.get(5, LocalDate.class), r.get(6, BigDecimal.class)));
        var all = new java.util.ArrayList<Coupon>(own);
        // Our own codes come first, also one that was used up, so the till says the same as the server.
        var known = new java.util.HashSet<>(db.fetch("SELECT code FROM pos.coupon").getValues(0, String.class));
        shared.orderedStream().flatMap(s -> s.codes(today).stream()).filter(c -> known.add(tidy(c.code()))).forEach(c -> all.add(new Coupon(null, tidy(c.code()), c.name(), c.percent(), c.startsOn(), c.endsOn(), c.least())));
        return all;
    }

    record Used(UUID id, BigDecimal percent, String problem) {}

    /** Counts the use. @param before what the goods cost without the code @return null when there is no such code, else what may be wrong with using it now */
    Used use(String code, UUID contact, LocalDate date, BigDecimal before) {
        var row = db.fetchOne("SELECT id, percent, starts_on, ends_on, minimum, most_uses, uses, one_each, archived_at IS NOT NULL FROM pos.coupon WHERE code = ? FOR UPDATE", tidy(code));
        if (row == null) {
            var other = shared.orderedStream().flatMap(s -> s.codes(date).stream()).filter(c -> tidy(c.code()).equals(tidy(code))).findFirst().orElse(null);
            if (other == null) return null;
            var why = other.startsOn() != null && other.startsOn().isAfter(date) ? "works from " + companies.get().date(other.startsOn())
                    : other.least() != null && before.compareTo(other.least()) < 0 ? "needs goods for at least " + companies.get().money(other.least()) : null;
            return new Used(null, other.percent(), why == null ? null : "The code " + tidy(code) + " " + why + ".");
        }
        var company = companies.get();
        LocalDate starts = row.get(2, LocalDate.class), ends = row.get(3, LocalDate.class);
        var id = row.get(0, UUID.class);
        String problem = row.get(8, Boolean.class) ? "is not used any more"
                : starts != null && starts.isAfter(date) ? "works from " + company.date(starts)
                : ends != null && ends.isBefore(date) ? "worked until " + company.date(ends)
                : row.get(4) != null && before.compareTo(row.get(4, BigDecimal.class)) < 0 ? "needs goods for at least " + company.money(row.get(4, BigDecimal.class))
                : row.get(5) != null && row.get(6, Integer.class) >= row.get(5, Integer.class) ? "was used as often as it may be"
                : row.get(7, Boolean.class) && contact == null ? "is for one use by each customer, so choose the customer first"
                : row.get(7, Boolean.class) && db.fetchOne("SELECT 1 FROM pos.sale WHERE coupon_id = ?::uuid AND contact_id = ?::uuid LIMIT 1", id, contact) != null ? "was used by this customer before" : null;
        db.execute("UPDATE pos.coupon SET uses = uses + 1 WHERE id = ?::uuid", id);
        return new Used(id, row.get(1, BigDecimal.class), problem == null ? null : "The code " + tidy(code) + " " + problem + ".");
    }
}
