package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;
import static com.modulyard.risk.internal.Duties.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small company that looks after its papers, its fire safety and its worst risks. The licences and rules are invented. */
@Component
class SampleRisk implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Inspections inspections;
    private final Cases cases;

    SampleRisk(Records records, DSLContext db, Company.Current companies, Inspections inspections, Cases cases) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.inspections = inspections;
        this.cases = cases;
    }

    @Override public int order() { return 101; }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM risk.requirement LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        var today = companies.get().today();
        var me = Actor.current().userId();

        var fire = records.create(REQUIREMENT, with("name", "Keep the building safe in a fire", "source", "LAW", "reference", "Example, section 4", "detail", "Exits are free, extinguishers are checked, and people know where to go.", "assigneeId", me, "state", "PARTLY", "stateNote", "The back door was blocked twice this year.", "reviewOn", today.plusMonths(5)));
        var data = records.create(REQUIREMENT, with("name", "Keep customer data private", "source", wholesale ? "BUYER" : "COMPANY", "detail", "Only people who need it see it, and it is never sent by open email.", "assigneeId", me, "state", "MET", "stateNote", "Roles were checked last month.", "reviewOn", today.plusMonths(2)));
        records.create(REQUIREMENT, with("name", "Know the working hours of everyone", "source", "LAW", "reference", "Example, section 11", "assigneeId", me));

        var steps = List.of(Map.of("text", "Collect last year's papers", "done", true), Map.of("text", "Fill in the form", "done", false), Map.of("text", "Pay the fee and keep the receipt", "done", false));
        records.create(LICENCE, with("name", "Trade licence", "kind", "LICENCE", "number", "TL-20714", "validFrom", today.minusMonths(11), "validUntil", today.plusDays(24), "assigneeId", me, "steps", steps));
        records.create(LICENCE, with("name", wholesale ? "Warehouse fire insurance" : "Studio insurance", "kind", "INSURANCE", "number", "POL-88-1032", "validFrom", today.minusMonths(4), "validUntil", today.plusMonths(8), "assigneeId", me, "requirementId", fire));
        records.create(LICENCE, with("name", "First aid certificate", "kind", "CERTIFICATE", "validFrom", today.minusYears(2), "validUntil", today.minusDays(12), "assigneeId", me));

        var walk = records.create(CHECKLIST, with("name", "Fire safety walk", "about", "Ten minutes through every room.", "lines", List.of(
                with("section", "Exits", "text", "Every exit is free and opens from inside", "critical", true, "photo", false), with("section", "Exits", "text", "The signs are lit"),
                with("section", "Extinguishers", "text", "The pressure of the extinguisher at the door", "kind", "NUMBER", "unit", "bar", "lowest", 10, "highest", 15, "critical", true), with("section", "Extinguishers", "text", "The last service was within a year"),
                with("section", "Rooms", "text", "No boxes stand against heaters"), with("section", "Rooms", "text", "Anything else you saw", "kind", "TEXT"))));
        var control = records.create(CONTROL, with("name", "Monthly fire safety walk", "kind", "DETECT", "works", "WELL", "assigneeId", me, "detail", "Someone walks through every room with a checklist and has things put right the same day."));
        var backup = records.create(CONTROL, with("name", "Backup every night, and a test once a quarter", "kind", "REPAIR", "works", "PARTLY", "assigneeId", me));

        var walked = records.create(INSPECTION, with("checklistId", walk, "place", wholesale ? "Warehouse" : "Studio", "dueOn", today.minusDays(6)));
        var bad = java.util.Set.of(1, 5);
        var given = db.fetch("SELECT id, position, kind FROM risk.inspection_answer WHERE inspection_id = ?::uuid ORDER BY position", walked);
        int first = given.getFirst().get(1, Integer.class);
        inspections.answer(records.lock(INSPECTION, walked), given.map(a -> {
            int at = a.get(1, Integer.class) - first + 1;
            return new Inspections.Given(a.get(0, UUID.class), a.get(2).equals("CHECK") ? bad.contains(at) ? "BAD" : "GOOD" : null, a.get(2).equals("NUMBER") ? new java.math.BigDecimal("12.5") : null,
                    at == 1 ? "Two pallets stood in front of the back door." : a.get(2).equals("TEXT") ? "The lamp in the corridor flickers." : null, null);
        }));
        inspections.finish(walked, null);
        records.create(ACTION, with("title", "Paint a line that keeps the back door free", "kind", "PREVENT", "priority", "HIGH", "assigneeId", me, "dueOn", today.minusDays(1), "inspectionId", walked));

        records.create(DUTY, with("name", "Fire safety walk", "assigneeId", me, "every", 1, "everyUnit", "MONTH", "startOn", today.plusDays(4), "daysBefore", 5, "checklistId", walk, "requirementId", fire, "controlId", control));
        records.create(DUTY, with("name", "Test whether a backup can be put back", "assigneeId", me, "every", 3, "everyUnit", "MONTH", "startOn", today, "proofNeeded", true, "requirementId", data, "controlId", backup, "instructions", "Put one backup back on a spare computer and add a picture of the result."));

        var slip = records.create(INCIDENT, with("title", wholesale ? "Slipped on a wet floor" : "Cut by the paper knife", "kind", "ACCIDENT", "severity", "MEDIUM", "happenedAt", OffsetDateTime.now().minusDays(20), "place", wholesale ? "Loading bay" : "Print room", "detail", "It happened at the end of the shift.",
                "doneAtOnce", "First aid, and the place was closed for the day.", "people", List.of(with("name", "A colleague", "relation", "STAFF", "injury", wholesale ? "Bruised knee" : "Small cut", "treatment", "FIRST_AID", "daysAway", 1))));
        records.act(INCIDENT, slip, "take");
        var now = records.get(INCIDENT, slip);
        records.change(INCIDENT, slip, now.version(), with("whys", List.of(Map.of("text", wholesale ? "The floor was wet after the rain" : "The guard of the knife was open"), Map.of("text", wholesale ? "The mat was taken away for cleaning" : "It is quicker to work without it")), "causeKind", "WAY_OF_WORKING", "cause", wholesale ? "Nobody looks after the mat when it is cleaned." : "Nobody checks the guard before the work starts."));
        var fix = records.create(ACTION, with("title", wholesale ? "Buy a second mat" : "Check the guard every morning", "assigneeId", me, "dueOn", today.plusDays(3), "incidentId", slip));
        cases.finish(records.lock(ACTION, fix), wholesale ? "A second mat lies ready next to the door." : "It is the first line of the morning list.", null);
        records.create(INCIDENT, with("title", wholesale ? "A box almost fell from the top shelf" : "A cable lay across the corridor", "kind", "NEAR_MISS", "severity", "SMALL", "happenedAt", OffsetDateTime.now().minusDays(2), "place", wholesale ? "Aisle 3" : "Corridor"));

        risk("Fire in the building", "SAFETY", 3, 5, 2, 4, me, List.of(control), today);
        risk("Files are lost or stolen", "TECHNOLOGY", 4, 4, 2, 4, me, List.of(backup), today);
        risk("The largest customer leaves", "MARKET", 3, 4, 3, 4, me, List.of(), today);
        risk(wholesale ? "A supplier delivers weeks late" : "A key person is ill for a long time", wholesale ? "OPERATIONS" : "PEOPLE", 3, 3, 3, 3, me, List.of(), today);

        var audit = records.create(AUDIT, with("name", "Safety, first half of the year", "startsOn", today, "endsOn", today.plusDays(5), "assigneeId", me, "checklistId", walk, "scope", "How we look after exits, extinguishers and first aid."));
        records.act(AUDIT, audit, "start");
        records.create(FINDING, with("title", "The first aid certificate ended", "auditId", audit, "kind", "MAJOR", "detail", "It ended some days ago and nobody has a place in a course yet."));
        records.create(FINDING, with("title", "People report near misses", "auditId", audit, "kind", "GOOD"));
    }

    private void risk(String name, String category, int chance, int effect, int chanceNow, int effectNow, UUID me, List<UUID> controls, LocalDate today) {
        records.create(RISK, with("name", name, "category", category, "chance", chance, "effect", effect, "chanceNow", chanceNow, "effectNow", effectNow, "assigneeId", me, "controls", controls.stream().map(c -> Map.of("controlId", c)).toList(), "reviewOn", today.plusMonths(4)));
    }
}
