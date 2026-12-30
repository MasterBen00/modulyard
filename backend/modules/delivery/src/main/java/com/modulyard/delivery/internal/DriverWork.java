package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.JOB;
import static com.modulyard.delivery.Delivery.ROUTE;

import com.modulyard.delivery.internal.Geo.Point;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What a driver does on the road. A phone may send this hours late, twice, or while the office changed the route.
 * Each action has a key from the phone and is done once. What really happened wins over what was planned meanwhile.
 */
@Component
class DriverWork {

    /**
     * @param key made by the phone once for each action
     * @param at the time on the phone
     * @param wrong the points of the vehicle check that are not fine
     * @param photos and signature as base64, without the "data:" part
     */
    record Act(UUID key, String kind, String at, UUID routeId, UUID stopId, UUID reasonId, String note, String receivedBy, BigDecimal cash, String code, List<String> barcodes, List<String> photos, String signature, BigDecimal lat, BigDecimal lng, List<String> wrong, BigDecimal celsius) {
        Act(UUID key, String kind, String at, UUID routeId, UUID stopId, UUID reasonId, String note, String receivedBy, BigDecimal cash, String code, List<String> barcodes, List<String> photos, String signature, BigDecimal lat, BigDecimal lng, List<String> wrong) {
            this(key, kind, at, routeId, stopId, reasonId, note, receivedBy, cash, code, barcodes, photos, signature, lat, lng, wrong, null);
        }
    }
    /** @param note something the driver should know, or null */
    record Answer(boolean again, String note) {}
    record Spot(String at, BigDecimal lat, BigDecimal lng, Integer accuracy) {}
    /** @param office someone in the office does it for the driver */
    record Driver(UUID id, String name, boolean office) {}
    private record Picture(UUID file, String kind, String type, byte[] content) {}
    private record At(UUID stop, UUID job, UUID route, String state, Instant arrived) {}

    private static final int MOST_PICTURE = 3 * 1024 * 1024;
    /** A phone clock may run a little ahead. */
    private static final int AHEAD = 5 * 60;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final Planning planning;
    private final JobRules jobs;
    private final Cash cash;
    private final Messages messages;
    private final Settings settings;
    private final FileContents files;
    private final Notifications notifications;
    private final Company.Current companies;

    private final Cold cold;

    DriverWork(Cold cold, DSLContext db, TransactionTemplate transaction, Records records, Planning planning, JobRules jobs, Cash cash, Messages messages, Settings settings, FileContents files, Notifications notifications, Company.Current companies) {
        this.cold = cold;
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.planning = planning;
        this.jobs = jobs;
        this.cash = cash;
        this.messages = messages;
        this.settings = settings;
        this.files = files;
        this.notifications = notifications;
        this.companies = companies;
    }

    /** Not inside a transaction: pictures are stored first, and removed again when the rest is refused. */
    Answer act(Driver driver, Act a) {
        if (a.key() == null || a.kind() == null) throw Problem.invalid("Every action needs a key and a kind.");
        var known = transaction.execute(t -> earlier(driver, a.key()));
        if (known != null) return known;
        var company = Actor.current().requireCompany();
        var pictures = pictures(a);
        boolean kept = false;
        try {
            for (var p : pictures) files.save(company, p.file(), p.content(), p.type());
            var answer = Actor.withModuleRights(() -> transaction.execute(t -> {
                planning.lockDrivers(List.of(driver.id()));
                // Someone who sends the same thing at the same moment waits here, and then finds it done.
                if (db.execute("INSERT INTO delivery.phone_action (company_id, key, driver_id, kind, phone_at) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?) ON CONFLICT DO NOTHING", company, a.key(), driver.id(), a.kind(), a.at()) == 0) return earlier(driver, a.key());
                var note = run(driver, a, pictures);
                if (note != null) db.execute("UPDATE delivery.phone_action SET answer = ? WHERE key = ?::uuid", note, a.key());
                return new Answer(false, note);
            }));
            kept = !answer.again() && transaction.execute(t -> pictures.isEmpty() || db.fetchOne("SELECT 1 FROM delivery.proof WHERE id = ?::uuid LIMIT 1", pictures.getFirst().file()) != null);
            return answer;
        } finally {
            if (!kept) for (var p : pictures) files.delete(company, p.file());
        }
    }

