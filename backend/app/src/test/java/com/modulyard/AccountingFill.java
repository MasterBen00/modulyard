package com.modulyard;

import static com.modulyard.Fill.add;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class AccountingFill implements Fill {

    private final com.modulyard.platform.internal.jobs.JobWorker worker;

    AccountingFill(com.modulyard.platform.internal.jobs.JobWorker worker) { this.worker = worker; }

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var books = new Books(owner);
        var customer = add(owner, "contacts.contact", Map.of("name", "Buyer", "kind", "PERSON", "customer", true, "email", "buyer@example.test"));
        var supplier = add(owner, "contacts.contact", Map.of("name", "Seller", "kind", "PERSON", "supplier", true));
        var bank = books.account("1020");
        var tax = books.tax("VAT 15%");
        add(owner, "accounting.cost_centre", Map.of("name", "Shop"));
        var category = add(owner, "catalogue.category", Map.of("name", "Rule category"));
        add(owner, "accounting.item_accounts", Map.of("categoryId", category, "salesAccountId", books.account("4000")));
        var invoice = books.post("accounting.invoice", Map.of("contactId", customer, "date", "2026-01-05", "dueOn", "2026-01-05", "lines", List.of(Map.of("description", "Work", "price", 100, "taxGroupId", tax))));
        books.post("accounting.receipt", Map.of("contactId", customer, "date", "2026-01-06", "accountId", bank, "amount", 40, "lines", List.of(Map.of("documentId", invoice, "amount", 40))));
        var bill = books.post("accounting.bill", Map.of("contactId", supplier, "date", "2026-01-05", "reference", "1", "lines", List.of(Map.of("description", "Paper", "price", 50))));
        books.post("accounting.supplier_payment", Map.of("contactId", supplier, "accountId", bank, "amount", 10, "lines", List.of(Map.of("documentId", bill, "amount", 10))));
        var form = owner.post("/api/accounting/tax-forms/simple").ok().body().get("id").asString();
        books.act("accounting.tax_return", add(owner, "accounting.tax_return", Map.of("formId", form, "startsOn", "2026-01-01", "endsOn", "2026-01-31")), "file").ok();
        books.post("accounting.supplier_payment", Map.of("contactId", supplier, "accountId", bank, "date", "2026-01-07", "amount", 4, "withheld", 1, "lines", List.of(Map.of("documentId", bill, "amount", 5))));
        add(owner, "accounting.withholding_certificate", Map.of("side", "GIVEN", "contactId", supplier, "startsOn", "2026-01-01", "endsOn", "2026-01-31"));
        books.post("accounting.transfer", Map.of("fromId", bank, "toId", books.account("1000"), "amount", 5));
        books.post("accounting.cash_entry", Map.of("direction", "SPENT", "bankId", bank, "accountId", books.account("6500"), "description", "Pens", "amount", 5));
        add(owner, "accounting.payment_run", Map.of("accountId", bank, "dueUntil", "2027-12-31"));
        owner.upload("/api/accounting/bank/" + bank + "/import", "bank.csv", "Date,Description,Amount\n2026-01-06,Fee,-3\n".getBytes()).ok();
        IntegrationTest.everything().sql("INSERT INTO accounting.bank_feed (company_id, account_id, outside_id, name, since) VALUES (?::uuid, ?::uuid, ?, 'Main', '2026-01-01')").params(owner.companyId(), bank, "outside " + owner.companyId()).update();
        owner.put("/api/accounting/settings", Map.of("paymentDays", 30, "reminderDays", List.of(1), "lateFeePercent", 1, "lateFeePost", true)).ok();
        add(owner, "accounting.payment_plan", Map.of("invoiceId", invoice, "parts", 2, "firstOn", "2026-03-01"));
        add(owner, "accounting.debt_reserve", Map.of("lateMore", 50));
        var other = IntegrationTest.everything().sql("INSERT INTO platform.company (name, country_code, currency_code, time_zone, financial_year_month) VALUES ('Our other one', 'BD', 'BDT', 'Asia/Dhaka', 7) RETURNING id").query(java.util.UUID.class).single();
        IntegrationTest.everything().sql("INSERT INTO accounting.own_company (company_id, contact_id, other_company_id, other_name) VALUES (?::uuid, ?::uuid, ?::uuid, 'Our other one')").params(owner.companyId(), supplier, other).update();
        add(owner, "accounting.exchange_rate", Map.of("currency", "USD", "date", "2026-01-01", "rate", 120));
        books.act("accounting.statement_layout", add(owner, "accounting.statement_layout", Map.of("name", "Ours", "covers", "PERIOD")), "fill").ok();
        var loan = add(owner, "accounting.loan", Map.of("name", "Van", "direction", "BORROWED", "amount", 100, "percent", 5, "method", "EQUAL", "startsOn", "2026-01-10", "firstOn", "2026-02-10", "payments", 3, "bankId", bank, "loanAccountId", books.account("2500")));
        books.act("accounting.loan", loan, "start").ok();
        add(owner, "accounting.spread", Map.of("name", "Licence", "kind", "COST", "amount", 100, "accountId", books.account("6500"), "date", "2026-01-05", "startsOn", "2026-01-15", "months", 3));
        owner.put("/api/number-series/INV", Map.of("prefix", "SI", "digits", 5, "yearly", true, "byBranch", false)).ok();
        // Only sales, purchasing and projects write these, and an app can be made without any of them.
        IntegrationTest.everything().sql("INSERT INTO accounting.order_link (company_id, order_type, order_id, order_line_id, way, document_type, document_id, document_line_id, quantity) SELECT company_id, 'x', id, id, 'BILLED', 'accounting.invoice', id, id, 1 FROM accounting.invoice WHERE id = ?::uuid").param(invoice).update();
        add(owner, "accounting.guarantee", Map.of("name", "Machine", "contactId", books.get("accounting.invoice", invoice).get("contactId").asString(), "bankName", "City", "amount", 5, "startsOn", "2026-01-10", "direction", "GIVEN", "kind", "LETTER"));
        add(owner, "accounting.cheque_in", Map.of("contactId", books.get("accounting.invoice", invoice).get("contactId").asString(), "chequeNo", "1", "amount", 5));
        add(owner, "accounting.cheque_paper", Map.of("name", "Leaves", "bankId", books.account("1020")));
        add(owner, "accounting.cheque_out", Map.of("contactId", books.get("accounting.invoice", invoice).get("contactId").asString(), "chequeNo", "1", "amount", 5, "bankId", books.account("1020")));
        IntegrationTest.everything().sql("INSERT INTO accounting.cheque_in_line (company_id, parent_id, position, document_id, amount) SELECT company_id, id, 0, ?::uuid, 1 FROM accounting.cheque_in WHERE company_id = ?").params(invoice, owner.companyId()).update();
        IntegrationTest.everything().sql("INSERT INTO accounting.cheque_out_line (company_id, parent_id, position, document_id, amount) SELECT o.company_id, o.id, 0, (SELECT id FROM accounting.bill b WHERE b.company_id = o.company_id LIMIT 1), 1 FROM accounting.cheque_out o WHERE o.company_id = ?").param(owner.companyId()).update();
        add(owner, "accounting.budget", Map.of("name", "Year", "startsOn", "2026-01-01", "endsOn", "2026-12-31", "lines", List.of(Map.of("accountId", books.account("6500"), "amount", 100))));
        add(owner, "accounting.repeat", Map.of("name", "Monthly", "invoiceId", invoice, "every", "MONTH", "startsOn", com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()).toString(), "post", true));
        var step = add(owner, "accounting.close_step", Map.of("name", "Count the cash", "assigneeId", owner.me().get("userId").asString(), "dueDay", 5));
        owner.post("/api/accounting/months/2026-01/steps/" + step, Map.of("done", true)).ok();
        var piece = add(owner, "catalogue.unit", Map.of("name", "Bought", "symbol", "bt"));
        var pair = java.util.stream.Stream.of("Tea", "Cup").map(n -> Map.of("itemId", add(owner, "catalogue.item", Map.of("name", n + " together", "kind", "SERVICE", "state", "ACTIVE", "unitId", piece, "salesPrice", 1)), "price", 1, "quantity", 1)).toList();
        for (int i = 0; i < 3; i++) books.post("accounting.invoice", Map.of("contactId", customer, "dueOn", "2030-01-05", "lines", pair));
        // Only a customer and the payment service write these.
        var all = IntegrationTest.everything();
        var payment = all.sql("INSERT INTO accounting.online_payment (company_id, number, contact_id, about, subject, subject_id, date, amount) VALUES (?, 'ONL-F', ?::uuid, 'Invoice', 'invoice', ?::uuid, '2026-01-06', 5) RETURNING id").params(owner.companyId(), customer, invoice).query(java.util.UUID.class).single();
        all.sql("INSERT INTO accounting.online_refund (company_id, number, payment_id, contact_id, date, amount) VALUES (?, 'ORF-F', ?, ?::uuid, '2026-01-06', 5)").params(owner.companyId(), payment, customer).update();
        all.sql("WITH p AS (INSERT INTO accounting.online_payout (company_id, number, outside_id, arrives, amount) VALUES (?, 'OPO-F', 'f', '2026-01-06', 5) RETURNING company_id, id) INSERT INTO accounting.online_payout_line (company_id, parent_id, position, kind, amount) SELECT company_id, id, 0, 'OTHER', 5 FROM p").param(owner.companyId()).update();
        // Other modules keep these, and an app may have none of them.
        all.sql("""
                WITH b AS (INSERT INTO accounting.running_bill (company_id, record_type, record_id, contact_id, reference) SELECT company_id, 'accounting.invoice', id, contact_id, 'F' FROM accounting.invoice WHERE id = ?::uuid RETURNING company_id, id, contact_id),
                     c AS (INSERT INTO accounting.running_charge (company_id, bill_id, charge_key, text, on_date, quantity, price, amount) SELECT company_id, id, 'f', 'Work', '2026-01-06', 1, 5, 5 FROM b)
                INSERT INTO accounting.running_payment (company_id, bill_id, receipt_id) SELECT b.company_id, b.id, (SELECT r.id FROM accounting.receipt r WHERE r.company_id = b.company_id AND r.contact_id = b.contact_id LIMIT 1) FROM b""").params(invoice).update();
        owner.daily();
        worker.runWaiting();
    }
}
