package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Four plans and half a year of customers who came, grew, paused and left. */
@Component
class SampleSubscriptions implements SampleData.Part {

    private final DSLContext db;
    private final Records records;
    private final Life life;
    private final Payments payments;
    private final Usage usage;
    private final Company.Current companies;

    SampleSubscriptions(DSLContext db, Records records, Life life, Payments payments, Usage usage, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.life = life;
        this.payments = payments;
        this.usage = usage;
        this.companies = companies;
    }

    @Override public int order() { return 98; }

    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    private UUID contact(String name) {
        var found = db.fetchOne("SELECT id FROM contacts.contact WHERE name = ? LIMIT 1", name);
        return found != null ? found.get(0, UUID.class) : records.create(Contacts.CONTACT, Map.of("name", name, "kind", "ORGANISATION", "customer", true, "email", name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]+", ".") + "@people.example"));
    }

    private UUID plan(String name, String kind, String unit, boolean online, int trial, String about) { return records.create(PLAN, with("name", name, "kind", kind, "every", 1, "unit", unit, "online", online, "trialDays", trial, "about", about)); }

    private UUID subscription(String contact, UUID plan, int people, LocalDate day, Object... more) {
        var values = with(more);
        values.putAll(Map.of("contactId", contact(contact), "planId", plan, "people", people, "startsOn", day));
        var id = records.create(SUBSCRIPTION, values);
        life.start(life.lock(id, day));
        return id;
    }

    /** Lives through the days until today, and pays everything but the newest invoice. */
    private void live(UUID id, LocalDate today, UUID bank) {
        until(id, today);
        for (var owed : payments.owed(id)) {
            if (bank == null || owed.dueOn().isAfter(today)) continue;
            var receipt = records.create(Accounting.RECEIPT, with("contactId", life.lock(id, null).contact(), "kind", "PAYMENT", "date", owed.dueOn(), "accountId", bank, "amount", owed.balance(), "lines", List.of(with("documentId", owed.invoice(), "amount", owed.balance()))));
            records.act(Accounting.RECEIPT, receipt, "post");
        }
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM subscriptions.plan LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        boolean wholesale = company.startsWith("Harbour");
        int size = wholesale ? 50 : 1;
        var today = companies.get().today();
        var first = today.minusMonths(6).withDayOfMonth(5);
        var bank = db.fetchOptional("SELECT id FROM accounting.account WHERE kind = 'BANK' ORDER BY code LIMIT 1").map(r -> r.get(0, UUID.class)).orElse(null);

        var small = plan(wholesale ? "Shelf refill" : "Website care", "PLAN", "MONTH", true, 0, wholesale ? "We check your shelves every week and bring what is missing." : "Updates, backups and small changes for your website.");
        var team = plan(wholesale ? "Shop system" : "Design desk", "PLAN", "MONTH", true, 14, wholesale ? "Order from your phone, with a sign-in for everyone in the shop." : "Ask for as many designs as you like. You pay for each person who can ask.");
        var year = plan(wholesale ? "Shop system, yearly" : "Design desk, yearly", "PLAN", "YEAR", true, 0, "A whole year for the price of ten months.");
        var storage = plan(wholesale ? "Cold storage" : "Picture library", "PLAN", "MONTH", false, 0, null);
        var support = plan("Fast support", "ADD_ON", "MONTH", false, 0, null);
        records.create(PRICE, with("planId", small, "kind", "FIXED", "basePrice", 39 * size, "startsOn", first.minusDays(30)));
        records.create(PRICE, with("planId", team, "kind", "PERSON", "unitPrice", 12 * size, "startsOn", first.minusDays(30)));
        records.create(PRICE, with("planId", year, "kind", "PERSON", "unitPrice", 120 * size, "startsOn", first.minusDays(30)));
        var unit = wholesale ? "crates" : "GB";
        records.create(PRICE, with("planId", storage, "kind", "USAGE", "basePrice", 10 * size, "unit", unit, "included", 50, "stepping", "GRADUATED", "setupFee", 25 * size, "startsOn", first.minusDays(30),
                "steps", List.of(with("upTo", 100, "price", size == 1 ? "0.20" : 10), with("upTo", null, "price", size == 1 ? "0.12" : 6))));
        records.create(PRICE, with("planId", support, "kind", "FIXED", "basePrice", 15 * size, "startsOn", first.minusDays(30)));
        var coupon = records.create(COUPON, with("code", "WELCOME20", "percent", 20, "periods", 3, "mostUses", 100));

        var one = subscription(wholesale ? "Karim Traders" : "Oak and Ash Cafe", small, 1, first);
        var two = subscription(wholesale ? "Meghna Stores" : "Northside Gym", team, 4, first.plusDays(9), "addOns", List.of(with("planId", support, "quantity", 1)), "couponId", coupon);
        var three = subscription(wholesale ? "Lalbagh Mart" : "River Books", team, 3, first.plusMonths(1), "trialDays", 0);
        var four = subscription(wholesale ? "Uttara Fresh" : "Hill Street Dental", storage, 1, first.plusMonths(2).plusDays(3));
        var five = subscription(wholesale ? "Green Corner Shop" : "Blue Door Bakery", small, 1, first.plusMonths(2).plusDays(11));
        var six = subscription(wholesale ? "City Bazaar" : "Park Lane Florist", year, 5, first.plusMonths(3));

        // They grow, leave and come back while the months pass.
        grow(two, 7, first.plusMonths(2).plusDays(20));
        grow(three, 2, first.plusMonths(4).plusDays(2));
        stop(five, true, first.plusMonths(4).plusDays(20));
        stop(one, false, first.plusMonths(3).plusDays(6));
        var back = first.plusMonths(4).plusDays(8);
        life.resume(life.lock(one, back));
        for (var id : List.of(one, two, three, four, five, six)) live(id, today, bank);

        var zone = companies.get().timeZone();
        var number = records.get(SUBSCRIPTION, four).text("number");
        var start = records.get(SUBSCRIPTION, four).date("periodStart");
        for (int i = 0; i <= 5 && !start.plusDays(i).isAfter(today); i++) usage.report(List.of(new Usage.Event("sample-" + company + "-" + i, number, unit, java.math.BigDecimal.valueOf(18 + 7L * i), OffsetDateTime.of(start.plusDays(i).atStartOfDay(), zone.getRules().getOffset(start.plusDays(i).atStartOfDay())))));

        // A new price that only new customers get, a trial that is running, and a test with a clock of its own.
        records.create(PRICE, with("planId", small, "kind", "FIXED", "basePrice", 45 * size, "startsOn", today.minusDays(20), "note", "Costs went up. Older customers keep their price."));
        subscription(wholesale ? "Banani Grocers" : "Alex Turner Studio", team, 2, today.minusDays(5));
        records.create(SUBSCRIPTION, with("contactId", contact(wholesale ? "Karim Traders" : "Oak and Ash Cafe"), "planId", team, "people", 3, "startsOn", today.withDayOfMonth(1), "test", true, "note", "Try it: start this, then move its clock."));
    }

    private void grow(UUID id, int people, LocalDate day) { life.change(until(id, day), new Life.Change(null, people, null), null); }

    private void stop(UUID id, boolean end, LocalDate day) { life.stop(until(id, day), end, true, null, end ? "Closed the shop" : "Holiday"); }

    /** Bills each period on its own day before the next thing happens. */
    private Store.Sub until(UUID id, LocalDate day) {
        for (var next = life.lock(id, null).nextOn(); next != null && !next.isAfter(day); ) next = life.roll(life.lock(id, next)).nextOn();
        return life.lock(id, day);
    }
}