    private Answer earlier(Driver driver, UUID key) {
        var row = db.fetchOne("SELECT driver_id, answer FROM delivery.phone_action WHERE key = ?::uuid", key);
        if (row == null) return null;
        if (!row.get(0, UUID.class).equals(driver.id())) throw Problem.conflict("Another driver sent this already.");
        return new Answer(true, row.get(1, String.class));
    }

    private static List<Picture> pictures(Act a) {
        var found = new ArrayList<Picture>();
        if (a.photos() != null) {
            if (a.photos().size() > 5) throw Problem.invalidField("photos", "Add at most 5 photos.");
            for (var p : a.photos()) found.add(picture("PHOTO", p));
        }
        if (a.signature() != null) found.add(picture("SIGNATURE", a.signature()));
        return found;
    }

    /** Looks at the first bytes, so nothing but a picture is kept. */
    private static Picture picture(String kind, String text) {
        byte[] c;
        try {
            c = text == null || text.length() > MOST_PICTURE / 3 * 4 + 4 ? null : Base64.getDecoder().decode(text);
        } catch (IllegalArgumentException e) {
            c = null;
        }
        if (c == null) throw Problem.invalid("A picture is too large or did not arrive in one piece.");
        var type = c.length > 8 && c[0] == (byte) 0xff && c[1] == (byte) 0xd8 && c[2] == (byte) 0xff ? "image/jpeg" : c.length > 8 && c[0] == (byte) 0x89 && c[1] == 'P' && c[2] == 'N' && c[3] == 'G' ? "image/png" : null;
        if (type == null) throw Problem.invalid("Only JPEG and PNG pictures can be used.");
        return new Picture(UUID.randomUUID(), kind, type, c);
    }

    private String run(Driver driver, Act a, List<Picture> pictures) {
        return switch (a.kind()) {
            case "ACCEPT" -> accept(driver, a);
            case "CHECK" -> check(driver, a);
            case "TEMPERATURE" -> {
                var r = route(driver, a.routeId());
                yield r.is("state", "RUNNING") || r.is("state", "DONE") ? cold.keep(r.id(), when(a.at(), null, Instant.now()), a.celsius()) : null;
            }
            case "START" -> start(driver, a);
            case "ARRIVE" -> arrive(driver, a);
            case "DONE", "FAILED" -> finish(driver, a, pictures);
            case "END" -> end(driver, a);
            default -> throw Problem.invalid("This action is not known: " + a.kind());
        };
    }

    /** The time on the phone, unless it cannot be true: never in the future, and never before what must have come first. */
    static Instant when(String at, Instant notBefore, Instant now) {
        Instant time;
        try {
            time = at == null ? now : OffsetDateTime.parse(at).toInstant();
        } catch (java.time.format.DateTimeParseException e) {
            time = now;
        }
        if (time.isAfter(now)) time = now;
        if (notBefore != null && time.isBefore(notBefore)) time = notBefore.isAfter(now) ? now : notBefore;
        return time;
    }

    private Rec route(Driver driver, UUID id) {
        if (id == null) throw Problem.notFound();
        var r = records.lock(ROUTE, id);
        if (!driver.id().equals(r.link("driverId"))) throw Problem.notFound();
        return r;
    }

    private static Instant moment(Rec r, String field) { return Clock.instant((OffsetDateTime) r.get(field)); }

    private String accept(Driver driver, Act a) {
        var r = route(driver, a.routeId());
        if (r.is("state", "CANCELLED")) throw Problem.conflict("Route " + r.text("number") + " was cancelled.");
        if (r.get("acceptedAt") == null) records.set(ROUTE, r.id(), Map.of("acceptedAt", Clock.utc(when(a.at(), null, Instant.now())).toString()), "accepted");
        return null;
    }

