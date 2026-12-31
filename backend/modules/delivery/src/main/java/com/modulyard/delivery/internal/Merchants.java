package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.AREA;
import static com.modulyard.delivery.Delivery.JOB;
import static com.modulyard.delivery.Delivery.MERCHANT;
import static com.modulyard.delivery.Delivery.PAYOUT;

import com.modulyard.contacts.Contacts;
import com.modulyard.accounting.Accounting;
import com.modulyard.contacts.PortalPart;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.Problem;
import com.modulyard.platform.TableFile;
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
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Shops that send their parcels with us. They hand in parcels themselves, and get the cash we collected, less what we charge. */
@Component
class Merchants {

    private static final int MOST_ROWS = 500, SHOWN = 200;

    record Label(String code, String recipient, String phone, String address, String cash, String hub, String from, String reference, int number, int of) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;

    Merchants(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
    }

    /** What a parcel costs this merchant. Null when their list has no line for it, so the area's own charge counts. */
    BigDecimal charge(UUID merchant, UUID area, BigDecimal weight) {
        // A line for the area itself comes before one for everywhere.
        for (var r : db.fetch("SELECT up_to_kg, charge FROM delivery.merchant_charge WHERE parent_id = ?::uuid AND (area_id IS NULL OR area_id = ?::uuid) ORDER BY area_id IS NULL, up_to_kg NULLS LAST, position", merchant, area)) {
            var most = r.get(0, BigDecimal.class);
            if (most == null || weight == null || weight.compareTo(most) <= 0) return r.get(1, BigDecimal.class);
        }
        return null;
    }

