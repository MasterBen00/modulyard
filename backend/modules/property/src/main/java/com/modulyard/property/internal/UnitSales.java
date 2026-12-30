package com.modulyard.property.internal;

import static com.modulyard.property.Property.SALE;
import static com.modulyard.property.Property.UNIT;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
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
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sells units, paid in parts. Until the buyer gets the unit their payments are a debt of ours. On the day of the handover the whole
 * price becomes income, because then the buyer controls the unit (IFRS 15, a sale at one point in time).
 */
@Configuration
class UnitSales implements Daily {

    record Part(UUID id, String text, LocalDate dueOn, BigDecimal amount, UUID invoiceId, String number, BigDecimal balance) {}
    /** @param paid with tax, like the balance; @param late still open after its day */
    record View(List<Part> parts, BigDecimal billed, BigDecimal paid, BigDecimal late) {}
    record Transfer(UUID contactId, String reason) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Ledger> ledger;
    private final Numbers numbers;
    private final Company.Current companies;

    UnitSales(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Ledger> ledger, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.numbers = numbers;
        this.companies = companies;
    }

    @Bean static NumberSeries unitSaleNumbers() { return new NumberSeries("USALE", "Sales of units"); }

    @Bean
    RecordType propertyUnitSale() {
        return new RecordType(SALE, "Unit sale", "Unit sales", "property.sale", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("unitId", "Unit", UNIT).asRequired(), Field.link("contactId", "Buyer", Contacts.CONTACT).asRequired(),
                Field.choice("state", "State", "DRAFT", "Draft", "BOOKED", "Booked", "HANDED_OVER", "Handed over", "CANCELLED", "Cancelled").asReadOnly(), Field.of("price", "Price before tax", Kind.MONEY).asRequired(), Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP).hiddenInList(),
                Field.of("soldOn", "Booked on", Kind.DATE).asRequired().startingWith("TODAY"), Field.of("handoverOn", "Handover planned for", Kind.DATE), Field.of("down", "Paid when booking", Kind.MONEY).hiddenInList(),
                Field.of("parts", "The rest in so many parts", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("everyMonths", "One part every, months", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("billAhead", "Send each invoice, days before", Kind.WHOLE_NUMBER).startingWith("14").hiddenInList(),
                Field.lines("instalments", "Payments. Leave this empty to fill it from the numbers above", "property.sale_part", Field.text("text", "For").asRequired(), Field.of("dueOn", "Due on", Kind.DATE).asRequired(), Field.of("amount", "Amount before tax", Kind.MONEY).asRequired(),
                        Field.link("invoiceId", "Invoice", Accounting.INVOICE).asReadOnly()),
                Field.of("kept", "Kept when the buyer cancels, before tax", Kind.MONEY).hiddenInList(), Field.of("endedOn", "Handed over or cancelled on", Kind.DATE).asReadOnly().hiddenInList(), Field.link("entryId", "Entry of the handover", Accounting.ENTRY).asReadOnly().hiddenInList(),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList()).sortedBy("-number").beforeSave(this::check)
                .lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This sale is booked. Its price and payments stay as they are."))
                .action(new Action("book", "Book for the buyer", Money.BILL, true, r -> r.is("state", "DRAFT") && !r.archived(), this::book))
                .action(new Action("handover", "Hand over", Money.BILL, true, r -> r.is("state", "BOOKED"), this::handOver))
                .action(new Action("cancel", "Cancel the sale", Money.BILL, true, r -> r.is("state", "BOOKED") || r.is("state", "DRAFT"), this::cancel));
    }

    private int decimals() { return Company.decimals(companies.get().currencyCode()); }

    private static void between(Draft d, String field, int from, int to) {
        if (d.get(field) instanceof Number n && (n.intValue() < from || n.intValue() > to)) d.problem(field, "Enter a number from " + from + " to " + to + ".");
    }

    private void check(Draft d) {
        d.setIfEmpty("billAhead", 14);
        between(d, "billAhead", 0, 90);
        between(d, "parts", 1, 240);
        between(d, "everyMonths", 1, 12);
        var price = d.number("price");
        if (price != null && price.signum() <= 0) d.problem("price", "Enter more than 0.");
        for (var f : List.of("down", "kept")) if (d.number(f) != null && d.number(f).signum() < 0) d.problem(f, "This cannot be below zero.");
        if (d.number("kept") != null && price != null && d.number("kept").compareTo(price) > 0) d.problem("kept", "This is more than the price.");
        if (d.date("handoverOn") != null && d.date("soldOn") != null && d.date("handoverOn").isBefore(d.date("soldOn"))) d.problem("handoverOn", "This is before the booking.");
        if (d.link("unitId") != null && db.fetchOne("SELECT 1 FROM property.unit WHERE id = ?::uuid AND kind IN ('SHARED', 'BED') LIMIT 1", d.link("unitId")) != null) d.problem("unitId", "A shared area or a bed is not sold.");
        if (d.lines("instalments").isEmpty() && d.problems().isEmpty() && price != null && d.date("soldOn") != null) d.set("instalments", plan(d, price));
        var sum = BigDecimal.ZERO;
        for (int i = 0; i < d.lines("instalments").size(); i++) {
            var line = d.lines("instalments").get(i);
            if (line.get("amount") instanceof BigDecimal a) {
                if (a.signum() <= 0) d.problem("instalments." + i + ".amount", "Enter more than 0.");
                sum = sum.add(a);
            }
        }
        if (price != null && d.problems().isEmpty() && sum.compareTo(price) != 0) d.problem("instalments", "Together the payments are " + companies.get().money(sum) + ", but the price is " + companies.get().money(price) + ". Change them, or remove all of them to fill them again.");
        if (d.isNew()) {
            d.set("state", "DRAFT");
            if (d.problems().isEmpty()) d.set("number", numbers.next("USALE", companies.get().today()));
        }
    }

    /** What is paid when booking, then equal parts. The last one takes what rounding leaves. */
    private List<Map<String, Object>> plan(Draft d, BigDecimal price) {
        var lines = new ArrayList<Map<String, Object>>();
        var down = d.number("down") == null ? BigDecimal.ZERO : d.number("down");
        if (down.compareTo(price) > 0) {
            d.problem("down", "This is more than the price.");
            return lines;
        }
        var from = d.date("soldOn");
        if (down.signum() > 0) lines.add(new HashMap<>(Map.of("text", "Booking", "dueOn", from, "amount", down)));
        var rest = price.subtract(down);
        if (rest.signum() == 0) return lines;
        int parts = d.get("parts") instanceof Number n ? n.intValue() : 1, every = d.get("everyMonths") instanceof Number n ? n.intValue() : 1;
        var each = rest.divide(BigDecimal.valueOf(parts), decimals(), RoundingMode.DOWN);
        if (each.signum() == 0) {
            d.problem("parts", "This is too many parts for this price.");
            return lines;
        }
        for (int i = 1; i <= parts; i++) lines.add(new HashMap<>(Map.of("text", parts == 1 ? "The rest" : "Part " + i + " of " + parts, "dueOn", from.plusMonths((long) i * every), "amount", i < parts ? each : rest.subtract(each.multiply(BigDecimal.valueOf(parts - 1L))))));
        return lines;
    }

    private String unit(Rec r) { return db.fetchSingle("SELECT u.name || ', ' || p.name FROM property.unit u JOIN property.property p ON p.id = u.property_id WHERE u.id = ?::uuid", r.link("unitId")).get(0, String.class); }

    private UUID advances() { return ledger.getObject().accountOrAdd("UNIT_ADVANCES", "2350", "Paid ahead by buyers of units", "CURRENT_LIABILITY"); }
    private UUID income() { return ledger.getObject().accountOrAdd("UNIT_SALES", "4150", "Sales of units", "INCOME"); }

    private void book(Rec r) {
        var contact = db.fetchSingle("SELECT name, blocked FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        if (contact.get(1, Boolean.class)) throw Problem.conflict(contact.get(0) + " is blocked.");
        // Two people who book the same unit wait for each other here.
        db.execute("SELECT 1 FROM property.unit WHERE id = ?::uuid FOR UPDATE", r.link("unitId"));
        var other = db.fetchOne("SELECT s.number, c.name FROM property.sale s JOIN contacts.contact c ON c.id = s.contact_id WHERE s.unit_id = ?::uuid AND s.state = 'BOOKED' LIMIT 1", r.link("unitId"));
        if (other != null) throw Problem.conflict("This unit is booked for " + other.get(1) + " (" + other.get(0) + ").");
        records.getObject().set(SALE, r.id(), Map.of("state", "BOOKED"), "booked");
        bill(r.id(), companies.get().today(), false);
    }

    /** @param all also what is due later, as at the handover */
    private void bill(UUID id, LocalDate today, boolean all) {
        var r = records.getObject().get(SALE, id);
        var about = unit(r);
        for (var p : db.fetch("SELECT id, text, due_on, amount FROM property.sale_part WHERE parent_id = ?::uuid AND invoice_id IS NULL AND (? OR due_on <= ?::date) ORDER BY due_on, position FOR UPDATE", id, all, today.plusDays(((Number) r.get("billAhead")).longValue()))) {
            var due = p.get(2, LocalDate.class).isBefore(today) ? today : p.get(2, LocalDate.class);
            var invoice = document(r, today, due, "NORMAL", null, advances(), p.get(1) + ", " + about, p.get(3, BigDecimal.class));
            db.execute("UPDATE property.sale_part SET invoice_id = ?::uuid WHERE id = ?::uuid", invoice, p.get(0));
        }
    }

    private UUID document(Rec r, LocalDate date, LocalDate due, String kind, UUID against, UUID account, String text, BigDecimal amount) {
        var line = new HashMap<String, Object>(Map.of("description", text, "quantity", BigDecimal.ONE, "price", amount, "accountId", account));
        line.put("taxGroupId", r.link("taxGroupId"));
        var values = new HashMap<String, Object>(Map.of("contactId", r.link("contactId"), "date", date, "dueOn", due, "kind", kind, "reference", r.text("number"), "taxIncluded", false, "lines", List.of(line)));
        if (against != null) {
            values.put("againstId", against);
            values.put("contactId", db.fetchSingle("SELECT contact_id FROM accounting.invoice WHERE id = ?::uuid", against).get(0, UUID.class));
        }
        return Actor.withModuleRights(() -> {
            var made = records.getObject().make(Accounting.INVOICE, values);
            records.getObject().act(Accounting.INVOICE, made, "post");
            return made;
        });
    }

    private BigDecimal late(UUID sale, LocalDate today) {
        return db.fetchSingle("SELECT coalesce(sum(i.balance), 0) FROM property.sale_part p JOIN accounting.invoice i ON i.id = p.invoice_id WHERE p.parent_id = ?::uuid AND i.state = 'OPEN' AND i.due_on < ?::date", sale, today).get(0, BigDecimal.class);
    }

    private void handOver(Rec r) {
        var today = companies.get().today();
        var late = late(r.id(), today);
        if (late.signum() > 0) throw Problem.conflict("The buyer still has to pay " + companies.get().money(late) + " that was due already.");
        bill(r.id(), today, true);
        var entry = ledger.getObject().post(new Ledger.Posting(today, "GENERAL", "Handover of " + unit(r) + ", " + r.text("number"), new Ledger.Source(SALE, r.id(), r.text("number")),
                List.of(Ledger.Line.of(advances(), r.number("price")), Ledger.Line.of(income(), r.number("price").negate())), List.of()));
        records.getObject().set(SALE, r.id(), Map.of("state", "HANDED_OVER", "endedOn", today, "entryId", entry), "handed over");
        records.getObject().set(UNIT, r.link("unitId"), Map.of("owners", List.of(Map.of("contactId", r.link("contactId"), "share", BigDecimal.valueOf(100), "since", today))), "sold with " + r.text("number"));
    }

    /** Every invoice is taken back in full. What the company keeps is an invoice of its own, so both can be seen. */
    private void cancel(Rec r) {
        var today = companies.get().today();
        var billed = db.fetch("SELECT p.invoice_id, p.text, p.amount FROM property.sale_part p WHERE p.parent_id = ?::uuid AND p.invoice_id IS NOT NULL ORDER BY p.position", r.id());
        var about = unit(r);
        for (var p : billed) document(r, today, today, "CREDIT", p.get(0, UUID.class), advances(), p.get(1) + ", " + about + ", cancelled", p.get(2, BigDecimal.class));
        if (!billed.isEmpty() && r.number("kept") != null && r.number("kept").signum() > 0) document(r, today, today, "NORMAL", null, income(), "Kept for the cancelled sale of " + about, r.number("kept"));
        records.getObject().set(SALE, r.id(), Map.of("state", "CANCELLED", "endedOn", today), "cancelled");
    }

    /** Somebody else takes over the sale. Invoices of the past stay with the person who got them. */
    void transfer(UUID id, Transfer to) {
        Actor.current().require(Money.BILL);
        var r = records.getObject().lock(SALE, id);
        if (!r.is("state", "BOOKED")) throw Problem.conflict("Only a booked sale can go to another buyer.");
        if (to.contactId() == null) throw Problem.invalidField("contactId", "Choose the new buyer.");
        if (to.contactId().equals(r.link("contactId"))) throw Problem.invalidField("contactId", "This is the buyer already.");
        if (to.reason() != null && to.reason().length() > 500) throw Problem.invalidField("reason", "Use at most 500 characters.");
        var contact = records.getObject().get(Contacts.CONTACT, to.contactId());
        if (contact.yes("blocked") || contact.archived()) throw Problem.invalidField("contactId", "This contact is blocked or archived.");
        var open = db.fetchSingle("SELECT coalesce(sum(i.balance), 0) FROM property.sale_part p JOIN accounting.invoice i ON i.id = p.invoice_id WHERE p.parent_id = ?::uuid AND i.state = 'OPEN'", id).get(0, BigDecimal.class);
        if (open.signum() > 0) throw Problem.conflict("The present buyer still has open invoices of " + companies.get().money(open) + ". They have to be paid first.");
        records.getObject().set(SALE, id, Map.of("contactId", to.contactId()), "went to " + contact.text("name") + (to.reason() == null || to.reason().isBlank() ? "" : ": " + to.reason().strip()));
    }

    View view(UUID id) {
        records.getObject().get(SALE, id);
        var parts = db.resultQuery("SELECT p.id, p.text, p.due_on, p.amount, p.invoice_id, i.number, i.balance FROM property.sale_part p LEFT JOIN accounting.invoice i ON i.id = p.invoice_id WHERE p.parent_id = ?::uuid ORDER BY p.position", id)
                .fetch(p -> new Part(p.get(0, UUID.class), p.get(1, String.class), p.get(2, LocalDate.class), p.get(3, BigDecimal.class), p.get(4, UUID.class), p.get(5, String.class), p.get(6, BigDecimal.class)));
        var sums = db.fetchSingle("SELECT coalesce(sum(i.total), 0), coalesce(sum(i.total - i.balance), 0) FROM property.sale_part p JOIN accounting.invoice i ON i.id = p.invoice_id WHERE p.parent_id = ?::uuid", id);
        return new View(parts, sums.get(0, BigDecimal.class), sums.get(1, BigDecimal.class), late(id, companies.get().today()));
    }

    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("SELECT DISTINCT s.id FROM property.sale s JOIN property.sale_part p ON p.parent_id = s.id WHERE s.state = 'BOOKED' AND p.invoice_id IS NULL AND p.due_on <= ?::date + s.bill_ahead ORDER BY s.id", today).getValues(0, UUID.class)) bill(id, today, false);
    }

