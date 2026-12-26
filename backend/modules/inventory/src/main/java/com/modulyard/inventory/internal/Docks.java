package com.modulyard.inventory.internal;

import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.contacts.Contacts;
import com.modulyard.inventory.Inventory;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** When which vehicle stands at which door, and what goes into it. */
@Component
class Docks implements Daily {

    static final String DOCK = "inventory.dock", VISIT = "inventory.dock_visit";
    private static final String OVER = "('MISSED', 'CANCELLED')";

    private final DSLContext db;
    private final Company.Current companies;
    private final Numbers numbers;
    private final ObjectProvider<Records> records;

    Docks(DSLContext db, Company.Current companies, Numbers numbers, ObjectProvider<Records> records) {
        this.db = db;
        this.companies = companies;
        this.numbers = numbers;
        this.records = records;
    }

    void check(Draft d) {
        var dock = d.link("dockId");
        if (dock == null) return;
        // One at a time for each door, so two people cannot give away the same hour.
        var row = db.fetchOne("SELECT use, minutes, name FROM inventory.dock WHERE id = ?::uuid FOR UPDATE", dock);
        if (row == null) return;
        if (d.isNew()) {
            d.set("state", "PLANNED");
            d.set("number", numbers.next("DCK", companies.get().today()));
        }
        d.setIfEmpty("minutes", row.get(1, Integer.class));
        var purpose = d.text("purpose");
        if (purpose != null && !row.get(0, String.class).equals("BOTH") && !row.get(0, String.class).equals(purpose)) {
            d.problem("dockId", purpose.equals("IN") ? "This door is only for goods that leave." : "This door is only for goods that come.");
        }
        if ("IN".equals(purpose) && !d.lines("loads").isEmpty()) d.problem("loads", "This vehicle brings goods. Leave the deliveries out.");
        if ("OUT".equals(purpose) && !d.lines("receipts").isEmpty()) d.problem("receipts", "This vehicle takes goods. Leave the receipts out.");
        int minutes = ((Number) d.get("minutes")).intValue();
        if (minutes < 5 || minutes > 1440) { d.problem("minutes", "Enter 5 to 1440 minutes."); return; }
        var self = d.isNew() ? null : d.before().id();
        if (d.get("startsAt") != null) {
            var other = db.fetchOne("SELECT number, starts_at FROM inventory.dock_visit WHERE dock_id = ?::uuid AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL AND state NOT IN ('DONE', 'MISSED', 'CANCELLED')"
                    + " AND starts_at < ?::timestamptz + make_interval(mins => ?::integer) AND starts_at + make_interval(mins => minutes) > ?::timestamptz ORDER BY starts_at LIMIT 1", dock, self, d.get("startsAt"), minutes, d.get("startsAt"));
            if (other != null) d.problem("startsAt", row.get(2, String.class) + " is taken then by " + other.get(0, String.class) + ", from " + companies.get().moment(other.get(1, OffsetDateTime.class)) + ".");
        }
        var seen = new HashSet<Object>();
        for (var line : d.lines("loads")) {
            var delivery = line.get("deliveryId");
            if (delivery == null) continue;
            if (!seen.add(delivery)) { d.problem("loads", "One delivery is in the list twice."); return; }
            var elsewhere = db.fetchOne("SELECT v.number FROM inventory.dock_load l JOIN inventory.dock_visit v ON v.id = l.parent_id WHERE l.delivery_id = ?::uuid AND v.id IS DISTINCT FROM ?::uuid AND v.archived_at IS NULL AND v.state NOT IN "
                    + OVER + " LIMIT 1", delivery, self);
            if (elsewhere != null) d.problem("loads", "A delivery in the list already goes with " + elsewhere.get(0, String.class) + ".");
        }
    }

    private void step(Rec r, String state, String moment, String said) {
        records.getObject().set(VISIT, r.id(), moment == null ? Map.of("state", state) : Map.of("state", state, moment, OffsetDateTime.now()), said);
    }

    void finish(Rec r) {
        long left = r.lines("loads").stream().filter(l -> !Boolean.TRUE.equals(l.get("loaded"))).count();
        if (left > 0) throw Problem.invalid(left == 1 ? "One delivery is not in the vehicle yet. Tick it, or take it out of the list." : left + " deliveries are not in the vehicle yet. Tick them, or take them out of the list.");
        step(r, "DONE", "finishedAt", "Finished");
    }

    /** Who did not come yesterday does not keep the door taken. */
    @Override
    public void run(LocalDate today) {
        for (var r : db.fetch("SELECT id FROM inventory.dock_visit WHERE state = 'PLANNED' AND archived_at IS NULL AND (starts_at AT TIME ZONE ?)::date < ?::date LIMIT 1000", String.valueOf(companies.get().timeZone()), today)) {
            records.getObject().set(VISIT, r.get(0, UUID.class), Map.of("state", "MISSED"), "Did not come");
        }
    }

    @Configuration
    static class Types {

