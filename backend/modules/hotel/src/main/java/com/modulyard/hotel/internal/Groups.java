package com.modulyard.hotel.internal;

import static com.modulyard.hotel.Hotel.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Weddings, tours and companies: rooms are kept under one name, and the names of the guests come later. */
@Component
class Groups {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Stock stock;
    private final Numbers numbers;
    private final RunningBills bills;
    private final Company.Current companies;

    Groups(DSLContext db, ObjectProvider<Records> records, Stock stock, Numbers numbers, RunningBills bills, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.stock = stock;
        this.numbers = numbers;
        this.bills = bills;
        this.companies = companies;
    }

    void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("GROUP", companies.get().today()));
            d.setIfEmpty("state", "OPEN");
            d.setIfEmpty("pays", "NOTHING");
        }
        if (d.get("arrival") == null || d.get("departure") == null) return;
        if (!d.date("departure").isAfter(d.date("arrival"))) { d.problem("departure", "This has to be after the arrival."); return; }
        if (java.time.temporal.ChronoUnit.DAYS.between(d.date("arrival"), d.date("departure")) > 730) { d.problem("departure", "Use at most 730 nights."); return; }
        if (d.get("releaseOn") != null && d.date("releaseOn").isAfter(d.date("arrival"))) d.problem("releaseOn", "Use a day before the arrival.");
        var wanted = new HashMap<UUID, Integer>();
        for (var l : d.lines("rooms")) if (l.get("typeId") != null && l.get("rooms") instanceof Integer n) wanted.merge((UUID) l.get("typeId"), n, Integer::sum);
        if (wanted.values().stream().anyMatch(n -> n < 1 || n > 1000)) { d.problem("rooms", "Use 1 to 1,000 rooms."); return; }
        if (!d.isNew() && !java.util.List.of("OPEN", "SURE").contains(d.text("state"))) return;
        stock.lock();
        var left = stock.left(d.date("arrival"), d.date("departure"), null, d.isNew() ? null : d.before().id());
        for (var w : wanted.entrySet()) {
            // Rooms this group has as reservations already are among those that are sold.
            int have = d.isNew() ? 0 : db.fetchSingle("SELECT count(*) FROM hotel.reservation WHERE group_id = ?::uuid AND type_id = ?::uuid AND state IN ('OFFER', 'BOOKED', 'IN_HOUSE') AND archived_at IS NULL", d.before().id(), w.getKey()).get(0, Integer.class);
            int free = Stock.least(left.get(w.getKey()));
            if (w.getValue() - have > free) d.problem("rooms", "Only " + Math.max(free + have, 0) + " rooms of " + stock.names("room_type").get(w.getKey()) + " are free for all these nights.");
        }
    }
    void saved(Rec r) { bills.open(GROUP, r.id(), r.link("contactId"), r.text("number"), null); }
    static Optional<String> locked(Rec r) { return r.is("state", "OVER") || r.is("state", "CANCELLED") ? Optional.of("This group is over.") : Optional.empty(); }

    void sure(Rec r) { records.getObject().set(GROUP, r.id(), Map.of("state", "SURE"), "is sure"); }
    void over(Rec r) {
        if (db.fetchOne("SELECT 1 FROM hotel.reservation WHERE group_id = ?::uuid AND state IN ('OFFER', 'BOOKED', 'IN_HOUSE') AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("Some of these guests are still here or still to come.");
        records.getObject().set(GROUP, r.id(), Map.of("state", "OVER"), "is over");
    }
    void cancel(Rec r) {
        for (var id : db.fetch("SELECT id FROM hotel.reservation WHERE group_id = ?::uuid AND state IN ('OFFER', 'BOOKED') AND archived_at IS NULL", r.id()).getValues(0, UUID.class)) records.getObject().act(RESERVATION, id, "cancel");
        records.getObject().set(GROUP, r.id(), Map.of("state", "CANCELLED"), "cancelled");
    }

    /** One reservation for each room that has none yet. The names are typed on them later. */
    void make(Rec r) {
        int made = 0;
        var before = new HashMap<UUID, Integer>();
        var there = new HashMap<UUID, Integer>();
        db.fetch("SELECT type_id, count(*) FROM hotel.reservation WHERE group_id = ?::uuid AND state <> 'CANCELLED' AND archived_at IS NULL GROUP BY type_id", r.id()).forEach(x -> there.put(x.get(0, UUID.class), x.get(1, Integer.class)));
        for (var l : r.lines("rooms")) {
            var type = (UUID) l.get("typeId");
            // The same kind of room can be there twice, with other prices.
            int earlier = before.merge(type, (Integer) l.get("rooms"), Integer::sum) - (Integer) l.get("rooms");
            int have = Math.clamp(there.getOrDefault(type, 0) - earlier, 0, (Integer) l.get("rooms"));
            int people = l.get("people") instanceof Integer p ? p : db.fetchSingle("SELECT people FROM hotel.room_type WHERE id = ?::uuid", type).get(0, Integer.class);
            for (int i = have; i < (Integer) l.get("rooms"); i++) {
                if (++made > 200) throw Problem.conflict("Make at most 200 reservations at once.");
                var values = new HashMap<String, Object>(Map.of("contactId", r.link("contactId"), "groupId", r.id(), "typeId", type, "arrival", r.date("arrival"), "departure", r.date("departure"), "adults", people, "channel", "EMAIL"));
                if (r.link("planId") != null) values.put("planId", r.link("planId"));
                if (l.get("price") instanceof BigDecimal price) values.put("nightPrice", price);
                records.getObject().make(RESERVATION, values);
            }
        }
        if (made == 0) throw Problem.conflict("Every room of this group has a reservation already.");
    }
}
