package com.modulyard.sales.internal;

import static com.modulyard.platform.reports.Report.*;
import static com.modulyard.sales.Sales.CONTRACT;
import static com.modulyard.sales.Sales.ORDER;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import com.modulyard.catalogue.Goods;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Long-term contracts: an amount and a price for some months. Orders are made from them, by a person or by themselves when a planned part comes near. */
@Component
class Contracts implements Daily {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Notifications notifications;
    private final Company.Current companies;

    Contracts(DSLContext db, ObjectProvider<Records> records, Notifications notifications, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.notifications = notifications;
        this.companies = companies;
    }

    void check(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        if (d.get("startsOn") != null && d.get("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        var items = new HashSet<Object>();
        var lines = d.lines("lines");
        if (lines.isEmpty()) d.problem("lines", "Add what was agreed.");
        for (int i = 0; i < lines.size(); i++) {
            if (!items.add(lines.get(i).get("itemId"))) d.problem("lines." + i + ".itemId", "This item is listed twice.");
            if (lines.get(i).get("quantity") instanceof BigDecimal n && n.signum() <= 0) d.problem("lines." + i + ".quantity", "This must be more than zero.");
            if (lines.get(i).get("price") instanceof BigDecimal n && n.signum() < 0) d.problem("lines." + i + ".price", "This cannot be below zero.");
        }
        var before = new HashMap<Object, Map<String, Object>>();
        if (!d.isNew()) d.before().lines("releases").forEach(r -> before.put(r.get("id"), r));
        var releases = d.lines("releases");
        for (int i = 0; i < releases.size(); i++) {
            var r = releases.get(i);
            if (r.get("itemId") != null && !items.contains(r.get("itemId"))) d.problem("releases." + i + ".itemId", "This item is not in the contract.");
            if (r.get("quantity") instanceof BigDecimal n && n.signum() <= 0) d.problem("releases." + i + ".quantity", "This must be more than zero.");
            if (r.get("date") instanceof LocalDate day && d.get("startsOn") != null && d.get("endsOn") != null && (day.isBefore(d.date("startsOn")) || day.isAfter(d.date("endsOn")))) d.problem("releases." + i + ".date", "This is outside the contract.");
            // What was ordered already stays as it was.
            var old = before.remove(r.get("id"));
            if (old != null && old.get("orderId") != null) for (var name : List.of("date", "itemId", "quantity", "orderId")) r.put(name, old.get(name));
        }
        if (before.values().stream().anyMatch(r -> r.get("orderId") != null)) d.problem("releases", "A part that was ordered stays in the list.");
    }

    private static final String ORDERED = """
            coalesce((SELECT sum(ol.quantity * coalesce((SELECT k.quantity FROM catalogue.item_pack k WHERE k.parent_id = ol.item_id AND k.unit_id = ol.unit_id), 1))
                        FROM sales.sales_order_line ol JOIN sales.sales_order o ON o.id = ol.parent_id WHERE o.contract_id = a.id AND ol.item_id = l.item_id AND o.state <> 'CANCELLED' AND o.archived_at IS NULL), 0)""";

    private record Left(UUID item, BigDecimal left, BigDecimal price) {}

    private Map<UUID, Left> left(UUID contract) {
        var all = new LinkedHashMap<UUID, Left>();
        db.fetch("SELECT l.item_id, l.quantity - " + ORDERED + ", l.price FROM sales.contract a JOIN sales.contract_line l ON l.parent_id = a.id JOIN catalogue.item i ON i.id = l.item_id WHERE a.id = ?::uuid ORDER BY l.position", contract)
                .forEach(r -> all.put(r.get(0, UUID.class), new Left(r.get(0, UUID.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class))));
        return all;
    }

    private UUID order(Rec contract, List<Map<String, Object>> lines, LocalDate on, UUID owner) {
        var more = new HashMap<String, Object>();
        more.put("contractId", contract.id());
        if (on != null) more.put("promisedOn", on);
        if (contract.get("terms") != null) more.put("terms", contract.get("terms"));
        if (contract.values().get("warehouseId") != null) more.put("warehouseId", contract.get("warehouseId"));
        if (owner != null) more.put("ownerId", owner);
        more.put("contactId", contract.get("contactId"));
        // The price was agreed, so no offer takes more off.
        more.put("offers", false);
        more.put("lines", lines);
        return Actor.withModuleRights(() -> records.getObject().make(ORDER, more));
    }

    /** Everything that is left goes on a draft, and the seller takes off what is not needed now. */
    void orderRest(Rec contract) {
        if (contract.date("endsOn").isBefore(companies.get().today()) || contract.date("startsOn").isAfter(companies.get().today())) throw Problem.conflict("The contract does not count today.");
        List<Map<String, Object>> lines = left(contract.id()).values().stream().filter(l -> l.left().signum() > 0).map(l -> Map.<String, Object>of("itemId", l.item(), "quantity", l.left(), "price", l.price())).toList();
        if (lines.isEmpty()) throw Problem.conflict("Everything in this contract is ordered already.");
        order(contract, lines, null, null);
    }

    /** Makes a draft order for each planned part in time, once. */
    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("SELECT a.id FROM sales.contract a WHERE a.state = 'ACTIVE' AND a.archived_at IS NULL AND EXISTS (SELECT 1 FROM sales.contract_release r WHERE r.parent_id = a.id AND r.order_id IS NULL AND r.date - a.days_before <= ?::date) ORDER BY a.id", today).getValues(0, UUID.class)) {
            var contract = records.getObject().lock(CONTRACT, id);
            var prices = left(id);
            var days = new LinkedHashMap<LocalDate, List<Map<String, Object>>>();
            for (var r : contract.lines("releases")) {
                var on = (LocalDate) r.get("date");
                if (r.get("orderId") == null && !on.minusDays((Integer) contract.get("daysBefore")).isAfter(today)) days.computeIfAbsent(on, k -> new ArrayList<>()).add(r);
            }
            var owner = contract.get("personId") == null ? contract.link("ownerId") : contract.link("personId");
            days.forEach((on, parts) -> {
                var order = order(contract, parts.stream().map(p -> Map.<String, Object>of("itemId", p.get("itemId"), "quantity", p.get("quantity"), "price", prices.get((UUID) p.get("itemId")).price())).toList(), on.isBefore(today) ? today : on, owner);
                for (var p : parts) db.execute("UPDATE sales.contract_release SET order_id = ?::uuid WHERE id = ?::uuid", order, p.get("id"));
                if (owner != null) notifications.send(Notifications.Kind.ALERT, List.of(owner), "A draft order from the contract " + contract.text("name") + ": check it and confirm it.", ORDER, order);
            });
        }
        for (var id : db.fetch("SELECT id FROM sales.contract WHERE state = 'ACTIVE' AND archived_at IS NULL AND ends_on < ?::date ORDER BY id", today).getValues(0, UUID.class)) records.getObject().set(CONTRACT, id, Map.of("state", "ENDED"), "ended");
    }

