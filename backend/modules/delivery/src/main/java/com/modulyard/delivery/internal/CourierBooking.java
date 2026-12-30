package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.JOB;

import com.modulyard.contacts.Contacts;
import com.modulyard.delivery.Delivery;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Books a parcel through the connected courier service: live prices, the label, and how it is doing. The job counts as given to the courier
 * from the moment we ask, so nobody plans it twice. When the service says no it is free again, and the person who booked is told.
 */
@Component
class CourierBooking implements Connections.Receiver, Connections.Listener {

    private static final String BOOK = "delivery book ", CANCEL = "delivery cancel ";
    private static final int MOST_LABEL = 5_000_000;

    /** An address in the parts that couriers want. */
    record Place(String name, String street, String street2, String town, String region, String postcode, String country) {}
    record Start(String address, Place to, BigDecimal weight, String currency) {}
    record Ask(Place to, BigDecimal weight, BigDecimal length, BigDecimal width, BigDecimal height) {}
    /** @param price as the service said it; @param ours true when that is the currency of the company */
    record Rate(String id, String courier, String service, BigDecimal price, String currency, boolean ours, Integer days) {}
    record Prices(String shipment, List<Rate> rates, List<String> notes) {}
    /** @param price what it costs in the currency of the company */
    record Book(String shipment, String rate, String courier, String service, BigDecimal price) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Connections> connections;
    private final ObjectProvider<Notifications> notifications;
    private final Company.Current companies;
    private final Couriers couriers;
    private final JobRules rules;
    private final Messages messages;

