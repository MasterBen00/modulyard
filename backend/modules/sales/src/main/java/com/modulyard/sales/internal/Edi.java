package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Orders and invoices as files between two programs. An order becomes a draft with our own prices, so a person looks at it before we promise
 * anything, and a file that does not fit stays in the list with the reason.
 */
@Component
class Edi implements Connections.Listener {

    static final String PARTNER = "sales.edi_partner", MESSAGE = "sales.edi_message", LOOK = "sales.edi.look", READ = "sales.edi.read";
    private static final int MINUTES = 15, MOST_BYTES = 2_000_000;
    /** Units in the codes of UN/ECE Recommendation 20. What we cannot name is "ZZ", agreed between the two. */
    private static final Map<String, String> UNITS = Map.ofEntries(Map.entry("pc", "C62"), Map.entry("pcs", "C62"), Map.entry("piece", "C62"), Map.entry("kg", "KGM"), Map.entry("g", "GRM"), Map.entry("l", "LTR"), Map.entry("ml", "MLT"),
            Map.entry("m", "MTR"), Map.entry("cm", "CMT"), Map.entry("m²", "MTK"), Map.entry("m2", "MTK"), Map.entry("m³", "MTQ"), Map.entry("m3", "MTQ"), Map.entry("h", "HUR"), Map.entry("hour", "HUR"), Map.entry("day", "DAY"));

    record Look(UUID token) {}
    record Read(UUID message) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Records> records;
    private final ItemLookup items;
    private final Connections connections;
    private final Company.Current companies;
    private final Jobs jobs;

