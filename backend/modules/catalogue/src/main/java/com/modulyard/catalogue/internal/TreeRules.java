package com.modulyard.catalogue.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Draft;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Locale;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Checks for the smaller catalogue records. */
@Component
class TreeRules {

    private final DSLContext db;
    private final Company.Current companies;

    TreeRules(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    void checkCategory(Draft draft) {
        if (draft.number("minMargin") != null && (draft.number("minMargin").signum() < 0 || draft.number("minMargin").compareTo(BigDecimal.valueOf(100)) >= 0)) draft.problem("minMargin", "Use 0 or more, and less than 100.");
        if (draft.isNew() || draft.get("parentId") == null) return;
        boolean loop = db.fetchSingle("""
                WITH RECURSIVE up AS (SELECT id, parent_id FROM catalogue.category WHERE id = ?::uuid
                    UNION SELECT c.id, c.parent_id FROM catalogue.category c JOIN up ON c.id = up.parent_id)
                SELECT EXISTS (SELECT 1 FROM up WHERE id = ?::uuid)""", draft.get("parentId"), draft.before().id()).get(0, Boolean.class);
        if (loop) draft.problem("parentId", "A category cannot be inside itself.");
    }

    void checkUnit(Draft draft) {
        draft.setIfEmpty("decimals", 0);
        var decimals = (Integer) draft.get("decimals");
        if (decimals < 0 || decimals > 6) draft.problem("decimals", "Use between 0 and 6.");
        var factor = draft.number("factor");
        if ((factor == null) != (draft.get("baseUnitId") == null)) draft.problem(factor == null ? "factor" : "baseUnitId", "Fill in both, or neither.");
        if (factor != null && factor.signum() <= 0) draft.problem("factor", "This must be more than zero.");
        if (!draft.isNew() && draft.before().id().equals(draft.get("baseUnitId"))) draft.problem("baseUnitId", "Choose another unit.");
    }

    void checkTax(Draft draft) {
        var dates = new HashSet<Object>();
        var rates = draft.lines("rates");
        if (rates.isEmpty()) draft.problem("rates", "Add at least one rate. Use 0 when there is no tax.");
        for (int i = 0; i < rates.size(); i++) {
            var percent = (BigDecimal) rates.get(i).get("percent");
            if (percent.signum() < 0 || percent.compareTo(BigDecimal.valueOf(1000)) > 0) draft.problem("rates." + i + ".percent", "Enter a percentage, such as 15.");
            if (!dates.add(rates.get(i).get("startsOn"))) draft.problem("rates." + i + ".startsOn", "Two rates start on this day.");
        }
    }

    void checkPriceList(Draft draft) {
        var own = companies.get().currencyCode();
        var currency = draft.get("currencyCode") == null ? own : draft.text("currencyCode").toUpperCase(Locale.ROOT);
        draft.set("currencyCode", currency);
        if (!currency.matches("[A-Z]{3}")) draft.problem("currencyCode", "Use a three-letter code, such as USD.");
        if (draft.date("startsOn") != null && draft.date("endsOn") != null && draft.date("endsOn").isBefore(draft.date("startsOn"))) draft.problem("endsOn", "This is before the first day.");
        if (draft.yes("everyone") && draft.yes("chosenOnly")) draft.problem("chosenOnly", "It is already for everyone.");
        if (!draft.yes("everyone") && !draft.yes("chosenOnly") && draft.get("customerTags") == null && draft.lines("customers").isEmpty()) draft.problem("everyone", "Choose who gets these prices.");
        if (draft.isNew()) draft.set("state", "ACTIVE");
        if (draft.number("roundTo") != null && draft.number("roundTo").signum() <= 0) draft.problem("roundTo", "This must be more than zero.");
        var rules = draft.lines("rules");
        if (rules.isEmpty()) draft.problem("rules", "Add at least one price.");
        for (int i = 0; i < rules.size(); i++) {
            var rule = rules.get(i);
            var place = "rules." + i + ".";
            rule.putIfAbsent("minQuantity", BigDecimal.ONE);
            var price = (BigDecimal) rule.get("price");
            var discount = (BigDecimal) rule.get("discount");
            if (((BigDecimal) rule.get("minQuantity")).signum() <= 0) draft.problem(place + "minQuantity", "This must be more than zero.");
            if (rule.get("itemId") != null && rule.get("categoryId") != null) draft.problem(place + "categoryId", "Choose an item or a category, not both.");
            var markup = (BigDecimal) rule.get("markup");
            if (java.util.stream.Stream.of(price, discount, markup).filter(java.util.Objects::nonNull).count() != 1) draft.problem(place + "price", "Enter one of these: a price, a discount, or a percentage on top of the cost.");
            if (markup != null && (markup.signum() < 0 || markup.compareTo(BigDecimal.valueOf(10_000)) > 0)) draft.problem(place + "markup", "Use between 0 and 10,000.");
            if (markup != null && !currency.equals(own)) draft.problem(place + "markup", "The cost is in " + own + ". Enter a price instead.");
            if (price != null && price.signum() < 0) draft.problem(place + "price", "This cannot be below zero.");
            if (discount != null && (discount.signum() < 0 || discount.compareTo(BigDecimal.valueOf(100)) > 0)) draft.problem(place + "discount", "Use between 0 and 100.");
            if (discount != null && !currency.equals(own)) draft.problem(place + "discount", "Discounts work from the sales price, which is in " + own + ". Enter a price instead.");
        }
    }
}
