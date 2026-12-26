package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.rental.internal.Pricing.Block;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** A contract from quote to the last day: its lines and prices, the place it holds, and the times it is for. */
@Component
class Contracts {

    static final String APPROVE = "rental.contracts.approve";
    /** Nothing was handed over yet. */
    static final List<String> BEFORE = List.of("QUOTE", "WAITING", "RESERVED");

    /** What a line stands for. @param partOf the line it came with */
    record Hire(UUID id, UUID line, UUID partOf, UUID item, UUID unit, String name, String unitName, int quantity, boolean kit, Terms terms, ZonedDateTime from, ZonedDateTime to, ZonedDateTime out, ZonedDateTime back) {
        String text() { return (quantity > 1 ? quantity + " × " : "") + terms.item() + (unitName == null ? "" : ", " + unitName); }
    }

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Items items;
    private final Settings settings;
    private final Charges charges;
    private final ContractPaper paper;
    private final Numbers numbers;
    private final OpenLinks links;
    private final Company.Current companies;
    private final JsonMapper json;

    private final OperatorJobs operators;

    Contracts(DSLContext db, ObjectProvider<Records> records, Items items, Settings settings, Charges charges, ContractPaper paper, Numbers numbers, OpenLinks links, Company.Current companies, JsonMapper json, OperatorJobs operators) {
        this.operators = operators;
        this.db = db;
        this.records = records;
        this.items = items;
        this.settings = settings;
        this.charges = charges;
        this.paper = paper;
        this.numbers = numbers;
        this.links = links;
        this.companies = companies;
        this.json = json;
    }

    // ---- the quote

    void check(Draft d) {
        var s = settings.get();
        for (var f : List.of("startTime", "endTime")) {
            d.setIfEmpty(f, s.opens());
            if (!Terms.clock(d.text(f))) d.problem(f, "Enter a time such as 09:00.");
        }
        d.setIfEmpty("billed", "ONCE");
        d.setIfEmpty("validUntil", companies.get().today().plusDays(s.quoteDays()));
        if (d.isNew()) {
            d.set("state", "QUOTE");
            d.set("signedAt", null);
        }
        if (d.lines("lines").isEmpty()) d.problem("lines", "Add what is rented.");
        branches(d);
        if (d.date("startDate") == null || d.date("endDate") == null || !d.problems().isEmpty()) return;
        var zone = companies.get().timeZone();
        var from = at(d.date("startDate"), d.text("startTime"), zone);
        var to = at(d.date("endDate"), d.text("endTime"), zone);
        if (!to.isAfter(from)) d.problem("endDate", "The end has to be after the start.");
        else if (ChronoUnit.DAYS.between(from, to) >= Pricing.MOST_DAYS) d.problem("endDate", "Use at most 5 years.");
        else lines(d, from, to);
        if (d.number("deposit") != null && d.number("deposit").signum() < 0) d.problem("deposit", "This cannot be below zero.");
        if (d.isNew() && d.problems().isEmpty()) d.set("number", numbers.next("RENT", companies.get().today(), d.link("branchId")));
    }

    private void branches(Draft d) {
        if (d.isNew() && d.link("branchId") == null) {
            // Whoever stands in a branch rents out what is there.
            var own = db.fetchOne("SELECT m.branch_id FROM platform.membership m WHERE m.company_id = platform.current_company() AND m.user_id = ?::uuid AND EXISTS (SELECT 1 FROM rental.unit WHERE branch_id IS NOT NULL) LIMIT 1", com.modulyard.platform.Actor.current().userId());
            if (own != null) d.set("branchId", own.get(0, UUID.class));
        }
        if (java.util.Objects.equals(d.link("branchId"), d.link("returnBranchId"))) d.set("returnBranchId", null);
        d.set("onewayEach", null);
        if (d.link("returnBranchId") == null) return;
        if (d.link("branchId") == null) { d.problem("branchId", "Choose where it starts."); return; }
        var price = items.oneWay(d.link("branchId"), d.link("returnBranchId"));
        if (price == null) d.problem("returnBranchId", "There is no one-way price from " + items.branch(d.link("branchId")) + " to " + items.branch(d.link("returnBranchId")) + ".");
        else d.set("onewayEach", price);
    }

