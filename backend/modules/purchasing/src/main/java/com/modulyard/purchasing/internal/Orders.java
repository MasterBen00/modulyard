package com.modulyard.purchasing.internal;

import static com.modulyard.purchasing.Purchasing.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.OrderLinks.Sum;
import com.modulyard.accounting.OrderLinks.ToBill;
import com.modulyard.accounting.Totals;
import com.modulyard.catalogue.Goods;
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
import com.modulyard.platform.Versions;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Purchase orders, from a draft to everything received and billed. */
@Component
class Orders implements com.modulyard.catalogue.SupplierReturns {

    static final int AFTER_LINKS = OrderLinks.FIRST + 10;
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    /** @param morningOrdersFor who gets draft orders for low stock each morning, or null; @param morningOrdersName only for the screen; @param budgetCheck stops orders that go over a budget */
    record Limits(BigDecimal over, BigDecimal under, BigDecimal price, UUID morningOrdersFor, String morningOrdersName, Boolean budgetCheck) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<OrderLinks> links;
    private final ObjectProvider<Goods> goods;
    private final ObjectProvider<Versions> versions;
    private final Totals totals;
    private final SupplierPrices prices;
    private final SupplierPapers papers;
    private final ItemLookup items;
    private final ContactLookup contacts;
    private final Approvals approvals;
    private final OpenLinks openLinks;
    private final Numbers numbers;
    private final Company.Current companies;
    private final ApplicationEventPublisher events;
    private final OrderBudgets budgets;
    private final Purposes purposes;
    private final com.modulyard.platform.History history;

    Orders(Purposes purposes, SupplierPapers papers, DSLContext db, ObjectProvider<Records> records, ObjectProvider<OrderLinks> links, ObjectProvider<Goods> goods, ObjectProvider<Versions> versions, Totals totals, SupplierPrices prices, ItemLookup items, ContactLookup contacts,
            Approvals approvals, OpenLinks openLinks, Numbers numbers, Company.Current companies, ApplicationEventPublisher events, OrderBudgets budgets, com.modulyard.platform.History history) {
        this.purposes = purposes;
        this.budgets = budgets;
        this.history = history;
        this.papers = papers;
        this.db = db;
        this.records = records;
        this.links = links;
        this.goods = goods;
        this.versions = versions;
        this.totals = totals;
        this.prices = prices;
        this.items = items;
        this.contacts = contacts;
        this.approvals = approvals;
        this.openLinks = openLinks;
        this.numbers = numbers;
        this.companies = companies;
        this.events = events;
    }

    Limits limits() {
        var row = db.fetchOne("SELECT s.over_percent, s.under_percent, s.price_percent, s.morning_orders_for, u.name, s.budget_check FROM purchasing.settings s LEFT JOIN platform.app_user u ON u.id = s.morning_orders_for");
        return row == null ? new Limits(ZERO, ZERO, ZERO, null, null, false) : new Limits(row.get(0, BigDecimal.class), row.get(1, BigDecimal.class), row.get(2, BigDecimal.class), row.get(3, UUID.class), row.get(4, String.class), row.get(5, Boolean.class));
    }

    static BigDecimal plus(BigDecimal amount, BigDecimal percent) {
        return amount.add(amount.multiply(percent).movePointLeft(2));
    }

    /** Goods go through the stock module when there is one. Everything else is confirmed by a person. */
    private boolean stocked(Map<String, Object> line) {
        return goods.getIfAvailable() != null && line.get("itemId") != null && items.get((UUID) line.get("itemId")).stocked();
    }

    private Map<UUID, Sum> sums(Rec order) {
        return links.getObject().sums(order.id(), order.lines("lines"));
    }

    // ---- the draft

