package com.modulyard.purchasing.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.purchasing.Purchasing.ORDER;
import static com.modulyard.purchasing.Purchasing.SHIPMENT;

import com.modulyard.accounting.OrderLinks;
import com.modulyard.catalogue.Goods;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Watch;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Goods from abroad: one file for each shipment, from the letter of credit to the full cost of the goods. */
@Configuration
class Shipments {

    private static final String EDIT = SHIPMENT + ".edit";
    /** Under a letter of credit the papers must reach the bank within 21 days after shipping when it names no other time (ICC, UCP 600, article 14 c). */
    private static final int PAPER_DAYS = 21;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<OrderLinks> links;
    private final ObjectProvider<Goods> goods;
    private final Numbers numbers;
    private final Company.Current companies;

    Shipments(DSLContext db, ObjectProvider<Records> records, ObjectProvider<OrderLinks> links, ObjectProvider<Goods> goods, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.links = links;
        this.goods = goods;
        this.numbers = numbers;
        this.companies = companies;
    }

    @Bean
    RecordType purchaseShipment() {
        return new RecordType(SHIPMENT, "Import shipment", "Import shipments", "purchasing.shipment", "number", Field.text("number", "Number").asReadOnly().searchable(),
                Field.choice("state", "State", "PLANNED", "Planned", "SHIPPED", "On the way", "ARRIVED", "Arrived", "CLEARED", "Through customs", "DONE", "Finished", "CANCELLED", "Cancelled").asReadOnly(),
                Field.choice("way", "Goes by", "SEA", "Sea", "AIR", "Air", "ROAD", "Road", "RAIL", "Rail", "POST", "Post or courier").startingWith("SEA").asRequired(),
                Field.lines("orders", "What is in it", "purchasing.shipment_order", Field.link("orderId", "Purchase order", ORDER).asRequired()),
                Field.link("carrierId", "Carrier or forwarder", Contacts.CONTACT).hiddenInList(), Field.text("vessel", "Ship, flight or truck").searchable().hiddenInList(), Field.text("transportNumber", "Bill of lading or waybill").searchable(),
                Field.of("containers", "Containers", Kind.TAGS).hiddenInList(), Field.text("fromPlace", "From port or place"), Field.text("toPlace", "To port or place").hiddenInList(),
                Field.of("shippedOn", "Shipped on", Kind.DATE).hiddenInList(), Field.of("expectedOn", "Expected on", Kind.DATE), Field.of("arrivedOn", "Arrived on", Kind.DATE).hiddenInList(),
                Field.of("freeUntil", "Free storage at the port until", Kind.DATE).hiddenInList(),
                Field.link("brokerId", "Customs agent", Contacts.CONTACT).hiddenInList(), Field.text("declarationNumber", "Customs declaration").searchable().hiddenInList(), Field.of("clearedOn", "Through customs on", Kind.DATE).hiddenInList(),
                Field.text("creditNumber", "Letter of credit").searchable().hiddenInList(), Field.text("creditBank", "Bank of the letter of credit").hiddenInList(), Field.of("creditAmount", "Amount of the letter of credit", Kind.DECIMAL).hiddenInList(),
                Field.text("creditCurrency", "Its currency, such as USD").hiddenInList(), Field.of("shipBy", "Ship not later than", Kind.DATE).hiddenInList(), Field.of("papersDays", "Days to hand in papers after shipping", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.of("creditEndsOn", "Letter of credit ends on", Kind.DATE).hiddenInList(),
                Field.lines("papers", "Papers", "purchasing.shipment_paper", Field.text("name", "Paper").asRequired(), Field.text("paperNumber", "Its number"), Field.of("gotOn", "Here since", Kind.DATE)),
                Field.lines("costs", "Costs of bringing it in", "purchasing.shipment_cost", Field.choice("kind", "Cost", "FREIGHT", "Freight", "INSURANCE", "Insurance", "DUTY", "Duty that is not given back", "CLEARING", "Customs agent", "PORT", "Port and storage", "INLAND", "Transport inland", "BANK", "Bank and letter of credit", "OTHER", "Other").asRequired(),
                        Field.text("text", "Note"), Field.of("planned", "Expected", Kind.MONEY), Field.of("amount", "Real", Kind.MONEY)),
                Field.of("goodsValue", "Goods before tax", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("total", "Costs so far", Kind.MONEY).asReadOnly(), Field.of("share", "Costs on top of the goods, %", Kind.DECIMAL).asReadOnly().hiddenInList(),
                Field.of("costDocumentId", "Extra cost document", Kind.TEXT).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-number").beforeSave(this::check).afterSave(this::saved)
                .lockedWhen(r -> r.is("state", "DONE") || r.is("state", "CANCELLED") ? Optional.of("This shipment is finished.") : Optional.empty())
                .beforeArchive(r -> { if (!r.is("state", "DONE") && !r.is("state", "CANCELLED")) throw Problem.conflict("Finish or cancel the shipment first."); })
                .action(new Action("ship", "It is on the way", EDIT, false, r -> r.is("state", "PLANNED"), r -> step(r, "SHIPPED", "shippedOn", "on the way")))
                .action(new Action("arrive", "It arrived", EDIT, false, r -> r.is("state", "SHIPPED"), r -> step(r, "ARRIVED", "arrivedOn", "arrived")))
                .action(new Action("clear", "It is through customs", EDIT, false, r -> r.is("state", "ARRIVED"), this::clear))
                .action(new Action("costs", "Add the costs to the goods", EDIT, true, r -> r.is("state", "CLEARED") && r.get("costDocumentId") == null && goods.getIfAvailable() != null, this::addCosts))
                .action(new Action("finish", "Finish", EDIT, true, r -> r.is("state", "CLEARED"), r -> set(r, Map.of("state", "DONE"), "finished")))
                .action(new Action("cancel", "Cancel the shipment", EDIT, true, r -> r.is("state", "PLANNED"), r -> set(r, Map.of("state", "CANCELLED"), "cancelled")));
    }

    @Bean NumberSeries purchaseShipmentNumbers() { return new NumberSeries("IMP", "Import shipments"); }

    private void set(Rec r, Map<String, Object> values, String happened) { records.getObject().set(SHIPMENT, r.id(), values, happened); }

    // Writing it down

    private void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("IMP", companies.get().today()));
            d.set("state", "PLANNED");
            if (d.lines("papers").isEmpty()) d.set("papers", usual(d.text("way")));
        }
        var orders = d.lines("orders");
        if (orders.isEmpty()) d.problem("orders", "Add the purchase orders that are in it.");
        var seen = new HashSet<Object>();
        var value = BigDecimal.ZERO;
        for (int i = 0; i < orders.size(); i++) {
            var id = orders.get(i).get("orderId");
            var order = db.fetchOne("SELECT net, state FROM purchasing.purchase_order WHERE id = ?::uuid", id);
            if (!seen.add(id)) d.problem("orders." + i + ".orderId", "This order is on the list twice.");
            else if (order != null && !List.of("ORDERED", "DONE").contains(order.get(1, String.class))) d.problem("orders." + i + ".orderId", "Place this order first.");
            if (order != null) value = value.add(order.get(0, BigDecimal.class));
        }
        notBefore(d, "expectedOn", "shippedOn", "It cannot be here before it was shipped.");
        notBefore(d, "arrivedOn", "shippedOn", "It cannot arrive before it was shipped.");
        notBefore(d, "clearedOn", "arrivedOn", "Customs comes after it arrived.");
        notBefore(d, "creditEndsOn", "shipBy", "A letter of credit ends after the last day to ship.");
        if (d.get("creditNumber") == null && (d.get("creditAmount") != null || d.get("shipBy") != null || d.get("creditEndsOn") != null)) d.problem("creditNumber", "Enter the number of the letter of credit.");
        if (d.number("creditAmount") != null && d.number("creditAmount").signum() <= 0) d.problem("creditAmount", "Enter an amount above zero.");
        if (d.get("creditNumber") != null) d.setIfEmpty("papersDays", PAPER_DAYS);
        if (d.get("papersDays") instanceof Number n && (n.intValue() < 1 || n.intValue() > 365)) d.problem("papersDays", "Use 1 to 365 days.");
        if (d.text("creditCurrency") != null) {
            var currency = d.text("creditCurrency").strip().toUpperCase(java.util.Locale.ROOT);
            if (!currency.matches("[A-Z]{3}")) d.problem("creditCurrency", "Use the three letters of the currency, such as USD.");
            d.set("creditCurrency", currency);
        }
        var total = BigDecimal.ZERO;
        for (var c : d.lines("costs")) total = total.add(cost(c));
        d.set("goodsValue", value);
        d.set("total", total);
        d.set("share", value.signum() == 0 ? null : total.multiply(BigDecimal.valueOf(100)).divide(value, 1, RoundingMode.HALF_UP));
    }