    CourierBooking(DSLContext db, TransactionTemplate transaction, ObjectProvider<Records> records, ObjectProvider<Connections> connections, ObjectProvider<Notifications> notifications, Company.Current companies, Couriers couriers, JobRules rules, Messages messages) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.connections = connections;
        this.notifications = notifications;
        this.companies = companies;
        this.couriers = couriers;
        this.rules = rules;
        this.messages = messages;
    }

    @Override public Connector.Kind kind() { return Connector.Kind.COURIER; }

    boolean ready() { return connections.getObject().ready(Connector.Kind.COURIER); }

    /** The address of the customer card when the job has that one, otherwise the first line of what is written on the job. */
    Start start(Rec job) {
        var company = companies.get();
        var text = String.valueOf(job.text("address"));
        Place to = null;
        if (job.link("contactId") != null) {
            for (var a : records.getObject().get(Contacts.CONTACT, job.link("contactId")).lines("addresses")) {
                var line = (String) a.get("line1");
                if (to != null || line == null || !text.contains(line)) continue;
                var region = a.get("division") != null ? a.get("division") : a.get("district");
                to = new Place(job.text("recipient"), line, (String) a.get("line2"), (String) a.get("city"), (String) region, (String) a.get("postcode"), a.get("countryCode") == null ? company.countryCode() : (String) a.get("countryCode"));
            }
        }
        if (to == null) to = new Place(job.text("recipient"), text.lines().findFirst().orElse("").strip(), null, null, null, null, company.countryCode());
        return new Start(text, to, (BigDecimal) job.get("weight"), company.currencyCode());
    }

    Prices prices(UUID id, Ask ask) {
        var data = transaction.execute(t -> Actor.withModuleRights(() -> {
            var job = couriers.free(id);
            cash(job);
            var to = ask.to();
            if (to == null || blank(to.street())) throw Problem.invalidField("street", "Enter the street and number.");
            if (blank(to.town())) throw Problem.invalidField("town", "Enter the town.");
            if (blank(to.country()) || !to.country().strip().matches("[A-Za-z]{2}")) throw Problem.invalidField("country", "Enter two letters, such as US.");
            if (ask.weight() == null || ask.weight().signum() <= 0) throw Problem.invalidField("weight", "Enter the weight of the parcel.");
            var where = new LinkedHashMap<String, Object>();
            put(where, "name", blank(to.name()) ? job.text("recipient") : to.name());
            put(where, "street", to.street());
            put(where, "street2", to.street2());
            put(where, "town", to.town());
            put(where, "region", to.region());
            put(where, "postcode", to.postcode());
            put(where, "country", to.country().strip().toUpperCase(java.util.Locale.ROOT));
            put(where, "phone", job.text("phone"));
            put(where, "email", job.text("email"));
            var all = new LinkedHashMap<String, Object>(Map.of("to", where, "weight", ask.weight().toPlainString()));
            var sides = new LinkedHashMap<String, BigDecimal>();
            sides.put("length", ask.length());
            sides.put("width", ask.width());
            sides.put("height", ask.height());
            sides.forEach((side, cm) -> {
                if (cm != null && cm.signum() <= 0) throw Problem.invalidField(side, "Enter more than zero.");
                if (cm != null) all.put(side, cm.toPlainString());
            });
            return all;
        }));
        var said = connections.getObject().ask(Connector.Kind.COURIER, "rates", data);
        var own = transaction.execute(t -> companies.get().currencyCode());
        var rates = new ArrayList<Rate>();
        for (var one : (List<?>) said.getOrDefault("rates", List.of())) {
            var r = (Map<?, ?>) one;
            var currency = String.valueOf(r.get("currency"));
            rates.add(new Rate(String.valueOf(r.get("id")), String.valueOf(r.get("courier")), String.valueOf(r.get("service")), new BigDecimal(String.valueOf(r.get("price"))), currency, currency.equals(own), r.get("days") == null ? null : Integer.valueOf(String.valueOf(r.get("days")))));
        }
        rates.sort(java.util.Comparator.comparing(Rate::price).thenComparing(r -> r.days() == null ? 99 : r.days()).thenComparing(Rate::id));
        return new Prices(String.valueOf(said.get("shipment")), rates, ((List<?>) said.getOrDefault("notes", List.of())).stream().map(String::valueOf).toList());
    }

    private static boolean blank(String text) { return text == null || text.isBlank(); }

    private static void put(Map<String, Object> into, String key, String value) {
        if (blank(value)) return;
        if (value.strip().length() > 200) throw Problem.invalidField(key, "Use at most 200 characters.");
        into.put(key, value.strip());
    }

    private static void cash(Rec job) {
        if (job.number("cashDue").signum() > 0) throw Problem.conflict("A booked courier collects no cash at the door. Take the money first, or give the parcel to one of your own couriers.");
    }

    void book(UUID id, Book b) {
        if (!ready()) throw Problem.conflict("Connect a courier service under Settings, Connections first.");
        cash(couriers.free(id));
        if (blank(b.shipment()) || blank(b.rate()) || blank(b.courier()) || b.shipment().length() > 200 || b.rate().length() > 200 || b.courier().length() > 100 || b.service() != null && b.service().length() > 100) throw Problem.invalid("Choose one of the prices.");
        var price = couriers.amount(b.price(), "price", null);
        if (price == null) throw Problem.invalidField("price", "Enter what it costs in " + companies.get().currencyCode() + ".");
        if (db.fetchOne("SELECT 1 FROM delivery.consignment WHERE shipment = ? LIMIT 1", b.shipment()) != null) throw Problem.conflict("This price was used already. Ask for the prices again.");
        var trip = couriers.hand(id, courier(b.courier().strip()), b.courier().strip(), null, price);
        db.execute("UPDATE delivery.consignment SET booked = 'ASKED', shipment = ?, service = ?, booked_by = ?::uuid WHERE id = ?::uuid", b.shipment(), b.service(), Actor.current().userId(), trip);
        connections.getObject().queue(Connector.Kind.COURIER, "book", Map.of("shipment", b.shipment(), "rate", b.rate()), BOOK + trip);
        rules.event(id, null, "OUT", "Asked " + b.courier().strip() + " for a label.", Instant.now());
    }

    /** Couriers found through the service get a card too, so they are compared and settled like the others. */
    private UUID courier(String name) {
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('delivery courier ' || ? || ' ' || lower(?), 0))", Actor.current().requireCompany().toString(), name);
        var found = db.fetchOne("SELECT id FROM delivery.courier WHERE lower(name) = lower(?) AND archived_at IS NULL ORDER BY id LIMIT 1", name);
        return found != null ? found.get(0, UUID.class) : records.getObject().make(Delivery.COURIER, Map.of("name", name, "noCash", true));
    }

    private record Trip(UUID id, UUID job, String state, String booked, String shipment, String courier, UUID by, String heard) {}

    private Trip trip(String where, Object value) {
        var job = db.fetchOne("SELECT s.job_id FROM delivery.consignment s WHERE " + where + " ORDER BY s.id DESC LIMIT 1", value);
        if (job == null) return null;
        // The job is always locked first, like everywhere else.
        records.getObject().lock(JOB, job.get(0, UUID.class));
        var r = db.fetchOne("SELECT s.id, s.job_id, s.state, s.booked, s.shipment, c.name, s.booked_by, s.heard FROM delivery.consignment s JOIN delivery.courier c ON c.id = s.courier_id WHERE " + where + " ORDER BY s.id DESC LIMIT 1", value);
        return r == null ? null : new Trip(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, UUID.class), r.get(7, String.class));
    }

    private Trip booked(UUID job) {
        var trip = trip("s.state = 'OUT' AND s.booked IS NOT NULL AND s.job_id = ?::uuid", job);
        if (trip == null) throw Problem.conflict("No booked courier has this parcel.");
        return trip;
    }

    void cancel(UUID job) {
        var trip = booked(job);
        if (!trip.booked().equals("BOOKED")) throw Problem.conflict(trip.booked().equals("ASKED") ? "Wait until the label is here." : "The courier was already asked to cancel it.");
        db.execute("UPDATE delivery.consignment SET booked = 'CANCELLING' WHERE id = ?::uuid", trip.id());
        // Asked again after a no, it is a new question.
        connections.getObject().queue(Connector.Kind.COURIER, "cancel", Map.of("shipment", trip.shipment()), CANCEL + trip.id() + " " + UUID.randomUUID());
        rules.event(job, null, "OUT", "Asked " + trip.courier() + " to cancel the label.", Instant.now());
    }

    void look(UUID job) {
        var trip = transaction.execute(t -> Actor.withModuleRights(() -> booked(job)));
        if (trip.booked().equals("ASKED")) throw Problem.conflict("Wait until the label is here.");
        var said = connections.getObject().ask(Connector.Kind.COURIER, "look", Map.of("shipment", trip.shipment()));
        transaction.executeWithoutResult(t -> Actor.withModuleRights(() -> { heard(trip.shipment(), said); return null; }));
    }

    byte[] label(UUID job) {
        var row = db.fetchOne("SELECT label FROM delivery.consignment WHERE job_id = ?::uuid AND label IS NOT NULL ORDER BY id DESC LIMIT 1", job);
        if (row == null) throw Problem.notFound();
        return row.get(0, byte[].class);
    }

    /** Only a picture or a PDF is ever shown. Null for anything else. */
    static String type(byte[] file) {
        var start = new String(file, 0, Math.min(8, file.length), java.nio.charset.StandardCharsets.ISO_8859_1);
        return start.startsWith("%PDF-") ? "application/pdf" : start.startsWith("\u0089PNG") ? "image/png" : start.startsWith("\u00ff\u00d8\u00ff") ? "image/jpeg" : null;
    }

    // ---- what the service says

    @Override
    public void finished(Connections.Result result) {
        boolean book = result.reference().startsWith(BOOK);
        if (!book && !result.reference().startsWith(CANCEL)) return;
        var id = UUID.fromString(result.reference().substring((book ? BOOK : CANCEL).length()).substring(0, 36));
        Actor.withModuleRights(() -> {
            var trip = trip("s.id = ?::uuid", id);
            if (trip != null && book) labelled(trip, result); else if (trip != null) cancelled(trip, result);
            return null;
        });
    }

    private void labelled(Trip trip, Connections.Result result) {
        if (result.error() != null) {
            if (trip.state().equals("OUT")) undo(trip, trip.courier() + " gave no label: " + result.error());
            return;
        }
        var said = result.answer();
        var number = text(said.get("number"));
        var link = text(said.get("link"));
        byte[] label = null;
        if (said.get("label") != null) label = Base64.getDecoder().decode(String.valueOf(said.get("label")));
        if (label != null && (label.length > MOST_LABEL || type(label) == null)) label = null;
        db.execute("UPDATE delivery.consignment SET booked = 'BOOKED', number = ?, link = ?, label = ?::bytea WHERE id = ?::uuid", number, link != null && link.startsWith("https://") ? link : null, label, trip.id());
        if (companies.get().currencyCode().equals(text(said.get("currency"))) && text(said.get("price")) != null) db.execute("UPDATE delivery.consignment SET price = ?::numeric WHERE id = ?::uuid", new BigDecimal(text(said.get("price"))), trip.id());
        rules.event(trip.job(), null, "OUT", trip.courier() + " takes it" + (number == null ? "" : ", number " + number) + "." + (label == null ? " The label could not be fetched. Print it on the page of the service." : " The label is ready."), Instant.now());
        if (!trip.state().equals("OUT")) return;
        couriers.announce(trip.job(), trip.courier(), number);
        messages.courier(trip.job(), trip.courier(), number, link);
    }

    private void cancelled(Trip trip, Connections.Result result) {
        if (!"CANCELLING".equals(trip.booked()) || !trip.state().equals("OUT")) return;
        if (result.error() == null) {
            undo(trip, "The label of " + trip.courier() + " was cancelled.");
            return;
        }
        db.execute("UPDATE delivery.consignment SET booked = 'BOOKED' WHERE id = ?::uuid", trip.id());
        var text = trip.courier() + " did not cancel the label: " + result.error();
        rules.event(trip.job(), null, "OUT", text, Instant.now());
        tell(trip, text);
    }

    /** As if it was never given away. The history of the job keeps what happened. */
    private void undo(Trip trip, String why) {
        db.execute("DELETE FROM delivery.consignment WHERE id = ?::uuid", trip.id());
        db.execute("UPDATE delivery.parcel SET place = 'DEPOT' WHERE job_id = ?::uuid AND place = 'COURIER'", trip.job());
        var values = new HashMap<String, Object>(Map.of("state", "NEW"));
        values.put("courierId", null);
        records.getObject().set(JOB, trip.job(), values, "is free again");
        rules.event(trip.job(), null, "OUT", why, Instant.now());
        tell(trip, why);
    }

    private void tell(Trip trip, String text) {
        if (trip.by() == null) return;
        notifications.getObject().send(Notifications.Kind.ALERT, List.of(trip.by()), text.length() > 300 ? text.substring(0, 299) + "…" : text, JOB, trip.job());
    }

    @Override
    public void arrived(Connections.Arrived message) {
        if (message.operation().equals("parcel")) Actor.withModuleRights(() -> { heard(text(message.data().get("shipment")), message.data()); return null; });
    }

    private void heard(String shipment, Map<String, Object> said) {
        var trip = trip("s.shipment = ?", shipment);
        // An old message can come late. What the office or a newer message said stays.
        if (trip == null || !trip.state().equals("OUT")) return;
        var text = text(said.get("text"));
        if (text == null) return;
        if (text.length() > 300) text = text.substring(0, 300);
        boolean problem = "PROBLEM".equals(said.get("state")), fresh = !text.equals(trip.heard());
        db.execute("UPDATE delivery.consignment SET heard = ?, heard_at = now(), problem = ? WHERE id = ?::uuid", text, problem, trip.id());
        if ("DONE".equals(said.get("state"))) {
            couriers.ended(trip.job(), new Couriers.Ended(true, null, null, null, null));
        } else if (fresh) {
            rules.event(trip.job(), null, "OUT", trip.courier() + ": " + text + ".", Instant.now());
            if (problem) tell(trip, trip.courier() + ": " + text + ".");
        }
    }

    private static String text(Object value) { return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value).strip(); }
}