    private BigDecimal round(BigDecimal n) { return n.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    /** All that ended until that day and was not settled yet. A draft is worked out again each time it is saved. */
    void fill(Draft d) {
        d.setIfEmpty("untilDate", companies.get().today());
        if (d.get("merchantId") == null) return;
        if (!d.isNew() && !d.before().get("merchantId").equals(d.get("merchantId"))) { d.problem("merchantId", "Make a new one for another merchant."); return; }
        if (d.date("untilDate").isAfter(companies.get().today())) { d.problem("untilDate", "This day is still to come."); return; }
        var id = d.isNew() ? null : d.before().id();
        if (d.isNew() && db.fetchOne("SELECT 1 FROM delivery.payout WHERE merchant_id = ?::uuid AND state = 'DRAFT' AND archived_at IS NULL LIMIT 1", d.link("merchantId")) != null) { d.problem("merchantId", "There is a draft for this merchant already."); return; }
        var m = db.fetchSingle("SELECT cash_percent, return_percent, settle_in_books FROM delivery.merchant WHERE id = ?::uuid", d.link("merchantId"));
        BigDecimal cash = BigDecimal.ZERO, charges = BigDecimal.ZERO;
        var lines = new ArrayList<Map<String, Object>>();
        for (var j : db.fetch("""
                SELECT j.id, j.recipient, j.state, j.cash_collected, coalesce(j.charge, 0) FROM delivery.job j WHERE j.merchant_id = ?::uuid AND j.state IN ('DONE', 'RETURNED') AND j.archived_at IS NULL
                   AND (coalesce(j.done_at, j.updated_at) AT TIME ZONE ?)::date <= ?::date AND NOT EXISTS (SELECT 1 FROM delivery.payout_line l WHERE l.job_id = j.id AND NOT l.adjustment AND l.parent_id IS DISTINCT FROM ?::uuid) ORDER BY j.number LIMIT 5000""",
                d.link("merchantId"), companies.get().timeZone().getId(), d.date("untilDate"), id)) {
            boolean done = j.get(2, String.class).equals("DONE");
            var in = done ? j.get(3, BigDecimal.class) : BigDecimal.ZERO;
            var charge = round(done ? j.get(4, BigDecimal.class).add(in.multiply(m.get(0, BigDecimal.class)).movePointLeft(2)) : j.get(4, BigDecimal.class).multiply(m.get(1, BigDecimal.class)).movePointLeft(2));
            cash = cash.add(in);
            charges = charges.add(charge);
            lines.add(new HashMap<>(Map.of("jobId", j.get(0, UUID.class), "recipient", j.get(1), "ended", done ? "Delivered" : "Returned",
                    "cash", in, "charge", charge, "net", in.subtract(charge), "adjustment", false, "cashRate", m.get(0))));
        }
        if (Boolean.TRUE.equals(m.get(2))) for (var j : db.fetch("""
                SELECT j.id, j.recipient, j.cash_collected, sum(l.cash), max(l.cash_rate) FILTER (WHERE NOT l.adjustment)
                  FROM delivery.job j JOIN delivery.payout_line l ON l.job_id = j.id JOIN delivery.payout p ON p.id = l.parent_id
                 WHERE j.merchant_id = ?::uuid AND j.state = 'DONE' AND p.state = 'PAID'
                   AND (j.updated_at AT TIME ZONE ?)::date <= ?::date
                 GROUP BY j.id HAVING j.cash_collected > sum(l.cash) ORDER BY j.number LIMIT 5000
                """, d.link("merchantId"), companies.get().timeZone().getId(), d.date("untilDate"))) {
            var collected = j.get(2, BigDecimal.class);
            var settled = j.get(3, BigDecimal.class);
            var rate = j.get(4, BigDecimal.class).movePointLeft(2);
            var in = collected.subtract(settled);
            var charge = round(collected.multiply(rate)).subtract(round(settled.multiply(rate)));
            cash = cash.add(in);
            charges = charges.add(charge);
            lines.add(new HashMap<>(Map.of("jobId", j.get(0, UUID.class), "recipient", j.get(1), "ended", "Cash correction",
                    "cash", in, "charge", charge, "net", in.subtract(charge), "adjustment", true, "cashRate", j.get(4))));
        }
        if (d.isNew() && lines.isEmpty()) { d.problem("merchantId", "There is nothing to settle until this day."); return; }
        d.set("lines", lines);
        d.set("cash", cash);
        d.set("charges", charges);
        d.set("net", cash.subtract(charges));
        if (!d.isNew()) return;
        d.set("state", "DRAFT");
        d.set("number", numbers.next("MPO", companies.get().today()));
    }

    void paid(Rec r) {
        if (CourierAccounts.inBooks(db, r.link("merchantId"))) throw Problem.conflict("Ask Accounting to post this payout.");
        if (r.lines("lines").isEmpty()) throw Problem.conflict("There is nothing on this payout.");
        records.getObject().set(PAYOUT, r.id(), Map.of("state", "PAID", "paidOn", companies.get().today()), "paid");
    }

    // ---- what the merchant does in the portal

    private static final Map<String, String> COLUMNS = Map.ofEntries(Map.entry("name", "recipient"), Map.entry("recipient", "recipient"), Map.entry("customer", "recipient"), Map.entry("phone", "phone"), Map.entry("mobile", "phone"), Map.entry("address", "address"), Map.entry("cash", "cashDue"), Map.entry("cash to collect", "cashDue"), Map.entry("cod", "cashDue"),
            Map.entry("weight", "weight"), Map.entry("kg", "weight"), Map.entry("parcels", "parcels"), Map.entry("order", "merchantRef"), Map.entry("order number", "merchantRef"), Map.entry("reference", "merchantRef"), Map.entry("email", "email"), Map.entry("inside", "goods"), Map.entry("note", "instructions"));

    /** Rows copied from a spreadsheet, or a file with commas. All of them count, or none. */
    int many(UUID merchant, String text) {
        var rows = text.lines().anyMatch(l -> l.contains("\t")) ? text.lines().map(l -> List.of(l.split("\t", -1))).toList() : TableFile.read("rows.csv", text.getBytes(StandardCharsets.UTF_8));
        rows = rows.stream().filter(r -> r.stream().anyMatch(c -> !c.isBlank())).toList();
        if (rows.isEmpty()) throw Problem.invalidField("rows", "There is nothing here.");
        var heads = rows.getFirst().stream().map(h -> COLUMNS.get(h.strip().toLowerCase(Locale.ROOT))).toList();
        if (!heads.containsAll(List.of("recipient", "address"))) throw Problem.invalidField("rows", "The first row must have the names of the columns, with at least Name and Address.");
        if (rows.size() < 2) throw Problem.invalidField("rows", "There is no parcel below the names of the columns.");
        if (rows.size() - 1 > MOST_ROWS) throw Problem.invalidField("rows", "Send at most " + MOST_ROWS + " parcels at once.");
        var problems = new ArrayList<String>();
        for (int i = 1; i < rows.size(); i++) {
            var values = new HashMap<String, Object>();
            for (int c = 0; c < heads.size() && c < rows.get(i).size(); c++) if (heads.get(c) != null && !rows.get(i).get(c).isBlank()) values.put(heads.get(c), rows.get(i).get(c).strip());
            for (var number : List.of("cashDue", "weight", "parcels")) if (values.get(number) != null) {
                var clean = values.get(number).toString().replace(",", "");
                if (!clean.matches(number.equals("parcels") ? "\\d{1,3}" : "\\d{1,9}([.]\\d{1,3})?")) problems.add("Row " + (i + 1) + ": " + values.get(number) + " is not a number we can use.");
                else values.put(number, number.equals("parcels") ? (Object) Integer.valueOf(clean) : clean);
            }
            if (values.get("recipient") == null || values.get("address") == null) problems.add("Row " + (i + 1) + ": the name or address is missing.");
            // The rows before stay out as well: the whole message fails.
            if (problems.isEmpty()) try {
                add(merchant, values);
            } catch (Problem p) {
                problems.add("Row " + (i + 1) + ": " + (p.fields() == null || p.fields().isEmpty() ? p.getMessage() : String.join(" ", p.fields().values())));
            }
            if (problems.size() >= 5) break;
        }
        if (!problems.isEmpty()) throw Problem.invalidField("rows", String.join(" ", problems) + " No parcel was added.");
        return rows.size() - 1;
    }

    UUID add(UUID merchant, Map<String, Object> values) {
        values.put("merchantId", merchant);
        values.put("kind", "DELIVER");
        return records.getObject().make(JOB, values);
    }

    private static PortalPart.Ask ask(String key, String title, String kind, boolean required) { return new PortalPart.Ask(key, title, kind, required, null); }

    @Transactional(readOnly = true)
    List<Label> labels(UUID job, UUID merchant, LocalDate day) {
        Actor.current().require(JOB + ".view");
        // A driver sees only their own jobs, so all the parcels of a shop are for those who see every job.
        if (job != null) records.getObject().get(JOB, job);
        else Actor.current().require(DeliveryTypes.PLAN);
        var company = companies.get();
        return db.resultQuery("""
                SELECT p.code, j.recipient, j.phone, j.address, j.cash_due, h.name, coalesce(m.name, ''), j.merchant_ref, p.position, j.parcels FROM delivery.parcel p JOIN delivery.job j ON j.id = p.job_id
                  LEFT JOIN delivery.area a ON a.id = j.area_id LEFT JOIN delivery.hub h ON h.id = a.hub_id LEFT JOIN delivery.merchant m ON m.id = j.merchant_id
                 WHERE CASE WHEN ?::uuid IS NOT NULL THEN j.id = ?::uuid ELSE j.merchant_id = ?::uuid AND j.state IN ('NEW', 'PLANNED') AND j.archived_at IS NULL AND (j.created_at AT TIME ZONE ?)::date = ?::date END ORDER BY j.number, p.position LIMIT 1000""",
                job, job, merchant, company.timeZone().getId(), day == null ? company.today() : day)
                .fetch(r -> new Label(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class).signum() == 0 ? null : company.currencyCode() + " " + company.money(r.get(4, BigDecimal.class)), r.get(5, String.class),
                        r.get(6, String.class).isEmpty() ? company.name() : r.get(6, String.class), r.get(7, String.class), r.get(8, Integer.class), r.get(9, Integer.class)));
    }

