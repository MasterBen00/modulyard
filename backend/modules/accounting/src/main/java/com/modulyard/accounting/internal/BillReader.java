package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Assistant;
import com.modulyard.platform.Company;
import com.modulyard.platform.PaperText;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

/** Reads a supplier's bill from a PDF or a photo. It saves nothing: a person looks at it and makes a draft of it, and posts that later. */
@RestController
@RequestMapping("/api/accounting/bill-reader")
class BillReader {

    private static final int LETTERS = 30_000, PAGES = 10, LINES = 200;

    record Choice(UUID id, String name) {}
    record Line(String description, BigDecimal quantity, BigDecimal price, BigDecimal taxPercent, UUID taxGroupId, String taxGroup) {}
    /**
     * @param supplier the contact it fits, or null; {@code supplierName} is what the paper says
     * @param account where this supplier's lines went most often
     * @param currency only when it is not the company's own
     * @param off how far the lines are from the total on the paper; null when they fit or no total was found
     */
    record Found(Choice supplier, String supplierName, String taxNumber, String email, String reference, LocalDate date, LocalDate dueOn, String currency, boolean taxIncluded, Choice account, List<Line> lines, BigDecimal total, BigDecimal off) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final PaperText papers;
    private final Assistant assistant;
    private final Company.Current companies;

