package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.rental.internal.Pricing.Per;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What is rented out, its units and prices, and the days it is not available. */
@Component
class Items {

    record Item(UUID id, String name, String kind, UUID rate, int prepare, BigDecimal deposit, BigDecimal worth, int grace, String latePer, BigDecimal latePrice, BigDecimal lateMostDay, BigDecimal lateMost, UUID taxGroup, boolean archived, String meter, Integer meterFree, BigDecimal meterPrice, BigDecimal fuelPrice, BigDecimal buyPrice, BigDecimal rentCounts) {
        boolean unit() { return kind.equals("UNIT"); }
        boolean kit() { return kind.equals("KIT"); }
    }
    /** @param included comes along without being asked for */
    record Part(UUID item, int quantity, boolean included) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Settings settings;
    private final Company.Current companies;

    Items(DSLContext db, ObjectProvider<Records> records, Settings settings, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.settings = settings;
        this.companies = companies;
    }

    Item get(UUID id) {
        return db.resultQuery("""
                SELECT i.id, i.name, i.kind, i.rate_id, i.prepare_minutes, i.deposit, i.worth, i.grace_minutes, i.late_per, i.late_price, i.late_most_day, i.late_most, c.tax_group_id, i.archived_at IS NOT NULL, i.meter, i.meter_free, i.meter_price, i.fuel_price, i.buy_price, i.rent_counts
                  FROM rental.item i LEFT JOIN catalogue.item c ON c.id = i.item_id WHERE i.id = ?::uuid""", id)
                .fetchOptional(r -> new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, Integer.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, Integer.class), r.get(8, String.class),
                        r.get(9, BigDecimal.class), r.get(10, BigDecimal.class), r.get(11, BigDecimal.class), r.get(12, UUID.class), r.get(13, Boolean.class), r.get(14, String.class), r.get(15, Integer.class), r.get(16, BigDecimal.class), r.get(17, BigDecimal.class), r.get(18, BigDecimal.class), r.get(19, BigDecimal.class))).orElseThrow(Problem::notFound);
    }

    List<Part> parts(UUID item) {
        return db.resultQuery("SELECT part_id, quantity, included FROM rental.item_part WHERE parent_id = ?::uuid ORDER BY position", item).fetch(r -> new Part(r.get(0, UUID.class), r.get(1, Integer.class), r.get(2, Boolean.class)));
    }

    Terms terms(Item i, boolean free) {
        var prices = free || i.rate() == null ? List.<Terms.Rate>of() : db.resultQuery("SELECT p.per, p.price, s.name, s.starts_on, s.ends_on, s.every_year FROM rental.rate_price p LEFT JOIN rental.season s ON s.id = p.season_id WHERE p.parent_id = ?::uuid ORDER BY p.position", i.rate())
                .fetch(r -> new Terms.Rate(Per.valueOf(r.get(0, String.class)), r.get(1, BigDecimal.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), Boolean.TRUE.equals(r.get(5, Boolean.class))));
        return new Terms(i.name(), prices, free, i.deposit(), i.worth(), i.prepare(), i.grace(), i.latePer() == null ? null : Per.valueOf(i.latePer()), i.latePrice(), i.lateMostDay(), i.lateMost(), settings.get().early(), i.taxGroup(),
                i.meter() == null ? null : Terms.Meter.valueOf(i.meter()), i.meterFree(), i.meterPrice(), i.fuelPrice(), i.buyPrice(), i.rentCounts());
    }

    // ---- rules for saving

    void check(Draft d) {
        var kind = d.text("kind");
        var before = d.before();
        if (before != null && !before.text("kind").equals(kind) && used(before.id())) d.problem("kind", "This was rented or has units already. Add a new item instead.");
        for (var f : List.of("deposit", "worth", "latePrice", "lateMostDay", "lateMost", "meterPrice", "fuelPrice")) if (d.number(f) != null && d.number(f).signum() < 0) d.problem(f, "This cannot be below zero.");
        for (var f : List.of("prepareMinutes", "graceMinutes", "stock", "meterFree")) if (d.get(f) != null && ((Number) d.get(f)).longValue() < 0) d.problem(f, "This cannot be below zero.");
        d.setIfEmpty("deposit", BigDecimal.ZERO);
        for (var f : List.of("prepareMinutes", "graceMinutes", "stock", "held")) d.setIfEmpty(f, 0);
        if ((d.get("latePer") == null) != (d.get("latePrice") == null)) d.problem("latePrice", "Fill in both the late fee and what it is for, or neither.");
        if ((d.get("meter") == null) != (d.get("meterPrice") == null)) d.problem("meterPrice", "Fill in both the meter and the price for each one more, or neither.");
        if (d.get("meter") == null) d.set("meterFree", null);
        if (d.number("buyPrice") != null && d.number("buyPrice").signum() <= 0) d.problem("buyPrice", "Enter more than 0, or nothing.");
        if (d.number("rentCounts") != null && (d.number("rentCounts").signum() < 0 || d.number("rentCounts").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("rentCounts", "Enter 0 to 100.");
        if (d.get("rentCounts") != null && d.get("buyPrice") == null) d.problem("buyPrice", "Enter the price to keep it.");
        if ("KIT".equals(kind) && d.get("buyPrice") != null) d.problem("buyPrice", "A kit cannot be bought as a whole. Give its items a price.");
        if (!"UNIT".equals(kind)) for (var f : List.of("meter", "fuelPrice")) if (d.get(f) != null) d.problem(f, "Only single units have a meter or a tank.");
        if (!"COUNTED".equals(kind)) {
            d.set("stock", 0);
            d.set("held", 0);
        } else if (((Number) d.get("held")).intValue() > ((Number) d.get("stock")).intValue()) d.problem("stock", d.get("held") + " pieces are kept back for repair or missing. Change that first.");
        if (before != null && "COUNTED".equals(kind) && before.is("kind", kind)) {
            var promised = db.fetchSingle("SELECT rental.most_taken(?::uuid, tstzrange(now(), NULL), NULL)", before.id()).get(0, Long.class);
            if (((Number) d.get("stock")).longValue() < promised && !d.get("stock").equals(before.get("stock"))) d.problem("stock", promised + " pieces are promised to customers already.");
        }
        var parts = d.lines("parts");
        if ("KIT".equals(kind) && parts.isEmpty()) d.problem("parts", "Add what is in this kit.");
        var seen = new HashSet<Object>();
        for (int i = 0; i < parts.size(); i++) {
            var part = parts.get(i);
            part.putIfAbsent("quantity", 1);
            if (part.get("quantity") == null) part.put("quantity", 1);
            if (part.get("partId") == null) continue;
            if (!seen.add(part.get("partId"))) d.problem("parts." + i + ".partId", "This is in the list twice.");
            if (before != null && part.get("partId").equals(before.id())) d.problem("parts." + i + ".partId", "An item cannot contain itself.");
            else if (get((UUID) part.get("partId")).kit()) d.problem("parts." + i + ".partId", "A kit cannot be inside something else.");
            if (((Number) part.get("quantity")).intValue() < 1 || ((Number) part.get("quantity")).intValue() > 1000) d.problem("parts." + i + ".quantity", "Enter 1 to 1,000.");
        }
        for (var line : d.lines("checks")) if (line.get("moment") == null) line.put("moment", "BOTH");
    }

    private boolean used(UUID item) {
        return db.fetchOne("SELECT 1 WHERE EXISTS (SELECT 1 FROM rental.unit WHERE item_id = ?::uuid) OR EXISTS (SELECT 1 FROM rental.hire WHERE item_id = ?::uuid) OR EXISTS (SELECT 1 FROM rental.item_part WHERE part_id = ?::uuid) LIMIT 1", item, item, item) != null;
    }

    void archiveItem(Rec r) {
        if (db.fetchOne("SELECT 1 FROM rental.taken WHERE item_id = ?::uuid AND contract_id IS NOT NULL AND upper(during) > now() LIMIT 1", r.id()) != null) throw Problem.conflict("This is rented or reserved. Finish or cancel those contracts first.");
    }

    void checkRate(Draft d) {
        var lines = d.lines("prices");
        if (lines.isEmpty()) d.problem("prices", "Add at least one price.");
        var seen = new HashSet<String>();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line.get("price") instanceof BigDecimal p && p.signum() < 0) d.problem("prices." + i + ".price", "This cannot be below zero.");
            if (line.get("per") != null && !seen.add(line.get("per") + " " + line.get("seasonId"))) d.problem("prices." + i + ".per", "There is a price for this already.");
        }
    }

    void checkSeason(Draft d) {
        if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "Choose a day on or after the first. A season over New Year ends in the next year.");
    }

    void checkUnit(Draft d) {
        if (d.link("itemId") == null) return;
        if (!get(d.link("itemId")).unit()) d.problem("itemId", "Only items with single units have these.");
        if (d.before() != null && !d.before().link("itemId").equals(d.link("itemId")) && db.fetchOne("SELECT 1 FROM rental.hire WHERE unit_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("itemId", "This was rented already, so it stays with its item.");
        if (d.text("name") != null && db.fetchOne("SELECT 1 FROM rental.unit WHERE name = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("name"), d.before() == null ? null : d.before().id()) != null) d.problem("name", "Another unit has this name.");
    }

    void archiveUnit(Rec r) {
        if (db.fetchOne("SELECT 1 FROM rental.taken WHERE unit_id = ?::uuid AND contract_id IS NOT NULL AND upper(during) > now() LIMIT 1", r.id()) != null) throw Problem.conflict("This is rented or reserved. Choose another unit on those contracts first.");
    }

    // ---- branches

    record Place(UUID id, String name) {}

    /** The branches to choose from; none as long as no unit says where it is. */
    List<Place> branches() {
        return db.resultQuery("SELECT id, name FROM platform.branch WHERE archived_at IS NULL AND EXISTS (SELECT 1 FROM rental.unit WHERE branch_id IS NOT NULL AND archived_at IS NULL) ORDER BY lower(name), id").fetch(r -> new Place(r.get(0, UUID.class), r.get(1, String.class)));
    }

    String branch(UUID id) { return id == null ? null : db.fetchSingle("SELECT name FROM platform.branch WHERE id = ?::uuid", id).get(0, String.class); }

    /** @return the price for each unit, null when this way is not offered */
    BigDecimal oneWay(UUID from, UUID to) {
        if (from.equals(to)) return BigDecimal.ZERO;
        var row = db.fetchOne("SELECT price FROM rental.route WHERE archived_at IS NULL AND (from_id = ?::uuid AND to_id = ?::uuid OR both_ways AND from_id = ?::uuid AND to_id = ?::uuid) ORDER BY from_id = ?::uuid DESC LIMIT 1", from, to, to, from, from);
        return row == null ? null : row.get(0, BigDecimal.class);
    }

    void checkRoute(Draft d) {
        if (d.number("transferCost") != null && d.number("transferCost").signum() < 0) d.problem("transferCost", "This cannot be below zero.");
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "This cannot be below zero.");
        if (d.link("fromId") == null || d.link("toId") == null) return;
        if (d.link("fromId").equals(d.link("toId"))) { d.problem("toId", "Choose another branch."); return; }
        if (db.fetchOne("SELECT 1 FROM rental.route WHERE archived_at IS NULL AND from_id = ?::uuid AND to_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("fromId"), d.link("toId"), d.before() == null ? null : d.before().id()) != null) d.problem("toId", "There is a price for this already.");
        d.set("name", branch(d.link("fromId")) + " to " + branch(d.link("toId")));
    }

    boolean fits(UUID unit, OffsetDateTime from, OffsetDateTime until, UUID start, UUID end, UUID contract) {
        return db.fetchSingle("SELECT rental.unit_fits(?::uuid, ?::timestamptz, ?::timestamptz, ?::uuid, ?::uuid, ?::uuid)", unit, from, until, start, end, contract).get(0, Boolean.class);
    }

    /** Writes down where a unit is now, for companies that keep track of it. */
    void arrived(UUID unit, UUID branch) {
        if (unit == null || branch == null || db.fetchOne("SELECT 1 FROM rental.unit WHERE id = ?::uuid AND branch_id <> ?::uuid LIMIT 1", unit, branch) == null) return;
        records.getObject().set(UNIT, unit, Map.of("branchId", branch), "now in " + branch(branch));
    }

    // ---- days it is not available

    void checkBlock(Draft d) {
        if (d.before() != null && recoveryMove(d.before()) && List.of("startsOn", "endsOn", "unitId", "itemId", "toBranchId").stream()
                .anyMatch(field -> !java.util.Objects.equals(d.before().get(field), d.get(field)))) {
            d.problem("name", "This move belongs to a shortage reservation. Its dates, unit and branch are fixed.");
            return;
        }
        if (d.link("itemId") == null) return;
        var item = get(d.link("itemId"));
        if (d.get("quantity") == null) d.set("quantity", 1);
        if (item.kit()) d.problem("itemId", "Choose what is in the kit instead.");
        if (item.unit()) {
            d.set("quantity", 1);
            if (d.link("unitId") == null) d.problem("unitId", "Choose which one.");
            else if (!db.fetchSingle("SELECT item_id FROM rental.unit WHERE id = ?::uuid", d.link("unitId")).get(0, UUID.class).equals(item.id())) d.problem("unitId", "This belongs to another item.");
        } else d.set("unitId", null);
        if (((Number) d.get("quantity")).intValue() < 1) d.problem("quantity", "Enter 1 or more.");
        if (d.date("endsOn") != null && d.date("startsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "Choose a day on or after the first.");
        if (d.before() != null && d.before().is("state", "ENDED")) d.problem("name", "This has ended.");
        if (d.link("toBranchId") == null) return;
        if (!item.unit()) d.problem("toBranchId", "Only single units have a branch.");
        else if (d.link("unitId") != null && d.date("startsOn") != null) {
            var next = db.fetchOne("SELECT starts_in FROM rental.unit_move WHERE unit_id = ?::uuid AND lower(during) >= ?::timestamptz AND block_id IS DISTINCT FROM ?::uuid ORDER BY lower(during) LIMIT 1", d.link("unitId"),
                    d.date("startsOn").atStartOfDay(companies.get().timeZone()).toOffsetDateTime(), d.before() == null ? null : d.before().id());
            if (next != null && next.get(0) != null && !next.get(0, UUID.class).equals(d.link("toBranchId"))) d.problem("toBranchId", "Its next rental starts in " + branch(next.get(0, UUID.class)) + ".");
        }
    }

    void savedBlock(Rec r) {
        db.execute("DELETE FROM rental.taken WHERE block_id = ?::uuid", r.id());
        if (!r.is("state", "PLANNED") || r.archived()) return;
        var zone = companies.get().timeZone();
        var from = r.date("startsOn").atStartOfDay(zone).toOffsetDateTime();
        var to = r.date("endsOn") == null ? null : r.date("endsOn").plusDays(1).atStartOfDay(zone).toOffsetDateTime();
        guarded(() -> db.execute("INSERT INTO rental.taken (company_id, item_id, unit_id, quantity, during, starts_at, ends_at, block_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, tstzrange(?::timestamptz, ?::timestamptz), ?::timestamptz, ?::timestamptz, ?::uuid)",
                Actor.current().requireCompany(), r.link("itemId"), r.link("unitId"), r.get("quantity"), from, to, from, to, r.id()), () -> promised(r.link("itemId"), r.link("unitId"), from, to));
    }

    void endBlock(Rec r) {
        records.getObject().set(BLOCK, r.id(), Map.of("state", "ENDED"), "ended");
        // Ended before it began, the unit never left.
        if (r.link("toBranchId") != null && !r.date("startsOn").isAfter(companies.get().today())) arrived(r.link("unitId"), r.link("toBranchId"));
    }

    boolean recoveryMove(Rec r) {
        return db.fetchOne("SELECT 1 FROM rental.recovery_move WHERE block_id = ?::uuid LIMIT 1", r.id()) != null;
    }

    void confirmRecoveryArrival(Rec r) {
        if (r.date("startsOn").isAfter(companies.get().today()))
            throw Problem.conflict("Confirm arrival on or after the transfer day.");
        var move = db.fetchSingle("""
                SELECT m.from_branch_id, u.branch_id, h.id
                  FROM rental.recovery_move m
                  JOIN rental.unit u ON u.company_id = m.company_id AND u.id = m.unit_id
                  LEFT JOIN rental.hire h ON h.company_id = u.company_id AND h.unit_id = u.id
                      AND h.out_at IS NOT NULL AND h.back_at IS NULL
                 WHERE m.block_id = ?::uuid FOR UPDATE OF u
                """, r.id());
        if (move.get(2) != null || !java.util.Objects.equals(move.get(0), move.get(1)))
            throw Problem.conflict("The unit must be back at its departure branch before confirming this move.");
        endBlock(r);
    }

    private String promised(UUID item, UUID unit, OffsetDateTime from, OffsetDateTime to) {
        var numbers = db.fetch("SELECT DISTINCT c.number FROM rental.taken t JOIN rental.contract c ON c.id = t.contract_id WHERE t.item_id = ?::uuid AND (?::uuid IS NULL OR t.unit_id = ?::uuid) AND t.during && tstzrange(?::timestamptz, ?::timestamptz) ORDER BY 1 LIMIT 3", item, unit, unit, from, to).getValues(0, String.class);
        return numbers.isEmpty() ? "Another block covers these days already." : "This is promised on " + String.join(", ", numbers) + ".";
    }

    /** The database has the last word about double promises. This says it in words. */
    void guarded(Runnable work, java.util.function.Supplier<String> taken) {
        // Asked first, because after a refusal the transaction can only be undone.
        var words = taken.get();
        try {
            work.run();
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof SQLException s) switch (String.valueOf(s.getSQLState())) {
                case "23P01", "RN002", "23505" -> throw Problem.conflict(words);
                case "RN001" -> throw Problem.conflict("This unit is on repair or hold. Choose another one, or make it ready first.");
                case "RN003" -> throw Problem.invalidField("amount", "This is more than the deposit that is held.");
                default -> { }
            }
            throw e;
        }
    }

    // ---- papers of customers

    void checkPaper(Draft d) {
        if (d.link("contactId") == null || d.link("kindId") == null) return;
        d.set("name", db.fetchSingle("SELECT (SELECT name FROM rental.document_kind WHERE id = ?::uuid) || ' of ' || (SELECT name FROM contacts.contact WHERE id = ?::uuid)", d.link("kindId"), d.link("contactId")).get(0, String.class));
        // Whoever changes what was accepted has to have it accepted again.
        if (d.before() != null && d.before().is("state", "ACCEPTED") && (!java.util.Objects.equals(d.before().date("validUntil"), d.date("validUntil")) || !d.before().link("contactId").equals(d.link("contactId")) || !d.before().link("kindId").equals(d.link("kindId")))) d.set("state", "WAITING");
    }
    void answer(Rec r, boolean good) { records.getObject().set(CUSTOMER_DOCUMENT, r.id(), Map.of("state", good ? "ACCEPTED" : "REFUSED"), good ? "accepted" : "refused"); }
}