        @Bean
        RecordType dock() {
            return RecordType.forSetUp(DOCK, "Loading door", "Loading doors", DOCK, "name", Field.text("name", "Name").asRequired().searchable(), Field.link("warehouseId", "Warehouse", Inventory.WAREHOUSE).asRequired(),
                    Field.choice("use", "Used for", "BOTH", "Goods that come and leave", "IN", "Goods that come", "OUT", "Goods that leave").startingWith("BOTH"), Field.of("minutes", "Usual minutes for one vehicle", Kind.WHOLE_NUMBER).startingWith("60"),
                    Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .beforeSave(d -> {
                        if (d.get("minutes") instanceof Integer m && (m < 5 || m > 1440)) d.problem("minutes", "Enter 5 to 1440 minutes.");
                    });
        }

        @Bean
        RecordType dockVisit(Docks docks) {
            return new RecordType(VISIT, "Vehicle at the door", "Vehicles at the doors", VISIT, "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("dockId", "Door", DOCK).asRequired(),
                    Field.choice("purpose", "It", "IN", "Brings goods", "OUT", "Takes goods").asRequired(),
                    Field.choice("state", "State", "PLANNED", "Expected", "ARRIVED", "Here", "WORKING", "At the door", "DONE", "Left", "MISSED", "Did not come", "CANCELLED", "Cancelled").asReadOnly(),
                    Field.of("startsAt", "Expected at", Kind.MOMENT).asRequired(), Field.of("minutes", "Minutes. Empty for the usual ones of the door", Kind.WHOLE_NUMBER).hiddenInList(),
                    Field.link("contactId", "Company", Contacts.CONTACT), Field.text("vehicle", "Number plate").searchable(), Field.text("driver", "Driver").hiddenInList(), Field.of("phone", "Phone of the driver", Kind.PHONE).hiddenInList(),
                    Field.lines("receipts", "Goods it brings", "inventory.dock_receipt", Field.link("receiptId", "Goods receipt", Inventory.RECEIPT).choosingFrom("state=WAITING").asRequired()),
                    Field.lines("loads", "Deliveries it takes, in the order of the stops", "inventory.dock_load", Field.link("deliveryId", "Delivery", Inventory.DELIVERY).asRequired(), Field.of("loaded", "In the vehicle", Kind.YES_NO)),
                    Field.of("arrivedAt", "Came at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("startedAt", "Work began at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("finishedAt", "Left at", Kind.MOMENT).asReadOnly().hiddenInList(),
                    Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-startsAt").beforeSave(docks::check).lockedWhen(r -> List.of("DONE", "MISSED", "CANCELLED").contains(r.text("state")) ? java.util.Optional.of("This visit is over.") : java.util.Optional.empty())
                    .printed(r -> r.is("purpose", "OUT") ? "Loading list" : "Expected vehicle", r -> null, "state", "loads.loaded")
                    .action(new Action("arrive", "It is here", VISIT + ".edit", false, r -> List.of("PLANNED", "MISSED").contains(r.text("state")), r -> docks.step(r, "ARRIVED", "arrivedAt", "Came")))
                    .action(new Action("start", "Begin", VISIT + ".edit", false, r -> r.is("state", "ARRIVED"), r -> docks.step(r, "WORKING", "startedAt", "Work began")))
                    .action(new Action("finish", "It left", VISIT + ".edit", false, r -> r.is("state", "WORKING"), docks::finish))
                    .action(new Action("miss", "It did not come", VISIT + ".edit", true, r -> r.is("state", "PLANNED"), r -> docks.step(r, "MISSED", null, "Did not come")))
                    .action(new Action("cancel", "Cancel visit", VISIT + ".edit", true, r -> List.of("PLANNED", "ARRIVED").contains(r.text("state")), r -> docks.step(r, "CANCELLED", null, "Cancelled")));
        }

        @Bean NumberSeries dockVisitNumbers() { return new NumberSeries("DCK", "Vehicles at the doors"); }

        @Bean
        Report dockTimes(DSLContext db, Company.Current companies) {
            return new Report("inventory.dock_times", "Time at the loading doors", "How long vehicles waited and stood at the door, and who came on time. The longest wait comes first.", InventoryTypes.REPORTS,
                    List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
                var sheet = sheet(text("Company"), number("Visits"), number("Did not come"), number("On time, %"), number("Minutes of waiting"), number("Minutes at the door"));
                for (var r : db.fetch("""
                        SELECT coalesce(c.name, 'Not named'), count(*), count(*) FILTER (WHERE v.state = 'MISSED'),
                               round(100.0 * count(*) FILTER (WHERE v.arrived_at <= v.starts_at + interval '15 minutes') / nullif(count(v.arrived_at), 0), 0),
                               round((avg(extract(epoch FROM v.started_at - greatest(v.arrived_at, least(v.starts_at, v.started_at)))) / 60)::numeric, 0), round((avg(extract(epoch FROM v.finished_at - v.started_at)) / 60)::numeric, 0), c.id
                          FROM inventory.dock_visit v LEFT JOIN contacts.contact c ON c.id = v.contact_id
                         WHERE v.archived_at IS NULL AND v.state IN ('DONE', 'MISSED') AND (v.starts_at AT TIME ZONE ?)::date BETWEEN coalesce(?::date, '-infinity') AND coalesce(?::date, 'infinity')
                         GROUP BY c.id, c.name ORDER BY 5 DESC NULLS LAST, 1 LIMIT 1000""", String.valueOf(companies.get().timeZone()), a.date("from"), a.date("to"))) {
                    sheet.row(0, r.get(6) == null ? null : "/r/contacts.contact/" + r.get(6), r.get(0), r.get(1), r.get(2), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class));
                }
                sheet.note("On time is up to 15 minutes late. Waiting counts from the agreed time, or from when they came if that was later.");
                return sheet.done();
            });
        }
    }

