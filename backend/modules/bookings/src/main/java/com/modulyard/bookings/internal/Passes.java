package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.BOOKING;
import static com.modulyard.bookings.Bookings.PASS;
import static com.modulyard.bookings.Bookings.PASS_TYPE;
import static com.modulyard.bookings.Bookings.SERVICE;

import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Passes: visits that a customer paid ahead. A booking that uses one costs nothing more. */
@Component
class Passes {

    /** What a booking takes from its pass. Cancelled in time gives the visit back; cancelled late or not coming does not. */
    static final String COUNTS = "(state <> 'CANCELLED' OR late)";
    /** Passes a booking can use: the customer's own, for this service, on that day, with enough visits left. */
    private static final String FITS = """
            SELECT p.id FROM bookings.booking b JOIN bookings.service s ON s.id = b.service_id JOIN bookings.pass p ON p.contact_id = b.contact_id AND p.state = 'ACTIVE' AND p.archived_at IS NULL AND b.date BETWEEN p.starts_on AND p.ends_on
               AND EXISTS (SELECT 1 FROM bookings.pass_service x WHERE x.parent_id = p.type_id AND x.service_id = b.service_id)
               AND (p.visits IS NULL OR p.visits - p.used >= CASE WHEN s.per_person OR s.kind = 'CLASS' THEN b.people ELSE 1 END)
             WHERE b.id = ?::uuid AND b.pass_id IS NULL AND b.price > 0 AND b.state IN ('BOOKED', 'ARRIVED', 'DONE') AND NOT EXISTS (SELECT 1 FROM accounting.invoice i WHERE i.id = b.invoice_id AND i.archived_at IS NULL)
             ORDER BY p.ends_on, p.id""";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ItemLookup items;
    private final Numbers numbers;
    private final Company.Current companies;

    Passes(DSLContext db, ObjectProvider<Records> records, ItemLookup items, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.items = items;
        this.numbers = numbers;
        this.companies = companies;
    }

