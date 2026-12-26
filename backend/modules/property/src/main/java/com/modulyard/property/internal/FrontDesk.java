package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Parcels, vehicle passes, found things, halls to book and work that comes back. */
@Component
class FrontDesk {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Places places;
    private final Charges charges;
    private final Jobs jobs;
    private final Notifications notifications;
    private final Company.Current companies;

    FrontDesk(DSLContext db, ObjectProvider<Records> records, Places places, Charges charges, Jobs jobs, Notifications notifications, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.places = places;
        this.charges = charges;
        this.jobs = jobs;
        this.notifications = notifications;
        this.companies = companies;
    }

    private LocalDate today() { return companies.get().today(); }
    private void set(String type, Rec r, Map<String, Object> values, String action) { records.getObject().set(type, r.id(), values, action); }

    // ---- parcels

    void checkParcel(Draft d) {
        if (d.get("pieces") == null) d.set("pieces", 1);
        if (((Number) d.get("pieces")).intValue() < 1 || ((Number) d.get("pieces")).intValue() > 1000) d.problem("pieces", "Enter 1 to 1,000.");
        if (!d.isNew()) return;
        d.set("state", "KEPT");
        d.set("cameAt", OffsetDateTime.now());
    }
    /** The people of the unit hear about it once, when it comes. */
    void parcelCame(Rec r) {
        if (!r.is("state", "KEPT") || r.version() > 1) return;
        for (var p : places.reachable(r.link("unitId"))) jobs.add(Email.KIND, new Email(p.get(1, String.class), "A parcel for you: " + r.text("name"), "Hello " + p.get(0) + ",\n\nwe keep a parcel for " + (r.text("addressee") == null ? "you" : r.text("addressee")) + ": " + r.text("name")
                + ((Integer) r.get("pieces") > 1 ? ", " + r.get("pieces") + " pieces" : "") + ".\nYou can pick it up at the front desk.\n\n" + companies.get().name()));
    }
    void giveParcel(Rec r) {
        if (r.text("takenBy") == null) throw Problem.conflict("Write down who takes it first.");
        set(PARCEL, r, Map.of("state", "GIVEN", "goneAt", OffsetDateTime.now()), "given to " + r.text("takenBy"));
    }
    void parcelBack(Rec r) { set(PARCEL, r, Map.of("state", "BACK", "goneAt", OffsetDateTime.now()), "sent back"); }

    // ---- vehicles

    void checkPass(Draft d) {
        d.setIfEmpty("kind", "CAR");
        d.setIfEmpty("startsOn", today());
        if (d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        if (d.text("name") == null) return;
        var plate = plate(d.text("name"));
        if (plate.isEmpty()) d.problem("name", "Enter the number plate or the number of the sticker.");
        else if (db.fetchOne("SELECT 1 FROM property.vehicle_pass WHERE plate = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND daterange(starts_on, ends_on, '[]') && daterange(?::date, ?::date, '[]') LIMIT 1",
                plate, d.isNew() ? null : d.before().id(), d.date("startsOn"), d.date("endsOn") == null || d.date("endsOn").isBefore(d.date("startsOn")) ? null : d.date("endsOn")) != null) d.problem("name", "This vehicle has a pass for these days already.");
    }
    static String plate(String text) { return text.replaceAll("[^\\p{L}\\p{N}]", "").toUpperCase(java.util.Locale.ROOT); }
    boolean valid(Rec r) { return !r.archived() && (r.date("endsOn") == null || r.date("endsOn").isAfter(today())); }
    void endPass(Rec r) { set(PASS, r, Map.of("endsOn", r.date("startsOn").isAfter(today()) ? r.date("startsOn") : today()), "pass ended"); }

    record Vehicle(UUID id, String plate, String unit, String property, String holder, String about, String space, boolean valid) {}
    /** Whose car is this? Works with a part of the number. */
    List<Vehicle> vehicles(String text) {
        var plate = plate(text == null ? "" : text);
        if (plate.length() < 2) return List.of();
        return db.resultQuery("""
                SELECT v.id, v.name, u.name, p.name, c.name, v.about, v.space, v.starts_on <= ?::date AND (v.ends_on IS NULL OR v.ends_on >= ?::date)
                  FROM property.vehicle_pass v JOIN property.unit u ON u.id = v.unit_id JOIN property.property p ON p.id = u.property_id LEFT JOIN contacts.contact c ON c.id = v.contact_id
                 WHERE v.archived_at IS NULL AND strpos(v.plate, ?) > 0 ORDER BY 8 DESC, v.plate LIMIT 20""", today(), today(), plate)
                .fetch(r -> new Vehicle(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, Boolean.class)));
    }