    @Configuration
    static class Types {

        private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
        private static Field percent(String name, String title, String usual) { return Field.of(name, title, Kind.DECIMAL).startingWith(usual).hiddenInList(); }

        @Bean NumberSeries deliveryPayoutNumbers() { return new NumberSeries("MPO", "Payouts to merchants"); }
        @Bean OpenDocument openPayout() { return new OpenDocument(PAYOUT, r -> List.of(), List.of()); }

        @Bean
        RecordType deliveryMerchant(DSLContext db) {
            return new RecordType(MERCHANT, "Merchant", "Merchants", "delivery.merchant", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Contact", Contacts.CONTACT).asRequired().hiddenInList(),
                    percent("cashPercent", "Part of the collected cash we keep, %", "0"), percent("returnPercent", "Part of the charge for a parcel that comes back, %", "100"), Field.of("payEvery", "Pay every so many days. Empty for only by hand", Kind.WHOLE_NUMBER), Field.of("payTo", "Where we pay, such as a bank account", Kind.LONG_TEXT).hiddenInList(), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList(),
                    Field.of("settleInBooks", "Reconcile deposits and post payouts in Accounting", Kind.YES_NO).startingWith("false"),
                    Field.lines("charges", "What we charge. The first line that fits counts. Without one, the charge of the area", "delivery.merchant_charge", Field.link("areaId", "Area. Empty for everywhere", AREA), Field.of("upToKg", "Up to kg. Empty for everything heavier", Kind.DECIMAL), money("charge", "Charge").asRequired()))
                    .beforeSave(d -> {
                        if (!d.isNew() && (d.yes("settleInBooks") != d.before().yes("settleInBooks") || !java.util.Objects.equals(d.get("contactId"), d.before().get("contactId")))) {
                            var papers = db.fetchOne("""
                                    SELECT 1 WHERE EXISTS (SELECT 1 FROM delivery.payout WHERE merchant_id = ?::uuid AND state = 'PAID')
                                       OR EXISTS (SELECT 1 FROM delivery.job j JOIN delivery.deposit_allocation a ON a.job_id = j.id WHERE j.merchant_id = ?::uuid)
                                       OR EXISTS (SELECT 1 FROM delivery.job j JOIN delivery.claim c ON c.job_id = j.id WHERE j.merchant_id = ?::uuid AND c.entry_id IS NOT NULL)
                                     LIMIT 1""", d.before().id(), d.before().id(), d.before().id());
                            if (papers != null) d.problem("settleInBooks", "Keep the merchant and settlement method on existing financial records.");
                        }
                        if (d.get("contactId") != null) {
                            d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0, String.class));
                            if (db.fetchOne("SELECT 1 FROM delivery.merchant WHERE contact_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("contactId"), d.isNew() ? null : d.before().id()) != null) d.problem("contactId", "This contact is a merchant already.");
                        }
                        d.setIfEmpty("cashPercent", BigDecimal.ZERO);
                        d.setIfEmpty("returnPercent", new BigDecimal(100));
                        for (var f : List.of("cashPercent", "returnPercent")) if (d.number(f).signum() < 0 || d.number(f).compareTo(new BigDecimal(100)) > 0) d.problem(f, "Enter 0 to 100.");
                        if (d.get("payEvery") instanceof Integer n && (n < 1 || n > 90)) d.problem("payEvery", "Enter 1 to 90.");
                        for (int i = 0; i < d.lines("charges").size(); i++) {
                            var line = d.lines("charges").get(i);
                            if (line.get("upToKg") instanceof BigDecimal n && n.signum() <= 0) d.problem("charges." + i + ".upToKg", "Enter more than zero, or leave it empty.");
                            if (line.get("charge") instanceof BigDecimal n && n.signum() < 0) d.problem("charges." + i + ".charge", "This cannot be below zero.");
                        }
                    });
        }

