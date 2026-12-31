package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.ORDER;

import com.modulyard.accounting.OrderLinks;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.OrderDesk;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What is sold on a marketplace becomes a confirmed order here, at the price the buyer paid. Our free stock goes back there, and so does the
 * number of the parcel. An order that does not fit waits with its reason, and nothing is guessed.
 */
@Component
class Marketplaces implements Connections.Listener {

    static final String SOLD = "sales.market_order", CODE = "sales.market_item", LOOK = "sales.market.look";
    private static final String TELL = "sales market ";
    private static final int MINUTES = 15, KEPT_DAYS = 90, MOST_DAYS = 60, SHOWN = 50;
    private static final int AFTER_ORDERS = org.springframework.core.Ordered.LOWEST_PRECEDENCE;

    record Look(UUID token) {}
    record Settings(UUID contact, UUID warehouse, Boolean stock, LocalDate since) {}
    record View(boolean ready, boolean on, UUID contact, String contactName, UUID warehouse, String placeType, boolean stock, LocalDate since, OffsetDateTime heardAt, String problem) {}
    /** @param here what is free, or null when nobody knows which item it is */
    record Level(String code, String title, int there, Integer here, UUID item, String itemName) {}
    record Sent(String courier, String number) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Records> records;
    private final ItemLookup items;
    private final ObjectProvider<Connections> connections;
    private final Company.Current companies;
    private final Jobs jobs;
    private final ObjectProvider<OrderDesk> desk;
    private final ObjectProvider<OrderLinks> links;
    private final ObjectProvider<Goods> goods;
    private final JsonMapper json;

