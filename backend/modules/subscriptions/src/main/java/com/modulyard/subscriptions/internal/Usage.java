package com.modulyard.subscriptions.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What customers used, sent by other systems. The sender's own id makes an event count once, however often it is sent. */
@Component
class Usage {

    static final int MOST = 1000;

    /** @param id chosen by the sender; @param subscription its number or id; @param at empty for now */
    record Event(String id, String subscription, String unit, BigDecimal quantity, OffsetDateTime at) {}
    /** @param repeated how many we had already */
    record Answer(int counted, int repeated) {}
    private record Target(UUID id, String number, String state, LocalDate clock, LocalDate startsOn, List<String> units) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final com.modulyard.platform.Jobs jobs;

    Usage(DSLContext db, Company.Current companies, com.modulyard.platform.Jobs jobs) {
        this.db = db;
        this.jobs = jobs;
        this.companies = companies;
    }

    /** Shares a lock on the subscription, so a bill that is being made waits for it, or comes first. */
    private Target target(String name) {
        return db.resultQuery("""
                SELECT s.id, s.number, s.state, s.clock_on, s.starts_on, ARRAY(SELECT p.unit FROM subscriptions.price p WHERE p.kind = 'USAGE' AND (p.id = s.price_id OR p.id IN (SELECT a.price_id FROM subscriptions.subscription_add_on a WHERE a.parent_id = s.id)))
                  FROM subscriptions.subscription s WHERE (s.number = ? OR s.id = ?::uuid) AND s.archived_at IS NULL FOR SHARE""", name, uuid(name))
                .fetchOne(r -> new Target(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), List.of(r.get(5, String[].class))));
    }

    private static UUID uuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** All of them or none, so the same list can simply be sent again. */
    Answer report(List<Event> events) {
        if (events == null || events.isEmpty()) throw Problem.invalidField("events", "Send at least one event.");
        if (events.size() > MOST) throw Problem.invalidField("events", "Send at most " + MOST + " events at once.");
        var problems = new HashMap<String, String>();
        for (int i = 0; i < events.size(); i++) {
            var e = events.get(i);
            var place = "events." + i + ".";
            if (e.id() == null || e.id().isBlank() || e.id().length() > 200) problems.put(place + "id", "Give each event its own id, with at most 200 characters.");
            if (e.subscription() == null || e.subscription().isBlank()) problems.put(place + "subscription", "Enter the number of a subscription.");
            if (e.unit() == null || e.unit().isBlank()) problems.put(place + "unit", "Say what was used.");
            if (e.quantity() == null || e.quantity().signum() <= 0) problems.put(place + "quantity", "Enter an amount above zero.");
            else if (e.quantity().stripTrailingZeros().scale() > 6 || e.quantity().compareTo(BigDecimal.valueOf(1_000_000_000_000L)) > 0) problems.put(place + "quantity", "Use at most 6 decimals, and at most 1,000,000,000,000.");
        }
        stop(problems);
        var company = Actor.current().requireCompany();
        // In the same order for everybody, so two senders never wait for each other.
        var targets = new HashMap<String, Target>();
        events.stream().map(Event::subscription).distinct().sorted().forEach(name -> targets.put(name, target(name)));
        var order = new ArrayList<Integer>();
        for (int i = 0; i < events.size(); i++) order.add(i);
        order.sort(Comparator.comparing(i -> events.get(i).id()));
        int counted = 0;
        for (int i : order) {
            var e = events.get(i);
            var place = "events." + i + ".";
            var t = targets.get(e.subscription());
            if (t == null) {
                problems.put(place + "subscription", "There is no subscription " + e.subscription() + ".");
                continue;
            }
            if (known(e, t, place, problems)) continue;
            var today = t.clock() == null ? companies.get().today() : t.clock();
            var end = today.plusDays(1).atStartOfDay(companies.get().timeZone()).toInstant();
            var at = e.at() != null ? e.at().toInstant() : t.clock() == null && Instant.now().isBefore(end) ? Instant.now() : end.minusSeconds(1);
            var unit = t.units().stream().filter(u -> u.equalsIgnoreCase(e.unit().strip())).findFirst().orElse(null);
            if (!List.of("TRIAL", "ACTIVE").contains(t.state())) problems.put(place + "subscription", t.number() + " is not running now.");
            else if (unit == null) problems.put(place + "unit", t.number() + " does not count \"" + e.unit() + "\"." + (t.units().isEmpty() ? "" : " It counts " + String.join(", ", t.units()) + "."));
            else if (!at.isBefore(end)) problems.put(place + "at", "This day is still to come.");
            else if (at.isBefore(t.startsOn().atStartOfDay(companies.get().timeZone()).toInstant())) problems.put(place + "at", "This is before the subscription started.");
            else if (problems.isEmpty()) {
                int added = db.execute("INSERT INTO subscriptions.usage_event (company_id, subscription_id, event_id, unit, quantity, at) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::timestamptz) ON CONFLICT ON CONSTRAINT counted_once DO NOTHING", company, t.id(), e.id(), unit, e.quantity(), at.atOffset(ZoneOffset.UTC));
                // Someone else sent the same one a moment ago.
                if (added == 0) known(e, t, place, problems);
                counted += added;
            }
        }
        stop(problems);
        if (counted > 0) for (var id : db.fetch("SELECT id FROM subscriptions.subscription WHERE id = ANY(?::uuid[]) AND usage_cap IS NOT NULL", (Object) targets.values().stream().map(Target::id).distinct().toArray(UUID[]::new)).getValues(0, UUID.class)) jobs.add(Caps.KIND, new Caps.Look(id));
        return new Answer(counted, events.size() - counted);
    }

    private boolean known(Event e, Target t, String place, HashMap<String, String> problems) {
        var old = db.fetchOne("SELECT subscription_id, unit, quantity FROM subscriptions.usage_event WHERE event_id = ?", e.id());
        if (old == null) return false;
        if (!old.get(0).equals(t.id()) || !old.get(1, String.class).equalsIgnoreCase(e.unit().strip()) || old.get(2, BigDecimal.class).compareTo(e.quantity()) != 0) problems.put(place + "id", "This id was used before for something else.");
        return true;
    }

    private static void stop(HashMap<String, String> problems) {
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
    }
}
