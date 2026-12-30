package com.modulyard.purchasing.internal;

import static com.modulyard.purchasing.Purchasing.*;

import com.modulyard.accounting.Totals;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.contacts.ContactLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.ApprovalDecided;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Everything before an order: what people need, and what suppliers offer. */
@Component
class Requests {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Orders orders;
    private final SupplierPrices prices;
    private final ItemLookup items;
    private final ContactLookup contacts;
    private final Totals totals;
    private final Approvals approvals;
    private final OpenLinks openLinks;
    private final Numbers numbers;
    private final Company.Current companies;

    private final Purposes purposes;

    Requests(Purposes purposes, DSLContext db, ObjectProvider<Records> records, Orders orders, SupplierPrices prices, ItemLookup items, ContactLookup contacts, Totals totals, Approvals approvals, OpenLinks openLinks, Numbers numbers, Company.Current companies) {
        this.purposes = purposes;
        this.db = db;
        this.records = records;
        this.orders = orders;
        this.prices = prices;
        this.items = items;
        this.contacts = contacts;
        this.totals = totals;
        this.approvals = approvals;
        this.openLinks = openLinks;
        this.numbers = numbers;
        this.companies = companies;
    }

    /** Fills in what an item says about itself, and checks the amounts. */
    private void lines(Draft draft) {
        var lines = draft.lines("lines");
        if (lines.isEmpty()) draft.problem("lines", "Add at least one line.");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            line.putIfAbsent("quantity", BigDecimal.ONE);
            if (((BigDecimal) line.get("quantity")).signum() <= 0) draft.problem("lines." + i + ".quantity", "This must be more than zero.");
            if (line.get("itemId") != null) {
                var item = items.get((UUID) line.get("itemId"));
                line.put("unitId", items.pack(item, (UUID) line.get("unitId")).unit());
                line.putIfAbsent("description", item.name());
            }
            if (line.get("description") == null) draft.problem("lines." + i + ".description", "Say what this is.");
        }
    }

    // ---- purchase requests

    void checkRequest(Draft draft) {
        purposes.check(draft);
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("state", "DRAFT");
        draft.setIfEmpty("date", companies.get().today());
        if (draft.get("neededOn") != null && draft.date("neededOn").isBefore(draft.date("date"))) draft.problem("neededOn", "This is before the request's own date.");
        lines(draft);
        if (!draft.problems().isEmpty()) return;
        var total = BigDecimal.ZERO;
        for (int i = 0; i < draft.lines("lines").size(); i++) {
            var line = draft.lines("lines").get(i);
            if (line.get("itemId") != null && line.get("price") == null) {
                var found = prices.find((UUID) line.get("supplierId"), (UUID) line.get("itemId"), (UUID) line.get("unitId"), (BigDecimal) line.get("quantity"), draft.date("date"));
                var item = items.get((UUID) line.get("itemId"));
                line.put("price", found.map(SupplierPrices.Found::price).orElse(item.cost() == null ? null : item.cost().multiply(items.pack(item, (UUID) line.get("unitId")).quantity())));
                if (line.get("supplierId") == null) line.put("supplierId", found.map(SupplierPrices.Found::contact).orElse(null));
            }
            var price = (BigDecimal) line.get("price");
            if (price == null) continue;
            if (price.signum() < 0) draft.problem("lines." + i + ".price", "This cannot be below zero.");
            total = total.add(price.multiply((BigDecimal) line.get("quantity")));
        }
        draft.set("total", total.setScale(Company.decimals(companies.get().currencyCode()), java.math.RoundingMode.HALF_UP));
    }

    void ask(Rec request) {
        var number = request.text("number").equals("Draft") ? numbers.next("PR", request.date("date"), null) : request.text("number");
        var categories = new HashSet<UUID>();
        for (var line : request.lines("lines")) if (line.get("itemId") != null) categories.addAll(items.categoryAndAbove(items.get((UUID) line.get("itemId")).category()));
        boolean free = approvals.ask(REQUEST, request.id(), "Purchase request " + number + ": " + request.text("reason") + ", about " + companies.get().money(request.number("total")),
                new Approvals.Facts(request.number("total"), null, request.link("departmentId"), categories));
        records.getObject().set(REQUEST, request.id(), Map.of("number", number, "state", free ? "APPROVED" : "WAITING"), "asked for");
    }

    @EventListener
    void decided(ApprovalDecided decided) {
        if (!decided.type().equals(REQUEST)) return;
        var request = records.getObject().lock(REQUEST, decided.id());
        if (request.text("state").equals("WAITING")) records.getObject().set(REQUEST, request.id(), Map.of("state", decided.approved() ? "APPROVED" : "DRAFT"), decided.approved() ? "approved" : "not approved");
    }

    void close(Rec request, String state) {
        approvals.drop(REQUEST, request.id());
        records.getObject().set(REQUEST, request.id(), Map.of("state", state), state.equals("DRAFT") ? "taken back" : "cancelled");
    }

    /** One draft order for each supplier. */
    void orderRequest(Rec request) {
        var bySupplier = new LinkedHashMap<UUID, List<Map<String, Object>>>();
        for (var line : request.lines("lines")) {
            if (line.get("supplierId") == null) throw Problem.invalid("Nobody was chosen to buy " + line.get("description") + " from. Ask suppliers for quotes, or take the request back and choose one.");
            var next = new HashMap<String, Object>();
            for (var name : List.of("itemId", "description", "quantity", "unitId", "price")) if (line.get(name) != null) next.put(name, line.get(name));
            bySupplier.computeIfAbsent((UUID) line.get("supplierId"), s -> new ArrayList<>()).add(next);
        }
        bySupplier.forEach((supplier, lines) -> orders.start(supplier, from(request), lines));
        records.getObject().set(REQUEST, request.id(), Map.of("state", "DONE"), "orders started");
    }

    private Map<String, Object> from(Rec request) {
        var values = new HashMap<String, Object>(Map.of("requestId", request.id()));
        for (var name : List.of("departmentId", "costCentreId")) if (request.get(name) != null) values.put(name, request.get(name));
        purposes.copy(request, values);
        if (request.get("neededOn") != null && !request.date("neededOn").isBefore(companies.get().today())) values.put("expectedOn", request.get("neededOn"));
        return values;
    }

    void askSuppliers(Rec request) {
        Actor.withModuleRights(() -> records.getObject().make(QUOTE_REQUEST, Map.of("requestId", request.id(), "lines", request.lines("lines").stream().map(l -> {
            var next = new HashMap<String, Object>();
            for (var name : List.of("itemId", "description", "quantity", "unitId")) next.put(name, l.get(name));
            return next;
        }).toList())));
        records.getObject().set(REQUEST, request.id(), Map.of("state", "DONE"), "quote request started");
    }

    // ---- quotes from suppliers

    void checkQuoteRequest(Draft draft) {
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("state", "DRAFT");
        draft.setIfEmpty("date", companies.get().today());
        if (draft.get("answerBy") != null && draft.date("answerBy").isBefore(draft.date("date"))) draft.problem("answerBy", "This is before the request's own date.");
        lines(draft);
        var seen = new HashSet<Object>();
        for (int i = 0; i < draft.lines("suppliers").size(); i++) {
            var id = (UUID) draft.lines("suppliers").get(i).get("contactId");
            if (id == null) continue;
            if (!seen.add(id)) draft.problem("suppliers." + i + ".contactId", "This supplier is here twice.");
            if (contacts.get(id).blocked()) draft.problem("suppliers." + i + ".contactId", "This supplier is blocked.");
        }
    }

    void sendQuoteRequest(Rec request) {
        if (request.lines("suppliers").isEmpty()) throw Problem.invalidField("suppliers", "Add the suppliers to ask first.");
        var number = numbers.next("RFQ", request.date("date"), null);
        var company = companies.get();
        records.getObject().set(QUOTE_REQUEST, request.id(), Map.of("number", number, "state", "SENT"), "sent");
        for (var supplier : request.lines("suppliers")) {
            var contact = Actor.withModuleRights(() -> records.getObject().get(Contacts.CONTACT, (UUID) supplier.get("contactId")));
            var id = Actor.withModuleRights(() -> records.getObject().make(SUPPLIER_QUOTE, Map.of("quoteRequestId", request.id(), "contactId", supplier.get("contactId"), "lines", request.lines("lines").stream().map(l -> {
                var next = new HashMap<String, Object>();
                for (var name : List.of("itemId", "description", "quantity", "unitId")) next.put(name, l.get(name));
                return next;
            }).toList())));
            if (contact.text("email") != null) openLinks.send(SUPPLIER_QUOTE, id, Duration.ofDays(60), contact.text("email"), "Request for a quote, " + number,
                    "Please tell us your best price and delivery time for the goods in our request " + number + (request.get("answerBy") == null ? "" : ", by " + company.date(request.date("answerBy"))) + ".\nOpen it here. You can answer with a comment:");
        }
    }

    void checkSupplierQuote(Draft draft) {
        draft.setIfEmpty("date", companies.get().today());
        draft.setIfEmpty("state", "WAITING");
        var request = Actor.withModuleRights(() -> records.getObject().get(QUOTE_REQUEST, draft.link("quoteRequestId")));
        draft.set("number", request.text("number") + ", " + contacts.get(draft.link("contactId")).name());
        lines(draft);
        if (!draft.isNew()) {
            if (!draft.before().get("contactId").equals(draft.get("contactId")) || !draft.before().get("quoteRequestId").equals(draft.get("quoteRequestId"))) draft.problem("contactId", "Each quote stays with its supplier and request.");
        } else if (db.fetchOne("SELECT 1 FROM purchasing.supplier_quote WHERE quote_request_id = ?::uuid AND contact_id = ?::uuid LIMIT 1", draft.get("quoteRequestId"), draft.get("contactId")) != null) draft.problem("contactId", "There is already a quote from this supplier.");
        if (!draft.problems().isEmpty()) return;
        // Only what has a price counts: a supplier may leave out what they cannot deliver.
        var priced = new ArrayList<Integer>();
        for (int i = 0; i < draft.lines("lines").size(); i++) {
            var line = draft.lines("lines").get(i);
            if (line.get("price") != null) priced.add(i);
            else for (var name : List.of("amount", "tax")) line.put(name, BigDecimal.ZERO);
        }
        if (priced.isEmpty()) {
            for (var name : List.of("net", "tax", "rounding", "total")) draft.set(name, BigDecimal.ZERO);
            if (draft.text("state").equals("RECEIVED")) draft.set("state", "WAITING");
            return;
        }
        var part = new Draft(null, new HashMap<>(draft.values()));
        part.set("lines", new ArrayList<>(priced.stream().map(i -> draft.lines("lines").get(i)).toList()));
        totals.apply(part, false, line -> false, line -> java.util.Optional.empty());
        part.problems().forEach((field, message) -> {
            var at = field.split("\\.");
            draft.problem(at.length == 3 ? "lines." + priced.get(Integer.parseInt(at[1])) + "." + at[2] : field, message);
        });
        for (var name : List.of("net", "tax", "rounding", "total")) draft.set(name, part.get(name));
        if (draft.text("state").equals("WAITING")) draft.set("state", "RECEIVED");
    }

    /** Makes the order from one quote. The others are kept, so it stays clear why this one was chosen. */
    void choose(Rec quote) {
        var request = Actor.withModuleRights(() -> records.getObject().lock(QUOTE_REQUEST, quote.link("quoteRequestId")));
        if (!request.text("state").equals("SENT")) throw Problem.conflict("Another quote was already chosen.");
        if (quote.get("validUntil") != null && quote.date("validUntil").isBefore(companies.get().today())) throw Problem.invalid("This quote ended on " + companies.get().date(quote.date("validUntil")) + ". Ask the supplier whether it still holds, and change the date.");
        var values = new HashMap<String, Object>(Map.of("quoteId", quote.id(), "taxIncluded", quote.yes("taxIncluded")));
        if (request.get("requestId") != null) values.putAll(from(Actor.withModuleRights(() -> records.getObject().get(REQUEST, request.link("requestId")))));
        if (quote.get("days") != null) values.put("expectedOn", companies.get().today().plusDays((Integer) quote.get("days")));
        if (quote.get("reference") != null) values.put("reference", quote.get("reference"));
        orders.start(quote.link("contactId"), values, quote.lines("lines").stream().filter(l -> l.get("price") != null).map(l -> {
            Map<String, Object> next = new HashMap<>();
            for (var name : List.of("itemId", "description", "quantity", "unitId", "price", "discount", "taxGroupId")) next.put(name, l.get(name));
            return next;
        }).toList());
        for (var id : db.fetch("SELECT id FROM purchasing.supplier_quote WHERE quote_request_id = ?::uuid ORDER BY id", request.id()).getValues(0, UUID.class)) {
            records.getObject().set(SUPPLIER_QUOTE, id, Map.of("state", id.equals(quote.id()) ? "CHOSEN" : "NOT_CHOSEN"), id.equals(quote.id()) ? "chosen, order started" : "not chosen");
        }
        records.getObject().set(QUOTE_REQUEST, request.id(), Map.of("state", "DONE"), "quote chosen");
    }

    void cancelQuoteRequest(Rec request) {
        records.getObject().set(QUOTE_REQUEST, request.id(), Map.of("state", "CANCELLED"), "cancelled");
        for (var id : db.fetch("SELECT id FROM purchasing.supplier_quote WHERE quote_request_id = ?::uuid ORDER BY id", request.id()).getValues(0, UUID.class)) records.getObject().set(SUPPLIER_QUOTE, id, Map.of("state", "NOT_CHOSEN"), "request cancelled");
    }

    // ---- what suppliers charge

    void checkPrice(Draft draft) {
        draft.setIfEmpty("startsOn", companies.get().today());
        draft.setIfEmpty("minQuantity", BigDecimal.ZERO);
        var item = items.get(draft.link("itemId"));
        draft.set("unitId", items.pack(item, draft.link("unitId")).unit());
        draft.set("name", item.name() + ", " + contacts.get(draft.link("contactId")).name());
        if (draft.number("price") != null && draft.number("price").signum() < 0) draft.problem("price", "This cannot be below zero.");
        if (draft.number("minQuantity").signum() < 0) draft.problem("minQuantity", "This cannot be below zero.");
        if (draft.get("days") != null && (Integer) draft.get("days") < 0) draft.problem("days", "This cannot be below zero.");
        if (draft.get("endsOn") != null && draft.date("endsOn").isBefore(draft.date("startsOn"))) draft.problem("endsOn", "This is before the first day.");
    }
}