    /** What the driver saw before leaving. A problem goes to whoever planned the route, and stays with the vehicle until someone solved it. */
    private String check(Driver driver, Act a) {
        var r = route(driver, a.routeId());
        var points = settings.get().checkPoints();
        if (!r.is("state", "PLANNED") || r.get("vehicleId") == null || points.isEmpty()) return null;
        var wrong = a.wrong() == null ? List.<String>of() : a.wrong().stream().filter(p -> p != null && !p.isBlank()).distinct().toList();
        if (wrong.size() > 30 || wrong.stream().anyMatch(p -> p.length() > 120)) throw Problem.invalid("This is too long.");
        var note = a.note() == null || a.note().isBlank() ? null : a.note().strip();
        if (note != null && note.length() > 1000) throw Problem.invalidField("note", "Use at most 1,000 characters.");
        var problems = new ArrayList<>(wrong);
        if (note != null) problems.add(note);
        var vehicle = r.labels().get("vehicleId");
        var values = new HashMap<String, Object>(Map.of("name", vehicle + ", " + r.text("number"), "vehicleId", r.link("vehicleId"), "driverId", driver.id(), "routeId", r.id(), "checkedAt", Clock.utc(when(a.at(), null, Instant.now())).toString(),
                "state", problems.isEmpty() ? "GOOD" : "PROBLEM", "points", String.join("\n", points)));
        if (!problems.isEmpty()) values.put("problems", String.join("\n", problems));
        var made = records.make(com.modulyard.delivery.Delivery.CHECK, values);
        var planner = db.fetchSingle("SELECT created_by FROM delivery.route WHERE id = ?::uuid", r.id()).get(0, UUID.class);
        if (!problems.isEmpty() && planner != null) notifications.send(Notifications.Kind.ALERT, List.of(planner), driver.name() + " found a problem with " + vehicle + ": " + String.join(", ", problems), com.modulyard.delivery.Delivery.CHECK, made);
        return null;
    }

    private String start(Driver driver, Act a) {
        var r = route(driver, a.routeId());
        var number = r.text("number");
        if (r.is("state", "CANCELLED")) throw Problem.conflict("Route " + number + " was cancelled.");
        if (!r.is("state", "PLANNED")) return null;
        var other = db.fetchOne("SELECT number FROM delivery.route WHERE driver_id = ?::uuid AND state = 'RUNNING'", driver.id());
        if (other != null) throw Problem.conflict("Finish route " + other.get(0) + " first.");
        if (r.date("date").isAfter(companies.get().today())) throw Problem.conflict("Route " + number + " is for " + companies.get().date(r.date("date")) + ".");
        if (!driver.office() && r.get("vehicleId") != null && !settings.get().checkPoints().isEmpty() && db.fetchOne("SELECT 1 FROM delivery.vehicle_check WHERE route_id = ?::uuid AND vehicle_id = ?::uuid LIMIT 1", r.id(), r.link("vehicleId")) == null)
            throw Problem.conflict("Check the vehicle first.");
        var stops = planning.stops(r.id());
        if (stops.isEmpty()) throw Problem.conflict("There is nothing on route " + number + " yet.");
        var zone = companies.get().timeZone();
        var now = Instant.now();
        var at = when(a.at(), r.date("date").atStartOfDay(zone).toInstant(), now);
        for (var s : stops.stream().sorted(java.util.Comparator.comparing(Planning.Stop::job)).toList()) {
            var job = records.lock(JOB, s.job());
            var holder = db.fetchOne("SELECT driver_id FROM delivery.parcel WHERE job_id = ?::uuid AND place = 'DRIVER' AND driver_id <> ?::uuid LIMIT 1", s.job(), driver.id());
            if (holder != null) throw Problem.conflict("The parcel of " + s.number() + " is still with " + jobs.withDriver(s.job()) + ". Ask the office.");
            jobs.canLeave(s.job());
            if (!job.is("kind", "COLLECT")) db.execute("UPDATE delivery.parcel SET place = 'DRIVER', driver_id = ?::uuid WHERE job_id = ?::uuid", driver.id(), s.job());
            records.set(JOB, s.job(), Map.of("state", "OUT"), "on the way with " + driver.name());
            jobs.event(s.job(), r.id(), "OUT", driver.name() + " left with route " + number + ".", at);
        }
        // The plan as it was, so that a late start shows as one.
        var plan = planning.plan(planning.route(r.id()));
        for (var x : plan.steps()) db.execute("UPDATE delivery.stop SET planned_at = ?::timestamptz WHERE id = ?::uuid", Clock.utc(x.eta()), x.stop().id());
        records.set(ROUTE, r.id(), Map.of("state", "RUNNING", "startedAt", Clock.utc(at).toString(), "acceptedAt", (r.get("acceptedAt") == null ? Clock.utc(at) : r.get("acceptedAt")).toString(), "plannedKm", Geo.rounded(plan.km())), "started");
        // Saved long after it happened: the customers would hear about it too late.
        if (at.isAfter(now.minusSeconds(30 * 60))) for (var s : stops) messages.onWay(s.job());
        return null;
    }

