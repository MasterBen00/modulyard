package com.modulyard.sales.internal;

import com.modulyard.platform.Problem;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * Reads orders and writes invoices in the two forms that large buyers use most: UBL 2.1 (ISO/IEC 19845), an XML form, and UN/EDIFACT D.96A
 * messages ORDERS and INVOIC. Only the common part of each: many buyers have their own booklet, and small differences must be agreed with them.
 */
final class EdiFiles {

    /** @param codes what may name the item: barcode first, then our own code */
    record Line(List<String> codes, String text, BigDecimal quantity, BigDecimal price) {}
    record Order(String buyer, String number, LocalDate wantedOn, String currency, String place, List<Line> lines, String refuse) {}

    /** All amounts are before tax and in the currency of the invoice. */
    record Row(String barcode, String code, String text, BigDecimal quantity, String unit, BigDecimal net, BigDecimal percent) {}
    record Tax(BigDecimal percent, BigDecimal base, BigDecimal tax) {}
    record Invoice(String kind, String number, LocalDate date, LocalDate due, String currency, int decimals, String orderNumber, String corrects, String ourName, String ourCountry, String ourNumber, String ourTaxNumber,
            String theirName, String theirNumber, String theirTaxNumber, String zeroTax, List<Row> rows, List<Tax> taxes, BigDecimal net, BigDecimal tax, BigDecimal rounding, BigDecimal total) {}

    private static final Pattern XML_CHARSET = Pattern.compile("^\\s*<\\?xml[^>]*encoding=[\"']([A-Za-z0-9._-]+)[\"']");
    private static final int MOST_LINES = 1000;

    private EdiFiles() {}

    /** The file as text, in the letters it says it uses. */
    static String text(byte[] file) {
        var start = new String(file, 0, Math.min(file.length, 300), StandardCharsets.ISO_8859_1);
        var letters = StandardCharsets.UTF_8;
        if (start.startsWith("UNA") || start.startsWith("UNB")) letters = start.contains("UNOY") || start.contains("UNOW") ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1;
        else {
            var said = XML_CHARSET.matcher(start);
            try {
                if (said.find()) letters = Charset.forName(said.group(1));
            } catch (IllegalArgumentException unknown) {
                throw Problem.invalid("This file uses letters that we do not know.");
            }
        }
        var text = new String(file, letters);
        if (text.indexOf('\0') >= 0) throw Problem.invalid("This is not a file with orders.");
        return text.replaceFirst("^\uFEFF", "");
    }

    static List<Order> orders(String text) {
        try {
            var start = text.stripLeading();
            if (start.startsWith("UNA") || start.startsWith("UNB")) return edifact(start);
            if (start.startsWith("<")) return List.of(ubl(text));
        } catch (NumberFormatException | DateTimeParseException | IndexOutOfBoundsException e) {
            throw Problem.invalid("A number or date in this file cannot be read.");
        }
        throw Problem.invalid("This is not an order in UBL or EDIFACT.");
    }

    // UN/EDIFACT