        @Bean
        RecordType deliveryPayout(DSLContext db, ObjectProvider<Merchants> merchants, ObjectProvider<Records> records) {
            return new RecordType(PAYOUT, "Payout to a merchant", "Payouts to merchants", "delivery.payout", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("merchantId", "Merchant", MERCHANT).asRequired(), Field.of("untilDate", "Everything until", Kind.DATE).startingWith("TODAY"),
                    Field.choice("state", "State", "DRAFT", "Draft", "PAID", "Paid").asReadOnly(), money("cash", "Cash we collected").asReadOnly(), money("charges", "Our charges").asReadOnly(), money("net", "To pay. Below zero, they owe us").asReadOnly(), Field.of("paidOn", "Paid on", Kind.DATE).asReadOnly().hiddenInList(),
                    Field.text("reference", "Reference of the payment").searchable().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(),
                    Field.link("entryId", "Accounting entry", Accounting.ENTRY).asReadOnly().hiddenInList(),
                    Field.lines("lines", "Parcels", "delivery.payout_line", Field.link("jobId", "Parcel", JOB).asReadOnly(), Field.text("recipient", "Customer").asReadOnly(), Field.text("ended", "How it ended").asReadOnly(), money("cash", "Cash").asReadOnly(), money("charge", "Charge").asReadOnly(), money("net", "For the merchant").asReadOnly(),
                            Field.of("adjustment", "Cash correction", Kind.YES_NO).asReadOnly().hiddenInList(), Field.of("cashRate", "Cash fee rate", Kind.DECIMAL).asReadOnly().hiddenInList()))
                    .sortedBy("-number").beforeSave(d -> merchants.getObject().fill(d)).printed(r -> "Payout", r -> null, "entryId", "lines.cashRate", "lines.adjustment")
                    .lockedWhen(r -> r.is("state", "PAID") ? Optional.of("This was paid.") : Optional.empty())
                    .beforeArchive(r -> { if (r.is("state", "PAID")) throw Problem.conflict("This was paid."); db.execute("DELETE FROM delivery.payout_line WHERE parent_id = ?::uuid", r.id()); })
                    .action(new Action("refresh", "Work it out again", PAYOUT + ".edit", false, r -> r.is("state", "DRAFT"), r -> records.getObject().change(PAYOUT, r.id(), r.version(), Map.of())))
                    .action(new Action("paid", "Mark as paid", PAYOUT + ".edit", true, r -> r.is("state", "DRAFT") && !CourierAccounts.inBooks(db, r.link("merchantId")), r -> merchants.getObject().paid(r)));
        }