    private At stop(Driver driver, UUID id) {
        var row = id == null ? null : db.fetchOne("SELECT s.id, s.job_id, s.route_id, s.state, s.arrived_at, r.driver_id FROM delivery.stop s JOIN delivery.route r ON r.id = s.route_id WHERE s.id = ?::uuid", id);
        if (row == null || !row.get(5, UUID.class).equals(driver.id())) throw Problem.notFound();
        return new At(row.get(0, UUID.class), row.get(1, UUID.class), row.get(2, UUID.class), row.get(3, String.class), Clock.instant(row.get(4, OffsetDateTime.class)));
    }

    private String arrive(Driver driver, Act a) {
        var s = stop(driver, a.stopId());
        var r = route(driver, s.route());
        if (r.is("state", "PLANNED")) throw Problem.conflict("Start route " + r.text("number") + " first.");
        records.lock(JOB, s.job());
        s = stop(driver, a.stopId());
        if (s.state().equals("REMOVED")) return "The office took this stop off your route.";
        if (!s.state().equals("OPEN")) return null;
        var at = when(a.at(), moment(r, "startedAt"), Instant.now());
        db.execute("UPDATE delivery.stop SET state = 'ARRIVED', arrived_at = ?::timestamptz WHERE id = ?::uuid", Clock.utc(at), s.stop());
        jobs.event(s.job(), s.route(), "ARRIVED", driver.name() + " arrived.", at);
        return null;
    }

    private static String text(String value, String field, int most) {
        if (value == null || value.isBlank()) return null;
        if (value.length() > most) throw Problem.invalidField(field, "Use at most " + most + " characters.");
        return value.strip();
    }