    // ---- found things

    void checkFound(Draft d) {
        d.setIfEmpty("foundOn", today());
        if (d.date("foundOn").isAfter(today())) d.problem("foundOn", "This is still to come.");
        if (d.isNew()) d.set("state", "KEPT");
    }
    void returned(Rec r) {
        if (r.text("takenBy") == null) throw Problem.conflict("Write down who takes it first.");
        set(FOUND, r, Map.of("state", "RETURNED"), "given back to " + r.text("takenBy"));
    }
    void away(Rec r) { set(FOUND, r, Map.of("state", "AWAY"), "given away or thrown away"); }

    // ---- halls

    private static boolean clock(String text) { return text != null && text.matches("([01][0-9]|2[0-3]):[0-5][0-9]"); }
    void checkHall(Draft d) {
        d.setIfEmpty("opens", "08:00");
        d.setIfEmpty("closes", "22:00");
        d.setIfEmpty("per", "BOOKING");
        for (var f : List.of("opens", "closes")) if (!clock(d.text(f))) d.problem(f, "Enter a time such as 09:30.");
        if (clock(d.text("opens")) && clock(d.text("closes")) && d.text("closes").compareTo(d.text("opens")) <= 0) d.problem("closes", "This is before it opens.");
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "This cannot be below zero.");
    }
    void checkBooking(Draft d) {
        if (d.isNew()) d.set("state", "ASKED");
        for (var f : List.of("starts", "ends")) if (d.text(f) != null && !clock(d.text(f))) d.problem(f, "Enter a time such as 18:30.");
        if (d.link("hallId") == null || d.date("date") == null || !clock(d.text("starts")) || !clock(d.text("ends"))) return;
        if (d.text("ends").compareTo(d.text("starts")) <= 0) {
            d.problem("ends", "This is before the start.");
            return;
        }
        if (d.isNew() && d.date("date").isBefore(today())) d.problem("date", "This day is over.");
        var hall = db.fetchSingle("SELECT name, opens, closes, people, price, per, property_id FROM property.hall WHERE id = ?::uuid", d.link("hallId"));
        if (d.text("starts").compareTo(hall.get(1, String.class)) < 0 || d.text("ends").compareTo(hall.get(2, String.class)) > 0) d.problem("starts", hall.get(0) + " is open from " + hall.get(1) + " to " + hall.get(2) + ".");
        if (hall.get(3) != null && d.get("people") instanceof Number n && n.intValue() > hall.get(3, Integer.class)) d.problem("people", "At most " + hall.get(3) + " people fit in.");
        if (d.link("unitId") != null && !hall.get(6, UUID.class).equals(db.fetchSingle("SELECT property_id FROM property.unit WHERE id = ?::uuid", d.link("unitId")).get(0, UUID.class))) d.problem("unitId", "This unit is in another property.");
        d.set("name", hall.get(0) + ", " + companies.get().date(d.date("date")) + " " + d.text("starts") + " to " + d.text("ends"));
        // Somebody may give a neighbour another price.
        if (d.get("price") == null) d.set("price", price(hall.get(4, BigDecimal.class), hall.get(5, String.class), d.text("starts"), d.text("ends")));
        if (d.number("price").signum() < 0) d.problem("price", "This cannot be below zero.");
    }
    private BigDecimal price(BigDecimal price, String per, String starts, String ends) {
        if (price == null) return BigDecimal.ZERO;
        if (per.equals("BOOKING")) return price;
        var minutes = Duration.between(LocalTime.parse(starts), LocalTime.parse(ends)).toMinutes();
        return price.multiply(BigDecimal.valueOf(minutes)).divide(BigDecimal.valueOf(60), Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
    }
    void book(Rec r) {
        if (r.date("date").isBefore(today())) throw Problem.conflict("This day is over.");
        try {
            set(HALL_BOOKING, r, Map.of("state", "BOOKED"), "booked");
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof java.sql.SQLException s && "23P01".equals(s.getSQLState())) throw Problem.conflict("Somebody else has booked a part of this time.");
            throw e;
        }
        tell(r, "Your booking: " + r.text("name"), "your booking is confirmed: " + r.text("name") + (r.number("price").signum() == 0 ? "." : ".\nPrice: " + companies.get().money(r.number("price")) + ". It comes with your next bill."));
    }
    void cancel(Rec r) {
        if (Boolean.TRUE.equals(r.get("charged"))) charges.undo(db.fetchSingle("SELECT charge_id FROM property.hall_booking WHERE id = ?::uuid", r.id()).get(0, UUID.class), "The booking was cancelled");
        set(HALL_BOOKING, r, Map.of("state", "CANCELLED"), "cancelled");
        tell(r, "Cancelled: " + r.text("name"), "this booking is cancelled: " + r.text("name") + ".");
    }
    void charge(Rec r) {
        var hall = db.fetchSingle("SELECT name, property_id, tax_group_id FROM property.hall WHERE id = ?::uuid", r.link("hallId"));
        var charge = charges.add(new Charges.New(hall.get(1, UUID.class), r.link("unitId"), null, r.link("contactId"), "OTHER", r.text("name"), r.date("date"), r.date("date"), r.number("price"), List.of(), "Booked", hall.get(2, UUID.class), null, null, false));
        // Both at once, as the database wants them to agree.
        db.execute("UPDATE property.hall_booking SET charge_id = ?::uuid, charged = true WHERE id = ?::uuid", charge, r.id());
        set(HALL_BOOKING, r, Map.of("charged", true), "charged " + companies.get().money(r.number("price")));
    }
    private void tell(Rec r, String subject, String text) {
        var c = db.fetchSingle("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        if (c.get(1) != null) jobs.add(Email.KIND, new Email(c.get(1, String.class), subject, "Hello " + c.get(0) + ",\n\n" + text + "\n\n" + companies.get().name()));
    }

    // ---- work that comes back

    void checkDuty(Draft d) {
        d.setIfEmpty("kind", "OTHER");
        d.setIfEmpty("unit", "MONTH");
        if (d.get("every") == null) d.set("every", 1);
        if (((Number) d.get("every")).intValue() < 1 || ((Number) d.get("every")).intValue() > 1000) d.problem("every", "Enter 1 to 1,000.");
        d.setIfEmpty("nextOn", today());
    }
    /** The next day keeps its rhythm, and skips the days that nobody did it. */
    void done(Rec r) {
        var next = r.date("nextOn");
        int every = (Integer) r.get("every");
        var first = next;
        for (long n = 1; !next.isAfter(today()); n++) next = switch (r.text("unit")) {
            case "DAY" -> first.plusDays(n * every);
            case "WEEK" -> first.plusWeeks(n * every);
            default -> first.plusMonths(n * every);
        };
        var values = new HashMap<String, Object>(Map.of("lastOn", today(), "nextOn", next));
        // Done early: the day it was planned for is used up.
        if (next.equals(first)) values.put("nextOn", switch (r.text("unit")) { case "DAY" -> first.plusDays(every); case "WEEK" -> first.plusWeeks(every); default -> first.plusMonths(every); });
        set(DUTY, r, values, "done");
    }
    /** On the day, and once a week while it is late. */
    void remind(LocalDate today) {
        for (var r : db.fetch("SELECT d.id, d.name, p.name, d.member_id, d.next_on FROM property.duty d JOIN property.property p ON p.id = d.property_id WHERE d.archived_at IS NULL AND d.member_id IS NOT NULL AND d.next_on <= ?::date AND (?::date - d.next_on) % 7 = 0", today, today))
            notifications.remind(Notifications.Kind.REMINDER, List.of(r.get(3, UUID.class)), (r.get(4, LocalDate.class).isBefore(today) ? "Late: " : "Today: ") + r.get(1) + ", " + r.get(2), DUTY, r.get(0, UUID.class));
    }
}
