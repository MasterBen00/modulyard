package com.modulyard.subscriptions.internal;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.subscriptions.internal.Store.Part;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What must be right before a plan, price, coupon or subscription is saved. */
@Component
class SubscriptionRules {

    private static final Map<String, Integer> LONGEST = Map.of("DAY", 365, "WEEK", 104, "MONTH", 60, "YEAR", 10);
    /** After the start these change only with the buttons, which also change what is billed. */
    private static final List<String> FIXED = List.of("contactId", "payerId", "partnerId", "planId", "priceId", "people", "startsOn", "trialDays", "couponId", "test", "branchId");

    private final DSLContext db;
    private final Store store;
    private final Settings settings;
    private final Numbers numbers;
    private final ItemLookup items;
    private final Company.Current companies;

    SubscriptionRules(DSLContext db, Store store, Settings settings, Numbers numbers, ItemLookup items, Company.Current companies) {
        this.db = db;
        this.store = store;
        this.settings = settings;
        this.numbers = numbers;
        this.items = items;
        this.companies = companies;
    }

    private static void between(Draft d, String field, int least, int most) {
        if (d.get(field) instanceof Integer n && (n < least || n > most)) d.problem(field, "Enter between " + least + " and " + most + ".");
    }

    private static void notBelowZero(Draft d, String... fields) {
        for (var field : fields) {
            d.setIfEmpty(field, BigDecimal.ZERO);
            if (d.number(field).signum() < 0) d.problem(field, "This cannot be below zero.");
        }
    }

    private boolean exists(String sql, Object... values) { return db.fetchOne("SELECT 1 " + sql + " LIMIT 1", values) != null; }

    // ---- subscriptions

    void check(Draft d) {
        Boxes.check(d, "goods", items);
        if (d.number("usageCap") != null && d.number("usageCap").signum() <= 0) d.problem("usageCap", "Enter more than 0, or nothing for no limit.");
        if (!d.isNew() && !d.before().is("state", "DRAFT")) {
            for (var field : FIXED) if (!Objects.equals(d.get(field), d.before().get(field))) d.problem(field, "This subscription has started. Use the buttons on its page to change it.");
            if (!things(d.lines("addOns")).equals(things(d.before().lines("addOns")))) d.problem("addOns", "This subscription has started. Use \"Change\" on its page.");
            return;
        }
        var today = companies.get().today();
        d.setIfEmpty("state", "DRAFT");
        d.setIfEmpty("atEnd", "RENEW");
        d.setIfEmpty("people", 1);
        d.setIfEmpty("monthly", BigDecimal.ZERO);
        d.set("clockOn", d.yes("test") ? d.get("startsOn") : null);
        if (d.isNew()) d.set("taxIncluded", settings.get().taxIncluded());
        between(d, "people", 1, 1_000_000);
        between(d, "trialDays", 0, 365);
        if (d.get("startsOn") != null && (d.date("startsOn").isAfter(today.plusYears(2)) || d.date("startsOn").isBefore(today.minusYears(2)))) d.problem("startsOn", "Choose a day within two years.");
        Partners.check(db, d);
        if (d.get("planId") == null || !d.problems().isEmpty()) return;
        var main = store.plan(d.link("planId"));
        // Another plan has other prices. The one of the old plan is forgotten.
        if (d.get("priceId") != null && !store.price(d.link("priceId")).plan().equals(main.id())) {
            if (d.isNew() || Objects.equals(d.get("planId"), d.before().get("planId"))) d.problem("priceId", "This price is for another plan.");
            d.set("priceId", null);
        }
        d.setIfEmpty("priceId", store.newest(main.id(), today));
        if (d.get("priceId") == null) d.problem("planId", main.name() + " has no price yet. Add a price version first.");
        var addOns = d.lines("addOns");
        for (int i = 0; i < addOns.size(); i++) {
            var line = addOns.get(i);
            line.putIfAbsent("quantity", 1);
            if (line.get("quantity") instanceof Integer n && (n < 1 || n > 1_000_000)) d.problem("addOns." + i + ".quantity", "Enter between 1 and 1000000.");
            line.put("priceId", store.newest((UUID) line.get("planId"), today));
            if (line.get("priceId") == null) d.problem("addOns." + i + ".planId", "This has no price yet. Add a price version first.");
        }
        if (!d.problems().isEmpty()) return;
        var parts = new ArrayList<Part>(List.of(new Part(main, store.price(d.link("priceId")), (Integer) d.get("people"), null, null)));
        for (var line : addOns) parts.add(new Part(store.plan((UUID) line.get("planId")), store.price((UUID) line.get("priceId")), (Integer) line.get("quantity"), null, null));
        Store.problems(parts).forEach(d::problem);
        var coupon = store.coupon(d.link("couponId"));
        if (coupon != null && coupon.plan() != null && !coupon.plan().equals(main.id())) d.problem("couponId", "This coupon is for another plan.");
        if (d.isNew() && d.problems().isEmpty()) d.set("number", numbers.next("SUB", today));
    }

