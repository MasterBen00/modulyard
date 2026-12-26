package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.internal.Pricing.Price;
import com.modulyard.subscriptions.internal.Pricing.Step;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Reads plans, prices and subscriptions in the form the calculations use. */
@Component
class Store {

    record Plan(UUID id, String name, String kind, int every, String unit, int trialDays, UUID item, boolean online, String about, boolean archived) {
        boolean sameLength(Plan other) { return every == other.every && unit.equals(other.unit); }
        LocalDate start(LocalDate anchor, int period) { return Pricing.start(anchor, unit, every, period); }
        /** Such as "month" or "3 months". */
        String period() { return (every == 1 ? "" : every + " ") + unit.toLowerCase(java.util.Locale.ROOT) + (every == 1 ? "" : "s"); }
    }
    /** @param quantity people for a price per person, otherwise how many times; @param since the first day it was used; @param nextPrice from the next period on, or null */
    record Part(Plan plan, Price price, int quantity, LocalDate since, UUID nextPrice) {
        boolean same(Part other) { return price.id().equals(other.price.id()) && quantity == other.quantity; }
    }
    record Coupon(UUID id, String code, BigDecimal percent, BigDecimal amount, Integer periods, UUID plan) {}
    /** @param today the day it is for this subscription, which is another one for a test; @param quiet sends no emails; @param periods which period of this round it is in, from 0 */
    record Sub(UUID id, int version, String number, UUID contact, UUID payer, String state, boolean test, LocalDate today, boolean quiet, UUID branch, boolean taxIncluded, Coupon coupon, Integer couponLeft,
            LocalDate startsOn, Integer trialDays, LocalDate anchor, int periods, int round, LocalDate start, LocalDate end, LocalDate nextOn, String atEnd, LocalDate resumeOn, BigDecimal monthly, boolean unpaid, String payRef, List<Part> parts) {
        Part main() { return parts.getFirst(); }
        boolean is(String... states) { return List.of(states).contains(state); }
        int trial() { return trialDays == null ? main().plan().trialDays() : trialDays; }
        Sub with(List<Part> parts) { return new Sub(id, version, number, contact, payer, state, test, today, quiet, branch, taxIncluded, coupon, couponLeft, startsOn, trialDays, anchor, periods, round, start, end, nextOn, atEnd, resumeOn, monthly, unpaid, payRef, parts); }
    }

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Store(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    Plan plan(UUID id) {
        var r = db.fetchOne("SELECT name, kind, every, unit, trial_days, item_id, online, about, archived_at IS NOT NULL FROM subscriptions.plan WHERE id = ?::uuid", id);
        if (r == null) throw Problem.notFound();
        return new Plan(id, r.get(0, String.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, UUID.class), r.get(6, Boolean.class), r.get(7, String.class), r.get(8, Boolean.class));
    }

    Price price(UUID id) {
        var steps = db.resultQuery("SELECT up_to, price FROM subscriptions.price_step WHERE parent_id = ?::uuid ORDER BY position", id).fetch(s -> new Step(s.get(0, BigDecimal.class), s.get(1, BigDecimal.class)));
        var r = db.fetchOne("SELECT plan_id, number, kind, base_price, unit_price, unit, included, stepping, setup_fee FROM subscriptions.price WHERE id = ?::uuid", id);
        if (r == null) throw Problem.notFound();
        return new Price(id, r.get(0, UUID.class), r.get(1, Integer.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, String.class), r.get(6, BigDecimal.class), r.get(7, String.class), steps, r.get(8, BigDecimal.class), "");
    }

    /** The price as this subscription pays it on a day, with the yearly increase of its contract and the price of its reseller. */
    Price price(UUID id, UUID subscription, LocalDate day) {
        var r = db.fetchOne("SELECT increase, greatest(extract(year FROM age(?::date, starts_on)), 0)::int FROM subscriptions.term WHERE subscription_id = ?::uuid AND state = 'ACTIVE' AND increase IS NOT NULL AND starts_on <= ?::date", day, subscription, day);
        var price = r == null ? price(id) : price(id).times(BigDecimal.ONE.add(r.get(0, BigDecimal.class).movePointLeft(2)).pow(r.get(1, Integer.class)).setScale(8, java.math.RoundingMode.HALF_UP), Company.decimals(companies.get().currencyCode()), "with the agreed yearly increase");
        var off = Partners.off(db, subscription, price.plan(), day);
        return off == null ? price : price.times(BigDecimal.ONE.subtract(off.movePointLeft(2)), Company.decimals(companies.get().currencyCode()), off.stripTrailingZeros().toPlainString() + "% off for partners");
    }

    /** The price new customers get on this day, or null. */
    UUID newest(UUID plan, LocalDate day) {
        var r = db.fetchOne("SELECT id FROM subscriptions.price WHERE plan_id = ?::uuid AND starts_on <= ?::date AND archived_at IS NULL ORDER BY number DESC LIMIT 1", plan, day);
        return r == null ? null : r.get(0, UUID.class);
    }

    Coupon coupon(UUID id) {
        return id == null ? null : db.resultQuery("SELECT code, percent, amount, periods, plan_id FROM subscriptions.coupon WHERE id = ?::uuid", id)
                .fetchOne(r -> new Coupon(id, r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, Integer.class), r.get(4, UUID.class)));
    }