    BillReader(DSLContext db, TransactionTemplate transaction, Records records, PaperText papers, Assistant assistant, Company.Current companies) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.papers = papers;
        this.assistant = assistant;
        this.companies = companies;
    }

    @GetMapping
    Map<String, Boolean> ready() {
        Actor.current().require(Accounting.BILL + ".create");
        return Map.of("ready", assistant.ready());
    }

    @PostMapping
    Found read(@RequestParam("file") MultipartFile file) throws IOException {
        Actor.current().require(Accounting.BILL + ".create");
        if (!assistant.ready()) throw Problem.conflict("Connect an AI service first. It finds the supplier, the dates and the lines in the words of a bill.");
        var company = transaction.execute(s -> companies.get());
        var text = papers.read(file.getBytes(), PAGES);
        if (text.length() < 10) throw Problem.invalidField("file", "No words were found in this file.");
        var paper = assistant.draft("You copy a supplier's bill into a form. The bill is addressed to " + company.name() + ", which is therefore never the supplier. Copy what the paper says and guess nothing: leave a text empty and a number out when it is not there. "
                + "The words may come from a photo, so correct obvious reading mistakes only where the sums prove them. The company is in country " + company.countryCode() + "; read dates in that country's order when they are unclear.",
                text.substring(0, Math.min(LETTERS, text.length())), shape());
        return transaction.execute(s -> match(paper, company));
    }

    private static Assistant.Shape shape() {
        var text = Map.<String, Object>of("type", "string");
        var number = Map.<String, Object>of("type", "number");
        var line = Map.<String, Object>of("type", "object", "additionalProperties", false, "required", List.of("description", "amount"), "properties", Map.of("description", text, "quantity", number, "price", Map.of("type", "number", "description", "For one"),
                "amount", Map.of("type", "number", "description", "Of the whole line, after its discount, below zero for a deduction"), "taxPercent", number));
        var values = new LinkedHashMap<String, Object>();
        values.put("supplier", text);
        values.put("taxNumber", Map.of("type", "string", "description", "The supplier's own"));
        values.put("email", Map.of("type", "string", "description", "The supplier's own"));
        values.put("number", Map.of("type", "string", "description", "The bill's number"));
        values.put("date", Map.of("type", "string", "description", "YYYY-MM-DD"));
        values.put("dueOn", Map.of("type", "string", "description", "YYYY-MM-DD"));
        values.put("currency", Map.of("type", "string", "description", "Three letters"));
        values.put("pricesIncludeTax", Map.of("type", "boolean", "description", "Whether the amounts of the lines have the tax in them"));
        values.put("lines", Map.of("type", "array", "items", line, "description", "All lines, with delivery and other charges, without subtotals, tax and total"));
        values.put("total", Map.of("type", "number", "description", "With tax, before anything already paid"));
        return new Assistant.Shape("fill_bill", "Fills in the form.", values, List.of("supplier", "number", "date", "pricesIncludeTax", "lines"));
    }

    private Found match(JsonNode paper, Company company) {
        var date = date(paper, "date");
        var name = text(paper, "supplier", 200);
        var taxNumber = text(paper, "taxNumber", 60);
        var email = text(paper, "email", 200);
        var supplier = supplier(name, taxNumber, email);
        var currency = text(paper, "currency", 3);
        currency = currency == null || !currency.matches("[A-Z]{3}") || currency.equals(company.currencyCode()) ? null : currency;
        var on = date == null ? company.today() : date;
        var account = supplier == null ? null : db.resultQuery("""
                SELECT a.id, a.code || ' ' || a.name FROM accounting.bill b JOIN accounting.bill_line l ON l.parent_id = b.id JOIN accounting.account a ON a.id = l.account_id
                 WHERE b.contact_id = ?::uuid AND b.archived_at IS NULL AND a.archived_at IS NULL GROUP BY a.id, a.code, a.name ORDER BY count(*) DESC, max(b.date) DESC LIMIT 1""", supplier.id()).fetchOne(r -> new Choice(r.get(0, UUID.class), r.get(1, String.class)));
        var lines = new ArrayList<Line>();
        var sum = BigDecimal.ZERO;
        boolean included = paper.path("pricesIncludeTax").asBoolean(false), known = true;
        for (var l : paper.path("lines")) {
            if (lines.size() == LINES) throw Problem.conflict("This bill has more than " + LINES + " lines. Enter it by hand or bring it in from a spreadsheet.");
            var amount = number(l, "amount");
            var quantity = number(l, "quantity");
            var price = number(l, "price");
            var what = text(l, "description", 300);
            if (amount == null && price == null) continue;
            if (quantity == null || quantity.signum() <= 0) quantity = BigDecimal.ONE;
            if (price == null || price.signum() < 0 || amount != null && quantity.multiply(price).subtract(amount).abs().compareTo(new BigDecimal("0.01")) > 0) {
                // A discount or a rounded price: the amount of the line is what counts.
                price = amount;
                quantity = BigDecimal.ONE;
            }
            var percent = number(l, "taxPercent");
            var tax = percent == null ? null : taxGroup(supplier, percent, on);
            var worth = quantity.multiply(price);
            sum = sum.add(included || percent == null ? worth : worth.add(worth.multiply(percent).movePointLeft(2)));
            if (percent == null) known = false;
            lines.add(new Line(what == null ? "Line " + (lines.size() + 1) : what, quantity.stripTrailingZeros(), price, percent, tax == null ? null : tax.id(), tax == null ? null : tax.name()));
        }
        var total = number(paper, "total");
        var off = total == null ? null : sum.subtract(total).setScale(Company.decimals(currency == null ? company.currencyCode() : currency), RoundingMode.HALF_UP);
        // Each line may be rounded on its own.
        if (off != null && off.abs().compareTo(new BigDecimal("0.01").multiply(BigDecimal.valueOf(lines.size() + 1L))) <= 0) off = null;
        return new Found(supplier, name, taxNumber, email, text(paper, "number", 100), date, date(paper, "dueOn"), currency, included, account, lines, total, off);
    }

    /** By tax number first, then by email address, then by name. Two that fit are no answer. Only suppliers this person may see. */
    private Choice supplier(String name, String taxNumber, String email) {
        if (!Actor.current().can(Contacts.CONTACT + ".view")) return null;
        for (var way : new String[][] {{"regexp_replace(upper(tax_number), '[^A-Z0-9]', '', 'g') = regexp_replace(upper(?), '[^A-Z0-9]', '', 'g')", taxNumber}, {"lower(email) = lower(?)", email},
                {"regexp_replace(lower(name), '[^[:alnum:]]', '', 'g') = regexp_replace(lower(?), '[^[:alnum:]]', '', 'g')", name}}) {
            if (way[1] == null) continue;
            var found = db.fetch("SELECT id, name FROM contacts.contact WHERE supplier AND archived_at IS NULL AND " + way[0] + " LIMIT 2", way[1]);
            if (found.size() != 1) continue;
            try {
                records.get(Contacts.CONTACT, found.getFirst().get(0, UUID.class));
                return new Choice(found.getFirst().get(0, UUID.class), found.getFirst().get(1, String.class));
            } catch (Problem hidden) {
                return null;
            }
        }
        return null;
    }

    /** The one this supplier's bills used, else the only one with this percentage. */
    private Choice taxGroup(Choice supplier, BigDecimal percent, LocalDate on) {
        var found = db.resultQuery("""
                SELECT g.id, g.name, (SELECT count(*) FROM accounting.bill_line l JOIN accounting.bill b ON b.id = l.parent_id WHERE l.tax_group_id = g.id AND b.contact_id = ?::uuid) AS used
                  FROM catalogue.tax_group g WHERE g.archived_at IS NULL AND (SELECT r.percent FROM catalogue.tax_rate r WHERE r.parent_id = g.id AND r.starts_on <= ?::date ORDER BY r.starts_on DESC LIMIT 1) = ? ORDER BY used DESC, g.id LIMIT 2""",
                supplier == null ? null : supplier.id(), on, percent).fetch();
        if (found.isEmpty() || found.size() == 2 && found.get(0).get(2, Long.class) == 0) return null;
        return new Choice(found.getFirst().get(0, UUID.class), found.getFirst().get(1, String.class));
    }

    private static String text(JsonNode from, String key, int most) {
        var clean = from.path(key).asString("").replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        return clean.isEmpty() ? null : clean.length() > most ? clean.substring(0, most) : clean;
    }

    private static BigDecimal number(JsonNode from, String key) {
        var value = from.path(key);
        if (!value.isNumber()) return null;
        var number = value.decimalValue();
        return number.abs().compareTo(new BigDecimal("1000000000000")) > 0 ? null : number.setScale(Math.min(6, Math.max(0, number.scale())), RoundingMode.HALF_UP);
    }

    private static LocalDate date(JsonNode from, String key) {
        try {
            var date = LocalDate.parse(from.path(key).asString(""));
            return date.getYear() < 1990 || date.getYear() > 2200 ? null : date;
        } catch (DateTimeParseException none) {
            return null;
        }
    }
}