    void check(Draft draft) {
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("state", "DRAFT");
        draft.setIfEmpty("versionNumber", 0);
        draft.setIfEmpty("date", companies.get().today());
        var date = draft.date("date");
        if (draft.get("expectedOn") != null && draft.date("expectedOn").isBefore(date)) draft.problem("expectedOn", "This is before the order's own date.");
        purposes.check(draft);
        purposes.checkStraight(draft);
        var contact = contacts.get(draft.link("contactId"));
        if (contact.blocked()) draft.problem("contactId", "This supplier is blocked" + (contact.blockReason() == null ? "." : ": " + contact.blockReason()));
        totals.apply(draft, false, line -> false, line -> prices.priceOf(contact.id(), line, date));
        if (draft.isNew() || (Integer) draft.get("versionNumber") == 0) return;
        // The order was already with the supplier, so what happened since must still fit.
        var before = draft.before();
        if (!before.get("contactId").equals(draft.get("contactId"))) draft.problem("contactId", "An order stays with its supplier. Cancel it and make a new one.");
        var sums = sums(before);
        for (var old : before.lines("lines")) {
            var sum = sums.get(old.get("id"));
            var least = sum.moved().max(sum.netBilled().add(sum.billing()));
            if (least.signum() == 0) continue;
            int at = -1;
            for (int i = 0; i < draft.lines("lines").size(); i++) if (old.get("id").equals(draft.lines("lines").get(i).get("id"))) at = i;
            if (at < 0) draft.problem("lines", old.get("description") + " was already received or billed, so its line must stay.");
            else {
                var now = draft.lines("lines").get(at);
                if (((BigDecimal) now.get("quantity")).compareTo(least) < 0) draft.problem("lines." + at + ".quantity", companies.get().number(least) + " were already received or billed.");
                if (!Objects.equals(now.get("itemId"), old.get("itemId")) || !Objects.equals(now.get("unitId"), old.get("unitId"))) draft.problem("lines." + at + ".itemId", "This was already received or billed. Use another line.");
            }
        }
    }

    // ---- ordering

    void order(Rec order) {
        papers.mayOrder(order.link("contactId"));
        var missing = Boolean.TRUE.equals(limits().budgetCheck()) ? budgets.missing(order) : null;
        if (missing != null) {
            if (!Actor.current().can(PurchasingTypes.OVER_BUDGET)) throw Problem.conflict("This is " + missing + ". Order less, or ask someone who may go over a budget.");
            history.add(ORDER, order.id(), "went over the budget: " + missing);
        }
        var approved = order.number("approvedTotal");
        if (approved != null && order.number("total").compareTo(approved) <= 0) {
            ordered(order);
            return;
        }
        var categories = new HashSet<UUID>();
        for (var line : order.lines("lines")) if (line.get("itemId") != null) categories.addAll(items.categoryAndAbove(items.get((UUID) line.get("itemId")).category()));
        var title = "Purchase order for " + order.labels().get("contactId") + ", " + companies.get().money(order.number("total")) + (missing == null ? "" : ". Over the budget: " + missing);
        if (approvals.ask(ORDER, order.id(), title, new Approvals.Facts(order.number("total"), null, order.link("departmentId"), categories))) ordered(order);
        else records.getObject().set(ORDER, order.id(), Map.of("state", "WAITING"), "asked for approval");
    }

    @EventListener
    void decided(ApprovalDecided decided) {
        if (!decided.type().equals(ORDER)) return;
        var order = records.getObject().lock(ORDER, decided.id());
        if (!order.text("state").equals("WAITING")) return;
        if (decided.approved()) ordered(order);
        else records.getObject().set(ORDER, order.id(), Map.of("state", "DRAFT"), "not approved");
    }

    private void ordered(Rec order) {
        var number = order.text("number").equals("Draft") ? numbers.next("PO", order.date("date"), order.link("branchId")) : order.text("number");
        int version = (Integer) order.get("versionNumber") + 1;
        records.getObject().set(ORDER, order.id(), Map.of("number", number, "state", "ORDERED", "versionNumber", version, "approvedTotal", order.number("total")), version == 1 ? "ordered" : "ordered again");
        versions.getObject().keep(ORDER, order.id());
        // An earlier version may still wait for goods. One receipt for what is left replaces it.
        cancelWaiting(order, OrderLinks.MOVED);
        var sums = sums(order);
        var left = order.lines("lines").stream().filter(l -> stocked(l) && ((BigDecimal) l.get("quantity")).compareTo(sums.get(l.get("id")).moved()) > 0).toList();
        if (!left.isEmpty()) move(order, number, Goods.Way.RECEIVE, OrderLinks.MOVED, left, l -> ((BigDecimal) l.get("quantity")).subtract(sums.get(l.get("id")).moved()));
        refresh(order.id(), null);
    }

