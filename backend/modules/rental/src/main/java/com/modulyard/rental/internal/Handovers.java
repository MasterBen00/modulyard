package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Photo;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Giving things out, taking them back, and changing one for another on the way. */
@Component
class Handovers {

    static final String WORK = "rental.contracts.handover";

    record Check(String about, String text, Boolean good, String note) {}
    /** @param hire the line it shows, or null for all of it; @param content base64 */
    record Shot(UUID hire, String content) {}
    record Piece(UUID hire, int damaged, int missing, String note) {}
    /** @param key made by the browser, so sending again changes nothing; @param at when it happened, null for now; @param pieces only for a return: what comes back now; @param branch only for a return: where it is brought back, null for where it was agreed */
    record Handover(UUID key, OffsetDateTime at, String person, String note, List<Piece> pieces, List<Check> checks, List<Shot> photos, String signature, List<Readings.Reading> readings, UUID branch) {}
    record Swap(UUID key, UUID hire, UUID unit, String reason, String oldState, BigDecimal amount, Readings.Reading came, Readings.Reading left) {}

    private record Kept(Photo photo, String kind, UUID hire) {}

    private final DSLContext db;
    private final Readings readings;
    private final TransactionTemplate transaction;
    private final Records records;
    private final FileContents files;
    private final Contracts contracts;
    private final Charges charges;
    private final Items items;
    private final Access access;

    Handovers(DSLContext db, Readings readings, TransactionTemplate transaction, Records records, FileContents files, Contracts contracts, Charges charges, Items items, Access access) {
        this.db = db;
        this.readings = readings;
        this.transaction = transaction;
        this.records = records;
        this.files = files;
        this.contracts = contracts;
        this.charges = charges;
        this.items = items;
        this.access = access;
    }

    /** Stores the pictures first and removes them again when nothing came of it. Not inside a transaction. */
    private void once(UUID contract, UUID key, List<Shot> photos, String signature, BiConsumer<Rec, List<Kept>> work) {
        Actor.current().require(WORK);
        if (key == null) throw Problem.invalid("Send a key with this.");
        if (photos != null && photos.size() > 30) throw Problem.invalidField("photos", "Add at most 30 photos.");
        var kept = new ArrayList<Kept>();
        if (photos != null) for (var p : photos) kept.add(new Kept(Photo.of(p.content()), "PHOTO", p.hire()));
        if (signature != null) kept.add(new Kept(Photo.of(signature), "SIGNATURE", null));
        var company = Actor.current().requireCompany();
        boolean used = false;
        try {
            for (var k : kept) files.save(company, k.photo().id(), k.photo().content(), k.photo().type());
            used = Boolean.TRUE.equals(transaction.execute(t -> {
                var r = records.lock(CONTRACT, contract);
                access.edit(CONTRACT, r);
                if (db.execute("INSERT INTO rental.phone_action (company_id, key, contract_id) VALUES (?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", company, key, contract) == 0) return false;
                work.accept(r, kept);
                return true;
            }));
        } finally {
            if (!used) for (var k : kept) files.delete(company, k.photo().id());
        }
    }

    private UUID write(Rec r, String kind, ZonedDateTime at, String person, String note, List<Map<String, Object>> lines, List<Check> checks) {
        var values = new HashMap<String, Object>(Map.of("name", (kind.equals("OUT") ? "Handed over, " : kind.equals("BACK") ? "Returned, " : "Swapped, ") + r.text("number"), "contractId", r.id(), "kind", kind, "at", at.toOffsetDateTime(), "lines", lines));
        values.put("person", person);
        values.put("note", note);
        values.put("checks", checks.stream().map(c -> {
            var line = new HashMap<String, Object>(Map.of("about", c.about(), "text", c.text(), "good", c.good()));
            line.put("note", c.note());
            return line;
        }).toList());
        return Actor.withModuleRights(() -> records.make(HANDOVER, values));
    }

    private static Map<String, Object> line(Contracts.Hire h, UUID unit, int damaged, int missing, String note) {
        var line = new HashMap<String, Object>(Map.of("itemId", h.item(), "quantity", h.quantity(), "damaged", damaged, "missing", missing));
        line.put("unitId", unit);
        line.put("note", note);
        return line;
    }

