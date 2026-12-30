package com.modulyard.website.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.JSONB;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class PurchaseRequests {

    record Item(UUID item, String name, BigDecimal quantity, BigDecimal price, BigDecimal amount, BigDecimal tax) {}
    record Quote(Basket.Cart cart, List<Item> items, BigDecimal total, BigDecimal delivery, BigDecimal tax,
                 Basket.Way way, String pay, BigDecimal giftAmount, boolean taxIncluded, String terms) {}
    record Request(UUID id, String state, String reference, String requestedBy, BigDecimal total, String pay,
                   String destination, List<Item> items, OffsetDateTime createdAt, boolean canDecide, boolean canContinue) {}

    private static final String REQUEST = """
            SELECT p.*, b.name AS requester FROM website.purchase_request p JOIN website.buyer b ON b.id = p.buyer_id
            """;

    private final DSLContext db;
    private final Sites sites;
    private final JsonMapper json;

    PurchaseRequests(DSLContext db, Sites sites, JsonMapper json) {
        this.db = db;
        this.sites = sites;
        this.json = json;
    }

    /** Called with the cart locked, before committing any order, stock or payment changes. */
    Request gate(Buyers.Buyer buyer, Basket.Cart cart, Basket.Sum sum, Sites.Site site, String pay) {
        var latest = db.fetchOne(REQUEST + """
                 WHERE p.cart_id = ?::uuid AND p.state <> 'REPLACED' FOR UPDATE OF p
                """, cart.id());
        if (latest == null && (buyer == null || !buyer.purchaseApproval())) return null;
        if (buyer == null || latest != null && (!buyer.id().equals(latest.get("buyer_id", UUID.class))
                || !buyer.contact().equals(latest.get("contact_id", UUID.class)) || !Objects.equals(sites.now(), latest.get("site_id", UUID.class))))
            throw Problem.notAllowed("Sign in as the buyer who submitted this basket.");
        var quote = new Quote(cart, sum.lines().stream().map(l -> new Item(l.item(), l.name(), l.quantity(), l.price(), l.amount(), l.tax())).toList(),
                sum.total(), sum.delivery(), sum.tax(), sum.way(), pay, sum.gift() == null ? null : sum.gift().amount(), site.taxIncluded(), site.termsLink());
        var snapshot = json.writeValueAsString(quote);
        if (latest != null) {
            var id = latest.get("id", UUID.class);
            if (db.fetchSingle("SELECT snapshot = ?::jsonb FROM website.purchase_request WHERE id = ?::uuid", snapshot, id).get(0, Boolean.class))
                return request(latest, buyer);
            db.execute("UPDATE website.purchase_request SET state = 'REPLACED' WHERE id = ?::uuid", id);
        }
        var id = db.fetchSingle("""
                INSERT INTO website.purchase_request (company_id, site_id, cart_id, buyer_id, contact_id, state, snapshot)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, 'WAITING', ?::jsonb) RETURNING id
                """, Actor.current().requireCompany(), sites.now(), cart.id(), buyer.id(), buyer.contact(), snapshot).get(0, UUID.class);
        return request(db.fetchSingle(REQUEST + " WHERE p.id = ?::uuid", id), buyer);
    }

    void ordered(Request request, UUID order) {
        if (request != null) db.execute("UPDATE website.purchase_request SET state = 'ORDERED', order_id = ?::uuid WHERE id = ?::uuid", order, request.id());
    }

    List<Request> list(Buyers.Buyer buyer) {
        if (buyer == null) throw Problem.notAllowed("Sign in as a business buyer first.");
        return db.fetch(REQUEST + """
                 WHERE p.site_id IS NOT DISTINCT FROM ?::uuid AND p.contact_id = ?::uuid AND (p.buyer_id = ?::uuid OR ?)
                 ORDER BY p.created_at DESC, p.id DESC LIMIT 100
                """, sites.now(), buyer.contact(), buyer.id(), buyer.approvesPurchases()).map(row -> request(row, buyer));
    }

    Request decide(Buyers.Buyer buyer, UUID id, boolean approve) {
        if (buyer == null || !buyer.approvesPurchases()) throw Problem.notAllowed("A business approver must review this.");
        var row = db.fetchOne(REQUEST + """
                 WHERE p.id = ?::uuid AND p.site_id IS NOT DISTINCT FROM ?::uuid AND p.contact_id = ?::uuid FOR UPDATE OF p
                """, id, sites.now(), buyer.contact());
        if (row == null) throw Problem.notFound();
        if (buyer.id().equals(row.get("buyer_id", UUID.class))) throw Problem.notAllowed("Another person must review this purchase.");
        var state = approve ? "APPROVED" : "REJECTED";
        if (state.equals(row.get("state", String.class))) return request(row, buyer);
        if (!"WAITING".equals(row.get("state", String.class))) throw Problem.conflict("This purchase has already been reviewed or replaced.");
        db.execute("UPDATE website.purchase_request SET state = ?, decided_by = ?::uuid, decided_at = now() WHERE id = ?::uuid", state, buyer.id(), id);
        return request(db.fetchSingle(REQUEST + " WHERE p.id = ?::uuid", id), buyer);
    }

    private Request request(Record row, Buyers.Buyer buyer) {
        JsonNode value = json.readTree(row.get("snapshot", JSONB.class).data());
        Quote quote = json.treeToValue(value, Quote.class);
        var state = row.get("state", String.class);
        var cart = quote.cart();
        var destination = cart.kind().equals("COLLECT") ? "Collect" : cart.address();
        boolean own = buyer.id().equals(row.get("buyer_id", UUID.class));
        return new Request(row.get("id", UUID.class), state, cart.reference(), row.get("requester", String.class), quote.total(), quote.pay(), destination,
                quote.items(), row.get("created_at", OffsetDateTime.class), "WAITING".equals(state) && buyer.approvesPurchases() && !own, "APPROVED".equals(state) && own);
    }
}
