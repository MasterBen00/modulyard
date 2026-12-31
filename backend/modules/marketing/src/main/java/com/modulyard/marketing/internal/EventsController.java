package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Guests of an event, the door, and what a survey says. */
@RestController
@RequestMapping("/api/m/marketing")
class EventsController {

    record Guest(UUID id, String name, String email, String state, OffsetDateTime cameAt) {}
    record EventView(String address, boolean open, long coming, long waiting, long came, long cancelled, List<Guest> guests) {}
    record Scan(String ticket) {}
    record Came(String name) {}

    private final DSLContext db;
    private final Records records;
    private final Events events;
    private final Surveys surveys;
    private final Addresses addresses;

    EventsController(DSLContext db, Records records, Events events, Surveys surveys, Addresses addresses) {
        this.db = db;
        this.records = records;
        this.events = events;
        this.surveys = surveys;
        this.addresses = addresses;
    }

    @GetMapping("/surveys/{id}/results")
    @Transactional(readOnly = true)
    public Surveys.Results results(@PathVariable UUID id) {
        var survey = records.get(SURVEY, id);
        return surveys.results(id, survey.text("code"), survey.yes("open") && !survey.archived());
    }

    @GetMapping("/events/{id}")
    @Transactional(readOnly = true)
    public EventView event(@PathVariable UUID id, @RequestParam(defaultValue = "") String find) {
        var event = records.get(EVENT, id);
        allGuests("view");
        var n = db.fetchSingle("SELECT count(*) FILTER (WHERE state = 'COMING'), count(*) FILTER (WHERE state = 'WAITING'), count(*) FILTER (WHERE state = 'CAME'), count(*) FILTER (WHERE state = 'CANCELLED') FROM marketing.guest WHERE event_id = ?::uuid AND archived_at IS NULL", id);
        var guests = db.resultQuery("SELECT id, name, email, state, came_at FROM marketing.guest WHERE event_id = ?::uuid AND archived_at IS NULL AND state <> 'CANCELLED' AND (position(lower(?) in lower(name)) > 0 OR position(lower(?) in email) > 0) ORDER BY lower(name), id LIMIT 50", id, find.strip(), find.strip())
                .fetch(r -> new Guest(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class)));
        return new EventView(addresses.event(event.text("code")), event.yes("open"), n.get(0, Long.class), n.get(1, Long.class), n.get(2, Long.class), n.get(3, Long.class), guests);
    }

    /** Guests have no owner, so somebody who sees only their own records sees none. */
    static void allGuests(String right) {
        if (Actor.current().require(GUEST + "." + right) != com.modulyard.platform.Scope.ALL) throw Problem.notAllowed("This needs access to all guests.");
    }

    @PostMapping("/events/{id}/guests")
    @Transactional
    public void add(@PathVariable UUID id, @RequestBody Events.Sent sent) {
        records.get(EVENT, id);
        allGuests("edit");
        Actor.withModuleRights(() -> { events.register(events.get(id), sent, true); return null; });
    }

    @PostMapping("/events/{id}/guests/{guest}/came")
    @Transactional
    public Came came(@PathVariable UUID id, @PathVariable UUID guest) { return inside(id, guest); }

    /** The picture on a ticket holds the address of the ticket's page. */
    @PostMapping("/events/{id}/door")
    @Transactional
    public Came door(@PathVariable UUID id, @RequestBody Scan scan) {
        var text = scan.ticket() == null ? "" : scan.ticket().strip();
        var place = addresses.find(Addresses.TICKET, text.substring(text.lastIndexOf('/') + 1)).filter(p -> p.company().equals(Actor.current().requireCompany())).orElseThrow(() -> Problem.conflict("This is not one of our tickets."));
        return inside(id, place.first());
    }

    private Came inside(UUID event, UUID guest) {
        records.get(EVENT, event);
        allGuests("edit");
        if (db.fetchOne("SELECT 1 FROM marketing.guest WHERE id = ?::uuid AND event_id = ?::uuid AND archived_at IS NULL LIMIT 1", guest, event) == null) throw Problem.conflict("This ticket is for another event.");
        return new Came(Actor.withModuleRights(() -> events.came(guest)).text("name"));
    }
}
