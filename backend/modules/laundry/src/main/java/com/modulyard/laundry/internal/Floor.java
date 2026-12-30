package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;
import static com.modulyard.laundry.internal.LaundryStore.*;
import static com.modulyard.laundry.internal.LaundryTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordFiles;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
class Floor {

    record Scan(String tag, String action, Integer progress, String reason, String place) {}
    record Tag(Rec piece, String number, List<String> steps, List<String> missing, List<Map<String, Object>> history) {}
    record Start(UUID requestId, UUID programId, List<String> tags) {}
    record Temperature(Integer checkedHeat) {}

    private final DSLContext db;
    private final LaundryStore store;
    private final Counter counter;
    private final ObjectProvider<RecordFiles> files;

    Floor(DSLContext db, LaundryStore store, Counter counter, ObjectProvider<RecordFiles> files) {
        this.db = db;
        this.store = store;
        this.counter = counter;
        this.files = files;
    }

    Tag tag(String tag) {
        var actor = Actor.current();
        if (!actor.can(COUNTER)) actor.require(FLOOR);
        var p = store.get(PIECE, counter.tag(tag));
        var order = store.get(TICKET, p.link("ticketId"));
        var missing = db.fetch("SELECT tag FROM laundry.piece WHERE ticket_id = ?::uuid AND missing AND NOT written_off ORDER BY tag", order.id()).getValues(0, String.class);
        return new Tag(p, order.text("number"), counter.steps(order.id()), missing,
                db.fetch("SELECT verb,detail,person,happened_at AS at FROM laundry.piece_event WHERE piece_id = ?::uuid ORDER BY happened_at DESC,id DESC LIMIT 100", p.id()).map(Rows::plain));
    }

    Tag scan(Scan scan) {
        var actor = Actor.current();
        var action = required("action", scan.action(), 20);
        actor.require(action.equals("RETURN") ? COUNTER : FLOOR);
        store.gate();
        var id = counter.tag(scan.tag());
        var order = store.lock(TICKET, store.get(PIECE, id).link("ticketId"));
        var p = store.lock(PIECE, id);
        if (p.yes("writtenOff")) throw Problem.conflict("This piece was written off.");
        int progress = (int) p.get("progress");
        if (scan.progress() == null || progress != scan.progress()) throw Problem.conflict("This piece changed. Scan it again.");
        var steps = counter.steps(order.id());
        if (p.yes("handedOut") && !action.equals("RETURN")) throw Problem.conflict("This piece has been handed out.");
        if (inLoad(id)) throw Problem.conflict("Finish the machine load first.");
        switch (action) {
            case "NEXT" -> {
                if (p.yes("missing")) throw Problem.conflict("Mark this piece found first.");
                if (progress == steps.size()) throw Problem.conflict("This piece is already ready.");
                var step = steps.get(progress);
                store.set(PIECE, id, step, "progress", progress + 1, "step", step);
                counter.event(id, step, null);
            }
            case "REWASH", "RETURN" -> {
                if (action.equals("RETURN") != p.yes("handedOut")) throw Problem.conflict("Check whether this piece was handed out.");
                if (p.yes("missing")) throw Problem.conflict("Mark this piece found first.");
                var reason = required("reason", scan.reason(), 500);
                var name = action.equals("RETURN") ? "Returned" : "Rewash";
                store.set(PIECE, id, name, "progress", 0, "step", name, "handedOut", false, "place", null);
                counter.event(id, name, reason);
            }
            case "MISSING", "FOUND" -> {
                boolean missing = action.equals("MISSING");
                if (p.yes("missing") == missing) throw Problem.conflict("This piece already has that status.");
                var reason = required("reason", scan.reason(), 500);
                if (missing) store.set(PIECE, id, "marked missing", "missing", true, "place", null);
                else store.set(PIECE, id, "found", "missing", false);
                counter.event(id, missing ? "Missing" : "Found", reason);
            }
            case "PLACE" -> {
                if (progress != steps.size() || p.yes("missing")) throw Problem.conflict("Pack this piece before putting it away.");
                var place = required("place", scan.place(), 60);
                if (db.fetchOne("SELECT 1 FROM laundry.piece WHERE lower(place) = lower(?) AND id <> ?::uuid LIMIT 1", place, id) != null)
                    throw Problem.invalidField("place", "This place is occupied.");
                store.set(PIECE, id, "put away", "place", place);
                counter.event(id, "Put away", place);
            }
            default -> throw Problem.invalidField("action", "Choose an action for this piece.");
        }
        counter.refresh(order);
        return tag(scan.tag());
    }

    void damagePhoto(UUID id, MultipartFile photo) {
        Actor.current().require(COUNTER);
        var piece = store.lock(PIECE, id);
        store.get(TICKET, piece.link("ticketId"));
        if (piece.yes("handedOut")) throw Problem.conflict("This piece has left.");
        store.set(PIECE, id, "damage photo added", "photo", addPhoto(PIECE, id, photo));
    }

