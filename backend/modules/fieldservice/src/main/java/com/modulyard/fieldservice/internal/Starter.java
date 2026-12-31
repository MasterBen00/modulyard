package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.FieldService.KIND;
import static com.modulyard.fieldservice.internal.Visits.with;

import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Usual kinds of visits with their checklists. The prices are zero, because only the company knows them. */
@Component
class Starter {

    /** @param checks "!" first when it must be answered */
    private record Kind(String name, int minutes, List<String> skills, String about, List<String> checks) {}

    private static final List<Kind> KINDS = List.of(
            new Kind("Find and repair a fault", 90, List.of(), "We look for the fault and repair it when we can.", List.of("!Fault found", "!Works again", "Place left clean")),
            new Kind("Heating service", 75, List.of("Heating"), "The yearly service of your heating.", List.of("!Burner cleaned", "!Pressure", "!Exhaust gas measured", "Filter", "Safety valve", "!No leaks", "Settings explained")),
            new Kind("Air conditioning service", 60, List.of("Cooling"), "Cleaning and check of your air conditioning.", List.of("!Filters cleaned", "!Drain is free", "Cooling pressure", "Fan noise", "!Cools to the set temperature")),
            new Kind("Installation", 240, List.of(), "We bring it, connect it and show you how it works.", List.of("!Fixed and level", "!Connected", "!Tested", "Packaging taken away", "!Explained to the customer")),
            new Kind("Electrical safety check", 90, List.of("Electricity"), "A check of your electrical installation, with a report.", List.of("!Main switch", "!Protection against shock", "!Earth", "Sockets", "Cables", "!Labels in the board")),
            new Kind("Plumbing", 60, List.of("Plumbing"), "Leaks, blocked drains, taps and toilets.", List.of("!Water is off and on again", "!No leaks", "Place left dry")),
            new Kind("Cleaning", 120, List.of(), "Homes, offices and stairs.", List.of("Floors", "Kitchen", "Bathrooms", "Windows", "Rubbish taken away", "!Doors and windows closed")),
            new Kind("Look at it and work out a price", 45, List.of(), "We come, measure, and send you a price.", List.of("!Measured", "Photos taken")));

    private final DSLContext db;
    private final Records records;

    Starter(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    UUID kind(String name) { return db.fetchSingle("SELECT id FROM fieldservice.kind WHERE lower(name) = lower(?) AND archived_at IS NULL LIMIT 1", name).get(0, UUID.class); }

    /** @return how many are new. What is there already stays as it is */
    int add() {
        int n = 0, place = 0;
        for (var k : KINDS) {
            place++;
            if (db.fetchOne("SELECT 1 FROM fieldservice.kind WHERE lower(name) = lower(?) AND archived_at IS NULL LIMIT 1", k.name()) != null) continue;
            List<Map<String, Object>> checks = k.checks().stream().map(c -> c.startsWith("!") ? with("text", c.substring(1), "must", true) : with("text", c, "must", false)).toList();
            records.create(KIND, with("name", k.name(), "minutes", k.minutes(), "skills", k.skills(), "about", k.about(), "price", 0, "open", true, "place", place, "checks", checks));
            n++;
        }
        return n;
    }
}
