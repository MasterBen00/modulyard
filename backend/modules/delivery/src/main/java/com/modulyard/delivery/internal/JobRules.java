package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.JOB;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What must be true of a delivery job whenever it is saved, from any screen, file or the API, and its own steps in the office. */
@Component
class JobRules {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Settings settings;
    private final Areas areas;
    private final Numbers numbers;
    private final Company.Current companies;
    private final Access access;
    private final Merchants merchants;

    JobRules(DSLContext db, ObjectProvider<Records> records, Settings settings, Areas areas, Numbers numbers, Company.Current companies, Access access, Merchants merchants) {
        this.db = db;
        this.records = records;
        this.settings = settings;
        this.areas = areas;
        this.numbers = numbers;
        this.companies = companies;
        this.access = access;
        this.merchants = merchants;
    }

    private static boolean changed(Draft d, String field) { return d.isNew() || !Objects.equals(d.before().get(field), d.get(field)); }

    void check(Draft d) {
        var company = companies.get();
        d.setIfEmpty("kind", "DELIVER");
        for (var field : java.util.List.of("keepFrom", "keepTo")) if (d.number(field) != null && d.number(field).abs().intValue() >= 200) d.problem(field, "Enter a temperature in °C.");
        if (d.number("keepFrom") != null && d.number("keepTo") != null && d.number("keepTo").compareTo(d.number("keepFrom")) < 0) d.problem("keepTo", "This must not be below the other one.");
        d.setIfEmpty("date", company.today());
        d.setIfEmpty("parcels", 1);
        d.setIfEmpty("cashDue", BigDecimal.ZERO);
        d.setIfEmpty("proof", settings.get().proof());
        if (d.get("contactId") != null && changed(d, "contactId")) fromContact(d);
        for (var field : List.of("windowFrom", "windowTo")) if (d.get(field) != null && !Clock.isTime(d.text(field))) d.problem(field, "Enter a time such as 09:00.");
        if (Clock.isTime(d.text("windowFrom")) && Clock.isTime(d.text("windowTo")) && d.text("windowTo").compareTo(d.text("windowFrom")) <= 0) d.problem("windowTo", "This is not after the start.");
        if (d.get("parcels") instanceof Integer n && (n < 1 || n > 200)) d.problem("parcels", "Enter between 1 and 200.");
        for (var field : List.of("weight", "goodsValue", "charge", "cashDue")) if (d.number(field) != null && d.number(field).signum() < 0) d.problem(field, "This cannot be below zero.");
        if (d.number("cashDue").stripTrailingZeros().scale() > Company.decimals(company.currencyCode())) d.problem("cashDue", "Use at most " + Company.decimals(company.currencyCode()) + " decimals.");
        if ("TRANSFER".equals(d.text("kind")) && d.number("cashDue").signum() > 0) d.problem("cashDue", "Nobody pays for goods that move between your own places.");
        for (var field : List.of("address", "instructions", "goods")) if (d.text(field) != null && d.text(field).length() > 2000) d.problem(field, "Use at most 2,000 characters.");
        if (!d.isNew() && d.before().get("routeId") != null) {
            if (changed(d, "date")) d.problem("date", "It is on a route. Take it off the route first, then change the day.");
            if (d.before().is("state", "OUT")) for (var field : List.of("kind", "parcels")) if (changed(d, field)) d.problem(field, "The driver has it already, so this cannot change.");
        }
        place(d);
        if (!d.problems().isEmpty()) return;
        if (!d.isNew() && changed(d, "merchantId")) {
            if (db.fetchOne("SELECT 1 FROM delivery.payout_line WHERE job_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("merchantId", "This was settled with the merchant already.");
            if (!changed(d, "charge")) d.set("charge", null);
        }
        if (d.get("charge") == null && d.get("merchantId") != null) d.set("charge", merchants.charge(d.link("merchantId"), d.link("areaId"), d.number("weight")));
        if (d.get("charge") == null) d.set("charge", areas.charge(d.link("areaId"), d.number("weight"), d.number("goodsValue")).amount());
        if (!d.isNew() || d.get("address") == null || d.get("recipient") == null) return;
        d.set("number", numbers.next("DRP", d.date("date")));
    }

    private void fromContact(Draft d) {
        var c = Actor.withModuleRights(() -> records.getObject().lock(Contacts.CONTACT, d.link("contactId")));
        // Another person's name or address must not stay when the contact is changed.
        if (!d.isNew()) for (var field : List.of("recipient", "phone", "email", "address")) if (!changed(d, field)) d.set(field, null);
        d.setIfEmpty("recipient", c.text("name"));
        d.setIfEmpty("phone", c.text("phone"));
        d.setIfEmpty("email", c.text("email"));
        d.setIfEmpty("address", address(c));
    }

    /** The delivery address of a contact, or else its first one. Null when it has none. */
    static String address(Rec contact) {
        var all = contact.lines("addresses");
        return all.stream().filter(a -> "DELIVERY".equals(a.get("purpose"))).findFirst().or(() -> all.stream().findFirst())
                .map(a -> Stream.of("line1", "line2", "city", "upazila", "district", "division", "postcode").map(a::get).filter(Objects::nonNull).map(String::valueOf).distinct().collect(Collectors.joining(", "))).orElse(null);
    }

    /** Which area it is in, and where on the map. */
    private void place(Draft d) {
        range(d, "lat", 90);
        range(d, "lng", 180);
        if (d.get("address") == null) return;
        if (!d.isNew() && changed(d, "address")) {
            if (!changed(d, "lat") && !changed(d, "lng")) { d.set("lat", null); d.set("lng", null); }
            if (!changed(d, "areaId")) d.set("areaId", null);
            if (!changed(d, "charge")) d.set("charge", null);
        }
        if (d.get("areaId") == null) d.set("areaId", areas.match(d.text("address")));
        if ((d.get("lat") == null) != (d.get("lng") == null)) d.problem(d.get("lat") == null ? "lat" : "lng", "Enter both numbers of the place on the map, or neither.");
        else if (d.get("lat") == null) {
            var known = db.fetchOne("SELECT lat, lng FROM delivery.job WHERE md5(lower(address)) = md5(lower(?)) AND lat IS NOT NULL ORDER BY id DESC LIMIT 1", d.text("address"));
            if (known != null) { d.set("lat", known.get(0, BigDecimal.class)); d.set("lng", known.get(1, BigDecimal.class)); }
        }
    }

    static void range(Draft d, String field, int most) {
        var n = d.number(field);
        if (n == null) return;
        if (n.abs().compareTo(BigDecimal.valueOf(most)) > 0) d.problem(field, "Enter between -" + most + " and " + most + ".");
        else d.set(field, n.setScale(6, java.math.RoundingMode.HALF_UP));
    }

    void saved(Rec r) {
        var company = Actor.current().requireCompany();
        boolean fresh = db.execute("UPDATE delivery.job SET track_code = ? WHERE id = ?::uuid AND track_code IS NULL", Tokens.make(), r.id()) == 1;
        if (fresh) event(r.id(), null, "MADE", r.get("sourceNumber") == null ? "The job was added." : "The job was added for " + r.text("sourceNumber") + ".", Instant.now());
        int wanted = (Integer) r.get("parcels"), have = db.fetchSingle("SELECT count(*)::integer FROM delivery.parcel WHERE job_id = ?::uuid", r.id()).get(0, Integer.class);
        // Goods to collect are still with the customer.
        var place = r.is("kind", "COLLECT") ? "CUSTOMER" : "DEPOT";
        for (int i = have + 1; i <= wanted; i++) db.execute("INSERT INTO delivery.parcel (company_id, job_id, position, code, place) VALUES (?::uuid, ?::uuid, ?, ?, ?)", company, r.id(), i, r.text("number") + "-" + i, place);
        if (have > wanted) db.execute("DELETE FROM delivery.parcel WHERE job_id = ?::uuid AND position > ?", r.id(), wanted);
        if (r.is("state", "NEW") && ((Integer) r.get("tries")) == 0) db.execute("UPDATE delivery.parcel SET place = ? WHERE job_id = ?::uuid AND place NOT IN (?, 'DRIVER', 'COURIER', 'MOVING', 'LOST')", place, r.id(), place);
    }

    static Optional<String> locked(Rec r) {
        return Optional.ofNullable(switch (r.text("state")) {
            case "DONE" -> "This was delivered, so it can no longer be changed.";
            case "RETURNED" -> "This went back to the sender, so it can no longer be changed.";
            case "CANCELLED" -> "This job was cancelled. Make a new one instead.";
            default -> null;
        });
    }

    void archive(Rec r) {
        if (r.get("routeId") != null) throw Problem.conflict("It is on a route. Take it off the route first.");
        if (r.is("state", "OUT")) throw Problem.conflict("A courier has the parcel. Say how that ended first.");
        if (withDriver(r.id()) != null) throw Problem.conflict("The parcel is still with " + withDriver(r.id()) + ".");
    }

    /** The name of the driver who has parcels of this job, or null. */
    String withDriver(UUID job) {
        var row = db.fetchOne("SELECT d.name FROM delivery.parcel p JOIN delivery.driver d ON d.id = p.driver_id WHERE p.job_id = ?::uuid LIMIT 1", job);
        return row == null ? null : row.get(0, String.class);
    }

    /** A parcel between two hubs, in a closed bag or missing cannot leave with anybody. */
    void canLeave(UUID job) {
        var row = db.fetchOne("""
                SELECT p.place, p.code, h.name, b.number FROM delivery.parcel p LEFT JOIN delivery.bag b ON b.id = p.bag_id LEFT JOIN delivery.hub h ON h.id = b.to_id
                 WHERE p.job_id = ?::uuid AND (p.place IN ('MOVING', 'LOST') OR b.state IN ('OPEN', 'CLOSED')) ORDER BY p.position LIMIT 1""", job);
        if (row == null) return;
        throw Problem.conflict(switch (row.get(0, String.class)) {
            case "LOST" -> "Parcel " + row.get(1) + " is missing. Scan it at a hub when it is found.";
            case "MOVING" -> "Parcel " + row.get(1) + " is still on the way to " + row.get(2) + ".";
            default -> "Parcel " + row.get(1) + " is in bag " + row.get(3) + " for " + row.get(2) + ". Take it out first.";
        });
    }

    /** The customer reads this out at the door. Drivers must not see it, so it is no field of the record. */
    String doorCode(UUID job) { return db.fetchSingle("SELECT door_code FROM delivery.job WHERE id = ?::uuid", job).get(0, String.class); }

    void event(UUID job, UUID route, String kind, String text, Instant at) {
        db.execute("INSERT INTO delivery.event (company_id, job_id, route_id, kind, text, at, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?::timestamptz, ?::uuid)", Actor.current().requireCompany(), job, route, kind, text, Clock.utc(at), Actor.current().userId());
    }

    // ---- steps in the office. Each comes with the job locked.

    void cancel(Rec r) {
        access.edit(JOB, r);
        cancel(r, "The job was cancelled.");
    }

    void cancel(Rec r, String why) {
        if (r.is("state", "OUT") && r.get("courierId") != null) throw Problem.conflict(r.labels().get("courierId") + " has the parcel. Say how that ended first.");
        if (r.is("state", "OUT")) throw Problem.conflict("The driver is on the way with it. Take it off the route first.");
        var holder = withDriver(r.id());
        if (holder != null) throw Problem.conflict("The parcel is still with " + holder + ". Say when it is back at the depot first.");
        db.execute("UPDATE delivery.stop SET state = 'REMOVED' WHERE job_id = ?::uuid AND state IN ('OPEN', 'ARRIVED')", r.id());
        free(r.id(), "CANCELLED", "cancelled", Map.of());
        event(r.id(), r.link("routeId"), "CANCELLED", why, Instant.now());
    }

    /** Off every route. Whoever does this looks after it from now on, so the driver no longer sees it. */
    void free(UUID job, String state, String action, Map<String, Object> more) {
        var values = new HashMap<String, Object>(more);
        values.put("state", state);
        values.put("driverId", null);
        values.put("routeId", null);
        values.put("ownerId", Actor.current().userId());
        records.getObject().set(JOB, job, values, action);
    }

    void again(Rec r) {
        access.edit(JOB, r);
        var today = companies.get().today();
        free(r.id(), "NEW", "to try again", r.date("date").isBefore(today) ? Map.of("date", today) : Map.of());
        event(r.id(), null, "AGAIN", "It will be tried again.", Instant.now());
    }

    void back(Rec r) {
        access.edit(JOB, r);
        var holder = withDriver(r.id());
        if (holder == null) throw Problem.conflict("The parcel is not with a driver.");
        db.execute("UPDATE delivery.parcel SET place = 'DEPOT', driver_id = NULL WHERE job_id = ?::uuid AND place = 'DRIVER'", r.id());
        records.getObject().set(JOB, r.id(), Map.of(), "back at the depot");
        event(r.id(), null, "DEPOT", holder + " gave the parcel back at the depot.", Instant.now());
    }

    void giveBack(Rec r) {
        access.edit(JOB, r);
        var holder = withDriver(r.id());
        if (holder != null) throw Problem.conflict("The parcel is still with " + holder + ". Say when it is back at the depot first.");
        free(r.id(), "RETURNED", "returned", Map.of());
        event(r.id(), null, "RETURNED", "It went back to the sender.", Instant.now());
    }
}
