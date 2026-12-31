package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Walking around to see whether everything is where the register says. Parts are counted with the asset they belong to. */
@Component
class Audits {

    record Line(UUID assetId, String number, String name, String serial, String holder, String result, OffsetDateTime foundAt, String foundBy, boolean corrected, String registeredAt) {}
    record View(UUID id, int version, String name, String place, LocalDate date, String state, List<Line> lines, int expected, int found, int missing, int unexpected, int toCorrect, boolean canCount, boolean canCorrect) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Holding holding;
    private final History history;

    Audits(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Holding holding, History history) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.holding = holding;
        this.history = history;
    }

    void check(Draft d) {
        d.setIfEmpty("date", companies.get().today());
        if (d.isNew()) d.set("state", "OPEN");
        else if (!d.before().link("placeId").equals(d.get("placeId")) || d.before().yes("placesBelow") != d.yes("placesBelow")) d.problem("placeId", "The list is made for this place. Start a new audit for another one.");
        if (d.isNew() && d.get("name") == null && d.get("placeId") != null) {
            var place = db.fetchOne("SELECT name FROM assets.place WHERE id = ?::uuid", d.link("placeId"));
            if (place != null) d.set("name", place.get(0, String.class) + ", " + companies.get().date(d.date("date")));
        }
    }

    private List<UUID> places(Rec audit) { return audit.yes("placesBelow") ? holding.below(audit.link("placeId")) : List.of(audit.link("placeId")); }

    /** The list of what should be there, made once. */
    void saved(Rec r) {
        if (r.version() > 1 || !r.is("state", "OPEN")) return;
        db.execute("INSERT INTO assets.audit_line (company_id, audit_id, asset_id, expected) SELECT company_id, ?::uuid, id, true FROM assets.asset WHERE place_id = ANY(?::uuid[]) AND archived_at IS NULL AND state <> 'DISPOSED' ON CONFLICT DO NOTHING", r.id(), places(r).toArray(UUID[]::new));
    }

    View view(Rec r) {
        var lines = db.resultQuery("""
                SELECT a.id, a.number, a.name, a.serial, coalesce(u.name, c.name), l.expected, l.found_at, f.name, l.corrected, p.name
                  FROM assets.audit_line l JOIN assets.asset a ON a.id = l.asset_id LEFT JOIN platform.app_user u ON u.id = a.holder_id LEFT JOIN contacts.contact c ON c.id = a.holder_contact_id
                  LEFT JOIN platform.app_user f ON f.id = l.found_by LEFT JOIN assets.place p ON p.id = a.place_id
                 WHERE l.audit_id = ?::uuid ORDER BY a.number""", r.id())
                .fetch(x -> new Line(x.get(0, UUID.class), x.get(1, String.class), x.get(2, String.class), x.get(3, String.class), x.get(4, String.class),
                        !x.get(5, Boolean.class) ? "UNEXPECTED" : x.get(6) != null ? "FOUND" : r.is("state", "OPEN") ? "WAITING" : "MISSING", x.get(6, OffsetDateTime.class), x.get(7, String.class), x.get(8, Boolean.class), x.get(9, String.class)));
        int expected = (int) lines.stream().filter(l -> !l.result().equals("UNEXPECTED")).count(), found = count(lines, "FOUND"), unexpected = count(lines, "UNEXPECTED");
        int left = (int) lines.stream().filter(l -> List.of("MISSING", "UNEXPECTED").contains(l.result()) && !l.corrected()).count();
        boolean mine = Actor.current().can(AUDIT + ".edit") && !r.archived();
        return new View(r.id(), r.version(), r.text("name"), r.labels().get("placeId"), r.date("date"), r.text("state"), lines, expected, found, expected - found, unexpected, left, mine && r.is("state", "OPEN"), mine && !r.is("state", "OPEN") && Actor.current().can(Holding.GIVE));
    }

    private static int count(List<Line> lines, String result) { return (int) lines.stream().filter(l -> l.result().equals(result)).count(); }

    private static void open(Rec audit) {
        if (!audit.is("state", "OPEN")) throw Problem.conflict("This audit is finished.");
    }

    /** Marks an asset as seen. One that was not on the list is added as unexpected. Gives the asset that was marked, which for a part is the whole. */
    UUID found(Rec audit, UUID asset, boolean found) {
        open(audit);
        var top = db.fetchOne("WITH RECURSIVE " + Holding.TOP + " SELECT a.id, a.state FROM top JOIN assets.asset a ON a.id = top.root WHERE top.id = ?::uuid", asset);
        if (top == null) throw Problem.notFound();
        var id = top.get(0, UUID.class);
        if (found) {
            if (top.get(1, String.class).equals("DISPOSED")) throw Problem.conflict("The register says this asset was sold or disposed. Undo that first, or put it aside.");
            db.execute("""
                    INSERT INTO assets.audit_line (company_id, audit_id, asset_id, expected, found_at, found_by) VALUES (?::uuid, ?::uuid, ?::uuid, false, now(), ?::uuid)
                    ON CONFLICT (company_id, audit_id, asset_id) DO UPDATE SET found_at = coalesce(audit_line.found_at, excluded.found_at), found_by = coalesce(audit_line.found_by, excluded.found_by)""",
                    Actor.current().requireCompany(), audit.id(), id, Actor.current().userId());
        } else {
            db.execute("DELETE FROM assets.audit_line WHERE audit_id = ?::uuid AND asset_id = ?::uuid AND NOT expected", audit.id(), id);
            db.execute("UPDATE assets.audit_line SET found_at = NULL, found_by = NULL WHERE audit_id = ?::uuid AND asset_id = ?::uuid", audit.id(), id);
        }
        return id;
    }

    void finish(Rec audit) {
        open(audit);
        records.getObject().set(AUDIT, audit.id(), Map.of("state", "DONE", "finishedAt", OffsetDateTime.now()), "finished");
    }

    /**
     * Makes the register say what was seen: what was found here is moved here, and what was not found has no place any more.
     * What someone moved after the count is left alone.
     */
    int correct(Rec audit) {
        if (audit.is("state", "OPEN")) throw Problem.conflict("Finish the audit first.");
        var places = places(audit);
        var today = companies.get().today();
        int changed = 0;
        var lines = db.fetch("SELECT l.id, l.asset_id, l.expected FROM assets.audit_line l WHERE l.audit_id = ?::uuid AND NOT l.corrected AND (l.expected = (l.found_at IS NULL)) ORDER BY l.asset_id FOR UPDATE", audit.id());
        for (var l : lines) {
            var asset = records.getObject().lock(ASSET, l.get(1, UUID.class));
            boolean missing = l.get(2, Boolean.class), here = asset.get("placeId") != null && places.contains(asset.link("placeId"));
            boolean movedSince = db.fetchOne("SELECT 1 FROM assets.assignment h JOIN assets.audit u ON u.id = ?::uuid WHERE h.asset_id = ?::uuid AND h.ended_at IS NULL AND h.started_at > u.finished_at LIMIT 1", audit.id(), asset.id()) != null;
            if (!movedSince && !asset.is("state", "DISPOSED") && !asset.archived() && asset.get("parentId") == null && here == missing) {
                holding.counted(asset, missing ? null : audit.link("placeId"), "Audit: " + audit.text("name"), missing ? today : null);
                changed++;
            }
            db.execute("UPDATE assets.audit_line SET corrected = true WHERE id = ?::uuid", l.get(0, UUID.class));
        }
        history.add(AUDIT, audit.id(), "register corrected, " + changed + (changed == 1 ? " asset" : " assets"));
        return changed;
    }
}
