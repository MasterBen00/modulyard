package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.DocumentCheck;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.OrderLinks.Sum;
import com.modulyard.accounting.OrderLinks.ToBill;
import com.modulyard.accounting.Settlements;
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
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Sales orders, from a draft to everything delivered, billed and, if needed, put right again. */
@Component
class Orders implements DocumentCheck {

    static final int AFTER_LINKS = OrderLinks.FIRST + 10;
    private static final BigDecimal ZERO = BigDecimal.ZERO, HUNDRED = BigDecimal.valueOf(100);

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<OrderLinks> links;
    private final ObjectProvider<Goods> goods;
    private final ObjectProvider<Versions> versions;
    private final ObjectProvider<Settlements> settlements;
    private final SalesRules rules;
    private final ItemLookup items;
    private final ContactLookup contacts;
    private final Ledger ledger;
    private final Approvals approvals;
    private final OpenLinks openLinks;
    private final Numbers numbers;
    private final Company.Current companies;
    private final List<com.modulyard.platform.TransactionControl> controls;

    Orders(DSLContext db, ObjectProvider<Records> records, ObjectProvider<OrderLinks> links, ObjectProvider<Goods> goods, ObjectProvider<Versions> versions, ObjectProvider<Settlements> settlements, SalesRules rules, ItemLookup items,
            ContactLookup contacts, Ledger ledger, Approvals approvals, OpenLinks openLinks, Numbers numbers, Company.Current companies,
            List<com.modulyard.platform.TransactionControl> controls) {
        this.db = db;
        this.records = records;
        this.links = links;
        this.goods = goods;
        this.versions = versions;
        this.settlements = settlements;
        this.rules = rules;
        this.items = items;
        this.contacts = contacts;
        this.ledger = ledger;
        this.approvals = approvals;
        this.openLinks = openLinks;
        this.numbers = numbers;
        this.companies = companies;
        this.controls = controls;
    }

    /** Only goods that the stock module counts are delivered. Everything else is only billed. */
    boolean delivered(Map<String, Object> line) {
        return goods.getIfAvailable() != null && line.get("itemId") != null && items.get((UUID) line.get("itemId")).stocked();
    }

    Map<UUID, Sum> sums(Rec order) {
        return links.getObject().sums(order.id(), order.lines("lines"));
    }

    List<UUID> invoiceIds(UUID order) {
        var invoices = new LinkedHashSet<UUID>();
        for (var link : links.getObject().ofOrder(order)) {
            if (link.orderType().equals(ORDER) && link.type().equals(Accounting.INVOICE) && link.state().equals("DONE")) invoices.add(link.document());
        }
        invoices.addAll(db.fetch("SELECT invoice_id FROM sales.deposit WHERE order_id = ?::uuid ORDER BY invoice_id", order).getValues(0, UUID.class));
        return List.copyOf(invoices);
    }

    private static BigDecimal quantity(Map<String, Object> line) { return (BigDecimal) line.get("quantity"); }
    private static BigDecimal empty(BigDecimal n) { return n.signum() == 0 ? null : n; }
    private Rec get(UUID id) { return Actor.withModuleRights(() -> records.getObject().get(ORDER, id)); }
    private Rec lock(UUID id) { return Actor.withModuleRights(() -> records.getObject().lock(ORDER, id)); }

    // ---- the draft

