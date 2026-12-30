package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Only the device address works with an API key. Everything else is for people who are signed in. */
@RestController
class HrController {

    record Punch(String direction, String key) {}
    record Swipe(String id, String person, String at, String direction) {}
    record Swipes(String device, List<Swipe> punches) {}
    record Taken(String id, String result, String problem) {}
    record Decision(boolean yes, String note) {}
    record WageBody(BigDecimal amount) {}
    record WageView(BigDecimal amount, String currency) {}
    record Repay(List<UUID> claims, LocalDate on, String how, String reference, UUID bankId) {}
    /** @param endSignIn whether their sign-in to this company stops after the last day */
    record Leaves(LocalDate on, String reason, boolean checklist, boolean endSignIn) {}
    record Day(LocalDate on) {}
    record Done(boolean done) {}
    record Slot(UUID employeeId, LocalDate day, UUID shiftId, boolean clear) {}
    record Preview(BigDecimal days, List<Leave.LeaveDay> each, List<Leave.Away> conflicts, Leave.Balance balance) {}
    record Contract(Pages.Terms terms, BigDecimal amount, String currency) {}

    private final Records records;
    private final People people;
    private final Clock clock;
    private final Leave leave;
    private final Claims claims;
    private final Decisions decisions;
    private final PrivateDetails details;
    private final Contracts contracts;
    private final Checklists checklists;
    private final Pages pages;
    private final Settings settings;
    private final BangladeshStart start;
    private final CountryStart countryStart;
    private final Planning planning;

    HrController(Records records, People people, Clock clock, Leave leave, Claims claims, Decisions decisions, PrivateDetails details, Contracts contracts, Checklists checklists, Pages pages, Settings settings, BangladeshStart start, CountryStart countryStart, Planning planning) {
        this.records = records;
        this.people = people;
        this.clock = clock;
        this.leave = leave;
        this.claims = claims;
        this.decisions = decisions;
        this.details = details;
        this.contracts = contracts;
        this.checklists = checklists;
        this.pages = pages;
        this.settings = settings;
        this.start = start;
        this.countryStart = countryStart;
        this.planning = planning;
    }

    // ---- devices

    /** Up to 500 at once. Each gets its own answer, so one wrong card does not hold up the others. Sending again is harmless. */
    @PostMapping("/api/m/hr/punches")
    @Transactional
    public List<Taken> punches(@RequestBody Swipes swipes) {
        Actor.current().require(HrTypes.PUNCH);
        var device = swipes.device() == null ? "" : swipes.device().strip();
        if (device.isEmpty() || device.length() > 100) throw Problem.invalidField("device", "Send the name of the device.");
        if (swipes.punches() == null || swipes.punches().isEmpty() || swipes.punches().size() > 500) throw Problem.invalidField("punches", "Send between 1 and 500.");
        record Ready(int place, Swipe swipe, People.Person person, Instant at) {}
        var answers = new Taken[swipes.punches().size()];
        var ready = new ArrayList<Ready>();
        for (int i = 0; i < answers.length; i++) {
            var swipe = swipes.punches().get(i);
            try {
                if (swipe.id() != null && swipe.id().length() > 200) throw Problem.invalid("Use an id of at most 200 characters.");
                if (swipe.direction() != null && !List.of("IN", "OUT").contains(swipe.direction())) throw Problem.invalid("The direction is IN, OUT, or left out.");
                var found = people.find("WHERE lower(e.code) = lower(?) AND e.archived_at IS NULL", swipe.person());
                if (found.isEmpty()) throw Problem.invalid("Nobody has the staff number " + swipe.person() + ".");
                ready.add(new Ready(i, swipe, found.getFirst(), time(swipe.at(), found.getFirst())));
            } catch (Problem e) {
                answers[i] = new Taken(swipe.id(), "refused", e.getMessage());
            }
        }
        // One person after the other in a fixed order, so two devices at once never wait for each other.
        ready.sort(java.util.Comparator.comparing((Ready r) -> r.person().id()).thenComparing(Ready::at));
        for (var r : ready) {
            var key = "device " + device + " " + (r.swipe().id() == null ? r.person().id() + " " + r.at() : r.swipe().id());
            try {
                answers[r.place()] = new Taken(r.swipe().id(), clock.punch(r.person(), r.at(), r.swipe().direction(), "DEVICE", device, key), null);
            } catch (Problem e) {
                answers[r.place()] = new Taken(r.swipe().id(), "refused", e.getMessage());
            }
        }
        return List.of(answers);
    }