    private void move(Rec order, String number, Goods.Way way, String kind, List<Map<String, Object>> lines, java.util.function.Function<Map<String, Object>, BigDecimal> quantity) {
        var date = way == Goods.Way.RECEIVE && order.get("expectedOn") != null ? order.date("expectedOn") : companies.get().today();
        // A receipt is dated when the goods come, which is never later than the day someone receives them.
        var started = goods.getObject().start(new Goods.Order(way, order.link("contactId"), date, order.link("warehouseId"), number, order.text("reference"), null, false,
                lines.stream().map(l -> new Goods.Line((UUID) l.get("itemId"), (UUID) l.get("unitId"), quantity.apply(l), totals.unitCost(l, order.yes("taxIncluded")))).toList()));
        for (int i = 0; i < lines.size(); i++) links.getObject().add(ORDER, order.id(), lines.get(i), kind, started.type(), started.id(), started.lines().get(i), quantity.apply(lines.get(i)));
    }

    private void cancelWaiting(Rec order, String way) {
        links.getObject().ofOrder(order.id()).stream().filter(l -> l.state().equals("WAITING") && l.way().equals(way)).map(l -> List.of(l.type(), l.document())).distinct().forEach(d -> {
            if (d.get(0).equals(SERVICE_RECEIPT)) {
                records.getObject().set(SERVICE_RECEIPT, (UUID) d.get(1), Map.of("state", "CANCELLED"), "cancelled");
                events.publishEvent(new Goods.Done(SERVICE_RECEIPT, (UUID) d.get(1), "", companies.get().today(), true, null, List.of()));
            } else goods.getObject().cancel((String) d.get(0), (UUID) d.get(1));
        });
    }

    /** Whether goods are still to come. */
    boolean comes(Rec order) {
        return links.getObject().ofOrder(order.id()).stream().anyMatch(l -> l.state().equals("WAITING") && l.way().equals(OrderLinks.MOVED) && !l.type().equals(SERVICE_RECEIPT));
    }

    /** Everything that was still to come is now with the customer. */
    void there(Rec order) {
        links.getObject().ofOrder(order.id()).stream().filter(l -> l.state().equals("WAITING") && l.way().equals(OrderLinks.MOVED) && !l.type().equals(SERVICE_RECEIPT)).map(l -> List.of(l.type(), l.document())).distinct()
                .forEach(d -> goods.getObject().finish((String) d.get(0), (UUID) d.get(1)));
    }

    void startChange(Rec order) {
        records.getObject().set(ORDER, order.id(), Map.of("state", "DRAFT"), "opened to change");
    }

    void withdraw(Rec order) {
        approvals.drop(ORDER, order.id());
        records.getObject().set(ORDER, order.id(), Map.of("state", "DRAFT"), "taken back");
    }

    void send(Rec order) {
        var contact = records.getObject().get(Contacts.CONTACT, order.link("contactId"));
        openLinks.send(ORDER, order.id(), Duration.ofDays(90), contact.text("email"), "Purchase order " + order.text("number"),
                "Please find our purchase order " + order.text("number") + (order.get("expectedOn") == null ? "" : ", wanted by " + companies.get().date(order.date("expectedOn"))) + ".\nOpen it here to read it and to confirm it:");
        records.getObject().set(ORDER, order.id(), Map.of(), "sent to " + contact.text("email"));
    }

    void confirmed(Rec order, String who) {
        records.getObject().set(ORDER, order.id(), Map.of("confirmedOn", companies.get().today()), who == null ? "supplier confirmed" : "confirmed by " + who);
    }

    void close(Rec order) {
        cancelWaiting(order, OrderLinks.MOVED);
        records.getObject().set(ORDER, order.id(), Map.of("state", "DONE"), "closed");
    }

    void cancel(Rec order) {
        var sums = sums(order);
        if (sums.values().stream().anyMatch(s -> s.kept().signum() > 0 || s.netBilled().signum() > 0)) throw Problem.conflict("Something was already received or billed. Close the order instead, so nothing more is expected, and return what you do not want.");
        approvals.drop(ORDER, order.id());
        cancelWaiting(order, OrderLinks.MOVED);
        cancelWaiting(order, OrderLinks.BACK);
        for (var draft : links.getObject().ofOrder(order.id()).stream().filter(l -> l.state().equals("WAITING") && l.way().equals(OrderLinks.BILLED)).map(OrderLinks.Link::document).distinct().toList()) {
            Actor.withModuleRights(() -> { records.getObject().archive(Accounting.BILL, draft, true); return null; });
        }
        records.getObject().set(ORDER, order.id(), Map.of("state", "CANCELLED"), "cancelled");
    }

    // ---- services

    boolean hasServices(Rec order) {
        return order.lines("lines").stream().anyMatch(l -> !stocked(l));
    }

