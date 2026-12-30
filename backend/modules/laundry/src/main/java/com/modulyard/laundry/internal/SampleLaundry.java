package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.SampleData;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class SampleLaundry implements SampleData.Part {

    private final DSLContext db;
    private final LaundryStore store;
    private final LaundrySettings settings;
    private final Counter counter;
    private final Floor floor;
    private final Rounds rounds;
    private final Linen linen;
    private final LaundryMoney money;
    private final ObjectProvider<Visitors> visitors;

    SampleLaundry(DSLContext db, LaundryStore store, LaundrySettings settings, Counter counter, Floor floor, Rounds rounds, Linen linen, LaundryMoney money, ObjectProvider<Visitors> visitors) {
        this.db = db;
        this.store = store;
        this.settings = settings;
        this.counter = counter;
        this.floor = floor;
        this.rounds = rounds;
        this.linen = linen;
        this.money = money;
        this.visitors = visitors;
    }

    @Override public int order() { return 111; }

    @Override public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM laundry.rate LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = store.today();
        var steps = List.of("Sorted", "Washed", "Dried", "Ironed", "Checked", "Packed");
        settings.save(new LaundrySettings.Values(List.of(1, 2, 3, 4, 5, 6, 7), List.of(), 120, 2, n(25), steps, true, 7, "Please collect within 14 days. Ask at the counter about storage after that.", false));
        var shirt = rate("Cotton shirt", "WASH", "PIECE", 0, 85);
        rate("Cotton shirt", "WASH", "PIECE", 8, 75);
        var suit = rate("Two-piece suit", "DRY_CLEAN", "PIECE", 0, 720);
        var duvet = rate("Duvet", "WASH", "PIECE", 0, 590);
        var bag = rate("Everyday wash", "WASH", "KG", 0, 160);
        rate("Trousers", "REPAIR", "PIECE", 0, 280);
        rate("School uniform", "IRON", "PIECE", 0, 55);
        var amina = contact("Amina Rahman", "amina.laundry@example.com");
        var sam = contact("Samir Das", "samir.laundry@example.com");
        var hotel = contact("River House Hotel", "linen.river@example.com");
        var r1 = take(amina, shirt, 3, null, "White", "Folded for a trip", false);
        var r2 = take(sam, suit, 1, null, "Navy", "Check lining before cleaning", true);
        take(null, bag, 1, n(4), null, "Separate the dark clothes", false);
        var r4 = take(amina, duvet, 1, null, "Cream", "Keep the duvet bag", false);
        for (var p : r1.pieces()) {
            var tag = p.get("tag").toString();
            for (int step = 0; step < steps.size(); step++) floor.scan(new Floor.Scan(tag, "NEXT", step, null, null));
            floor.scan(new Floor.Scan(tag, "PLACE", steps.size(), null, "Rail A" + tag.substring(tag.indexOf('/') + 1)));
        }
        var program = store.make(PROGRAM, "name", "Cottons 40", "machine", "Washer 1", "heat", 40, "tumble", false, "bleach", false, "chemical", "Neutral detergent");
        var load = floor.load(new Floor.Start(UUID.randomUUID(), program, List.of(r4.pieces().getFirst().get("tag").toString())));
        floor.finish(load, 39);
        money.claim(new LaundryMoney.OpenClaim(r2.pieces().getFirst().get("tag").toString(), "DAMAGE", "Small pull in the sleeve. Inspect it with Samir.", n(600)));
        var next = today.plusDays(1);
        var window = store.make(WINDOW, "name", "Morning collection", "weekday", next.getDayOfWeek().getValue(), "startsAt", "09:00", "endsAt", "11:00", "capacity", 5);
        var round = rounds.round(new Rounds.Round(UUID.randomUUID(), next, "Nadia"));
        var stop = rounds.visit(new Rounds.Visit(UUID.randomUUID(), window, next, null, "River House reception", "6 Ferry Road, reception desk", "01700000001", "linen.river@example.com", "COLLECT", true), false);
        rounds.assign(stop, round);

        var contract = store.make(CONTRACT, "name", "River House bath linen", "contactId", hotel, "unit", "PIECE", "price", n(35), "rented", true,
                "rent", n(5), "lossPrice", n(210), "weekday", 3, "startsOn", today.minusMonths(2), "openingStock", n(90));
        var lastMonth = today.withDayOfMonth(1).minusDays(5);
        linen.count(new Linen.Count(contract, lastMonth, n(32), n(35), n(1), "One towel missing from room stock"));
        linen.bill(contract, lastMonth.withDayOfMonth(1));
        linen.count(new Linen.Count(contract, today, n(28), n(30), n(0), "Three bags at reception"));
        var cash = db.fetchOne("SELECT id FROM accounting.account WHERE kind = 'BANK' AND currency IS NULL AND archived_at IS NULL ORDER BY code LIMIT 1");
        if (cash != null) {
            var pack = money.sell(new LaundryMoney.Package(UUID.randomUUID(), amina, shirt, 30, today.plusMonths(2), n(2000), cash.get(0, UUID.class)));
            counter.take(new Counter.Take(UUID.randomUUID(), amina, null, false, false, "Use the shirt package",
                    List.of(new Counter.Line(shirt, 4, null, "Mixed", null, null, null, n(500), List.of("Hanger"), false, false, null, 40, pack))));
        }
    }

    private static BigDecimal n(int value) { return BigDecimal.valueOf(value); }
    private UUID contact(String name, String email) { return visitors.getObject().customer(name, email, "01700000002", "came to the laundry"); }
    private UUID rate(String name, String service, String unit, int from, int price) {
        return store.make(RATE, "name", name, "service", service, "unit", unit, "startsOn", store.today().minusDays(20), "minimum", n(from), "price", n(price));
    }
    private Counter.Ticket take(UUID customer, UUID rate, int count, BigDecimal kg, String colour, String note, boolean care) {
        return counter.take(new Counter.Take(UUID.randomUUID(), customer, null, false, false, note,
                List.of(new Counter.Line(rate, count, kg, colour, null, care ? "Coffee on the cuff" : null, null, n(450), List.of("Hanger"), care, care, null, 40, null))));
    }
}
