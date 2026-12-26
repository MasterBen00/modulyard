package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.CREDIT;
import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.ItemAccounts;
import com.modulyard.accounting.Ledger;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.internal.Store.Sub;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Units that are paid ahead. The money is a debt to the customer until the units are used, or until they end. Usage that the plan includes
 * goes first, then the credits that end soonest, and only what is left after that is on the bill.
 */
@Configuration
class Credits implements Daily {

    /** @param quantity what is taken from this credit */
    record Taken(UUID credit, String name, BigDecimal quantity) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Store> stores;
    private final Ledger ledger;
    private final ItemLookup items;
    private final ItemAccounts accounts;
    private final Company.Current companies;

    Credits(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Store> stores, Ledger ledger, ItemLookup items, ItemAccounts accounts, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.stores = stores;
        this.ledger = ledger;
        this.items = items;
        this.accounts = accounts;
        this.companies = companies;
    }

    @Bean
    RecordType subscriptionsCredit() {
        return new RecordType(CREDIT, "Prepaid credit", "Prepaid credits", "subscriptions.credit", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("subscriptionId", "Subscription", SUBSCRIPTION).asRequired(),
                Field.text("unit", "Unit, as in the plan, such as GB").asRequired(), Field.of("quantity", "How many", Kind.DECIMAL).asRequired(), Field.of("price", "Price for all of them, before tax", Kind.MONEY).asRequired(),
                Field.choice("state", "State", "DRAFT", "Not sold yet", "ACTIVE", "Can be used", "USED", "Used up", "ENDED", "Ended").asReadOnly().startingWith("DRAFT"), Field.of("endsOn", "Last day to use them. Empty for no end", Kind.DATE),
                Field.of("remaining", "Left", Kind.DECIMAL).asReadOnly(), Field.of("soldOn", "Sold on", Kind.DATE).asReadOnly().hiddenInList(), Field.link("invoiceId", "Invoice", Accounting.INVOICE).asReadOnly().hiddenInList(),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(this::check).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("These credits were sold already."))
                .beforeArchive(r -> { if (r.is("state", "ACTIVE")) throw Problem.conflict("These credits can still be used."); })
                .action(new Action("sell", "Sell", SubscriptionsTypes.RUN, true, r -> r.is("state", "DRAFT"), this::sell))
                .action(new Action("refund", "Give back the money for the rest", SubscriptionsTypes.RUN, true, r -> r.is("state", "ACTIVE"), this::refund))
                .action(new Action("end", "End without money back", SubscriptionsTypes.RUN, true, r -> r.is("state", "ACTIVE"), r -> end(r.id(), "ended by hand")));
    }

