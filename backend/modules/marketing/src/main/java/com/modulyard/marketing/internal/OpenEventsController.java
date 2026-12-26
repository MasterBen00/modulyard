package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.GUEST;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The pages of surveys, events and tickets, for anybody who has the address. */
@RestController
@RequestMapping("/api/open/marketing")
class OpenEventsController {

    record SurveyPage(String company, String brand, String title, String about, List<Surveys.Question> questions) {}
    record Thanks(String text) {}
    /** @param left seats that are free, or null without a limit */
    record EventPage(String company, String brand, String name, String about, String when, String place, boolean online, Integer left, boolean over, boolean cancelled) {}
    record Ticket(String company, String brand, String event, String when, String place, String online, String name, String state, boolean cancelled, boolean mayCancel) {}

    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Settings settings;
    private final Addresses addresses;
    private final Surveys surveys;
    private final Events events;
    private final Records records;
    private final Throttle throttle;
    private final int sends;

    OpenEventsController(TransactionTemplate transaction, Company.Current companies, Settings settings, Addresses addresses, Surveys surveys, Events events, Records records, Throttle throttle, @Value("${modulyard.marketing.form-sends-per-10-minutes:10}") int sends) {
        this.transaction = transaction;
        this.companies = companies;
        this.settings = settings;
        this.addresses = addresses;
        this.surveys = surveys;
        this.events = events;
        this.records = records;
        this.throttle = throttle;
        this.sends = sends;
    }

    private <T> T inside(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("marketing form", request.getRemoteAddr(), 300);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (settings.off()) throw Problem.notFound();
                return work.get();
            });
        }
    }

    @GetMapping("/survey/{code}")
    SurveyPage survey(@PathVariable String code, HttpServletRequest request) {
        return inside(Addresses.companyOf(code), request, () -> {
            var s = surveys.open(code);
            var c = companies.get();
            return new SurveyPage(c.name(), c.brandColor(), s.title(), s.about(), s.questions());
        });
    }

    @PostMapping("/survey/{code}")
    Thanks answer(@PathVariable String code, @RequestBody Surveys.Sent sent, HttpServletRequest request) {
        return inside(Addresses.companyOf(code), request, () -> {
            var s = surveys.open(code);
            if (sent.website() == null || sent.website().isBlank()) {
                throttle.use("marketing send " + s.id(), request.getRemoteAddr(), sends);
                surveys.receive(s, sent);
            }
            return new Thanks(s.thanks());
        });
    }

    @GetMapping("/event/{code}")
    EventPage event(@PathVariable String code, HttpServletRequest request) {
        return inside(Addresses.companyOf(code), request, () -> {
            var e = events.open(code);
            var c = companies.get();
            return new EventPage(c.name(), c.brandColor(), e.name(), e.about(), events.when(e), e.place(), e.online() != null, events.left(e), Events.over(e), e.state().equals("CANCELLED"));
        });
    }

    /** The answer is the same for somebody who is on the list already, so nobody can find out who comes. */
    @PostMapping("/event/{code}")
    void register(@PathVariable String code, @RequestBody Events.Sent sent, HttpServletRequest request) {
        inside(Addresses.companyOf(code), request, () -> {
            var e = events.open(code);
            if (sent.website() != null && !sent.website().isBlank()) return null;
            throttle.use("marketing send " + e.id(), request.getRemoteAddr(), sends);
            events.register(e, sent, false);
            return null;
        });
    }

    @GetMapping("/ticket/{token}")
    ResponseEntity<Ticket> ticket(@PathVariable String token, HttpServletRequest request) { return ticket(token, request, false); }

    @PostMapping("/ticket/{token}/cancel")
    ResponseEntity<Ticket> cancel(@PathVariable String token, HttpServletRequest request) { return ticket(token, request, true); }

    private ResponseEntity<Ticket> ticket(String token, HttpServletRequest request, boolean cancel) {
        var place = addresses.read(Addresses.TICKET, token);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inside(place.company(), request, () -> {
            var guest = records.get(GUEST, place.first());
            if (guest.archived()) throw Problem.notFound();
            if (cancel) {
                if (Events.over(events.get(guest.link("eventId")))) throw Problem.conflict("This event has started or was cancelled.");
                events.cancel(guest, "cancelled by the guest");
                guest = records.get(GUEST, place.first());
            }
            var e = events.get(guest.link("eventId"));
            var c = companies.get();
            boolean seat = guest.is("state", "COMING") || guest.is("state", "CAME");
            return new Ticket(c.name(), c.brandColor(), e.name(), events.when(e), e.place(), seat ? e.online() : null, guest.text("name"), guest.text("state"), e.state().equals("CANCELLED"),
                    !Events.over(e) && (guest.is("state", "COMING") || guest.is("state", "WAITING")));
        }));
    }
}