    Edi(DSLContext db, TransactionTemplate transaction, ObjectProvider<Records> records, ItemLookup items, @org.springframework.context.annotation.Lazy Connections connections, Company.Current companies, Jobs jobs) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.items = items;
        this.connections = connections;
        this.companies = companies;
        this.jobs = jobs;
    }

    // Orders that come in

    /** Not inside a transaction: each order is saved on its own, and one that is refused leaves its reason behind. */
    List<UUID> arrived(String name, byte[] file) {
        if (file.length > MOST_BYTES) throw Problem.invalid("The file is larger than 2 MB.");
        var text = EdiFiles.text(file);
        int parts = 1;
        String problem = null;
        try {
            parts = EdiFiles.orders(text).size();
        } catch (Problem e) {
            problem = e.getMessage();
        }
        var made = new ArrayList<UUID>();
        for (int part = 1; part <= parts; part++) {
            int number = part;
            var why = problem;
            var id = transaction.execute(s -> {
                // The very same file again, for example because it could not be moved away: nothing to do.
                if (db.fetchOne("SELECT 1 FROM sales.edi_message WHERE direction = 'IN' AND name = ? AND part = ?::integer AND content = ? LIMIT 1", name, number, text) != null) return null;
                var values = new HashMap<String, Object>(Map.of("name", name, "direction", "IN", "state", why == null ? "WAITING" : "FAILED", "part", number, "content", text));
                values.put("problem", why);
                return records.getObject().make(MESSAGE, values);
            });
            if (id == null) continue;
            made.add(id);
            if (problem == null) read(id);
        }
        return made;
    }

    void read(UUID message) {
        try {
            transaction.executeWithoutResult(s -> order(message));
        } catch (Problem e) {
            var why = e.fields() == null || e.fields().isEmpty() ? e.getMessage() : String.join(" ", e.fields().values().stream().distinct().toList());
            transaction.executeWithoutResult(s -> records.getObject().set(MESSAGE, message, Map.of("state", "FAILED", "problem", why), "not read"));
        }
    }

    private void order(UUID id) {
        var row = db.fetchOne("SELECT content, part, state FROM sales.edi_message WHERE id = ?::uuid AND direction = 'IN' FOR UPDATE", id);
        if (row == null || row.get(2, String.class).equals("DONE")) return;
        var orders = EdiFiles.orders(row.get(0, String.class));
        var order = orders.get(row.get(1, Integer.class) - 1);
        if (order.buyer() == null) throw Problem.invalid("The file does not say who the buyer is.");
        var partner = db.fetchOne("SELECT id, contact_id FROM sales.edi_partner WHERE lower(their_number) = lower(?) AND active AND archived_at IS NULL FOR UPDATE", order.buyer());
        if (partner == null) throw Problem.invalid("No partner has the number " + order.buyer() + ". Add one, then read the file again.");
        if (order.number() == null) throw Problem.invalid("The file does not say which number the order has.");
        if (order.refuse() != null) throw Problem.invalid(order.refuse());
        UUID partnerId = partner.get(0, UUID.class), contact = partner.get(1, UUID.class);
        if (db.fetchOne("SELECT 1 FROM sales.sales_order WHERE contact_id = ?::uuid AND lower(reference) = lower(?) AND state <> 'CANCELLED' LIMIT 1", contact, order.number()) != null) throw Problem.invalid("We already have their order " + order.number() + ".");
        if (order.lines().isEmpty()) throw Problem.invalid("The order has no lines.");
        var own = companies.get().currencyCode();
        if (order.currency() != null && !order.currency().equalsIgnoreCase(own)) throw Problem.invalid("The order is in " + order.currency() + ", but our orders are in " + own + ".");

        var lines = new ArrayList<Map<String, Object>>();
        var unknown = new ArrayList<String>();
        for (var line : order.lines()) {
            var item = item(line.codes());
            if (item == null) {
                unknown.add(line.codes().isEmpty() ? String.valueOf(line.text()) : line.codes().getFirst() + (line.text() == null ? "" : " (" + line.text() + ")"));
                continue;
            }
            if (line.quantity() == null || line.quantity().signum() <= 0) throw Problem.invalid("A line has no quantity.");
            lines.add(new HashMap<>(Map.of("itemId", item.item(), "unitId", item.unit(), "quantity", line.quantity())));
        }
        if (!unknown.isEmpty()) throw Problem.invalid("We have no item with the barcode or code " + String.join(", ", unknown.subList(0, Math.min(10, unknown.size()))) + (unknown.size() > 10 ? " and " + (unknown.size() - 10) + " more" : "") + ". Enter it at the item, then read the file again.");

        var values = new HashMap<String, Object>(Map.of("contactId", contact, "reference", order.number(), "offers", false, "lines", lines));
        if (order.place() != null) values.put("address", order.place());
        if (order.wantedOn() != null && !order.wantedOn().isBefore(companies.get().today())) values.put("promisedOn", order.wantedOn());
        var made = records.getObject().create(ORDER, values);
        var others = otherPrices(made, order.lines());
        if (!others.isEmpty()) records.getObject().set(ORDER, made, Map.of("note", "Their file has other prices:\n" + String.join("\n", others)), "compared with the file");
        var done = new HashMap<String, Object>(Map.of("state", "DONE", "partnerId", partnerId, "reference", order.number(), "orderId", made));
        done.put("problem", others.isEmpty() ? null : "Their prices are not ours. See the note of the order.");
        records.getObject().set(MESSAGE, id, done, "became an order");
    }

    private ItemLookup.Pack item(List<String> codes) {
        for (var code : codes) {
            var pack = items.byBarcode(code);
            if (pack.isPresent()) return pack.get();
            var item = db.fetchOne("SELECT id, unit_id FROM catalogue.item WHERE lower(code) = lower(?) AND archived_at IS NULL", code);
            if (item != null) return new ItemLookup.Pack(item.get(0, UUID.class), item.get(1, UUID.class), BigDecimal.ONE, null);
        }
        return null;
    }

    /** We keep our own price and say where theirs is another one. */
    private List<String> otherPrices(UUID order, List<EdiFiles.Line> theirs) {
        var company = companies.get();
        var ours = db.fetch("SELECT l.description, l.price, l.discount, l.quantity, l.amount, l.tax, o.tax_included FROM sales.sales_order_line l JOIN sales.sales_order o ON o.id = l.parent_id WHERE l.parent_id = ?::uuid ORDER BY l.position", order);
        var others = new ArrayList<String>();
        // Free pieces of an offer may add lines of our own, and then lines cannot be put side by side.
        if (ours.size() != theirs.size()) return others;
        for (int i = 0; i < theirs.size(); i++) {
            var their = theirs.get(i).price();
            var r = ours.get(i);
            if (their == null || r.get(4) == null) continue;
            var net = r.get(6, Boolean.class) && r.get(5) != null ? r.get(4, BigDecimal.class).subtract(r.get(5, BigDecimal.class)) : r.get(4, BigDecimal.class);
            var each = net.divide(r.get(3, BigDecimal.class), 6, java.math.RoundingMode.HALF_UP);
            if (each.subtract(their).abs().compareTo(new BigDecimal("0.005")) > 0) others.add(r.get(0, String.class) + ": theirs " + company.money(their) + ", ours " + company.money(each));
        }
        return others;
    }

    // Invoices that go out

    @EventListener
    void posted(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.INVOICE)) return;
        var row = db.fetchOne("SELECT p.id FROM accounting.invoice i JOIN sales.edi_partner p ON p.contact_id = i.contact_id AND p.active AND p.invoices AND p.archived_at IS NULL WHERE i.id = ?::uuid", posted.id());
        // Whoever posts an invoice need not be allowed to see the partners.
        if (row != null) Actor.withModuleRights(() -> { write(posted.id(), row.get(0, UUID.class)); return null; });
    }

    private void write(UUID invoice, UUID partnerId) {
        var doc = records.getObject().get(Accounting.INVOICE, invoice);
        var partner = records.getObject().get(PARTNER, partnerId);
        var made = invoice(doc, partner);
        boolean ubl = partner.is("format", "UBL");
        var name = (made.kind().equals("CREDIT") ? "credit-" : "invoice-") + made.number().replaceAll("[^A-Za-z0-9-]", "-") + (ubl ? ".xml" : ".edi");
        var text = ubl ? EdiFiles.ubl(made) : EdiFiles.edifact(made, made.number(), companies.get().timeZone());
        var id = records.getObject().make(MESSAGE, Map.of("name", name, "direction", "OUT", "state", "READY", "part", 1, "content", text, "partnerId", partnerId, "invoiceId", invoice, "reference", made.number()));
        if (partner.is("channel", "SERVER")) send(id, name, text);
    }

    private void send(UUID id, String name, String text) {
        if (!connections.ready(Connector.Kind.FILES)) {
            records.getObject().set(MESSAGE, id, Map.of("state", "FAILED", "problem", "No file server is connected."), "not sent");
            return;
        }
        records.getObject().set(MESSAGE, id, Map.of("state", "WAITING"), "on its way");
        connections.queue(Connector.Kind.FILES, "put", Map.of("name", name, "content", Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8))), "edi " + id + " " + UUID.randomUUID());
    }

    @Override public Connector.Kind kind() { return Connector.Kind.FILES; }

    @Override
    public void finished(Connections.Result result) {
        if (result.reference() == null || !result.reference().startsWith("edi ")) return;
        var id = UUID.fromString(result.reference().split(" ")[1]);
        var values = new HashMap<String, Object>(Map.of("state", result.error() == null ? "DONE" : "FAILED"));
        values.put("problem", result.error());
        records.getObject().set(MESSAGE, id, values, result.error() == null ? "put on the server" : "not sent");
    }

    private EdiFiles.Invoice invoice(Rec doc, Rec partner) {
        var company = companies.get();
        boolean foreign = doc.get("currency") != null, included = doc.yes("taxIncluded");
        var currency = foreign ? doc.text("currency") : company.currencyCode();
        var rows = new ArrayList<EdiFiles.Row>();
        var taxes = new TreeMap<BigDecimal, BigDecimal[]>();
        for (var line : doc.lines("lines")) {
            var amount = (BigDecimal) line.get(foreign ? "foreignAmount" : "amount");
            if (amount == null) continue;
            var tax = line.get(foreign ? "foreignTax" : "tax") instanceof BigDecimal t ? t : BigDecimal.ZERO;
            var net = included ? amount.subtract(tax) : amount;
            var percent = line.get("taxPercent") instanceof BigDecimal p ? p.stripTrailingZeros() : BigDecimal.ZERO;
            var item = line.get("itemId") == null ? null : db.fetchOne("SELECT barcode, code FROM catalogue.item WHERE id = ?::uuid", line.get("itemId"));
            var unit = line.get("unitId") == null ? "C62" : UNITS.getOrDefault(String.valueOf(db.fetchSingle("SELECT symbol FROM catalogue.unit WHERE id = ?::uuid", line.get("unitId")).get(0, String.class)).toLowerCase(Locale.ROOT), "ZZ");
            var quantity = line.get("quantity") instanceof BigDecimal q ? q : BigDecimal.ONE;
            rows.add(new EdiFiles.Row(item == null ? null : item.get(0, String.class), item == null ? null : item.get(1, String.class), String.valueOf(line.get("description")), quantity, unit, net, percent));
            taxes.merge(percent, new BigDecimal[] {net, tax}, (a, b) -> new BigDecimal[] {a[0].add(b[0]), a[1].add(b[1])});
        }
        var net = rows.stream().map(EdiFiles.Row::net).reduce(BigDecimal.ZERO, BigDecimal::add);
        var tax = taxes.values().stream().map(t -> t[1]).reduce(BigDecimal.ZERO, BigDecimal::add);
        var total = doc.number(foreign ? "foreignTotal" : "total");
        var contact = db.fetchSingle("SELECT name, tax_number FROM contacts.contact WHERE id = ?::uuid", (Object) doc.link("contactId"));
        var corrects = doc.get("againstId") == null ? null : db.fetchSingle("SELECT number FROM accounting.invoice WHERE id = ?::uuid", (Object) doc.link("againstId")).get(0, String.class);
        return new EdiFiles.Invoice(doc.text("kind"), doc.text("number"), doc.date("date"), doc.date("dueOn"), currency, Company.decimals(currency), doc.text("reference"), corrects, company.name(), company.countryCode(), partner.text("ourNumber"), partner.text("ourTaxNumber"),
                contact.get(0, String.class), partner.text("theirNumber"), contact.get(1, String.class), partner.text("zeroTax"), rows, taxes.entrySet().stream().map(t -> new EdiFiles.Tax(t.getKey(), t.getValue()[0], t.getValue()[1])).toList(),
                net, tax, total.subtract(net).subtract(tax), total);
    }

    // The folder on the server

    /** Starts looking, or starts anew: an older row of jobs stops by itself, as its token is not the last one. */
    void start() {
        if (db.fetchOne("SELECT 1 FROM sales.edi_partner WHERE active AND channel = 'SERVER' AND archived_at IS NULL LIMIT 1") == null) return;
        var token = UUID.randomUUID();
        db.execute("INSERT INTO sales.edi_clock (company_id, token) VALUES (?::uuid, ?::uuid) ON CONFLICT (company_id) DO UPDATE SET token = excluded.token", Actor.current().requireCompany(), token);
        jobs.add(LOOK, new Look(token));
    }

    private void look(UUID token) {
        boolean on = Boolean.TRUE.equals(transaction.execute(s -> {
            if (db.fetchOne("SELECT 1 FROM sales.edi_clock WHERE token = ?::uuid LIMIT 1", token) == null) return false;
            if (db.fetchOne("SELECT 1 FROM sales.edi_partner WHERE active AND channel = 'SERVER' AND archived_at IS NULL LIMIT 1") == null) return false;
            // First the next look, so one bad file or an hour without the server does not end it.
            jobs.addAt(LOOK, new Look(token), OffsetDateTime.now().plusMinutes(MINUTES));
            return connections.ready(Connector.Kind.FILES);
        }));
        if (!on) return;
        List<?> names;
        try {
            names = (List<?>) connections.ask(Connector.Kind.FILES, "waiting", Map.of()).get("names");
        } catch (Problem away) {
            // The log of the connection says why, and we look again soon.
            return;
        }
        for (var name : names) {
            try {
                var file = (String) connections.ask(Connector.Kind.FILES, "get", Map.of("name", name)).get("content");
                arrived((String) name, Base64.getDecoder().decode(file));
                connections.ask(Connector.Kind.FILES, "done", Map.of("name", name));
            } catch (Problem e) {
                org.slf4j.LoggerFactory.getLogger(Edi.class).info("A file on the server was not read: {}", e.getMessage());
            }
        }
    }

    @Component
    static class Looking implements Jobs.Handler<Look> {
        private final Edi edi;
        Looking(Edi edi) { this.edi = edi; }
        @Override public String kind() { return LOOK; }
        @Override public Class<Look> payloadType() { return Look.class; }
        @Override public void run(Look look) {
            // Not with the rights of the person who happened to save a partner.
            try (var ignored = Actor.enter(Actor.system(Actor.current().requireCompany()))) { edi.look(look.token()); }
        }
    }

    @Component
    static class Reading implements Jobs.Handler<Read> {
        private final Edi edi;
        Reading(Edi edi) { this.edi = edi; }
        @Override public String kind() { return READ; }
        @Override public Class<Read> payloadType() { return Read.class; }
        @Override public void run(Read read) { edi.read(read.message()); }
    }

    // What the office sees

    @Configuration
    static class Types {

        @Bean Daily ediMornings(ObjectProvider<Edi> edi) { return (LocalDate today) -> edi.getObject().start(); }

        @Bean
        PersonalData ediPersonalData() {
            return new PersonalData(PersonalData.Place.of("Orders and invoices as files", MESSAGE).where("t.partner_id IN (SELECT p.id FROM sales.edi_partner p WHERE p.contact_id = who.contact)"));
        }

        @Bean
        RecordType salesEdiPartner(ObjectProvider<Edi> edi, DSLContext db) {
            return new RecordType(PARTNER, "Data exchange partner", "Data exchange partners", "sales.edi_partner", "name", Field.text("name", "Name").asReadOnly().searchable(),
                    Field.link("contactId", "Customer", Contacts.CONTACT).choosingFrom("customer=true").asRequired(),
                    Field.choice("format", "Kind of file", "UBL", "UBL 2.1 (XML)", "EDIFACT", "EDIFACT D.96A").startingWith("UBL").asRequired(),
                    Field.text("theirNumber", "Their number in the files, such as a GLN").asRequired().searchable(), Field.text("ourNumber", "Our number in the files").asRequired().hiddenInList(),
                    Field.text("ourTaxNumber", "Our tax number").hiddenInList(),
                    Field.choice("zeroTax", "Lines with 0% tax are", "Z", "Zero-rated", "E", "Exempt", "O", "Outside the tax").startingWith("Z").asRequired().hiddenInList(),
                    Field.choice("channel", "Files go", "SERVER", "Over the connected file server", "HAND", "By hand: upload and download").startingWith("HAND").asRequired(),
                    Field.of("invoices", "Make a file of each posted invoice", Kind.YES_NO).startingWith("true"), Field.of("active", "In use", Kind.YES_NO).startingWith("true"))
                    .beforeSave(d -> {
                        for (var key : List.of("theirNumber", "ourNumber")) if (d.text(key) != null && !d.text(key).matches("[A-Za-z0-9 ._:/-]{1,35}")) d.problem(key, "Use up to 35 letters and digits.");
                        if (d.link("contactId") != null) d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", (Object) d.link("contactId")).get(0, String.class));
                    })
                    .afterSave(r -> { if (r.is("channel", "SERVER") && r.yes("active")) edi.getObject().start(); });
        }

        @Bean
        RecordType salesEdiMessage(ObjectProvider<Edi> edi, ObjectProvider<Records> records, Jobs jobs) {
            return new RecordType(MESSAGE, "Exchanged file", "Exchanged files", "sales.edi_message", "name", Field.text("name", "File").asReadOnly().searchable(),
                    Field.choice("direction", "Way", "IN", "Came in", "OUT", "Goes out").asReadOnly(),
                    Field.choice("state", "State", "WAITING", "Waiting", "READY", "Ready to download", "DONE", "Done", "FAILED", "Needs a look").asReadOnly(),
                    Field.text("problem", "What is wrong").asReadOnly(), Field.link("partnerId", "Partner", PARTNER).asReadOnly(), Field.text("reference", "Number in the file").asReadOnly().searchable(),
                    Field.link("orderId", "Order", ORDER).asReadOnly(), Field.link("invoiceId", "Invoice", Accounting.INVOICE).asReadOnly(), Field.of("part", "Place in the file", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(),
                    Field.of("content", "The file itself", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                    .createdBySystem().sortedBy("-createdAt")
                    .action(new Action("again", "Read it again", ORDER + ".create", false, r -> r.is("direction", "IN") && r.is("state", "FAILED"), r -> {
                        records.getObject().set(MESSAGE, r.id(), new HashMap<>(Map.of("state", "WAITING")), "to be read again");
                        jobs.add(READ, new Read(r.id()));
                    }))
                    .action(new Action("send", "Put it on the server", MESSAGE + ".edit", false, r -> r.is("direction", "OUT") && !r.is("state", "WAITING"), r -> edi.getObject().send(r.id(), r.text("name"), r.text("content"))));
        }
    }

    record Upload(String name, String content) {}
    record Made(List<UUID> ids) {}
    record Download(String name, String content) {}

    @RestController
    @RequestMapping("/api/sales/edi")
    static class Web {
        private final Edi edi;
        private final ObjectProvider<Records> records;

        Web(Edi edi, ObjectProvider<Records> records) {
            this.edi = edi;
            this.records = records;
        }

        @PostMapping
        Made upload(@RequestBody Upload file) {
            Actor.current().requireCompany();
            Actor.current().require(ORDER + ".create");
            Actor.current().require(MESSAGE + ".view");
            if (file.name() == null || file.name().isBlank() || file.name().length() > 200 || file.content() == null) throw Problem.invalid("Choose a file.");
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(file.content());
            } catch (IllegalArgumentException e) {
                throw Problem.invalid("Choose a file.");
            }
            var made = edi.arrived(file.name().strip(), bytes);
            if (made.isEmpty()) throw Problem.conflict("This file was read already.");
            return new Made(made);
        }

        @GetMapping("/{id}")
        @Transactional(readOnly = true)
        public Download download(@PathVariable UUID id) {
            var file = records.getObject().get(MESSAGE, id);
            return new Download(file.text("name"), file.text("content"));
        }
    }
}