    Sub sub(Rec r) { return sub(r, null); }

    /** @param day pretends that it is this day and sends no emails, for sample data; null for the real day */
    Sub sub(Rec r, LocalDate day) {
        var own = db.fetchSingle("SELECT anchor, periods, round, since, coupon_left FROM subscriptions.subscription WHERE id = ?::uuid", r.id());
        var now = r.yes("test") && r.date("clockOn") != null ? r.date("clockOn") : day != null ? day : companies.get().today();
        var at = r.date("periodStart") != null && r.is("state", "ACTIVE") ? r.date("periodStart") : now;
        var parts = new ArrayList<Part>();
        parts.add(new Part(plan(r.link("planId")), price(r.link("priceId"), r.id(), at), (Integer) r.get("people"), own.get(3, LocalDate.class), r.link("nextPriceId")));
        for (var line : r.lines("addOns")) parts.add(new Part(plan((UUID) line.get("planId")), price((UUID) line.get("priceId"), r.id(), at), (Integer) line.get("quantity"), (LocalDate) line.get("since"), (UUID) line.get("nextPriceId")));
        return new Sub(r.id(), r.version(), r.text("number"), r.link("contactId"), r.link("payerId") == null ? r.link("contactId") : r.link("payerId"), r.text("state"), r.yes("test"), day != null ? day : r.yes("test") ? r.date("clockOn") : companies.get().today(), day != null, r.link("branchId"), r.yes("taxIncluded"),
                coupon(r.link("couponId")), own.get(4, Integer.class), r.date("startsOn"), (Integer) r.get("trialDays"), own.get(0, LocalDate.class), own.get(1, Integer.class), own.get(2, Integer.class), r.date("periodStart"), r.date("periodEnd"), r.date("nextOn"),
                r.text("atEnd"), r.date("resumeOn"), r.number("monthly"), r.yes("unpaid"), r.text("payRef"), parts);
    }

    void set(Sub s, Map<String, Object> values, String action) { records.getObject().set(SUBSCRIPTION, s.id(), values, action); }

    /** Everything a change of plan, people, add-ons or prices touches. */
    static Map<String, Object> values(List<Part> parts) {
        var values = new HashMap<String, Object>();
        var main = parts.getFirst();
        values.put("planId", main.plan().id());
        values.put("priceId", main.price().id());
        values.put("nextPriceId", main.nextPrice());
        values.put("people", main.quantity());
        values.put("addOns", parts.stream().skip(1).map(p -> {
            var line = new HashMap<String, Object>(Map.of("planId", p.plan().id(), "priceId", p.price().id(), "quantity", p.quantity()));
            line.put("since", p.since());
            line.put("nextPriceId", p.nextPrice());
            return line;
        }).toList());
        return values;
    }

    void place(Sub s, LocalDate anchor, int periods, int round, LocalDate since) {
        db.execute("UPDATE subscriptions.subscription SET anchor = ?::date, periods = ?, round = ?, since = ?::date WHERE id = ?::uuid", anchor, periods, round, since, s.id());
    }

    /** Stops when these cannot be billed together. @return problems by field, for a form with people and addOns */
    static Map<String, String> problems(List<Part> parts) {
        var problems = new java.util.LinkedHashMap<String, String>();
        var main = parts.getFirst();
        if (!main.plan().kind().equals("PLAN")) problems.put("planId", "This is an add-on. Choose a plan.");
        if (main.quantity() < 1) problems.put("people", "Enter at least 1.");
        for (int i = 1; i < parts.size(); i++) {
            var p = parts.get(i);
            var place = "addOns." + (i - 1) + ".";
            if (!p.plan().kind().equals("ADD_ON")) problems.put(place + "planId", "This is a plan. Choose an add-on.");
            else if (!p.plan().sameLength(main.plan())) problems.put(place + "planId", "This is paid every " + p.plan().period() + ", and the plan every " + main.plan().period() + ". Both have to be the same.");
            if (p.quantity() < 1) problems.put(place + "quantity", "Enter at least 1.");
            for (int j = 0; j < i; j++) {
                var q = parts.get(j);
                if (j > 0 && q.plan().id().equals(p.plan().id())) problems.put(place + "planId", "This is here twice.");
                else if (p.price().usage() && q.price().usage() && Objects.equals(p.price().unit().toLowerCase(java.util.Locale.ROOT), q.price().unit().toLowerCase(java.util.Locale.ROOT))) problems.put(place + "planId", "\"" + p.price().unit() + "\" is counted by " + q.plan().name() + " already.");
            }
        }
        return problems;
    }
}