    private static List<List<Object>> things(List<Map<String, Object>> lines) { return lines.stream().map(l -> List.of(String.valueOf(l.get("planId")), (Object) String.valueOf(l.get("quantity")))).toList(); }

    static void archive(Rec r) {
        if (!r.is("state", "DRAFT") && !r.is("state", "ENDED")) throw Problem.conflict("Cancel this subscription first.");
    }

    // ---- plans

    void checkPlan(Draft d) {
        d.setIfEmpty("kind", "PLAN");
        d.setIfEmpty("trialDays", 0);
        between(d, "trialDays", 0, 365);
        d.setIfEmpty("boxLead", 0);
        between(d, "boxLead", 0, 30);
        between(d, "boxEvery", 1, 365);
        Boxes.check(d, "goods", items);
        if (d.get("boxEvery") == null && !d.lines("goods").isEmpty()) d.problem("boxEvery", "Say how often a box is sent.");
        if (d.get("boxEvery") != null) {
            d.setIfEmpty("boxUnit", "MONTH");
            if (d.text("kind").equals("ADD_ON")) d.problem("boxEvery", "Only a plan can have boxes, not an add-on.");
        } else d.set("boxUnit", null);
        var names = new java.util.HashSet<String>();
        var features = d.lines("features");
        for (int i = 0; i < features.size(); i++) {
            var name = features.get(i).get("name") instanceof String n ? n.strip().toLowerCase(java.util.Locale.ROOT) : "";
            features.get(i).put("name", name);
            if (!name.matches("[a-z0-9][a-z0-9_.-]{0,59}")) d.problem("features." + i + ".name", "Use letters, numbers, - and _, such as api-access.");
            else if (!names.add(name)) d.problem("features." + i + ".name", "This is there twice.");
            if (features.get(i).get("most") instanceof BigDecimal most && most.signum() < 0) d.problem("features." + i + ".most", "This cannot be below zero.");
        }
        if (d.get("unit") != null) between(d, "every", 1, LONGEST.get(d.text("unit")));
        if (d.get("itemId") != null && items.get(d.link("itemId")).stocked()) d.problem("itemId", "Choose an item that is a service.");
        if (d.isNew()) return;
        boolean same = Objects.equals(d.get("kind"), d.before().get("kind")) && Objects.equals(d.get("every"), d.before().get("every")) && Objects.equals(d.get("unit"), d.before().get("unit"));
        var id = d.before().id();
        if (!same && (exists("FROM subscriptions.subscription WHERE plan_id = ?::uuid", id) || exists("FROM subscriptions.subscription_add_on WHERE plan_id = ?::uuid", id))) d.problem("every", "Customers use this plan. Make a new plan for another period, and change them one by one.");
    }

    /** Prices carry the name of their plan, so a list or an invoice says what they are. */
    void savedPlan(Rec plan) { db.execute("UPDATE subscriptions.price SET name = ? || ', version ' || number WHERE plan_id = ?::uuid", plan.text("name"), plan.id()); }

    // ---- prices

    Optional<String> lockedPrice(Rec r) {
        return exists("FROM subscriptions.subscription WHERE ?::uuid IN (price_id, next_price_id)", r.id()) || exists("FROM subscriptions.subscription_add_on WHERE ?::uuid IN (price_id, next_price_id)", r.id())
                || exists("FROM subscriptions.bill_line WHERE price_id = ?::uuid", r.id()) ? Optional.of("Customers have this price. Add a new version instead, so nothing changes for them.") : Optional.empty();
    }

