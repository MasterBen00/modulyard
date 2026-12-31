package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.*;

import com.modulyard.accounting.Ledger;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Last month of an invented business, so every report has something to show. */
@Component
class SampleAccounting implements SampleData.Part {

    private final Records records;
    private final Ledger ledger;
    private final Setup setup;
    private final DSLContext db;
    private final Company.Current companies;

    SampleAccounting(Records records, Ledger ledger, Setup setup, DSLContext db, Company.Current companies) {
        this.records = records;
        this.ledger = ledger;
        this.setup = setup;
        this.db = db;
        this.companies = companies;
    }

    @Override public int order() { return 30; }

    private UUID contact(String name) {
        return db.fetchSingle("SELECT id FROM contacts.contact WHERE name = ? LIMIT 1", name).get(0, UUID.class);
    }

    private UUID account(String code) {
        return db.fetchSingle("SELECT id FROM accounting.account WHERE code = ?", code).get(0, UUID.class);
    }

    private UUID item(String code) {
        return db.fetchSingle("SELECT id FROM catalogue.item WHERE code = ?", code).get(0, UUID.class);
    }

    private UUID post(String type, Map<String, Object> values) {
        var id = records.create(type, values);
        records.act(type, id, "post");
        return id;
    }

    @Override
    public void load(String company) {
        // Someone may already have started their own books here.
        if (db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        setup.setUp(Charts.ALL.get(wholesale ? 1 : 0));
        var first = companies.get().today().withDayOfMonth(1).minusMonths(1);
        var buyer = contact(wholesale ? "Karim Traders" : "Oak and Ash Cafe");
        var other = contact(wholesale ? "Meghna Stores" : "Northside Gym");
        var supplier = contact(wholesale ? "Padma Packaging" : "Paperworks Printing");
        var goods = item(wholesale ? "BIS-100" : "DESIGN");
        var more = item(wholesale ? "JUI-250" : "POSTER-A2");
        var scale = BigDecimal.valueOf(wholesale ? 100 : 1);
        java.util.function.Function<Integer, BigDecimal> m = amount -> scale.multiply(BigDecimal.valueOf(amount));
        var tax = wholesale ? db.fetchSingle("SELECT id FROM catalogue.tax_group WHERE name = 'VAT 15%'").get(0, UUID.class) : null;

        ledger.post(new Ledger.Posting(first, "OPENING", "Opening balances", null, List.of(Ledger.Line.of(account("1020"), m.apply(5000)), Ledger.Line.of(account("1000"), m.apply(300)),
                Ledger.Line.of(account("1500"), m.apply(1200)), Ledger.Line.of(ledger.account("RECEIVABLE"), m.apply(400)).contact(other, first.minusDays(50)).about("Old invoice", null),
                Ledger.Line.of(account("3000"), m.apply(6900).negate())), List.of()));

        var bill = post(BILL, Map.of("contactId", supplier, "date", first.plusDays(1), "reference", "S-1041", "lines", List.of(line(goods, wholesale ? 2000 : 10, wholesale ? 18 : 35, tax), line(more, wholesale ? 1500 : 60, wholesale ? 21 : 7, tax))));
        var one = post(INVOICE, Map.of("contactId", buyer, "date", first.plusDays(4), "lines", List.of(line(goods, wholesale ? 1200 : 24, wholesale ? 25 : 60, tax), line(more, wholesale ? 600 : 40, wholesale ? 30 : 18, tax))));
        var two = post(INVOICE, Map.of("contactId", other, "date", first.plusDays(9), "lines", List.of(line(goods, wholesale ? 500 : 12, wholesale ? 25 : 60, tax))));
        post(RECEIPT, new LinkedHashMap<>(Map.of("contactId", buyer, "date", first.plusDays(14), "accountId", account("1020"), "method", "BANK", "reference", "TRX 88120", "lines", List.of(new LinkedHashMap<>(Map.of("documentId", one))))));
        post(RECEIPT, new LinkedHashMap<>(Map.of("contactId", other, "date", first.plusDays(16), "accountId", account("1000"), "method", "CASH", "amount", m.apply(50), "lines", List.of(new LinkedHashMap<>(Map.of("documentId", two, "amount", m.apply(50)))))));
        post(SUPPLIER_PAYMENT, new LinkedHashMap<>(Map.of("contactId", supplier, "date", first.plusDays(18), "accountId", account("1020"), "method", "BANK", "lines", List.of(new LinkedHashMap<>(Map.of("documentId", bill))))));
        cash(first.plusDays(5), "6100", "Shop rent", m.apply(80), "1020");
        cash(first.plusDays(20), "6200", "Electricity bill", m.apply(12), "1000");
        cash(first.plusDays(25), "6000", "Salaries", m.apply(150), "1020");
        post(TRANSFER, Map.of("date", first.plusDays(22), "fromId", account("1020"), "toId", account("1010"), "amount", m.apply(20)));
        records.create(INVOICE, Map.of("contactId", buyer, "lines", List.of(line(more, wholesale ? 240 : 5, wholesale ? 30 : 18, tax))));

        var in = db.fetchSingle("SELECT total FROM accounting.invoice WHERE id = ?::uuid", one).get(0, BigDecimal.class);
        bank(first.plusDays(5), "RENT PAYMENT", m.apply(80).negate());
        bank(first.plusDays(15), "TRANSFER IN TRX 88120", in);
        bank(first.plusDays(27), "MONTHLY ACCOUNT FEE", m.apply(1).negate());
    }

    private static Map<String, Object> line(UUID item, int quantity, int price, UUID tax) {
        var line = new LinkedHashMap<String, Object>(Map.of("itemId", item, "quantity", quantity, "price", price));
        line.put("taxGroupId", tax);
        return line;
    }

    private void cash(java.time.LocalDate date, String code, String text, BigDecimal amount, String bank) {
        post(CASH_ENTRY, Map.of("direction", "SPENT", "date", date, "bankId", account(bank), "accountId", account(code), "description", text, "amount", amount));
    }

    private void bank(java.time.LocalDate date, String text, BigDecimal amount) {
        db.execute("INSERT INTO accounting.bank_line (company_id, account_id, date, description, amount, repeat) VALUES (?::uuid, ?::uuid, ?::date, ?, ?, 1)", Actor.current().requireCompany(), account("1020"), date, text, amount);
    }
}