    static ZonedDateTime at(LocalDate day, String time, ZoneId zone) { return day.atTime(LocalTime.parse(time)).atZone(zone); }

    /** Single units get a line each, and what belongs to an item or kit comes along. */
    private void lines(Draft d, ZonedDateTime from, ZonedDateTime to) {
        Map<UUID, Deque<Object>> chosen = new HashMap<>();
        for (var line : d.lines("lines")) if (line.get("comesWith") != null && line.get("unitId") != null) chosen.computeIfAbsent((UUID) line.get("itemId"), k -> new ArrayDeque<>()).add(line.get("unitId"));
        var all = new ArrayList<Map<String, Object>>();
        BigDecimal rent = BigDecimal.ZERO, deposit = BigDecimal.ZERO;
        for (int i = 0; i < d.lines("lines").size(); i++) {
            var line = d.lines("lines").get(i);
            if (line.get("comesWith") != null) continue;
            if (line.get("itemId") == null) continue;
            var item = items.get((UUID) line.get("itemId"));
            int quantity = line.get("quantity") == null ? 1 : ((Number) line.get("quantity")).intValue();
            if (quantity < 1 || quantity > (item.unit() ? 100 : 100_000)) { d.problem("lines." + i + ".quantity", "Enter 1 to " + (item.unit() ? "100." : "100,000.")); continue; }
            if (item.archived()) d.problem("lines." + i + ".itemId", "This item is archived.");
            unit(d, i, item, (UUID) line.get("unitId"), quantity);
            var terms = items.terms(item, false);
            var blocks = terms.blocks(from, to);
            if (blocks == null) { d.problem("lines." + i + ".itemId", "This has no price for this time. Add one to its price list."); continue; }
            var price = round(Pricing.total(blocks));
            int pieces = item.unit() ? quantity : 1;
            for (int n = 0; n < pieces; n++) {
                var own = new LinkedHashMap<>(line);
                if (n > 0) own.remove("id");
                int count = item.unit() ? 1 : quantity;
                own.put("quantity", count);
                if (!item.unit()) own.put("unitId", null);
                own.put("amount", price.multiply(BigDecimal.valueOf(count)));
                all.add(own);
                for (var part : items.parts(item.id())) if (item.kit() || part.included()) add(all, chosen, item.name(), part, count);
            }
            rent = rent.add(price.multiply(BigDecimal.valueOf(quantity)));
            deposit = deposit.add(item.deposit().multiply(BigDecimal.valueOf(quantity)));
        }
        if (all.size() > 500) d.problem("lines", "Use at most 500 lines.");
        d.set("lines", all);
        d.set("rent", rent);
        d.setIfEmpty("deposit", deposit);
        var percent = d.link("coverId") == null ? null : db.fetchSingle("SELECT percent FROM rental.cover WHERE id = ?::uuid", d.link("coverId")).get(0, BigDecimal.class);
        d.set("coverPrice", percent == null ? null : round(rent.multiply(percent).movePointLeft(2)));
    }

    private void unit(Draft d, int i, Items.Item item, UUID unit, int quantity) {
        if (unit == null) return;
        if (!item.unit()) return;
        if (quantity > 1) d.problem("lines." + i + ".quantity", "One unit is one piece. Add a line for each.");
        if (!db.fetchSingle("SELECT item_id FROM rental.unit WHERE id = ?::uuid", unit).get(0, UUID.class).equals(item.id())) d.problem("lines." + i + ".unitId", "This belongs to another item.");
    }

    private void add(List<Map<String, Object>> all, Map<UUID, Deque<Object>> chosen, String with, Items.Part part, int times) {
        var item = items.get(part.item());
        int quantity = part.quantity() * times;
        for (int n = 0; n < (item.unit() ? quantity : 1); n++) {
            var line = new LinkedHashMap<String, Object>();
            line.put("itemId", item.id());
            line.put("quantity", item.unit() ? 1 : quantity);
            line.put("unitId", item.unit() && chosen.containsKey(item.id()) ? chosen.get(item.id()).poll() : null);
            line.put("comesWith", with);
            line.put("amount", BigDecimal.ZERO);
            all.add(line);
        }
    }

    BigDecimal round(BigDecimal amount) { return amount.setScale(Company.decimals(companies.get().currencyCode()), java.math.RoundingMode.HALF_UP); }

