package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;
import static com.modulyard.garage.internal.Settings.with;

import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Two lifts and a sheet to check a car with. The limits are common ones; each workshop sets its own. */
@Component
class Starter {

    // Part of the car, what, unit, soon from, now from.
    private static final String[][] LINES = {
        {"Tyres", "Tyre front left", "mm", "3", "1.6"}, {"Tyres", "Tyre front right", "mm", "3", "1.6"}, {"Tyres", "Tyre rear left", "mm", "3", "1.6"}, {"Tyres", "Tyre rear right", "mm", "3", "1.6"},
        {"Brakes", "Brake pads in front", "mm", "4", "2"}, {"Brakes", "Brake pads behind", "mm", "4", "2"}, {"Brakes", "Brake discs", null, null, null}, {"Brakes", "Water in the brake fluid", "%", "2", "3"}, {"Brakes", "Hand brake", null, null, null},
        {"Under the car", "Shock absorbers and springs", null, null, null}, {"Under the car", "Steering and joints", null, null, null}, {"Under the car", "Exhaust", null, null, null}, {"Under the car", "Oil or water under the car", null, null, null},
        {"Under the bonnet", "Battery, health", "%", "70", "50"}, {"Under the bonnet", "Oil", null, null, null}, {"Under the bonnet", "Coolant", null, null, null}, {"Under the bonnet", "Belts", null, null, null}, {"Under the bonnet", "Air filter", null, null, null},
        {"Around the car", "Lights", null, null, null}, {"Around the car", "Wipers", null, null, null}, {"Around the car", "Windscreen", null, null, null}, {"Around the car", "Warning lights", null, null, null}, {"Around the car", "Warning triangle and first-aid kit", null, null, null}};

    private final DSLContext db;
    private final Records records;

    Starter(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    /** @return how many things are new */
    int add() {
        int n = 0;
        if (db.fetchOne("SELECT 1 FROM garage.bay WHERE archived_at IS NULL LIMIT 1") == null) {
            Object[][] bays = {{"Lift 1", "LIFT", true}, {"Lift 2", "LIFT", true}, {"Tyres", "TYRES", false}};
            for (var b : bays) records.create(BAY, with("name", b[0], "kind", b[1], "online", b[2], "place", ++n));
        }
        if (db.fetchOne("SELECT 1 FROM garage.sheet WHERE archived_at IS NULL LIMIT 1") == null) {
            var lines = new ArrayList<Map<String, Object>>();
            for (var l : LINES) lines.add(with("area", l[0], "text", l[1], "unit", l[2], "amber", l[3] == null ? null : new BigDecimal(l[3]), "red", l[4] == null ? null : new BigDecimal(l[4])));
            records.create(SHEET, with("name", "Check at every visit", "usual", true, "lines", List.copyOf(lines)));
            n++;
        }
        return n;
    }
}
