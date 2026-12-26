package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.BAG;
import static com.modulyard.delivery.Delivery.HUB;
import static com.modulyard.delivery.Delivery.HUB_TRIP;
import static com.modulyard.delivery.Delivery.VEHICLE;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Parcels between hubs. A scan says where a parcel is and where it goes next, and puts it in the bag for that place. */
@Component
class Hubs {

    /** @param tone GOOD, WAIT (put it aside) or BAD; @param toward the hub it goes to next, or null */
    record Said(String tone, String title, String text, String toward, String bag) {}
    record BagView(UUID id, String number, String state, String from, String to, int parcels, String trip, boolean late) {}
    record Lying(String code, UUID job, String number, String recipient, String area, String toward, Instant since) {}
    record HubView(String name, int here, int toDeliver, int unknown, List<BagView> leaving, List<BagView> coming, List<Lying> old) {}

    static final String WORK = "delivery.hub.work";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final JobRules jobs;
    private final Numbers numbers;
    private final Company.Current companies;

    Hubs(DSLContext db, ObjectProvider<Records> records, JobRules jobs, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.jobs = jobs;
        this.numbers = numbers;
        this.companies = companies;
    }

    private String name(UUID hub) {
        var row = db.fetchOne("SELECT name FROM delivery.hub WHERE id = ?::uuid AND archived_at IS NULL", hub);
        if (row == null) throw Problem.notFound();
        return row.get(0, String.class);
    }

    private UUID next(UUID from, UUID to) {
        var via = db.fetchOne("SELECT via_id FROM delivery.hub_way WHERE parent_id = ?::uuid AND to_id = ?::uuid ORDER BY position LIMIT 1", from, to);
        return via == null ? to : via.get(0, UUID.class);
    }

    @Transactional
    Said scan(UUID hub, String typed) {
        Actor.current().require(WORK);
        var here = name(hub);
        var code = typed == null ? "" : typed.strip().toUpperCase(Locale.ROOT);
        var bag = db.fetchOne("SELECT id FROM delivery.bag WHERE upper(number) = ?", code);
        if (bag != null) return bagCame(hub, here, bag.get(0, UUID.class));
        // A parcel on its own may also be typed by the number of its job.
        var p = db.fetchOne("""
                SELECT p.id, p.code, p.place, p.hub_id, p.bag_id, j.id, j.state, a.hub_id, a.name, d.name, j.number FROM delivery.parcel p JOIN delivery.job j ON j.id = p.job_id LEFT JOIN delivery.area a ON a.id = j.area_id LEFT JOIN delivery.driver d ON d.id = p.driver_id
                 WHERE j.archived_at IS NULL AND (upper(p.code) = ? OR upper(j.number) = ? AND j.parcels = 1) ORDER BY p.code LIMIT 1 FOR UPDATE OF p""", code, code);
        if (p == null) return new Said("BAD", "Not known", "No parcel or bag has the code " + code + ".", null, null);
        String label = p.get(1, String.class), place = p.get(2, String.class), state = p.get(6, String.class);
        UUID id = p.get(0, UUID.class), job = p.get(5, UUID.class), was = p.get(3, UUID.class), inBag = p.get(4, UUID.class);
        if (place.equals("DRIVER")) return new Said("BAD", label, "The app says " + p.get(9) + " has it. Finish that route or take the job off it first.", null, null);
        if (place.equals("COURIER")) return new Said("BAD", label, "The app says a courier has it. Say how that ended first.", null, null);
        if (place.equals("CUSTOMER")) return new Said("BAD", label, "The app says the customer has it.", null, null);
        if (inBag != null) {
            var b = db.fetchSingle("SELECT number, state, from_id, to_id FROM delivery.bag WHERE id = ?::uuid FOR UPDATE", inBag);
            var still = List.of("OPEN", "CLOSED").contains(b.get(1, String.class));
            if (still && hub.equals(b.get(2, UUID.class))) return new Said("GOOD", label, "It is in bag " + b.get(0) + " already.", name(b.get(3, UUID.class)), b.get(0, String.class));
        }
        db.execute("UPDATE delivery.parcel SET place = 'DEPOT', hub_id = ?::uuid, bag_id = NULL WHERE id = ?::uuid", hub, id);
        if (inBag != null) emptied(inBag);
        if (!hub.equals(was) || !place.equals("DEPOT")) jobs.event(job, null, "HUB", label + (place.equals("LOST") ? " was found at " : " arrived at ") + here + ".", Instant.now());
        if (List.of("CANCELLED", "RETURNED", "FAILED").contains(state)) return new Said("WAIT", label, state.equals("FAILED") ? "It could not be delivered. Put it aside until the office decides." : "It goes back to the sender. Put it aside.", null, null);
        var goal = p.get(7, UUID.class);
        if (goal == null) return new Said("WAIT", label, p.get(8) == null ? "Its address is in no area. Put it aside until " + p.get(10) + " has one." : "The area " + p.get(8) + " has no hub yet. Put it aside.", null, null);
        if (goal.equals(hub)) return new Said("GOOD", label, "Delivered from here: " + p.get(8) + ".", null, null);
        var next = next(hub, goal);
        var to = name(next);
        var into = openBag(hub, next);
        db.execute("UPDATE delivery.parcel SET bag_id = ?::uuid WHERE id = ?::uuid", into, id);
        var number = db.fetchSingle("SELECT number FROM delivery.bag WHERE id = ?::uuid", into).get(0, String.class);
        return new Said("GOOD", label, "Into bag " + number + (next.equals(goal) ? "." : ", on the way to " + name(goal) + "."), to, number);
    }