    /** A quote is priced anew each time it is saved, so its agreement is written anew too. */
    void saved(Rec r) {
        if (!r.is("state", "QUOTE")) return;
        db.execute("UPDATE rental.contract c SET cover_terms = (SELECT jsonb_build_object('name', v.name, 'percent', v.percent, 'most', v.most, 'missing', v.missing, 'about', v.about) FROM rental.cover v WHERE v.id = c.cover_id) WHERE id = ?::uuid", r.id());
        db.execute("DELETE FROM rental.hire WHERE contract_id = ?::uuid", r.id());
        UUID with = null;
        for (var line : r.lines("lines")) {
            boolean free = line.get("comesWith") != null;
            var item = items.get((UUID) line.get("itemId"));
            var id = (UUID) line.get("id");
            if (!free) with = id;
            db.execute("""
                    INSERT INTO rental.hire (company_id, contract_id, line_id, part_of, item_id, unit_id, quantity, kit, terms, starts_at, ends_at)
                    SELECT c.company_id, c.id, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?::jsonb, c.starts_at, c.ends_at FROM rental.contract c WHERE c.id = ?::uuid""",
                    id, free ? with : null, item.id(), line.get("unitId"), line.get("quantity"), item.kit(), json.writeValueAsString(items.terms(item, free)), r.id());
        }
    }

    ZoneId zone(UUID contract) { return ZoneId.of(db.fetchSingle("SELECT time_zone FROM rental.contract WHERE id = ?::uuid", contract).get(0, String.class)); }

