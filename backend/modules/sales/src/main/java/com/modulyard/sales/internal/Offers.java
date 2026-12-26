package com.modulyard.sales.internal;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.catalogue.SharedCodes;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Draft;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * Puts offers on a quote or order. The rules, in this order: a discount somebody typed stays and gets no offer on top;
 * each line gets one offer at most, the one that saves the customer most; the offers of different lines do not touch each other.
 */
@Component
class Offers implements SharedCodes {

    private record Offer(UUID id, String name, String kind, String code, String tag, UUID item, UUID category, UUID with, BigDecimal minQuantity, BigDecimal leastTotal, BigDecimal percent, Integer buy, Integer free, UUID freeItem) {}
    private record Gift(Offer offer, Map<String, Object> line, BigDecimal pieces) {}

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final DSLContext db;
    private final ItemLookup items;
    private final Company.Current companies;

    Offers(DSLContext db, ItemLookup items, Company.Current companies) {
        this.db = db;
        this.items = items;
        this.companies = companies;
    }

    void check(Draft d) {
        boolean percent = "PERCENT".equals(d.get("kind"));
        if (d.get("code") != null) d.set("code", d.text("code").strip().toUpperCase(Locale.ROOT));
        if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        if (d.get("itemId") != null && d.get("categoryId") != null) d.problem("categoryId", "Choose an item or a category, not both.");
        for (var name : List.of("minQuantity", "leastTotal")) if (d.number(name) != null && d.number(name).signum() <= 0) d.problem(name, "This must be more than zero.");
        if (percent) {
            if (d.number("percent") == null || d.number("percent").signum() <= 0 || d.number("percent").compareTo(HUNDRED) > 0) d.problem("percent", "Use more than 0 and at most 100.");
            for (var name : List.of("buy", "free", "freeItemId")) d.set(name, null);
        } else {
            for (var name : List.of("buy", "free")) if (!(d.get(name) instanceof Integer n) || n < 1) d.problem(name, "Enter a whole number above zero.");
            d.set("percent", null);
        }
    }

    @Override
    public List<Code> codes(LocalDate today) {
        return db.resultQuery("""
                SELECT code, min(name), min(percent), min(starts_on), max(ends_on), min(least_total) FROM sales.offer
                 WHERE archived_at IS NULL AND code IS NOT NULL AND (ends_on IS NULL OR ends_on >= ?::date) GROUP BY code
                HAVING count(*) = 1 AND bool_and(kind = 'PERCENT' AND percent < 100 AND num_nonnulls(customer_tag, item_id, category_id, with_item_id, min_quantity) = 0) ORDER BY code""", today)
                .fetch(r -> new Code(r.get(0, String.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, BigDecimal.class)));
    }

