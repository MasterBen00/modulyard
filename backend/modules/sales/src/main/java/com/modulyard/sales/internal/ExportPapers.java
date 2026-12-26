package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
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
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Commercial invoices and packing lists for goods that cross a border. The terms are the eleven of Incoterms 2020, of the International Chamber of Commerce. */
@Configuration
class ExportPapers {

    private static final List<String> BY_SHIP = List.of("FAS", "FOB", "CFR", "CIF");
    private static final String OPEN = "To fill in";
    private static final BigDecimal CUBIC_CM = BigDecimal.valueOf(1_000_000);

    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;

    ExportPapers(ObjectProvider<Records> records, Company.Current companies, Numbers numbers) {
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
    }

    @Bean static NumberSeries exportInvoiceNumbers() { return new NumberSeries("EXP", "Commercial invoices for export"); }
    @Bean static NumberSeries packingListNumbers() { return new NumberSeries("PCK", "Packing lists"); }

    @Bean
    static PersonalData exportPersonalData() {
        return new PersonalData(PersonalData.Place.of("Commercial invoices for export", "sales.export_invoice"), PersonalData.Place.of("Packing lists", "sales.packing_list"));
    }

    @Bean
    RecordType salesExportInvoice() {
        return finish(new RecordType(EXPORT_INVOICE, "Export invoice", "Export invoices", "sales.export_invoice", "number", number(), order(), customer(), state(), date(), address(),
                Field.text("country", "Country it goes to").asRequired(),
                Field.choice("terms", "Terms of delivery (Incoterms 2020)", "EXW", "EXW, collected at our door", "FCA", "FCA, handed to the carrier", "CPT", "CPT, carriage paid to", "CIP", "CIP, carriage and insurance paid to", "DAP", "DAP, delivered at a place", "DPU", "DPU, delivered and unloaded", "DDP", "DDP, delivered with duty paid",
                        "FAS", "FAS, next to the ship", "FOB", "FOB, on board the ship", "CFR", "CFR, cost and freight", "CIF", "CIF, cost, insurance and freight").asRequired().startingWith("FCA"), Field.text("termsPlace", "Named place or port").asRequired(),
                Field.choice("transport", "Goes by", "SEA", "Sea", "AIR", "Air", "ROAD", "Road", "RAIL", "Rail", "POST", "Post or courier").asRequired().startingWith("SEA"), Field.text("leavesFrom", "Leaves from").hiddenInList(), Field.text("arrivesAt", "Arrives at").hiddenInList(), Field.text("creditLetter", "Letter of credit number").hiddenInList(),
                Field.lines("lines", "Goods", "sales.export_invoice_line", Field.text("description", "Description").asRequired(), Field.text("customsCode", "Customs code (HS)"), Field.text("origin", "Made in"), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired().startingWith("1"), Field.of("price", "Price", Kind.MONEY).asRequired(), Field.of("amount", "Amount", Kind.MONEY).asReadOnly()),
                money("goods", "Goods").asReadOnly(), money("freight", "Freight").startingWith("0"), money("insurance", "Insurance").startingWith("0"), Field.of("total", "Total", Kind.MONEY).asReadOnly(),
                Field.of("declaration", "Declaration on the paper", Kind.LONG_TEXT).startingWith("We declare that this invoice shows the true price of the goods and that all details are correct.").hiddenInList())
                .beforeSave(this::checkInvoice).printed(r -> "Commercial invoice", r -> r.text("declaration"), "state", "declaration"));
    }