        /** A draft on the day it is due. A person looks at it and pays. */
        @Bean
        Daily merchantPayouts(DSLContext db, ObjectProvider<Records> records, Notifications notifications) {
            return today -> db.fetch("""
                    SELECT m.id, m.name, m.owner_id FROM delivery.merchant m WHERE m.archived_at IS NULL AND m.pay_every IS NOT NULL
                       AND coalesce((SELECT max(until_date) FROM delivery.payout p WHERE p.merchant_id = m.id AND p.archived_at IS NULL), m.created_at::date) + m.pay_every <= ?::date
                       AND NOT EXISTS (SELECT 1 FROM delivery.payout p WHERE p.merchant_id = m.id AND p.state = 'DRAFT' AND p.archived_at IS NULL)
                       AND EXISTS (SELECT 1 FROM delivery.job j WHERE j.merchant_id = m.id AND j.state IN ('DONE', 'RETURNED')
                           AND j.archived_at IS NULL AND j.updated_at < ?::date - 1
                           AND (NOT EXISTS (SELECT 1 FROM delivery.payout_line l WHERE l.job_id = j.id)
                                OR m.settle_in_books AND j.state = 'DONE' AND j.cash_collected > (
                                    SELECT coalesce(sum(l.cash), 0) FROM delivery.payout_line l
                                      JOIN delivery.payout p ON p.id = l.parent_id WHERE l.job_id = j.id AND p.state = 'PAID')))""", today, today)
                    .forEach(r -> {
                        var payout = records.getObject().make(PAYOUT, Map.of("merchantId", r.get(0, UUID.class), "untilDate", today.minusDays(1)));
                        if (r.get(2) != null) notifications.remind(Notifications.Kind.TASK, List.of(r.get(2, UUID.class)), "The payout for " + r.get(1) + " is ready to look at.", PAYOUT, payout);
                    });
        }