    void startService(Rec order) {
        var sums = sums(order);
        var left = order.lines("lines").stream().filter(l -> !stocked(l) && ((BigDecimal) l.get("quantity")).compareTo(sums.get(l.get("id")).moved().add(sums.get(l.get("id")).moving())) > 0).toList();
        if (left.isEmpty()) throw Problem.conflict("Everything is confirmed already, or waits to be confirmed.");
        var asker = order.get("requestId") == null ? null : Actor.withModuleRights(() -> records.getObject().get(REQUEST, order.link("requestId"))).link("ownerId");
        var by = asker != null ? asker : order.get("ownerId") != null ? order.link("ownerId") : Actor.current().userId();
        java.util.function.Function<Map<String, Object>, BigDecimal> open = l -> ((BigDecimal) l.get("quantity")).subtract(sums.get(l.get("id")).moved()).subtract(sums.get(l.get("id")).moving());
        Actor.withModuleRights(() -> {
            var id = records.getObject().make(SERVICE_RECEIPT, Map.of("orderId", order.id(), "contactId", order.get("contactId"), "confirmById", by, "lines", left.stream().map(l -> Map.of("description", l.get("description"), "quantity", open.apply(l))).toList()));
            var made = records.getObject().get(SERVICE_RECEIPT, id).lines("lines");
            for (int i = 0; i < left.size(); i++) links.getObject().add(ORDER, order.id(), left.get(i), OrderLinks.MOVED, SERVICE_RECEIPT, id, (UUID) made.get(i).get("id"), open.apply(left.get(i)));
            return null;
        });
    }

    void checkService(Draft draft) {
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("state", "WAITING");
        draft.setIfEmpty("date", companies.get().today());
        if (draft.isNew()) return;
        var before = draft.before().lines("lines");
        if (before.size() != draft.lines("lines").size() || !draft.lines("lines").stream().map(l -> l.get("id")).toList().equals(before.stream().map(l -> l.get("id")).toList())) draft.problem("lines", "The lines come from the order. Enter 0 for what is not finished.");
        for (int i = 0; i < draft.lines("lines").size(); i++) if (((BigDecimal) draft.lines("lines").get(i).get("quantity")).signum() < 0) draft.problem("lines." + i + ".quantity", "This cannot be below zero.");
    }

    void confirmService(Rec receipt) {
        var actor = Actor.current();
        if (!receipt.get("confirmById").equals(actor.userId()) && !actor.can(Approvals.ANY)) throw Problem.notAllowed("Only " + receipt.labels().get("confirmById") + " can confirm this, because they asked for it.");
        var order = Actor.withModuleRights(() -> records.getObject().lock(ORDER, receipt.link("orderId")));
        var number = numbers.next("SR", receipt.date("date"), order.link("branchId"));
        records.getObject().set(SERVICE_RECEIPT, receipt.id(), Map.of("number", number, "state", "DONE"), "confirmed");
        var byLine = new HashMap<UUID, UUID>();
        for (var link : links.getObject().ofDocument(receipt.id())) byLine.put(link.documentLine(), link.line());
        events.publishEvent(new Goods.Done(SERVICE_RECEIPT, receipt.id(), number, receipt.date("date"), false, null, receipt.lines("lines").stream().map(l -> {
            var ordered = order.lines("lines").stream().filter(o -> o.get("id").equals(byLine.get(l.get("id")))).findFirst().orElseThrow();
            var quantity = (BigDecimal) l.get("quantity");
            return new Goods.DoneLine((UUID) l.get("id"), (UUID) ordered.get("itemId"), quantity.multiply(links.getObject().size(ordered)), quantity.multiply(totals.unitCost(ordered, order.yes("taxIncluded"))), null);
        }).toList()));
    }

    // ---- what came of it