    private static void notBefore(Draft d, String later, String first, String why) {
        if (d.date(later) != null && d.date(first) != null && d.date(later).isBefore(d.date(first))) d.problem(later, why);
    }

    /** The real cost once it is known, until then the expected one. */
    private static BigDecimal cost(Map<String, Object> line) {
        return line.get("amount") instanceof BigDecimal a ? a : line.get("planned") instanceof BigDecimal p ? p : BigDecimal.ZERO;
    }

    private static List<Map<String, Object>> usual(String way) {
        var transport = "SEA".equals(way) ? "Bill of lading" : "AIR".equals(way) ? "Air waybill" : "Waybill";
        var list = new ArrayList<Map<String, Object>>();
        for (var name : List.of("Commercial invoice", "Packing list", transport, "Certificate of origin")) list.add(new HashMap<>(Map.of("name", name)));
        return list;
    }

    /** Who waits for the goods sees the day of the ship on the order. */
    private void saved(Rec r) {
        if (r.date("expectedOn") == null || !List.of("PLANNED", "SHIPPED").contains(r.text("state"))) return;
        for (var line : r.lines("orders")) {
            var order = (UUID) line.get("orderId");
            if (db.fetchOne("SELECT 1 FROM purchasing.purchase_order WHERE id = ?::uuid AND state = 'ORDERED' AND expected_on IS DISTINCT FROM ?::date LIMIT 1", order, r.date("expectedOn")) == null) continue;
            records.getObject().set(ORDER, order, Map.of("expectedOn", r.date("expectedOn")), "expected with shipment " + r.text("number"));
            var stock = goods.getIfAvailable();
            if (stock != null) receipts(order, "WAITING").forEach(id -> stock.expect(id, r.date("expectedOn")));
        }
    }