        @Bean
        PortalPart portalParcels(DSLContext db, ObjectProvider<Merchants> merchants, ObjectProvider<Records> records, Company.Current companies) {
            return new PortalPart() {
                @Override public About about() { return new About("parcels", "Parcels", "delivery", 46); }

                @Override public List<Item> items(UUID contact) {
                    var m = db.fetchOne("SELECT id FROM delivery.merchant WHERE contact_id = ?::uuid AND archived_at IS NULL", contact);
                    if (m == null) return List.of();
                    var id = m.get(0, UUID.class);
                    var company = companies.get();
                    var sums = db.fetchSingle("SELECT count(*) FILTER (WHERE state IN ('NEW', 'PLANNED')), count(*) FILTER (WHERE state = 'OUT'), count(*) FILTER (WHERE state = 'FAILED') FROM delivery.job WHERE merchant_id = ?::uuid AND archived_at IS NULL", id);
                    var one = List.of(ask("recipient", "Name at the door", "TEXT", true), ask("phone", "Phone", "TEXT", false), ask("address", "Address", "LONG", true), ask("cashDue", "Cash to collect, in " + company.currencyCode(), "NUMBER", false), ask("weight", "Weight, kg", "NUMBER", false), ask("merchantRef", "Your order number", "TEXT", false), ask("instructions", "For the driver", "TEXT", false));
                    var all = new ArrayList<Item>(List.of(new Item(id, "Send parcels", null, null, sums.get(0) + " waiting, " + sums.get(1) + " on the way, " + sums.get(2) + " not delivered", false, List.of("Write the number of the parcel on it, or ask us for labels."), null,
                            List.of(new Act("one", "Add one parcel", one), new Act("many", "Add many at once", List.of(ask("rows", "Copy the rows from your spreadsheet, or choose a CSV file. The first row has the names of the columns: Name, Phone, Address, Cash, Weight, Order number, Note", "TABLE", true)))))));
                    all.addAll(db.resultQuery("""
                            SELECT j.id, j.number, j.recipient, j.date, j.cash_due, j.state, j.address, j.merchant_ref, j.failed_because, j.done_at, EXISTS (SELECT 1 FROM delivery.parcel p WHERE p.job_id = j.id AND (p.place <> 'DEPOT' OR p.hub_id IS NOT NULL)), h.name
                              FROM delivery.job j LEFT JOIN LATERAL (SELECT hub_id FROM delivery.parcel WHERE job_id = j.id AND hub_id IS NOT NULL LIMIT 1) p ON true LEFT JOIN delivery.hub h ON h.id = p.hub_id
                             WHERE j.merchant_id = ?::uuid AND j.archived_at IS NULL ORDER BY j.id DESC LIMIT ?""", id, SHOWN).fetch(r -> {
                        var state = r.get(5, String.class);
                        boolean seen = r.get(10, Boolean.class);
                        var about = new ArrayList<>(List.of(r.get(6, String.class)));
                        if (r.get(7) != null) about.add("Your order " + r.get(7));
                        if (state.equals("FAILED") && r.get(8) != null) about.add(r.get(8, String.class));
                        var said = switch (state) {
                            case "NEW", "PLANNED" -> r.get(11) != null ? "At " + r.get(11) : seen ? "With us" : "Waiting for the parcel";
                            case "OUT" -> "On the way to the customer";
                            case "DONE" -> "Delivered " + company.date(r.get(9, OffsetDateTime.class).atZoneSameInstant(company.timeZone()).toLocalDate());
                            case "FAILED" -> "Not delivered";
                            case "RETURNED" -> "Comes back to you";
                            default -> "Cancelled";
                        };
                        return new Item(r.get(0, UUID.class), r.get(1) + ", " + r.get(2), r.get(3, LocalDate.class), r.get(4, BigDecimal.class).signum() == 0 ? null : company.currencyCode() + " " + company.money(r.get(4, BigDecimal.class)), said, false, about, null,
                                state.equals("NEW") && !seen ? List.of(new Act("cancel", "Cancel", List.of())) : List.of());
                    }));
                    return all;
                }

                @Override public String run(String act, UUID contact, UUID item, Map<String, String> values, String who) {
                    if (act.equals("many")) {
                        int n = merchants.getObject().many(item, values.get("rows"));
                        return n == 1 ? "1 parcel was added." : n + " parcels were added.";
                    }
                    if (act.equals("cancel")) {
                        records.getObject().act(JOB, item, "cancel");
                        return "It was cancelled.";
                    }
                    var id = merchants.getObject().add(item, new HashMap<>(values));
                    return "Added. Write this number on the parcel: " + db.fetchSingle("SELECT number FROM delivery.job WHERE id = ?::uuid", id).get(0);
                }
            };
        }