    private UUID openBag(UUID from, UUID to) {
        // One at a time, so two people who scan together fill the same bag.
        db.execute("SELECT 1 FROM delivery.hub WHERE id = ?::uuid FOR UPDATE", from);
        var row = db.fetchOne("SELECT id FROM delivery.bag WHERE from_id = ?::uuid AND to_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL ORDER BY id LIMIT 1 FOR UPDATE", from, to);
        return row != null ? row.get(0, UUID.class) : Actor.withModuleRights(() -> records.getObject().make(BAG, Map.of("fromId", from, "toId", to)));
    }

    private Said bagCame(UUID hub, String here, UUID id) {
        var b = records.getObject().lock(BAG, id);
        var number = b.text("number");
        if (!b.is("state", "ON_WAY") && !b.is("state", "LOST")) return new Said(b.is("state", "HERE") && hub.equals(b.link("toId")) ? "GOOD" : "WAIT", number, b.is("state", "HERE") ? "This bag arrived already. Now scan what is inside." : "This bag is " + STATES.get(b.text("state")).toLowerCase(Locale.ROOT) + ".", null, number);
        if (!hub.equals(b.link("toId"))) return new Said("BAD", number, "This bag is for " + b.labels().get("toId") + ", not for " + here + ".", b.labels().get("toId"), number);
        db.execute("UPDATE delivery.parcel SET place = 'DEPOT', hub_id = ?::uuid WHERE bag_id = ?::uuid", hub, id);
        int inside = count(id);
        set(BAG, id, Map.of("state", inside == 0 ? "EMPTY" : "HERE"), "arrived at " + here);
        var trip = b.link("tripId");
        if (trip != null && db.fetchOne("SELECT 1 FROM delivery.bag WHERE trip_id = ?::uuid AND state = 'ON_WAY' LIMIT 1", trip) == null) arrived(trip);
        return new Said("GOOD", number, inside == 0 ? "The bag is here." : "The bag is here. Now scan the " + (inside == 1 ? "parcel" : inside + " parcels") + " inside.", null, number);
    }

    void arrived(UUID trip) {
        if (records.getObject().lock(HUB_TRIP, trip).is("state", "ON_WAY")) set(HUB_TRIP, trip, Map.of("state", "ARRIVED", "arrivedAt", Clock.utc(Instant.now()).toString()), "arrived");
    }

    private void set(String type, UUID id, Map<String, Object> values, String what) { Actor.withModuleRights(() -> { records.getObject().set(type, id, values, what); return null; }); }

    int count(UUID bag) { return db.fetchSingle("SELECT count(*)::integer FROM delivery.parcel WHERE bag_id = ?::uuid", bag).get(0, Integer.class); }