    private List<UUID> receipts(UUID order, String state) {
        return links.getObject().ofOrder(order).stream().filter(l -> l.way().equals(OrderLinks.MOVED) && l.state().equals(state) && !l.type().equals(com.modulyard.purchasing.Purchasing.SERVICE_RECEIPT)).map(OrderLinks.Link::document).distinct().toList();
    }

    // Its way

    private void step(Rec r, String state, String day, String happened) {
        var values = new HashMap<String, Object>(Map.of("state", state));
        if (r.date(day) == null) values.put(day, companies.get().today());
        set(r, values, happened);
    }

    private void clear(Rec r) {
        if (r.text("declarationNumber") == null) throw Problem.conflict("Enter the number of the customs declaration first.");
        step(r, "CLEARED", "clearedOn", "through customs");
    }

    private void addCosts(Rec r) {
        if (r.number("total").signum() <= 0) throw Problem.conflict("Enter the costs of bringing it in first.");
        var open = r.lines("costs").stream().filter(c -> c.get("amount") == null).count();
        if (open > 0) throw Problem.conflict("Enter the real amount of every cost first. " + open + " still " + (open == 1 ? "has" : "have") + " only an expected one.");
        var came = r.lines("orders").stream().flatMap(l -> receipts((UUID) l.get("orderId"), "DONE").stream()).distinct().toList();
        if (came.isEmpty()) throw Problem.conflict("Receive the goods in the stock first.");
        var titles = Map.of("FREIGHT", "Freight", "INSURANCE", "Insurance", "DUTY", "Duty", "CLEARING", "Customs agent", "PORT", "Port and storage", "INLAND", "Transport inland", "BANK", "Bank and letter of credit", "OTHER", "Other");
        var costs = r.lines("costs").stream().filter(c -> ((BigDecimal) c.get("amount")).signum() != 0)
                .map(c -> new Goods.ExtraCost(titles.get(c.get("kind")) + (c.get("text") == null ? "" : ", " + c.get("text")), (BigDecimal) c.get("amount"))).toList();
        var made = goods.getObject().addCosts(came, r.date("arrivedOn") == null ? LocalDate.MIN : r.date("arrivedOn"), costs, "Import shipment " + r.text("number"));
        if (made == null) throw Problem.conflict("None of these goods came in after the shipment arrived.");
        set(r, Map.of("costDocumentId", made.toString()), "costs added to the goods");
    }

    // Dates that must not be missed

    record Warning(String text, LocalDate on, boolean late) {}