    @Bean
    Report propertySales() {
        return new Report("property.sales", "Unit sales", "Booked and handed over units, what the buyers paid, and what is late. Billed, paid and late are with tax.", PropertyTypes.REPORTS, List.of(), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Sale"), text("Unit"), text("Buyer"), text("State"), money("Price"), money("Billed"), money("Paid"), money("Late"), date("Next payment"));
            BigDecimal price = BigDecimal.ZERO, billed = BigDecimal.ZERO, paid = BigDecimal.ZERO, late = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT s.id, s.number, u.name || ', ' || o.name, c.name, s.state, s.price, coalesce(x.billed, 0), coalesce(x.paid, 0), coalesce(x.late, 0), (SELECT min(p.due_on) FROM property.sale_part p LEFT JOIN accounting.invoice i ON i.id = p.invoice_id WHERE p.parent_id = s.id AND (i.id IS NULL OR i.balance > 0))
                      FROM property.sale s JOIN property.unit u ON u.id = s.unit_id JOIN property.property o ON o.id = u.property_id JOIN contacts.contact c ON c.id = s.contact_id
                      LEFT JOIN LATERAL (SELECT sum(i.total) AS billed, sum(i.total - i.balance) AS paid, sum(i.balance) FILTER (WHERE i.state = 'OPEN' AND i.due_on < ?::date) AS late FROM property.sale_part p JOIN accounting.invoice i ON i.id = p.invoice_id WHERE p.parent_id = s.id) x ON true
                     WHERE s.state IN ('BOOKED', 'HANDED_OVER') AND s.archived_at IS NULL ORDER BY s.number DESC LIMIT 2000""", today)) {
                sheet.row(0, "/r/" + SALE + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4).equals("BOOKED") ? "Booked" : "Handed over", r.get(5), r.get(6), r.get(7), r.get(8), r.get(9));
                price = price.add(r.get(5, BigDecimal.class));
                billed = billed.add(r.get(6, BigDecimal.class));
                paid = paid.add(r.get(7, BigDecimal.class));
                late = late.add(r.get(8, BigDecimal.class));
            }
            return sheet.total("Total", null, null, null, price, billed, paid, late, null).done();
        });
    }

    @RestController
    static class Web {

        private final UnitSales sales;

        Web(UnitSales sales) { this.sales = sales; }

        @GetMapping("/api/m/property/sales/{id}") @Transactional(readOnly = true) public View unitSale(@PathVariable UUID id) { return sales.view(id); }
        @PostMapping("/api/m/property/sales/{id}/transfer") @Transactional public void transferUnitSale(@PathVariable UUID id, @RequestBody Transfer to) { sales.transfer(id, to); }
    }
}
