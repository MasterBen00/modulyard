package com.modulyard.repairs.internal;

import static com.modulyard.repairs.Repairs.*;
import static com.modulyard.repairs.internal.Bench.with;

import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Kinds of things with what is checked, and a price list to begin with. The prices are zero, because only the shop knows them. */
@Component
class Starter {

    /** @param plate a number plate; @param checks what is looked at, "after:" first for things that are only tested at the end */
    private record Kind(String name, String numberName, boolean plate, String meter, boolean code, Integer months, Integer distance, List<String> things, List<String> checks, List<String> faults) {}

    private static final List<Kind> KINDS = List.of(
            new Kind("Phone", "IMEI or serial number", false, "NONE", true, null, null, List.of("Charger", "Case", "SIM card", "Memory card"), List.of("Screen", "Touch", "Back and frame", "Cameras", "Speaker and microphone", "Buttons", "Charging", "Signs of water", "after:Calls", "after:Wi-Fi"), List.of("New screen", "New battery", "New charging socket", "Water damage, cleaning", "New camera", "Find the fault")),
            new Kind("Computer", "Serial number", false, "NONE", true, null, null, List.of("Charger", "Bag", "Mouse"), List.of("Screen", "Keyboard", "Touchpad", "Hinges and case", "Sockets", "Charging", "Fan noise", "after:Starts and shuts down", "after:Wi-Fi"), List.of("New battery", "New keyboard", "New screen", "Bigger or new drive", "Cleaning and new heat paste", "Install the system again", "Find the fault")),
            new Kind("Bicycle", "Frame number", false, "DISTANCE", false, 12, null, List.of("Lock", "Lights", "Bag"), List.of("Frame", "Wheels", "Tyres", "Brakes", "Gears", "Chain", "Lights", "after:Test ride"), List.of("Service", "New inner tube", "New chain", "Set the brakes", "Set the gears", "True a wheel")),
            new Kind("Car", "Vehicle identification number", true, "DISTANCE", false, 12, 15000, List.of("Key", "Service book"), List.of("Body and paint", "Glass", "Tyres", "Lights", "Brakes", "Fluids", "Warning lights", "after:Test drive"), List.of("Service", "Oil and filter", "New brake pads", "Change the tyres", "New battery", "Read the fault memory", "Air conditioning service")),
            new Kind("Household appliance", "Serial number", false, "NONE", false, null, null, List.of("Power cable", "Manual"), List.of("Case", "Cable and plug", "Switches", "Door and seals", "after:Safety test", "after:Full run"), List.of("Find the fault", "New pump", "New heater", "New seal", "Safety test")));

    private final DSLContext db;
    private final Records records;

    Starter(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    UUID kind(String name) { return db.fetchSingle("SELECT id FROM repairs.kind WHERE lower(name) = lower(?) AND archived_at IS NULL LIMIT 1", name).get(0, UUID.class); }

    /** @return how many things are new. What is there already stays as it is */
    int add() {
        int n = 0, place = 0;
        for (var k : KINDS) {
            place++;
            if (db.fetchOne("SELECT 1 FROM repairs.kind WHERE lower(name) = lower(?) AND archived_at IS NULL LIMIT 1", k.name()) != null) continue;
            List<Map<String, Object>> checks = k.checks().stream().map(c -> c.startsWith("after:") ? with("text", c.substring(6), "moment", "OUT") : with("text", c, "moment", "BOTH")).toList();
            var id = records.create(KIND, with("name", k.name(), "numberName", k.numberName(), "plate", k.plate(), "meter", k.meter(), "asksCode", k.code(), "serviceMonths", k.months(), "serviceMeter", k.distance(), "things", k.things(), "place", place, "open", true, "checks", checks));
            n++;
            int f = 0;
            for (var fault : k.faults()) {
                // Hidden from customers until somebody sets a price.
                records.create(FAULT, with("name", fault, "kindId", id, "price", 0, "open", false, "place", ++f));
                n++;
            }
        }
        return n;
    }
}