    @Configuration
    static class Types {

        @Bean
        RecordType salesContract(ObjectProvider<Contracts> contracts, ObjectProvider<Goods> goods) {
            var fields = new ArrayList<Field>(List.of(Field.text("name", "Name").asRequired().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).choosingFrom("customer=true").asRequired(), Field.choice("state", "State", "DRAFT", "Draft", "ACTIVE", "Active", "ENDED", "Ended").asReadOnly(),
                    Field.of("startsOn", "From", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("endsOn", "Until", Kind.DATE).asRequired(),
                    Field.lines("lines", "What was agreed", "sales.contract_line", Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired(), Field.of("price", "Price", Kind.MONEY).asRequired()),
                    Field.lines("releases", "When parts of it should come", "sales.contract_release", Field.of("date", "Date", Kind.DATE).asRequired(), Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired(), Field.link("orderId", "Order", ORDER).asReadOnly()),
                    Field.of("daysBefore", "Make the draft order this many days before", Kind.WHOLE_NUMBER).startingWith("7").hiddenInList(), Field.link("personId", "Who confirms the orders", Field.MEMBER).hiddenInList()));
            if (goods.getIfAvailable() != null) fields.add(Field.link("warehouseId", "From warehouse", goods.getObject().placeType()).hiddenInList());
            fields.add(Field.of("terms", "Terms", Kind.LONG_TEXT).hiddenInList());
            return new RecordType(CONTRACT, "Customer contract", "Customer contracts", "sales.contract", "name", fields.toArray(Field[]::new)).sortedBy("endsOn").beforeSave(d -> contracts.getObject().check(d))
                    .lockedWhen(r -> r.is("state", "ENDED") ? Optional.of("This contract has ended.") : Optional.empty()).printed(r -> "Customer contract", r -> null, "state", "daysBefore", "personId", "warehouseId", "releases.orderId", "ownerId")
                    .action(new Action("start", "Start", SalesTypes.CONFIRM, true, r -> r.is("state", "DRAFT"), r -> contracts.getObject().state(r, "ACTIVE", "started")))
                    .action(new Action("order", "Order what is left", SalesTypes.CONFIRM, false, r -> r.is("state", "ACTIVE"), r -> contracts.getObject().orderRest(r)))
                    .action(new Action("end", "End it now", SalesTypes.CONFIRM, true, r -> r.is("state", "ACTIVE"), r -> contracts.getObject().state(r, "ENDED", "ended")));
        }

        @Bean
        Report salesContractsReport(DSLContext db, Company.Current companies) {
            return new Report("sales.contracts", "Customer contracts", "What was agreed, what is ordered from it, and what is left. Amounts are in the unit of the item. Drafts count as ordered.", SalesTypes.REPORTS, List.of(Field.link("customer", "Customer", Contacts.CONTACT)), a -> {
                var sheet = sheet(text("Contract"), text("Customer"), text("Item"), date("Until"), number("Agreed"), number("Ordered"), number("Left"), money("Price"));
                var actor = Actor.current();
                var scope = com.modulyard.platform.records.RecordScope.forOwner("a", actor.require(CONTRACT + ".view"), actor.userId());
                var args = new ArrayList<Object>();
                args.add(a.link("customer"));
                args.add(a.link("customer"));
                args.addAll(scope.parameters());
                for (var r : db.fetch("SELECT a.id, a.name, c.name, i.name, a.ends_on, l.quantity, " + ORDERED + ", l.price FROM sales.contract a JOIN sales.contract_line l ON l.parent_id = a.id JOIN catalogue.item i ON i.id = l.item_id JOIN contacts.contact c ON c.id = a.contact_id"
                        + " WHERE a.state = 'ACTIVE' AND a.archived_at IS NULL AND (?::uuid IS NULL OR c.id = ?::uuid)" + scope.sql()
                        + " ORDER BY a.ends_on, a.name, l.position", args.toArray())) {
                    BigDecimal agreed = r.get(5, BigDecimal.class), ordered = r.get(6, BigDecimal.class);
                    sheet.row(0, "/r/" + CONTRACT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4, LocalDate.class), agreed, ordered, agreed.subtract(ordered), r.get(7, BigDecimal.class));
                }
                return sheet.done();
            });
        }
    }

    void state(Rec contract, String state, String word) { records.getObject().set(CONTRACT, contract.id(), Map.of("state", state), word); }
}