    private void pictures(Rec r, UUID handover, List<Kept> kept, Map<UUID, Contracts.Hire> hires, Map<UUID, UUID> damages) {
        for (var k : kept) {
            var h = k.hire() == null ? null : hires.get(k.hire());
            db.execute("INSERT INTO rental.picture (id, company_id, contract_id, handover_id, damage_id, kind, about, content_type, size) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?)",
                    k.photo().id(), Actor.current().requireCompany(), r.id(), handover, h == null ? null : damages.get(h.id()), k.kind(), h == null ? null : h.text(), k.photo().type(), k.photo().content().length);
        }
    }

    private static String line(String text) { return text == null || text.isBlank() ? null : text.strip().substring(0, Math.min(2000, text.strip().length())); }

    record Asked(String about, String text) {}
    /** The points to look at for these things. */
    List<Asked> asked(List<Contracts.Hire> hires, String moment) {
        var found = new ArrayList<Asked>();
        for (var h : hires) for (var text : db.fetch("SELECT text FROM rental.item_check WHERE parent_id = ?::uuid AND moment IN (?, 'BOTH') ORDER BY position", h.item(), moment).getValues(0, String.class)) found.add(new Asked(h.text(), text));
        return found;
    }

    private void checked(List<Contracts.Hire> hires, String moment, Handover h) {
        var given = h.checks() == null ? List.<Check>of() : h.checks();
        for (var a : asked(hires, moment)) {
            var c = given.stream().filter(g -> a.about().equals(g.about()) && a.text().equals(g.text())).findFirst().orElse(null);
            if (c == null || c.good() == null) throw Problem.invalidField("checks", "Answer “" + a.text() + "” for " + a.about() + ".");
            if (!c.good() && line(c.note()) == null) throw Problem.invalidField("checks", "Write down what is wrong: “" + a.text() + "”, " + a.about() + ".");
        }
        if ((h.photos() == null || h.photos().isEmpty()) && hires.stream().anyMatch(x -> db.fetchSingle("SELECT photos FROM rental.item WHERE id = ?::uuid", x.item()).get(0, Boolean.class))) throw Problem.invalidField("photos", "Add at least one photo.");
        if (line(h.person()) == null) throw Problem.invalidField("person", "Enter who " + (moment.equals("OUT") ? "receives it." : "brings it back."));
    }

    private ZonedDateTime when(Rec r, OffsetDateTime at, ZonedDateTime earliest) {
        var now = ZonedDateTime.now(contracts.zone(r.id()));
        if (at == null) return now;
        var given = at.atZoneSameInstant(now.getZone());
        if (given.isAfter(now.plusMinutes(5))) throw Problem.invalidField("at", "This is still to come.");
        if (given.isBefore(earliest)) throw Problem.invalidField("at", "This is before " + (earliest.isBefore(now.minusDays(6)) ? "last week." : "it was handed over."));
        return given;
    }

    void out(UUID contract, Handover h) {
        once(contract, h.key(), h.photos(), h.signature(), (r, kept) -> {
            if (!r.is("state", "RESERVED")) throw Problem.conflict(r.is("state", "WAITING") ? "Papers are missing: " + String.join(", ", contracts.missing(contract)) + "." : r.is("state", "QUOTE") ? "Reserve this contract first." : "This was handed over already.");
            if (db.fetchOne("""
                    SELECT 1 FROM rental.recovery_move m
                      JOIN rental.block b ON b.company_id = m.company_id AND b.id = m.block_id
                      JOIN rental.unit u ON u.company_id = m.company_id AND u.id = m.unit_id
                      JOIN rental.hire h ON h.company_id = m.company_id AND h.contract_id = m.contract_id AND h.unit_id = m.unit_id
                     WHERE m.contract_id = ?::uuid AND (b.state <> 'ENDED' OR u.branch_id IS DISTINCT FROM m.to_branch_id)
                       AND NOT EXISTS (SELECT 1 FROM rental.recovery_move newer
                           WHERE newer.contract_id = m.contract_id AND newer.unit_id = m.unit_id AND newer.block_id > m.block_id)
                     LIMIT 1
                    """, contract) != null)
                throw Problem.conflict("Confirm the unit's arrival at the pickup branch before handing it over.");
            var at = when(r, h.at(), ZonedDateTime.now().minusDays(7));
            var all = contracts.hires(contract);
            var real = all.stream().filter(x -> !x.kit()).toList();
            checked(real, "OUT", h);
            if (r.get("signedAt") == null) {
                if (kept.stream().noneMatch(k -> k.kind().equals("SIGNATURE"))) throw Problem.invalidField("signature", "Let the customer sign.");
                contracts.sign(r, h.person());
            }
            for (var x : real) readings.left(x, x.unit(), Readings.of(h.readings(), x.id()));
            for (var x : all) {
                items.guarded(() -> db.execute("UPDATE rental.hire SET out_at = ?::timestamptz WHERE id = ?::uuid", Contracts.utc(at), x.id()), () -> x.text() + " is still with another customer.");
                if (!x.kit() && at.isBefore(x.from())) items.guarded(() -> db.execute("UPDATE rental.taken SET during = tstzrange(?::timestamptz, upper(during)) WHERE line_id = ?::uuid", Contracts.utc(at), x.line()), () -> x.text() + " is with someone else or being prepared until this rental starts.");
            }
            var handover = write(r, "OUT", at, line(h.person()), line(h.note()), real.stream().map(x -> line(x, x.unit(), 0, 0, null)).toList(), h.checks() == null ? List.of() : h.checks());
            pictures(r, handover, kept, real.stream().collect(Collectors.toMap(Contracts.Hire::id, x -> x)), Map.of());
            records.set(CONTRACT, contract, Map.of("state", "OUT"), "handed over to " + line(h.person()));
        });
    }