    private String finish(Driver driver, Act a, List<Picture> pictures) {
        boolean done = a.kind().equals("DONE");
        var s = stop(driver, a.stopId());
        var r = route(driver, s.route());
        if (r.is("state", "PLANNED")) throw Problem.conflict("Start route " + r.text("number") + " first.");
        var job = records.lock(JOB, s.job());
        s = stop(driver, a.stopId());
        // Two taps, or two phones of one driver: the first one counts.
        var before = db.fetchOne("SELECT a.result, d.name, a.at, a.driver_id, a.stop_id FROM delivery.attempt a JOIN delivery.driver d ON d.id = a.driver_id WHERE a.job_id = ?::uuid AND (a.stop_id = ?::uuid OR a.result = 'DONE') ORDER BY a.stop_id = ?::uuid DESC LIMIT 1", s.job(), s.stop(), s.stop());
        if (before != null && before.get(4, UUID.class).equals(s.stop())) {
            if (before.get(0, String.class).equals(a.kind())) return "This stop was finished already.";
            throw Problem.conflict("This stop was saved as " + (before.get(0, String.class).equals("DONE") ? "delivered" : "failed") + " already. Ask the office.");
        }
        if (before != null) throw Problem.conflict(job.text("number") + " was delivered by " + before.get(1) + " already, on " + companies.get().moment(before.get(2, OffsetDateTime.class)) + ". Ask the office" + (a.cash() != null && a.cash().signum() > 0 ? ", also about the cash you have." : "."));
        if (job.is("state", "RETURNED") && done) throw Problem.conflict(job.text("number") + " went back to the sender already. Ask the office.");

        var now = Instant.now();
        var at = when(a.at(), s.arrived() != null ? s.arrived() : moment(r, "startedAt"), now);
        var note = text(a.note(), "note", 1000);
        var receivedBy = text(a.receivedBy(), "receivedBy", 200);
        // The office took it off the route, but the driver was there all the same.
        boolean onRoute = !s.state().equals("REMOVED");
        String because = null;
        if (done) {
            proof(driver, job, a, pictures);
            var due = job.number("cashDue");
            if (due.signum() > 0 || a.cash() != null) {
                cash.check(a.cash(), "cash");
                if (a.cash().signum() < 0) throw Problem.invalidField("cash", "This cannot be below zero.");
                if (a.cash().compareTo(due) > 0) throw Problem.invalidField("cash", "Only " + companies.get().money(due) + " is due.");
                if (a.cash().compareTo(due) < 0 && note == null) throw Problem.invalidField("note", "Say why it is less than " + companies.get().money(due) + ".");
            }
        } else {
            var reason = a.reasonId() == null ? null : db.fetchOne("SELECT name FROM delivery.reason WHERE id = ?::uuid", a.reasonId());
            if (reason == null) throw Problem.invalidField("reasonId", "Choose why it did not work.");
            because = reason.get(0, String.class);
        }

        var company = Actor.current().requireCompany();
        var place = a.lat() == null || a.lng() == null || a.lat().abs().intValue() > 90 || a.lng().abs().intValue() > 180 ? null : a;
        var attempt = db.fetchSingle("INSERT INTO delivery.attempt (company_id, job_id, stop_id, route_id, driver_id, result, reason_id, note, received_by, at, lat, lng, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?::uuid, ?, ?, ?::timestamptz, ?::numeric, ?::numeric, ?::uuid) RETURNING id",
                company, s.job(), s.stop(), s.route(), driver.id(), a.kind(), done ? null : a.reasonId(), note, receivedBy, Clock.utc(at), place == null ? null : place.lat(), place == null ? null : place.lng(), Actor.current().userId()).get(0, UUID.class);
        for (var p : pictures) db.execute("INSERT INTO delivery.proof (id, company_id, job_id, attempt_id, kind, content_type, size) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?)", p.file(), company, s.job(), attempt, p.kind(), p.type(), p.content().length);
        if (done && codeRight(job, a)) db.execute("INSERT INTO delivery.proof (company_id, job_id, attempt_id, kind) VALUES (?::uuid, ?::uuid, ?::uuid, 'CODE')", company, s.job(), attempt);
        if (done && scanned(job, a)) db.execute("INSERT INTO delivery.proof (company_id, job_id, attempt_id, kind) VALUES (?::uuid, ?::uuid, ?::uuid, 'BARCODE')", company, s.job(), attempt);
        db.execute("UPDATE delivery.stop SET state = ?, arrived_at = coalesce(arrived_at, ?::timestamptz), finished_at = ?::timestamptz WHERE id = ?::uuid", a.kind(), Clock.utc(at), Clock.utc(at), s.stop());

        if (!done) {
            jobs.event(s.job(), s.route(), "FAILED", because + (note == null ? "" : ": " + note), at);
            if (!onRoute) return "Saved. The office had taken this stop off your route.";
            records.set(JOB, s.job(), Map.of("state", "FAILED", "tries", (Integer) job.get("tries") + 1, "failedBecause", because), "could not be delivered");
            var planner = db.fetchSingle("SELECT created_by FROM delivery.route WHERE id = ?::uuid", s.route()).get(0, UUID.class);
            if (planner != null) notifications.send(Notifications.Kind.ALERT, List.of(planner), driver.name() + " could not finish " + job.text("number") + " for " + job.text("recipient") + ": " + because, JOB, s.job());
            messages.failed(s.job());
            return null;
        }
        boolean collects = job.is("kind", "COLLECT");
        db.execute("UPDATE delivery.parcel SET place = ?, driver_id = ?::uuid WHERE job_id = ?::uuid", collects ? "DRIVER" : "CUSTOMER", collects ? driver.id() : null, s.job());
        // The same job may be planned for someone else by now. That is no longer needed.
        db.execute("UPDATE delivery.stop SET state = 'REMOVED' WHERE job_id = ?::uuid AND state IN ('OPEN', 'ARRIVED')", s.job());
        var due = Clock.due(job.date("date"), job.text("windowTo"), companies.get().timeZone());
        var money = a.cash() == null ? BigDecimal.ZERO : a.cash();
        var values = new HashMap<String, Object>(Map.of("state", "DONE", "doneAt", Clock.utc(at).toString(), "lateMinutes", (int) Math.max(0, Math.min(Clock.minutes(due, at), 10_000_000)), "tries", (Integer) job.get("tries") + 1, "cashCollected", money, "driverId", driver.id(), "routeId", s.route()));
        values.put("receivedBy", receivedBy);
        values.put("failedBecause", null);
        values.put("ownerId", db.fetchSingle("SELECT user_id FROM delivery.driver WHERE id = ?::uuid", driver.id()).get(0, UUID.class));
        records.set(JOB, s.job(), values, collects ? "collected" : "delivered");
        cash.collected(driver.id(), s.job(), money, at);
        jobs.event(s.job(), s.route(), "DONE", (collects ? "Collected" : "Delivered") + " by " + driver.name() + (receivedBy == null ? "" : ", received by " + receivedBy) + (driver.office() ? " (saved by the office)" : "") + "." + (note == null ? "" : " " + note), at);
        messages.done(s.job());
        return onRoute ? null : "Saved as delivered. The office had taken this stop off your route.";
    }

