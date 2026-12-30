package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.JOB;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The page behind the link a customer got. It tells about this one parcel: no address, no other stops and no place of the driver. */
@RestController
@RequestMapping("/api/open/delivery")
class OpenTracking {

    record Step(String text, String at) {}
    /** @param cash what to have ready, or null; times are text already, as the customer reads them where the company is */
    record Tracked(String company, String number, String kind, String state, String day, String window, String expected, boolean late, String driver, int parcels, String cash, boolean code, String because, String receivedBy, List<Step> steps, List<Day> days, boolean canNote, String note) {}

    /** @param windows such as "09:00 to 12:00", empty when the whole day is fine */
    record Day(LocalDate date, String text, List<String> windows) {}
    record Wish(LocalDate date, String window, String note) {}

    private static final int LOOKS = 300, MOST_CHANGES = 3, DAYS_AHEAD = 10;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final Company.Current companies;
    private final Planning planning;
    private final Settings settings;
    private final Throttle throttle;
    private final JobRules jobs;
    private final Areas areas;
    private final Room room;
    private final Notifications notifications;

    OpenTracking(DSLContext db, TransactionTemplate transaction, Records records, Company.Current companies, Planning planning, Settings settings, Throttle throttle, JobRules jobs, Areas areas, Room room, Notifications notifications) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.companies = companies;
        this.planning = planning;
        this.settings = settings;
        this.throttle = throttle;
        this.jobs = jobs;
        this.areas = areas;
        this.room = room;
        this.notifications = notifications;
    }

    @GetMapping("/{token}")
    ResponseEntity<Tracked> track(@PathVariable String token, HttpServletRequest request) {
        throttle.use("delivery", request.getRemoteAddr(), LOOKS);
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex, nofollow").body(transaction.execute(t -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'delivery' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return find(token);
            }));
        }
    }

    /** Another day, or where to leave it. Only while no driver is on the way. */
    @PostMapping("/{token}/wish")
    Tracked wish(@PathVariable String token, @RequestBody Wish wish, HttpServletRequest request) {
        throttle.use("delivery-wish", request.getRemoteAddr(), 30);
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return transaction.execute(t -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'delivery' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                var id = job(token);
                var job = records.get(JOB, id);
                var note = wish.note() == null || wish.note().isBlank() ? null : wish.note().strip();
                if (note != null && note.length() > 500) throw Problem.invalidField("note", "Use at most 500 characters.");
                if (!canNote(job)) throw Problem.conflict("This can no longer be changed here. Please contact us.");
                boolean moved = wish.date() != null && !(wish.date().equals(job.date("date")) && job.is("state", "NEW") && (wish.window() == null || wish.window().equals(job.text("windowFrom") + " to " + job.text("windowTo"))));
                var values = new HashMap<String, Object>();
                values.put("customerNote", note);
                if (moved) {
                    var day = days(job).stream().filter(d -> d.date().equals(wish.date())).findFirst().orElseThrow(() -> Problem.conflict("This day is no longer free. Choose another one."));
                    if (!day.windows().isEmpty() && !day.windows().contains(wish.window())) throw Problem.invalidField("window", "Choose a time.");
                    var planner = db.fetchSingle("SELECT coalesce((SELECT r.created_by FROM delivery.route r WHERE r.id = j.route_id), j.created_by) FROM delivery.job j WHERE j.id = ?::uuid", id).get(0, UUID.class);
                    if (job.is("state", "PLANNED")) planning.takeOff(id, false);
                    else if (!records.lock(JOB, id).text("state").equals(job.text("state"))) throw Problem.conflict("Something just changed. Load this page again.");
                    else if (job.is("state", "FAILED")) jobs.free(id, "NEW", "to try again", Map.of());
                    var times = day.windows().isEmpty() ? null : wish.window().split(" to ");
                    values.put("date", wish.date());
                    values.put("windowFrom", times == null ? null : times[0]);
                    values.put("windowTo", times == null ? null : times[1]);
                    var said = "The customer chose " + companies.get().date(wish.date()) + (times == null ? "" : ", " + wish.window()) + ".";
                    jobs.event(id, null, "PICKED", said, Instant.now());
                    if (planner != null) notifications.send(Notifications.Kind.ALERT, List.of(planner), job.text("number") + " for " + job.text("recipient") + ": " + said, JOB, id);
                }
                records.set(JOB, id, values, "changed by the customer");
                return find(token);
            });
        }
    }

    private boolean canNote(Rec job) { return settings.get().pickDay() && List.of("NEW", "PLANNED", "FAILED").contains(job.text("state")); }

    /** The days with room, as the area says. Empty when the customer cannot choose. */
    private List<Day> days(Rec job) {
        var s = settings.get();
        if (!canNote(job) || job.is("state", "FAILED") && (Integer) job.get("tries") >= s.mostTries() || job.is("state", "PLANNED") && jobs.withDriver(job.id()) != null) return List.of();
        if (db.fetchSingle("SELECT count(*) FROM delivery.event WHERE job_id = ?::uuid AND kind = 'PICKED'", job.id()).get(0, Integer.class) >= MOST_CHANGES) return List.of();
        var company = companies.get();
        var found = new ArrayList<Day>();
        var fits = room.days(company.today().plusDays(1), DAYS_AHEAD);
        for (int i = 1; i <= DAYS_AHEAD; i++) {
            var date = company.today().plusDays(i);
            if (!fits.isEmpty() && !fits.get(i - 1).fits(job.number("weight"))) continue;
            var free = areas.free(job.link("areaId"), date, job.id());
            if (free != null) found.add(new Day(date, date.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) + ", " + company.date(date), free));
        }
        return found;
    }

    private UUID job(String token) {
        var row = db.fetchOne("""
                SELECT id FROM delivery.job j WHERE track_code = ? AND archived_at IS NULL AND kind <> 'TRANSFER'
                   AND (state NOT IN ('DONE', 'RETURNED', 'CANCELLED') OR coalesce(done_at, (SELECT max(e.saved_at) FROM delivery.event e WHERE e.job_id = j.id)) > now() - ? * interval '1 day')""", token, settings.get().trackDays());
        if (row == null) throw Problem.notFound();
        return row.get(0, UUID.class);
    }

    private Tracked find(String token) {
        var id = job(token);
        var job = records.get(JOB, id);
        var company = companies.get();
        var zone = company.timeZone();
        boolean out = job.is("state", "OUT"), open = out || List.of("NEW", "PLANNED").contains(job.text("state"));
        // Only the driver's own order of stops is known to us, so before the start there is no time to promise.
        Instant eta = !out || job.get("routeId") == null ? null : planning.plan(planning.route(job.link("routeId"))).steps().stream().filter(s -> s.stop().job().equals(id)).map(Planning.Step::eta).findFirst().orElse(null);
        var steps = db.resultQuery("SELECT kind, at FROM delivery.event WHERE job_id = ?::uuid AND kind IN ('MADE', 'OUT', 'ARRIVED', 'FAILED', 'DONE', 'DEPOT', 'RETURNED', 'CANCELLED', 'PICKED') ORDER BY at DESC, id DESC", id).fetch(r -> new Step(words(r.get(0, String.class), job.is("kind", "COLLECT")), company.moment(r.get(1, OffsetDateTime.class))));
        var due = job.number("cashDue");
        LocalDate day = job.date("date");
        return new Tracked(company.name(), job.text("number"), job.text("kind"), job.text("state"), company.date(day), Clock.window(job.text("windowFrom"), job.text("windowTo")), eta == null ? null : Clock.time(eta, zone), eta != null && eta.isAfter(Clock.due(day, job.text("windowTo"), zone)),
                out || job.is("state", "DONE") ? (job.get("courierId") != null ? job.labels().get("courierId") : Messages.firstName(job.labels().get("driverId"))) : null, (Integer) job.get("parcels"), !open || due.signum() == 0 ? null : company.currencyCode() + " " + company.money(due), open && job.is("proof", "CODE"),
                job.is("state", "FAILED") ? job.text("failedBecause") : null, job.is("state", "DONE") ? job.text("receivedBy") : null, steps, days(job), canNote(job), job.text("customerNote"));
    }

    private static String words(String kind, boolean collects) {
        return switch (kind) {
            case "MADE" -> collects ? "We know that you have something to send back" : "We have your order";
            case "PICKED" -> "You chose another day";
            case "OUT" -> "The driver is on the way";
            case "ARRIVED" -> "The driver is at the door";
            case "FAILED" -> "It did not work";
            case "DEPOT" -> "The parcel is at our depot";
            case "RETURNED" -> "It went back to the sender";
            case "CANCELLED" -> "Cancelled";
            default -> collects ? "Collected" : "Delivered";
        };
    }
}