    void back(UUID contract, Handover h) {
        once(contract, h.key(), h.photos(), h.signature(), (r, kept) -> {
            if (!r.is("state", "OUT")) throw Problem.conflict("Nothing of this contract is with the customer.");
            var all = contracts.hires(contract).stream().collect(Collectors.toMap(Contracts.Hire::id, x -> x, (a, b) -> a, java.util.LinkedHashMap::new));
            var pieces = h.pieces() == null ? List.<Piece>of() : h.pieces();
            if (pieces.isEmpty()) throw Problem.invalidField("pieces", "Choose what comes back.");
            var now = new ArrayList<Contracts.Hire>();
            for (var p : pieces) {
                var x = all.get(p.hire());
                if (x == null || x.kit() || x.back() != null || now.contains(x)) throw Problem.conflict("Part of this is back already. Load the page again.");
                if (p.damaged() < 0 || p.missing() < 0 || p.damaged() + p.missing() > x.quantity()) throw Problem.invalidField("pieces", "More pieces of " + x.text() + " are damaged or missing than there were.");
                if (p.damaged() + p.missing() > 0 && line(p.note()) == null) throw Problem.invalidField("pieces", "Write down what is wrong with " + x.text() + ".");
                now.add(x);
            }
            var at = when(r, h.at(), now.stream().map(Contracts.Hire::out).max(java.util.Comparator.naturalOrder()).orElseThrow());
            checked(now, "BACK", h);
            var place = h.branch() == null || r.link("branchId") == null ? Contracts.end(r) : h.branch();
            if (h.branch() != null && items.branches().stream().noneMatch(b -> b.id().equals(h.branch()))) throw Problem.invalidField("branch", "Choose one from the list.");
            var lines = new ArrayList<Map<String, Object>>();
            var damages = new HashMap<UUID, UUID>();
            for (var p : pieces) {
                var x = all.get(p.hire());
                lines.add(line(x, x.unit(), p.damaged(), p.missing(), line(p.note())));
                returned(r, x, at);
                if (p.missing() < x.quantity()) elsewhere(r, x, place);
                if (p.missing() == 0) items.arrived(x.unit(), place);
                // Nobody can read the meter of something that is lost.
                if (p.missing() == 0) {
                    readings.came(x, Readings.of(h.readings(), x.id()), at);
                    readings.charge(r, x, at);
                }
                if (p.damaged() > 0) damages.put(x.id(), broken(r, x, "DAMAGE", p.damaged(), p.note()));
                if (p.missing() > 0) {
                    var id = broken(r, x, "MISSING", p.missing(), p.note());
                    damages.putIfAbsent(x.id(), id);
                }
            }
            // A kit is back when everything in it is.
            for (var k : all.values()) if (k.kit() && k.back() == null && db.fetchOne("SELECT 1 FROM rental.hire WHERE contract_id = ?::uuid AND part_of = ?::uuid AND back_at IS NULL LIMIT 1", contract, k.line()) == null) { returned(r, k, at); elsewhere(r, k, place); }
            var handover = write(r, "BACK", at, line(h.person()), line(h.note()), lines, h.checks() == null ? List.of() : h.checks());
            pictures(r, handover, kept, all, damages);
            boolean done = db.fetchOne("SELECT 1 FROM rental.hire WHERE contract_id = ?::uuid AND back_at IS NULL LIMIT 1", contract) == null;
            records.set(CONTRACT, contract, done ? Map.of("state", "BACK") : Map.of(), done ? "everything is back" : "partly returned");
        });
    }