    @RestController
    static class Web {

        record Door(UUID id, String name, String use) {}
        record Visit(UUID id, UUID dock, String number, String purpose, String state, OffsetDateTime startsAt, int minutes, String contact, String vehicle, int papers, int loaded, OffsetDateTime arrivedAt) {}
        record Day(List<Door> doors, List<Visit> visits) {}
        record Load(UUID delivery, boolean loaded) {}

        private final DSLContext db;
        private final Company.Current companies;
        private final Records records;

        Web(DSLContext db, Company.Current companies, Records records) {
            this.db = db;
            this.companies = companies;
            this.records = records;
        }

        @GetMapping("/api/inventory/docks")
        @Transactional(readOnly = true)
        public Day day(@RequestParam UUID warehouse, @RequestParam LocalDate date) {
            Actor.current().require(VISIT + ".view");
            var doors = db.fetch("SELECT id, name, use FROM inventory.dock WHERE warehouse_id = ?::uuid AND archived_at IS NULL ORDER BY name LIMIT 100", warehouse)
                    .map(r -> new Door(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class)));
            var visits = db.fetch("""
                    SELECT v.id, v.dock_id, v.number, v.purpose, v.state, v.starts_at, v.minutes, c.name, v.vehicle,
                           (SELECT count(*) FROM inventory.dock_load l WHERE l.parent_id = v.id) + (SELECT count(*) FROM inventory.dock_receipt l WHERE l.parent_id = v.id),
                           (SELECT count(*) FROM inventory.dock_load l WHERE l.parent_id = v.id AND l.loaded), v.arrived_at
                      FROM inventory.dock_visit v JOIN inventory.dock d ON d.id = v.dock_id LEFT JOIN contacts.contact c ON c.id = v.contact_id
                     WHERE d.warehouse_id = ?::uuid AND v.archived_at IS NULL AND v.state <> 'CANCELLED' AND (v.starts_at AT TIME ZONE ?)::date = ?::date ORDER BY v.starts_at LIMIT 500""", warehouse, String.valueOf(companies.get().timeZone()), date)
                    .map(r -> new Visit(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, OffsetDateTime.class), r.get(6, Integer.class),
                            r.get(7, String.class), r.get(8, String.class), r.get(9, Integer.class), r.get(10, Integer.class), r.get(11, OffsetDateTime.class)));
            return new Day(doors, visits);
        }

        record Stop(UUID delivery, int stop, String number, String to, String goods, boolean loaded) {}
        record Loading(String number, String vehicle, String state, List<Stop> stops) {}

        /** The last stop first, because it goes in first. */
        @GetMapping("/api/inventory/docks/{visit}")
        @Transactional(readOnly = true)
        public Loading loading(@PathVariable UUID visit) {
            var v = records.get(VISIT, visit);
            var stops = db.fetch("""
                    SELECT l.delivery_id, row_number() OVER (ORDER BY l.position), d.number, c.name, (SELECT string_agg(trim_scale(x.quantity) || ' ' || i.name, ', ' ORDER BY x.position) FROM inventory.delivery_line x JOIN catalogue.item i ON i.id = x.item_id WHERE x.parent_id = d.id), l.loaded
                      FROM inventory.dock_load l JOIN inventory.delivery d ON d.id = l.delivery_id LEFT JOIN contacts.contact c ON c.id = d.contact_id WHERE l.parent_id = ?::uuid ORDER BY l.position DESC""", visit)
                    .map(r -> new Stop(r.get(0, UUID.class), r.get(1, Integer.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Boolean.class)));
            return new Loading(v.text("number"), v.text("vehicle"), v.text("state"), stops);
        }

        /** Somebody at the vehicle ticks what is in it. Several people can do that at once. */
        @PostMapping("/api/inventory/docks/{visit}/load")
        @Transactional
        public Load load(@PathVariable UUID visit, @RequestBody Load load) {
            Actor.current().require(VISIT + ".edit");
            var record = records.lock(VISIT, visit);
            if (!record.is("state", "WORKING")) throw Problem.conflict("Goods can be ticked while the vehicle stands at the door. Press Begin first.");
            if (db.execute("UPDATE inventory.dock_load SET loaded = ? WHERE parent_id = ?::uuid AND delivery_id = ?::uuid", load.loaded(), visit, load.delivery()) == 0) throw Problem.notFound();
            return load;
        }
    }
}