    @EventListener
    @Order(AFTER_LINKS)
    void moved(Goods.Done done) {
        var linked = links.getObject().ofDocument(done.id()).stream().filter(l -> l.orderType().equals(ORDER)).toList();
        for (var id : linked.stream().map(OrderLinks.Link::order).distinct().toList()) {
            boolean back = linked.stream().anyMatch(l -> l.way().equals(OrderLinks.BACK));
            var order = refresh(id, done.cancelled() ? null : back ? "goods returned" : "received");
            if (done.cancelled()) continue;
            var sums = sums(order);
            if (back) {
                expectCredit(order, sums);
                continue;
            }
            var limits = limits();
            boolean enough = true;
            for (var line : order.lines("lines")) {
                var ordered = (BigDecimal) line.get("quantity");
                var moved = sums.get(line.get("id")).moved();
                if (moved.compareTo(plus(ordered, limits.over())) > 0) {
                    throw Problem.invalid(companies.get().number(moved) + " of " + line.get("description") + " is more than the " + companies.get().number(ordered) + " that were ordered. Change the order first, or send the rest back.");
                }
                if (linked.stream().anyMatch(l -> l.line().equals(line.get("id"))) && moved.compareTo(plus(ordered, limits.under().negate())) < 0) enough = false;
            }
            if (enough && done.restId() != null) goods.getObject().cancel(done.type(), done.restId());
            if (!done.type().equals(SERVICE_RECEIPT) && order.get("salesOrderId") != null && order.yes("straight")) {
                purposes.sales().brought(order.link("salesOrderId"), done.type(), done.id(), done.lines().stream().filter(l -> l.quantity().signum() > 0)
                        .map(l -> new com.modulyard.platform.BoughtFor.Brought(l.item(), l.quantity(), goods.getObject().moved(done.id(), l.item()))).toList());
            }
        }
    }

    @EventListener
    @Order(AFTER_LINKS)
    void billed(com.modulyard.accounting.DocumentPosted posted) {
        links.getObject().ofDocument(posted.id()).stream().filter(l -> l.orderType().equals(ORDER)).map(OrderLinks.Link::order).distinct().toList().forEach(id -> refresh(id, "billed"));
    }