    /** Brought back to another branch than agreed: the difference is charged, or given back. A way without a price costs nothing by itself. */
    private void elsewhere(Rec r, Contracts.Hire x, UUID place) {
        if (place == null || place.equals(Contracts.end(r)) || !Contracts.oneWay(x)) return;
        var price = items.oneWay(r.link("branchId"), place);
        if (price == null) return;
        var agreed = r.number("onewayEach") == null ? BigDecimal.ZERO : r.number("onewayEach");
        charges.add(r.id(), x, "ONEWAY", "Brought back to " + items.branch(place) + " instead of " + items.branch(Contracts.end(r)) + ": " + x.text(), null, null, price.subtract(agreed), List.of(), null);
    }

    private void returned(Rec r, Contracts.Hire x, ZonedDateTime at) {
        db.execute("UPDATE rental.hire SET back_at = ?::timestamptz WHERE id = ?::uuid", Contracts.utc(at), x.id());
        if (!x.kit()) {
            // Free again after its preparation time. A late return cannot push away the next customer in here, so the time ends where theirs begins.
            db.execute("""
                    UPDATE rental.taken t SET during = tstzrange(lower(t.during), greatest(lower(t.during) + interval '1 second', CASE WHEN ?::timestamptz <= upper(t.during) OR t.unit_id IS NULL THEN least(?::timestamptz, upper(t.during))
                        ELSE least(?::timestamptz, coalesce((SELECT min(lower(n.during)) FROM rental.taken n WHERE n.unit_id = t.unit_id AND n.id <> t.id AND lower(n.during) >= upper(t.during)), ?::timestamptz)) END))
                     WHERE t.line_id = ?::uuid AND t.unit_id IS NOT DISTINCT FROM ?::uuid""", free(x, at), free(x, at), free(x, at), free(x, at), x.line(), x.unit());
        }
        if (x.terms().free()) return;
        var pieces = BigDecimal.valueOf(x.quantity());
        if (at.isBefore(x.to()) && x.terms().early().equals("RECALCULATE")) {
            var agreed = contracts.round(Pricing.total(x.terms().blocks(x.from(), x.to())));
            var end = at.isAfter(x.from()) ? at : x.from().plusMinutes(1);
            var blocks = x.terms().blocks(x.from(), end);
            var used = blocks == null ? agreed : contracts.round(Pricing.total(blocks));
            if (used.compareTo(agreed) < 0) {
                var steps = new ArrayList<>(Contracts.steps(blocks));
                steps.add(new Charges.Step("Agreed until the planned end", 1, agreed.negate(), agreed.negate()));
                charges.add(r.id(), x, "EARLY", "Back early: " + x.text(), at, x.to(), used.subtract(agreed).multiply(pieces), steps, null);
            }
        }
        var late = x.terms().late(x.to(), at);
        if (late.amount().signum() > 0) charges.add(r.id(), x, "LATE", "Late return: " + x.text(), x.to(), at, contracts.round(late.amount()).multiply(pieces), late.steps().stream().map(s -> new Charges.Step(s.text(), 1, s.amount(), s.amount())).toList(), null);
    }
    private static OffsetDateTime free(Contracts.Hire x, ZonedDateTime at) { return Contracts.utc(at.plusMinutes(x.terms().prepare())); }

