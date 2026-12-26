package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.accounting.Sums;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.catalogue.ItemLookup;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Money in and out: receipts, supplier payments, transfers, cash entries and payment runs. */
@Component
class Payments {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Ledger ledger;
    private final ObjectProvider<Settlements> settlements;
    private final Company.Current companies;
    private final Numbers numbers;
    private final ItemLookup items;
    private final Exchange exchange;

    Payments(DSLContext db, ObjectProvider<Records> records, Ledger ledger, ObjectProvider<Settlements> settlements, Company.Current companies, Numbers numbers, ItemLookup items, Exchange exchange) {
        this.exchange = exchange;
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.settlements = settlements;
        this.companies = companies;
        this.numbers = numbers;
        this.items = items;
    }

    static String type(boolean sales) {
        return sales ? Accounting.RECEIPT : Accounting.SUPPLIER_PAYMENT;
    }

    private void start(Draft draft) {
        draft.setIfEmpty("state", "DRAFT");
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("date", companies.get().today());
    }

    private void checkBank(Draft draft, String field) {
        if (draft.get(field) == null) return;
        if (!kind(draft.link(field)).equals("BANK")) draft.problem(field, "Choose a cash or bank account.");
    }

    private String kind(UUID account) {
        return db.fetchSingle("SELECT kind FROM accounting.account WHERE id = ?::uuid", account).get(0, String.class);
    }

    private static void positive(Draft draft, String field, boolean zeroToo) {
        var number = draft.number(field);
        if (number != null && (number.signum() < 0 || (!zeroToo && number.signum() == 0))) draft.problem(field, zeroToo ? "This cannot be below zero." : "Enter an amount above zero.");
    }

    // ---- receipts and supplier payments