    void check(Draft draft) {
        rules.common(draft);
        if (draft.get("promisedOn") != null && draft.date("promisedOn").isBefore(draft.date("date"))) draft.problem("promisedOn", "This is before the order's own date.");
        if (draft.isNew() && draft.get("address") == null) draft.set("address", rules.deliveryAddress(draft.link("contactId")));
        var plan = draft.lines("milestones");
        if (draft.text("billing").equals("MILESTONES")) {
            var sum = plan.stream().map(m -> m.get("percent") == null ? ZERO : (BigDecimal) m.get("percent")).reduce(ZERO, BigDecimal::add);
            for (int i = 0; i < plan.size(); i++) if (plan.get(i).get("percent") != null && ((BigDecimal) plan.get(i).get("percent")).signum() <= 0) draft.problem("milestones." + i + ".percent", "This must be more than zero.");
            if (sum.compareTo(HUNDRED) != 0) draft.problem("milestones", "The milestones must add up to 100%. They add up to " + companies.get().number(sum) + "%.");
        } else if (!plan.isEmpty()) draft.problem("milestones", "Choose \"At milestones\" for when to send invoices, or remove these.");
        if (draft.isNew() || (Integer) draft.get("versionNumber") == 0) return;
        var before = draft.before();
        if (!before.get("contactId").equals(draft.get("contactId"))) draft.problem("contactId", "An order stays with its customer. Cancel it and make a new one.");
        var sums = sums(before);
        for (var old : before.lines("lines")) {
            var sum = sums.get(old.get("id"));
            var least = sum.moved().max(sum.netBilled().add(sum.back()));
            if (least.signum() == 0) continue;
            int at = -1;
            for (int i = 0; i < draft.lines("lines").size(); i++) if (old.get("id").equals(draft.lines("lines").get(i).get("id"))) at = i;
            if (at < 0) draft.problem("lines", old.get("description") + " was already delivered or billed, so its line must stay.");
            else {
                var now = draft.lines("lines").get(at);
                if (quantity(now).compareTo(least) < 0) draft.problem("lines." + at + ".quantity", companies.get().number(least) + " were already delivered or billed.");
                if (!Objects.equals(now.get("itemId"), old.get("itemId")) || !Objects.equals(now.get("unitId"), old.get("unitId"))) draft.problem("lines." + at + ".itemId", "This was already delivered or billed. Use another line.");
            }
        }
        if (sums.values().stream().anyMatch(s -> s.billed().signum() > 0) && !before.get("billing").equals(draft.get("billing"))) draft.problem("billing", "An invoice was already sent, so this stays.");
        for (var old : before.lines("milestones")) if (old.get("invoiceId") != null && plan.stream().noneMatch(m -> old.get("id").equals(m.get("id")) && ((BigDecimal) old.get("percent")).compareTo((BigDecimal) m.get("percent")) == 0)) draft.problem("milestones", "\"" + old.get("name") + "\" was already billed, so it stays.");
    }

    // ---- confirming

    /** @return why this customer should not get more on credit now, or null */
    String creditProblem(UUID contact, UUID order, BigDecimal total) {
        var c = companies.get();
        var info = contacts.get(contact);
        var pool = contacts.creditPool(contact);
        var late = rules.settings().overdueDays();
        var earliest = late == null ? LocalDate.of(1900, 1, 1) : c.today().minusDays(late);
        var group = pool == null ? List.of(contact) : pool.contacts();
        var standing = settlements.getObject().customer(group, earliest);
        var why = new ArrayList<String>();
        if (pool != null && pool.account().blocked()) why.add("The shared credit account is blocked.");
        if (standing.overdue().signum() > 0) why.add(c.money(standing.overdue()) + " is overdue, the oldest since " + c.date(standing.oldest()) + ".");
        if (info.creditLimit() != null && (pool == null || !contact.equals(pool.account().id()))) {
            var own = pool == null ? standing : settlements.getObject().customer(contact, earliest);
            var all = own.owed().add(unbilled(List.of(contact), order)).add(total);
            if (all.compareTo(info.creditLimit()) > 0) why.add("With this order they would owe " + c.money(all) + ", and their limit is " + c.money(info.creditLimit()) + ".");
        }
        if (pool != null) {
            var all = standing.owed().add(unbilled(group, order)).add(total);
            if (all.compareTo(pool.account().creditLimit()) > 0)
                why.add("The account and its sites would owe " + c.money(all) + ", and their shared limit is " + c.money(pool.account().creditLimit()) + ".");
        }
        return why.isEmpty() ? null : String.join(" ", why);
    }

    private BigDecimal unbilled(List<UUID> customers, UUID order) {
        return db.fetchSingle("""
                SELECT coalesce(sum(l.amount * greatest(l.quantity - coalesce(l.billed, 0) - coalesce(l.returned, 0), 0) / l.quantity * CASE WHEN o.tax_included OR l.amount = 0 THEN 1 ELSE 1 + l.tax / l.amount END), 0)
                  FROM sales.sales_order o JOIN sales.sales_order_line l ON l.parent_id = o.id
                 WHERE o.contact_id = ANY(?::uuid[]) AND o.state = 'CONFIRMED' AND o.id IS DISTINCT FROM ?::uuid AND o.archived_at IS NULL
                """, customers.toArray(UUID[]::new), order).get(0, BigDecimal.class);
    }