    /** Starts a damage case, and keeps the piece back so nobody gets it. */
    private UUID broken(Rec r, Contracts.Hire x, String kind, int quantity, String note) {
        var values = new HashMap<String, Object>(Map.of("contractId", r.id(), "kind", kind, "itemId", x.item(), "quantity", quantity, "reason", note.strip()));
        values.put("unitId", x.unit());
        values.put("taxGroupId", x.terms().taxGroup());
        if (kind.equals("MISSING") && x.terms().worth() != null && x.terms().worth().signum() > 0) values.put("amount", x.terms().worth().multiply(BigDecimal.valueOf(quantity)));
        var id = Actor.withModuleRights(() -> records.make(DAMAGE, values));
        if (x.unit() != null) records.set(UNIT, x.unit(), Map.of("state", kind.equals("DAMAGE") ? "REPAIR" : "HOLD"), kind.equals("DAMAGE") ? "came back damaged" : "did not come back");
        else {
            int held = db.fetchSingle("SELECT held FROM rental.item WHERE id = ?::uuid FOR NO KEY UPDATE", x.item()).get(0, Integer.class);
            records.set(ITEM, x.item(), Map.of("held", held + quantity), quantity + (kind.equals("DAMAGE") ? " came back damaged" : " did not come back"));
        }
        return id;
    }

    /** @param rent what the rent was, for the time until now; @param counts how much of it counts; @param pay what is left to pay for it */
    record Purchase(String text, BigDecimal price, BigDecimal rent, BigDecimal counts, BigDecimal pay) {}

    /** The customer keeps it. The rent stops now, and the part of it that was agreed counts for the price. */
    Purchase buy(UUID contract, UUID hire) {
        var r = records.lock(CONTRACT, contract);
        if (!r.is("state", "OUT")) throw Problem.conflict("Nothing of this contract is with the customer.");
        var all = contracts.hires(contract);
        var x = all.stream().filter(h -> h.id().equals(hire)).findFirst().orElseThrow(Problem::notFound);
        if (x.back() != null) throw Problem.conflict("This is back already, or it was bought.");
        if (x.out() == null || x.kit() || x.partOf() != null || x.terms().buyPrice() == null) throw Problem.conflict("This contract has no price to keep " + x.text() + ".");
        if (x.unit() != null && db.fetchOne("SELECT 1 FROM rental.hire h JOIN rental.contract c ON c.id = h.contract_id WHERE h.unit_id = ?::uuid AND h.id <> ?::uuid AND h.out_at IS NULL AND c.state IN ('WAITING', 'RESERVED') LIMIT 1", x.unit(), x.id()) != null)
            throw Problem.conflict(x.text() + " is promised to another customer. Give them another unit first.");
        if (x.unit() != null && db.fetchOne("SELECT 1 FROM rental.hired_in WHERE ?::uuid = ANY(units) LIMIT 1", x.unit()) != null) throw Problem.conflict(x.text() + " belongs to another company.");
        var now = ZonedDateTime.now(x.from().getZone());
        returned(r, x, now);
        var rent = db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM rental.charge WHERE contract_id = ?::uuid AND line_id = ?::uuid AND kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY')", contract, x.line()).get(0, BigDecimal.class).max(BigDecimal.ZERO);
        var price = x.terms().buyPrice().multiply(BigDecimal.valueOf(x.quantity()));
        var counts = x.terms().rentCounts() == null ? BigDecimal.ZERO : contracts.round(rent.multiply(x.terms().rentCounts()).movePointLeft(2)).min(price);
        var pay = price.subtract(counts);
        var steps = new ArrayList<>(List.of(new Charges.Step("Price to keep it", x.quantity(), x.terms().buyPrice(), price)));
        if (counts.signum() > 0) steps.add(new Charges.Step(x.terms().rentCounts().stripTrailingZeros().toPlainString() + "% of the rent counts", 1, counts.negate(), counts.negate()));
        charges.row(contract, x.line(), x.item(), x.unit(), "BUY", "Bought: " + x.text(), null, null, x.quantity(), pay, steps, null, x.terms().taxGroup(), null);
        if (x.unit() != null) records.set(UNIT, x.unit(), Map.of("state", "RETIRED"), "bought by the customer, " + r.text("number"));
        else {
            int left = db.fetchSingle("SELECT stock FROM rental.item WHERE id = ?::uuid FOR NO KEY UPDATE", x.item()).get(0, Integer.class) - x.quantity();
            if (db.fetchSingle("SELECT rental.most_taken(?::uuid, tstzrange(now() + interval '1 minute', NULL), NULL)", x.item()).get(0, Long.class) > left) throw Problem.conflict("These pieces are promised to other customers.");
            records.set(ITEM, x.item(), Map.of("stock", left), x.quantity() + " bought by the customer, " + r.text("number"));
        }
        boolean done = db.fetchOne("SELECT 1 FROM rental.hire WHERE contract_id = ?::uuid AND back_at IS NULL LIMIT 1", contract) == null;
        records.set(CONTRACT, contract, done ? Map.of("state", "BACK") : Map.of(), x.text() + " was bought");
        return new Purchase(x.text(), price, rent, counts, pay);
    }