    @Bean
    RecordType salesPackingList() {
        return finish(new RecordType(PACKING_LIST, "Packing list", "Packing lists", "sales.packing_list", "number", number(), order(), customer(), state(), date(), address(), Field.of("marks", "Marks and numbers on the packages", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("lines", "Packages", "sales.packing_list_line", Field.of("pieces", "Packages", Kind.WHOLE_NUMBER).asRequired().startingWith("1"), Field.choice("kind", "Kind", "BOX", "Box", "CRATE", "Crate", "PALLET", "Pallet", "BAG", "Bag", "ROLL", "Roll", "DRUM", "Drum", "OTHER", "Other").asRequired().startingWith("BOX"),
                        Field.text("contents", "What is inside").asRequired(), decimal("net", "Net kg each").asRequired(), decimal("gross", "Gross kg each").asRequired(), decimal("length", "Length, cm"), decimal("width", "Width, cm"), decimal("height", "Height, cm")),
                Field.of("pieces", "Packages", Kind.WHOLE_NUMBER).asReadOnly(), decimal("net", "Net weight, kg").asReadOnly().hiddenInList(), decimal("gross", "Gross weight, kg").asReadOnly(), decimal("volume", "Volume, m³").asReadOnly(), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(this::checkList).printed(r -> "Packing list", r -> null, "state", "note"));
    }

    private static Field decimal(String key, String title) { return Field.of(key, title, Kind.DECIMAL); }
    private static Field money(String key, String title) { return Field.of(key, title, Kind.MONEY).hiddenInList(); }
    private static Field number() { return Field.text("number", "Number").asReadOnly().searchable(); }
    private static Field order() { return Field.link("orderId", "Sales order", ORDER); }
    private static Field customer() { return Field.link("contactId", "Buyer", Contacts.CONTACT).asRequired(); }
    private static Field state() { return Field.choice("state", "State", "DRAFT", "Draft", "DONE", "Ready to send").asReadOnly(); }
    private static Field date() { return Field.of("date", "Date", Kind.DATE).asRequired().startingWith("TODAY"); }
    private static Field address() { return Field.of("address", "Address", Kind.LONG_TEXT).hiddenInList(); }

    private RecordType finish(RecordType type) {
        return type.sortedBy("-date").lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This paper is ready. Open it again to change it."))
                .action(new Action("finish", "It is ready", type.key() + ".edit", false, r -> r.is("state", "DRAFT"), r -> {
                    if (r.lines("lines").isEmpty()) throw Problem.conflict("This paper is still empty.");
                    if (type.key().equals(EXPORT_INVOICE) && (OPEN.equals(r.text("country")) || OPEN.equals(r.text("termsPlace")))) throw Problem.conflict("Enter the country and the place of the terms first.");
                    if (type.key().equals(PACKING_LIST) && r.number("gross").signum() == 0) throw Problem.conflict("Enter the weights first.");
                    records.getObject().set(type.key(), r.id(), Map.of("state", "DONE"), "ready");
                }))
                .action(new Action("again", "Open again", type.key() + ".edit", true, r -> r.is("state", "DONE"), r -> records.getObject().set(type.key(), r.id(), Map.of("state", "DRAFT"), "opened again")));
    }

    private void start(Draft d, String series) {
        if (!d.isNew()) return;
        d.set("state", "DRAFT");
        if (d.problems().isEmpty()) d.set("number", numbers.next(series, companies.get().today()));
    }

    private void checkInvoice(Draft d) {
        int decimals = Company.decimals(companies.get().currencyCode());
        if (d.text("terms") != null && BY_SHIP.contains(d.text("terms")) && d.text("transport") != null && !d.text("transport").equals("SEA")) d.problem("terms", "These terms are only for goods that go by ship.");
        var goods = BigDecimal.ZERO;
        for (int i = 0; i < d.lines("lines").size(); i++) {
            var line = d.lines("lines").get(i);
            if (line.get("customsCode") instanceof String code) {
                var digits = code.replaceAll("[ .]", "");
                if (!digits.matches("[0-9]{6,12}")) d.problem("lines." + i + ".customsCode", "A customs code has 6 to 12 digits.");
                else line.put("customsCode", digits);
            }
            if (!(line.get("quantity") instanceof BigDecimal quantity) || !(line.get("price") instanceof BigDecimal price)) continue;
            if (quantity.signum() <= 0) d.problem("lines." + i + ".quantity", "Enter more than 0.");
            if (price.signum() < 0) d.problem("lines." + i + ".price", "This cannot be below zero.");
            var amount = quantity.multiply(price).setScale(decimals, RoundingMode.HALF_UP);
            line.put("amount", amount);
            goods = goods.add(amount);
        }
        for (var key : List.of("freight", "insurance")) {
            d.setIfEmpty(key, BigDecimal.ZERO);
            if (d.number(key) != null && d.number(key).signum() < 0) d.problem(key, "This cannot be below zero.");
        }
        if (d.number("freight") == null || d.number("insurance") == null) return;
        d.set("goods", goods);
        d.set("total", goods.add(d.number("freight")).add(d.number("insurance")));
        start(d, "EXP");
    }

    private void checkList(Draft d) {
        int pieces = 0;
        BigDecimal net = BigDecimal.ZERO, gross = BigDecimal.ZERO, volume = BigDecimal.ZERO;
        for (int i = 0; i < d.lines("lines").size(); i++) {
            var line = d.lines("lines").get(i);
            for (var key : List.of("length", "width", "height")) if (line.get(key) instanceof BigDecimal size && size.signum() <= 0) d.problem("lines." + i + "." + key, "Enter more than 0.");
            if (!(line.get("pieces") instanceof Integer count) || !(line.get("net") instanceof BigDecimal own) || !(line.get("gross") instanceof BigDecimal all)) continue;
            if (count <= 0 || count > 1_000_000) { d.problem("lines." + i + ".pieces", "Enter 1 to 1,000,000."); continue; }
            if (own.signum() < 0) d.problem("lines." + i + ".net", "This cannot be below zero.");
            if (all.compareTo(own) < 0) d.problem("lines." + i + ".gross", "With the packing it weighs at least as much as without.");
            var times = BigDecimal.valueOf(count);
            pieces = Math.addExact(pieces, count);
            net = net.add(own.multiply(times));
            gross = gross.add(all.multiply(times));
            if (line.get("length") instanceof BigDecimal l && line.get("width") instanceof BigDecimal w && line.get("height") instanceof BigDecimal h) volume = volume.add(l.multiply(w).multiply(h).multiply(times).divide(CUBIC_CM, 6, RoundingMode.HALF_UP));
        }
        d.set("pieces", pieces);
        d.set("net", net);
        d.set("gross", gross);
        d.set("volume", volume.setScale(3, RoundingMode.HALF_UP));
        start(d, "PCK");
    }

    /** Both papers with what the order says. The rest is filled in by hand, as an order knows no weights or customs codes. */
    void start(Rec order) {
        var goods = new ArrayList<Map<String, Object>>();
        var packages = new ArrayList<Map<String, Object>>();
        for (var line : order.lines("lines")) {
            if (!(line.get("quantity") instanceof BigDecimal quantity) || quantity.signum() <= 0) continue;
            var what = line.get("description") == null ? "Goods" : line.get("description").toString();
            var price = line.get("price") instanceof BigDecimal p ? p : BigDecimal.ZERO;
            if (line.get("discount") instanceof BigDecimal off) price = price.multiply(BigDecimal.valueOf(100).subtract(off)).divide(BigDecimal.valueOf(100), Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
            goods.add(new HashMap<>(Map.of("description", what, "quantity", quantity, "price", price)));
            packages.add(new HashMap<>(Map.of("pieces", 1, "kind", "BOX", "contents", quantity.stripTrailingZeros().toPlainString() + " x " + what, "net", BigDecimal.ZERO, "gross", BigDecimal.ZERO)));
        }
        if (goods.isEmpty()) throw Problem.conflict("This order has no goods.");
        create(EXPORT_INVOICE, order, goods, Map.of("country", OPEN, "terms", "FCA", "termsPlace", OPEN, "transport", "SEA", "declaration", "We declare that this invoice shows the true price of the goods and that all details are correct."));
        create(PACKING_LIST, order, packages, Map.of());
        records.getObject().set(ORDER, order.id(), Map.of(), "export papers started");
    }

    private UUID create(String type, Rec order, List<Map<String, Object>> lines, Map<String, Object> more) {
        var values = new HashMap<String, Object>(more);
        values.putAll(Map.of("orderId", order.id(), "contactId", order.link("contactId"), "date", companies.get().today(), "lines", lines));
        if (order.text("address") != null) values.put("address", order.text("address"));
        return records.getObject().create(type, values);
    }
}