    List<Hire> hires(UUID contract) {
        var zone = zone(contract);
        return db.resultQuery("""
                SELECT h.id, h.line_id, h.part_of, h.item_id, h.unit_id, u.name, h.quantity, h.kit, h.terms::text, h.starts_at, h.ends_at, h.out_at, h.back_at
                  FROM rental.hire h JOIN rental.contract_line l ON l.id = h.line_id LEFT JOIN rental.unit u ON u.id = h.unit_id WHERE h.contract_id = ?::uuid ORDER BY l.position""", contract)
                .fetch(r -> {
                    var terms = json.readValue(r.get(8, String.class), Terms.class);
                    return new Hire(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, UUID.class), terms.item(), r.get(5, String.class), r.get(6, Integer.class), r.get(7, Boolean.class), terms,
                            moment(r.get(9, OffsetDateTime.class), zone), moment(r.get(10, OffsetDateTime.class), zone), moment(r.get(11, OffsetDateTime.class), zone), moment(r.get(12, OffsetDateTime.class), zone));
                });
    }
    static ZonedDateTime moment(OffsetDateTime at, ZoneId zone) { return at == null ? null : at.atZoneSameInstant(zone); }
    static OffsetDateTime utc(ZonedDateTime at) { return at.toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC); }

    // ---- keeping a place

    void reserve(Rec r) {
        var contact = db.fetchSingle("SELECT name, blocked FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        if (contact.get(1, Boolean.class)) throw Problem.conflict(contact.get(0, String.class) + " is blocked.");
        if (r.is("state", "QUOTE")) take(r);
        var missing = missing(r.id());
        if (r.is("state", "WAITING") && !missing.isEmpty()) throw Problem.conflict("Still needed: " + String.join(", ", missing) + ".");
        records.getObject().set(CONTRACT, r.id(), Map.of("state", missing.isEmpty() ? "RESERVED" : "WAITING"), missing.isEmpty() ? "reserved" : "reserved, papers are missing");
    }

    /** Someone who may do so takes the risk. */
    void approve(Rec r) { records.getObject().set(CONTRACT, r.id(), Map.of("state", "RESERVED"), "approved without " + String.join(", ", missing(r.id()))); }

    /** Papers that the rented items ask for, and that are not accepted or end before the rental does. */
    List<String> missing(UUID contract) {
        return db.fetch("""
                SELECT DISTINCT k.name FROM rental.hire h JOIN rental.contract c ON c.id = h.contract_id JOIN rental.item_document d ON d.parent_id = h.item_id JOIN rental.document_kind k ON k.id = d.kind_id
                 WHERE h.contract_id = ?::uuid AND NOT EXISTS (SELECT 1 FROM rental.customer_document p WHERE p.contact_id = c.contact_id AND p.kind_id = k.id AND p.state = 'ACCEPTED' AND p.archived_at IS NULL AND (p.valid_until IS NULL OR p.valid_until >= c.end_date)) ORDER BY 1""", contract).getValues(0, String.class);
    }

    private void take(Rec r) {
        // Always in the same order, so two people who reserve at once never wait for each other.
        for (var h : hires(r.id()).stream().filter(h -> !h.kit()).sorted(java.util.Comparator.comparing((Hire h) -> h.item().toString()).thenComparing(h -> h.unit() == null)).toList()) {
            var item = items.get(h.item());
            db.fetch("SELECT 1 FROM rental.item WHERE id = ?::uuid FOR NO KEY UPDATE", item.id());
            var until = h.to().plusMinutes(h.terms().prepare());
            var unit = h.unit();
            if (item.unit() && unit == null) {
                unit = free(item.id(), h.from(), until, r.link("branchId"), end(r), r.id());
                if (unit == null) throw Problem.conflict("No " + item.name() + " is free at this time" + (r.link("branchId") == null ? "." : " in " + items.branch(r.link("branchId")) + "."));
                db.execute("UPDATE rental.contract_line SET unit_id = ?::uuid WHERE id = ?::uuid", unit, h.line());
                db.execute("UPDATE rental.hire SET unit_id = ?::uuid WHERE id = ?::uuid", unit, h.id());
            }
            else if (unit != null) fits(r, h, unit);
            hold(h, unit, h.from(), until);
        }
    }

    static UUID end(Rec r) { return r.link("returnBranchId") == null ? r.link("branchId") : r.link("returnBranchId"); }

    /** A unit has to stand where the rental starts, and must not be missed where its next one starts. */
    void fits(Rec r, Hire h, UUID unit) {
        if (!items.fits(unit, utc(h.from()), utc(h.to().plusMinutes(h.terms().prepare())), r.link("branchId"), end(r), r.id()))
            throw Problem.conflict(db.fetchSingle("SELECT name FROM rental.unit WHERE id = ?::uuid", unit).get(0, String.class) + " is in another branch at that time, or is needed in another one after it. Choose another unit, or plan a move.");
    }

    void hold(Hire h, UUID unit, ZonedDateTime from, ZonedDateTime until) {
        items.guarded(() -> db.execute("""
                INSERT INTO rental.taken (company_id, item_id, unit_id, quantity, during, starts_at, ends_at, contract_id, line_id)
                SELECT h.company_id, h.item_id, ?::uuid, h.quantity, tstzrange(?::timestamptz, ?::timestamptz), ?::timestamptz, h.ends_at, h.contract_id, h.line_id FROM rental.hire h WHERE h.id = ?::uuid""",
                unit, utc(from), utc(until), utc(from), h.id()), () -> h.text() + " is not free at this time.");
    }

    UUID free(UUID item, ZonedDateTime from, ZonedDateTime until, UUID start, UUID end, UUID contract) {
        var row = db.fetchOne("""
                SELECT u.id FROM rental.unit u WHERE u.item_id = ?::uuid AND u.state = 'READY' AND u.archived_at IS NULL
                   AND NOT EXISTS (SELECT 1 FROM rental.taken t WHERE t.unit_id = u.id AND t.during && tstzrange(?::timestamptz, ?::timestamptz)) AND rental.unit_fits(u.id, ?::timestamptz, ?::timestamptz, ?::uuid, ?::uuid, ?::uuid) ORDER BY u.name LIMIT 1""", item, utc(from), utc(until), utc(from), utc(until), start, end, contract);
        return row == null ? null : row.get(0, UUID.class);
    }

    /** How many pieces nobody has taken. */
    long count(Items.Item item, ZonedDateTime from, ZonedDateTime to, UUID start, UUID end) {
        var until = to.plusMinutes(item.prepare());
        if (item.kit()) return items.parts(item.id()).stream().mapToLong(p -> count(items.get(p.item()), from, to, start, end) / p.quantity()).min().orElse(0);
        if (item.unit()) return db.fetchSingle("SELECT count(*) FROM rental.unit u WHERE u.item_id = ?::uuid AND u.state = 'READY' AND u.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM rental.taken t WHERE t.unit_id = u.id AND t.during && tstzrange(?::timestamptz, ?::timestamptz)) AND rental.unit_fits(u.id, ?::timestamptz, ?::timestamptz, ?::uuid, ?::uuid, NULL)",
                item.id(), utc(from), utc(until), utc(from), utc(until), start, end).get(0, Long.class);
        return db.fetchSingle("SELECT greatest(stock - held - rental.most_taken(id, tstzrange(?::timestamptz, ?::timestamptz), NULL), 0) FROM rental.item WHERE id = ?::uuid", utc(from), utc(until), item.id()).get(0, Long.class);
    }

    private void giveBack(Rec r, String why) {
        db.execute("DELETE FROM rental.taken WHERE contract_id = ?::uuid", r.id());
        db.execute("UPDATE rental.signed SET void_at = now() WHERE contract_id = ?::uuid AND void_at IS NULL", r.id());
        links.stop(CONTRACT, r.id());
        charges.undoAll(r.id(), why);
    }

    private void end(Rec r, String state, String action) {
        var values = new HashMap<String, Object>(Map.of("state", state));
        values.put("signedAt", null);
        if (state.equals("QUOTE")) values.put("validUntil", companies.get().today().plusDays(settings.get().quoteDays()));
        records.getObject().set(CONTRACT, r.id(), values, action);
    }
    void again(Rec r) {
        giveBack(r, "The contract was opened again");
        end(r, "QUOTE", "opened again");
    }
    void cancel(Rec r) {
        giveBack(r, "The contract was cancelled");
        end(r, "CANCELLED", "cancelled");
        operators.cancelled(r.id());
    }

    // ---- the customer's answer

    void send(Rec r) {
        var to = db.fetchSingle("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        long days = Math.max(1, ChronoUnit.DAYS.between(companies.get().today(), r.date("validUntil")) + 1);
        links.send(CONTRACT, r.id(), Duration.ofDays(days), to.get(1, String.class), "Rental quote " + r.text("number"), "Hello " + to.get(0, String.class) + ",\n\nHere is your quote " + r.text("number") + ". You can accept it until " + companies.get().date(r.date("validUntil")) + ":");
    }
    boolean open(Rec r) { return r.is("state", "QUOTE") && !r.date("validUntil").isBefore(companies.get().today()); }
    void accepted(OpenDocument.Given g) { reserve(g.record()); }
    void declined(OpenDocument.Given g) { end(g.record(), "CANCELLED", "declined by " + g.name() + (g.note() == null || g.note().isBlank() ? "" : ": " + g.note())); }

    // ---- signing

    /** From here on the prices and rules stay as they are, and the rent is charged. */
    void sign(Rec r, String signer) {
        if (!r.is("state", "RESERVED")) throw Problem.conflict("Reserve this contract first.");
        if (r.get("signedAt") != null) throw Problem.conflict("This contract is signed already.");
        if (signer == null || signer.isBlank() || signer.length() > 200) throw Problem.invalidField("signer", "Enter who signs.");
        var hires = hires(r.id());
        var page = paper.make(r, hires, signer.strip());
        db.execute("INSERT INTO rental.signed (company_id, contract_id, page, hash, signer, made_by) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::uuid)", Actor.current().requireCompany(), r.id(), page, ContractPaper.hash(page), signer.strip(), Actor.current().userId());
        records.getObject().set(CONTRACT, r.id(), Map.of("signedAt", OffsetDateTime.now()), "signed by " + signer.strip());
        for (var h : hires) {
            var blocks = h.terms().blocks(h.from(), h.to());
            if (h.terms().free()) continue;
            charges.add(r.id(), h, "RENT", h.text(), h.from(), h.to(), round(Pricing.total(blocks)).multiply(BigDecimal.valueOf(h.quantity())), steps(blocks), null);
            if (oneWay(h) && r.number("onewayEach") != null) charges.add(r.id(), h, "ONEWAY", "Brought back to " + items.branch(end(r)) + ": " + h.text(), null, null, r.number("onewayEach"), List.of(), null);
        }
    }

    /** What somebody has to bring home again: each unit and each kit, but not what comes along with them. */
    static boolean oneWay(Hire h) { return h.partOf() == null && (h.unit() != null || h.kit()); }

    static List<Charges.Step> steps(List<Block> blocks) { return blocks.stream().map(b -> new Charges.Step(b.text(), b.count(), b.price(), b.amount())).toList(); }

    // ---- another end

    /** Extends or shortens everything that is not back yet, with the prices that were agreed. */
    void times(Rec r, LocalDate endDate, String endTime) {
        if (!List.of("RESERVED", "WAITING", "OUT").contains(r.text("state"))) throw Problem.conflict(r.is("state", "QUOTE") ? "Change the quote itself." : "Everything is back already.");
        if (endDate == null) throw Problem.invalidField("endDate", "Choose a day.");
        if (!Terms.clock(endTime)) throw Problem.invalidField("endTime", "Enter a time such as 09:00.");
        var to = at(endDate, endTime, zone(r.id()));
        if (r.is("state", "OUT") && to.isBefore(ZonedDateTime.now())) throw Problem.invalidField("endDate", "Choose a time that is still to come.");
        var total = BigDecimal.ZERO;
        for (var h : hires(r.id())) {
            if (h.back() != null || h.to().isEqual(to)) continue;
            if (!to.isAfter(h.from())) throw Problem.invalidField("endDate", "The end has to be after the start.");
            if (ChronoUnit.DAYS.between(h.from(), to) >= Pricing.MOST_DAYS) throw Problem.invalidField("endDate", "Use at most 5 years.");
            if (!h.kit()) items.guarded(() -> db.execute("UPDATE rental.taken SET during = tstzrange(lower(during), ?::timestamptz), ends_at = ?::timestamptz WHERE line_id = ?::uuid AND unit_id IS NOT DISTINCT FROM ?::uuid", utc(to.plusMinutes(h.terms().prepare())), utc(to), h.line(), h.unit()),
                    () -> h.text() + " is promised to someone else after " + companies.get().date(h.to().toLocalDate()) + " " + h.to().toLocalTime() + ".");
            db.execute("UPDATE rental.hire SET ends_at = ?::timestamptz WHERE id = ?::uuid", utc(to), h.id());
            if (h.terms().free()) continue;
            var blocks = h.terms().blocks(h.from(), to);
            if (blocks == null) throw Problem.invalidField("endDate", h.terms().item() + " has no price for this time.");
            var pieces = BigDecimal.valueOf(h.quantity());
            var before = round(Pricing.total(h.terms().blocks(h.from(), h.to()))).multiply(pieces);
            var after = round(Pricing.total(blocks)).multiply(pieces);
            total = total.add(after.subtract(before));
            if (r.get("signedAt") == null) db.execute("UPDATE rental.contract_line SET amount = ? WHERE id = ?::uuid", after, h.line());
            else if (after.compareTo(before) != 0) {
                boolean longer = to.isAfter(h.to());
                var steps = new ArrayList<>(steps(blocks));
                steps.add(new Charges.Step("Agreed before, until " + companies.get().date(h.to().toLocalDate()) + " " + h.to().toLocalTime(), 1, round(before.divide(pieces, 10, java.math.RoundingMode.HALF_UP)).negate(), round(before.divide(pieces, 10, java.math.RoundingMode.HALF_UP)).negate()));
                charges.add(r.id(), h, longer ? "EXTENSION" : "SHORTER", (longer ? "Extended: " : "Shortened: ") + h.text(), h.to(), to, after.subtract(before), steps, null);
            }
        }
        var values = new HashMap<String, Object>(Map.of("endDate", endDate, "endTime", endTime, "rent", r.number("rent").add(total)));
        var cover = charges.cover(r.id());
        if (cover != null) values.put("coverPrice", round(r.number("rent").add(total).multiply(cover.percent()).movePointLeft(2)));
        records.getObject().set(CONTRACT, r.id(), values, "now until " + companies.get().date(endDate) + " " + endTime);
    }

    void close(Rec r) {
        operators.checkDone(r.id());
        charges.checkSettled(r.id());
        records.getObject().set(CONTRACT, r.id(), Map.of("state", "CLOSED"), "closed");
    }

    /** Quotes that nobody accepted in time. */
    void daily(LocalDate today) {
        for (var id : db.fetch("SELECT id FROM rental.contract WHERE state = 'QUOTE' AND valid_until < ?::date AND archived_at IS NULL ORDER BY id", today).getValues(0, UUID.class)) {
            var r = records.getObject().lock(CONTRACT, id);
            links.stop(CONTRACT, id);
            end(r, "CANCELLED", "ended without an answer");
        }
    }
}
