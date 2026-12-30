package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.JOB;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.delivery.Delivery;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Courier companies: which is best for a parcel, who has it, how it ended, and the money between us. */
@Configuration
class Couriers {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** Results of the last half year count, and only when there are a few. */
    private static final int DAYS = 180, ENOUGH = 5;

    /** @param price null when no price fits; @param days it really took, or the usual ones; @param arrived in percent, or null; @param good what this one is best at */
    record Offer(UUID id, String name, BigDecimal price, String how, BigDecimal days, boolean measured, Integer arrived, int parcels, List<String> good, String problem) {}
    record Trip(UUID id, UUID courier, String name, String phone, String number, String link, BigDecimal price, LocalDate sentOn, String state, LocalDate endedOn, String why, BigDecimal cash,
            String booked, String service, boolean label, String heard, OffsetDateTime heardAt, boolean problem) {}
    /** @param canBook a courier service is connected */
    record View(List<Trip> trips, List<Offer> offers, LocalDate ownDay, boolean canPlan, boolean canBook) {}
    record Give(UUID courier, String number, BigDecimal price) {}
    record Ended(boolean arrived, LocalDate on, String why, BigDecimal cash, BigDecimal price) {}
    record Open(UUID id, UUID job, String jobNumber, String recipient, String number, String state, LocalDate endedOn, BigDecimal price, BigDecimal cash) {}
    record Account(List<Open> open, BigDecimal cash, BigDecimal price, BigDecimal toGet) {}
    record Settle(List<UUID> ids) {}

    private final org.springframework.context.ApplicationEventPublisher events;
    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final JobRules rules;
    private final Messages messages;
    private final Room room;

    Couriers(DSLContext db, ObjectProvider<Records> records, Company.Current companies, JobRules rules, Messages messages, Room room, org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.rules = rules;
        this.messages = messages;
        this.room = room;
    }

    @Bean
    RecordType deliveryCourier() {
        return RecordType.forSetUp(Delivery.COURIER, "Courier", "Couriers", "delivery.courier", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("phone", "Phone", Kind.PHONE),
                Field.of("usualDays", "Usual days to the customer", Kind.WHOLE_NUMBER).startingWith("2"), Field.of("noCash", "Does not collect cash at the door", Kind.YES_NO), Field.of("cashPercent", "Keeps this percent of the cash", Kind.DECIMAL).startingWith("0").hiddenInList(),
                Field.text("trackUrl", "Address to follow a parcel, with {number} in it").hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("charges", "Prices. The first line that fits counts", "delivery.courier_charge", Field.link("areaId", "Area. Empty for everywhere", Delivery.AREA), Field.of("upToKg", "Up to kg. Empty for everything heavier", Kind.DECIMAL), Field.of("charge", "Price", Kind.MONEY).asRequired()))
                .beforeSave(d -> {
                    d.setIfEmpty("usualDays", 2);
                    d.setIfEmpty("cashPercent", BigDecimal.ZERO);
                    if (d.get("usualDays") instanceof Integer n && (n < 0 || n > 60)) d.problem("usualDays", "Enter between 0 and 60.");
                    if (d.number("cashPercent").signum() < 0 || d.number("cashPercent").compareTo(HUNDRED) > 0) d.problem("cashPercent", "Enter between 0 and 100.");
                    if (d.text("trackUrl") != null && !d.text("trackUrl").matches("https?://[^\\s\"<>]+")) d.problem("trackUrl", "Enter an address that starts with https://.");
                    var lines = d.lines("charges");
                    for (int i = 0; i < lines.size(); i++) {
                        if (lines.get(i).get("charge") instanceof BigDecimal n && n.signum() < 0) d.problem("charges." + i + ".charge", "This cannot be below zero.");
                        if (lines.get(i).get("upToKg") instanceof BigDecimal n && n.signum() <= 0) d.problem("charges." + i + ".upToKg", "Enter more than zero.");
                    }
                })
                .beforeArchive(r -> { if (db.fetchOne("SELECT 1 FROM delivery.consignment WHERE courier_id = ?::uuid AND state = 'OUT' LIMIT 1", r.id()) != null) throw Problem.conflict("This courier still has parcels of yours."); });
    }

    private static String link(String url, String number) { return url == null || number == null ? null : url.replace("{number}", java.net.URLEncoder.encode(number, java.nio.charset.StandardCharsets.UTF_8)); }