    /** Segments, their elements, and the parts of those. */
    private static List<List<List<String>>> segments(String text) {
        char part = ':', element = '+', release = '?', end = '\'';
        int i = 0;
        if (text.startsWith("UNA")) {
            part = text.charAt(3);
            element = text.charAt(4);
            release = text.charAt(6);
            end = text.charAt(8);
            i = 9;
        }
        var all = new ArrayList<List<List<String>>>();
        List<List<String>> segment = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        var word = new StringBuilder();
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == release && release != ' ' && i + 1 < text.length()) word.append(text.charAt(++i));
            else if (c == part || c == element || c == end) {
                parts.add(word.toString());
                word.setLength(0);
                if (c == part) continue;
                segment.add(parts);
                parts = new ArrayList<>();
                if (c == end) {
                    all.add(segment);
                    segment = new ArrayList<>();
                }
            } else if (c != '\r' && c != '\n') word.append(c);
        }
        return all;
    }

    private static String at(List<List<String>> segment, int element, int part) {
        if (segment.size() <= element || segment.get(element).size() <= part) return null;
        var word = segment.get(element).get(part).strip();
        return word.isEmpty() ? null : word;
    }

    private static List<Order> edifact(String text) {
        var orders = new ArrayList<Order>();
        String sender = null, buyer = null, number = null, currency = null, place = null, refuse = null;
        LocalDate wanted = null;
        boolean inside = false, inLines = false;
        var lines = new ArrayList<Line>();
        for (var s : segments(text)) {
            switch (String.valueOf(at(s, 0, 0))) {
                case "UNB" -> sender = at(s, 2, 0);
                case "UNH" -> {
                    if (!"ORDERS".equals(at(s, 2, 0))) throw Problem.invalid("This file holds a message " + at(s, 2, 0) + ". Only orders can be read.");
                    inside = true;
                    inLines = false;
                    buyer = number = currency = place = refuse = null;
                    wanted = null;
                    lines = new ArrayList<>();
                }
                case "BGM" -> {
                    number = at(s, 2, 0);
                    var task = at(s, 3, 0);
                    if ("1".equals(task)) refuse = "The customer cancels this order. Do it by hand.";
                    else if (task != null && !"9".equals(task)) refuse = "This changes an order that came earlier. Change it by hand.";
                }
                case "DTM" -> { if (!inLines && ("2".equals(at(s, 1, 0)) || "64".equals(at(s, 1, 0)) || "63".equals(at(s, 1, 0)))) wanted = day(at(s, 1, 1)); }
                case "NAD" -> {
                    if ("BY".equals(at(s, 1, 0))) buyer = at(s, 2, 0);
                    if (!inLines && "DP".equals(at(s, 1, 0))) place = place(s);
                }
                case "CUX" -> currency = at(s, 1, 1);
                case "LIN" -> {
                    if (lines.size() >= MOST_LINES) throw Problem.invalid("An order may have up to " + MOST_LINES + " lines.");
                    inLines = true;
                    lines.add(new Line(at(s, 3, 0) == null ? List.of() : List.of(at(s, 3, 0)), null, null, null));
                }
                case "PIA" -> {
                    if (!lines.isEmpty()) for (int i = 2; i < s.size(); i++) if (at(s, i, 0) != null) {
                        var l = lines.removeLast();
                        var codes = new ArrayList<>(l.codes());
                        // SA is the seller's own number, so it goes before the numbers of others.
                        if ("SA".equals(at(s, i, 1))) codes.add(Math.min(1, codes.size()), at(s, i, 0)); else codes.add(at(s, i, 0));
                        lines.add(new Line(codes, l.text(), l.quantity(), l.price()));
                    }
                }
                case "IMD" -> {
                    if (!lines.isEmpty() && at(s, 3, 3) != null) {
                        var l = lines.removeLast();
                        lines.add(new Line(l.codes(), at(s, 3, 4) == null ? at(s, 3, 3) : at(s, 3, 3) + " " + at(s, 3, 4), l.quantity(), l.price()));
                    }
                }
                case "QTY" -> {
                    if (!lines.isEmpty() && "21".equals(at(s, 1, 0))) {
                        var l = lines.removeLast();
                        lines.add(new Line(l.codes(), l.text(), amount(at(s, 1, 1)), l.price()));
                    }
                }
                case "PRI" -> {
                    if (!lines.isEmpty() && ("AAA".equals(at(s, 1, 0)) || "AAB".equals(at(s, 1, 0)) && lines.getLast().price() == null) && at(s, 1, 1) != null) {
                        var l = lines.removeLast();
                        // The price may be for more than one piece, such as for 100.
                        var each = at(s, 1, 4) == null ? BigDecimal.ONE : amount(at(s, 1, 4));
                        lines.add(new Line(l.codes(), l.text(), l.quantity(), each.signum() <= 0 ? amount(at(s, 1, 1)) : amount(at(s, 1, 1)).divide(each, 6, RoundingMode.HALF_UP)));
                    }
                }
                case "UNT" -> {
                    if (inside) orders.add(new Order(buyer == null ? sender : buyer, number, wanted, currency, place, List.copyOf(lines), refuse));
                    inside = false;
                }
                default -> { }
            }
        }
        if (orders.isEmpty() || inside) throw Problem.invalid("This file is not complete.");
        return orders;
    }

    private static String place(List<List<String>> s) {
        var words = new ArrayList<String>();
        for (int element : new int[] {4, 5, 8, 6, 9}) if (s.size() > element) s.get(element).stream().map(String::strip).filter(w -> !w.isEmpty()).forEach(words::add);
        return words.isEmpty() ? at(s, 2, 0) == null ? null : "Place " + at(s, 2, 0) : String.join("\n", words);
    }

    private static LocalDate day(String text) { return text == null ? null : LocalDate.parse(text.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE); }
    private static BigDecimal amount(String text) {
        if (text == null || text.length() > 30) throw new NumberFormatException();
        var number = new BigDecimal(text.replace(',', '.'));
        if (Math.abs(number.scale()) > 20) throw new NumberFormatException();
        return number;
    }

    private static String safe(String text, int most) {
        if (text == null) return "";
        var short_ = text.replaceAll("\\p{Cntrl}+", " ").strip();
        return short_.substring(0, Math.min(most, short_.length())).replaceAll("([?+:'])", "?$1");
    }

    private static final Map<String, String> EDIFACT_KINDS = Map.of("NORMAL", "380", "CREDIT", "381", "DEBIT", "383");

    static String edifact(Invoice v, String reference, ZoneId zone) {
        var now = OffsetDateTime.now(zone);
        var head = new ArrayList<String>();
        var control = reference.replaceAll("[^A-Za-z0-9]", "");
        control = control.substring(Math.max(0, control.length() - 14));
        head.add("UNB+UNOY:3+" + safe(v.ourNumber(), 35) + "+" + safe(v.theirNumber(), 35) + "+" + now.format(DateTimeFormatter.ofPattern("yyMMdd:HHmm")) + "+" + control);
        var s = new ArrayList<String>();
        s.add("UNH+1+INVOIC:D:96A:UN");
        s.add("BGM+" + EDIFACT_KINDS.get(v.kind()) + "+" + safe(v.number(), 35) + "+9");
        s.add("DTM+137:" + v.date().format(DateTimeFormatter.BASIC_ISO_DATE) + ":102");
        if (v.orderNumber() != null) s.add("RFF+ON:" + safe(v.orderNumber(), 35));
        if (v.corrects() != null) s.add("RFF+IV:" + safe(v.corrects(), 35));
        s.add("NAD+SU+" + safe(v.ourNumber(), 17) + "::9++" + safe(v.ourName(), 35));
        if (v.ourTaxNumber() != null) s.add("RFF+VA:" + safe(v.ourTaxNumber(), 35));
        s.add("NAD+BY+" + safe(v.theirNumber(), 17) + "::9++" + safe(v.theirName(), 35));
        if (v.theirTaxNumber() != null) s.add("RFF+VA:" + safe(v.theirTaxNumber(), 35));
        s.add("CUX+2:" + v.currency() + ":4");
        if (v.due() != null) {
            s.add("PAT+3");
            s.add("DTM+13:" + v.due().format(DateTimeFormatter.BASIC_ISO_DATE) + ":102");
        }
        int i = 0;
        for (var r : v.rows()) {
            s.add("LIN+" + ++i + (r.barcode() == null ? "" : "++" + safe(r.barcode(), 35) + ":EN"));
            if (r.code() != null) s.add("PIA+1+" + safe(r.code(), 35) + ":SA");
            s.add("IMD+F++:::" + safe(r.text(), 35));
            s.add("QTY+47:" + plain(r.quantity()));
            s.add("MOA+203:" + money(r.net(), v));
            s.add("PRI+AAA:" + plain(each(r)));
            s.add("TAX+7+VAT+++:::" + plain(r.percent()) + "+" + category(r.percent(), v));
        }
        s.add("UNS+S");
        s.add("CNT+2:" + i);
        s.add("MOA+77:" + money(v.total(), v));
        s.add("MOA+79:" + money(v.net(), v));
        s.add("MOA+125:" + money(v.net(), v));
        s.add("MOA+124:" + money(v.tax(), v));
        for (var t : v.taxes()) {
            s.add("TAX+7+VAT+++:::" + plain(t.percent()) + "+" + category(t.percent(), v));
            s.add("MOA+125:" + money(t.base(), v));
            s.add("MOA+124:" + money(t.tax(), v));
        }
        s.add("UNT+" + (s.size() + 1) + "+1");
        head.addAll(s);
        head.add("UNZ+1+" + control);
        return "UNA:+.? '" + head.stream().map(x -> x + "'\r\n").collect(Collectors.joining());
    }

    private static BigDecimal each(Row r) { return r.quantity().signum() == 0 ? BigDecimal.ZERO : r.net().divide(r.quantity(), 6, RoundingMode.HALF_UP).stripTrailingZeros(); }
    private static String plain(BigDecimal n) { return n.signum() == 0 ? "0" : n.stripTrailingZeros().toPlainString(); }
    private static String money(BigDecimal n, Invoice v) { return n.setScale(v.decimals(), RoundingMode.HALF_UP).toPlainString(); }
    private static String category(BigDecimal percent, Invoice v) { return percent.signum() == 0 ? v.zeroTax() : "S"; }

    // UBL 2.1

    private static final String CAC = "urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2", CBC = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2", UBL = "urn:oasis:names:specification:ubl:schema:xsd:";

    private static Order ubl(String text) {
        Element order;
        try {
            var reader = DocumentBuilderFactory.newInstance();
            reader.setNamespaceAware(true);
            // No outside parts and no made-up words: a file could read this computer or fill its memory with them.
            reader.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            reader.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            reader.setXIncludeAware(false);
            reader.setExpandEntityReferences(false);
            var builder = reader.newDocumentBuilder();
            builder.setErrorHandler(null);
            order = builder.parse(new InputSource(new StringReader(text))).getDocumentElement();
        } catch (org.xml.sax.SAXException | java.io.IOException | javax.xml.parsers.ParserConfigurationException e) {
            throw Problem.invalid("This file is damaged, or it is not XML.");
        }
        if (!order.getLocalName().equals("Order") || !(UBL + "Order-2").equals(order.getNamespaceURI())) throw Problem.invalid("This file holds " + order.getLocalName() + ". Only orders can be read.");
        var party = one(order, "BuyerCustomerParty", "Party");
        var buyer = first(word(party, "EndpointID"), word(one(party, "PartyIdentification"), "ID"), word(one(party, "PartyLegalEntity"), "CompanyID"));
        var delivery = one(order, "Delivery");
        var wanted = first(word(one(delivery, "RequestedDeliveryPeriod"), "EndDate"), word(one(delivery, "RequestedDeliveryPeriod"), "StartDate"), word(delivery, "RequestedDeliveryDate"));
        var address = one(delivery, "DeliveryLocation", "Address");
        var place = address == null ? null : java.util.stream.Stream.of(word(address, "StreetName"), word(address, "AdditionalStreetName"), word(address, "PostalZone"), word(address, "CityName"), word(one(address, "Country"), "IdentificationCode"))
                .filter(java.util.Objects::nonNull).collect(Collectors.joining("\n"));
        var lines = new ArrayList<Line>();
        for (var l : all(order, "OrderLine")) {
            if (lines.size() >= MOST_LINES) throw Problem.invalid("An order may have up to " + MOST_LINES + " lines.");
            var line = one(l, "LineItem");
            var item = one(line, "Item");
            var price = word(one(line, "Price"), "PriceAmount");
            var base = word(one(line, "Price"), "BaseQuantity");
            var each = base == null || amount(base).signum() <= 0 ? BigDecimal.ONE : amount(base);
            lines.add(new Line(java.util.stream.Stream.of(word(one(item, "StandardItemIdentification"), "ID"), word(one(item, "SellersItemIdentification"), "ID"), word(one(item, "BuyersItemIdentification"), "ID")).filter(java.util.Objects::nonNull).toList(),
                    first(word(item, "Name"), word(item, "Description")), word(line, "Quantity") == null ? null : amount(word(line, "Quantity")), price == null ? null : amount(price).divide(each, 6, RoundingMode.HALF_UP)));
        }
        return new Order(buyer, word(order, "ID"), wanted == null ? null : LocalDate.parse(wanted.substring(0, 10)), word(order, "DocumentCurrencyCode"), place == null || place.isEmpty() ? null : place, lines, null);
    }

    private static String first(String... words) {
        for (var w : words) if (w != null) return w;
        return null;
    }

    private static List<Element> all(Element in, String name) {
        var found = new ArrayList<Element>();
        if (in != null) for (Node n = in.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element e && name.equals(e.getLocalName())) found.add(e);
        return found;
    }

    private static Element one(Element in, String... path) {
        for (var name : path) in = all(in, name).stream().findFirst().orElse(null);
        return in;
    }

    private static String word(Element in, String name) {
        var e = one(in, name);
        return e == null || e.getTextContent().isBlank() ? null : e.getTextContent().strip();
    }

    /** Writes elements without repeating the names of their families. */
    private record Xml(XMLStreamWriter out, Invoice v) {
        void open(String name) throws XMLStreamException { out.writeStartElement("cac", name, CAC); }
        void close() throws XMLStreamException { out.writeEndElement(); }
        void word(String name, String text, String... marks) throws XMLStreamException {
            if (text == null || text.isBlank()) return;
            out.writeStartElement("cbc", name, CBC);
            for (int i = 0; i < marks.length; i += 2) out.writeAttribute(marks[i], marks[i + 1]);
            out.writeCharacters(text.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", " "));
            out.writeEndElement();
        }
        void sum(String name, BigDecimal n) throws XMLStreamException { word(name, money(n, v), "currencyID", v.currency()); }
        void category(String name, BigDecimal percent) throws XMLStreamException {
            open(name);
            word("ID", EdiFiles.category(percent, v));
            word("Percent", plain(percent));
            if (percent.signum() == 0 && !v.zeroTax().equals("Z") && name.equals("TaxCategory")) word("TaxExemptionReason", v.zeroTax().equals("E") ? "Exempt from tax" : "Not subject to tax");
            scheme();
            close();
        }
        void scheme() throws XMLStreamException {
            open("TaxScheme");
            word("ID", "VAT");
            close();
        }
        void party(String role, String name, String number, String taxNumber, String country) throws XMLStreamException {
            // Thirteen digits is a Global Location Number, which has the code 0088 in the ISO 6523 list.
            var marks = number.matches("\\d{13}") ? new String[] {"schemeID", "0088"} : new String[0];
            open(role);
            open("Party");
            word("EndpointID", number, marks);
            open("PartyIdentification");
            word("ID", number, marks);
            close();
            open("PartyName");
            word("Name", name);
            close();
            if (country != null) {
                open("PostalAddress");
                open("Country");
                word("IdentificationCode", country);
                close();
                close();
            }
            if (taxNumber != null) {
                open("PartyTaxScheme");
                word("CompanyID", taxNumber);
                scheme();
                close();
            }
            open("PartyLegalEntity");
            word("RegistrationName", name);
            close();
            close();
            close();
        }
    }

    static String ubl(Invoice v) {
        boolean credit = v.kind().equals("CREDIT");
        var kind = credit ? "CreditNote" : "Invoice";
        var bytes = new ByteArrayOutputStream();
        try {
            var out = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(bytes, "UTF-8");
            var x = new Xml(out, v);
            out.writeStartDocument("UTF-8", "1.0");
            out.writeStartElement("", kind, UBL + kind + "-2");
            out.writeDefaultNamespace(UBL + kind + "-2");
            out.writeNamespace("cac", CAC);
            out.writeNamespace("cbc", CBC);
            x.word("UBLVersionID", "2.1");
            x.word("ID", v.number());
            x.word("IssueDate", v.date().toString());
            if (!credit && v.due() != null) x.word("DueDate", v.due().toString());
            x.word(kind + "TypeCode", EDIFACT_KINDS.get(v.kind()));
            x.word("DocumentCurrencyCode", v.currency());
            if (v.orderNumber() != null) {
                x.open("OrderReference");
                x.word("ID", v.orderNumber());
                x.close();
            }
            if (v.corrects() != null) {
                x.open("BillingReference");
                x.open("InvoiceDocumentReference");
                x.word("ID", v.corrects());
                x.close();
                x.close();
            }
            x.party("AccountingSupplierParty", v.ourName(), v.ourNumber(), v.ourTaxNumber(), v.ourCountry());
            x.party("AccountingCustomerParty", v.theirName(), v.theirNumber(), v.theirTaxNumber(), null);
            x.open("TaxTotal");
            x.sum("TaxAmount", v.tax());
            for (var t : v.taxes()) {
                x.open("TaxSubtotal");
                x.sum("TaxableAmount", t.base());
                x.sum("TaxAmount", t.tax());
                x.category("TaxCategory", t.percent());
                x.close();
            }
            x.close();
            x.open("LegalMonetaryTotal");
            x.sum("LineExtensionAmount", v.net());
            x.sum("TaxExclusiveAmount", v.net());
            x.sum("TaxInclusiveAmount", v.net().add(v.tax()));
            if (v.rounding().signum() != 0) x.sum("PayableRoundingAmount", v.rounding());
            x.sum("PayableAmount", v.total());
            x.close();
            int i = 0;
            for (var r : v.rows()) {
                x.open(kind + "Line");
                x.word("ID", String.valueOf(++i));
                x.word(credit ? "CreditedQuantity" : "InvoicedQuantity", plain(r.quantity()), "unitCode", r.unit());
                x.sum("LineExtensionAmount", r.net());
                x.open("Item");
                x.word("Name", r.text());
                if (r.code() != null) {
                    x.open("SellersItemIdentification");
                    x.word("ID", r.code());
                    x.close();
                }
                if (r.barcode() != null) {
                    x.open("StandardItemIdentification");
                    if (r.barcode().matches("\\d{8}|\\d{12,14}")) x.word("ID", r.barcode(), "schemeID", "0160"); else x.word("ID", r.barcode());
                    x.close();
                }
                x.category("ClassifiedTaxCategory", r.percent());
                x.close();
                x.open("Price");
                x.word("PriceAmount", plain(each(r)), "currencyID", v.currency());
                x.close();
                x.close();
            }
            out.writeEndElement();
            out.writeEndDocument();
            out.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