    private void emptied(UUID bag) {
        if (count(bag) == 0 && db.fetchSingle("SELECT state FROM delivery.bag WHERE id = ?::uuid", bag).get(0, String.class).equals("HERE")) set(BAG, bag, Map.of("state", "EMPTY"), "emptied");
    }

    /** Taken out of a bag that is still here, for example because the address was wrong. */
    @Transactional
    void takeOut(UUID hub, String code) {
        Actor.current().require(WORK);
        var p = db.fetchOne("SELECT p.id, b.id, b.state FROM delivery.parcel p JOIN delivery.bag b ON b.id = p.bag_id WHERE upper(p.code) = upper(?) AND b.from_id = ?::uuid FOR UPDATE", code == null ? "" : code.strip(), hub);
        if (p == null) throw Problem.conflict("This parcel is in no bag here.");
        if (!p.get(2, String.class).equals("OPEN")) throw Problem.conflict("Open the bag first.");
        db.execute("UPDATE delivery.parcel SET bag_id = NULL WHERE id = ?::uuid", p.get(0, UUID.class));
    }

    @Transactional(readOnly = true)
    HubView view(UUID hub) {
        Actor.current().require(WORK);
        var name = name(hub);
        var sums = db.fetchSingle("""
                SELECT count(*)::integer, (count(*) FILTER (WHERE a.hub_id = p.hub_id AND j.state IN ('NEW', 'PLANNED')))::integer, (count(*) FILTER (WHERE a.hub_id IS NULL AND j.state IN ('NEW', 'PLANNED')))::integer
                  FROM delivery.parcel p JOIN delivery.job j ON j.id = p.job_id LEFT JOIN delivery.area a ON a.id = j.area_id WHERE p.hub_id = ?::uuid AND p.place = 'DEPOT'""", hub);
        var old = db.resultQuery("""
                SELECT p.code, j.id, j.number, j.recipient, a.name, h.name, p.since FROM delivery.parcel p JOIN delivery.job j ON j.id = p.job_id LEFT JOIN delivery.area a ON a.id = j.area_id LEFT JOIN delivery.hub h ON h.id = a.hub_id
                 WHERE p.hub_id = ?::uuid AND p.place = 'DEPOT' AND p.since < now() - interval '24 hours' ORDER BY p.since LIMIT 50""", hub)
                .fetch(r -> new Lying(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), Clock.instant(r.get(6, java.time.OffsetDateTime.class))));
        return new HubView(name, sums.get(0, Integer.class), sums.get(1, Integer.class), sums.get(2, Integer.class), bags("b.from_id = ?::uuid AND b.state IN ('OPEN', 'CLOSED')", hub), bags("b.to_id = ?::uuid AND b.state IN ('ON_WAY', 'HERE')", hub), old);
    }

    /** A bag is late when the trip it was on has arrived without it, or it lies here unopened. */
    private List<BagView> bags(String where, UUID id) {
        return db.resultQuery("""
                SELECT b.id, b.number, b.state, f.name, t.name, (SELECT count(*) FROM delivery.parcel p WHERE p.bag_id = b.id)::integer, x.number, b.state = 'ON_WAY' AND x.state = 'ARRIVED'
                  FROM delivery.bag b JOIN delivery.hub f ON f.id = b.from_id JOIN delivery.hub t ON t.id = b.to_id LEFT JOIN delivery.hub_trip x ON x.id = b.trip_id WHERE b.archived_at IS NULL AND """ + " " + where + " ORDER BY b.state DESC, b.id LIMIT 200", id)
                .fetch(r -> new BagView(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Integer.class), r.get(6, String.class), Boolean.TRUE.equals(r.get(7, Boolean.class))));
    }

    @Transactional(readOnly = true)
    List<BagView> ofTrip(UUID trip) {
        Actor.current().require(HUB_TRIP + ".view");
        return bags("b.trip_id = ?::uuid", trip);
    }

    @Transactional(readOnly = true)
    List<Lying> inBag(UUID bag) {
        Actor.current().require(BAG + ".view");
        return db.resultQuery("SELECT p.code, j.id, j.number, j.recipient, a.name, h.name, p.since FROM delivery.parcel p JOIN delivery.job j ON j.id = p.job_id LEFT JOIN delivery.area a ON a.id = j.area_id LEFT JOIN delivery.hub h ON h.id = a.hub_id WHERE p.bag_id = ?::uuid ORDER BY p.code", bag)
                .fetch(r -> new Lying(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), Clock.instant(r.get(6, java.time.OffsetDateTime.class))));
    }

    // ---- steps of bags and trips. Each comes with the record locked.

    void close(Rec bag) {
        if (count(bag.id()) == 0) throw Problem.conflict("There is nothing in this bag yet.");
        records.getObject().set(BAG, bag.id(), Map.of("state", "CLOSED"), "closed");
    }

    void open(Rec bag) {
        records.getObject().set(BAG, bag.id(), Map.of("state", "OPEN"), "opened again");
    }

    void missing(Rec bag) {
        var lost = db.fetch("SELECT p.id, p.job_id, p.code FROM delivery.parcel p WHERE p.bag_id = ?::uuid ORDER BY p.job_id FOR UPDATE", bag.id());
        for (var p : lost) {
            db.execute("UPDATE delivery.parcel SET place = 'LOST' WHERE id = ?::uuid", p.get(0, UUID.class));
            jobs.event(p.get(1, UUID.class), null, "MISSING", p.get(2) + " was not in bag " + bag.text("number") + " at " + bag.labels().get("toId") + ".", Instant.now());
        }
        records.getObject().set(BAG, bag.id(), Map.of("state", bag.is("state", "ON_WAY") ? "LOST" : "EMPTY"), lost.size() + (lost.size() == 1 ? " parcel" : " parcels") + " missing");
        var trip = bag.link("tripId");
        if (trip != null && bag.is("state", "ON_WAY") && db.fetchOne("SELECT 1 FROM delivery.bag WHERE trip_id = ?::uuid AND state = 'ON_WAY' LIMIT 1", trip) == null) arrived(trip);
    }

    void leave(Rec trip) {
        var bags = db.fetch("SELECT id FROM delivery.bag WHERE from_id = ?::uuid AND to_id = ?::uuid AND state = 'CLOSED' AND archived_at IS NULL ORDER BY id FOR UPDATE", trip.link("fromId"), trip.link("toId")).getValues(0, UUID.class);
        if (bags.isEmpty()) throw Problem.conflict("There is no closed bag for " + trip.labels().get("toId") + ". Close the bags that go along first.");
        var now = Instant.now();
        for (var bag : bags) {
            set(BAG, bag, Map.of("state", "ON_WAY", "tripId", trip.id()), "left with " + trip.text("number"));
            db.execute("UPDATE delivery.parcel SET place = 'MOVING' WHERE bag_id = ?::uuid", bag);
            for (var job : db.fetch("SELECT DISTINCT job_id FROM delivery.parcel WHERE bag_id = ?::uuid ORDER BY 1", bag).getValues(0, UUID.class)) jobs.event(job, null, "HUB", "Left " + trip.labels().get("fromId") + " for " + trip.labels().get("toId") + ".", now);
        }
        records.getObject().set(HUB_TRIP, trip.id(), Map.of("state", "ON_WAY", "leftAt", Clock.utc(now).toString()), "left with " + bags.size() + (bags.size() == 1 ? " bag" : " bags"));
    }

    private static final Map<String, String> STATES = Map.of("OPEN", "Being filled", "CLOSED", "Closed", "ON_WAY", "On the way", "HERE", "Arrived", "EMPTY", "Emptied", "LOST", "Missing");

    @Configuration
    static class Types {

        @Bean NumberSeries deliveryBagNumbers() { return new NumberSeries("BAG", "Bags between hubs"); }
        @Bean NumberSeries deliveryHubTripNumbers() { return new NumberSeries("LNH", "Trips between hubs"); }

        private static Field moment(String name, String title) { return Field.of(name, title, Kind.MOMENT).asReadOnly().hiddenInList(); }

        @Bean
        RecordType deliveryHub(DSLContext db) {
            return RecordType.forSetUp(HUB, "Hub", "Hubs", "delivery.hub", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("code", "Short code").searchable(), Field.of("address", "Address", Kind.LONG_TEXT), Field.of("phone", "Phone", Kind.PHONE), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList(),
                    Field.lines("ways", "Ways that go through another hub. Without one, parcels go straight", "delivery.hub_way", Field.link("toId", "To", HUB).asRequired(), Field.link("viaId", "First go to", HUB).asRequired()))
                    .beforeSave(d -> {
                        var seen = new HashSet<Object>();
                        for (int i = 0; i < d.lines("ways").size(); i++) {
                            var way = d.lines("ways").get(i);
                            if (way.get("toId") != null && !seen.add(way.get("toId"))) d.problem("ways." + i + ".toId", "There is a way to this hub already.");
                            for (var f : List.of("toId", "viaId")) if (!d.isNew() && d.before().id().equals(way.get(f))) d.problem("ways." + i + "." + f, "Choose another hub.");
                        }
                    })
                    .afterSave(r -> {
                        // Follow every way to its end, so no parcel goes round forever.
                        for (var goal : db.fetch("SELECT DISTINCT to_id FROM delivery.hub_way").getValues(0, UUID.class)) {
                            var at = r.id();
                            for (int steps = 0; !at.equals(goal); steps++) {
                                var via = db.fetchOne("SELECT via_id FROM delivery.hub_way WHERE parent_id = ?::uuid AND to_id = ?::uuid LIMIT 1", at, goal);
                                if (via == null) break;
                                if (steps > 20) throw Problem.invalidField("ways", "This way goes round in a circle.");
                                at = via.get(0, UUID.class);
                            }
                        }
                    })
                    .beforeArchive(r -> {
                        if (db.fetchOne("SELECT 1 FROM delivery.parcel WHERE hub_id = ?::uuid LIMIT 1", r.id()) != null) throw Problem.conflict("There are still parcels at this hub.");
                        if (db.fetchOne("SELECT 1 FROM delivery.bag WHERE (from_id = ?::uuid OR to_id = ?::uuid) AND state IN ('CLOSED', 'ON_WAY', 'HERE') LIMIT 1", r.id(), r.id()) != null) throw Problem.conflict("There are still bags from or to this hub.");
                    });
        }

        @Bean
        RecordType deliveryBag(Numbers numbers, Company.Current companies, ObjectProvider<Hubs> hubs) {
            return new RecordType(BAG, "Bag", "Bags", "delivery.bag", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("fromId", "From", HUB).asRequired(), Field.link("toId", "To", HUB).asRequired(),
                    Field.choice("state", "State", "OPEN", STATES.get("OPEN"), "CLOSED", STATES.get("CLOSED"), "ON_WAY", STATES.get("ON_WAY"), "HERE", STATES.get("HERE"), "EMPTY", STATES.get("EMPTY"), "LOST", STATES.get("LOST")).asReadOnly(),
                    Field.link("tripId", "Trip", HUB_TRIP).asReadOnly(), Field.text("seal", "Seal number").searchable().hiddenInList(), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-number").beforeSave(d -> made(d, numbers, companies, "BAG", "OPEN"))
                    .lockedWhen(r -> List.of("EMPTY", "LOST").contains(r.text("state")) ? Optional.of("This bag is finished.") : Optional.empty())
                    .beforeArchive(r -> { if (!r.is("state", "OPEN") || hubs.getObject().count(r.id()) > 0) throw Problem.conflict("Only an empty bag that did not leave can be archived."); })
                    .action(new Action("close", "Close the bag", BAG + ".edit", false, r -> r.is("state", "OPEN"), r -> hubs.getObject().close(r)))
                    .action(new Action("open", "Open again", BAG + ".edit", false, r -> r.is("state", "CLOSED"), r -> hubs.getObject().open(r)))
                    .action(new Action("missing", "The rest is missing", BAG + ".edit", true, r -> r.is("state", "ON_WAY") || r.is("state", "HERE"), r -> hubs.getObject().missing(r)));
        }

        @Bean
        RecordType deliveryHubTrip(Numbers numbers, Company.Current companies, ObjectProvider<Hubs> hubs) {
            return new RecordType(HUB_TRIP, "Trip between hubs", "Trips between hubs", "delivery.hub_trip", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("fromId", "From", HUB).asRequired(), Field.link("toId", "To", HUB).asRequired(), Field.of("date", "Day", Kind.DATE).startingWith("TODAY"),
                    Field.choice("state", "State", "PLANNED", "Planned", "ON_WAY", "On the way", "ARRIVED", "Arrived").asReadOnly(), Field.link("vehicleId", "Vehicle", VEHICLE), Field.text("carrier", "Who drives it").searchable(), moment("leftAt", "Left at"), moment("arrivedAt", "Arrived at"), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-date").beforeSave(d -> { d.setIfEmpty("date", companies.get().today()); made(d, numbers, companies, "LNH", "PLANNED"); })
                    .lockedWhen(r -> r.is("state", "ARRIVED") ? Optional.of("This trip has arrived.") : Optional.empty())
                    .beforeArchive(r -> { if (r.is("state", "ON_WAY")) throw Problem.conflict("This trip is on the way."); })
                    .action(new Action("leave", "Leave with all closed bags", HUB_TRIP + ".edit", true, r -> r.is("state", "PLANNED"), r -> hubs.getObject().leave(r)))
                    .action(new Action("arrive", "The vehicle has arrived", HUB_TRIP + ".edit", false, r -> r.is("state", "ON_WAY"), r -> hubs.getObject().arrived(r.id())));
        }

        private static void made(Draft d, Numbers numbers, Company.Current companies, String series, String state) {
            if (d.get("fromId") != null && d.get("fromId").equals(d.get("toId"))) d.problem("toId", "Choose another hub.");
            if (!d.isNew()) {
                for (var f : List.of("fromId", "toId")) if (!java.util.Objects.equals(d.get(f), d.before().get(f))) d.problem(f, "This cannot change any more. Make a new one.");
                return;
            }
            d.set("state", state);
            if (d.problems().isEmpty() && d.get("fromId") != null && d.get("toId") != null) d.set("number", numbers.next(series, companies.get().today()));
        }

        @Bean
        Report deliveryHubs(DSLContext db) {
            return new Report("delivery.hubs", "Parcels at hubs", "What lies at each hub now, what has been there for more than a day, and what is missing.", DeliveryTypes.REPORTS, List.of(), a -> {
                var sheet = sheet(text("Hub"), number("Parcels here"), number("To deliver from here"), number("Longer than a day"), number("On the way to it"), number("Missing, last seen here"));
                for (var r : db.fetch("""
                        SELECT h.id, h.name, count(p.id) FILTER (WHERE p.place = 'DEPOT'), count(p.id) FILTER (WHERE p.place = 'DEPOT' AND a.hub_id = h.id AND j.state IN ('NEW', 'PLANNED')), count(p.id) FILTER (WHERE p.place = 'DEPOT' AND p.since < now() - interval '24 hours'),
                               (SELECT count(*) FROM delivery.parcel m JOIN delivery.bag b ON b.id = m.bag_id WHERE m.place = 'MOVING' AND b.to_id = h.id), count(p.id) FILTER (WHERE p.place = 'LOST')
                          FROM delivery.hub h LEFT JOIN delivery.parcel p ON p.hub_id = h.id LEFT JOIN delivery.job j ON j.id = p.job_id LEFT JOIN delivery.area a ON a.id = j.area_id WHERE h.archived_at IS NULL GROUP BY h.id, h.name ORDER BY h.name"""))
                    sheet.row(0, "/r/" + HUB + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
                return sheet.done();
            });
        }
    }

    @RestController
    @RequestMapping("/api/delivery")
    static class Web {

        record Scanned(String code) {}
        record Done(boolean done) {}

        private final Hubs hubs;

        Web(Hubs hubs) { this.hubs = hubs; }

        @GetMapping("/hubs/{id}") HubView hub(@PathVariable UUID id) { return hubs.view(id); }
        @PostMapping("/hubs/{id}/scan") Said scan(@PathVariable UUID id, @RequestBody Scanned s) { return hubs.scan(id, s.code()); }
        @PostMapping("/hubs/{id}/take-out") Done takeOut(@PathVariable UUID id, @RequestBody Scanned s) { hubs.takeOut(id, s.code()); return new Done(true); }
        @GetMapping("/bags/{id}/parcels") List<Lying> parcels(@PathVariable UUID id) { return hubs.inBag(id); }
        @GetMapping("/hub-trips/{id}/bags") List<BagView> bags(@PathVariable UUID id) { return hubs.ofTrip(id); }
    }
}
