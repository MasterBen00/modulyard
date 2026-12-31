package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The register itself, and who has each asset where. A part has no holder and place of its own: it is where the asset is that it belongs to.
 * Whoever changes an asset locks its row first, then other things, and the books last.
 */
@Component
class Holding {

    static final String GIVE = "assets.assignment.give";
    /** Every asset with the one it belongs to in the end, which is itself for most. */
    static final String TOP = "top AS (SELECT id, id AS root FROM assets.asset WHERE parent_id IS NULL UNION ALL SELECT a.id, top.root FROM assets.asset a JOIN top ON a.parent_id = top.id)";
    private static final List<String> CONDITIONS = List.of("NEW", "GOOD", "WORN", "DAMAGED");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};

    /** @param from the assignment the person was looking at, so two people who hand over at the same moment do not undo each other */
    record HandOver(UUID from, UUID holderId, UUID holderContactId, UUID placeId, LocalDate dueBackOn, String condition, String note, String signedBy, String signature) {}

    record Line(UUID id, String kind, String holder, String place, OffsetDateTime from, OffsetDateTime until, LocalDate dueBackOn, String condition, String note, String signedBy, boolean signed) {}
    record Link(UUID id, String number, String name) {}
    /** @param now the open assignment, for a part that of the asset it belongs to; @param partOf that asset, or null */
    record View(Line now, UUID placeId, Link partOf, List<Link> parts, List<Line> history, boolean canGive) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Numbers numbers;
    private final Company.Current companies;

    Holding(DSLContext db, ObjectProvider<Records> records, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.numbers = numbers;
        this.companies = companies;
    }

    // ---- the register

    void check(Draft d) {
        boolean disposed = !d.isNew() && d.before().is("state", "DISPOSED");
        var parent = d.link("parentId");
        var before = d.isNew() ? null : d.before().link("parentId");
        if (parent != null && !parent.equals(before)) {
            attach(d, parent);
            d.set("placeId", null);
        } else if (parent == null && before != null) {
            // Taken off, it stays where the whole was.
            if (d.get("placeId") == null) d.set("placeId", db.fetchSingle("WITH RECURSIVE " + TOP + " SELECT r.place_id FROM top JOIN assets.asset r ON r.id = top.root WHERE top.id = ?::uuid", before).get(0, UUID.class));
        } else if (!d.isNew() && !java.util.Objects.equals(d.get("placeId"), d.before().get("placeId"))) {
            d.problem("placeId", parent != null ? "This is part of another asset, so it is where that one is." : "Use Hand over, so the history stays right.");
        }
        if (d.isNew()) d.setIfEmpty("condition", "GOOD");
        for (var name : List.of("name", "serial")) if (d.text(name) != null && d.text(name).length() > 200) d.problem(name, "Use at most 200 letters.");
        if (d.get("warrantyUntil") != null && d.get("boughtOn") != null && d.date("warrantyUntil").isBefore(d.date("boughtOn"))) d.problem("warrantyUntil", "This is before the day it was bought.");
        if (d.isNew() && !disposed && d.problems().isEmpty()) d.set("number", numbers.next("AST", companies.get().today()));
    }

    /** Holds every asset above, so nobody can make a circle or dispose of one of them meanwhile. Waiting could end in a deadlock, so it does not wait. */
    private void attach(Draft d, UUID parent) {
        if (!d.isNew() && d.before().is("state", "GIVEN")) {
            d.problem("parentId", "Someone has this asset. Take it back first.");
            return;
        }
        for (UUID at = parent; at != null; ) {
            if (!d.isNew() && at.equals(d.before().id())) {
                d.problem("parentId", "An asset cannot be part of itself.");
                return;
            }
            var row = db.fetchOne("SELECT parent_id, state FROM assets.asset WHERE id = ?::uuid FOR SHARE SKIP LOCKED", at);
            if (row == null) {
                if (db.fetchOne("SELECT 1 FROM assets.asset WHERE id = ?::uuid LIMIT 1", at) == null) d.problem("parentId", "Choose one from the list.");
                else throw Problem.conflict("Someone is changing that asset right now. Try again.");
                return;
            }
            if (row.get(1, String.class).equals("DISPOSED")) {
                d.problem("parentId", "That asset was sold or disposed.");
                return;
            }
            at = row.get(0, UUID.class);
        }
    }

    /** Keeps the open assignment in step with a new asset, and with one that became a part or stopped being one. */
    void saved(Rec r) {
        if (r.is("state", "DISPOSED")) return;
        var open = current(r.id());
        if (r.get("parentId") != null) {
            if (open != null) end(open);
        } else if (open == null) add(r, "START", new HandOver(null, null, null, r.link("placeId"), null, r.text("condition"), null, null, null), null);
    }

    void archive(Rec r) {
        if (r.is("state", "GIVEN")) throw Problem.conflict("Someone has this asset. Take it back first.");
        if (r.number("cost") != null && r.number("cost").signum() > 0) throw Problem.conflict("This asset has a value in the books. Sell or dispose of it instead.");
        if (db.fetchOne("SELECT 1 FROM assets.asset WHERE parent_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("Other assets are part of this one. Take them off first.");
    }

    void checkPlace(Draft d) {
        if (d.isNew() || d.get("parentId") == null) return;
        // One at a time, so two moves together cannot make a circle.
        db.execute("SELECT pg_advisory_xact_lock(hashtext('assets.place'), hashtext(?))", Actor.current().requireCompany().toString());
        if (below(d.before().id()).contains(d.link("parentId"))) d.problem("parentId", "A place cannot be inside itself.");
    }

    void archivePlace(Rec r) {
        if (db.fetchOne("SELECT 1 FROM assets.asset WHERE place_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("There are still assets here. Move them first.");
        if (db.fetchOne("SELECT 1 FROM assets.place WHERE parent_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("There are places inside this one. Archive or move them first.");
    }

    /** The place itself and every place inside it. */
    List<UUID> below(UUID place) {
        return db.fetch("WITH RECURSIVE down AS (SELECT id FROM assets.place WHERE id = ?::uuid UNION SELECT p.id FROM assets.place p JOIN down ON p.parent_id = down.id) SELECT id FROM down", place).getValues(0, UUID.class);
    }

    // ---- handing over

    private UUID current(UUID asset) {
        var row = db.fetchOne("SELECT id FROM assets.assignment WHERE asset_id = ?::uuid AND ended_at IS NULL", asset);
        return row == null ? null : row.get(0, UUID.class);
    }

    // The clock and not the start of the transaction, which may lie before that of someone we waited for.
    private void end(UUID assignment) { db.execute("UPDATE assets.assignment SET ended_at = clock_timestamp(), version = version + 1, updated_at = now() WHERE id = ?::uuid", assignment); }

    private void add(Rec asset, String kind, HandOver h, byte[] signature) {
        var me = Actor.current().userId();
        db.execute("""
                INSERT INTO assets.assignment (company_id, name, asset_id, kind, place_id, holder_id, holder_contact_id, started_at, due_back_on, condition, note, signed_by, signature, owner_id, created_by)
                VALUES (?::uuid, ?, ?::uuid, ?, ?::uuid, ?::uuid, ?::uuid, clock_timestamp(), ?::date, ?, ?, ?, ?::bytea, ?::uuid, ?::uuid)""",
                Actor.current().requireCompany(), asset.text("number") + ", " + asset.text("name"), asset.id(), kind, h.placeId(), h.holderId(), h.holderContactId(), h.dueBackOn(), h.condition(), h.note(), h.signedBy(), signature, me, me);
    }

    /** @param asset locked */
    void handOver(Rec asset, HandOver h) {
        var id = current(asset.id());
        if (asset.is("state", "DISPOSED")) throw Problem.conflict("This asset was sold or disposed. It cannot be handed over any more.");
        if (asset.get("stoppedBecause") != null) throw Problem.conflict("Nobody may use this now: " + asset.text("stoppedBecause"));
        if (asset.archived()) throw Problem.conflict("Restore this asset first.");
        if (asset.get("parentId") != null) throw Problem.conflict("This is part of " + asset.labels().get("parentId") + ". Hand that one over, or take this off it first.");
        if (h.from() != null && !h.from().equals(id)) throw Problem.conflict("Someone else just handed this over. Reload to see who has it now.");
        if (h.holderId() != null && h.holderContactId() != null) throw Problem.invalidField("holderId", "One person at a time. Choose someone from the company or a contact.");
        boolean given = h.holderId() != null || h.holderContactId() != null;
        if (!given && h.placeId() == null) throw Problem.invalidField("placeId", "Say where it is now.");
        if (h.holderId() != null && db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", h.holderId()) == null) throw Problem.invalidField("holderId", "Choose one from the list.");
        if (h.holderContactId() != null && db.fetchOne("SELECT 1 FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", h.holderContactId()) == null) throw Problem.invalidField("holderContactId", "Choose one from the list.");
        if (h.placeId() != null && db.fetchOne("SELECT 1 FROM assets.place WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", h.placeId()) == null) throw Problem.invalidField("placeId", "Choose one from the list.");
        if (h.condition() != null && !CONDITIONS.contains(h.condition())) throw Problem.invalidField("condition", "Choose one from the list.");
        if (h.dueBackOn() != null && !given) throw Problem.invalidField("dueBackOn", "Nobody has it, so it cannot come back.");
        if (h.dueBackOn() != null && h.dueBackOn().isBefore(companies.get().today())) throw Problem.invalidField("dueBackOn", "Choose today or later.");
        var signature = signature(h.signature());
        if (signature != null && (h.signedBy() == null || h.signedBy().isBlank())) throw Problem.invalidField("signedBy", "Write the name of who signed.");
        boolean sameHolder = java.util.Objects.equals(h.holderId(), asset.get("holderId")) && java.util.Objects.equals(h.holderContactId(), asset.get("holderContactId"));
        put(asset, id, new HandOver(null, h.holderId(), h.holderContactId(), h.placeId(), h.dueBackOn(), h.condition() == null ? asset.text("condition") : h.condition(), h.note(), signature == null ? null : h.signedBy(), null),
                sameHolder ? "MOVE" : given ? "GIVE" : "RETURN", sameHolder ? "moved" : given ? "handed over" : "taken back", signature);
    }

    /** After a count: it is at this place, or nobody knows where it is. */
    void counted(Rec asset, UUID place, String note, LocalDate missingSince) {
        put(asset, current(asset.id()), new HandOver(null, asset.link("holderId"), asset.link("holderContactId"), place, null, asset.text("condition"), note, null, null), "COUNT", "corrected after a count", null);
        if (missingSince != null) records.getObject().set(ASSET, asset.id(), java.util.Map.of("missingSince", missingSince), "missing at a count");
    }

    private void put(Rec asset, UUID before, HandOver h, String kind, String action, byte[] signature) {
        if (before != null) end(before);
        add(asset, kind, h, signature);
        var values = new HashMap<String, Object>();
        values.put("state", h.holderId() != null || h.holderContactId() != null ? "GIVEN" : "FREE");
        values.put("holderId", h.holderId());
        values.put("holderContactId", h.holderContactId());
        values.put("placeId", h.placeId());
        values.put("condition", h.condition());
        values.put("missingSince", null);
        records.getObject().set(ASSET, asset.id(), values, action);
    }

    /** The end of the last assignment, because the asset leaves the company. */
    void left(UUID asset) {
        var open = current(asset);
        if (open != null) end(open);
    }

    /** Where it was before it left, for a disposal that is taken back. */
    UUID lastPlace(UUID asset) {
        var row = db.fetchOne("SELECT a.place_id FROM assets.assignment a LEFT JOIN assets.place p ON p.id = a.place_id WHERE a.asset_id = ?::uuid ORDER BY a.started_at DESC LIMIT 1", asset);
        return row == null ? null : row.get(0, UUID.class);
    }

    private static byte[] signature(String data) {
        if (data == null || data.isBlank()) return null;
        try {
            var bytes = Base64.getDecoder().decode(data.substring(data.indexOf(',') + 1));
            if (bytes.length > 200_000) throw Problem.invalidField("signature", "This signature is too large. Clear it and sign again.");
            if (bytes.length > PNG.length && java.util.Arrays.equals(bytes, 0, PNG.length, PNG, 0, PNG.length)) return bytes;
        } catch (IllegalArgumentException e) {
            // Not a picture. Said below.
        }
        throw Problem.invalidField("signature", "This signature cannot be read. Clear it and sign again.");
    }

    byte[] signatureOf(UUID assignment) {
        var row = db.fetchOne("SELECT signature FROM assets.assignment WHERE id = ?::uuid AND signature IS NOT NULL", assignment);
        if (row == null) throw Problem.notFound();
        return row.get(0, byte[].class);
    }

    // ---- looking

    View view(Rec asset) {
        var root = asset.get("parentId") == null ? asset.id() : db.fetchSingle("WITH RECURSIVE " + TOP + " SELECT root FROM top WHERE id = ?::uuid", asset.id()).get(0, UUID.class);
        var lines = db.resultQuery("""
                SELECT h.id, h.kind, coalesce(u.name, c.name), p.name, h.started_at, h.ended_at, h.due_back_on, h.condition, h.note, h.signed_by, h.signature IS NOT NULL
                  FROM assets.assignment h LEFT JOIN platform.app_user u ON u.id = h.holder_id LEFT JOIN contacts.contact c ON c.id = h.holder_contact_id LEFT JOIN assets.place p ON p.id = h.place_id
                 WHERE h.asset_id = ?::uuid ORDER BY h.started_at DESC, h.id DESC LIMIT 50""", root)
                .fetch(r -> new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, OffsetDateTime.class), r.get(6, LocalDate.class), r.get(7, String.class), r.get(8, String.class), r.get(9, String.class), r.get(10, Boolean.class)));
        var now = lines.stream().filter(l -> l.until() == null).findFirst().orElse(null);
        var parts = db.resultQuery("SELECT id, number, name FROM assets.asset WHERE parent_id = ?::uuid AND archived_at IS NULL ORDER BY number", asset.id()).fetch(Holding::link);
        return new View(now, now == null ? null : db.fetchSingle("SELECT place_id FROM assets.assignment WHERE id = ?::uuid", now.id()).get(0, UUID.class),
                root.equals(asset.id()) ? null : db.resultQuery("SELECT id, number, name FROM assets.asset WHERE id = ?::uuid", root).fetchSingle(Holding::link), parts,
                root.equals(asset.id()) ? lines : List.of(), Actor.current().can(GIVE) && root.equals(asset.id()) && !asset.archived() && !asset.is("state", "DISPOSED"));
    }

    private static Link link(org.jooq.Record r) { return new Link(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class)); }

    /** What someone scanned or typed: the address in our QR picture, a number, or a serial number. */
    UUID find(String code) {
        var text = code == null ? "" : code.strip().replaceAll("^https?://[^\\s]*/asset/find/", "");
        if (text.isEmpty() || text.length() > 200) throw Problem.invalidField("code", "Type a number, such as the one under the QR picture.");
        var plain = java.net.URLDecoder.decode(text.replace("+", "%2B").replaceAll("%(?![0-9a-fA-F]{2})", "%25"), java.nio.charset.StandardCharsets.UTF_8);
        var found = db.fetch("SELECT id FROM assets.asset WHERE archived_at IS NULL AND (lower(number) = lower(?) OR lower(serial) = lower(?)) ORDER BY (lower(number) = lower(?)) DESC, id LIMIT 2", plain, plain, plain).getValues(0, UUID.class);
        if (found.isEmpty()) throw Problem.invalidField("code", "No asset has the number " + plain + ".");
        return found.getFirst();
    }

    /** Stops unless the asset is still ours, and keeps it so until the end of the transaction. */
    void ours(Draft d) {
        if (d.get("assetId") == null) return;
        var row = db.fetchOne("SELECT state, archived_at IS NOT NULL FROM assets.asset WHERE id = ?::uuid FOR SHARE", d.link("assetId"));
        if (row == null) d.problem("assetId", "Choose one from the list.");
        else if (row.get(0, String.class).equals("DISPOSED") || row.get(1, Boolean.class)) d.problem("assetId", "This asset was sold, disposed or archived.");
    }

    BigDecimal zero(BigDecimal n) { return n == null ? BigDecimal.ZERO : n; }
}
