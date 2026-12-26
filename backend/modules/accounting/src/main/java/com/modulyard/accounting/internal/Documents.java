package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.DocumentCheck;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.accounting.ItemAccounts;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.PurchaseAccounts;
import com.modulyard.accounting.Settlements;
import com.modulyard.accounting.Totals;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.contacts.ContactLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Invoices and bills, with their credit and debit notes. */
@Component
class Documents {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Ledger ledger;
    private final ObjectProvider<Settlements> settlements;
    private final ItemLookup items;
    private final ItemAccounts accounts;
    private final Totals totals;
    private final Exchange exchange;
    private final ObjectProvider<OrderLinks> orders;
    private final ObjectProvider<DocumentCheck> checks;
    private final ContactLookup contacts;
    private final Company.Current companies;
    private final Numbers numbers;
    private final ObjectProvider<PurchaseAccounts> purchaseAccounts;
    private final ApplicationEventPublisher events;

    // The record store needs every record type first, so these rules can only ask for it later.
    Documents(DSLContext db, ObjectProvider<Records> records, Ledger ledger, ObjectProvider<Settlements> settlements, ItemLookup items, ItemAccounts accounts, Totals totals, Exchange exchange, ObjectProvider<OrderLinks> orders, ObjectProvider<DocumentCheck> checks, ContactLookup contacts,
            Company.Current companies, Numbers numbers, ObjectProvider<PurchaseAccounts> purchaseAccounts, ApplicationEventPublisher events) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.settlements = settlements;
        this.items = items;
        this.accounts = accounts;
        this.totals = totals;
        this.exchange = exchange;
        this.orders = orders;
        this.checks = checks;
        this.contacts = contacts;
        this.companies = companies;
        this.numbers = numbers;
        this.purchaseAccounts = purchaseAccounts;
        this.events = events;
    }

    /** The currency of the customer or supplier when it is not ours, or null. */
    String otherCurrency(Rec doc) {
        var code = contacts.get(doc.link("contactId")).currencyCode();
        return code == null || code.equals(companies.get().currencyCode()) ? null : code;
    }

    /** A draft made from an order is in our own currency. This turns it into the one of the contact, at the newest rate. */
    void useCurrency(Rec doc, boolean sales) {
        records.getObject().change(type(sales), doc.id(), doc.version(), Map.of("currency", otherCurrency(doc)));
    }

    void check(Draft draft, boolean sales) {
        var company = companies.get();
        draft.setIfEmpty("kind", "NORMAL");
        draft.setIfEmpty("state", "DRAFT");
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("date", company.today());
        var date = draft.date("date");
        var contact = contacts.get(draft.link("contactId"));
        if (draft.get("dueOn") == null) draft.set("dueOn", date.plusDays(contact.paymentDays() != null ? contact.paymentDays() : paymentDays()));
        if (draft.date("dueOn").isBefore(date)) draft.problem("dueOn", "This is before the document's own date.");
        if (draft.get("againstId") != null) {
            var first = records.getObject().get(type(sales), draft.link("againstId"));
            if (draft.text("kind").equals("NORMAL")) draft.problem("againstId", "Only a credit or debit note corrects another document.");
            else if (first.text("state").equals("DRAFT") || !first.text("kind").equals("NORMAL")) draft.problem("againstId", "Choose one that is posted.");
            else if (!first.get("contactId").equals(draft.get("contactId"))) draft.problem("againstId", "This belongs to another contact.");
        }
        if (!sales && draft.get("reference") != null && !draft.yes("sameReferenceOk")) {
            var twin = db.fetchOne("SELECT number, date FROM accounting.bill WHERE contact_id = ?::uuid AND kind = ? AND lower(reference) = lower(?) AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL LIMIT 1",
                    draft.get("contactId"), draft.get("kind"), draft.text("reference"), draft.isNew() ? null : draft.before().id());
            if (twin != null) draft.problem("reference", "This supplier's number was already entered on " + company.date(twin.get(1, LocalDate.class)) + " (" + twin.get(0, String.class) + "). If it is really another one, tick \"Not a duplicate\".");
        }
        boolean foreign = exchange.start(draft);
        totals.apply(draft, sales, line -> false, line -> java.util.Optional.empty());
        if (foreign) exchange.finish(draft);
    }

    private int paymentDays() {
        var row = db.fetchOne("SELECT payment_days FROM accounting.settings");
        return row == null ? 0 : row.get(0, Integer.class);
    }

    static String type(boolean sales) {
        return sales ? Accounting.INVOICE : Accounting.BILL;
    }

    static String title(boolean sales, String kind) {
        return switch (kind) {
            case "CREDIT" -> sales ? "Credit note" : "Supplier credit";
            case "DEBIT" -> sales ? "Debit note" : "Supplier debit note";
            default -> sales ? "Invoice" : "Bill";
        };
    }

    void post(Rec doc, boolean sales) {
        var kind = doc.text("kind");
        var date = doc.date("date");
        ledger.checkOpen(date);
        if (!sales && doc.get("reference") == null) throw Problem.invalidField("reference", "Enter the supplier's own number first.");
        for (var check : checks) check.beforePosting(type(sales), doc);
        var number = numbers.next(sales ? switch (kind) { case "CREDIT" -> "CN"; case "DEBIT" -> "DN"; default -> "INV"; }
                : switch (kind) { case "CREDIT" -> "SCN"; case "DEBIT" -> "SDN"; default -> "BILL"; }, date, doc.link("branchId"));
        // Money owed to us is a debit; everything is the other way round for a credit note and for a bill.
        boolean plus = sales != kind.equals("CREDIT");
        var contact = doc.link("contactId");
        var total = doc.number("total");
        var lines = new ArrayList<Ledger.Line>();
        lines.add(Ledger.Line.of(ledger.account(sales ? "RECEIVABLE" : "PAYABLE"), signed(total, plus)).contact(contact, doc.date("dueOn"))
                .in(doc.text("currency"), doc.get("currency") == null ? null : signed(doc.number("foreignTotal"), plus)));
        record Part(UUID account, UUID costCentre) {}
        var parts = new LinkedHashMap<Part, BigDecimal>();
        var taxes = new LinkedHashMap<UUID, Ledger.Tax>();
        boolean included = doc.yes("taxIncluded");
        for (var line : doc.lines("lines")) {
            var tax = (BigDecimal) line.get("tax");
            var net = included ? ((BigDecimal) line.get("amount")).subtract(tax) : (BigDecimal) line.get("amount");
            var group = (UUID) line.get("taxGroupId");
            var cost = net;
            if (group != null) {
                boolean claimable = sales || items.taxClaimable(group);
                if (!claimable) cost = cost.add(tax);
                boolean less = kind.equals("CREDIT");
                taxes.merge(group, new Ledger.Tax(sales ? "SALES" : "PURCHASES", group, (BigDecimal) line.get("taxPercent"), signed(net, !less), signed(tax, !less), claimable),
                        (a, b) -> new Ledger.Tax(a.side(), a.group(), a.percent(), a.base().add(b.base()), a.tax().add(b.tax()), a.claimable()));
            }
            parts.merge(new Part(accountFor(line, sales), (UUID) line.get("costCentreId")), cost, BigDecimal::add);
        }
        parts.forEach((part, amount) -> lines.add(Ledger.Line.of(part.account(), signed(amount, !plus)).about(null, part.costCentre())));
        var ledgerTax = signed(taxes.values().stream().filter(Ledger.Tax::claimable).map(Ledger.Tax::tax).reduce(BigDecimal.ZERO, BigDecimal::add), !kind.equals("CREDIT"));
        if (ledgerTax.signum() != 0) lines.add(Ledger.Line.of(ledger.account(sales ? "TAX_OUT" : "TAX_IN"), signed(ledgerTax, !plus)));
        if (doc.number("rounding").signum() != 0) lines.add(Ledger.Line.of(ledger.account("ROUNDING"), signed(doc.number("rounding"), !plus)));
        var entry = ledger.post(new Ledger.Posting(date, sales ? "SALES" : "PURCHASES", title(sales, kind) + " " + number + ", " + doc.labels().get("contactId"),
                new Ledger.Source(type(sales), doc.id(), number), lines, List.copyOf(taxes.values())));
        var values = new HashMap<String, Object>();
        values.put("number", number);
        values.put("state", total.signum() == 0 ? "PAID" : "OPEN");
        values.put("balance", total);
        if (doc.get("currency") != null) values.put("foreignBalance", doc.number("foreignTotal"));
        values.put("entryId", entry);
        values.put("address", address(contact));
        records.getObject().set(type(sales), doc.id(), values, "posted");
        if (kind.equals("CREDIT") && doc.get("againstId") != null) {
            var settle = settlements.getObject();
            var debt = settle.of(doc.link("againstId"));
            var credit = settle.of(doc.id());
            if (debt != null && credit != null && java.util.Objects.equals(debt.currency(), credit.currency()) && debt.left().min(credit.left()).signum() > 0) settle.settle(debt.id(), credit.id(), debt.left().min(credit.left()), date, true);
        }
        orders.getObject().posted(doc.id(), doc.lines("lines"));
        events.publishEvent(new DocumentPosted(type(sales), doc.id()));
    }

    private static BigDecimal signed(BigDecimal amount, boolean plus) {
        return plus ? amount : amount.negate();
    }

    /** The address as it is today, so changing the contact later never changes this document. */
    private String address(UUID contact) {
        var found = records.getObject().get(Contacts.CONTACT, contact);
        var lines = found.lines("addresses");
        if (lines.isEmpty()) return null;
        var chosen = lines.stream().filter(a -> "BILLING".equals(a.get("purpose"))).findFirst().orElse(lines.getFirst());
        return java.util.stream.Stream.of("line1", "line2", "city", "upazila", "district", "division", "postcode", "countryCode").map(chosen::get)
                .filter(java.util.Objects::nonNull).map(Object::toString).collect(java.util.stream.Collectors.joining(", "));
    }

    private UUID accountFor(Map<String, Object> line, boolean sales) {
        if (line.get("accountId") != null) return (UUID) line.get("accountId");
        if (line.get("itemId") != null) {
            var item = items.get((UUID) line.get("itemId"));
            var own = accounts.chosen(item, sales);
            if (own.isPresent()) return own.get();
            if (!sales) for (var chooser : purchaseAccounts) {
                var chosen = chooser.accountFor(item);
                if (chosen.isPresent()) return chosen.get();
            }
        }
        return ledger.account(sales ? "SALES" : "PURCHASES");
    }

    /** Starts a credit note with the same lines, ready to be trimmed and posted. */
    void startCredit(Rec doc, boolean sales) {
        var values = new HashMap<String, Object>();
        for (var name : List.of("contactId", "branchId", "taxIncluded", "currency", "rate")) values.put(name, doc.get(name));
        values.put("kind", "CREDIT");
        values.put("againstId", doc.id());
        if (!sales) values.put("reference", doc.text("reference") + " credit");
        values.put("lines", doc.lines("lines").stream().map(l -> {
            var line = new LinkedHashMap<String, Object>();
            for (var name : List.of("itemId", "description", "quantity", "unitId", "price", "foreignPrice", "discount", "taxGroupId", "accountId", "costCentreId")) line.put(name, l.get(name));
            return line;
        }).toList());
        var id = records.getObject().create(type(sales), values);
        orders.getObject().copy(doc.id(), doc.lines("lines"), type(sales), id, records.getObject().get(type(sales), id).lines("lines"));
    }

    static BigDecimal share(BigDecimal amount, BigDecimal part, BigDecimal whole, int decimals) {
        return whole.signum() == 0 ? BigDecimal.ZERO : amount.multiply(part).divide(whole, decimals, RoundingMode.HALF_UP);
    }
}