    void checkType(Draft d) {
        if (d.lines("services").isEmpty()) d.problem("services", "Add at least one service.");
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "This cannot be below zero.");
        if (d.get("visits") instanceof Integer n && n < 1) d.problem("visits", "Use at least 1, or leave it empty for as often as they like.");
        if (d.get("days") instanceof Integer n && (n < 1 || n > 3660)) d.problem("days", "Use between 1 and 3,660 days.");
    }

    void check(Draft d) {
        if (d.get("typeId") == null || d.get("contactId") == null) return;
        d.setIfEmpty("startsOn", companies.get().today());
        if (d.isNew()) {
            var type = records.getObject().get(PASS_TYPE, d.link("typeId"));
            if (type.archived()) d.problem("typeId", "This pass is not sold any more.");
            d.setIfEmpty("price", type.number("price"));
            d.set("visits", type.get("visits"));
            d.set("income", type.get("income"));
            d.setIfEmpty("endsOn", d.date("startsOn").plusDays((Integer) type.get("days") - 1L));
            d.set("state", "ACTIVE");
            d.set("used", 0);
        } else {
            for (var name : List.of("typeId", "contactId")) if (!d.get(name).equals(d.before().get(name))) d.problem(name, "This cannot change. Cancel the pass and sell another one.");
            if (d.number("price") == null) d.set("price", java.math.BigDecimal.ZERO);
            if (d.number("price").compareTo(d.before().number("price")) != 0 && d.get("invoiceId") != null) d.problem("price", "There is an invoice for it. Correct that instead.");
            if (db.fetchOne("SELECT 1 FROM bookings.booking WHERE pass_id = ?::uuid AND " + COUNTS + " AND NOT date BETWEEN ?::date AND ?::date LIMIT 1", d.before().id(), d.get("startsOn"), d.get("endsOn")) != null) d.problem("endsOn", "There is a booking with this pass outside these days.");
        }
        if (d.get("endsOn") == null) d.problem("endsOn", "Fill this in.");
        else if (d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "This cannot be below zero.");
        if (d.isNew() && d.problems().isEmpty()) d.set("number", numbers.next("PAS", d.date("startsOn")));
    }

    /** A booking that a pass pays for stays what it was. Only its time can move, within the days of the pass. */
    void checkBooking(Draft d) {
        if (d.isNew() || d.before().get("passId") == null || d.get("passId") == null) return;
        for (var name : List.of("serviceId", "contactId", "people")) if (!java.util.Objects.equals(d.get(name), d.before().get(name))) d.problem(name, "A pass pays for this. Take the pass off first.");
        if (d.number("price") != null && d.number("price").signum() != 0) d.problem("price", "A pass pays for this. Take the pass off first.");
        if (db.fetchOne("SELECT 1 FROM bookings.pass WHERE id = ?::uuid AND ?::date BETWEEN starts_on AND ends_on LIMIT 1", d.get("passId"), d.date("date")) == null) d.problem("date", "The pass does not run on this day. Take the pass off first.");
    }

    boolean fits(Rec booking) { return booking.get("passId") == null && db.fetchOne("SELECT 1 FROM (" + FITS + ") x LIMIT 1", booking.id()) != null; }

    /** The pass that ends first is used first. */
    void use(Rec booking) {
        for (var id : db.fetch(FITS, booking.id()).getValues(0, UUID.class)) {
            records.getObject().lock(PASS, id);
            // Somebody else may have taken the last visit while we waited.
            if (!db.fetch(FITS, booking.id()).getValues(0, UUID.class).contains(id)) continue;
            int visits = db.fetchSingle("SELECT CASE WHEN per_person OR kind = 'CLASS' THEN ? ELSE 1 END FROM bookings.service WHERE id = ?::uuid", booking.get("people"), booking.link("serviceId")).get(0, Integer.class);
            var values = new HashMap<String, Object>(Map.of("passId", id, "price", BigDecimal.ZERO, "deposit", BigDecimal.ZERO));
            db.execute("UPDATE bookings.booking SET pass_visits = ?, price_before = price, deposit_before = deposit WHERE id = ?::uuid", visits, booking.id());
            records.getObject().set(BOOKING, booking.id(), values, "paid with a pass");
            count(id);
            return;
        }
        throw Problem.conflict("This customer has no pass with a visit left for this.");
    }

    /** What the customer reads about a pass that fits their booking, or null. */
    String offer(Rec booking) {
        if (!booking.is("state", "BOOKED") || booking.get("passId") != null) return null;
        var found = db.fetchOne("SELECT t.name, p.visits - p.used, p.ends_on FROM (" + FITS + ") x JOIN bookings.pass p ON p.id = x.id JOIN bookings.pass_type t ON t.id = p.type_id ORDER BY p.ends_on, p.id LIMIT 1", booking.id());
        if (found == null) return null;
        var left = found.get(1, Integer.class);
        return found.get(0, String.class) + (left == null ? "" : ", " + (left == 1 ? "1 visit" : left + " visits") + " left") + ", until " + companies.get().date(found.get(2, java.time.LocalDate.class));
    }

    void drop(Rec booking) {
        var pass = booking.link("passId");
        records.getObject().lock(PASS, pass);
        var before = db.fetchSingle("SELECT price_before, deposit_before FROM bookings.booking WHERE id = ?::uuid", booking.id());
        var values = new HashMap<String, Object>();
        values.put("passId", null);
        values.put("price", before.get(0, BigDecimal.class));
        values.put("deposit", before.get(1, BigDecimal.class));
        records.getObject().set(BOOKING, booking.id(), values, "pass taken off");
        db.execute("UPDATE bookings.booking SET pass_visits = 0, price_before = NULL, deposit_before = NULL WHERE id = ?::uuid", booking.id());
        count(pass);
    }

    /** After a booking changed, for example when it was cancelled in time. */
    void changed(Rec booking) { if (booking.get("passId") != null) count(booking.link("passId")); }

    private void count(UUID pass) {
        db.execute("UPDATE bookings.pass SET used = (SELECT coalesce(sum(pass_visits), 0) FROM bookings.booking WHERE pass_id = pass.id AND " + COUNTS + ") WHERE id = ?::uuid", pass);
    }

    private boolean billed(Rec pass) { return pass.get("invoiceId") != null && db.fetchOne("SELECT 1 FROM accounting.invoice WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", pass.link("invoiceId")) != null; }

    void bill(Rec pass) {
        var type = Actor.withModuleRights(() -> records.getObject().get(PASS_TYPE, pass.link("typeId")));
        var line = new HashMap<String, Object>(Map.of("quantity", 1, "price", pass.number("price"), "description", type.text("name") + ", " + pass.text("number") + ", until " + companies.get().date(pass.date("endsOn"))));
        if (type.get("itemId") != null) {
            line.put("itemId", type.get("itemId"));
            line.put("taxGroupId", items.get(type.link("itemId")).taxGroup());
        }
        var id = Actor.withModuleRights(() -> records.getObject().make(Accounting.INVOICE, Map.of("contactId", pass.get("contactId"), "date", companies.get().today(), "taxIncluded", true, "reference", pass.text("number"), "lines", List.of(line))));
        records.getObject().set(PASS, pass.id(), Map.of("invoiceId", id), "invoice started");
    }

    void cancel(Rec pass) {
        if (db.fetchOne("SELECT 1 FROM bookings.booking WHERE pass_id = ?::uuid AND state IN ('BOOKED', 'ARRIVED') LIMIT 1", pass.id()) != null) throw Problem.conflict("There are bookings to come with this pass. Take it off those first.");
        records.getObject().set(PASS, pass.id(), Map.of("state", "CANCELLED"), "cancelled");
    }

    @Configuration
    static class Types {

        private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }

        @Bean
        RecordType bookingsPassType(Passes passes) {
            return RecordType.forSetUp(PASS_TYPE, "Kind of pass", "Kinds of pass", "bookings.pass_type", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("price", "Price, with tax", Kind.MONEY).asRequired(),
                    whole("visits", "Visits. Empty: as often as they like"), whole("days", "Days it runs").startingWith("90").asRequired(), Field.link("itemId", "Item, for the invoice", Catalogue.ITEM).hiddenInList(),
                    Field.choice("income", "The price counts as income", "INVOICE", "On the day of the invoice", "DAYS", "Day by day while it runs", "VISITS", "With each visit, and the rest when it ends").startingWith("INVOICE").hiddenInList(),
                    Field.lines("services", "Pays for", "bookings.pass_service", Field.link("serviceId", "Service", SERVICE).asRequired())).beforeSave(passes::checkType);
        }

        @Bean
        RecordType bookingsPass(Passes passes) {
            return new RecordType(PASS, "Pass", "Passes", "bookings.pass", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("typeId", "Kind of pass", PASS_TYPE).asRequired(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(),
                    Field.choice("state", "State", "ACTIVE", "Active", "CANCELLED", "Cancelled").asReadOnly(), Field.of("startsOn", "First day", Kind.DATE).startingWith("TODAY"), Field.of("endsOn", "Last day", Kind.DATE), Field.of("price", "Price, with tax", Kind.MONEY),
                    whole("visits", "Visits").asReadOnly(), whole("used", "Used").asReadOnly(), Field.choice("income", "Counts as income", "INVOICE", "On the day of the invoice", "DAYS", "Day by day while it runs", "VISITS", "With each visit, and the rest when it ends").asReadOnly().hiddenInList(),
                    Field.of("setAside", "Price without tax, paid ahead", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("earned", "Counted as income so far", Kind.MONEY).asReadOnly().hiddenInList(), Field.link("invoiceId", "Invoice", Accounting.INVOICE).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-startsOn").beforeSave(passes::check).lockedWhen(r -> r.is("state", "CANCELLED") ? Optional.of("This was cancelled.") : Optional.empty())
                    .beforeArchive(r -> { if (!r.is("state", "CANCELLED")) throw Problem.conflict("Cancel this first."); })
                    .action(new Action("bill", "Start an invoice", BookingMoney.BILL, false, r -> r.is("state", "ACTIVE") && r.number("price").signum() > 0 && !passes.billed(r), passes::bill))
                    .action(new Action("cancel", "Cancel pass", PASS + ".edit", true, r -> r.is("state", "ACTIVE"), passes::cancel));
        }

        @Bean NumberSeries passNumbers() { return new NumberSeries("PAS", "Passes"); }
    }
}
