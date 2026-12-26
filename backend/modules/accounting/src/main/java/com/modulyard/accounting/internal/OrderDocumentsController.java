package com.modulyard.accounting.internal;

import com.modulyard.accounting.OrderLinks;
import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.records.RecordType;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** The receipts, deliveries, invoices and bills of an order, or the orders behind one of those. */
@RestController
class OrderDocumentsController {

    record Item(String type, UUID id, String title, String number, String state, LocalDate date) {}

    private final OrderLinks links;
    private final Records records;
    private final Map<String, RecordType> types;

    OrderDocumentsController(OrderLinks links, Records records, List<RecordType> types) {
        this.links = links;
        this.records = records;
        this.types = types.stream().collect(Collectors.toMap(RecordType::key, t -> t));
    }

    private record Key(String type, UUID id) {}

    @GetMapping("/api/accounting/order-documents/{type}/{id}")
    @Transactional(readOnly = true)
    public List<Item> documents(@PathVariable String type, @PathVariable UUID id) {
        records.get(type, id);
        var found = new LinkedHashSet<Key>();
        for (var link : links.ofOrder(id)) if (link.orderType().equals(type)) found.add(new Key(link.type(), link.document()));
        for (var link : links.ofDocument(id)) if (link.type().equals(type)) found.add(new Key(link.orderType(), link.order()));
        var items = new ArrayList<Item>();
        for (var key : found) {
            var t = types.get(key.type());
            if (t == null || !Actor.current().can(key.type() + ".view")) continue;
            var r = records.get(key.type(), key.id());
            if (r.archived()) continue;
            var kind = t.fields().stream().filter(f -> f.name().equals("kind")).flatMap(f -> f.choices().stream()).filter(c -> c.value().equals(r.get("kind"))).findFirst();
            var state = t.field("state").choices().stream().filter(c -> c.value().equals(r.get("state"))).findFirst();
            items.add(new Item(key.type(), key.id(), kind.map(k -> t.title().equals(k.title()) ? t.title() : t.title() + ", " + k.title().toLowerCase(java.util.Locale.ROOT)).orElse(t.title()), r.text(t.nameField()), state.map(s -> s.title()).orElse(null), r.date("date")));
        }
        return items;
    }
}
