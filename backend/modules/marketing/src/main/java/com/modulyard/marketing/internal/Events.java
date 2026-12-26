package com.modulyard.marketing.internal;

import static com.modulyard.marketing.Marketing.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Events with free tickets. Mails here are about the event a person asked for, so they need no permission for marketing. */
@Component
class Events implements Daily {

    record Event(UUID id, String name, String state, String about, OffsetDateTime starts, OffsetDateTime ends, String place, String online, Integer seats, boolean open, String thanks, UUID survey, String code) {}
    record Sent(String name, String email, String phone, String website) {}

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d MMM yyyy, HH:mm", Locale.ENGLISH);

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Jobs jobs;
    private final Company.Current companies;
    private final Addresses addresses;
    private final Settings settings;

    Events(DSLContext db, ObjectProvider<Records> records, Jobs jobs, Company.Current companies, Addresses addresses, Settings settings) {
        this.db = db;
        this.records = records;
        this.jobs = jobs;
        this.companies = companies;
        this.addresses = addresses;
        this.settings = settings;
    }

    private Event find(String where, Object value) {
        var r = db.fetchOne("SELECT id, name, state, about, starts_at, ends_at, place, online_link, seats, open, thanks, survey_id, code FROM marketing.event WHERE archived_at IS NULL AND " + where, value);
        return r == null ? null : new Event(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, OffsetDateTime.class), r.get(6, String.class), r.get(7, String.class),
                r.get(8, Integer.class), r.get(9, Boolean.class), r.get(10, String.class), r.get(11, UUID.class), r.get(12, String.class));
    }

    Event open(String code) {
        var event = find("code = ?", code);
        if (event == null || !event.open()) throw Problem.notFound();
        return event;
    }

    Event get(UUID id) {
        var event = find("id = ?::uuid", id);
        if (event == null) throw Problem.notFound();
        return event;
    }

    static boolean over(Event e) { return e.state().equals("CANCELLED") || e.starts().isBefore(OffsetDateTime.now()); }

    /** @return null when there is no limit */
    Integer left(Event e) { return e.seats() == null ? null : Math.max(0, e.seats() - db.fetchSingle("SELECT count(*)::int FROM marketing.guest WHERE event_id = ?::uuid AND state IN ('COMING', 'CAME') AND archived_at IS NULL", e.id()).get(0, Integer.class)); }

    String when(Event e) {
        var zone = companies.get().timeZone();
        var starts = e.starts().atZoneSameInstant(zone);
        var ends = e.ends().atZoneSameInstant(zone);
        return WHEN.format(starts) + " to " + (starts.toLocalDate().equals(ends.toLocalDate()) ? DateTimeFormatter.ofPattern("HH:mm").format(ends) : WHEN.format(ends)) + " (" + zone + " time)";
    }

    private void lock(UUID event) { db.fetch("SELECT 1 FROM marketing.event WHERE id = ?::uuid FOR UPDATE", event); }

    /** Somebody who is on the list already gets the ticket again, and the page says nothing about it. */
    void register(Event event, Sent sent, boolean byStaff) {
        var problems = new LinkedHashMap<String, String>();
        var name = sent.name() == null ? "" : sent.name().strip().replaceAll("[\\s\\p{Cntrl}]+", " ");
        var email = sent.email() == null ? "" : sent.email().strip().toLowerCase(Locale.ROOT);
        var phone = sent.phone() == null || sent.phone().isBlank() ? null : sent.phone().strip();
        if (name.isEmpty() || name.length() > 200) problems.put("name", "Enter a name.");
        if (email.length() > 254 || !email.matches("[^\\s@<>\",;:]+@[^\\s@<>\",;:]+\\.[^\\s@<>\",;:]+")) problems.put("email", "Enter a complete email address.");
        if (phone != null && !phone.matches("[+0-9 ()./-]{5,40}")) problems.put("phone", "Enter a phone number, or leave this empty.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        if (event.state().equals("CANCELLED") || !byStaff && over(event)) throw Problem.conflict("You cannot register for this event any more.");
        // One at a time, so the last seat goes to one person.
        lock(event.id());
        var known = db.fetchOne("SELECT id, state FROM marketing.guest WHERE event_id = ?::uuid AND email = ? AND archived_at IS NULL", event.id(), email);
        if (known != null && !known.get(1).equals("CANCELLED")) {
            tell(event, known.get(0, UUID.class));
            return;
        }
        var left = left(event);
        var values = new HashMap<String, Object>(Map.of("name", name, "state", left != null && left == 0 ? "WAITING" : "COMING"));
        values.put("phone", phone);
        UUID id;
        if (known != null) {
            id = known.get(0, UUID.class);
            records.getObject().set(GUEST, id, values, "registered again");
        } else {
            values.put("eventId", event.id());
            values.put("email", email);
            id = records.getObject().make(GUEST, values);
        }
        tell(event, id);
    }

    private void mail(String to, String subject, String text) { jobs.add(Email.KIND, new Email(to, subject.replaceAll("[\\s\\p{Cntrl}]+", " "), text + "\n\n" + companies.get().name())); }

    private String facts(Event e, boolean seat) { return e.name() + "\n" + when(e) + (e.place() == null ? "" : "\n" + e.place()) + (seat && e.online() != null ? "\nJoin online: " + e.online() : ""); }

    private void tell(Event e, UUID guest) {
        var g = db.fetchSingle("SELECT email, state FROM marketing.guest WHERE id = ?::uuid", guest);
        boolean waits = g.get(1).equals("WAITING");
        mail(g.get(0, String.class), waits ? "You are on the waiting list: " + e.name() : "Your ticket: " + e.name(), (waits ? "All seats are taken. If one becomes free, it is yours and we write to you.\n\n" : "We are happy that you come. Show the ticket behind this link at the door.\n\n")
                + facts(e, !waits) + "\n\nSee it or cancel it here:\n" + addresses.ticket(guest));
    }

    void cancel(Rec guest, String action) {
        if (!guest.is("state", "COMING") && !guest.is("state", "WAITING")) throw Problem.conflict("This cannot be cancelled any more.");
        lock(guest.link("eventId"));
        records.getObject().set(GUEST, guest.id(), Map.of("state", "CANCELLED"), action);
        fill(get(guest.link("eventId")));
    }

    /** Free seats go to those who wait longest. */
    private void fill(Event event) {
        if (over(event)) return;
        while (true) {
            var left = left(event);
            if (left != null && left == 0) return;
            var next = db.fetchOne("SELECT id FROM marketing.guest WHERE event_id = ?::uuid AND state = 'WAITING' AND archived_at IS NULL ORDER BY id LIMIT 1", event.id());
            if (next == null) return;
            records.getObject().set(GUEST, next.get(0, UUID.class), Map.of("state", "COMING"), "got a free seat");
            tell(event, next.get(0, UUID.class));
        }
    }

    Rec came(UUID id) {
        var guest = records.getObject().lock(GUEST, id);
        if (guest.is("state", "CAME")) throw Problem.conflict(guest.text("name") + " is inside already. This ticket was used before.");
        if (!guest.is("state", "COMING")) throw Problem.conflict(guest.text("name") + (guest.is("state", "WAITING") ? " is only on the waiting list." : " cancelled."));
        if (get(guest.link("eventId")).state().equals("CANCELLED")) throw Problem.conflict("This event was cancelled.");
        records.getObject().set(GUEST, id, Map.of("state", "CAME", "cameAt", OffsetDateTime.now()), "came");
        return guest;
    }

    private void check(Draft d) {
        if (d.isNew()) d.set("code", Addresses.code());
        OffsetDateTime starts = (OffsetDateTime) d.get("startsAt"), ends = (OffsetDateTime) d.get("endsAt");
        if (starts != null && ends != null && !ends.isAfter(starts)) d.problem("endsAt", "This has to be after the start.");
        if (d.get("seats") instanceof Integer n && n <= 0) d.problem("seats", "Enter 1 or more, or leave it empty.");
        if (d.text("onlineLink") != null && !Texts.isWebAddress(d.text("onlineLink"))) d.problem("onlineLink", "Enter a complete address that starts with https://.");
    }

    /** Everybody who comes has to know a new time or place. */
    private void saved(Rec r) {
        if (r.version() == 1) {
            db.execute("UPDATE marketing.event SET told_starts_at = starts_at, told_place = place WHERE id = ?::uuid", r.id());
            return;
        }
        var event = get(r.id());
        if (over(event)) return;
        fill(event);
        var before = db.fetchSingle("SELECT told_starts_at, told_place FROM marketing.event WHERE id = ?::uuid", r.id());
        if (before.get(0, OffsetDateTime.class).isEqual(event.starts()) && Objects.equals(before.get(1, String.class), event.place())) return;
        db.execute("UPDATE marketing.event SET told_starts_at = starts_at, told_place = place WHERE id = ?::uuid", r.id());
        for (var g : db.fetch("SELECT id, email FROM marketing.guest WHERE event_id = ?::uuid AND state IN ('COMING', 'WAITING') AND archived_at IS NULL", r.id()))
            mail(g.get(1, String.class), "New time or place: " + event.name(), "Something changed. This is what counts now:\n\n" + facts(event, false) + "\n\nSee it or cancel it here:\n" + addresses.ticket(g.get(0, UUID.class)));
    }

    private void callOff(Rec r) {
        var event = get(r.id());
        records.getObject().set(EVENT, r.id(), Map.of("state", "CANCELLED", "open", false), "cancelled");
        for (var email : db.fetch("SELECT email FROM marketing.guest WHERE event_id = ?::uuid AND state IN ('COMING', 'WAITING') AND archived_at IS NULL", r.id()).getValues(0, String.class))
            mail(email, "Cancelled: " + event.name(), "We are sorry, this does not take place:\n\n" + facts(event, false));
    }

    @Override
    public void run(LocalDate today) {
        if (settings.off()) return;
        var zone = companies.get().timeZone().getId();
        for (var g : db.fetch("""
                UPDATE marketing.guest g SET reminded_at = now() FROM marketing.event e WHERE e.id = g.event_id AND e.state = 'PLANNED' AND e.archived_at IS NULL AND g.archived_at IS NULL AND g.state = 'COMING' AND g.reminded_at IS NULL
                   AND (e.starts_at AT TIME ZONE ?)::date = ?::date + 1 RETURNING g.id, g.email, g.event_id""", zone, today)) {
            var event = get(g.get(2, UUID.class));
            mail(g.get(1, String.class), "Tomorrow: " + event.name(), "We look forward to seeing you tomorrow.\n\n" + facts(event, true) + "\n\nYour ticket, also if you cannot come:\n" + addresses.ticket(g.get(0, UUID.class)));
        }
        for (var g : db.fetch("""
                UPDATE marketing.guest g SET thanked_at = now() FROM marketing.event e WHERE e.id = g.event_id AND e.state = 'PLANNED' AND e.archived_at IS NULL AND g.archived_at IS NULL AND g.state = 'CAME' AND g.thanked_at IS NULL AND e.thanks IS NOT NULL
                   AND (e.ends_at AT TIME ZONE ?)::date BETWEEN ?::date - 7 AND ?::date - 1 RETURNING g.email, g.event_id""", zone, today, today)) {
            var event = get(g.get(1, UUID.class));
            var survey = event.survey() == null ? null : db.fetchOne("SELECT code FROM marketing.survey WHERE id = ?::uuid AND open AND archived_at IS NULL", event.survey());
            mail(g.get(0, String.class), "Thank you for coming: " + event.name(), event.thanks() + (survey == null ? "" : "\n\nTell us what you think. We do not see who answers:\n" + addresses.survey(survey.get(0, String.class))));
        }
    }

    @Configuration
    static class Types {
        @Bean
        RecordType marketingEvent(ObjectProvider<Events> events) {
            return new RecordType(EVENT, "Event", "Events", "marketing.event", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("state", "State", "PLANNED", "Planned", "CANCELLED", "Cancelled").startingWith("PLANNED").asReadOnly(),
                    Field.of("startsAt", "Starts", Kind.MOMENT).asRequired(), Field.of("endsAt", "Ends", Kind.MOMENT).asRequired(), Field.text("place", "Place"), Field.text("onlineLink", "Address to join online, only for guests").hiddenInList(),
                    Field.of("seats", "Seats, empty for no limit", Kind.WHOLE_NUMBER), Field.of("open", "People can register", Kind.YES_NO), Field.of("about", "About it", Kind.LONG_TEXT).hiddenInList(),
                    Field.of("thanks", "Mail to who came, the morning after", Kind.LONG_TEXT).hiddenInList(), Field.link("surveyId", "Survey in that mail", SURVEY).hiddenInList(), Field.text("code", "Code in the address").asReadOnly().hiddenInList())
                    .sortedBy("-startsAt").beforeSave(d -> { d.setIfEmpty("state", "PLANNED"); events.getObject().check(d); }).afterSave(r -> events.getObject().saved(r))
                    .lockedWhen(r -> r.is("state", "CANCELLED") ? java.util.Optional.of("This event was cancelled.") : java.util.Optional.empty())
                    .action(new Action("callOff", "Cancel the event", EVENT + ".edit", true, r -> r.is("state", "PLANNED") && ((OffsetDateTime) r.get("startsAt")).isAfter(OffsetDateTime.now()), r -> events.getObject().callOff(r)));
        }

        @Bean
        RecordType marketingGuest(ObjectProvider<Events> events) {
            return new RecordType(GUEST, "Guest", "Guests of events", "marketing.guest", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.of("email", "Email", Kind.EMAIL).asReadOnly().searchable(), Field.link("eventId", "Event", EVENT).asReadOnly(),
                    Field.choice("state", "State", "COMING", "Comes", "WAITING", "On the waiting list", "CAME", "Came", "CANCELLED", "Cancelled").asReadOnly(), Field.of("phone", "Phone", Kind.PHONE).asReadOnly().hiddenInList(), Field.of("cameAt", "Came at", Kind.MOMENT).asReadOnly())
                    .createdBySystem().sortedBy("-createdAt")
                    .action(new Action("came", "Came", GUEST + ".edit", false, r -> r.is("state", "COMING"), r -> events.getObject().came(r.id())))
                    .action(new Action("cancel", "Cancel", GUEST + ".edit", true, r -> r.is("state", "COMING") || r.is("state", "WAITING"), r -> events.getObject().cancel(r, "cancelled")));
        }
    }
}