    /** The best first: what one parcel that really arrives costs. Those without a price come last. */
    List<Offer> offers(Rec job) {
        var company = companies.get();
        int decimals = Company.decimals(company.currencyCode());
        var weight = job.number("weight");
        var due = job.number("cashDue");
        var found = new ArrayList<Offer>();
        for (var c : db.fetch("""
                SELECT c.id, c.name, c.usual_days, c.no_cash, c.cash_percent, count(x.id)::integer, (count(x.id) FILTER (WHERE x.state = 'DONE'))::integer, round(avg(x.ended_on - x.sent_on) FILTER (WHERE x.state = 'DONE'), 1)
                  FROM delivery.courier c LEFT JOIN LATERAL (SELECT s.* FROM delivery.consignment s JOIN delivery.job j ON j.id = s.job_id WHERE s.courier_id = c.id AND s.state <> 'OUT' AND s.sent_on >= ?::date) x ON true
                 WHERE c.archived_at IS NULL GROUP BY c.id ORDER BY c.name, c.id""", company.today().minusDays(DAYS))) {
            var id = c.get(0, UUID.class);
            var line = db.fetchOne("SELECT charge, up_to_kg FROM delivery.courier_charge WHERE parent_id = ?::uuid AND (area_id IS NULL OR area_id = ?::uuid) AND (up_to_kg IS NULL OR up_to_kg >= coalesce(?::numeric, 0)) ORDER BY position LIMIT 1", id, job.link("areaId"), weight);
            var price = line == null ? null : line.get(0, BigDecimal.class);
            var how = line == null ? "No price fits this area and weight." : company.money(price) + (line.get(1) == null ? "" : " up to " + company.number(line.get(1, BigDecimal.class)) + " kg");
            if (price != null && due.signum() > 0 && c.get(4, BigDecimal.class).signum() > 0) {
                var share = due.multiply(c.get(4, BigDecimal.class)).divide(HUNDRED, decimals, RoundingMode.HALF_UP);
                how += ", and " + company.money(share) + " for the cash";
                price = price.add(share);
            }
            boolean measured = c.get(6, Integer.class) >= ENOUGH;
            Integer arrived = c.get(5, Integer.class) < ENOUGH ? null : c.get(6, Integer.class) * 100 / c.get(5, Integer.class);
            found.add(new Offer(id, c.get(1, String.class), price, how, measured ? c.get(7, BigDecimal.class) : BigDecimal.valueOf(c.get(2, Integer.class)), measured, arrived, c.get(5, Integer.class), new ArrayList<>(),
                    due.signum() > 0 && c.get(3, Boolean.class) ? "Does not collect cash." : null));
        }
        var able = found.stream().filter(o -> o.problem() == null && o.price() != null).toList();
        if (able.size() > 1) {
            var least = able.stream().map(Offer::price).min(Comparator.naturalOrder()).orElseThrow();
            var fast = able.stream().map(Offer::days).min(Comparator.naturalOrder()).orElseThrow();
            var sure = able.stream().map(Offer::arrived).filter(java.util.Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
            for (var o : able) {
                if (o.price().compareTo(least) == 0) o.good().add("Cheapest");
                if (o.days().compareTo(fast) == 0) o.good().add("Fastest");
                if (sure != null && sure.equals(o.arrived())) o.good().add("Most reliable");
            }
        }
        found.sort(Comparator.comparing((Offer o) -> o.problem() != null || o.price() == null)
                .thenComparing(o -> o.price() == null ? 0 : o.price().doubleValue() * 100 / Math.max(1, o.arrived() == null ? 95 : o.arrived())).thenComparing(Offer::days).thenComparing(Offer::name));
        return found;
    }

    List<Trip> trips(UUID job) {
        return db.resultQuery("SELECT s.id, s.courier_id, c.name, c.phone, s.number, c.track_url, s.price, s.sent_on, s.state, s.ended_on, s.why, s.cash, s.booked, s.service, s.label IS NOT NULL, s.heard, s.heard_at, s.problem, s.link FROM delivery.consignment s JOIN delivery.courier c ON c.id = s.courier_id WHERE s.job_id = ?::uuid ORDER BY s.id DESC", job)
                .fetch(r -> new Trip(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(18, String.class) != null ? r.get(18, String.class) : link(r.get(5, String.class), r.get(4, String.class)), r.get(6, BigDecimal.class), r.get(7, LocalDate.class), r.get(8, String.class), r.get(9, LocalDate.class), r.get(10, String.class), r.get(11, BigDecimal.class),
                        r.get(12, String.class), r.get(13, String.class), r.get(14, Boolean.class), r.get(15, String.class), r.get(16, OffsetDateTime.class), r.get(17, Boolean.class)));
    }

    BigDecimal amount(BigDecimal value, String field, BigDecimal otherwise) {
        if (value == null) return otherwise;
        if (value.signum() < 0) throw Problem.invalidField(field, "This cannot be below zero.");
        int most = Company.decimals(companies.get().currencyCode());
        if (value.stripTrailingZeros().scale() > most) throw Problem.invalidField(field, "Use at most " + most + " decimals.");
        return value;
    }

    private static String words(String text, String field, int most) {
        if (text == null || text.isBlank()) return null;
        if (text.strip().length() > most) throw Problem.invalidField(field, "Use at most " + most + " characters.");
        return text.strip();
    }

    /** Locks the job and says why no courier can have it now. */
    Rec free(UUID id) {
        var job = records.getObject().lock(JOB, id);
        if (job.archived() || !job.is("state", "NEW")) throw Problem.conflict(job.is("state", "FAILED") ? "Say first that it will be tried again." : job.get("routeId") != null ? "It is on a route. Take it off the route first." : "This job cannot be given to a courier now.");
        if (job.is("kind", "COLLECT")) throw Problem.conflict("A courier cannot collect a return here. Give it to a driver.");
        var holder = rules.withDriver(id);
        if (holder != null) throw Problem.conflict("The parcel is still with " + holder + ". Say when it is back at the depot first.");
        rules.canLeave(id);
        return job;
    }

    /** The courier has it from now on. */
    UUID hand(UUID id, UUID courier, String name, String number, BigDecimal price) {
        var trip = db.fetchSingle("INSERT INTO delivery.consignment (company_id, job_id, courier_id, number, price, sent_on) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?::date) RETURNING id", Actor.current().requireCompany(), id, courier, number, price, companies.get().today()).get(0, UUID.class);
        db.execute("UPDATE delivery.parcel SET place = 'COURIER' WHERE job_id = ?::uuid", id);
        records.getObject().set(JOB, id, Map.of("state", "OUT", "courierId", courier), "given to " + name);
        return trip;
    }

    /** Whoever sold what is inside may want to pass the number on. */
    void announce(UUID job, String courier, String number) {
        var source = db.fetchSingle("SELECT source_type, source_id FROM delivery.job WHERE id = ?::uuid", job);
        if (number != null && source.get(1) != null) events.publishEvent(new com.modulyard.catalogue.Goods.Sent(source.get(0, String.class), source.get(1, UUID.class), courier, number));
    }

    void give(UUID id, Give g) {
        var job = free(id);
        if (g.courier() == null) throw Problem.invalidField("courier", "Choose a courier.");
        var offer = offers(job).stream().filter(o -> o.id().equals(g.courier())).findFirst().orElseThrow(Problem::notFound);
        if (offer.problem() != null) throw Problem.conflict(offer.name() + ": " + offer.problem());
        var price = amount(g.price(), "price", offer.price());
        if (price == null) throw Problem.invalidField("price", "Enter what they charge.");
        var number = words(g.number(), "number", 100);
        hand(id, g.courier(), offer.name(), number, price);
        announce(id, offer.name(), number);
        rules.event(id, null, "OUT", "Given to " + offer.name() + (number == null ? "" : ", number " + number) + ".", Instant.now());
        messages.courier(id, offer.name(), number, trips(id).getFirst().link());
    }

    /** The office heard from the courier how it ended. */
    void ended(UUID id, Ended e) {
        var job = records.getObject().lock(JOB, id);
        var trip = trips(id).stream().filter(t -> t.state().equals("OUT")).findFirst().orElseThrow(() -> Problem.conflict("No courier has this parcel."));
        var today = companies.get().today();
        var on = e.on() == null ? today : e.on();
        if (on.isAfter(today)) throw Problem.invalidField("on", "This day is still to come.");
        if (on.isBefore(trip.sentOn())) throw Problem.invalidField("on", "This is before the courier got it.");
        var why = words(e.why(), "why", 300);
        if (!e.arrived() && why == null) throw Problem.invalidField("why", "Say why it came back.");
        var cash = e.arrived() ? amount(e.cash(), "cash", job.number("cashDue")) : BigDecimal.ZERO;
        db.execute("UPDATE delivery.consignment SET state = ?, ended_on = ?::date, why = ?, cash = ?, price = ? WHERE id = ?::uuid", e.arrived() ? "DONE" : "BACK", on, why, cash, amount(e.price(), "price", trip.price()), trip.id());
        db.execute("UPDATE delivery.parcel SET place = ? WHERE job_id = ?::uuid", e.arrived() ? "CUSTOMER" : "DEPOT", id);
        var zone = companies.get().timeZone();
        // Couriers tell the day, not the time. Noon is only late when the day itself was.
        var at = on.equals(today) ? Instant.now() : Clock.at(on, "12:00", zone);
        var values = new HashMap<String, Object>(Map.of("tries", (Integer) job.get("tries") + 1));
        if (e.arrived()) {
            var due = Clock.due(job.date("date"), null, zone);
            values.putAll(Map.of("state", "DONE", "doneAt", Clock.utc(at).toString(), "lateMinutes", (int) Math.max(0, Math.min(Clock.minutes(due, at), 10_000_000)), "cashCollected", cash));
        } else {
            values.putAll(Map.of("state", "FAILED", "failedBecause", why));
            values.put("courierId", null);
        }
        records.getObject().set(JOB, id, values, e.arrived() ? "delivered by " + trip.name() : "came back from " + trip.name());
        rules.event(id, null, e.arrived() ? "DONE" : "FAILED", e.arrived() ? "Delivered by " + trip.name() + "." : trip.name() + " brought it back: " + why + ".", at);
        if (e.arrived()) messages.done(id); else messages.failed(id);
    }

    Account account(UUID courier) {
        var open = db.resultQuery("SELECT s.id, s.job_id, j.number, j.recipient, s.number, s.state, s.ended_on, s.price, s.cash FROM delivery.consignment s JOIN delivery.job j ON j.id = s.job_id WHERE s.courier_id = ?::uuid AND s.state <> 'OUT' AND s.settled_on IS NULL ORDER BY s.ended_on, s.id LIMIT 1000", courier)
                .fetch(r -> new Open(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, LocalDate.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class)));
        var cash = open.stream().map(Open::cash).reduce(BigDecimal.ZERO, BigDecimal::add);
        var price = open.stream().map(Open::price).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Account(open, cash, price, cash.subtract(price));
    }