    /** Another unit of the same item for the rest of the time. */
    void swap(UUID contract, Swap s) {
        once(contract, s.key(), null, null, (r, kept) -> {
            var x = contracts.hires(contract).stream().filter(h -> h.id().equals(s.hire()) && h.unit() != null && h.back() == null).findFirst().orElseThrow(Problem::notFound);
            if (!List.of("WAITING", "RESERVED", "OUT").contains(r.text("state"))) throw Problem.conflict(r.is("state", "QUOTE") ? "Change the quote itself." : "Everything is back already.");
            if (s.unit() == null || s.unit().equals(x.unit())) throw Problem.invalidField("unit", "Choose another unit.");
            if (line(s.reason()) == null) throw Problem.invalidField("reason", "Write down why.");
            if (s.oldState() != null && !List.of("READY", "REPAIR", "HOLD").contains(s.oldState())) throw Problem.invalidField("oldState", "Choose one.");
            var unit = db.fetchOne("SELECT name FROM rental.unit WHERE id = ?::uuid AND item_id = ?::uuid AND archived_at IS NULL", s.unit(), x.item());
            if (unit == null) throw Problem.invalidField("unit", "Choose a unit of the same item.");
            boolean out = x.out() != null;
            var now = ZonedDateTime.now(x.from().getZone());
            if (out) {
                readings.came(x, s.came(), now);
                readings.left(x, s.unit(), s.left());
            }
            var from = out ? now : x.from();
            if (out) db.execute("UPDATE rental.taken SET during = tstzrange(lower(during), greatest(?::timestamptz, lower(during) + interval '1 second')) WHERE line_id = ?::uuid AND unit_id = ?::uuid", free(x, now), x.line(), x.unit());
            else db.execute("DELETE FROM rental.taken WHERE line_id = ?::uuid", x.line());
            var until = x.to().plusMinutes(x.terms().prepare());
            if (!out) contracts.fits(r, x, s.unit());
            contracts.hold(x, s.unit(), from, until.isAfter(from) ? until : from.plusMinutes(x.terms().prepare() + 1));
            db.execute("UPDATE rental.contract_line SET unit_id = ?::uuid WHERE id = ?::uuid", s.unit(), x.line());
            items.guarded(() -> db.execute("UPDATE rental.hire SET unit_id = ?::uuid WHERE id = ?::uuid", s.unit(), x.id()), () -> unit.get(0, String.class) + " is still with another customer.");
            if (s.oldState() != null && !s.oldState().equals("READY")) records.set(UNIT, x.unit(), Map.of("state", s.oldState()), "swapped on " + r.text("number"));
            var words = x.unitName() + " for " + unit.get(0, String.class);
            if (out) write(r, "SWAP", now, null, words + ": " + s.reason().strip(), List.of(line(x, x.unit(), 0, 0, "Back"), line(x, s.unit(), 0, 0, "Out")), List.of());
            if (s.amount() != null && s.amount().signum() != 0) {
                Actor.current().require(Money.CHARGE);
                if (r.get("signedAt") == null) throw Problem.invalidField("amount", "Charge something after the contract is signed.");
                charges.add(r.id(), x, "SWAP", "Swapped " + words, now, x.to(), contracts.round(s.amount()), List.of(), s.reason().strip());
            }
            records.set(CONTRACT, contract, Map.of(), "swapped " + words + ": " + s.reason().strip());
        });
    }

    /** More proof for a damage case, such as a photo of the repair. */
    void picture(UUID damage, String content) {
        var photo = Photo.of(content);
        var company = Actor.current().requireCompany();
        files.save(company, photo.id(), photo.content(), photo.type());
        boolean kept = false;
        try {
            transaction.executeWithoutResult(t -> {
                var d = records.lock(DAMAGE, damage);
                access.edit(DAMAGE, d);
                db.execute("INSERT INTO rental.picture (id, company_id, contract_id, damage_id, kind, content_type, size) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, 'PHOTO', ?, ?)", photo.id(), company, d.link("contractId"), damage, photo.type(), photo.content().length);
            });
            kept = true;
        } finally {
            if (!kept) files.delete(company, photo.id());
        }
    }
}