    /** Shows on the order what happened to it, and finishes it once everything is here and billed. */
    private Rec refresh(UUID id, String action) {
        var order = Actor.withModuleRights(() -> records.getObject().lock(ORDER, id));
        var sums = sums(order);
        var under = limits().under().negate();
        boolean all = true;
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : order.lines("lines")) {
            var sum = sums.get(line.get("id"));
            var next = new LinkedHashMap<>(line);
            next.put("received", empty(sum.moved()));
            next.put("returned", empty(sum.back()));
            next.put("billed", empty(sum.netBilled()));
            lines.add(next);
            if (sum.moved().compareTo(plus((BigDecimal) line.get("quantity"), under)) < 0 || sum.netBilled().compareTo(sum.kept()) < 0) all = false;
        }
        var values = new HashMap<String, Object>(Map.of("lines", lines));
        if (all && order.text("state").equals("ORDERED")) values.put("state", "DONE");
        boolean here = order.lines("lines").stream().allMatch(l -> sums.get(l.get("id")).moved().compareTo(plus((BigDecimal) l.get("quantity"), under)) >= 0), before = order.lines("lines").stream().allMatch(l -> l.get("received") != null && ((BigDecimal) l.get("received")).compareTo(plus((BigDecimal) l.get("quantity"), under)) >= 0);
        if (here && !before) purposes.arrived(order);
        records.getObject().set(ORDER, id, values, action == null ? "updated" : action);
        return Actor.withModuleRights(() -> records.getObject().get(ORDER, id));
    }

    private static BigDecimal empty(BigDecimal n) { return n.signum() == 0 ? null : n; }

    // ---- bills and returns

    private static Map<String, Object> copy(Map<String, Object> line, BigDecimal quantity) {
        var values = new LinkedHashMap<String, Object>();
        for (var name : List.of("itemId", "description", "unitId", "price", "discount", "taxGroupId")) values.put(name, line.get(name));
        values.put("quantity", quantity);
        return values;
    }

    private Map<String, Object> header(Rec order) {
        var values = new HashMap<String, Object>();
        for (var name : List.of("contactId", "branchId", "taxIncluded")) values.put(name, order.get(name));
        return values;
    }

    /** Starts a bill for what is here and not billed yet. */
    void bill(Rec order) {
        var sums = sums(order);
        var lines = new ArrayList<ToBill>();
        for (var line : order.lines("lines")) {
            var sum = sums.get(line.get("id"));
            var open = sum.kept().subtract(sum.netBilled()).subtract(sum.billing());
            if (open.signum() <= 0) continue;
            var values = copy(line, open);
            if (values.get("costCentreId") == null) values.put("costCentreId", order.get("costCentreId"));
            lines.add(new ToBill((UUID) line.get("id"), values));
        }
        if (lines.isEmpty()) throw Problem.conflict("Nothing waits to be billed. Receive the goods or confirm the work first.");
        links.getObject().bill(ORDER, order.id(), Accounting.BILL, header(order), lines);
        records.getObject().set(ORDER, order.id(), Map.of(), "bill started");
    }

    void startReturn(Rec order) {
        var sums = sums(order);
        java.util.function.Function<Map<String, Object>, BigDecimal> kept = l -> sums.get(l.get("id")).kept().subtract(sums.get(l.get("id")).goingBack());
        var lines = order.lines("lines").stream().filter(l -> stocked(l) && kept.apply(l).signum() > 0).toList();
        if (lines.isEmpty()) throw Problem.conflict("There is nothing here to send back.");
        move(order, order.text("number"), Goods.Way.SUPPLIER_RETURN, OrderLinks.BACK, lines, kept);
        records.getObject().set(ORDER, order.id(), Map.of(), "return started");
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public boolean sendBack(UUID receipt, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots, String reference) {
        var came = links.getObject().ofDocument(receipt).stream().filter(l -> l.orderType().equals(ORDER) && l.way().equals(OrderLinks.MOVED) && l.state().equals("DONE")).toList();
        for (var id : came.stream().map(OrderLinks.Link::order).distinct().toList()) {
            var order = Actor.withModuleRights(() -> records.getObject().lock(ORDER, id));
            var sums = sums(order);
            var back = new ArrayList<Goods.Line>();
            var from = new ArrayList<UUID>();
            var left = quantity;
            var numbers = new ArrayList<>(lots);
            boolean each = lots.size() > 1;
            for (var line : order.lines("lines")) {
                if (left.signum() == 0 || !item.equals(line.get("itemId")) || came.stream().noneMatch(l -> line.get("id").equals(l.line()))) continue;
                var sum = sums.get(line.get("id"));
                var some = sum.kept().subtract(sum.goingBack()).multiply(links.getObject().size(line)).setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros().min(left);
                if (some.signum() <= 0) continue;
                var mine = each ? List.copyOf(numbers.subList(0, some.intValueExact())) : lots;
                if (each) numbers.subList(0, mine.size()).clear();
                back.add(new Goods.Line(item, null, some, null, mine));
                from.add((UUID) line.get("id"));
                left = left.subtract(some);
            }
            if (left.signum() > 0) continue;
            var started = goods.getObject().start(new Goods.Order(Goods.Way.SUPPLIER_RETURN, order.link("contactId"), companies.get().today(), warehouse, order.text("number"), reference, null, false, back));
            // The link counts in the item's own unit, which is what a line without a pack has.
            for (int i = 0; i < back.size(); i++) links.getObject().add(ORDER, id, Map.of("id", from.get(i), "itemId", item), OrderLinks.BACK, started.type(), started.id(), started.lines().get(i), back.get(i).quantity());
            goods.getObject().finish(started.type(), started.id());
            return true;
        }
        return false;
    }

    /** The supplier owes us a credit for what was billed but sent back. A draft waits for their number. */
    private void expectCredit(Rec order, Map<UUID, Sum> sums) {
        var lines = new ArrayList<ToBill>();
        for (var line : order.lines("lines")) {
            var sum = sums.get(line.get("id"));
            var owed = sum.netBilled().subtract(sum.crediting()).subtract(sum.kept()).min(sum.back());
            if (owed.signum() > 0) lines.add(new ToBill((UUID) line.get("id"), copy(line, owed)));
        }
        if (lines.isEmpty()) return;
        var values = header(order);
        values.put("kind", "CREDIT");
        links.getObject().ofOrder(order.id()).stream().filter(l -> l.way().equals(OrderLinks.BILLED) && l.state().equals("DONE")).reduce((a, b) -> b).ifPresent(l -> values.put("againstId", l.document()));
        values.put("note", "For goods we sent back on order " + order.text("number") + ". Enter the supplier's number when their credit note arrives, then post it.");
        links.getObject().bill(ORDER, order.id(), Accounting.BILL, values, lines);
    }

    // ---- quick orders

    /** Makes a draft order. Lines without a price take the supplier's own. */
    UUID start(UUID contact, Map<String, Object> more, Collection<Map<String, Object>> lines) {
        var values = new HashMap<>(more);
        values.put("contactId", contact);
        values.put("lines", List.copyOf(lines));
        return Actor.withModuleRights(() -> records.getObject().make(ORDER, values));
    }

    LocalDate today() { return companies.get().today(); }
}
