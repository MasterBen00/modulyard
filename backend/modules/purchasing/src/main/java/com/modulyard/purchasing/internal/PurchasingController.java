package com.modulyard.purchasing.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import com.modulyard.purchasing.Purchasing;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/purchasing")
class PurchasingController {

    /** @param price of one, or null when this supplier left it out; @param best the lowest total for this line */
    record Offer(UUID quote, BigDecimal price, BigDecimal amount, boolean best) {}
    record Wanted(String description, BigDecimal quantity, String unit, List<Offer> offers) {}
    record Bidder(UUID quote, String supplier, String state, Integer days, LocalDate validUntil, BigDecimal net, BigDecimal total, boolean complete, boolean best) {}
    record Comparison(String number, String state, List<Bidder> suppliers, List<Wanted> lines) {}
    record TakeAll(List<LowStock.Take> rows) {}
    record Made(int orders) {}

    private final DSLContext db;
    private final Records records;
    private final Orders orders;
    private final LowStock low;
    private final History history;
    private final Tenders tenders;

    PurchasingController(DSLContext db, Records records, Orders orders, LowStock low, History history, Tenders tenders) {
        this.db = db;
        this.records = records;
        this.orders = orders;
        this.low = low;
        this.history = history;
        this.tenders = tenders;
    }

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public Orders.Limits settings() {
        Actor.current().require(PurchasingTypes.SETTINGS);
        return orders.limits();
    }

    @PutMapping("/settings")
    @Transactional
    public void change(@RequestBody Orders.Limits limits) {
        var actor = Actor.current();
        actor.require(PurchasingTypes.SETTINGS);
        var all = new LinkedHashMap<String, BigDecimal>();
        all.put("over", limits.over());
        all.put("under", limits.under());
        all.put("price", limits.price());
        all.forEach((name, value) -> {
            if (value == null || value.signum() < 0 || value.compareTo(BigDecimal.valueOf(100)) > 0) throw Problem.invalidField(name, "Use between 0 and 100.");
        });
        if (limits.morningOrdersFor() != null && db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = ?::uuid AND user_id = ?::uuid AND active LIMIT 1", actor.requireCompany(), limits.morningOrdersFor()) == null) throw Problem.invalidField("morningOrdersFor", "Choose someone from the list.");
        db.execute("INSERT INTO purchasing.settings (company_id, over_percent, under_percent, price_percent, morning_orders_for, budget_check) VALUES (?::uuid, ?, ?, ?, ?::uuid, ?) ON CONFLICT (company_id) DO UPDATE SET over_percent = excluded.over_percent, under_percent = excluded.under_percent, price_percent = excluded.price_percent, morning_orders_for = excluded.morning_orders_for, budget_check = excluded.budget_check",
                actor.requireCompany(), limits.over(), limits.under(), limits.price(), limits.morningOrdersFor(), Boolean.TRUE.equals(limits.budgetCheck()));
        history.add("company", actor.companyId(), "changed purchasing settings");
    }

    /** All quotes of one request side by side. */
    @GetMapping("/compare/{id}")
    @Transactional(readOnly = true)
    public Comparison compare(@PathVariable UUID id) {
        Actor.current().require(Purchasing.SUPPLIER_QUOTE + ".view");
        var request = records.get(Purchasing.QUOTE_REQUEST, id);
        var quotes = db.fetch("SELECT id FROM purchasing.supplier_quote WHERE quote_request_id = ?::uuid AND archived_at IS NULL ORDER BY id", id).getValues(0, UUID.class).stream().map(q -> records.get(Purchasing.SUPPLIER_QUOTE, q)).toList();
        var wanted = request.lines("lines");
        var offers = new HashMap<String, BigDecimal>();
        var lines = new ArrayList<Wanted>();
        for (int i = 0; i < wanted.size(); i++) {
            var row = new ArrayList<Offer>();
            BigDecimal best = null;
            for (var quote : quotes) {
                // Quotes start as a copy of the request, so the same place means the same thing.
                var line = i < quote.lines("lines").size() ? quote.lines("lines").get(i) : null;
                var price = line == null ? null : (BigDecimal) line.get("price");
                var amount = price == null ? null : quote.yes("taxIncluded") ? ((BigDecimal) line.get("amount")).subtract((BigDecimal) line.get("tax")) : (BigDecimal) line.get("amount");
                if (amount != null && (best == null || amount.compareTo(best) < 0)) best = amount;
                if (amount == null) offers.put(quote.id().toString(), BigDecimal.ZERO);
                row.add(new Offer(quote.id(), price, amount, false));
            }
            var lowest = best;
            lines.add(new Wanted((String) wanted.get(i).get("description"), (BigDecimal) wanted.get(i).get("quantity"), wanted.get(i).get("unitId") == null ? null : db.fetchSingle("SELECT symbol FROM catalogue.unit WHERE id = ?::uuid", wanted.get(i).get("unitId")).get(0, String.class),
                    row.stream().map(o -> new Offer(o.quote(), o.price(), o.amount(), o.amount() != null && o.amount().compareTo(lowest) == 0)).toList()));
        }
        var cheapest = quotes.stream().filter(q -> !q.text("state").equals("WAITING") && !offers.containsKey(q.id().toString())).map(q -> q.number("net")).min(BigDecimal::compareTo).orElse(null);
        return new Comparison(request.text("number"), request.text("state"), quotes.stream().map(q -> {
            boolean complete = !offers.containsKey(q.id().toString());
            return new Bidder(q.id(), q.labels().get("contactId"), q.text("state"), (Integer) q.get("days"), q.date("validUntil"), q.number("net"), q.number("total"), complete, complete && cheapest != null && q.number("net").compareTo(cheapest) == 0);
        }).toList(), lines);
    }

    /** What the stock module says is running low, with who sells it cheapest. */
    @GetMapping("/low")
    @Transactional(readOnly = true)
    public List<LowStock.Low> low() {
        Actor.current().require(Purchasing.ORDER + ".create");
        return low.find();
    }

    /** One draft order for each supplier and warehouse. */
    @PostMapping("/low")
    @Transactional
    public Made orderLow(@RequestBody TakeAll all) {
        Actor.current().require(Purchasing.ORDER + ".create");
        if (all.rows() == null || all.rows().isEmpty()) throw Problem.invalid("Choose what to order first.");
        return new Made(low.order(all.rows(), null));
    }

    @GetMapping("/tenders/{id}")
    @Transactional(readOnly = true)
    public Tenders.View tender(@PathVariable UUID id) { return tenders.view(id); }

    @PostMapping("/tenders/{id}/bids")
    @Transactional
    public void bid(@PathVariable UUID id, @RequestBody Tenders.NewBid bid) { tenders.bid(id, bid); }

    @PutMapping("/tenders/{id}/bids/{bid}/points")
    @Transactional
    public void points(@PathVariable UUID id, @PathVariable UUID bid, @RequestBody java.util.Map<String, Integer> points) { tenders.rate(id, bid, points); }

    @PostMapping("/tenders/{id}/award")
    @Transactional
    public void award(@PathVariable UUID id, @RequestBody Tenders.Award award) { tenders.award(id, award); }
}
