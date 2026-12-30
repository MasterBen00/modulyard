package com.modulyard.restaurant.internal;

import static com.modulyard.restaurant.Restaurant.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Parties and catering: a quote for each person, a yes by email, a deposit, the number of guests at the end, and the list for the kitchen. */
@Component
class Events {

    /** @param makes how much of it, for everybody */
    record Portion(UUID dish, String text, String course, BigDecimal makes, List<String> allergens) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Numbers numbers;
    private final OpenLinks links;
    private final RunningBills bills;
    private final Company.Current companies;
    private final Notifications notifications;

    Events(DSLContext db, ObjectProvider<Records> records, Numbers numbers, OpenLinks links, RunningBills bills, Company.Current companies, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.numbers = numbers;
        this.links = links;
        this.bills = bills;
        this.companies = companies;
        this.notifications = notifications;
    }

    private BigDecimal round(BigDecimal n) { return n.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    void check(Draft d) {
        var today = companies.get().today();
        if (d.isNew()) {
            d.set("number", numbers.next("PARTY", today));
            d.setIfEmpty("state", "QUOTE");
            d.setIfEmpty("kind", "HERE");
        }
        d.setIfEmpty("minutes", 240);
        if (d.text("time") != null && !Reservations.isTime(d.text("time"))) d.problem("time", "Enter a time such as 19:30.");
        if (d.get("minutes") instanceof Integer n && (n < 15 || n > 2880)) d.problem("minutes", "Use 15 to 2,880.");
        if (d.get("people") instanceof Integer n && (n < 1 || n > 100_000)) d.problem("people", "Use 1 to 100,000.");
        if (d.isNew() && d.get("date") != null && d.date("date").isBefore(today)) d.problem("date", "This day has passed.");
        if ("AWAY".equals(d.text("kind")) && d.text("place") == null) d.problem("place", "Write down where the food goes.");
        var percent = d.number("depositPercent");
        if (percent != null && (percent.signum() < 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("depositPercent", "Enter between 0 and 100.");
        if (!(d.get("people") instanceof Integer people) || d.get("date") == null) return;
        if (d.get("validUntil") == null) d.set("validUntil", d.date("date").minusDays(7).isBefore(today) ? d.date("date") : d.date("date").minusDays(7));
        if (d.get("finalOn") == null) d.set("finalOn", d.date("date").minusDays(3).isBefore(today) ? today : d.date("date").minusDays(3));
        var total = BigDecimal.ZERO;
        var menus = d.lines("menus");
        for (int i = 0; i < menus.size(); i++) {
            var line = menus.get(i);
            if (line.get("menuId") == null) continue;
            var menu = db.fetchSingle("SELECT price, least, name FROM restaurant.set_menu WHERE id = ?::uuid", line.get("menuId"));
            int many = line.get("people") instanceof Integer n ? n : people;
            if (many < 1) d.problem("menus." + i + ".people", "Enter at least 1.");
            else if (many < menu.get(1, Integer.class)) d.problem("menus." + i + ".people", menu.get(2) + " is for at least " + menu.get(1) + " people.");
            // The price of today is kept, so a later change of the menu never changes a quote.
            if (line.get("price") == null) line.put("price", menu.get(0));
            total = total.add(((BigDecimal) line.get("price")).multiply(BigDecimal.valueOf(many)));
        }
        for (var line : d.lines("extras")) if (line.get("quantity") != null && line.get("price") != null) total = total.add(((BigDecimal) line.get("quantity")).multiply((BigDecimal) line.get("price")));
        if (total.signum() < 0) d.problem("extras", "The discounts are more than the price.");
        d.set("total", round(total));
        d.set("deposit", percent == null || percent.signum() == 0 ? null : round(total.multiply(percent).movePointLeft(2)));
        // The customer must not say yes to something that changed meanwhile. Our own notes and who works do not matter to them.
        if (!d.isNew() && d.before().is("state", "SENT") && SEEN.stream().anyMatch(f -> !same(d.before().get(f), d.get(f)))) d.set("state", "QUOTE");
    }

    /** What the customer reads in the quote. */
    private static final List<String> SEEN = List.of("name", "contactId", "kind", "date", "time", "people", "place", "total", "deposit", "validUntil", "allergies", "plan", "terms", "menus", "extras");
    private static boolean same(Object a, Object b) {
        if (a instanceof BigDecimal x && b instanceof BigDecimal y) return x.compareTo(y) == 0;
        if (a instanceof List<?> x && b instanceof List<?> y) {
            if (x.size() != y.size()) return false;
            for (int i = 0; i < x.size(); i++) {
                if (!(x.get(i) instanceof Map<?, ?> m) || !(y.get(i) instanceof Map<?, ?> n)) return x.equals(y);
                for (var k : List.of("menuId", "people", "price", "text", "quantity", "itemId")) if (!same(m.get(k), n.get(k))) return false;
            }
            return true;
        }
        return java.util.Objects.equals(a, b);
    }

    void saved(Rec r) {
        if (r.is("state", "AGREED")) charge(r);
        if (r.is("state", "QUOTE")) links.stop(EVENT, r.id());
    }

    private void charge(Rec r) {
        bills.open(EVENT, r.id(), r.link("contactId"), r.text("number"), null);
        var wanted = new ArrayList<Charge>();
        int i = 0;
        for (var m : r.lines("menus")) {
            var menu = db.fetchSingle("SELECT name, item_id FROM restaurant.set_menu WHERE id = ?::uuid", m.get("menuId"));
            var many = m.get("people") instanceof Integer n ? n : (Integer) r.get("people");
            wanted.add(new Charge("agreed:menu:" + i++, menu.get(0) + ", for each person", r.date("date"), BigDecimal.valueOf(many), (BigDecimal) m.get("price"), menu.get(1, UUID.class), null, null));
        }
        i = 0;
        for (var x : r.lines("extras")) wanted.add(new Charge("agreed:extra:" + i++, (String) x.get("text"), r.date("date"), (BigDecimal) x.get("quantity"), (BigDecimal) x.get("price"), (UUID) x.get("itemId"), null, null));
        bills.sync(EVENT, r.id(), "agreed:", wanted, "The event changed");
    }

    static Optional<String> locked(Rec r) {
        return switch (r.text("state")) {
            case "DONE" -> Optional.of("This event is over. Correct its bill on this page.");
            case "CANCELLED", "DECLINED" -> Optional.of("Open it again to change it.");
            default -> Optional.empty();
        };
    }

    boolean open(Rec r) { return List.of("QUOTE", "SENT").contains(r.text("state")); }

    void send(Rec r) {
        if (r.lines("menus").isEmpty() && r.lines("extras").isEmpty()) throw Problem.conflict("Add a menu or something else to offer first.");
        var to = db.fetchSingle("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        var days = Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(companies.get().today(), r.date("validUntil")) + 1);
        links.send(EVENT, r.id(), Duration.ofDays(days), to.get(1, String.class), "Your quote " + r.text("number") + ": " + r.text("name"), "Hello " + to.get(0) + ",\n\nHere is our quote for " + r.text("name") + " on " + companies.get().date(r.date("date")) + " for " + r.get("people") + " people. You can accept it until " + companies.get().date(r.date("validUntil")) + ":");
        records.getObject().set(EVENT, r.id(), Map.of("state", "SENT"), "sent");
    }

    void agree(Rec r) { agree(r, null); }
    private void agree(Rec r, String by) {
        if (r.lines("menus").isEmpty() && r.lines("extras").isEmpty()) throw Problem.conflict("Add a menu or something else to offer first.");
        var values = new HashMap<String, Object>(Map.of("state", "AGREED", "agreedAt", Reservations.now()));
        values.put("agreedBy", by);
        records.getObject().set(EVENT, r.id(), values, by == null ? "agreed" : "accepted by " + by);
        charge(r);
    }
    void accepted(OpenDocument.Given given) {
        agree(given.record(), given.name());
        tell(given.record(), given.name() + " accepted " + given.record().text("number") + ", " + given.record().text("name"));
    }
    void declined(OpenDocument.Given given) {
        records.getObject().set(EVENT, given.record().id(), Map.of("state", "DECLINED"), "declined by " + given.name() + (given.note() == null || given.note().isBlank() ? "" : ": " + given.note()));
        tell(given.record(), given.name() + " declined " + given.record().text("number"));
    }
    private void tell(Rec r, String text) {
        var owner = db.fetchSingle("SELECT coalesce(owner_id, created_by) FROM restaurant.event WHERE id = ?::uuid", r.id()).get(0, UUID.class);
        if (owner != null) notifications.send(Notifications.Kind.ALERT, List.of(owner), text, EVENT, r.id());
    }

    void done(Rec r) { records.getObject().set(EVENT, r.id(), Map.of("state", "DONE"), "finished"); }

    /** Nothing is owed any more. What was paid can be given back, or a fee charged by hand. */
    void cancel(Rec r) {
        links.stop(EVENT, r.id());
        bills.undoAll(EVENT, r.id(), "agreed:", "The event was cancelled");
        records.getObject().set(EVENT, r.id(), Map.of("state", "CANCELLED"), "cancelled");
        for (var id : db.fetch("SELECT id FROM restaurant.reservation WHERE event_id = ?::uuid AND state IN ('BOOKED', 'CONFIRMED')", r.id()).getValues(0, UUID.class)) records.getObject().act(RESERVATION, id, "cancel");
    }
    void again(Rec r) { records.getObject().set(EVENT, r.id(), Map.of("state", "QUOTE"), "opened again"); }

    /** Quotes nobody answered in time, and events that are over. */
    void daily(java.time.LocalDate today) {
        for (var id : db.fetch("SELECT id FROM restaurant.event WHERE state = 'SENT' AND archived_at IS NULL AND valid_until < ?::date", today).getValues(0, UUID.class)) records.getObject().set(EVENT, id, Map.of("state", "DECLINED"), "not answered in time");
        for (var id : db.fetch("SELECT id FROM restaurant.event WHERE state = 'AGREED' AND archived_at IS NULL AND date < ?::date - 1", today).getValues(0, UUID.class)) records.getObject().set(EVENT, id, Map.of("state", "DONE"), "finished");
    }

    /** What the kitchen has to make for one event. */
    List<Portion> sheet(UUID event) {
        return db.resultQuery("""
                SELECT d.dish_id, d.dish, d.course, sum(coalesce(m.people, e.people) * coalesce(d.each_makes, 1)), coalesce((SELECT array_agg(a.allergen || CASE WHEN a.traces THEN ' (traces)' ELSE '' END ORDER BY a.allergen) FROM restaurant.dish_allergen a WHERE a.parent_id = d.dish_id), '{}')
                  FROM restaurant.event e JOIN restaurant.event_menu m ON m.parent_id = e.id JOIN restaurant.set_menu_dish d ON d.parent_id = m.menu_id WHERE e.id = ?::uuid GROUP BY d.dish_id, d.dish, d.course ORDER BY min(d.position)""", event)
                .fetch(r -> new Portion(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), List.of(r.get(4, String[].class))));
    }
}
