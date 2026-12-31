package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;
import static com.modulyard.garage.internal.Settings.blank;
import static com.modulyard.garage.internal.Settings.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.repairs.RepairDesk;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Tyres we keep for customers: where they stand, how deep they are, and the change between summer and winter. */
@Component
class Tyres {

    static final List<String> WHEELS = List.of("frontLeft", "frontRight", "rearLeft", "rearRight");
    static final Map<String, String> SEASONS = Map.of("SUMMER", "summer", "WINTER", "winter", "ALL", "all-season");
    static final String LEAST = "least(t.front_left, t.front_right, t.rear_left, t.rear_right)";

    /** @param place where the ones that come off the car go; @param job where the price of keeping them is added, or null */
    record Swap(String place, BigDecimal frontLeft, BigDecimal frontRight, BigDecimal rearLeft, BigDecimal rearRight, UUID job) {}
    record Asked(int asked, int without) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Letters letters;
    private final RepairDesk desk;
    private final Settings settings;

    Tyres(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Letters letters, RepairDesk desk, Settings settings) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.letters = letters;
        this.desk = desk;
        this.settings = settings;
    }

    String colour(BigDecimal depth) { var s = settings.get(); return depth == null ? null : Checks.colour(depth, s.tyreAmber(), s.tyreRed()); }

    void check(Draft d) {
        var today = companies.get().today();
        if (d.isNew()) d.set("number", numbers.next("TYR", today));
        d.setIfEmpty("state", "STORED");
        var id = d.isNew() ? null : d.before().id();
        boolean deeper = false;
        for (var w : WHEELS) {
            if (d.number(w) != null && (d.number(w).signum() < 0 || d.number(w).compareTo(new BigDecimal(30)) > 0)) d.problem(w, "Use millimetres, 0 to 30.");
            deeper |= !Objects.equals(d.get(w), d.isNew() ? null : d.before().get(w));
        }
        if (deeper) d.set("measuredOn", today);
        if (d.get("pieces") instanceof Integer n && (n < 1 || n > 12)) d.problem("pieces", "Use 1 to 12.");
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "Use 0 or more.");
        d.set("place", blank(d.text("place")));
        if (d.text("state").equals("STORED")) {
            d.setIfEmpty("storedOn", today);
            if (d.text("place") != null) {
                var other = db.fetchOne("SELECT number FROM garage.tyres WHERE state = 'STORED' AND archived_at IS NULL AND lower(place) = lower(?) AND id IS DISTINCT FROM ?::uuid", d.text("place"), id);
                if (other != null) d.problem("place", other.get(0) + " stands there.");
            }
        } else {
            d.set("place", null);
            d.set("storedOn", null);
            if (d.text("state").equals("ON_CAR") && d.link("deviceId") != null) {
                var other = db.fetchOne("SELECT number FROM garage.tyres WHERE state = 'ON_CAR' AND archived_at IS NULL AND device_id = ?::uuid AND id IS DISTINCT FROM ?::uuid", d.link("deviceId"), id);
                if (other != null) d.problem("state", other.get(0) + " is on this car. Change the tyres instead.");
            }
        }
    }
    /** These go on the car, and the ones on it come here. */
    void swap(Rec set, Swap s) {
        db.fetch("SELECT 1 FROM garage.tyres WHERE device_id = ?::uuid ORDER BY id FOR UPDATE", set.link("deviceId"));
        var tyres = records.getObject();
        set = tyres.get(TYRES, set.id());
        if (!set.is("state", "STORED")) throw Problem.conflict("These tyres are not here.");
        if (s.job() != null && db.fetchOne("SELECT 1 FROM repairs.job WHERE id = ?::uuid AND device_id = ?::uuid LIMIT 1", s.job(), set.link("deviceId")) == null) throw Problem.notFound();
        var off = db.fetchOne("SELECT id FROM garage.tyres WHERE device_id = ?::uuid AND state = 'ON_CAR' AND archived_at IS NULL", set.link("deviceId"));
        if (off != null) {
            // First off the car, then the other set on it: at no moment are two sets on one car, or two in one place.
            tyres.set(TYRES, off.get(0, UUID.class), with("state", "STORED", "storedOn", companies.get().today()), "came off the car");
        }
        tyres.set(TYRES, set.id(), with("state", "ON_CAR", "place", null, "storedOn", null), "on the car");
        if (off == null) return;
        // Through the usual rules, which look at the depths and at who stands on that place.
        var here = tyres.get(TYRES, off.get(0, UUID.class));
        var values = with("place", blank(s.place()));
        if (s.frontLeft() != null) values.put("frontLeft", s.frontLeft());
        if (s.frontRight() != null) values.put("frontRight", s.frontRight());
        if (s.rearLeft() != null) values.put("rearLeft", s.rearLeft());
        if (s.rearRight() != null) values.put("rearRight", s.rearRight());
        Actor.withModuleRights(() -> { tyres.change(TYRES, here.id(), here.version(), values); return null; });
        var other = tyres.get(TYRES, here.id());
        if (s.job() != null && other.number("price") != null && other.number("price").signum() > 0) desk.add(s.job(), List.of(new RepairDesk.Extra("Storing " + SEASONS.get(other.text("season")) + " tyres, " + other.text("number"), other.number("price"), null)), "The customer");
    }
    /** Asks everybody whose tyres of this season are here. Nobody is asked twice in three months. */
    Asked invite(String season) {
        if (season == null || !SEASONS.containsKey(season) || season.equals("ALL")) throw Problem.invalidField("season", "Choose summer or winter.");
        int asked = 0, without = 0;
        for (var r : db.fetch("SELECT t.id, t.device_id, t.number FROM garage.tyres t JOIN repairs.device d ON d.id = t.device_id AND d.archived_at IS NULL AND d.reminders WHERE t.season = ? AND t.state = 'STORED' AND t.archived_at IS NULL AND (t.asked_on IS NULL OR t.asked_on < ?::date - 90) ORDER BY t.number FOR UPDATE OF t", season, companies.get().today())) {
            if (letters.tyres(r.get(1, UUID.class), SEASONS.get(season), r.get(2, String.class))) {
                db.execute("UPDATE garage.tyres SET asked_on = ?::date WHERE id = ?::uuid", companies.get().today(), r.get(0));
                asked++;
            } else without++;
        }
        return new Asked(asked, without);
    }
}