    private boolean codeRight(Rec job, Act a) { return a.code() != null && a.code().strip().equals(jobs.doorCode(job.id())); }

    /** Every parcel of the job was scanned. */
    private boolean scanned(Rec job, Act a) {
        return a.barcodes() != null && !a.barcodes().isEmpty() && new HashSet<>(a.barcodes().stream().map(b -> b.strip().toUpperCase(java.util.Locale.ROOT)).toList()).containsAll(Set.copyOf(db.fetch("SELECT upper(code) FROM delivery.parcel WHERE job_id = ?::uuid", job.id()).getValues(0, String.class)));
    }

    private void proof(Driver driver, Rec job, Act a, List<Picture> pictures) {
        // The office often writes down later what the driver said.
        if (driver.office()) return;
        boolean photo = pictures.stream().anyMatch(p -> p.kind().equals("PHOTO")), signature = pictures.stream().anyMatch(p -> p.kind().equals("SIGNATURE")), code = codeRight(job, a), barcode = scanned(job, a);
        if (a.code() != null && !a.code().isBlank() && !code) throw Problem.invalidField("code", "This is not the code of this delivery. Ask the customer to look in the newest message.");
        switch (job.text("proof")) {
            case "PHOTO" -> { if (!photo) throw Problem.invalidField("photos", "Take a photo first."); }
            case "SIGNATURE" -> { if (!signature) throw Problem.invalidField("signature", "Ask for a signature first."); }
            case "CODE" -> { if (!code) throw Problem.invalidField("code", "Ask the customer for the code first."); }
            case "BARCODE" -> { if (!barcode) throw Problem.invalidField("barcodes", "Scan every parcel of this job first."); }
            case "ANY" -> { if (!photo && !signature && !code && !barcode) throw Problem.invalid("Add a photo, a signature, the code or a scan first."); }
            default -> {}
        }
    }