        @Bean
        PortalPart portalPayouts(DSLContext db, Company.Current companies) {
            return new PortalPart() {
                @Override public About about() { return new About("payouts", "Payouts", "delivery", 47); }

                @Override public List<Item> items(UUID contact) {
                    var company = companies.get();
                    return db.resultQuery("SELECT p.id, p.number, p.paid_on, p.net, p.reference, p.cash, p.charges FROM delivery.payout p JOIN delivery.merchant m ON m.id = p.merchant_id WHERE m.contact_id = ?::uuid AND p.state = 'PAID' ORDER BY p.paid_on DESC, p.id DESC LIMIT 100", contact).fetch(r -> {
                        var about = new ArrayList<>(List.of("Cash collected " + company.money(r.get(5, BigDecimal.class)) + ", our charges " + company.money(r.get(6, BigDecimal.class))));
                        if (r.get(4) != null) about.add("Reference " + r.get(4));
                        var net = r.get(3, BigDecimal.class);
                        return new Item(r.get(0, UUID.class), "Payout " + r.get(1), r.get(2, LocalDate.class), company.currencyCode() + " " + company.money(net),
                                net.signum() < 0 ? "Owed by you" : "Paid", false, about, PAYOUT, List.of());
                    });
                }
            };
        }

        @Bean
        Report deliveryMerchants(DSLContext db) {
            return new Report("delivery.merchants", "Merchants", "Parcels, how many came back, what they bring us and what we still have to pay them.", DeliveryTypes.REPORTS, List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
                var sheet = Report.sheet(Report.text("Merchant"), Report.number("Parcels sent"), Report.number("Delivered"), Report.number("Came back"), Report.number("Came back, %"), Report.money("Our charges"), Report.money("Not settled yet: cash"), Report.money("Not settled yet: charges"));
                for (var r : db.fetch("""
                        SELECT m.id, m.name, count(j.id), count(j.id) FILTER (WHERE j.state = 'DONE'), count(j.id) FILTER (WHERE j.state = 'RETURNED'), coalesce(sum(j.charge) FILTER (WHERE j.state = 'DONE'), 0), u.cash, u.charge
                          FROM delivery.merchant m LEFT JOIN delivery.job j ON j.merchant_id = m.id AND j.archived_at IS NULL AND j.state <> 'CANCELLED' AND j.date BETWEEN ?::date AND ?::date
                          CROSS JOIN LATERAL (SELECT coalesce(sum(x.cash_collected), 0) AS cash, coalesce(sum(round(CASE x.state WHEN 'DONE' THEN coalesce(x.charge, 0) + x.cash_collected * m.cash_percent / 100 ELSE coalesce(x.charge, 0) * m.return_percent / 100 END, 2)), 0) AS charge FROM delivery.job x
                                               WHERE x.merchant_id = m.id AND x.archived_at IS NULL AND x.state IN ('DONE', 'RETURNED') AND NOT EXISTS (SELECT 1 FROM delivery.payout_line l JOIN delivery.payout p ON p.id = l.parent_id AND p.state = 'PAID' WHERE l.job_id = x.id)) u
                         WHERE m.archived_at IS NULL GROUP BY m.id, m.name, u.cash, u.charge ORDER BY 3 DESC, m.name""", a.date("from"), a.date("to"))) {
                    long ended = r.get(3, Long.class) + r.get(4, Long.class);
                    sheet.row(0, "/r/" + MERCHANT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), ended == 0 ? null : BigDecimal.valueOf(100 * r.get(4, Long.class)).divide(BigDecimal.valueOf(ended), 1, RoundingMode.HALF_UP), r.get(5), r.get(6), r.get(7));
                }
                return sheet.done();
            });
        }
    }

    @RestController
    @RequestMapping("/api/delivery/labels")
    static class Web {

        private final Merchants merchants;

        Web(Merchants merchants) { this.merchants = merchants; }

        @GetMapping
        List<Label> labels(@RequestParam(required = false) UUID job, @RequestParam(required = false) UUID merchant, @RequestParam(required = false) LocalDate day) { return merchants.labels(job, merchant, day); }
    }
}
