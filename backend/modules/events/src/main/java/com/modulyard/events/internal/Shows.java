package com.modulyard.events.internal;

import static com.modulyard.events.Events.*;
import static com.modulyard.events.internal.Seats.blank;
import static com.modulyard.events.internal.Seats.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** What has to be right about an event, and what happens to it. */
@Component
class Shows implements Daily {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Seats seats;
    private final Box box;
    private final Post post;
    private final Jobs jobs;

    Shows(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Seats seats, Box box, Post post, Jobs jobs) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.seats = seats;
        this.box = box;
        this.post = post;
        this.jobs = jobs;
    }

    void check(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        OffsetDateTime starts = (OffsetDateTime) d.get("startsAt"), ends = (OffsetDateTime) d.get("endsAt"), doors = (OffsetDateTime) d.get("doorsAt"), sales = (OffsetDateTime) d.get("salesUntil");
        if (starts != null && ends != null && !ends.isAfter(starts)) d.problem("endsAt", "This has to be after the start.");
        if (starts != null && doors != null && doors.isAfter(starts)) d.problem("doorsAt", "Doors open before it starts.");
        if (ends != null && sales != null && sales.isAfter(ends)) d.problem("salesUntil", "This has to be before the end.");
        if (d.text("onlineLink") != null && !d.text("onlineLink").matches("https?://[^\\s]+")) d.problem("onlineLink", "Enter a complete address that starts with https://.");
        if (d.link("hallId") != null) d.set("place", null);
        if (d.get("mostPeople") instanceof Integer n && n < 1) d.problem("mostPeople", "Enter 1 or more, or leave it empty.");
        if (d.get("mostPerBooking") instanceof Integer n && (n < 1 || n > 100)) d.problem("mostPerBooking", "Use 1 to 100.");
        if (d.get("payDays") instanceof Integer n && (n < 1 || n > 90)) d.problem("payDays", "Use 1 to 90.");
        if (d.get("cancelDays") instanceof Integer n && (n < 0 || n > 365)) d.problem("cancelDays", "Use 0 to 365, or leave it empty.");
        if (d.number("fee") != null && d.number("fee").signum() < 0) d.problem("fee", "Use 0 or more.");
        var areas = seats.of(d.link("hallId"));
        var names = new HashSet<String>();
        for (var k : d.lines("kinds")) {
            var name = blank((String) k.get("name"));
            if (name == null) continue;
            if (!names.add(name.toLowerCase(Locale.ROOT))) d.problem("kinds", "There are two kinds called " + name + ".");
            if (k.get("price") == null) k.put("price", BigDecimal.ZERO);
            if (((BigDecimal) k.get("price")).signum() < 0) d.problem("kinds", name + ": the price cannot be below zero.");
            if (k.get("places") instanceof Integer n && n < 1) d.problem("kinds", name + ": enter 1 or more places, or leave it empty.");
            if (k.get("fromOn") instanceof LocalDate from && k.get("untilOn") instanceof LocalDate until && until.isBefore(from)) d.problem("kinds", name + ": the last day of sale is before the first.");
            var area = blank((String) k.get("area"));
            // With one area there is nothing to choose.
            if (area == null && areas.size() == 1) area = areas.values().iterator().next().name();
            if (area != null && !areas.containsKey(area.toLowerCase(Locale.ROOT))) d.problem("kinds", name + ": " + (areas.isEmpty() ? "choose a hall with areas first, or leave the area empty." : "the hall has no area " + area + ". It has " + String.join(", ", areas.values().stream().map(Seats.Area::name).toList()) + "."));
            else if (area == null && !areas.isEmpty()) d.problem("kinds", name + ": for which area? The hall has " + String.join(", ", areas.values().stream().map(Seats.Area::name).toList()) + ".");
            else k.put("area", area == null ? null : areas.get(area.toLowerCase(Locale.ROOT)).name());
        }
        for (var q : d.lines("questions")) if ("CHOICE".equals(q.get("kind")) && Box.choices((String) q.get("choices")).size() < 2) d.problem("questions", q.get("text") + ": write at least two answers, with a comma between them.");
        for (var c : d.lines("crew")) if (c.get("fromAt") instanceof OffsetDateTime from && c.get("untilAt") instanceof OffsetDateTime until && !until.isAfter(from)) d.problem("crew", c.get("name") + ": the end has to be after the start.");
        for (var c : d.lines("costs")) if (c.get("planned") == null) c.put("planned", BigDecimal.ZERO);
        if (!d.isNew()) sold(d);
    }
    /** What somebody holds a ticket for has to stay. */
    private void sold(Draft d) {
        var now = new HashMap<UUID, Map<String, Object>>();
        for (var k : d.lines("kinds")) if (k.get("id") != null) now.put(UUID.fromString(String.valueOf(k.get("id"))), k);
        var gone = new ArrayList<String>();
        for (var t : db.fetch("SELECT kind_id, min(kind), min(area), count(*) FILTER (WHERE state <> 'CANCELLED')::int, count(seat) FILTER (WHERE state <> 'CANCELLED')::int FROM events.ticket WHERE event_id = ?::uuid GROUP BY kind_id", d.before().id())) {
            var kind = now.get(t.get(0, UUID.class));
            if (kind == null) { gone.add(t.get(1, String.class)); continue; }
            int sold = t.get(3, Integer.class);
            if (sold > 0 && !Objects.equals(t.get(2), kind.get("area"))) d.problem("kinds", kind.get("name") + ": " + sold + " tickets were sold for " + (t.get(2) == null ? "no area" : t.get(2)) + ", so the area has to stay.");
            if (kind.get("places") instanceof Integer n && n < sold) d.problem("kinds", kind.get("name") + ": " + sold + " tickets were sold already.");
        }
        if (!gone.isEmpty()) d.problem("kinds", "Tickets were made for " + String.join(", ", gone) + ", so it has to stay. Set its last day of sale instead.");
        if (!Objects.equals(d.before().link("hallId"), d.link("hallId")) && db.fetchOne("SELECT 1 FROM events.ticket WHERE event_id = ?::uuid AND seat IS NOT NULL AND state <> 'CANCELLED' LIMIT 1", d.before().id()) != null) d.problem("hallId", "People have seats in this hall. Make a new event for another hall.");
    }
    /** Everybody who comes has to know a new time or place. */
    void saved(Rec r) {
        var facts = Box.at(r, "startsAt").toInstant() + "|" + Box.at(r, "endsAt").toInstant() + "|" + post.place(r);
        var told = db.fetchSingle("SELECT told FROM events.event WHERE id = ?::uuid", r.id()).get(0, String.class);
        if (facts.equals(told)) return;
        db.execute("UPDATE events.event SET told = ? WHERE id = ?::uuid", facts, r.id());
        if (told != null && !r.is("state", "CANCELLED") && Box.at(r, "endsAt").isAfter(OffsetDateTime.now())) post.changed(r, box);
        // More places may be there now.
        if (told != null) jobs.add(Box.LOOK, new Box.Look(r.id()));
    }
    void open(Rec r) {
        if (r.lines("kinds").isEmpty()) throw Problem.conflict("Write down at least one kind of ticket first.");
        if (Box.at(r, "endsAt").isBefore(OffsetDateTime.now())) throw Problem.conflict("This event is over.");
        records.getObject().set(EVENT, r.id(), with("state", "OPEN"), "put on sale");
        jobs.add(Box.LOOK, new Box.Look(r.id()));
    }
    void pause(Rec r) { records.getObject().set(EVENT, r.id(), with("state", "DRAFT"), "taken off sale"); }
    void callOff(Rec r) {
        records.getObject().set(EVENT, r.id(), with("state", "CANCELLED"), "called off");
        jobs.add(Box.LOOK, new Box.Look(r.id()));
    }
    void archive(Rec r) {
        if (!r.is("state", "CANCELLED") && Box.at(r, "endsAt").isAfter(OffsetDateTime.now()) && db.fetchOne("SELECT 1 FROM events.ticket WHERE event_id = ?::uuid AND state <> 'CANCELLED' LIMIT 1", r.id()) != null) throw Problem.conflict("People have tickets for this event. Call it off first.");
    }

    /** The same event on other days, at the same time of the day. */
    List<UUID> repeat(Rec event, List<LocalDate> days) {
        if (days == null || days.isEmpty()) throw Problem.invalidField("days", "Choose at least one day.");
        if (days.size() > 60) throw Problem.invalidField("days", "Use at most 60 days at once.");
        var zone = companies.get().timeZone();
        var first = Box.at(event, "startsAt").atZoneSameInstant(zone).toLocalDate();
        var made = new ArrayList<UUID>();
        for (var day : days.stream().distinct().sorted().toList()) {
            long by = ChronoUnit.DAYS.between(first, day);
            if (by == 0) throw Problem.invalidField("days", "The event is on " + companies.get().date(day) + " already.");
            if (day.isBefore(companies.get().today())) throw Problem.invalidField("days", companies.get().date(day) + " is over.");
            var values = new HashMap<String, Object>();
            for (var name : List.of("name", "category", "hallId", "place", "onlineLink", "about", "listed", "mostPeople", "mostPerBooking", "payLater", "payDays", "fee", "taxGroupId", "cancelDays", "daily", "rules", "note")) values.put(name, event.get(name));
            for (var name : List.of("startsAt", "endsAt", "doorsAt", "salesUntil")) values.put(name, moved(event.get(name), by));
            for (var name : List.of("kinds", "programme", "questions", "crew", "costs")) values.put(name, event.lines(name).stream().map(l -> {
                var line = new HashMap<>(l);
                line.keySet().removeAll(List.of("id", "actual"));
                line.replaceAll((k, v) -> k.equals("fromOn") ? null : moved(v, by));
                return line;
            }).toList());
            made.add(records.getObject().create(EVENT, values));
        }
        // The picture is one file, and each event shows it.
        for (var id : made) db.execute("UPDATE events.event SET picture = ?::uuid WHERE id = ?::uuid", event.get("picture"), id);
        return made;
    }
    private Object moved(Object value, long days) {
        if (value instanceof OffsetDateTime at) return at.atZoneSameInstant(companies.get().timeZone()).plusDays(days).toOffsetDateTime();
        return value instanceof LocalDate day ? day.plusDays(days) : value;
    }
    int letter(Rec event, String subject, String text) {
        var wrong = new HashMap<String, String>();
        if (blank(subject) == null || subject.length() > 200) wrong.put("subject", "Write what it is about, in at most 200 characters.");
        if (blank(text) == null || text.length() > 10000) wrong.put("text", "Write your message, with at most 10,000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        int people = post.letter(event, subject.strip(), text.strip());
        if (people == 0) throw Problem.conflict("Nobody with a ticket left an email address.");
        db.execute("INSERT INTO events.letter (company_id, event_id, subject, text, people, user_id) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::uuid)", Actor.current().requireCompany(), event.id(), subject.strip(), text.strip(), people, Actor.current().userId());
        return people;
    }
    void checkCode(Draft d) {
        if (d.text("name") != null) d.set("name", d.text("name").strip().toUpperCase(Locale.ROOT));
        if (d.text("name") != null && !d.text("name").matches("[A-Z0-9-]{3,30}")) d.problem("name", "Use 3 to 30 letters and numbers, without spaces.");
        if (d.number("percent") != null && (d.number("percent").signum() < 0 || d.number("percent").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("percent", "Use 0 to 100.");
        if (d.number("amount") != null && d.number("amount").signum() < 0) d.problem("amount", "Use 0 or more.");
        if (d.get("most") instanceof Integer n && n < 1) d.problem("most", "Enter 1 or more, or leave it empty.");
        if (d.text("name") != null && db.fetchOne("SELECT 1 FROM events.code WHERE name = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("name"), d.isNew() ? null : d.before().id()) != null) d.problem("name", "There is a code like this already.");
    }

    @Override public void run(LocalDate today) {
        post.daily(today, box);
        for (var e : db.fetch("SELECT DISTINCT event_id FROM events.booking WHERE state IN ('HELD', 'RESERVED') AND hold_until < now()").getValues(0, UUID.class)) box.tidy(e);
    }

    @Component
    static class LookJob implements Jobs.Handler<Box.Look> {
        private final Box box;
        private final TransactionTemplate transaction;
        LookJob(Box box, TransactionTemplate transaction) { this.box = box; this.transaction = transaction; }
        @Override public String kind() { return Box.LOOK; }
        @Override public Class<Box.Look> payloadType() { return Box.Look.class; }
        @Override public void run(Box.Look look) { transaction.executeWithoutResult(s -> box.tidy(look.event())); }
    }
}
