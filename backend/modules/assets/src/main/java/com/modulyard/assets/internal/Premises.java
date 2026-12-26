package com.modulyard.assets.internal;

import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.assets.Assets;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Buildings the company uses itself, with their rooms, meters and the checks that come back. Leasing to others is another module. */
@Configuration
class Premises {

    static final String PREMISES = "assets.premises", ROOM = "assets.room", UTILITY = "assets.utility", READING = "assets.utility_reading", DUTY = "assets.duty", CHECK = "assets.building_check";
    static final List<String> ALL = List.of(PREMISES, ROOM, UTILITY, READING, DUTY, CHECK);

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final ObjectProvider<People> people;

    Premises(DSLContext db, ObjectProvider<Records> records, Company.Current companies, ObjectProvider<People> people) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.people = people;
    }

    private static Field name(String title) { return Field.text("name", title).asRequired().searchable(); }
    private static Field building() { return Field.link("premisesId", "Building", PREMISES).asRequired(); }
    private static Field whole(String key, String title) { return Field.of(key, title, Kind.WHOLE_NUMBER); }
    private static Field note() { return Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(); }

    private static void above(Draft d, String field, int least, int most) {
        if (d.get(field) instanceof Integer n && (n < least || n > most)) d.problem(field, "Enter " + least + " to " + most + ".");
    }

    private static void positive(Draft d, String field, boolean zero) {
        var n = d.number(field);
        if (n != null && (n.signum() < 0 || !zero && n.signum() == 0)) d.problem(field, zero ? "This cannot be below zero." : "Enter more than zero.");
    }

    @Bean
    RecordType ownPremises() {
        return new RecordType(PREMISES, "Our building", "Our buildings", "assets.premises", "name", name("Name"), Field.of("address", "Address", Kind.LONG_TEXT), Field.choice("held", "Ours or rented", "OWNED", "We own it", "RENTED", "We rent it").startingWith("RENTED").asRequired(),
                Field.of("rentUntil", "Rented until", Kind.DATE), whole("tellDays", "Remind so many days before that").hiddenInList(), Field.of("area", "Floor area in m²", Kind.DECIMAL), Field.link("placeId", "Place in the asset list", Assets.PLACE).hiddenInList(),
                Field.link("assetId", "Asset for breakdowns", Assets.ASSET).hiddenInList(), note())
                .beforeSave(d -> {
                    if (!"RENTED".equals(d.text("held"))) d.set("rentUntil", null);
                    above(d, "tellDays", 1, 1000);
                    positive(d, "area", false);
                });
    }

    @Bean
    RecordType ownRoom() {
        return new RecordType(ROOM, "Room", "Rooms", "assets.room", "name", name("Name or number"), building(), Field.text("floor", "Floor"),
                Field.choice("kind", "Used as", "OFFICE", "Office", "MEETING", "Meeting room", "STORE", "Store", "WORKSHOP", "Workshop", "SALES", "Shop", "COMMON", "For everyone", "PARKING", "Parking", "OTHER", "Other").startingWith("OFFICE").asRequired(),
                Field.of("area", "Area in m²", Kind.DECIMAL), whole("seats", "Work places"), whole("used", "Of them in use"), Field.link("departmentId", "Department", "organisation.department"), note())
                .beforeSave(d -> {
                    positive(d, "area", false);
                    above(d, "seats", 0, 100_000);
                    above(d, "used", 0, 100_000);
                    if (d.get("used") instanceof Integer used && used > (d.get("seats") instanceof Integer seats ? seats : 0)) d.problem("used", "This is more than there are.");
                });
    }

    @Bean
    RecordType ownUtility() {
        return new RecordType(UTILITY, "Building meter", "Building meters", "assets.utility", "name", name("Name, such as Main electricity"), building(), Field.choice("kind", "Measures", "ELECTRICITY", "Electricity", "GAS", "Gas", "WATER", "Water", "HEAT", "Heat", "OTHER", "Something else").asRequired(),
                Field.text("number", "Number on the meter").searchable(), Field.text("unit", "Unit, such as kWh or m³").asRequired(), Field.of("price", "Price of one unit", Kind.DECIMAL), whole("warnAbove", "Warn when a day uses so many % more than usual").hiddenInList())
                .beforeSave(d -> { positive(d, "price", true); above(d, "warnAbove", 1, 1000); });
    }

    @Bean
    RecordType ownReading() {
        return new RecordType(READING, "Meter reading", "Meter readings", "assets.utility_reading", "name", Field.text("name", "Name").asReadOnly().hiddenInList(), Field.link("utilityId", "Meter", UTILITY).asRequired(), Field.of("date", "Read on", Kind.DATE).startingWith("TODAY").asRequired(),
                Field.of("value", "It shows", Kind.DECIMAL).asRequired(), Field.of("restarted", "The meter is new or began again", Kind.YES_NO).hiddenInList(), Field.of("beganAt", "It began again at", Kind.DECIMAL).onlyWith("restarted").hiddenInList(),
                Field.of("used", "Used since the last reading", Kind.DECIMAL).asReadOnly(), Field.of("price", "Price of one unit", Kind.DECIMAL).asReadOnly().hiddenInList(), note())
                .sortedBy("-date").beforeSave(this::read).lockedWhen(r -> later(r) ? Optional.of("There is a newer reading, which counts on from this one.") : Optional.empty())
                .beforeArchive(r -> { if (later(r)) throw Problem.invalid("There is a newer reading, which counts on from this one."); });
    }

    private boolean later(Rec r) {
        return db.fetchOne("SELECT 1 FROM assets.utility_reading WHERE utility_id = ?::uuid AND date > ?::date AND archived_at IS NULL LIMIT 1", r.link("utilityId"), r.date("date")) != null;
    }

    private void read(Draft d) {
        if (d.get("utilityId") == null || d.get("date") == null || d.number("value") == null) return;
        var id = d.isNew() ? null : d.before().id();
        var date = d.date("date");
        if (date.isAfter(companies.get().today())) d.problem("date", "This day is still to come.");
        positive(d, "value", true);
        positive(d, "beganAt", true);
        var meter = db.fetchSingle("SELECT name, price, warn_above, owner_id, unit FROM assets.utility WHERE id = ?::uuid", d.link("utilityId"));
        d.set("name", meter.get(0) + ", " + companies.get().date(date));
        // What it cost is worked out with the price of the day it was read, so a new price changes nothing behind us.
        if (d.isNew()) d.set("price", meter.get(1, BigDecimal.class));
        var before = db.fetch("SELECT date, value, used FROM assets.utility_reading WHERE utility_id = ?::uuid AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL ORDER BY date DESC LIMIT 7", d.link("utilityId"), id);
        d.set("used", null);
        if (before.isEmpty()) return;
        var last = before.getFirst();
        var lastDate = last.get(0, LocalDate.class);
        if (!date.isAfter(lastDate)) {
            d.problem("date", "The last reading is of " + companies.get().date(lastDate) + ". Enter a later day.");
            return;
        }
        boolean restarted = Boolean.TRUE.equals(d.get("restarted"));
        var from = restarted ? d.number("beganAt") == null ? BigDecimal.ZERO : d.number("beganAt") : last.get(1, BigDecimal.class);
        if (d.number("value").compareTo(from) < 0) {
            d.problem("value", "The meter showed " + companies.get().number(from) + " before. Tick that it began again, or check the number.");
            return;
        }
        var used = d.number("value").subtract(from);
        d.set("used", used);
        var first = before.getLast().get(0, LocalDate.class);
        long days = ChronoUnit.DAYS.between(first, lastDate);
        if (!d.isNew() || !d.problems().isEmpty() || meter.get(2) == null || meter.get(3) == null || days <= 0) return;
        // The oldest of them tells only where the counting starts.
        var usual = before.subList(0, before.size() - 1).stream().map(r -> r.get(2, BigDecimal.class)).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(days), 6, RoundingMode.HALF_UP);
        var now = used.divide(BigDecimal.valueOf(ChronoUnit.DAYS.between(lastDate, date)), 6, RoundingMode.HALF_UP);
        if (usual.signum() > 0 && now.compareTo(usual.multiply(BigDecimal.valueOf(100 + meter.get(2, Integer.class))).movePointLeft(2)) > 0)
            people.getObject().remind(List.of(meter.get(3, UUID.class)), meter.get(0) + " used " + companies.get().number(now.setScale(1, RoundingMode.HALF_UP)) + " " + meter.get(4) + " a day, and " + companies.get().number(usual.setScale(1, RoundingMode.HALF_UP)) + " is usual. Look for a leak or something left on.", UTILITY, d.link("utilityId"));
    }

    // ---- checks that come back

    @Bean
    RecordType ownDuty() {
        return new RecordType(DUTY, "Repeating building check", "Repeating building checks", "assets.duty", "name", name("Name, such as Fire alarm test"), building(), Field.link("checklistId", "Checklist", Assets.CHECKLIST).asRequired(), whole("everyMonths", "Every so many months").asRequired(),
                Field.of("nextOn", "Next on", Kind.DATE).asRequired(), whole("daysBefore", "Prepare it so many days before").startingWith("7").hiddenInList(), Field.link("byId", "Who does it", Field.MEMBER), note())
                .beforeSave(d -> { d.setIfEmpty("daysBefore", 7); above(d, "everyMonths", 1, 120); above(d, "daysBefore", 0, 365); });
    }

    @Bean
    RecordType ownBuildingCheck() {
        return new RecordType(CHECK, "Building check", "Building checks", "assets.building_check", "name", Field.text("name", "Name").asRequired().searchable(), building(), Field.link("dutyId", "Repeats as", DUTY).asReadOnly().hiddenInList(),
                Field.choice("state", "State", "OPEN", "To do", "DONE", "Done").asReadOnly(), Field.of("dueOn", "Due on", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("doneOn", "Done on", Kind.DATE).asReadOnly(), Field.link("byId", "Who does it", Field.MEMBER),
                Field.lines("lines", "Checks", "assets.building_check_line", Field.text("text", "Check").asRequired(), Field.of("needed", "Must be answered", Kind.YES_NO), Field.choice("result", "Result", "FINE", "Fine", "PROBLEM", "Problem", "NOT_HERE", "Not here"), Field.text("note", "Note")),
                whole("problems", "Problems").asReadOnly(), note())
                .sortedBy("dueOn").beforeSave(d -> {
                    d.setIfEmpty("state", "OPEN");
                    d.setIfEmpty("dueOn", companies.get().today());
                    d.set("problems", (int) d.lines("lines").stream().filter(l -> "PROBLEM".equals(l.get("result"))).count());
                }).lockedWhen(r -> r.is("state", "DONE") ? Optional.of("This check is done.") : Optional.empty())
                .action(new Action("done", "Finish", CHECK + ".edit", false, r -> r.is("state", "OPEN"), this::done));
    }

    private void done(Rec r) {
        if (r.lines("lines").isEmpty()) throw Problem.invalid("There is nothing to check. Add a line first.");
        for (int i = 0; i < r.lines("lines").size(); i++) {
            var line = r.lines("lines").get(i);
            if (Boolean.TRUE.equals(line.get("needed")) && line.get("result") == null) throw Problem.invalidField("lines." + i + ".result", "This one must be answered.");
            if ("PROBLEM".equals(line.get("result")) && line.get("note") == null) throw Problem.invalidField("lines." + i + ".note", "Say what is wrong.");
        }
        records.getObject().set(CHECK, r.id(), Map.of("state", "DONE", "doneOn", companies.get().today()), "done");
        var building = db.fetchSingle("SELECT p.name, p.asset_id, p.owner_id, a.state FROM assets.premises p LEFT JOIN assets.asset a ON a.id = p.asset_id WHERE p.id = ?::uuid", r.link("premisesId"));
        var wrong = r.lines("lines").stream().filter(l -> "PROBLEM".equals(l.get("result"))).toList();
        if (wrong.isEmpty()) return;
        if (building.get(1) != null && !"DISPOSED".equals(building.get(3))) Actor.withModuleRights(() -> {
            for (var line : wrong) records.getObject().make(Assets.REQUEST, new HashMap<>(Map.of("title", cut(line.get("text") + ": " + line.get("note")), "assetId", building.get(1, UUID.class), "detail", "Found in " + r.text("name") + ", " + building.get(0) + ".")));
            return null;
        });
        else if (building.get(2) != null) people.getObject().remind(List.of(building.get(2, UUID.class)), r.text("name") + " found " + (wrong.size() == 1 ? "one problem" : wrong.size() + " problems") + " in " + building.get(0) + ".", CHECK, r.id());
    }

    private static String cut(String text) { return text.length() <= 150 ? text : text.substring(0, 150); }

    @Bean
    Daily ownBuildingsDaily() {
        return today -> {
            for (var duty : db.fetch("""
                    SELECT d.id, d.name, d.premises_id, d.checklist_id, d.every_months, d.next_on, d.by_id, d.owner_id, p.name FROM assets.duty d JOIN assets.premises p ON p.id = d.premises_id
                     WHERE d.archived_at IS NULL AND p.archived_at IS NULL AND d.next_on - d.days_before <= ?::date ORDER BY d.id""", today)) {
                var due = duty.get(5, LocalDate.class);
                var lines = db.resultQuery("SELECT text, needed FROM assets.checklist_line WHERE parent_id = ?::uuid ORDER BY position", duty.get(3)).fetch(l -> new HashMap<String, Object>(Map.of("text", l.get(0, String.class), "needed", l.get(1, Boolean.class))));
                var values = new HashMap<String, Object>(Map.of("name", duty.get(1) + ", " + duty.get(8), "premisesId", duty.get(2), "dutyId", duty.get(0), "dueOn", due, "lines", lines));
                var who = duty.get(6) != null ? duty.get(6, UUID.class) : duty.get(7, UUID.class);
                values.put("byId", who);
                values.put("ownerId", who);
                if (db.fetchOne("SELECT 1 FROM assets.building_check WHERE duty_id = ?::uuid AND due_on = ?::date LIMIT 1", duty.get(0), due) == null) {
                    var id = records.getObject().make(CHECK, values);
                    if (who != null) people.getObject().remind(List.of(who), duty.get(1) + " in " + duty.get(8) + " is due on " + companies.get().date(due) + ".", CHECK, id);
                }
                // Missed rounds are not made up one by one. The next one is ahead of us again.
                var next = due;
                for (int i = 1; !next.isAfter(due) || next.isBefore(today); i++) next = due.plusMonths((long) i * duty.get(4, Integer.class));
                records.getObject().set(DUTY, duty.get(0, UUID.class), Map.of("nextOn", next), "check made");
            }
            for (var p : db.fetch("SELECT id, name, rent_until, owner_id FROM assets.premises WHERE archived_at IS NULL AND owner_id IS NOT NULL AND rent_until >= ?::date AND rent_until - tell_days <= ?::date", today, today))
                if (people.getObject().first(p.get(0, UUID.class), "RENT", p.get(2, LocalDate.class))) people.getObject().remind(List.of(p.get(3, UUID.class)), "The rent of " + p.get(1) + " ends on " + companies.get().date(p.get(2, LocalDate.class)) + ".", PREMISES, p.get(0, UUID.class));
        };
    }

    // ---- reports

    @Bean
    Report buildingUse() {
        return new Report("assets.building_use", "What our buildings use", "Electricity, gas, water and heat of each building, from the readings in this time.", AssetsTypes.REPORTS, List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE), Field.link("building", "Building", PREMISES)), a -> {
            var sheet = sheet(text("Building"), text("Meter"), number("Used"), text("Unit"), money("Cost"), number("Used for each m²"), number("Days"));
            var total = new BigDecimal[] {BigDecimal.ZERO};
            boolean[] open = {false};
            db.fetch("""
                    SELECT p.name, u.name, sum(r.used), u.unit, sum(r.used * r.price), p.area, max(r.date) - min(r.before), u.id, bool_or(r.price IS NULL) FROM
                        (SELECT x.*, lag(x.date) OVER (PARTITION BY x.utility_id ORDER BY x.date) AS before FROM assets.utility_reading x WHERE x.archived_at IS NULL) r
                        JOIN assets.utility u ON u.id = r.utility_id JOIN assets.premises p ON p.id = u.premises_id
                     WHERE r.used IS NOT NULL AND r.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR p.id = ?::uuid) GROUP BY p.id, u.id ORDER BY p.name, u.name, u.id""", a.date("from"), a.date("to"), a.link("building"), a.link("building")).forEach(r -> {
                var cost = r.get(4, BigDecimal.class);
                if (cost != null) total[0] = total[0].add(cost);
                if (r.get(8, Boolean.class)) open[0] = true;
                sheet.row(0, "/r/" + UTILITY + "/" + r.get(7), r.get(0), r.get(1), r.get(2), r.get(3), cost, r.get(5) == null ? null : r.get(2, BigDecimal.class).divide(r.get(5, BigDecimal.class), 2, RoundingMode.HALF_UP), r.get(6, BigDecimal.class));
            });
            sheet.total("Total", null, null, null, total[0], null, null);
            sheet.note("A reading counts in full on the day it was made, with the price of that day." + (open[0] ? " Some readings had no price, so their cost is missing." : "") + " Nothing here is posted to the books.");
            return sheet.done();
        });
    }

    @Bean
    Report buildingRooms() {
        return new Report("assets.building_rooms", "How our rooms are used", "Area and work places of each building, by what the rooms are used as.", AssetsTypes.REPORTS, List.of(Field.link("building", "Building", PREMISES)), a -> {
            var kinds = Map.of("OFFICE", "Office", "MEETING", "Meeting room", "STORE", "Store", "WORKSHOP", "Workshop", "SALES", "Shop", "COMMON", "For everyone", "PARKING", "Parking", "OTHER", "Other");
            var sheet = sheet(text("Building"), text("Used as"), number("Rooms"), number("Area in m²"), number("Work places"), number("In use"), number("Free"), number("m² for each place in use"));
            db.fetch("""
                    SELECT p.name, r.kind, count(*), sum(r.area), sum(r.seats), sum(r.used), p.id FROM assets.room r JOIN assets.premises p ON p.id = r.premises_id
                     WHERE r.archived_at IS NULL AND p.archived_at IS NULL AND (?::uuid IS NULL OR p.id = ?::uuid) GROUP BY p.id, r.kind ORDER BY p.name, p.id, r.kind""", a.link("building"), a.link("building")).forEach(r -> {
                BigDecimal seats = r.get(4, BigDecimal.class), used = r.get(5, BigDecimal.class), area = r.get(3, BigDecimal.class);
                sheet.row(0, "/r/" + PREMISES + "/" + r.get(6), r.get(0), kinds.get(r.get(1, String.class)), r.get(2, BigDecimal.class), area, seats, used, seats == null ? null : seats.subtract(used == null ? BigDecimal.ZERO : used),
                        area == null || used == null || used.signum() == 0 ? null : area.divide(used, 1, RoundingMode.HALF_UP));
            });
            return sheet.done();
        });
    }
}