    /** "2027-01-15T09:00:00+06:00", or without the offset for a clock that shows the time of the person's branch. */
    private Instant time(String at, People.Person person) {
        try {
            return OffsetDateTime.parse(at).toInstant();
        } catch (java.time.DateTimeException | NullPointerException e) {
            try {
                var local = LocalDateTime.parse(at);
                return local.atZone(planning.book(List.of(person.id()), local.toLocalDate(), local.toLocalDate()).zone(person.id(), local.toLocalDate())).toInstant();
            } catch (java.time.DateTimeException | NullPointerException wrong) {
                throw Problem.invalid("Send the time like 2027-01-15T09:00:00+06:00.");
            }
        }
    }

    // ---- my own page

    @GetMapping("/api/hr/me")
    @Transactional(readOnly = true)
    public Pages.Me me() { return pages.me(); }

    @PostMapping("/api/hr/me/punch")
    @Transactional
    public void punch(@RequestBody Punch punch) {
        var me = people.lock(people.me().id());
        if (punch.key() == null || punch.key().length() > 100 || !List.of("IN", "OUT").contains(String.valueOf(punch.direction()))) throw Problem.invalid("Reload the page and try again.");
        var now = Instant.now();
        var open = clock.open(me.id(), now);
        var key = "web " + me.id() + " " + punch.key();
        if (punch.direction().equals("IN") && open != null && !clock.known(key)) throw Problem.conflict("You already arrived. Reload to see since when.");
        if (punch.direction().equals("OUT") && open == null && !clock.known(key)) throw Problem.conflict("You already left, or your arrival is missing. Ask for a correction.");
        if (clock.punch(me, now, punch.direction(), "WEB", null, key).equals("ignored")) throw Problem.conflict("You just did this. Wait a minute, or ask for a correction.");
    }

    @GetMapping("/api/hr/people/{id}/time")
    @Transactional(readOnly = true)
    public Pages.Time time(@PathVariable UUID id, @RequestParam LocalDate from, @RequestParam LocalDate to) { return pages.time(id, from, to); }

    @GetMapping("/api/hr/people/{id}/balances")
    @Transactional(readOnly = true)
    public List<Leave.Balance> balances(@PathVariable UUID id, @RequestParam(required = false) LocalDate on) { return pages.balances(id, on); }

    private Map<String, Object> mine(Map<String, Object> values, String... allowed) {
        var clean = new HashMap<String, Object>();
        for (var name : allowed) if (values.containsKey(name)) clean.put(name, values.get(name));
        clean.put("employeeId", people.me().id());
        return clean;
    }

    /** What a request would take, before it is sent. */
    @PostMapping("/api/hr/me/leave/preview")
    @Transactional(readOnly = true)
    public Preview preview(@RequestBody Leave.Wish wish) { return leave.preview(people.me(), wish); }

    @PostMapping("/api/hr/me/leave")
    @Transactional
    public Map<String, UUID> askLeave(@RequestBody Map<String, Object> values) {
        var mine = mine(values, "leaveTypeId", "startsOn", "endsOn", "startsMidday", "endsMidday", "note");
        return Map.of("id", Actor.withModuleRights(() -> records.create(LEAVE_REQUEST, mine)));
    }

    @PostMapping("/api/hr/me/corrections")
    @Transactional
    public Map<String, UUID> askCorrection(@RequestBody Map<String, Object> values) {
        var mine = mine(values, "attendanceId", "day", "fromTime", "toTime", "remove", "reason");
        return Map.of("id", Actor.withModuleRights(() -> records.create(CORRECTION, mine)));
    }

    @PostMapping("/api/hr/me/claims")
    @Transactional
    public Map<String, UUID> claim(@RequestBody Map<String, Object> values) {
        var mine = mine(values, "name", "lines");
        claims.checkProjects(mine.get("lines"));
        return Map.of("id", Actor.withModuleRights(() -> records.create(CLAIM, mine)));
    }

    @PutMapping("/api/hr/me/claims/{id}")
    @Transactional
    public void changeClaim(@PathVariable UUID id, @RequestBody Map<String, Object> values) {
        var claim = decisions.read(CLAIM, id);
        var mine = mine(values, "name", "lines");
        claims.checkProjects(mine.get("lines"));
        if (!claim.get("employeeId").equals(mine.get("employeeId"))) throw Problem.notFound();
        var version = values.get("version") instanceof Integer v ? v : claim.version();
        Actor.withModuleRights(() -> {
            records.change(CLAIM, id, version, mine);
            return null;
        });
    }