    private void check(Draft d) {
        if (d.number("quantity") != null && d.number("quantity").signum() <= 0) d.problem("quantity", "Enter more than 0.");
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "This cannot be below zero.");
        if (d.date("endsOn") != null && d.date("endsOn").isBefore(companies.get().today())) d.problem("endsOn", "This day is over.");
        if (d.link("subscriptionId") == null || d.text("unit") == null || d.number("quantity") == null) return;
        var number = db.fetchSingle("SELECT number FROM subscriptions.subscription WHERE id = ?::uuid", d.link("subscriptionId")).get(0, String.class);
        d.set("name", companies.get().number(d.number("quantity")) + " " + d.text("unit") + ", " + number);
    }

    private Rec locked(UUID subscription) { return records.getObject().lock(SUBSCRIPTION, subscription); }
    private UUID debt() { return ledger.accountOrAdd("CREDITS_AHEAD", "2215", "Credits sold ahead", "CURRENT_LIABILITY"); }
    private void set(UUID id, Map<String, Object> values, String what) { records.getObject().set(CREDIT, id, values, what); }

    // ---- selling

    private void sell(Rec r) {
        var s = stores.getObject().sub(locked(r.link("subscriptionId")));
        if (s.is("ENDED")) throw Problem.conflict("This subscription has ended.");
        if (s.parts().stream().noneMatch(p -> p.price().usage() && p.price().unit().equalsIgnoreCase(r.text("unit")))) throw Problem.conflict("Nothing in this subscription is billed by " + r.text("unit") + ".");
        if (r.date("endsOn") != null && r.date("endsOn").isBefore(s.today())) throw Problem.conflict("The last day to use them is over.");
        var values = new HashMap<String, Object>(Map.of("state", "ACTIVE", "soldOn", s.today(), "remaining", r.number("quantity")));
        if (!s.test() && r.number("price").signum() > 0) values.put("invoiceId", invoice(s, r, "NORMAL", r.number("price"), "Prepaid: " + units(r.number("quantity"), r) + (r.date("endsOn") == null ? "" : ", to use until " + companies.get().date(r.date("endsOn")))));
        set(r.id(), values, "sold");
    }

    private String units(BigDecimal quantity, Rec r) { return companies.get().number(quantity) + " " + r.text("unit"); }

    private UUID invoice(Sub s, Rec r, String kind, BigDecimal amount, String text) {
        var line = new HashMap<String, Object>(Map.of("description", text, "quantity", BigDecimal.ONE, "price", amount, "accountId", debt()));
        var item = s.main().plan().item();
        if (item != null) line.put("taxGroupId", items.get(item).taxGroup());
        var values = new HashMap<String, Object>(Map.of("contactId", s.payer(), "date", s.today(), "taxIncluded", false, "reference", s.number(), "kind", kind, "lines", List.of(line)));
        values.put("branchId", s.branch());
        if (kind.equals("CREDIT")) {
            values.put("againstId", r.link("invoiceId"));
            values.put("dueOn", s.today());
        }
        return Actor.withModuleRights(() -> {
            var made = records.getObject().make(Accounting.INVOICE, values);
            records.getObject().act(Accounting.INVOICE, made, "post");
            return made;
        });
    }

    // ---- using

    /**
     * What the credits pay of a period.
     * @param over what was used above the included units, until the end of a day
     */
    List<Taken> cover(UUID subscription, String unit, LocalDate until, Function<LocalDate, BigDecimal> over) {
        var taken = new ArrayList<Taken>();
        var covered = BigDecimal.ZERO;
        for (var c : db.fetch("SELECT id, name, remaining, ends_on FROM subscriptions.credit WHERE subscription_id = ?::uuid AND lower(unit) = lower(?) AND state = 'ACTIVE' AND remaining > 0 AND archived_at IS NULL ORDER BY ends_on NULLS LAST, id", subscription, unit)) {
            var last = c.get(3, LocalDate.class);
            // A credit pays only for what was used while it could be used.
            var quantity = over.apply(last == null || last.isAfter(until) ? until : last).subtract(covered).min(c.get(2, BigDecimal.class));
            if (quantity.signum() <= 0) continue;
            taken.add(new Taken(c.get(0, UUID.class), c.get(1, String.class), quantity));
            covered = covered.add(quantity);
        }
        return taken;
    }

    /** Takes the units, on a bill that is saved. */
    void take(UUID bill, UUID credit, BigDecimal quantity) {
        if (db.execute("UPDATE subscriptions.credit SET remaining = remaining - ? WHERE id = ?::uuid AND state = 'ACTIVE' AND remaining >= ?", quantity, credit, quantity) == 0) throw Problem.conflict("The prepaid credits were changed at the same time. Try again.");
        db.execute("INSERT INTO subscriptions.credit_use (company_id, credit_id, bill_id, quantity) VALUES (?::uuid, ?::uuid, ?::uuid, ?)", Actor.current().requireCompany(), credit, bill, quantity);
        var r = records.getObject().get(CREDIT, credit);
        earn(r, r.number("price").multiply(r.number("quantity").subtract(r.number("remaining"))).divide(r.number("quantity"), Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP));
        if (r.number("remaining").signum() == 0) set(credit, Map.of("state", "USED"), "used up");
    }

    BigDecimal left(UUID subscription, String unit) {
        return db.fetchSingle("SELECT coalesce(sum(remaining), 0) FROM subscriptions.credit WHERE subscription_id = ?::uuid AND lower(unit) = lower(?) AND state = 'ACTIVE' AND archived_at IS NULL", subscription, unit).get(0, BigDecimal.class);
    }

    // ---- income

    /** The money for used units is income now. @param all how much of the price should be income after this */
    private void earn(Rec r, BigDecimal all) {
        var before = db.fetchSingle("SELECT earned FROM subscriptions.credit WHERE id = ?::uuid", r.id()).get(0, BigDecimal.class);
        var more = all.subtract(before);
        if (more.signum() <= 0 || r.link("invoiceId") == null) return;
        var plan = db.fetchSingle("SELECT p.item_id FROM subscriptions.subscription s JOIN subscriptions.plan p ON p.id = s.plan_id WHERE s.id = ?::uuid", r.link("subscriptionId")).get(0, UUID.class);
        ledger.post(new Ledger.Posting(companies.get().today(), "GENERAL", "Prepaid credits used or ended: " + r.text("name"), null,
                List.of(Ledger.Line.of(debt(), more), Ledger.Line.of(plan == null ? ledger.account("SALES") : accounts.sales(items.get(plan)), more.negate())), List.of()));
        db.execute("UPDATE subscriptions.credit SET earned = ? WHERE id = ?::uuid", all, r.id());
    }

    private void end(UUID id, String why) {
        var r = records.getObject().lock(CREDIT, id);
        if (!r.is("state", "ACTIVE")) return;
        earn(r, r.number("price"));
        set(id, Map.of("state", "ENDED"), why);
    }

    private void refund(Rec r) {
        var s = stores.getObject().sub(locked(r.link("subscriptionId")));
        var rest = r.number("price").subtract(db.fetchSingle("SELECT earned FROM subscriptions.credit WHERE id = ?::uuid", r.id()).get(0, BigDecimal.class));
        if (r.link("invoiceId") != null && rest.signum() > 0) invoice(s, r, "CREDIT", rest, "Prepaid credits given back: " + units(r.number("remaining"), r));
        set(r.id(), Map.of("state", "ENDED"), "the rest was given back");
    }

    /** Credits end when their last day is over and everything used until then is billed. */
    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("""
                SELECT c.id FROM subscriptions.credit c JOIN subscriptions.subscription s ON s.id = c.subscription_id
                 WHERE c.company_id = ?::uuid AND c.state = 'ACTIVE' AND c.ends_on < ?::date AND (s.state NOT IN ('TRIAL', 'ACTIVE') OR s.period_start > c.ends_on)""", Actor.current().requireCompany(), today).getValues(0, UUID.class)) end(id, "the last day is over");
    }
}
