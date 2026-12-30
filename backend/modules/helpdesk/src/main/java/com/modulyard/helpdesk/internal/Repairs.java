package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.*;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.contacts.Contacts;
import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.PersonalData;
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
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Things customers bring to be repaired. The day it was bought says whether the warranty counts, unless a person decides otherwise and says why. */
@Configuration
class Repairs {
    static final String BILL = REPAIR + ".bill", ISSUE = REPAIR + ".issue";

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    private static final List<String> OPEN = List.of("RECEIVED", "QUOTED", "AGREED");

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Jobs jobs;
    private final ObjectProvider<OrderLinks> links;
    private final ItemLookup catalogue;
    private final ObjectProvider<Goods> inventory;

    Repairs(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Jobs jobs, ObjectProvider<OrderLinks> links, ItemLookup catalogue, ObjectProvider<Goods> inventory) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.jobs = jobs;
        this.links = links;
        this.catalogue = catalogue;
        this.inventory = inventory;
    }

    @Bean
    static PersonalData helpdeskRepairData() {
        return new PersonalData(PersonalData.Place.of("Repairs", "helpdesk.repair").where("t.contact_id = who.contact").erase("problem = 'Erased'", "serial", "condition", "found", "note"));
    }

    @Bean
    RecordType helpRepair() {
        var stock = inventory.getIfAvailable();
        var fields = new ArrayList<>(List.of(Field.text("number", "Number").asReadOnly().searchable(), Field.text("product", "What it is").asRequired().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(),
                Field.choice("state", "State", "RECEIVED", "Received", "QUOTED", "Waits for the customer", "AGREED", "Being repaired", "READY", "Ready", "RETURNED", "Given back", "DECLINED", "Customer said no").asReadOnly(), Field.text("serial", "Serial number").searchable(),
                Field.of("receivedOn", "Received on", Kind.DATE).asRequired().startingWith("TODAY"), Field.of("promisedOn", "Promised for", Kind.DATE), Field.link("assigneeId", "Who repairs it", Field.MEMBER), Field.link("ticketId", "Ticket", TICKET).hiddenInList(),
                Field.of("boughtOn", "Bought on", Kind.DATE).hiddenInList(), Field.of("warrantyMonths", "Months of warranty", Kind.WHOLE_NUMBER).startingWith("12").hiddenInList(), Field.of("warrantyUntil", "Warranty until", Kind.DATE).asReadOnly().hiddenInList(),
                Field.choice("decision", "Does the warranty count", "DATE", "As the date says", "YES", "Yes, by decision", "NO", "No, by decision").asRequired().startingWith("DATE").hiddenInList(), Field.text("decisionReason", "Why it was decided so").hiddenInList(), Field.choice("warranty", "Warranty", "YES", "Yes", "NO", "No").asReadOnly(),
                Field.of("problem", "What is wrong", Kind.LONG_TEXT).asRequired().searchable().hiddenInList(), Field.of("condition", "How it looked, and what came with it", Kind.LONG_TEXT).hiddenInList(), Field.of("found", "What was found and done", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("lines", "Parts and work", "helpdesk.repair_line", Field.choice("kind", "Kind", "PART", "Part", "WORK", "Work").asRequired().startingWith("PART"), Field.text("text", "What").asRequired(), Field.of("quantity", "Pieces or hours", Kind.DECIMAL).asRequired().startingWith("1"), Field.of("price", "Price each", Kind.MONEY).asRequired(),
                        Field.of("neverFree", "Not in the warranty", Kind.YES_NO), Field.link("itemId", "Catalogue item", Catalogue.ITEM), Field.of("lots", "Batch or serial numbers", Kind.TAGS)),
                Field.link("invoiceId", "Repair invoice", Accounting.INVOICE).asReadOnly().hiddenInList(),
                Field.of("total", "Worth of the repair", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("customerPays", "The customer pays", Kind.MONEY).asReadOnly(), Field.of("returnedOn", "Given back on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList()));
        if (stock != null) {
            fields.add(Field.link("warehouseId", "Parts warehouse", stock.placeType()).hiddenInList());
            fields.add(Field.link("deliveryId", "Parts issued", "inventory.delivery").asReadOnly().hiddenInList());
        }
        var type = new RecordType(REPAIR, "Repair", "Repairs", "helpdesk.repair", "number", fields.toArray(Field[]::new))
                .sortedBy("-receivedOn").beforeSave(this::check).printed(r -> "Repair", r -> null, "note", "decisionReason", "decision", "ownerId", "assigneeId", "ticketId", "warehouseId", "deliveryId", "lines.lots")
                .lockedWhen(r -> OPEN.contains(r.text("state")) ? Optional.empty() : Optional.of(r.is("state", "READY") ? "It is ready. Open it again to change it." : "This repair is over."))
                .beforeArchive(r -> { if (!List.of("RETURNED", "DECLINED").contains(r.text("state"))) throw Problem.conflict("Give the thing back first."); })
                .action(new Action("quote", "Send the price", REPAIR + ".edit", true, r -> r.is("state", "RECEIVED"), this::quote))
                .action(new Action("agree", "Customer agrees", REPAIR + ".edit", false, r -> r.is("state", "RECEIVED") || r.is("state", "QUOTED"), r -> set(r, "AGREED", "the customer agrees")))
                .action(new Action("ready", "It is ready", REPAIR + ".edit", true, r -> r.is("state", "AGREED"), this::ready))
                .action(new Action("return", "Given back", REPAIR + ".edit", true, r -> r.is("state", "READY"), this::giveBack))
                .action(new Action("decline", "Customer says no", REPAIR + ".edit", true, r -> r.is("state", "RECEIVED") || r.is("state", "QUOTED"), r -> set(r, "DECLINED", "the customer said no")))
                .action(new Action("again", "Open again", REPAIR + ".edit", true, r -> (r.is("state", "READY") || r.is("state", "DECLINED")) && r.link("invoiceId") == null && (stock == null || r.link("deliveryId") == null), r -> set(r, "RECEIVED", "opened again")))
                .action(new Action("bill", "Create repair invoice", BILL, true, r -> finished(r) && r.link("invoiceId") == null && r.number("customerPays").signum() > 0, this::bill));
        if (stock != null) type.action(new Action("issue", "Issue repair parts", ISSUE, true,
                r -> finished(r) && r.link("deliveryId") == null && !parts(r).isEmpty(), this::issue));
        return type;
    }

    private void check(Draft d) {
        d.setIfEmpty("decision", "DATE");
        d.setIfEmpty("warrantyMonths", 0);
        if (d.get("warrantyMonths") instanceof Integer n && (n < 0 || n > 600)) d.problem("warrantyMonths", "Enter 0 to 600 months.");
        if (d.date("boughtOn") != null && d.date("receivedOn") != null && d.date("boughtOn").isAfter(d.date("receivedOn"))) d.problem("boughtOn", "This is after the day it was received.");
        if (!d.text("decision").equals("DATE") && d.text("decisionReason") == null) d.problem("decisionReason", "Write down why.");
        var lines = d.lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem("lines." + i + ".quantity", "Enter more than 0.");
            if (lines.get(i).get("price") instanceof BigDecimal p && p.signum() < 0) d.problem("lines." + i + ".price", "This cannot be below zero.");
            if (lines.get(i).get("itemId") instanceof UUID item && "PART".equals(lines.get(i).get("kind")) && !catalogue.get(item).stocked())
                d.problem("lines." + i + ".itemId", "Choose a stocked part, or leave the item empty for a part recorded by description.");
        }
        if (!d.problems().isEmpty() || d.date("receivedOn") == null) return;
        // The last day of the warranty still counts.
        var until = d.date("boughtOn") == null || (Integer) d.get("warrantyMonths") == 0 ? null : d.date("boughtOn").plusMonths((Integer) d.get("warrantyMonths")).minusDays(1);
        d.set("warrantyUntil", until);
        boolean free = d.text("decision").equals("YES") || d.text("decision").equals("DATE") && until != null && !d.date("receivedOn").isAfter(until);
        d.set("warranty", free ? "YES" : "NO");
        int decimals = Company.decimals(companies.get().currencyCode());
        BigDecimal total = BigDecimal.ZERO, pays = BigDecimal.ZERO;
        for (var line : lines) {
            if (!(line.get("quantity") instanceof BigDecimal q) || !(line.get("price") instanceof BigDecimal p)) return;
            var amount = q.multiply(p).setScale(decimals, RoundingMode.HALF_UP);
            total = total.add(amount);
            if (!free || Boolean.TRUE.equals(line.get("neverFree"))) pays = pays.add(amount);
        }
        // Whoever was told a price, or agreed to it, is asked again when it gets higher.
        if (!d.isNew() && !d.text("state").equals("RECEIVED") && pays.compareTo(d.before().number("customerPays")) > 0) d.set("state", "RECEIVED");
        d.set("total", total);
        d.set("customerPays", pays);
        if (d.isNew()) {
            d.set("state", "RECEIVED");
            d.set("number", numbers.next("FIX", companies.get().today()));
        }
    }

    private static boolean finished(Rec repair) { return repair.is("state", "READY") || repair.is("state", "RETURNED"); }

    private void bill(Rec repair) {
        var lines = new ArrayList<OrderLinks.ToBill>();
        for (var line : repair.lines("lines")) {
            var price = (BigDecimal) line.get("price");
            if (price.signum() == 0 || repair.is("warranty", "YES") && !Boolean.TRUE.equals(line.get("neverFree"))) continue;
            var values = new HashMap<String, Object>(Map.of("description", line.get("text"), "quantity", line.get("quantity"), "price", price));
            if (line.get("itemId") != null) values.put("itemId", line.get("itemId"));
            lines.add(new OrderLinks.ToBill((UUID) line.get("id"), values));
        }
        if (lines.isEmpty()) throw Problem.conflict("There are no paid lines to invoice.");
        var invoice = links.getObject().bill(REPAIR, repair.id(), Accounting.INVOICE,
                Map.of("contactId", repair.link("contactId"), "reference", repair.text("number"), "taxIncluded", true), lines);
        records.getObject().set(REPAIR, repair.id(), Map.of("invoiceId", invoice), "draft invoice created");
    }

    private static List<Goods.Line> parts(Rec repair) {
        return repair.lines("lines").stream().filter(l -> "PART".equals(l.get("kind")) && l.get("itemId") != null)
                .map(l -> new Goods.Line((UUID) l.get("itemId"), null, (BigDecimal) l.get("quantity"), null,
                        l.get("lots") instanceof List<?> lots ? lots.stream().map(String.class::cast).toList() : List.of())).toList();
    }

    private void issue(Rec repair) {
        var warehouse = repair.link("warehouseId");
        if (warehouse == null) throw Problem.invalidField("warehouseId", "Choose where the parts will come from.");
        var stock = inventory.getObject();
        var delivery = stock.start(new Goods.Order(Goods.Way.DELIVER, repair.link("contactId"), companies.get().today(),
                warehouse, repair.text("number"), "Parts for " + repair.text("number"), null, false, parts(repair)));
        if (!stock.missing(delivery.type(), delivery.id()).isEmpty())
            throw Problem.conflict("Some repair parts are unavailable in this warehouse.");
        stock.finish(delivery.type(), delivery.id());
        records.getObject().set(REPAIR, repair.id(), Map.of("deliveryId", delivery.id()), "parts issued from stock");
    }

    private void set(Rec r, String state, String done) { records.getObject().set(REPAIR, r.id(), Map.of("state", state), done); }

    private boolean mail(Rec r, String subject, String text) {
        var to = db.fetchSingle("SELECT email, name FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        if (to.get(0) == null) return false;
        jobs.add(Email.KIND, new Email(to.get(0, String.class), subject + " (" + r.text("number") + ")", "Hello " + to.get(1) + ",\n\n" + text + "\n\n" + companies.get().name()));
        return true;
    }

    private void quote(Rec r) {
        if (r.lines("lines").isEmpty()) throw Problem.conflict("Add the parts and the work first.");
        var c = companies.get();
        var parts = new StringBuilder();
        for (var l : r.lines("lines")) parts.append("- ").append(l.get("text")).append(", ").append(((BigDecimal) l.get("quantity")).stripTrailingZeros().toPlainString()).append(" x ").append(c.money((BigDecimal) l.get("price")))
                .append(r.is("warranty", "YES") && !Boolean.TRUE.equals(l.get("neverFree")) ? ", free with the warranty" : "").append("\n");
        var sent = mail(r, "Price of your repair", "We looked at your " + r.text("product") + ".\n\n" + (r.get("found") == null ? "" : r.text("found") + "\n\n") + parts + "\nYou pay: " + c.money(r.number("customerPays")) + "\n\nPlease tell us whether we should repair it.");
        set(r, "QUOTED", sent ? "price sent by mail" : "price ready, but there is no email address. Call the customer");
    }

    private void ready(Rec r) {
        var sent = mail(r, "Your repair is ready", "Your " + r.text("product") + " is ready." + (r.number("customerPays").signum() == 0 ? "" : " You pay " + companies.get().money(r.number("customerPays")) + "."));
        set(r, "READY", sent ? "ready, and the customer was told by mail" : "ready, but there is no email address. Call the customer");
    }

    private void giveBack(Rec r) {
        var values = new HashMap<String, Object>(Map.of("state", "RETURNED", "returnedOn", companies.get().today()));
        records.getObject().set(REPAIR, r.id(), values, "given back");
    }

    @Bean
    Report helpdeskRepairs() {
        return new Report("helpdesk.repairs", "Repairs by product", "What broke, how often, how long it took, and what the warranty cost you. For things that were received on these days.", HelpdeskTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Product"), number("Repairs"), number("With warranty"), number("Came back within 90 days"), number("Average days"), money("Worth"), money("Customers pay"), money("You bear"));
            long count = 0;
            BigDecimal worth = BigDecimal.ZERO, pay = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT min(t.product), count(*), count(*) FILTER (WHERE t.warranty = 'YES'),
                           count(*) FILTER (WHERE t.serial IS NOT NULL AND EXISTS (SELECT 1 FROM helpdesk.repair b WHERE lower(b.serial) = lower(t.serial) AND b.id <> t.id AND b.returned_on BETWEEN t.received_on - 90 AND t.received_on)),
                           round(avg(t.returned_on - t.received_on), 1), sum(t.total), sum(t.customer_pays)
                      FROM helpdesk.repair t WHERE t.archived_at IS NULL AND t.state <> 'DECLINED' AND t.received_on BETWEEN ?::date AND ?::date GROUP BY lower(btrim(t.product)) ORDER BY 2 DESC, 1""", a.date("from"), a.date("to"))) {
                sheet.row(0, null, r.get(0), BigDecimal.valueOf(r.get(1, Long.class)), BigDecimal.valueOf(r.get(2, Long.class)), BigDecimal.valueOf(r.get(3, Long.class)), r.get(4), r.get(5), r.get(6), r.get(5, BigDecimal.class).subtract(r.get(6, BigDecimal.class)));
                count += r.get(1, Long.class);
                worth = worth.add(r.get(5, BigDecimal.class));
                pay = pay.add(r.get(6, BigDecimal.class));
            }
            sheet.total("Total", BigDecimal.valueOf(count), null, null, null, worth, pay, worth.subtract(pay));
            return sheet.done();
        });
    }
}