    Marketplaces(DSLContext db, TransactionTemplate transaction, ObjectProvider<Records> records, ItemLookup items, ObjectProvider<Connections> connections, Company.Current companies, Jobs jobs,
            ObjectProvider<OrderDesk> desk, ObjectProvider<OrderLinks> links, ObjectProvider<Goods> goods, JsonMapper json) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.items = items;
        this.connections = connections;
        this.companies = companies;
        this.jobs = jobs;
        this.desk = desk;
        this.links = links;
        this.goods = goods;
        this.json = json;
    }

    @Override public Connector.Kind kind() { return Connector.Kind.MARKETPLACE; }

    // ---- settings

    View view() {
        boolean ready = connections.getObject().ready(Connector.Kind.MARKETPLACE);
        var place = goods.stream().findFirst().map(Goods::placeType).orElse(null);
        var r = db.fetchOne("SELECT m.contact_id, c.name, m.warehouse_id, m.stock, m.since, m.heard_at, m.problem FROM sales.market m JOIN contacts.contact c ON c.id = m.contact_id");
        return r == null ? new View(ready, false, null, null, null, place, place != null, null, null, null) : new View(ready, true, r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), place, r.get(3, Boolean.class),
                r.get(4, OffsetDateTime.class).atZoneSameInstant(companies.get().timeZone()).toLocalDate(), r.get(5, OffsetDateTime.class), r.get(6, String.class));
    }

    void save(Settings s) {
        if (s.contact() == null || db.fetchOne("SELECT 1 FROM contacts.contact WHERE id = ?::uuid AND customer AND archived_at IS NULL LIMIT 1", s.contact()) == null) throw Problem.invalidField("contact", "Choose a customer.");
        if (s.warehouse() != null) {
            var place = goods.stream().findFirst().orElseThrow(Problem::notFound).placeType();
            Actor.withModuleRights(() -> records.getObject().get(place, s.warehouse()));
        }
        var today = companies.get().today();
        if (s.since() == null) throw Problem.invalidField("since", "Enter the first day.");
        if (s.since().isAfter(today) || s.since().isBefore(today.minusDays(MOST_DAYS))) throw Problem.invalidField("since", "Choose a day in the last " + MOST_DAYS + " days.");
        boolean stock = Boolean.TRUE.equals(s.stock()) && goods.stream().findFirst().isPresent();
        db.execute("""
                INSERT INTO sales.market AS m (company_id, contact_id, warehouse_id, stock, since, token) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::timestamptz, uuidv7())
                ON CONFLICT (company_id) DO UPDATE SET contact_id = excluded.contact_id, warehouse_id = excluded.warehouse_id, stock = excluded.stock, since = excluded.since,
                    read_to = CASE WHEN m.since = excluded.since THEN m.read_to END, problem = NULL""",
                Actor.current().requireCompany(), s.contact(), s.warehouse(), stock, s.since().atStartOfDay(companies.get().timeZone()).toOffsetDateTime());
        start();
    }

    /** Starts looking, or starts anew: an older row of jobs stops by itself, as its token is not the last one. */
    void start() {
        var token = UUID.randomUUID();
        if (db.execute("UPDATE sales.market SET token = ?::uuid", token) > 0) jobs.add(LOOK, new Look(token));
    }

    // ---- looking

    private void look(UUID token) {
        var from = transaction.execute(t -> {
            var row = db.fetchOne("SELECT coalesce(read_to, since), stock FROM sales.market WHERE token = ?::uuid", token);
            if (row == null) return null;
            // First the next look, so an hour without the marketplace does not end it.
            jobs.addAt(LOOK, new Look(token), OffsetDateTime.now().plusMinutes(MINUTES));
            return connections.getObject().ready(Connector.Kind.MARKETPLACE) ? row : null;
        });
        if (from == null) return;
        var started = OffsetDateTime.now();
        String problem = null;
        try {
            read(from.get(0, OffsetDateTime.class));
            if (from.get(1, Boolean.class)) sendLevels();
        } catch (Problem away) {
            problem = away.getMessage();
        }
        var why = problem;
        transaction.executeWithoutResult(t -> {
            // A little is read twice, as clocks differ and an order may show up late. Known orders do no harm.
            if (why == null) db.execute("UPDATE sales.market SET read_to = greatest(since, ?::timestamptz), heard_at = now(), problem = NULL WHERE token = ?::uuid", started.minusMinutes(30), token);
            else db.execute("UPDATE sales.market SET problem = ? WHERE token = ?::uuid", why, token);
        });
    }

    private void read(OffsetDateTime since) {
        var said = connections.getObject().ask(Connector.Kind.MARKETPLACE, "orders", Map.of("since", since.withOffsetSameInstant(ZoneOffset.UTC).toInstant().toString()));
        for (var one : (List<?>) said.getOrDefault("orders", List.of())) arrived(json.valueToTree(one));
    }

    private void arrived(JsonNode o) {
        var number = o.path("id").asString("");
        if (number.isBlank()) return;
        boolean cancelled = o.path("cancelled").asBoolean(false), sent = o.path("sent").asBoolean(false);
        var fresh = transaction.execute(t -> {
            var known = db.fetchOne("SELECT id, state FROM sales.market_order WHERE number = ? FOR UPDATE", number);
            if (known == null) {
                // What was finished before we looked is not our work.
                if (cancelled || sent || !o.path("paid").asBoolean(false)) return null;
                var values = new HashMap<String, Object>(Map.of("number", number, "state", "WAITING", "content", o.toString(), "total", new BigDecimal(o.path("total").asString("0")), "currency", o.path("currency").asString("")));
                values.put("buyer", o.path("buyer").asString(""));
                values.put("orderedAt", o.path("at").asString("").isBlank() ? null : OffsetDateTime.parse(o.path("at").asString("")));
                return Actor.withModuleRights(() -> records.getObject().make(SOLD, values));
            }
            var state = known.get(1, String.class);
            var id = known.get(0, UUID.class);
            if (sent && !cancelled && List.of("WAITING", "PLACED", "FAILED").contains(state)) set(id, "SENT", null, "sent at the marketplace");
            return null;
        });
        if (fresh != null) place(fresh);
        if (cancelled) cancelled(number);
    }

    private void set(UUID id, String state, String problem, String action) {
        var values = new HashMap<String, Object>(Map.of("state", state));
        values.put("problem", problem);
        Actor.withModuleRights(() -> { records.getObject().set(SOLD, id, values, action); return null; });
    }

    // ---- our order

    /** Each order is saved on its own, and one that is refused leaves its reason behind. */
    void place(UUID id) {
        try {
            transaction.executeWithoutResult(t -> order(id));
        } catch (Problem e) {
            var why = e.fields() == null || e.fields().isEmpty() ? e.getMessage() : String.join(" ", e.fields().values().stream().distinct().toList());
            transaction.executeWithoutResult(t -> set(id, "FAILED", why, "not placed"));
        }
    }

    private void order(UUID id) {
        var row = db.fetchOne("SELECT content, state, number FROM sales.market_order WHERE id = ?::uuid FOR UPDATE", id);
        if (row == null || !List.of("WAITING", "FAILED").contains(row.get(1, String.class))) return;
        var settings = db.fetchOne("SELECT contact_id, warehouse_id FROM sales.market");
        if (settings == null) throw Problem.invalid("Orders from the marketplace are switched off.");
        var o = json.readTree(row.get(0, String.class));
        var own = companies.get().currencyCode();
        if (!own.equalsIgnoreCase(o.path("currency").asString(""))) throw Problem.invalid("The buyer paid in " + o.path("currency").asString("") + ", but our orders are in " + own + ". Enter this order by hand.");
        boolean taxDone = o.path("taxDone").asBoolean(false);
        var lines = new ArrayList<OrderDesk.Line>();
        var unknown = new ArrayList<String>();
        for (var l : o.path("lines")) {
            var code = l.path("code").asString("");
            var pack = item(code);
            if (pack == null) {
                unknown.add((code.isBlank() ? "no code" : code) + " (" + l.path("title").asString("") + ")");
                continue;
            }
            var quantity = new BigDecimal(l.path("quantity").asString("1"));
            var each = new BigDecimal(l.path("amount").asString("0")).divide(quantity, 6, RoundingMode.HALF_UP);
            lines.add(new OrderDesk.Line(pack.item(), pack.unit(), null, quantity, each, null, taxDone ? null : items.get(pack.item()).taxGroup()));
        }
        if (!unknown.isEmpty()) throw Problem.invalid("We do not know which item this is: " + String.join(", ", unknown.stream().limit(10).toList()) + ". Say it under Codes at the marketplace, then try again.");
        if (lines.isEmpty()) throw Problem.invalid("This order has no lines.");
        var postage = new BigDecimal(o.path("postage").asString("0"));
        if (postage.signum() > 0) lines.add(new OrderDesk.Line(null, null, "Postage", BigDecimal.ONE, postage, null, null));
        var number = row.get(2, String.class);
        var note = new ArrayList<String>();
        if (!o.path("buyer").asString("").isBlank()) note.add("Buyer: " + o.path("buyer").asString(""));
        if (!o.path("note").asString("").isBlank()) note.add(o.path("note").asString(""));
        if (taxDone) note.add("The marketplace pays the tax of this order.");
        var placed = desk.getObject().place(new OrderDesk.Ask(settings.get(0, UUID.class), companies.get().today(), true, settings.get(1, UUID.class), o.path("address").asString("").isBlank() ? null : o.path("address").asString(""),
                number, note.isEmpty() ? null : String.join("\n", note), lines, null));
        var values = new HashMap<String, Object>(Map.of("state", "PLACED", "orderId", placed.id()));
        var total = new BigDecimal(o.path("total").asString("0"));
        values.put("problem", !placed.missing().isEmpty() ? "Not everything is in stock." : placed.total().compareTo(total) != 0 ? "The buyer paid " + companies.get().money(total) + ", but the order here comes to " + companies.get().money(placed.total()) + "." : null);
        Actor.withModuleRights(() -> { records.getObject().set(SOLD, id, values, "became an order"); return null; });
    }

    private ItemLookup.Pack item(String code) {
        if (code.isBlank()) return null;
        var said = db.fetchOne("SELECT i.id, i.unit_id FROM sales.market_item m JOIN catalogue.item i ON i.id = m.item_id WHERE lower(m.code) = lower(?) AND m.archived_at IS NULL AND i.archived_at IS NULL", code);
        if (said == null) {
            var pack = items.byBarcode(code);
            if (pack.isPresent()) return pack.get();
            said = db.fetchOne("SELECT id, unit_id FROM catalogue.item WHERE lower(code) = lower(?) AND archived_at IS NULL", code);
        }
        return said == null ? null : new ItemLookup.Pack(said.get(0, UUID.class), said.get(1, UUID.class), BigDecimal.ONE, null);
    }

    private void cancelled(String number) {
        var id = transaction.execute(t -> {
            var row = db.fetchOne("SELECT id FROM sales.market_order WHERE number = ? AND state <> 'CANCELLED'", number);
            return row == null ? null : row.get(0, UUID.class);
        });
        if (id == null) return;
        try {
            transaction.executeWithoutResult(t -> {
                var order = db.fetchSingle("SELECT order_id FROM sales.market_order WHERE id = ?::uuid FOR UPDATE", id).get(0, UUID.class);
                if (order != null && db.fetchOne("SELECT 1 FROM sales.sales_order WHERE id = ?::uuid AND state <> 'CANCELLED' LIMIT 1", order) != null) desk.getObject().cancel(order);
                set(id, "CANCELLED", null, "cancelled at the marketplace");
            });
        } catch (Problem e) {
            transaction.executeWithoutResult(t -> set(id, "CANCELLED", "The marketplace cancelled it, but our order goes on: " + e.getMessage(), "cancelled at the marketplace"));
        }
    }

    // ---- it was sent

    /** The courier is known. */
    @EventListener
    @Order(AFTER_ORDERS)
    void sent(Goods.Sent parcel) {
        if (parcel.number() == null) return;
        var orders = parcel.type().equals(ORDER) ? List.of(parcel.id()) : links.getObject().ofDocument(parcel.id()).stream().filter(l -> l.orderType().equals(ORDER)).map(OrderLinks.Link::order).distinct().toList();
        for (var order : orders) {
            db.execute("UPDATE sales.market_order SET courier = ?, tracking = ? WHERE order_id = ?::uuid AND told_at IS NULL", parcel.courier(), parcel.number(), order);
            tellWhenReady(order, parcel.type().equals(ORDER));
        }
    }

    /** The goods have left. */
    @EventListener
    @Order(AFTER_ORDERS)
    void left(Goods.Done done) {
        if (done.cancelled()) return;
        links.getObject().ofDocument(done.id()).stream().filter(l -> l.orderType().equals(ORDER)).map(OrderLinks.Link::order).distinct().toList().forEach(order -> tellWhenReady(order, false));
    }

    /** One message for the whole order, so it waits for the last parcel. */
    private void tellWhenReady(UUID order, boolean whole) {
        var row = db.fetchOne("SELECT id, courier, tracking FROM sales.market_order WHERE order_id = ?::uuid AND state = 'PLACED' AND tracking IS NOT NULL LIMIT 1", order);
        if (row == null) return;
        if (!whole && desk.getObject().lines(order).stream().anyMatch(l -> l.item() != null && l.delivered().compareTo(l.quantity()) < 0)) return;
        tell(row.get(0, UUID.class), row.get(1, String.class), row.get(2, String.class));
    }

    void tell(UUID id, String courier, String number) {
        var row = db.fetchOne("SELECT content, state, number FROM sales.market_order WHERE id = ?::uuid FOR UPDATE", id);
        if (row == null) throw Problem.notFound();
        if (!row.get(1, String.class).equals("PLACED")) throw Problem.conflict("Only an order that is placed here and not sent yet can be told as sent.");
        if (!connections.getObject().ready(Connector.Kind.MARKETPLACE)) throw Problem.conflict("No marketplace is connected.");
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : json.readTree(row.get(0, String.class)).path("lines")) lines.add(Map.of("line", l.path("line").asString(""), "quantity", l.path("quantity").asInt(1)));
        var data = new HashMap<String, Object>(Map.of("order", row.get(2, String.class), "lines", lines));
        if (number != null) data.put("number", number);
        if (courier != null) data.put("courier", courier);
        db.execute("UPDATE sales.market_order SET courier = ?, tracking = ? WHERE id = ?::uuid", courier, number, id);
        connections.getObject().queue(Connector.Kind.MARKETPLACE, "sent", data, TELL + id + " " + UUID.randomUUID());
    }

    @Override
    public void finished(Connections.Result result) {
        if (result.reference() == null || !result.reference().startsWith(TELL)) return;
        var id = UUID.fromString(result.reference().split(" ")[2]);
        if (result.error() != null) set(id, "PLACED", "The marketplace was not told that it was sent: " + result.error(), "not told");
        else {
            set(id, "SENT", null, "the marketplace knows it was sent");
            db.execute("UPDATE sales.market_order SET told_at = now() WHERE id = ?::uuid", id);
        }
    }

    // ---- stock

    /** Compares both sides. Not inside a transaction. */
    List<Level> levels() {
        var there = (List<?>) connections.getObject().ask(Connector.Kind.MARKETPLACE, "stock", Map.of()).getOrDefault("items", List.of());
        return transaction.execute(t -> {
            var settings = db.fetchOne("SELECT warehouse_id FROM sales.market");
            var warehouse = settings == null ? null : settings.get(0, UUID.class);
            var packs = new HashMap<String, ItemLookup.Pack>();
            for (var one : there) {
                var code = String.valueOf(((Map<?, ?>) one).get("code"));
                var pack = item(code);
                if (pack != null) packs.put(code, pack);
            }
            var stock = goods.stream().findFirst().orElse(null);
            var free = stock == null ? Map.<UUID, BigDecimal>of() : stock.available(new HashSet<>(packs.values().stream().map(ItemLookup.Pack::item).toList()), warehouse);
            var all = new ArrayList<Level>();
            for (var one : there) {
                var m = (Map<?, ?>) one;
                var code = String.valueOf(m.get("code"));
                var pack = packs.get(code);
                var info = pack == null ? null : items.get(pack.item());
                // Work has no stock, so its number there stays as it is.
                var here = pack == null || stock == null || !info.stocked() ? null : free.getOrDefault(pack.item(), BigDecimal.ZERO).max(BigDecimal.ZERO).divide(pack.quantity(), 0, RoundingMode.DOWN).min(new BigDecimal(99_999)).intValue();
                all.add(new Level(code, String.valueOf(m.get("title")), ((Number) m.get("quantity")).intValue(), here, pack == null ? null : pack.item(), info == null ? null : info.name()));
            }
            return all;
        });
    }

    private void sendLevels() {
        // Pieces in an order that waits for a person are not put aside yet, so these numbers must not go up.
        var waiting = transaction.execute(t -> {
            var codes = new HashSet<String>();
            for (var content : db.fetch("SELECT content FROM sales.market_order WHERE state IN ('WAITING', 'FAILED')").getValues(0, String.class))
                for (var l : json.readTree(content).path("lines")) codes.add(l.path("code").asString("").toLowerCase(Locale.ROOT));
            return (Set<String>) codes;
        });
        Problem last = null;
        for (var l : levels()) {
            if (l.here() == null || l.here() == l.there() || l.here() > l.there() && waiting.contains(l.code().toLowerCase(Locale.ROOT))) continue;
            try {
                connections.getObject().ask(Connector.Kind.MARKETPLACE, "level", Map.of("code", l.code(), "quantity", l.here()));
            } catch (Problem e) {
                // One item that is refused must not keep the others from being told.
                last = Problem.conflict("The stock of " + l.code() + " was not sent: " + e.getMessage());
            }
        }
        if (last != null) throw last;
    }

    // ---- old orders

    /** The name and address of the buyer stay on our own order, as every paper does. The copy of the marketplace goes. */
    void forget() {
        db.execute("UPDATE sales.market_order SET content = '{}', buyer = NULL WHERE state IN ('SENT', 'CANCELLED') AND content <> '{}' AND updated_at < now() - make_interval(days => ?::integer)", KEPT_DAYS);
    }

    @Component
    static class Looking implements Jobs.Handler<Look> {
        private final Marketplaces markets;
        Looking(Marketplaces markets) { this.markets = markets; }
        @Override public String kind() { return LOOK; }
        @Override public Class<Look> payloadType() { return Look.class; }
        @Override public void run(Look look) {
            // Not with the rights of the person who saved the settings.
            try (var ignored = Actor.enter(Actor.system(Actor.current().requireCompany()))) { markets.look(look.token()); }
        }
    }

    @Configuration
    static class Types {

        @Bean
        Daily marketMornings(ObjectProvider<Marketplaces> markets) {
            return (LocalDate today) -> {
                markets.getObject().start();
                markets.getObject().forget();
            };
        }

        @Bean
        RecordType salesMarketOrder(ObjectProvider<Marketplaces> markets) {
            return new RecordType(SOLD, "Marketplace order", "Marketplace orders", "sales.market_order", "number", Field.text("number", "Number there").asReadOnly().searchable(),
                    Field.choice("state", "State", "WAITING", "Waiting", "PLACED", "Order made", "SENT", "Sent", "CANCELLED", "Cancelled", "FAILED", "Needs a look").asReadOnly(),
                    Field.text("problem", "What is wrong").asReadOnly(), Field.text("buyer", "Buyer").asReadOnly().searchable(), Field.of("total", "Total", Kind.DECIMAL).asReadOnly(), Field.text("currency", "Currency").asReadOnly(),
                    Field.of("orderedAt", "Bought", Kind.MOMENT).asReadOnly(), Field.link("orderId", "Order", ORDER).asReadOnly(), Field.text("courier", "Courier").asReadOnly().hiddenInList(), Field.text("tracking", "Parcel number").asReadOnly().hiddenInList().searchable(),
                    Field.of("content", "As it came", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                    .createdBySystem().sortedBy("-createdAt")
                    .action(new Action("again", "Try again", ORDER + ".create", false, r -> r.is("state", "FAILED"), r -> markets.getObject().order(r.id())));
        }

        @Bean
        RecordType salesMarketItem(DSLContext db) {
            return RecordType.forSetUp(CODE, "Code at the marketplace", "Codes at the marketplace", "sales.market_item", "code", Field.text("code", "Their code (SKU)").asRequired().searchable(), Field.link("itemId", "Item", Catalogue.ITEM).asRequired())
                    .beforeSave(d -> {
                        if (d.text("code") != null && db.fetchOne("SELECT 1 FROM sales.market_item WHERE lower(code) = lower(?) AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("code").strip(), d.isNew() ? null : d.before().id()) != null) d.problem("code", "This code is in the list already.");
                    });
        }
    }

    @RestController
    @RequestMapping("/api/sales/marketplace")
    static class Web {
        private static final String MANAGE = "sales.settings.manage";
        private final Marketplaces markets;

        Web(Marketplaces markets) { this.markets = markets; }

        private static void may(String permission) {
            Actor.current().requireCompany();
            Actor.current().require(permission);
        }

        @GetMapping
        View view() {
            may(SOLD + ".view");
            return markets.transaction.execute(t -> markets.view());
        }

        @PutMapping
        void save(@RequestBody Settings settings) {
            may(MANAGE);
            markets.transaction.executeWithoutResult(t -> markets.save(settings));
        }

        @DeleteMapping
        void stop() {
            may(MANAGE);
            markets.transaction.executeWithoutResult(t -> markets.db.execute("DELETE FROM sales.market"));
        }

        @PostMapping("/now")
        void now() {
            may(ORDER + ".create");
            markets.transaction.executeWithoutResult(t -> markets.start());
        }

        /** What both sides say. The marketplace is asked now. */
        @GetMapping("/stock")
        List<Level> stock() {
            may(SOLD + ".view");
            return markets.levels();
        }

        @PostMapping("/{id}/sent")
        void sent(@PathVariable UUID id, @RequestBody Sent sent) {
            may(ORDER + ".edit");
            var number = clean(sent.number(), "number");
            var courier = clean(sent.courier(), "courier");
            if (number != null && courier == null) throw Problem.invalidField("courier", "Say which courier has this number.");
            markets.transaction.executeWithoutResult(t -> {
                markets.records.getObject().get(SOLD, id);
                markets.tell(id, courier, number);
            });
        }

        private static String clean(String text, String field) {
            if (text == null || text.isBlank()) return null;
            if (text.strip().length() > 100) throw Problem.invalidField(field, "Use at most 100 letters.");
            return text.strip();
        }
    }
}