    private static final String DATES = """
            SELECT s.id, s.number, x.what, x.day FROM purchasing.shipment s CROSS JOIN LATERAL (VALUES
                ('Ship not later than', CASE WHEN s.state = 'PLANNED' THEN s.ship_by END, 14),
                ('Expected to arrive', CASE WHEN s.state = 'SHIPPED' THEN s.expected_on END, 0),
                ('Hand in the papers at the bank', CASE WHEN s.state IN ('SHIPPED', 'ARRIVED') AND s.credit_number IS NOT NULL AND EXISTS (SELECT 1 FROM purchasing.shipment_paper p WHERE p.parent_id = s.id AND p.got_on IS NULL)
                                                        THEN least(s.shipped_on + s.papers_days, s.credit_ends_on) END, 7),
                ('Letter of credit ends', CASE WHEN s.state IN ('PLANNED', 'SHIPPED') THEN s.credit_ends_on END, 14),
                ('Free storage at the port ends', CASE WHEN s.state IN ('SHIPPED', 'ARRIVED') THEN s.free_until END, 3)) x(what, day, ahead)
             WHERE s.archived_at IS NULL AND x.day IS NOT NULL AND x.day <= ?::date + x.ahead""";

    static Watch datesWatch(DSLContext db) {
        return new Watch("purchasing.shipments", "Dates of import shipments", Watch.Kind.LATE, "A date is near or has passed. A missed one can cost the letter of credit or storage at the port.", SHIPMENT + ".view",
                day -> Watch.rows(db, SHIPMENT, "SELECT q.number || ': ' || q.what || ' ' || q.day, q.id FROM (" + DATES + ") q ORDER BY q.day, q.id, q.what", day));
    }

    record View(List<Warning> warnings, int papersHere, int papers, BigDecimal planned, BigDecimal real, int received, int orders) {}

    @RestController
    static class Web {

        private final DSLContext db;
        private final Records records;
        private final Company.Current companies;

        Web(DSLContext db, Records records, Company.Current companies) {
            this.db = db;
            this.records = records;
            this.companies = companies;
        }

        @GetMapping("/api/purchasing/shipments/{id}")
        @Transactional(readOnly = true)
        public View view(@PathVariable UUID id) {
            Actor.current().require(SHIPMENT + ".view");
            var r = records.get(SHIPMENT, id);
            var today = companies.get().today();
            var warnings = db.fetch(DATES + " AND s.id = ?::uuid ORDER BY x.day, x.what", today, id).map(w -> new Warning(w.get(2, String.class), w.get(3, LocalDate.class), w.get(3, LocalDate.class).isBefore(today)));
            var papers = r.lines("papers");
            var come = db.fetchSingle("""
                    SELECT count(*) FILTER (WHERE NOT EXISTS (SELECT 1 FROM purchasing.purchase_order_line l WHERE l.parent_id = o.order_id AND l.quantity > coalesce(l.received, 0)))::int, count(*)::int
                      FROM purchasing.shipment_order o WHERE o.parent_id = ?::uuid""", id);
            return new View(warnings, (int) papers.stream().filter(p -> p.get("gotOn") != null).count(), papers.size(), sum(r, "planned"), sum(r, "amount"), come.get(0, Integer.class), come.get(1, Integer.class));
        }

        private static BigDecimal sum(Rec r, String field) { return r.lines("costs").stream().map(c -> (BigDecimal) c.get(field)).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add); }
    }

    @Bean
    Report purchaseShipmentReport() {
        return new Report("purchasing.shipments", "Goods on the way from abroad", "Every import shipment that is not finished, with what bringing it in adds to the cost.", PurchasingTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Shipment"), text("Suppliers"), text("Where it is"), text("From"), date("Expected"), money("Goods"), money("Costs"), number("Costs %"));
            var goodsSum = BigDecimal.ZERO;
            var costSum = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT s.id, s.number, (SELECT string_agg(DISTINCT c.name, ', ') FROM purchasing.shipment_order l JOIN purchasing.purchase_order o ON o.id = l.order_id JOIN contacts.contact c ON c.id = o.contact_id WHERE l.parent_id = s.id),
                           CASE s.state WHEN 'PLANNED' THEN 'Planned' WHEN 'SHIPPED' THEN 'On the way' WHEN 'ARRIVED' THEN 'Arrived' ELSE 'Through customs' END, s.from_place, s.expected_on, s.goods_value, s.total, s.share
                      FROM purchasing.shipment s WHERE s.archived_at IS NULL AND s.state IN ('PLANNED', 'SHIPPED', 'ARRIVED', 'CLEARED') ORDER BY s.expected_on NULLS LAST, s.number""")) {
                sheet.row(0, "/r/" + SHIPMENT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
                goodsSum = goodsSum.add(r.get(6, BigDecimal.class));
                costSum = costSum.add(r.get(7, BigDecimal.class));
            }
            return sheet.total("Total", null, null, null, null, goodsSum, costSum, null).done();
        });
    }
}
