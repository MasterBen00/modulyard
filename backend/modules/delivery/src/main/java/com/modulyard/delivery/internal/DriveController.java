package com.modulyard.delivery.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The phone of a driver. Everything here is only about the person who signed in. */
@RestController
@RequestMapping("/api/delivery/drive")
class DriveController {

    record Me(UUID id, String name, boolean shareLocation) {}
    /** @param codeCheck lets the phone check the code of the customer without a connection, and is not the code itself */
    record DriveStop(Views.StopView stop, String phone, String goods, String instructions, String proof, String codeCheck, List<String> barcodes, BigDecimal cashCollected, String failedBecause) {}
    /** @param checkPoints what to look at before leaving, empty when nothing is asked */
    record DriveRoute(UUID id, String number, LocalDate date, String state, String startTime, String vehicle, Instant acceptedAt, Instant startedAt, Instant end, BigDecimal km, List<String> warnings, List<DriveStop> stops, List<String> checkPoints, boolean checked, boolean cold) {}
    record Reason(UUID id, String name) {}
    /** @param me null when this person is not a driver */
    record Drive(Me me, LocalDate today, String company, String currency, List<DriveRoute> routes, List<Reason> reasons, Cash.Purse purse, List<Cash.Entry> cash, int locationDays) {}
    record Spots(UUID route, List<DriverWork.Spot> spots) {}
    record Kept(int kept) {}
    record Share(boolean on) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Planning planning;
    private final DriverWork work;
    private final Cash cash;
    private final Settings settings;
    private final Company.Current companies;

    DriveController(DSLContext db, TransactionTemplate transaction, Planning planning, DriverWork work, Cash cash, Settings settings, Company.Current companies) {
        this.db = db;
        this.transaction = transaction;
        this.planning = planning;
        this.work = work;
        this.cash = cash;
        this.settings = settings;
        this.companies = companies;
    }

    private Me me() {
        Actor.current().require(DeliveryTypes.DRIVE);
        var row = db.fetchOne("SELECT id, name, share_location FROM delivery.driver WHERE user_id = ?::uuid AND archived_at IS NULL", Actor.current().userId());
        return row == null ? null : new Me(row.get(0, UUID.class), row.get(1, String.class), row.get(2, Boolean.class));
    }

    private DriverWork.Driver driver() {
        var me = transaction.execute(t -> me());
        if (me == null) throw Problem.notAllowed("You are not set up as a driver. Ask the office to choose you under Delivery, Drivers.");
        return new DriverWork.Driver(me.id(), me.name(), false);
    }

    static String codeCheck(UUID job, String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((job + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @GetMapping
    Drive drive() {
        return transaction.execute(t -> {
            var me = me();
            var company = companies.get();
            var s = settings.get();
            if (me == null) return new Drive(null, company.today(), company.name(), company.currencyCode(), List.of(), List.of(), null, List.of(), s.locationDays());
            var routes = planning.routesOf(me.id(), company.today()).stream().map(r -> route(planning.plan(r, planning.stops(r.id()), s, company.timeZone()))).toList();
            var reasons = db.resultQuery("SELECT id, name FROM delivery.reason WHERE archived_at IS NULL ORDER BY name, id").fetch(r -> new Reason(r.get(0, UUID.class), r.get(1, String.class)));
            return new Drive(me, company.today(), company.name(), company.currencyCode(), routes, reasons, cash.of(me.id()), cash.entries(me.id(), 50), s.locationDays());
        });
    }

    private DriveRoute route(Planning.Plan plan) {
        var view = Views.route(plan);
        var more = new HashMap<UUID, DriveStop>();
        for (var r : db.fetch("""
                SELECT s.id, j.phone, j.goods, concat_ws(E'\\n', CASE WHEN j.keep_from IS NOT NULL OR j.keep_to IS NOT NULL THEN concat_ws(' ', 'Keep it', 'at ' || trim_scale(j.keep_from) || ' °C or warmer', 'at ' || trim_scale(j.keep_to) || ' °C or colder') END, nullif(array_to_string(j.handling, ', '), ''), j.instructions, 'From the customer: ' || j.customer_note), j.proof, j.door_code, (SELECT array_agg(p.code ORDER BY p.position) FROM delivery.parcel p WHERE p.job_id = j.id), j.cash_collected, j.failed_because, j.id
                  FROM delivery.stop s JOIN delivery.job j ON j.id = s.job_id WHERE s.route_id = ?::uuid AND s.state <> 'REMOVED'""", view.id()))
            more.put(r.get(0, UUID.class), new DriveStop(null, r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), codeCheck(r.get(9, UUID.class), r.get(5, String.class)), List.of(r.get(6, String[].class)), r.get(7, BigDecimal.class), r.get(8, String.class)));
        return new DriveRoute(view.id(), view.number(), view.date(), view.state(), view.startTime(), view.vehicle(), view.acceptedAt(), view.startedAt(), view.end(), view.km(), view.warnings(), view.stops().stream().map(x -> {
            var m = more.get(x.id());
            return new DriveStop(x, m.phone(), m.goods(), m.instructions(), m.proof(), m.codeCheck(), m.barcodes(), m.cashCollected(), m.failedBecause());
        }).toList(), plan.route().vehicle() == null ? List.of() : settings.get().checkPoints(),
                db.fetchOne("SELECT 1 FROM delivery.vehicle_check WHERE route_id = ?::uuid AND vehicle_id = ?::uuid LIMIT 1", view.id(), plan.route().vehicle()) != null,
                db.fetchOne("SELECT 1 FROM delivery.stop s JOIN delivery.job j ON j.id = s.job_id WHERE s.route_id = ?::uuid AND s.state <> 'REMOVED' AND (j.keep_from IS NOT NULL OR j.keep_to IS NOT NULL) LIMIT 1", view.id()) != null);
    }

    @PostMapping("/act")
    DriverWork.Answer act(@RequestBody DriverWork.Act act) { return work.act(driver(), act); }

    @PostMapping("/spots")
    Kept spots(@RequestBody Spots spots) { return new Kept(work.spots(driver(), spots.route(), spots.spots())); }

    /** Only the driver decides this, and can stop at any time. */
    @PutMapping("/share")
    void share(@RequestBody Share share) {
        var me = driver();
        transaction.executeWithoutResult(t -> db.execute("UPDATE delivery.driver SET share_location = ?, version = version + 1, updated_at = now() WHERE id = ?::uuid", share.on(), me.id()));
    }
}