    private String end(Driver driver, Act a) {
        var r = route(driver, a.routeId());
        if (r.is("state", "DONE")) return null;
        if (!r.is("state", "RUNNING")) throw Problem.conflict("Route " + r.text("number") + " has not started.");
        var now = Instant.now();
        var last = db.fetchSingle("SELECT max(finished_at) FROM delivery.stop WHERE route_id = ?::uuid", r.id()).get(0, OffsetDateTime.class);
        var at = when(a.at(), last == null ? moment(r, "startedAt") : last.toInstant(), now);
        // What nobody got to goes back on the list of the office.
        var open = planning.stops(r.id()).stream().filter(Planning.Stop::open).map(Planning.Stop::job).sorted().toList();
        for (var job : open) {
            records.lock(JOB, job);
            if (db.execute("UPDATE delivery.stop SET state = 'REMOVED' WHERE job_id = ?::uuid AND route_id = ?::uuid AND state IN ('OPEN', 'ARRIVED')", job, r.id()) == 0) continue;
            jobs.free(job, "NEW", "not reached on route " + r.text("number"), Map.of());
            jobs.event(job, r.id(), "NOT_REACHED", "The route ended before " + driver.name() + " got here.", at);
        }
        for (var job : db.fetch("SELECT DISTINCT p.job_id FROM delivery.parcel p JOIN delivery.stop s ON s.job_id = p.job_id WHERE p.driver_id = ?::uuid AND s.route_id = ?::uuid ORDER BY 1", driver.id(), r.id()).getValues(0, UUID.class)) {
            db.execute("UPDATE delivery.parcel SET place = 'DEPOT', driver_id = NULL WHERE job_id = ?::uuid AND place = 'DRIVER'", job);
            jobs.event(job, r.id(), "DEPOT", driver.name() + " brought the parcel to the depot.", at);
        }
        var values = new HashMap<String, Object>(Map.of("state", "DONE", "endedAt", Clock.utc(at).toString()));
        var way = db.fetch("SELECT lat, lng FROM delivery.location WHERE route_id = ?::uuid AND at BETWEEN ?::timestamptz AND ?::timestamptz ORDER BY at", r.id(), r.get("startedAt"), Clock.utc(at)).map(x -> Point.of(x.get(0, BigDecimal.class), x.get(1, BigDecimal.class)));
        if (way.size() > 1) values.put("phoneKm", Geo.rounded(Geo.length(way)));
        records.set(ROUTE, r.id(), values, "finished");
        return open.isEmpty() ? null : open.size() + (open.size() == 1 ? " job was" : " jobs were") + " not done and went back to the office.";
    }

    // ---- where the driver is

    /** Only while the route runs and the driver allows it. Everything else is thrown away without a word, as it may just be late. */
    int spots(Driver driver, UUID route, List<Spot> spots) {
        if (spots == null || spots.size() > 1000) throw Problem.invalid("Send at most 1,000 places at once.");
        return transaction.execute(t -> {
            var r = db.fetchOne("SELECT r.started_at, r.ended_at FROM delivery.route r JOIN delivery.driver d ON d.id = r.driver_id WHERE r.id = ?::uuid AND d.id = ?::uuid AND d.share_location AND r.started_at IS NOT NULL", route, driver.id());
            if (r == null) return 0;
            Instant from = Clock.instant(r.get(0, OffsetDateTime.class)), to = r.get(1) == null ? Instant.now().plusSeconds(AHEAD) : Clock.instant(r.get(1, OffsetDateTime.class));
            var oldest = Instant.now().minusSeconds(settings.get().locationDays() * 86_400L);
            int kept = 0;
            for (var x : spots) {
                Instant at;
                try { at = OffsetDateTime.parse(x.at()).toInstant(); } catch (RuntimeException e) { continue; }
                if (at.isBefore(from) || at.isAfter(to) || at.isBefore(oldest) || x.lat() == null || x.lng() == null || x.lat().abs().doubleValue() > 90 || x.lng().abs().doubleValue() > 180) continue;
                kept += db.execute("INSERT INTO delivery.location (company_id, route_id, driver_id, at, lat, lng, accuracy) VALUES (?::uuid, ?::uuid, ?::uuid, ?::timestamptz, ?::numeric, ?::numeric, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), route, driver.id(), Clock.utc(at), x.lat(), x.lng(), x.accuracy());
            }
            return kept;
        });
    }
}