    UUID addPhoto(String type, UUID id, MultipartFile photo) {
        if (photo == null || photo.isEmpty() || photo.getSize() > 8_000_000) throw Problem.invalidField("photo", "Choose a photo under 8 MB.");
        var name = photo.getOriginalFilename();
        if (name == null || !name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(jpg|jpeg|png|webp)")) throw Problem.invalidField("photo", "Choose a JPG, PNG or WebP photo.");
        try {
            return files.getObject().add(type, id, name, photo.getBytes());
        } catch (IOException e) {
            throw Problem.invalidField("photo", "This photo could not be read.");
        }
    }

    private boolean inLoad(UUID piece) {
        return db.fetchOne("SELECT 1 FROM laundry.load_piece p JOIN laundry.load l ON l.id = p.load_id WHERE p.piece_id = ?::uuid AND l.finished_at IS NULL LIMIT 1", piece) != null;
    }

    UUID load(Start start) {
        Actor.current().require(FLOOR);
        store.gate();
        var old = store.request(LOAD, start.requestId());
        if (old != null) return store.get(LOAD, old).id();
        if (start.programId() == null) throw Problem.invalidField("programId", "Choose a machine program.");
        var program = store.get(PROGRAM, start.programId());
        int heat = (int) program.get("heat");
        if (db.fetchOne("SELECT 1 FROM laundry.load WHERE lower(machine) = lower(?) AND finished_at IS NULL LIMIT 1", program.text("machine")) != null)
            throw Problem.conflict("This machine already has a load.");
        if (start.tags() == null || start.tags().isEmpty() || start.tags().size() > 500) throw Problem.invalidField("tags", "Scan 1 to 500 tags.");
        var ids = start.tags().stream().map(counter::tag).distinct().sorted().toList();
        for (var id : ids) {
            var p = store.lock(PIECE, id);
            var order = store.get(TICKET, p.link("ticketId"));
            if (p.yes("handedOut") || p.yes("missing") || p.yes("writtenOff") || (int) p.get("progress") == counter.steps(order.id()).size() || inLoad(id))
                throw Problem.invalidField("tags", p.text("tag") + " is not free to load.");
            boolean restricted = p.get("noChemicals") instanceof String[] banned && java.util.Arrays.stream(banned).anyMatch(s -> s.equalsIgnoreCase(program.text("chemical")));
            if (program.yes("tumble") && p.yes("noTumble") || program.yes("bleach") && p.yes("noBleach") || restricted || tooHot(p, heat))
                throw Problem.invalidField("tags", p.text("tag") + " cannot go in this program. Check its care label.");
        }
        var id = store.make(LOAD, "programId", program.id(), "name", program.text("name"), "machine", program.text("machine"), "heat", heat,
                "tumble", program.yes("tumble"), "bleach", program.yes("bleach"), "chemical", program.text("chemical"));
        store.remember(LOAD, id, start.requestId());
        for (var piece : ids) {
            db.execute("INSERT INTO laundry.load_piece (company_id,load_id,piece_id) VALUES (?::uuid,?::uuid,?::uuid)", company(), id, piece);
            counter.event(piece, "Loaded", program.text("machine") + " · " + program.text("name"));
        }
        return id;
    }

    Map<String, Object> load(UUID id) {
        Actor.current().require(FLOOR);
        var load = store.get(LOAD, id);
        return with("load", load, "tags", db.fetch("SELECT p.tag FROM laundry.load_piece l JOIN laundry.piece p ON p.id = l.piece_id WHERE l.load_id = ?::uuid ORDER BY p.tag", id).getValues(0, String.class));
    }

    Map<String, Object> finish(UUID id, Integer actual) {
        Actor.current().require(FLOOR);
        if (actual == null || actual < 0 || actual > 120) throw Problem.invalidField("checkedHeat", "Enter 0 to 120 °C.");
        store.gate();
        var load = store.lock(LOAD, id);
        if (load.get("finishedAt") != null) throw Problem.conflict("This machine load is already finished.");
        var alerts = new ArrayList<String>();
        for (var piece : db.fetch("SELECT piece_id FROM laundry.load_piece WHERE load_id = ?::uuid ORDER BY piece_id", id).getValues(0, UUID.class)) {
            var p = store.lock(PIECE, piece);
            boolean hot = tooHot(p, actual);
            counter.event(piece, hot ? "Temperature too high" : "Unloaded", actual + " °C");
            if (hot) {
                alerts.add(p.text("tag"));
                store.set(PIECE, piece, "temperature check failed", "progress", 0, "step", "Check care label");
            }
        }
        store.set(LOAD, id, "temperature checked and unloaded", "checkedHeat", actual, "finishedAt", OffsetDateTime.now());
        return with("alerts", alerts);
    }

    private static boolean tooHot(Rec piece, int heat) { return piece.get("maxHeat") instanceof Integer max && heat > max; }
}