    @GetMapping("/api/hr/me/details/{kind}")
    @Transactional
    public Map<String, String> myDetails(@PathVariable String kind) { return details.own(people.me(), kind); }

    @PutMapping("/api/hr/me/details/PERSONAL")
    @Transactional
    public void changeMyDetails(@RequestBody Map<String, String> values) { details.save(people.me().id(), "PERSONAL", values, true); }

    @GetMapping("/api/hr/me/benefits")
    @Transactional(readOnly = true)
    public List<Pages.MyBenefit> myBenefits() { return pages.benefits(people.me().id()); }

    @GetMapping("/api/hr/me/wage")
    @Transactional
    public List<Contract> myWage() {
        var me = people.me();
        var terms = pages.terms(me.id());
        var wages = details.wages(me.id(), terms.stream().map(Pages.Terms::id).toList(), "Their own page", true);
        return terms.stream().map(t -> new Contract(t, wages.get(t.id()) == null ? null : wages.get(t.id()).amount(), wages.get(t.id()) == null ? null : wages.get(t.id()).currency())).toList();
    }

    @GetMapping("/api/hr/me/looks")
    @Transactional(readOnly = true)
    public List<PrivateDetails.Look> myLooks() { return details.looks(people.me().id()); }

    // ---- requests

    @GetMapping("/api/hr/requests/{type}/{id}")
    @Transactional(readOnly = true)
    public Pages.Detail request(@PathVariable String type, @PathVariable UUID id) { return pages.request(type, id); }

    @PostMapping("/api/hr/requests/{type}/{id}/decide")
    @Transactional
    public void decide(@PathVariable String type, @PathVariable UUID id, @RequestBody Decision decision) { decisions.decide(type, id, decision.yes(), decision.note()); }

    @PostMapping("/api/hr/requests/{type}/{id}/take-back")
    @Transactional
    public void takeBack(@PathVariable String type, @PathVariable UUID id) {
        switch (type) {
            case LEAVE_REQUEST -> leave.cancel(id);
            case CLAIM -> claims.takeBack(id);
            default -> throw Problem.notFound();
        }
    }

    @PostMapping("/api/hr/claims/{id}/submit")
    @Transactional
    public void submit(@PathVariable UUID id) { claims.submit(id); }

    @PostMapping("/api/hr/claims/{id}/receipts")
    @Transactional
    public Map<String, UUID> addReceipt(@PathVariable UUID id, @RequestParam MultipartFile file) throws IOException { return Map.of("id", claims.addReceipt(id, file.getOriginalFilename(), file.getBytes())); }

    @DeleteMapping("/api/hr/claims/{id}/receipts/{receipt}")
    @Transactional
    public void removeReceipt(@PathVariable UUID id, @PathVariable UUID receipt) { claims.removeReceipt(id, receipt); }

