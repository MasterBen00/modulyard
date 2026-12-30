package com.modulyard.sales.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.Sales;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Posted billing and allocations for a single sales order. */
@RestController
class OrderBillingController {
    record Allocation(UUID settlementId, String type, UUID id, String number, BigDecimal amount, LocalDate date) {}
    record Document(UUID id, String number, String kind, LocalDate date, BigDecimal amount, BigDecimal balance, List<Allocation> allocations) {}
    record CurrencyGroup(String currency, List<Document> documents) {}

    private final Orders orders;
    private final Records records;
    private final Settlements settlements;
    private final Company.Current companies;

    OrderBillingController(Orders orders, Records records, Settlements settlements, Company.Current companies) {
        this.orders = orders;
        this.records = records;
        this.settlements = settlements;
        this.companies = companies;
    }

    @GetMapping("/api/sales/orders/{id}/billing")
    @Transactional(readOnly = true)
    public List<CurrencyGroup> billing(@PathVariable UUID id) {
        records.get(Sales.ORDER, id);
        if (!Actor.current().can(Accounting.INVOICE + ".view")) return List.of();
        var homeCurrency = companies.get().currencyCode();
        var grouped = new TreeMap<String, List<Document>>();
        for (var invoiceId : orders.invoiceIds(id)) {
            var invoice = visible(Accounting.INVOICE, invoiceId);
            if (invoice == null || !invoice.is("state", "OPEN") && !invoice.is("state", "PAID")) continue;
            if (!invoice.values().containsKey("currency") || invoice.text("number") == null || invoice.date("date") == null || invoice.text("kind") == null) continue;
            var currency = invoice.text("currency");
            var total = invoice.number(currency == null ? "total" : "foreignTotal");
            var balance = invoice.number(currency == null ? "balance" : "foreignBalance");
            if (total == null || balance == null) continue;
            var item = settlements.of(invoiceId);
            grouped.computeIfAbsent(currency == null ? homeCurrency : currency, key -> new ArrayList<>())
                    .add(new Document(invoiceId, invoice.text("number"), invoice.text("kind"), invoice.date("date"), total, balance,
                            item == null ? List.of() : allocations(item)));
        }
        return grouped.entrySet().stream().map(group -> new CurrencyGroup(group.getKey(), group.getValue().stream()
                .sorted(Comparator.comparing(Document::date).thenComparing(Document::number)).toList())).toList();
    }

    private List<Allocation> allocations(Settlements.Item item) {
        var visible = new ArrayList<Allocation>();
        for (var entry : settlements.allocations(item)) {
            var source = visible(entry.type(), entry.sourceId());
            if (source == null || source.text("number") == null || source.date("date") == null) continue;
            var amountField = Accounting.RECEIPT.equals(entry.type())
                    ? (item.currency() == null ? "amount" : "foreignAmount")
                    : (item.currency() == null ? "total" : "foreignTotal");
            if (source.number(amountField) == null) continue;
            visible.add(new Allocation(entry.id(), entry.type(), entry.sourceId(), source.text("number"), entry.amount(), entry.date()));
        }
        return visible;
    }

    private Rec visible(String type, UUID id) {
        if (type == null || id == null || !Actor.current().can(type + ".view")) return null;
        try {
            var record = records.get(type, id);
            return record.archived() ? null : record;
        } catch (Problem problem) {
            if (problem.status() == 404) return null;
            throw problem;
        }
    }
}