    void settle(UUID courier, Settle s) {
        if (s.ids() == null || s.ids().isEmpty() || s.ids().size() > 1000) throw Problem.invalid("Choose what was paid.");
        int done = db.execute("UPDATE delivery.consignment SET settled_on = ?::date WHERE courier_id = ?::uuid AND state <> 'OUT' AND settled_on IS NULL AND id = ANY(?::uuid[])", companies.get().today(), courier, s.ids().toArray(UUID[]::new));
        if (done != s.ids().stream().distinct().count()) throw Problem.conflict("Somebody was faster. Look at the list again.");
        records.getObject().set(Delivery.COURIER, courier, Map.of(), "settled " + done + (done == 1 ? " parcel" : " parcels"));
    }

    @Bean
    Report deliveryCouriers() {
        return new Report("delivery.couriers", "Couriers compared", "Parcels given to couriers in this time. The average days count parcels that arrived.", DeliveryTypes.PLAN, List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
            var sheet = sheet(text("Courier"), number("Parcels"), number("Still with them"), number("Arrived"), number("Came back"), number("Arrived, percent"), number("Average days"), number("Too late"), money("Price"), money("Price of one that arrived"), money("Cash collected"));
            for (var r : db.fetch("""
                    SELECT c.id, c.name, count(*), count(*) FILTER (WHERE s.state = 'OUT'), count(*) FILTER (WHERE s.state = 'DONE'), count(*) FILTER (WHERE s.state = 'BACK'), avg(s.ended_on - s.sent_on) FILTER (WHERE s.state = 'DONE'),
                           count(*) FILTER (WHERE s.state = 'DONE' AND s.ended_on > j.date), sum(s.price), sum(s.cash)
                      FROM delivery.consignment s JOIN delivery.courier c ON c.id = s.courier_id JOIN delivery.job j ON j.id = s.job_id WHERE s.sent_on BETWEEN ?::date AND ?::date GROUP BY c.id, c.name ORDER BY c.name, c.id""", a.date("from"), a.date("to"))) {
                var done = r.get(4, BigDecimal.class);
                var ended = done.add(r.get(5, BigDecimal.class));
                sheet.row(0, "/r/" + Delivery.COURIER + "/" + r.get(0), r.get(1), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), done, r.get(5, BigDecimal.class), ended.signum() == 0 ? null : done.multiply(HUNDRED).divide(ended, 0, RoundingMode.HALF_UP),
                        r.get(6) == null ? null : r.get(6, BigDecimal.class).setScale(1, RoundingMode.HALF_UP), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), done.signum() == 0 ? null : r.get(8, BigDecimal.class).divide(done, Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP), r.get(9, BigDecimal.class));
            }
            return sheet.done();
        });
    }

    @RestController
    @RequestMapping("/api/delivery")
    static class Web {

        private final Couriers couriers;
        private final Records records;
        private final Room room;
        private final CourierBooking booking;
        private final Company.Current companies;
        private final TransactionTemplate transaction;

        Web(Couriers couriers, Records records, Room room, CourierBooking booking, Company.Current companies, TransactionTemplate transaction) {
            this.couriers = couriers;
            this.records = records;
            this.room = room;
            this.booking = booking;
            this.companies = companies;
            this.transaction = transaction;
        }

        private <T> T allowed(String permission, Supplier<T> step) {
            Actor.current().require(permission);
            return Actor.withModuleRights(() -> transaction.execute(t -> step.get()));
        }

        @GetMapping("/jobs/{id}/couriers")
        View job(@PathVariable UUID id) {
            return transaction.execute(t -> {
                var job = records.get(JOB, id);
                boolean plan = Actor.current().can(DeliveryTypes.PLAN);
                return Actor.withModuleRights(() -> {
                    boolean open = plan && job.is("state", "NEW") && !job.is("kind", "COLLECT") && !job.archived();
                    var offers = open ? couriers.offers(job) : List.<Offer>of();
                    return new View(couriers.trips(id), offers, offers.isEmpty() ? null : room.first(job.link("areaId"), job.number("weight"), companies.get().today()), plan, open && booking.ready());
                });
            });
        }

        @PostMapping("/jobs/{id}/courier")
        void give(@PathVariable UUID id, @RequestBody Give give) { allowed(DeliveryTypes.PLAN, () -> { couriers.give(id, give); return null; }); }

        @PostMapping("/jobs/{id}/courier-result")
        void ended(@PathVariable UUID id, @RequestBody Ended ended) { allowed(DeliveryTypes.PLAN, () -> { couriers.ended(id, ended); return null; }); }

        @GetMapping("/jobs/{id}/courier-booking")
        CourierBooking.Start start(@PathVariable UUID id) { return allowed(DeliveryTypes.PLAN, () -> booking.start(records.get(JOB, id))); }

        /** Waits for the service, so it is not one transaction. */
        @PostMapping("/jobs/{id}/courier-prices")
        CourierBooking.Prices prices(@PathVariable UUID id, @RequestBody CourierBooking.Ask ask) {
            allowed(DeliveryTypes.PLAN, () -> records.get(JOB, id));
            return booking.prices(id, ask);
        }

        @PostMapping("/jobs/{id}/courier-booking")
        void book(@PathVariable UUID id, @RequestBody CourierBooking.Book book) { allowed(DeliveryTypes.PLAN, () -> { records.get(JOB, id); booking.book(id, book); return null; }); }

        @PostMapping("/jobs/{id}/courier-booking/cancel")
        void cancel(@PathVariable UUID id) { allowed(DeliveryTypes.PLAN, () -> { records.get(JOB, id); booking.cancel(id); return null; }); }

        @PostMapping("/jobs/{id}/courier-booking/look")
        void look(@PathVariable UUID id) {
            allowed(DeliveryTypes.PLAN, () -> records.get(JOB, id));
            booking.look(id);
        }

        @GetMapping("/jobs/{id}/courier-label")
        ResponseEntity<byte[]> label(@PathVariable UUID id) {
            var label = allowed(DeliveryTypes.PLAN, () -> { records.get(JOB, id); return booking.label(id); });
            return ResponseEntity.ok().header("Content-Type", CourierBooking.type(label)).header("Cache-Control", "private, no-store").header("X-Content-Type-Options", "nosniff").body(label);
        }

        @GetMapping("/couriers/{id}/account")
        Account account(@PathVariable UUID id) { return allowed(DeliveryTypes.CASH, () -> { records.get(Delivery.COURIER, id); return couriers.account(id); }); }

        @PostMapping("/couriers/{id}/settle")
        void settle(@PathVariable UUID id, @RequestBody Settle settle) { allowed(DeliveryTypes.CASH, () -> { couriers.settle(id, settle); return null; }); }
    }
}