    private List<Offer> running(LocalDate day, String code, List<String> tags) {
        return db.resultQuery("""
                SELECT id, name, kind, code, customer_tag, item_id, category_id, with_item_id, min_quantity, least_total, percent, buy, free, free_item_id FROM sales.offer
                 WHERE archived_at IS NULL AND starts_on <= ?::date AND (ends_on IS NULL OR ends_on >= ?::date) AND (code IS NULL OR code = ?) AND (customer_tag IS NULL OR customer_tag = ANY(?::text[])) ORDER BY id""",
                day, day, code, tags.toArray(String[]::new)).fetch(r -> new Offer(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, UUID.class),
                        r.get(7, UUID.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class), r.get(10, BigDecimal.class), r.get(11, Integer.class), r.get(12, Integer.class), r.get(13, UUID.class)));
    }

    private static boolean same(BigDecimal a, BigDecimal b) { return a == null || b == null ? a == b : a.compareTo(b) == 0; }

    /**
     * Takes off what offers gave before, so a changed quantity, day or code gives the right result again.
     *
     * @return the free lines taken off, so the same line comes back when it is still free: deliveries and invoices point to it
     */
    List<Map<String, Object>> remove(Draft draft) {
        var before = new HashMap<Object, Map<String, Object>>();
        if (!draft.isNew()) for (var line : draft.before().lines("lines")) before.put(line.get("id"), line);
        var lines = new ArrayList<>(draft.lines("lines"));
        var gone = lines.stream().filter(l -> l.get("offerId") != null && zero(l)).toList();
        lines.removeAll(gone);
        for (var line : lines) {
            if (line.get("offerId") == null) continue;
            var was = before.get(line.get("id"));
            // A discount typed over the offer's own is somebody's decision.
            if (was == null || same((BigDecimal) was.get("discount"), (BigDecimal) line.get("discount"))) line.put("discount", null);
            line.put("offerId", null);
        }
        draft.set("lines", lines);
        return gone;
    }

    private static boolean zero(Map<String, Object> line) { return line.get("price") instanceof BigDecimal p && p.signum() == 0; }

    /** @return whether anything changed, so the sums have to be made again. The sums without offers must be there already. */
    boolean apply(Draft draft, List<String> tags, List<Map<String, Object>> before) {
        if (draft.get("offerCode") != null) draft.set("offerCode", draft.text("offerCode").strip().toUpperCase(Locale.ROOT));
        var code = draft.text("offerCode");
        var offers = running(draft.date("date"), code, tags);
        if (code != null && offers.stream().noneMatch(o -> code.equals(o.code()))) draft.problem("offerCode", "No offer with this code runs on this day for this customer.");
        var lines = draft.lines("lines");
        var total = lines.stream().filter(l -> !SalesRules.leftOut(l)).map(l -> (BigDecimal) l.get("amount")).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        var gifts = new ArrayList<Gift>();
        boolean changed = false;
        for (var line : lines) {
            if (line.get("itemId") == null || line.get("discount") instanceof BigDecimal d && d.signum() != 0 || zero(line)) continue;
            var item = items.get((UUID) line.get("itemId"));
            var above = items.categoryAndAbove(item.category());
            Offer best = null;
            BigDecimal most = BigDecimal.ZERO;
            for (var offer : offers) {
                if (offer.item() != null && !offer.item().equals(item.id()) || offer.category() != null && !above.contains(offer.category())) continue;
                if (offer.with() != null && lines.stream().noneMatch(l -> l != line && offer.with().equals(l.get("itemId")))) continue;
                var quantity = (BigDecimal) line.get("quantity");
                if (offer.minQuantity() != null && quantity.compareTo(offer.minQuantity()) < 0 || offer.leastTotal() != null && total.compareTo(offer.leastTotal()) < 0) continue;
                var saves = offer.kind().equals("PERCENT") ? ((BigDecimal) line.get("amount")).multiply(offer.percent()).movePointLeft(2) : worth(offer, line, item);
                if (saves.compareTo(most) > 0) {
                    most = saves;
                    best = offer;
                }
            }
            if (best == null) continue;
            changed = true;
            if (best.kind().equals("PERCENT")) {
                line.put("discount", best.percent());
                line.put("offerId", best.id());
            } else gifts.add(new Gift(best, line, pieces(best, line)));
        }
        if (!gifts.isEmpty()) {
            var all = new ArrayList<>(lines);
            var old = new ArrayList<>(before);
            for (var gift : gifts) {
                boolean other = gift.offer().freeItem() != null && !gift.offer().freeItem().equals(gift.line().get("itemId"));
                var item = items.get(other ? gift.offer().freeItem() : (UUID) gift.line().get("itemId"));
                var same = old.stream().filter(l -> gift.offer().id().equals(l.get("offerId")) && item.id().equals(l.get("itemId"))).findFirst();
                same.ifPresent(old::remove);
                var line = new HashMap<>(same.orElse(Map.of()));
                line.put("itemId", item.id());
                line.put("description", item.name() + ", free: " + gift.offer().name());
                line.put("quantity", gift.pieces());
                line.put("unitId", other ? item.unit() : gift.line().get("unitId"));
                line.put("price", BigDecimal.ZERO);
                line.put("taxGroupId", other ? item.taxGroup() : gift.line().get("taxGroupId"));
                line.put("section", gift.line().get("section"));
                line.put("optional", gift.line().get("optional"));
                line.put("chosen", gift.line().get("chosen"));
                line.put("offerId", gift.offer().id());
                all.add(line);
            }
            draft.set("lines", all);
        }
        return changed;
    }

    private static BigDecimal pieces(Offer offer, Map<String, Object> line) {
        return ((BigDecimal) line.get("quantity")).divide(BigDecimal.valueOf(offer.buy()), 0, RoundingMode.FLOOR).multiply(BigDecimal.valueOf(offer.free()));
    }

    /** What the free pieces would have cost. For another item that is its own price in the catalogue. */
    private BigDecimal worth(Offer offer, Map<String, Object> line, ItemLookup.Info item) {
        var pieces = pieces(offer, line);
        if (offer.freeItem() == null || offer.freeItem().equals(item.id())) return pieces.multiply((BigDecimal) line.get("price"));
        var price = items.get(offer.freeItem()).salesPrice();
        // Something without a price is still a gift.
        return pieces.multiply(price == null || price.signum() == 0 ? new BigDecimal("0.01") : price);
    }

    String name(UUID offer) { return db.fetchSingle("SELECT name FROM sales.offer WHERE id = ?::uuid", offer).get(0, String.class); }
}
