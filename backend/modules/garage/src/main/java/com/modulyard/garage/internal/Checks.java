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
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The check of a car in green, amber and red, from the lift to the answer of its owner. */
@Component
class Checks {

    /** @param colour null while nobody looked; a value sets it by itself */
    record Look(UUID id, BigDecimal value, String colour, String note, BigDecimal price, UUID faultId) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Settings settings;
    private final Letters letters;
    private final Cars cars;
    private final RepairDesk desk;

    Checks(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Settings settings, Letters letters, Cars cars, RepairDesk desk) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.settings = settings;
        this.letters = letters;
        this.cars = cars;
        this.desk = desk;
    }

    private Rec get(UUID id) { return records.getObject().get(CHECK, id); }
    static boolean found(Map<String, Object> line) { return "AMBER".equals(line.get("colour")) || "RED".equals(line.get("colour")); }
    /** Less is worse, as with the depth of a tyre. When red is above amber, more is worse, as with play in a joint. */
    static String colour(BigDecimal value, BigDecimal amber, BigDecimal red) {
        if (value == null || amber == null && red == null) return null;
        boolean more = amber != null && red != null && red.compareTo(amber) > 0;
        if (red != null && (more ? value.compareTo(red) > 0 : value.compareTo(red) < 0)) return "RED";
        if (amber != null && (more ? value.compareTo(amber) > 0 : value.compareTo(amber) < 0)) return "AMBER";
        return "GREEN";
    }
    private BigDecimal price(UUID fault) { return db.fetchSingle("SELECT f.price + coalesce((SELECT sum(p.quantity * coalesce(p.price, 0)) FROM repairs.fault_part p WHERE p.parent_id = f.id), 0) FROM repairs.fault f WHERE f.id = ?::uuid", fault).get(0, BigDecimal.class); }

    void checkSheet(Draft d) {
        if (d.isNew() && db.fetchOne("SELECT 1 FROM garage.sheet WHERE usual AND archived_at IS NULL LIMIT 1") == null) d.set("usual", true);
        if (d.yes("usual")) db.execute("UPDATE garage.sheet SET usual = false WHERE usual AND id IS DISTINCT FROM ?::uuid", d.isNew() ? null : d.before().id());
        if (d.lines("lines").isEmpty()) d.problem("lines", "Add what is looked at.");
    }
    void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("CHK", companies.get().today()));
            d.setIfEmpty("state", "OPEN");
            if (d.link("jobId") != null) d.set("deviceId", db.fetchSingle("SELECT device_id FROM repairs.job WHERE id = ?::uuid", d.link("jobId")).get(0));
        }
        sums(d.lines("lines")).forEach(d::set);
    }
    private static Map<String, Object> sums(List<Map<String, Object>> lines) {
        int red = 0, amber = 0;
        BigDecimal offered = BigDecimal.ZERO, sold = BigDecimal.ZERO;
        for (var l : lines) {
            if (!found(l)) continue;
            if ("RED".equals(l.get("colour"))) red++; else amber++;
            var price = l.get("price") == null ? BigDecimal.ZERO : (BigDecimal) l.get("price");
            offered = offered.add(price);
            if ("YES".equals(l.get("answer"))) sold = sold.add(price);
        }
        return with("red", red, "amber", amber, "offered", offered, "sold", sold);
    }
    private void set(Rec c, List<Map<String, Object>> lines, Map<String, Object> more, String did) {
        var values = sums(lines);
        values.put("lines", lines);
        values.putAll(more);
        records.getObject().set(CHECK, c.id(), values, did);
    }

    /** Starts the check of a car that is here. What was put off before stands on top. */
    UUID start(UUID job, UUID sheet) {
        var j = db.fetchOne("SELECT device_id, state, meter FROM repairs.job WHERE id = ?::uuid AND archived_at IS NULL FOR UPDATE", job);
        if (j == null) throw Problem.notFound();
        var open = db.fetchOne("SELECT id FROM garage.check_up WHERE job_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL LIMIT 1", job);
        if (open != null) return open.get(0, UUID.class);
        if (!desk.open(job)) throw Problem.conflict("This repair is not open any more.");
        if (j.get(1).equals("BOOKED")) throw Problem.conflict("The car is not here yet.");
        var from = sheet != null ? db.fetchOne("SELECT id FROM garage.sheet WHERE id = ?::uuid AND archived_at IS NULL", sheet) : db.fetchOne("SELECT id FROM garage.sheet WHERE archived_at IS NULL ORDER BY usual DESC, name LIMIT 1");
        if (from == null) throw Problem.conflict("Write down first what is looked at. You find it under Settings.");
        cars.of(j.get(0, UUID.class));
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : db.fetch("SELECT name, colour, found_on, fault_id, price FROM garage.later WHERE device_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL ORDER BY colour DESC, found_on LIMIT 30", j.get(0)))
            lines.add(with("area", "From last time", "text", l.get(0), "note", "Found on " + companies.get().date(l.get(2, java.time.LocalDate.class)), "faultId", l.get(3), "price", l.get(4)));
        for (var l : db.fetch("SELECT area, text, unit, amber, red, fault_id FROM garage.sheet_line WHERE parent_id = ?::uuid ORDER BY position", from.get(0)))
            if (lines.stream().noneMatch(m -> ((String) m.get("text")).equalsIgnoreCase(l.get(1, String.class)))) lines.add(with("area", l.get(0), "text", l.get(1), "unit", l.get(2), "amber", l.get(3), "red", l.get(4), "faultId", l.get(5)));
        return Actor.withModuleRights(() -> records.getObject().make(CHECK, with("jobId", job, "personId", Actor.current().userId(), "meter", j.get(2), "lines", lines)));
    }
    private static void open(Rec c) { if (!c.is("state", "OPEN")) throw Problem.conflict("This check was sent already. Open it again to change it."); }

    void look(Rec c, List<Look> looks, Integer meter, String text) {
        open(c);
        if (meter != null && meter < 0) throw Problem.invalidField("meter", "Use 0 or more.");
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : c.lines("lines")) {
            var line = new HashMap<>(l);
            for (var k : looks) {
                if (!l.get("id").equals(k.id())) continue;
                if (k.colour() != null && !k.colour().matches("GREEN|AMBER|RED|NONE")) throw Problem.invalidField("colour", "Choose a colour.");
                if (k.price() != null && k.price().signum() < 0) throw Problem.invalidField("price", "Use 0 or more.");
                if (k.faultId() != null && db.fetchOne("SELECT 1 FROM repairs.fault WHERE id = ?::uuid LIMIT 1", k.faultId()) == null) throw Problem.invalidField("faultId", "Choose from the price list.");
                // A new value decides again. A colour somebody chose stays until the value changes.
                boolean newValue = k.value() != null && (l.get("value") == null || k.value().compareTo((BigDecimal) l.get("value")) != 0);
                var by = newValue ? colour(k.value(), (BigDecimal) l.get("amber"), (BigDecimal) l.get("red")) : null;
                line.put("value", k.value());
                line.put("colour", by != null ? by : k.colour());
                line.put("note", blank(k.note()));
                line.put("faultId", k.faultId());
                var price = k.price() == null && found(line) && k.faultId() != null && (!found(l) || !k.faultId().equals(l.get("faultId"))) ? price(k.faultId()) : k.price();
                line.put("price", price);
            }
            lines.add(line);
        }
        set(c, lines, with("meter", meter, "text", blank(text)), "looked");
        if (meter != null) db.execute("UPDATE repairs.device SET meter = ?, meter_on = ?::date WHERE id = ?::uuid AND (meter IS NULL OR meter < ?)", meter, companies.get().today(), c.link("deviceId"), meter);
    }
    /** Something that is not on the sheet. */
    void add(Rec c, String area, String text) {
        open(c);
        if (blank(text) == null || text.length() > 200) throw Problem.invalidField("text", "Write what you looked at.");
        var lines = new ArrayList<>(c.lines("lines"));
        lines.add(with("area", blank(area) == null ? "More" : blank(area), "text", blank(text)));
        set(c, lines, Map.of(), "added " + blank(text));
    }
    /** @return whether the owner was told. Without anything to decide, the check is over at once. */
    boolean send(Rec c, boolean tell) {
        open(c);
        var lines = c.lines("lines");
        if (lines.stream().noneMatch(l -> l.get("colour") != null && !l.get("colour").equals("NONE"))) throw Problem.conflict("Look at the car first. Nothing has a colour yet.");
        var rest = lines.stream().map(l -> { var line = new HashMap<>(l); if (l.get("colour") == null) line.put("colour", "NONE"); line.put("answer", null); return (Map<String, Object>) line; }).toList();
        boolean asks = rest.stream().anyMatch(l -> found(l) && l.get("price") != null);
        set(c, rest, with("state", asks ? "SENT" : "ANSWERED", "sentAt", OffsetDateTime.now(), "answeredAt", null, "answeredBy", null), "check finished");
        if (!asks) settle(get(c.id()), "Told on the page");
        return tell && letters.checked(c.link("deviceId"), c.link("jobId"), (Integer) c.get("red"), (Integer) c.get("amber"), c.number("offered"));
    }
    void reopen(Rec c) {
        if (c.is("state", "OPEN")) return;
        if (c.lines("lines").stream().anyMatch(l -> l.get("answer") != null)) throw Problem.conflict("The owner has answered. Start another check for what is new.");
        records.getObject().set(CHECK, c.id(), with("state", "OPEN", "sentAt", null, "answeredAt", null, "answeredBy", null), "opened again");
    }
    /** @param answers YES, LATER or NO for each line with a price */
    void answer(Rec seen, Map<UUID, String> answers, String by) {
        // The owner and the counter may answer at the same moment.
        records.getObject().lock(CHECK, seen.id());
        var c = get(seen.id());
        if (!c.is("state", "SENT")) throw Problem.conflict(c.is("state", "OPEN") ? "We are still looking at the car. Please try again in a while." : "This was answered already.");
        var lines = new ArrayList<Map<String, Object>>();
        var yes = new ArrayList<RepairDesk.Extra>();
        for (var l : c.lines("lines")) {
            var line = new HashMap<>(l);
            if (found(l) && l.get("price") != null) {
                var a = answers.get((UUID) l.get("id"));
                if (a == null || !a.matches("YES|LATER|NO")) throw Problem.conflict("Please answer every line, also \"" + l.get("text") + "\".");
                line.put("answer", a);
                if (a.equals("YES")) yes.add(new RepairDesk.Extra((String) l.get("text"), (BigDecimal) l.get("price"), (UUID) l.get("faultId")));
            }
            lines.add(line);
        }
        if (!yes.isEmpty()) desk.add(c.link("jobId"), yes, by);
        set(c, lines, with("state", "ANSWERED", "answeredAt", OffsetDateTime.now(), "answeredBy", by), yes.isEmpty() ? "answered: nothing now" : "answered: yes to " + yes.size());
        settle(get(c.id()), by);
        letters.staff(c.link("jobId"), by + (yes.isEmpty() ? " wants nothing done now, after check " : " said yes to " + yes.size() + " more, after check ") + c.text("number") + ".", CHECK, c.id());
    }
    /** What is not done now is kept for the next visit. What is done, or fine again, leaves that list. */
    private void settle(Rec c, String by) {
        var today = companies.get().today();
        for (var l : c.lines("lines")) {
            var known = db.fetchOne("SELECT id FROM garage.later WHERE device_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL AND lower(name) = lower(?) ORDER BY found_on LIMIT 1", c.link("deviceId"), l.get("text"));
            var records = this.records.getObject();
            if ("GREEN".equals(l.get("colour")) || "YES".equals(l.get("answer"))) {
                if (known != null) records.set(LATER, known.get(0, UUID.class), with("state", "DONE", "jobId", c.link("jobId")), "YES".equals(l.get("answer")) ? "will be done" : "looks fine now");
                continue;
            }
            if (!found(l)) continue;
            boolean no = "NO".equals(l.get("answer"));
            var values = with("colour", l.get("colour"), "told", by + ", " + companies.get().date(today) + (no ? ": does not want it" : l.get("answer") == null ? "" : ": later"), "remindOn", no ? null : today.plusMonths(settings.get().laterMonths()), "faultId", l.get("faultId"), "price", l.get("price"), "checkId", c.id(), "note", l.get("note"));
            if (known != null) {
                records.set(LATER, known.get(0, UUID.class), values, "seen again");
                db.execute("UPDATE garage.later SET reminded_on = NULL WHERE id = ?::uuid", known.get(0));
            } else {
                values.putAll(with("name", l.get("text"), "deviceId", c.link("deviceId"), "foundOn", today));
                Actor.withModuleRights(() -> records.make(LATER, values));
            }
        }
    }
}