    @GetMapping("/api/hr/claims/{id}/receipts/{receipt}")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> receipt(@PathVariable UUID id, @PathVariable UUID receipt) {
        pages.request(CLAIM, id);
        var file = claims.receipt(id, receipt);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType())).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'").header("X-Content-Type-Options", "nosniff").body(file.content());
    }

    @PostMapping("/api/hr/claims/repaid")
    @Transactional
    public void repaid(@RequestBody Repay body) {
        Actor.current().require(Claims.REPAY);
        claims.repaid(body.claims() == null ? List.of() : body.claims(), body.on(), body.how(), body.reference(), body.bankId(), true);
    }

    // ---- everybody and the team

    @GetMapping("/api/hr/chart")
    @Transactional(readOnly = true)
    public List<Pages.Node> chart() { return pages.chart(); }

    @GetMapping("/api/hr/calendar")
    @Transactional(readOnly = true)
    public Pages.Calendar calendar(@RequestParam LocalDate from, @RequestParam LocalDate to, @RequestParam(required = false) UUID department) { return pages.calendar(from, to, department); }

    @GetMapping("/api/hr/roster")
    @Transactional(readOnly = true)
    public Pages.Roster roster(@RequestParam LocalDate from, @RequestParam LocalDate to, @RequestParam(required = false) UUID department) { return pages.roster(from, to, department); }

    @PutMapping("/api/hr/roster")
    @Transactional
    public void setRoster(@RequestBody Slot slot) { pages.setRoster(slot.employeeId(), slot.day(), slot.shiftId(), slot.clear()); }

    @GetMapping("/api/hr/team")
    @Transactional(readOnly = true)
    public Pages.Team team(@RequestParam(required = false) LocalDate day) { return pages.team(day); }

    // ---- for HR

    @GetMapping("/api/hr/people/{id}/details/{kind}")
    @Transactional
    public Map<String, String> see(@PathVariable UUID id, @PathVariable String kind) {
        people.get(id);
        return details.see(id, kind, "Employee page");
    }

    @PutMapping("/api/hr/people/{id}/details/{kind}")
    @Transactional
    public void change(@PathVariable UUID id, @PathVariable String kind, @RequestBody Map<String, String> values) {
        people.get(id);
        details.save(id, kind, values, false);
    }

    @GetMapping("/api/hr/people/{id}/looks")
    @Transactional(readOnly = true)
    public List<PrivateDetails.Look> looks(@PathVariable UUID id) {
        Actor.current().require(PrivateDetails.LOG);
        people.get(id);
        return details.looks(id);
    }

    @GetMapping("/api/hr/contracts/{id}/wage")
    @Transactional
    public WageView wage(@PathVariable UUID id) {
        var wage = details.wage(id, "Contract page");
        return new WageView(wage == null ? null : wage.amount(), wage == null ? null : wage.currency());
    }

    @PutMapping("/api/hr/contracts/{id}/wage")
    @Transactional
    public void setWage(@PathVariable UUID id, @RequestBody WageBody body) { details.setWage(id, body.amount()); }

    @PostMapping("/api/hr/contracts/{id}/new-terms")
    @Transactional
    public Map<String, UUID> newTerms(@PathVariable UUID id, @RequestBody Contracts.Terms terms) { return Map.of("id", contracts.newTerms(id, terms)); }

    @PostMapping("/api/hr/people/{id}/leaves")
    @Transactional
    public void leaves(@PathVariable UUID id, @RequestBody Leaves body) {
        Actor.current().require(EMPLOYEE + ".edit");
        records.get(EMPLOYEE, id);
        var person = people.lock(id);
        people.leaves(person, body.on(), body.reason());
        people.signInEnds(id, body.endSignIn());
        leave.cancelAfter(person, body.on());
        if (body.checklist()) checklists.start(person, "LEAVING", body.on());
    }

    @PostMapping("/api/hr/people/{id}/comes-back")
    @Transactional
    public void comesBack(@PathVariable UUID id, @RequestBody Day body) {
        Actor.current().require(EMPLOYEE + ".edit");
        records.get(EMPLOYEE, id);
        people.comesBack(people.lock(id), body.on());
    }

    @PostMapping("/api/hr/people/{id}/joining-list")
    @Transactional
    public Map<String, Integer> joiningList(@PathVariable UUID id) {
        Actor.current().require(STEP + ".create");
        records.get(EMPLOYEE, id);
        var person = people.lock(id);
        return Map.of("added", checklists.start(person, "JOINING", person.joinedOn()));
    }

    @GetMapping("/api/hr/people/{id}/steps")
    @Transactional(readOnly = true)
    public List<Checklists.Step> steps(@PathVariable UUID id) {
        Actor.current().require(STEP + ".view");
        records.get(EMPLOYEE, id);
        return checklists.of(id, null);
    }

    @PutMapping("/api/hr/steps/{id}/done")
    @Transactional
    public void done(@PathVariable UUID id, @RequestBody Done body) { checklists.done(id, body.done()); }

    // ---- settings

    @GetMapping("/api/hr/settings")
    @Transactional(readOnly = true)
    public Settings.View settings() {
        Actor.current().require(Settings.MANAGE);
        return settings.get();
    }

    @PutMapping("/api/hr/settings")
    @Transactional
    public void settings(@RequestBody Settings.View next) { settings.set(next); }

    @GetMapping("/api/hr/start/bangladesh")
    @Transactional(readOnly = true)
    public BangladeshStart.About bangladesh() {
        Actor.current().require(Settings.MANAGE);
        return start.about();
    }

    @PostMapping("/api/hr/start/bangladesh")
    @Transactional
    public void startBangladesh(@RequestBody BangladeshStart.Wish wish) { start.start(wish); }

    @GetMapping("/api/hr/start")
    @Transactional(readOnly = true)
    public CountryStart.About countryStart() {
        Actor.current().require(Settings.MANAGE);
        return countryStart.about();
    }

    @PostMapping("/api/hr/start")
    @Transactional
    public void startCountry(@RequestBody CountryStart.Wish wish) { countryStart.start(wish); }
}