    void checkPrice(Draft d) {
        d.setIfEmpty("kind", "FIXED");
        d.setIfEmpty("stepping", "NONE");
        notBelowZero(d, "basePrice", "unitPrice", "included", "setupFee");
        if (!d.isNew() && !Objects.equals(d.get("planId"), d.before().get("planId"))) d.problem("planId", "Add a new version to the other plan instead.");
        if ("FIXED".equals(d.text("kind"))) {
            d.set("unitPrice", BigDecimal.ZERO);
            d.set("included", BigDecimal.ZERO);
            d.set("unit", null);
            d.set("stepping", "NONE");
        }
        if ("USAGE".equals(d.text("kind")) && d.get("unit") == null) d.problem("unit", "Say what is counted, such as GB. Usage is sent with this name.");
        if (d.get("unit") != null) d.set("unit", d.text("unit").strip());
        if ("NONE".equals(d.text("stepping"))) d.set("steps", List.of());
        else d.set("unitPrice", BigDecimal.ZERO);
        var steps = d.lines("steps");
        if (!"NONE".equals(d.text("stepping")) && steps.isEmpty()) d.problem("steps", "Add at least one step.");
        var last = BigDecimal.ZERO;
        for (int i = 0; i < steps.size(); i++) {
            var upTo = (BigDecimal) steps.get(i).get("upTo");
            if (steps.get(i).get("price") instanceof BigDecimal p && p.signum() < 0) d.problem("steps." + i + ".price", "This cannot be below zero.");
            if (i == steps.size() - 1) {
                if (upTo != null) d.problem("steps." + i + ".upTo", "Leave this empty, so the last step has no end.");
            } else if (upTo == null || upTo.compareTo(last) <= 0) d.problem("steps." + i + ".upTo", "Enter more than " + last.toPlainString() + ".");
            else last = upTo;
        }
        if (!d.isNew() || d.get("planId") == null || !d.problems().isEmpty()) return;
        var plan = db.fetchOne("SELECT name FROM subscriptions.plan WHERE id = ?::uuid FOR UPDATE", d.link("planId"));
        if (plan == null) return;
        var number = db.fetchSingle("SELECT coalesce(max(number), 0) + 1 FROM subscriptions.price WHERE plan_id = ?::uuid", d.link("planId")).get(0, Integer.class);
        d.set("number", number);
        d.set("name", plan.get(0) + ", version " + number);
    }

    // ---- coupons

    void checkCoupon(Draft d) {
        d.setIfEmpty("used", 0);
        if (d.get("code") != null) d.set("code", d.text("code").strip().toUpperCase(Locale.ROOT));
        var percent = d.number("percent");
        var amount = d.number("amount");
        if ((percent == null) == (amount == null)) d.problem("percent", "Enter a percent or an amount, not both.");
        if (percent != null && (percent.signum() <= 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("percent", "Enter above 0 and up to 100.");
        if (amount != null && amount.signum() <= 0) d.problem("amount", "Enter an amount above zero.");
        between(d, "periods", 1, 1000);
        between(d, "mostUses", 1, 1_000_000);
        if (exists("FROM subscriptions.coupon WHERE lower(code) = lower(?) AND id IS DISTINCT FROM ?::uuid", d.text("code"), d.isNew() ? null : d.before().id())) d.problem("code", "There is a coupon with this code already.");
        if (d.isNew()) return;
        int used = (Integer) d.before().get("used");
        if (d.get("mostUses") instanceof Integer most && most < used) d.problem("mostUses", "It was used " + used + " times already.");
        if (used > 0) for (var field : List.of("percent", "amount", "periods", "planId")) {
            var a = d.get(field);
            var b = d.before().get(field);
            if (!(a instanceof BigDecimal x && b instanceof BigDecimal y ? x.compareTo(y) == 0 : Objects.equals(a, b))) d.problem(field, "Customers use this coupon. Make a new one instead.");
        }
    }
}
