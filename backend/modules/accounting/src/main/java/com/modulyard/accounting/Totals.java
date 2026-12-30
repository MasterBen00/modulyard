package com.modulyard.accounting;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.catalogue.Prices;
import com.modulyard.contacts.ContactLookup;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The one place that works out prices, discounts, tax and totals, so an order and its invoice never disagree. */
@Component
public class Totals {

    private final DSLContext db;
    private final ItemLookup items;
    private final Prices prices;
    private final ContactLookup contacts;
    private final Company.Current companies;

    Totals(DSLContext db, ItemLookup items, Prices prices, ContactLookup contacts, Company.Current companies) {
        this.db = db;
        this.items = items;
        this.prices = prices;
        this.contacts = contacts;
        this.companies = companies;
    }

    /**
     * Fills in and adds up the lines of an invoice, bill, order or quote. They all have the same fields: itemId, description,
     * quantity, unitId, price, discount, taxGroupId, taxPercent, tax and amount, and net, tax, rounding and total below them.
     *
     * @param skip lines that are shown but not added up, such as options nobody chose
     * @param cost what one of an item costs when we buy it, or empty to use the item's own cost
     */
    @Transactional(readOnly = true)
    public void apply(Draft draft, boolean sales, Predicate<Map<String, Object>> skip, Function<Map<String, Object>, Optional<BigDecimal>> cost) {
        var company = companies.get();
        var contact = contacts.get(draft.link("contactId"));
        int decimals = Company.decimals(company.currencyCode());
        boolean included = draft.yes("taxIncluded");
        var date = draft.date("date");
        var net = BigDecimal.ZERO.setScale(decimals);
        var tax = net;
        var lines = draft.lines("lines");
        if (lines.isEmpty()) draft.problem("lines", "Add at least one line.");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var place = "lines." + i + ".";
            line.putIfAbsent("quantity", BigDecimal.ONE);
            var quantity = (BigDecimal) line.get("quantity");
            if (quantity.signum() <= 0) {
                draft.problem(place + "quantity", "This must be more than zero.");
                continue;
            }
            if (line.get("itemId") instanceof UUID item) {
                if (sales && items.awaitingLaunch(item)) draft.problem(place + "itemId", "This item has a scheduled release and is not available yet.");
                fill(line, date, contact, sales, cost, draft.isNew() || !same(draft, i));
            }
            if (line.get("description") == null) draft.problem(place + "description", "Say what this is for.");
            var price = (BigDecimal) line.get("price");
            var discount = (BigDecimal) line.get("discount");
            if (price == null) draft.problem(place + "price", "Enter a price.");
            else if (price.signum() < 0 && (line.get("itemId") != null || line.get("accountId") == null)) draft.problem(place + "price", "This cannot be below zero.");
            if (discount != null && (discount.signum() < 0 || discount.compareTo(BigDecimal.valueOf(100)) > 0)) draft.problem(place + "discount", "Use between 0 and 100.");
            BigDecimal percent = null;
            if (line.get("taxGroupId") != null) {
                percent = items.taxPercent((UUID) line.get("taxGroupId"), date).orElse(null);
                if (percent == null) draft.problem(place + "taxGroupId", "This tax has no rate on " + company.date(date) + ".");
            }
            line.put("taxPercent", percent);
            if (price == null || price.signum() < 0 && (line.get("itemId") != null || line.get("accountId") == null)) {
                line.put("amount", BigDecimal.ZERO);
                line.put("tax", BigDecimal.ZERO);
                continue;
            }
            var sums = Sums.line(quantity, price, discount, percent, included, decimals);
            line.put("amount", sums.shown());
            line.put("tax", sums.tax());
            if (skip.test(line)) continue;
            net = net.add(sums.net());
            tax = tax.add(sums.tax());
        }
        var rounding = Sums.rounding(net.add(tax), roundTo());
        if (net.add(tax).signum() < 0) draft.problem("lines", "The total cannot be below zero.");
        draft.set("net", net);
        draft.set("tax", tax);
        draft.set("rounding", rounding);
        draft.set("total", net.add(tax).add(rounding));
    }

    /** Typing over a filled-in value is respected; only a line's item being new fills it again. */
    private static boolean same(Draft draft, int line) {
        var before = draft.before().lines("lines");
        return line < before.size() && java.util.Objects.equals(before.get(line).get("itemId"), draft.lines("lines").get(line).get("itemId"));
    }

    private void fill(Map<String, Object> line, LocalDate date, ContactLookup.Info contact, boolean sales, Function<Map<String, Object>, Optional<BigDecimal>> cost, boolean fresh) {
        var item = items.get((UUID) line.get("itemId"));
        var unit = (UUID) line.get("unitId");
        var pack = items.pack(item, unit);
        line.put("unitId", pack.unit());
        line.putIfAbsent("description", item.name());
        if (fresh) line.putIfAbsent("taxGroupId", item.taxGroup());
        if (line.get("price") != null) return;
        if (sales) {
            try {
                line.put("price", prices.find(new Prices.Ask(item.id(), pack.unit(), (BigDecimal) line.get("quantity"), contact.id(), null, date)).amount());
            } catch (Problem noPrice) {
                // The person is asked to type one.
            }
        } else cost.apply(line).or(() -> Optional.ofNullable(item.cost()).map(c -> c.multiply(pack.quantity()))).ifPresent(price -> line.put("price", price));
    }

    /** What one of a bought line's unit really costs us: after discount, and with the tax that cannot be claimed back. */
    @Transactional(readOnly = true)
    public BigDecimal unitCost(Map<String, Object> line, boolean taxIncluded) {
        var amount = (BigDecimal) line.get("amount");
        var tax = (BigDecimal) line.get("tax");
        if (taxIncluded) amount = amount.subtract(tax);
        if (line.get("taxGroupId") != null && !items.taxClaimable((UUID) line.get("taxGroupId"))) amount = amount.add(tax);
        return amount.divide((BigDecimal) line.get("quantity"), 10, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    private BigDecimal roundTo() {
        var row = db.fetchOne("SELECT round_to FROM accounting.settings");
        return row == null ? null : row.get(0, BigDecimal.class);
    }
}