    void confirm(Rec order) {
        controls.forEach(control -> control.check(ORDER, order.id(), "confirm", false));
        if (heldForCredit(order)) return;
        approve(order);
    }

    private boolean heldForCredit(Rec order) {
        var contact = order.link("contactId");
        var pool = contacts.creditPool(contact);
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('sales credit ' || ?::text, 0))", pool == null ? contact : pool.account().id());
        var ok = order.number("creditOk");
        var problem = ok != null && order.number("total").compareTo(ok) <= 0 ? null : creditProblem(contact, order.id(), order.number("total"));
        if (problem != null) {
            records.getObject().set(ORDER, order.id(), Map.of("state", "HELD", "holdReason", problem), "held: " + problem);
            return true;
        }
        return false;
    }

    void release(Rec order) {
        records.getObject().set(ORDER, order.id(), Map.of("creditOk", order.number("total")), "allowed on credit");
        approve(get(order.id()));
    }

    private void approve(Rec order) {
        controls.forEach(control -> control.check(ORDER, order.id(), "confirm", false));
        rules.approve(order, ORDER, "Sales order").ifPresentOrElse(approved -> confirmed(order, approved), () -> records.getObject().set(ORDER, order.id(), Map.of("state", "WAITING"), "asked for approval"));
    }

    @EventListener
    void decided(ApprovalDecided decided) {
        if (!decided.type().equals(ORDER)) return;
        var order = records.getObject().lock(ORDER, decided.id());
        if (!order.text("state").equals("WAITING")) return;
        if (decided.approved()) confirmed(order, rules.approved(order));
        else records.getObject().set(ORDER, order.id(), Map.of("state", "DRAFT"), "not approved");
    }

    private void confirmed(Rec order, Map<String, Object> approved) {
        if (order.is("state", "WAITING") && heldForCredit(order)) return;
        controls.forEach(control -> control.check(ORDER, order.id(), "confirm", true));
        var values = new HashMap<>(approved);
        int version = (Integer) order.get("versionNumber") + 1;
        var number = order.text("number").equals("Draft") ? numbers.next("SO", order.date("date"), order.link("branchId")) : order.text("number");
        values.putAll(Map.of("number", number, "versionNumber", version, "state", "CONFIRMED"));
        values.put("holdReason", null);
        cancelWaiting(order);
        var sums = sums(order);
        var left = order.lines("lines").stream().filter(l -> delivered(l) && quantity(l).compareTo(sums.get(l.get("id")).moved()) > 0).toList();
        checkAhead(order, left);
        if (order.get("promisedOn") == null) values.put("promisedOn", promise(order, left, sums));
        records.getObject().set(ORDER, order.id(), values, version == 1 ? "confirmed" : "confirmed again");
        versions.getObject().keep(ORDER, order.id());
        if (!left.isEmpty()) {
            Function<Map<String, Object>, BigDecimal> open = l -> quantity(l).subtract(sums.get(l.get("id")).moved());
            var date = values.get("promisedOn") != null ? (LocalDate) values.get("promisedOn") : order.get("promisedOn") != null ? order.date("promisedOn") : companies.get().today();
            var started = goods.getObject().start(new Goods.Order(Goods.Way.DELIVER, order.link("contactId"), date, order.link("warehouseId"), number, order.text("reference"), order.text("address"), order.yes("urgent"),
                    left.stream().map(l -> new Goods.Line((UUID) l.get("itemId"), (UUID) l.get("unitId"), open.apply(l), null)).toList()));
            for (int i = 0; i < left.size(); i++) links.getObject().add(ORDER, order.id(), left.get(i), OrderLinks.MOVED, started.type(), started.id(), started.lines().get(i), open.apply(left.get(i)));
        }
        refresh(order.id(), null);
    }

    /** The first day everything can go, as far as stock and expected receipts tell. */
    private LocalDate promise(Rec order, List<Map<String, Object>> left, Map<UUID, Sum> sums) {
        var day = companies.get().today();
        for (var line : left) {
            var need = quantity(line).subtract(sums.get(line.get("id")).moved()).multiply(links.getObject().size(line));
            var level = goods.getObject().level((UUID) line.get("itemId"), order.link("warehouseId"));
            if (level.available().compareTo(need) >= 0) continue;
            var ahead = items.ahead((UUID) line.get("itemId"), companies.get().today());
            if (ahead.isPresent()) {
                if (ahead.get().comesOn().isAfter(day)) day = ahead.get().comesOn();
                continue;
            }
            if (level.nextOn() == null || level.available().add(level.incoming()).compareTo(need) < 0) return null;
            if (level.nextOn().isAfter(day)) day = level.nextOn();
        }
        return left.isEmpty() ? null : day;
    }

    /** No more is promised than will come. Orders for the same item wait for each other here. */
    private void checkAhead(Rec order, List<Map<String, Object>> left) {
        var wanted = new java.util.TreeMap<UUID, BigDecimal>();
        for (var line : left) wanted.merge((UUID) line.get("itemId"), quantity(line).multiply(links.getObject().size(line)), BigDecimal::add);
        wanted.forEach((item, quantity) -> {
            var most = items.ahead(item, companies.get().today()).map(ItemLookup.Ahead::most).orElse(null);
            if (most == null) return;
            db.execute("SELECT pg_advisory_xact_lock(hashtextextended('ordered ahead ' || ?::text, 0))", item);
            var others = db.fetchSingle("""
                    SELECT coalesce(sum(greatest(l.quantity - coalesce(l.delivered, 0), 0) * coalesce((SELECT p.quantity FROM catalogue.item_pack p WHERE p.parent_id = l.item_id AND p.unit_id = l.unit_id), 1)), 0)
                      FROM sales.sales_order_line l JOIN sales.sales_order o ON o.id = l.parent_id WHERE l.item_id = ?::uuid AND o.state = 'CONFIRMED' AND o.archived_at IS NULL AND o.id <> ?::uuid""", item, order.id()).get(0, BigDecimal.class);
            var free = most.subtract(others).max(BigDecimal.ZERO);
            if (quantity.compareTo(free) > 0) throw Problem.conflict("Only " + companies.get().number(free) + " more of " + items.get(item).name() + " can be ordered before it comes.");
        });
    }

    private void cancelWaiting(Rec order) {
        links.getObject().ofOrder(order.id()).stream().filter(l -> l.state().equals("WAITING") && l.way().equals(OrderLinks.MOVED)).map(l -> List.of(l.type(), l.document())).distinct().forEach(d -> goods.getObject().cancel((String) d.get(0), (UUID) d.get(1)));
    }

    void startChange(Rec order) {
        approvals.drop(ORDER, order.id());
        openLinks.stop(ORDER, order.id());
        records.getObject().set(ORDER, order.id(), java.util.Collections.unmodifiableMap(new HashMap<>() {{ put("state", "DRAFT"); put("holdReason", null); }}), "opened to change");
    }

    void send(Rec order) {
        var contact = Actor.withModuleRights(() -> records.getObject().get(Contacts.CONTACT, order.link("contactId")));
        openLinks.send(ORDER, order.id(), Duration.ofDays(90), contact.text("email"), "Your order " + order.text("number"), "Thank you for your order " + order.text("number")
                + (order.get("promisedOn") == null ? "." : ". We plan to deliver on " + companies.get().date(order.date("promisedOn")) + ".") + "\nOpen it here to read it or to ask something:");
        records.getObject().set(ORDER, order.id(), Map.of(), "sent to " + contact.text("email"));
    }

    void again(Rec order) {
        var values = new HashMap<String, Object>();
        for (var name : List.of("contactId", "warehouseId", "address", "teamId", "areaId", "branchId", "taxIncluded")) if (order.get(name) != null) values.put(name, order.get(name));
        // Items take today's price. Lines without one keep the old one.
        values.put("lines", order.lines("lines").stream().map(l -> {
            var next = new HashMap<String, Object>();
            for (var name : rules.list(l, order.link("contactId"), companies.get().today()).isEmpty() ? SalesRules.copied() : List.of("section", "itemId", "description", "quantity", "unitId", "taxGroupId")) next.put(name, l.get(name));
            return next;
        }).toList());
        Actor.withModuleRights(() -> records.getObject().make(ORDER, values));
        records.getObject().set(ORDER, order.id(), Map.of(), "ordered again");
    }

    // ---- invoices

    /** The most that may be billed of a line, by the order's own rule. */
    BigDecimal allowed(Rec order, Map<String, Object> line, Sum sum) {
        if (order.text("state").equals("CANCELLED")) return ZERO;
        if (delivered(line) && (order.text("billing").equals("DELIVERY") || order.text("state").equals("DONE"))) return sum.kept();
        return quantity(line).subtract(sum.back());
    }

    private Map<String, Object> copy(Map<String, Object> line, BigDecimal quantity) {
        var values = new LinkedHashMap<String, Object>();
        for (var name : List.of("itemId", "description", "unitId", "price", "discount", "taxGroupId")) values.put(name, line.get(name));
        values.put("quantity", quantity);
        return values;
    }

    /** Invoices and credits of an order with a project count as that project's income. */
    private void label(Rec order, List<ToBill> lines) {
        var row = db.fetchOne("SELECT p.cost_centre_id FROM sales.order_project p JOIN accounting.cost_centre c ON c.id = p.cost_centre_id AND c.archived_at IS NULL WHERE p.order_id = ?::uuid", order.id());
        if (row != null) for (var line : lines) line.values().put("costCentreId", row.get(0, UUID.class));
    }

    private Map<String, Object> header(Rec order) {
        var values = new HashMap<String, Object>();
        for (var name : List.of("contactId", "branchId", "taxIncluded")) values.put(name, order.get(name));
        values.put("reference", order.get("reference") != null ? order.get("reference") : order.get("number"));
        return values;
    }

    private boolean live(UUID invoice) {
        return db.fetchOne("SELECT 1 FROM accounting.invoice WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", invoice) != null;
    }

    /** @return the draft invoice */
    UUID bill(Rec order) {
        var sums = sums(order);
        var lines = new ArrayList<ToBill>();
        Map<String, Object> stone = null;
        if (order.text("billing").equals("MILESTONES")) {
            var plan = order.lines("milestones");
            stone = plan.stream().filter(m -> m.get("invoiceId") == null || !live((UUID) m.get("invoiceId"))).findFirst().orElseThrow(() -> Problem.conflict("Every milestone is billed."));
            boolean last = true;
            for (var m : plan) if (m != stone && (m.get("invoiceId") == null || !live((UUID) m.get("invoiceId")))) last = false;
            for (var line : order.lines("lines")) {
                var sum = sums.get(line.get("id"));
                var left = allowed(order, line, sum).subtract(sum.netBilled()).subtract(sum.billing());
                // The last one takes what is left, so parts always add up to the whole.
                var part = last ? left : quantity(line).multiply((BigDecimal) stone.get("percent")).divide(HUNDRED, 6, RoundingMode.HALF_UP).stripTrailingZeros().min(left);
                if (part.signum() <= 0) continue;
                var values = copy(line, part);
                values.put("description", line.get("description") + " (" + stone.get("name") + ", " + companies.get().number((BigDecimal) stone.get("percent")) + "%)");
                lines.add(new ToBill((UUID) line.get("id"), values));
            }
        } else for (var line : order.lines("lines")) {
            var sum = sums.get(line.get("id"));
            var open = allowed(order, line, sum).subtract(sum.netBilled()).subtract(sum.billing());
            if (open.signum() > 0) lines.add(new ToBill((UUID) line.get("id"), copy(line, open)));
        }
        if (lines.isEmpty()) throw Problem.conflict(order.text("billing").equals("DELIVERY") ? "Nothing waits to be billed. This order is billed after delivery." : "Nothing waits to be billed.");
        label(order, lines);
        var id = links.getObject().bill(ORDER, order.id(), Accounting.INVOICE, header(order), lines);
        useDeposit(order, id);
        var values = new HashMap<String, Object>();
        if (stone != null) {
            var billed = stone;
            values.put("milestones", order.lines("milestones").stream().map(m -> {
                var next = new HashMap<>(m);
                if (m == billed) next.put("invoiceId", id);
                return next;
            }).toList());
        }
        records.getObject().set(ORDER, order.id(), values, stone == null ? "invoice started" : "invoice started for " + stone.get("name"));
        return id;
    }

    // ---- deposits

    private UUID depositAccount() {
        return ledger.accountOrAdd("CUSTOMER_DEPOSITS", "2300", "Customer deposits", "CURRENT_LIABILITY");
    }

    /** @param posted only what is final; else drafts that use some count too, so it is never used twice */
    private BigDecimal depositLeft(UUID order, boolean posted) {
        if (ledger.find("CUSTOMER_DEPOSITS").isEmpty()) return ZERO;
        return db.fetchSingle("""
                SELECT coalesce(sum(CASE WHEN i.kind = 'CREDIT' THEN -l.amount ELSE l.amount END) FILTER (WHERE i.state <> 'DRAFT' OR (l.amount < 0 AND NOT ?)), 0)
                  FROM accounting.invoice i JOIN accounting.invoice_line l ON l.parent_id = i.id
                 WHERE (i.id IN (SELECT invoice_id FROM sales.deposit WHERE order_id = ?::uuid) OR i.against_id IN (SELECT invoice_id FROM sales.deposit WHERE order_id = ?::uuid)) AND i.archived_at IS NULL AND l.account_id = ?::uuid""", posted, order, order, depositAccount()).get(0, BigDecimal.class);
    }

    boolean depositOpen(Rec order) {
        return order.text("state").equals("CONFIRMED") && order.get("depositPercent") != null && db.fetchOne("SELECT 1 FROM sales.deposit d JOIN accounting.invoice i ON i.id = d.invoice_id WHERE d.order_id = ?::uuid AND i.archived_at IS NULL LIMIT 1", order.id()) == null;
    }

    private void noteDeposit(UUID order, UUID invoice) {
        db.execute("INSERT INTO sales.deposit (company_id, order_id, invoice_id) VALUES (?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), order, invoice);
    }

    /** Money before the goods is a debt to the customer, not a sale yet, so it has no tax until the real invoice. */
    void deposit(Rec order) {
        var amount = order.number("total").multiply(order.number("depositPercent")).divide(HUNDRED, Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
        var id = links.getObject().bill(ORDER, order.id(), Accounting.INVOICE, header(order), List.of(new ToBill(null, Map.of("description", "Deposit of " + companies.get().number(order.number("depositPercent")) + "% for order " + order.text("number"),
                "quantity", BigDecimal.ONE, "price", amount, "accountId", depositAccount()))));
        noteDeposit(order.id(), id);
        records.getObject().set(ORDER, order.id(), Map.of(), "deposit asked for");
    }

    private void useDeposit(Rec order, UUID invoice) {
        var left = depositLeft(order.id(), false);
        if (left.signum() <= 0) return;
        Actor.withModuleRights(() -> {
            var made = records.getObject().get(Accounting.INVOICE, invoice);
            var use = left.min(made.number("net").add(made.number("tax")));
            var lines = new ArrayList<>(made.lines("lines"));
            lines.add(new HashMap<>(Map.of("description", "Less deposit already asked for", "quantity", BigDecimal.ONE, "price", use.negate(), "accountId", depositAccount())));
            records.getObject().change(Accounting.INVOICE, invoice, made.version(), Map.of("lines", lines));
            return null;
        });
        noteDeposit(order.id(), invoice);
    }

    // ---- what came of it

    @Override
    public void beforePosting(String type, Rec doc) {
        if (!type.equals(Accounting.INVOICE) || doc.text("kind").equals("DEBIT")) return;
        var linked = links.getObject().ofDocument(doc.id()).stream().filter(l -> l.orderType().equals(ORDER)).toList();
        var orders = new java.util.TreeSet<UUID>(linked.stream().map(OrderLinks.Link::order).toList());
        orders.addAll(db.fetch("SELECT order_id FROM sales.deposit WHERE invoice_id = ?::uuid", doc.id()).getValues(0, UUID.class));
        boolean credit = doc.text("kind").equals("CREDIT");
        for (var id : orders) {
            // Locked, so two invoices for the same goods are checked one after the other.
            var order = lock(id);
            var sums = sums(order);
            if (credit) continue;
            if (order.text("state").equals("CANCELLED")) throw Problem.invalid("Order " + order.text("number") + " was cancelled.");
            var now = new HashMap<UUID, BigDecimal>();
            for (var link : linked) for (var line : doc.lines("lines")) if (link.order().equals(id) && line.get("id").equals(link.documentLine())) {
                now.merge(link.line(), quantity(line).multiply(links.getObject().size(line)), BigDecimal::add);
            }
            for (var line : order.lines("lines")) {
                if (!now.containsKey(line.get("id"))) continue;
                var sum = sums.get(line.get("id"));
                var all = sum.netBilled().add(now.get(line.get("id")).divide(links.getObject().size(line), 6, RoundingMode.HALF_UP).stripTrailingZeros());
                var most = allowed(order, line, sum);
                if (all.compareTo(most) > 0) throw Problem.invalid("This would bill " + companies.get().number(all) + " of " + line.get("description") + ", but only " + companies.get().number(most)
                        + (delivered(line) && order.text("billing").equals("DELIVERY") ? " are delivered and kept." : " are ordered."));
            }
            var used = ledger.find("CUSTOMER_DEPOSITS").map(account -> doc.lines("lines").stream().filter(l -> account.equals(l.get("accountId"))).map(l -> (BigDecimal) l.get("amount")).filter(a -> a.signum() < 0).reduce(ZERO, BigDecimal::add)).orElse(ZERO);
            if (used.signum() < 0 && used.negate().compareTo(depositLeft(id, true)) > 0) throw Problem.invalid("Only " + companies.get().money(depositLeft(id, true)) + " of the deposit is left. Post the deposit invoice first, or lower the amount.");
        }
    }

    @EventListener
    @Order(AFTER_LINKS)
    void split(Goods.Split split) {
        var orderIds = links.getObject().ofDocument(split.shipment()).stream().filter(link -> link.orderType().equals(ORDER))
                .map(OrderLinks.Link::order).distinct().sorted().toList();
        for (var id : orderIds) {
            var order = lock(id);
            if (!order.is("state", "CONFIRMED")) throw Problem.conflict("The order is no longer confirmed. Reload before splitting its delivery.");
            var totals = sums(order);
            for (var line : order.lines("lines")) {
                var sum = totals.get(line.get("id"));
                if (sum.moved().add(sum.moving()).compareTo(quantity(line)) > 0) throw Problem.conflict("The split would ship more than was ordered.");
            }
        }
    }

    @EventListener
    @Order(AFTER_LINKS)
    void moved(Goods.Done done) {
        links.getObject().ofDocument(done.id()).stream().filter(l -> l.orderType().equals(ORDER)).map(OrderLinks.Link::order).distinct().toList().forEach(id -> {
            var order = refresh(id, done.cancelled() ? null : links.getObject().ofDocument(done.id()).getFirst().way().equals(OrderLinks.BACK) ? "goods returned" : "delivered");
            var sums = sums(order);
            if (!done.cancelled()) for (var line : order.lines("lines")) if (sums.get(line.get("id")).moved().compareTo(quantity(line)) > 0) {
                throw Problem.invalid("More " + line.get("description") + " would leave than the " + companies.get().number(quantity(line)) + " that were ordered. Change the order first.");
            }
        });
    }

    @EventListener
    @Order(AFTER_LINKS)
    void billed(DocumentPosted posted) {
        links.getObject().ofDocument(posted.id()).stream().filter(l -> l.orderType().equals(ORDER)).map(OrderLinks.Link::order).distinct().toList().forEach(id -> refresh(id, "billed"));
    }

    /** Shows on the order what happened to it, and finishes it once nothing is left to do. */
    Rec refresh(UUID id, String action) {
        var order = lock(id);
        var sums = sums(order);
        boolean all = true;
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : order.lines("lines")) {
            var sum = sums.get(line.get("id"));
            var next = new LinkedHashMap<>(line);
            next.put("delivered", empty(sum.moved()));
            next.put("returned", empty(sum.back()));
            next.put("billed", empty(sum.netBilled()));
            lines.add(next);
            if (delivered(line) && sum.moved().compareTo(quantity(line)) < 0 || sum.netBilled().compareTo(quantity(line).subtract(sum.back())) < 0) all = false;
        }
        var values = new HashMap<String, Object>(Map.of("lines", lines));
        if (all && order.text("state").equals("CONFIRMED")) values.put("state", "DONE");
        records.getObject().set(ORDER, id, values, action == null ? "updated" : action);
        return get(id);
    }

    // ---- putting it right

    /**
     * Posts a credit note for everything billed beyond what the order allows now.
     * @return the credit note, or null when nothing is owed back
     */
    Rec giveCredit(Rec order, boolean depositToo, String why) {
        var sums = sums(order);
        var lines = new ArrayList<ToBill>();
        for (var line : order.lines("lines")) {
            var sum = sums.get(line.get("id"));
            var over = sum.netBilled().subtract(sum.crediting()).subtract(allowed(order, line, sum));
            if (over.signum() > 0) lines.add(new ToBill((UUID) line.get("id"), copy(line, over)));
        }
        label(order, lines);
        var deposit = depositToo ? depositLeft(order.id(), true) : ZERO;
        if (deposit.signum() > 0) lines.add(new ToBill(null, Map.of("description", "Deposit given back", "quantity", BigDecimal.ONE, "price", deposit, "accountId", depositAccount())));
        if (lines.isEmpty()) return null;
        var invoices = db.fetch("""
                SELECT i.id FROM accounting.invoice i WHERE i.kind = 'NORMAL' AND i.state <> 'DRAFT' AND (i.id IN (SELECT document_id FROM accounting.order_link WHERE order_id = ?::uuid AND way = 'BILLED' AND state = 'DONE')
                    OR i.id IN (SELECT invoice_id FROM sales.deposit WHERE order_id = ?::uuid)) ORDER BY i.id DESC""", order.id(), order.id()).getValues(0, UUID.class);
        var values = header(order);
        values.put("kind", "CREDIT");
        values.put("note", why);
        if (!invoices.isEmpty()) values.put("againstId", invoices.getFirst());
        var id = links.getObject().bill(ORDER, order.id(), Accounting.INVOICE, values, lines);
        if (deposit.signum() > 0) noteDeposit(order.id(), id);
        Actor.withModuleRights(() -> { records.getObject().act(Accounting.INVOICE, id, "post"); return null; });
        // What the newest invoice does not need goes to the order's other unpaid ones.
        var settle = settlements.getObject();
        for (var invoice : invoices) {
            var credit = settle.of(id);
            var debt = settle.of(invoice);
            if (credit != null && debt != null && credit.balance().min(debt.balance()).signum() > 0) settle.settle(debt.id(), credit.id(), credit.balance().min(debt.balance()), companies.get().today(), true);
        }
        return Actor.withModuleRights(() -> records.getObject().get(Accounting.INVOICE, id));
    }

    private void dropDrafts(Rec order) {
        var drafts = db.fetch("""
                SELECT i.id FROM accounting.invoice i WHERE i.state = 'DRAFT' AND i.archived_at IS NULL AND (i.id IN (SELECT document_id FROM accounting.order_link WHERE order_id = ?::uuid) OR i.id IN (SELECT invoice_id FROM sales.deposit WHERE order_id = ?::uuid)) ORDER BY i.id""",
                order.id(), order.id()).getValues(0, UUID.class);
        for (var draft : drafts) Actor.withModuleRights(() -> { records.getObject().archive(Accounting.INVOICE, draft, true); return null; });
    }

    /** The customer gets nothing more. What was billed ahead for it is given back. */
    void close(Rec order) {
        cancelWaiting(order);
        dropDrafts(order);
        records.getObject().set(ORDER, order.id(), Map.of("state", "DONE"), "closed");
        giveCredit(get(order.id()), true, "The rest of order " + order.text("number") + " is not delivered");
    }

    void cancel(Rec order) {
        if (sums(order).values().stream().anyMatch(s -> s.kept().signum() > 0)) throw Problem.conflict("Goods were already delivered. Close the order instead, and start a return for what comes back.");
        approvals.drop(ORDER, order.id());
        cancelWaiting(order);
        dropDrafts(order);
        records.getObject().set(ORDER, order.id(), Map.of("state", "CANCELLED"), "cancelled");
        var credit = giveCredit(get(order.id()), true, "Order " + order.text("number") + " was cancelled");
        if (credit != null) records.getObject().set(ORDER, order.id(), Map.of(), "credit note " + credit.text("number") + " made");
    }
}