    void check(Draft draft, boolean sales) {
        start(draft);
        draft.setIfEmpty("kind", "PAYMENT");
        checkBank(draft, "accountId");
        // The lines, the amount and what is withheld are all typed in the currency of the payment.
        boolean foreign = exchange.startPayment(draft);
        String amountField = foreign ? "foreignAmount" : "amount", withheldField = foreign ? "foreignWithheld" : "withheld", left = foreign ? "foreignBalance" : "balance";
        var settled = BigDecimal.ZERO;
        var base = BigDecimal.ZERO;
        var seen = new HashSet<Object>();
        var lines = draft.lines("lines");
        if (!lines.isEmpty() && draft.text("kind").equals("REFUND")) draft.problem("lines", "A refund settles a credit. Do that after posting it.");
        int decimals = Company.decimals(foreign ? draft.text("currency") : companies.get().currencyCode());
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var doc = records.getObject().get(Documents.type(sales), (UUID) line.get("documentId"));
            if (!seen.add(doc.id())) draft.problem("lines." + i + ".documentId", "This is listed twice.");
            if (!doc.get("contactId").equals(draft.get("contactId"))) draft.problem("lines." + i + ".documentId", "This belongs to another contact.");
            else if (!"OPEN".equals(doc.text("state")) || "CREDIT".equals(doc.text("kind"))) draft.problem("lines." + i + ".documentId", "Nothing is left to pay on this.");
            else if (!java.util.Objects.equals(doc.get("currency"), draft.get("currency"))) {
                draft.problem("lines." + i + ".documentId", "This is in " + (doc.get("currency") == null ? companies.get().currencyCode() : doc.text("currency")) + ". Choose that currency for the payment.");
                continue;
            }
            if (line.get("amount") == null) line.put("amount", doc.number(left));
            var amount = (BigDecimal) line.get("amount");
            if (amount.signum() <= 0) draft.problem("lines." + i + ".amount", "Enter an amount above zero.");
            else if (amount.compareTo(doc.number(left)) > 0) draft.problem("lines." + i + ".amount", "Only " + (foreign ? doc.number(left).toPlainString() + " " + doc.text("currency") : companies.get().money(doc.number(left))) + " is left to pay.");
            settled = settled.add(amount);
            base = base.add(Documents.share(amount, doc.number(foreign ? "foreignNet" : "net"), doc.number(foreign ? "foreignTotal" : "total"), decimals));
        }
        if (draft.get(withheldField) == null) draft.set(withheldField, withheld(draft, settled, base, decimals));
        if (draft.get(amountField) == null) {
            if (lines.isEmpty()) draft.problem(amountField, "Enter an amount.");
            else draft.set(amountField, settled.subtract(draft.number(withheldField)));
        }
        positive(draft, withheldField, true);
        if (foreign) exchange.finishPayment(draft);
        if (draft.get(amountField) == null) return;
        positive(draft, amountField, true);
        var whole = draft.number(amountField).add(draft.number(withheldField));
        if (whole.signum() == 0) draft.problem(amountField, "Enter an amount above zero.");
        if (settled.compareTo(whole) > 0) draft.problem("lines", "These add up to more than the payment.");
    }

    private BigDecimal withheld(Draft draft, BigDecimal settled, BigDecimal base, int decimals) {
        if (draft.get("withholdingId") == null) return BigDecimal.ZERO;
        var rate = db.fetchOne("""
                SELECT w.with_tax, (SELECT percent FROM accounting.withholding_rate r WHERE r.parent_id = w.id AND r.starts_on <= ?::date ORDER BY starts_on DESC LIMIT 1)
                  FROM accounting.withholding w WHERE w.id = ?::uuid""", draft.get("date"), draft.get("withholdingId"));
        var percent = rate.get(1, BigDecimal.class);
        if (percent == null) {
            draft.problem("withholdingId", "This has no rate on that date.");
            return BigDecimal.ZERO;
        }
        if (settled.signum() == 0) {
            draft.problem("withheld", "Enter how much is withheld, or choose what this payment settles.");
            return BigDecimal.ZERO;
        }
        return (rate.get(0, Boolean.class) ? settled : base).multiply(percent).movePointLeft(2).setScale(decimals, RoundingMode.HALF_UP);
    }

    void post(Rec payment, boolean sales) {
        boolean refund = payment.text("kind").equals("REFUND");
        var number = numbers.next(sales ? refund ? "RFD" : "RCP" : refund ? "SRF" : "PAY", payment.date("date"), payment.link("branchId"));
        // Money coming in is a debit to the bank.
        boolean in = sales != refund;
        var amount = payment.number("amount");
        var withheld = payment.number("withheld");
        var whole = amount.add(withheld);
        boolean foreign = payment.get("currency") != null;
        var paid = foreign ? payment.number("foreignAmount") : amount;
        var wholeForeign = foreign ? paid.add(AccountingTypes.value(payment.number("foreignWithheld"))) : null;
        var lines = List.of(exchange.line(payment.link("accountId"), in ? amount : amount.negate(), in ? paid : paid.negate()),
                Ledger.Line.of(ledger.account(sales ? "WITHHELD_FROM_US" : "WITHHELD_BY_US"), in ? withheld : withheld.negate()).about(payment.labels().get("withholdingId"), null),
                Ledger.Line.of(ledger.account(sales ? "RECEIVABLE" : "PAYABLE"), in ? whole.negate() : whole).contact(payment.link("contactId"), payment.date("date"))
                        .in(payment.text("currency"), !foreign ? null : in ? wholeForeign.negate() : wholeForeign));
        var entry = ledger.post(new Ledger.Posting(payment.date("date"), "CASH", (sales ? refund ? "Refund to " : "Received from " : refund ? "Refund from " : "Paid to ") + payment.labels().get("contactId"),
                new Ledger.Source(type(sales), payment.id(), number), lines, List.of()));
        records.getObject().set(type(sales), payment.id(), values(number, whole, wholeForeign, entry), "posted");
        var settle = settlements.getObject();
        var own = settle.of(payment.id());
        for (var line : payment.lines("lines")) settle.settle(settle.of((UUID) line.get("documentId")).id(), own.id(), (BigDecimal) line.get("amount"), payment.date("date"), true);
    }

    private static Map<String, Object> values(String number, BigDecimal whole, BigDecimal foreign, UUID entry) {
        var values = new java.util.HashMap<String, Object>(Map.of("number", number, "state", "POSTED", "unused", whole, "entryId", entry));
        if (foreign != null) values.put("foreignUnused", foreign);
        return values;
    }

    void reverse(Rec payment, boolean sales) {
        var settle = settlements.getObject();
        settle.undoAll(settle.of(payment.id()).id());
        ledger.reverse(payment.link("entryId"), companies.get().today(), settle);
        records.getObject().set(type(sales), payment.id(), payment.get("currency") == null ? Map.of("state", "REVERSED", "unused", BigDecimal.ZERO) : Map.of("state", "REVERSED", "unused", BigDecimal.ZERO, "foreignUnused", BigDecimal.ZERO), "reversed");
    }

    // ---- transfers and cash entries

    void checkTransfer(Draft draft) {
        start(draft);
        checkBank(draft, "fromId");
        checkBank(draft, "toId");
        positive(draft, "amount", false);
        positive(draft, "fee", true);
        if (draft.get("fromId") != null && draft.get("fromId").equals(draft.get("toId"))) draft.problem("toId", "Choose another account.");
        if (draft.get("fromId") == null || draft.get("toId") == null) return;
        var currency = foreignAmount(draft, draft.link("fromId"), draft.link("toId"));
        if (currency != null && draft.get("fee") != null && draft.number("fee").signum() > 0 && exchange.of(draft.link("fromId")) != null) draft.problem("fee", "Enter this fee as a cash entry, because the account is kept in " + currency + ".");
    }

    /** Beside our own money, also what it was in the currency of the account. */
    private String foreignAmount(Draft draft, UUID... accounts) {
        var currency = exchange.of(accounts);
        if (currency == null) {
            draft.set("foreignAmount", null);
            return null;
        }
        if (draft.get("foreignAmount") == null) {
            var rate = draft.get("amount") == null ? null : exchange.rate(currency, draft.date("date"));
            if (rate == null) draft.problem("foreignAmount", "Enter the amount in " + currency + " too.");
            else draft.set("foreignAmount", draft.number("amount").divide(rate, Company.decimals(currency), RoundingMode.HALF_UP));
        }
        positive(draft, "foreignAmount", false);
        return currency;
    }

    void postTransfer(Rec t) {
        var number = numbers.next("TRF", t.date("date"));
        var fee = t.number("fee") == null ? BigDecimal.ZERO : t.number("fee");
        var entry = ledger.post(new Ledger.Posting(t.date("date"), "CASH", "Transfer from " + t.labels().get("fromId") + " to " + t.labels().get("toId"), new Ledger.Source(Accounting.TRANSFER, t.id(), number),
                List.of(exchange.line(t.link("toId"), t.number("amount"), t.number("foreignAmount")), Ledger.Line.of(ledger.account("BANK_FEES"), fee),
                        exchange.line(t.link("fromId"), t.number("amount").add(fee).negate(), t.get("foreignAmount") == null ? null : t.number("foreignAmount").negate())), List.of()));
        records.getObject().set(Accounting.TRANSFER, t.id(), Map.of("number", number, "state", "POSTED", "entryId", entry), "posted");
    }

    void checkCash(Draft draft) {
        start(draft);
        checkBank(draft, "bankId");
        positive(draft, "amount", false);
        if (draft.get("bankId") != null) foreignAmount(draft, draft.link("bankId"));
        if (draft.get("accountId") != null) switch (kind(draft.link("accountId"))) {
            case "BANK" -> draft.problem("accountId", "Use a transfer to move money between your own accounts.");
            case "RECEIVABLE", "PAYABLE" -> draft.problem("accountId", "Use a receipt or a supplier payment for this.");
            default -> {}
        }
        if (draft.get("taxGroupId") != null && items.taxPercent(draft.link("taxGroupId"), draft.date("date")).isEmpty()) draft.problem("taxGroupId", "This tax has no rate on that date.");
    }

    void postCash(Rec c) {
        boolean spent = c.text("direction").equals("SPENT");
        var number = numbers.next("CSH", c.date("date"));
        var amount = c.number("amount");
        var other = amount;
        var lines = new ArrayList<Ledger.Line>();
        var taxes = new ArrayList<Ledger.Tax>();
        var foreign = c.number("foreignAmount");
        lines.add(exchange.line(c.link("bankId"), spent ? amount.negate() : amount, foreign == null || !spent ? foreign : foreign.negate()));
        var group = c.link("taxGroupId");
        if (group != null) {
            var percent = items.taxPercent(group, c.date("date")).orElseThrow();
            var sums = Sums.line(BigDecimal.ONE, amount, null, percent, true, Company.decimals(companies.get().currencyCode()));
            boolean claimable = !spent || items.taxClaimable(group);
            taxes.add(new Ledger.Tax(spent ? "PURCHASES" : "SALES", group, percent, sums.net(), sums.tax(), claimable));
            if (claimable) {
                other = sums.net();
                lines.add(Ledger.Line.of(ledger.account(spent ? "TAX_IN" : "TAX_OUT"), spent ? sums.tax() : sums.tax().negate()));
            }
        }
        lines.add(Ledger.Line.of(c.link("accountId"), spent ? other : other.negate()).about(c.text("description"), c.link("costCentreId")));
        var entry = ledger.post(new Ledger.Posting(c.date("date"), "CASH", c.text("description"), new Ledger.Source(Accounting.CASH_ENTRY, c.id(), number), lines, taxes));
        records.getObject().set(Accounting.CASH_ENTRY, c.id(), Map.of("number", number, "state", "POSTED", "entryId", entry), "posted");
    }

    void reverseSimple(String type, Rec record) {
        ledger.reverse(record.link("entryId"), companies.get().today(), settlements.getObject());
        records.getObject().set(type, record.id(), Map.of("state", "REVERSED"), "reversed");
    }

    // ---- payment runs

    void checkRun(Draft draft) {
        start(draft);
        checkBank(draft, "accountId");
        draft.setIfEmpty("dueUntil", draft.date("date").plusDays(7));
        var store = records.getObject();
        if (draft.isNew() && draft.lines("lines").isEmpty()) {
            var due = db.fetch("""
                    SELECT b.id, b.balance FROM accounting.bill b JOIN contacts.contact c ON c.id = b.contact_id
                     WHERE b.state = 'OPEN' AND b.currency IS NULL AND b.kind <> 'CREDIT' AND b.archived_at IS NULL AND b.due_on <= ?::date ORDER BY c.name, b.due_on LIMIT 500""", draft.get("dueUntil"));
            var lines = new ArrayList<Map<String, Object>>();
            for (var bill : due) lines.add(new LinkedHashMap<>(Map.of("documentId", bill.get(0, UUID.class), "amount", bill.get(1, BigDecimal.class))));
            if (lines.isEmpty()) draft.problem("dueUntil", "No bills are due by then.");
            draft.set("lines", lines);
        }
        var total = BigDecimal.ZERO;
        var seen = new HashSet<Object>();
        for (int i = 0; i < draft.lines("lines").size(); i++) {
            var line = draft.lines("lines").get(i);
            var bill = store.get(Accounting.BILL, (UUID) line.get("documentId"));
            if (!seen.add(bill.id())) draft.problem("lines." + i + ".documentId", "This is listed twice.");
            if (!bill.text("state").equals("OPEN") || bill.text("kind").equals("CREDIT")) draft.problem("lines." + i + ".documentId", "Nothing is left to pay on this.");
            else if (bill.get("currency") != null) draft.problem("lines." + i + ".documentId", "This is in " + bill.text("currency") + ". Pay it with a supplier payment of its own.");
            line.putIfAbsent("amount", bill.number("balance"));
            var amount = (BigDecimal) line.get("amount");
            if (amount.signum() <= 0 || amount.compareTo(bill.number("balance")) > 0) draft.problem("lines." + i + ".amount", "Use at most " + companies.get().money(bill.number("balance")) + ".");
            total = total.add(amount);
        }
        if (!draft.isNew() && draft.lines("lines").isEmpty()) draft.problem("lines", "Keep at least one bill.");
        draft.set("total", total);
    }

    /** One payment for each supplier, all or none. */
    void payRun(Rec run) {
        var actor = Actor.current();
        var maker = db.fetchSingle("SELECT created_by FROM accounting.payment_run WHERE id = ?::uuid", run.id()).get(0, UUID.class);
        if (!actor.everything() && maker != null && maker.equals(actor.userId())) throw Problem.notAllowed("Someone else has to approve a payment run you made.");
        var store = records.getObject();
        var bySupplier = new LinkedHashMap<UUID, List<Map<String, Object>>>();
        for (var line : run.lines("lines")) {
            bySupplier.computeIfAbsent(store.get(Accounting.BILL, (UUID) line.get("documentId")).link("contactId"), k -> new ArrayList<>())
                    .add(new LinkedHashMap<>(Map.of("documentId", line.get("documentId"), "amount", line.get("amount"))));
        }
        var number = numbers.next("RUN", run.date("date"));
        bySupplier.forEach((supplier, lines) -> {
            var values = new LinkedHashMap<String, Object>(Map.of("contactId", supplier, "date", run.get("date"), "accountId", run.get("accountId"), "reference", number, "lines", lines));
            values.put("method", run.get("method"));
            store.act(Accounting.SUPPLIER_PAYMENT, store.create(Accounting.SUPPLIER_PAYMENT, values), "post");
        });
        store.set(Accounting.PAYMENT_RUN, run.id(), Map.of("number", number, "state", "PAID"), "approved and paid");
    }
}
