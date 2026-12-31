package com.modulyard.purchasing.internal;

import com.modulyard.contacts.ContactLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Tenders with sealed bids: nobody reads a price before the closing time, then every bid gets points, and the award says why. */
@Component
class Tenders {

    static final String TENDER = "purchasing.tender", OPEN = "purchasing.tender.open", AWARD = "purchasing.tender.award";

    record Point(UUID id, String name, int weight) {}
    /** @param amount null while sealed; @param pricePoints 100 for the lowest; @param total null until every point is given */
    record Bid(UUID id, UUID supplierId, String supplier, OffsetDateTime receivedAt, String enteredBy, BigDecimal amount, String terms, BigDecimal pricePoints, Map<String, Integer> points, BigDecimal total) {}
    record View(String state, OffsetDateTime closesAt, boolean closed, int priceWeight, List<Point> points, List<Bid> bids, UUID winnerId, String reason, boolean mayBid, boolean mayAward) {}
    record NewBid(UUID supplierId, BigDecimal amount, String terms) {}
    record Award(UUID bid, String reason) {}
    private record Content(BigDecimal amount, String terms) {}

    private static final int NONCE = 12;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ContactLookup contacts;
    private final Numbers numbers;
    private final Company.Current companies;
    private final History history;
    private final JsonMapper json;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    Tenders(DSLContext db, ObjectProvider<Records> records, ContactLookup contacts, Numbers numbers, Company.Current companies, History history, JsonMapper json, @Value("${modulyard.secret-key}") String hexKey) throws GeneralSecurityException {
        this.db = db;
        this.records = records;
        this.contacts = contacts;
        this.numbers = numbers;
        this.companies = companies;
        this.history = history;
        this.json = json;
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(HexFormat.of().parseHex(hexKey), "HmacSHA256"));
        this.key = new SecretKeySpec(mac.doFinal("modulyard sealed bids 1".getBytes()), "AES");
    }

    void check(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        if (d.get("closesAt") instanceof OffsetDateTime at && !at.isAfter(OffsetDateTime.now())) d.problem("closesAt", "Choose a time that is still to come.");
        int sum = d.lines("points").stream().mapToInt(l -> l.get("weight") instanceof Integer n ? n : 0).sum();
        for (int i = 0; i < d.lines("points").size(); i++) if (!(d.lines("points").get(i).get("weight") instanceof Integer n) || n < 1 || n > 100) d.problem("points." + i + ".weight", "Use between 1 and 100.");
        if (sum > 100) d.problem("points", "Together these are more than 100%.");
        // What is left is for the price, so the whole is always 100.
        d.set("priceWeight", Math.max(0, 100 - sum));
        if (d.isNew()) d.set("number", numbers.next("TND", companies.get().today(), null));
    }

    void start(Rec t) {
        if (!((OffsetDateTime) t.get("closesAt")).isAfter(OffsetDateTime.now())) throw Problem.conflict("The closing time has passed. Choose a later one first.");
        records.getObject().set(TENDER, t.id(), Map.of("state", "RUNNING"), "started");
    }

    void cancel(Rec t) { records.getObject().set(TENDER, t.id(), Map.of("state", "CANCELLED"), "cancelled"); }

    View view(UUID id) {
        var t = records.getObject().get(TENDER, id);
        var points = t.lines("points").stream().map(l -> new Point((UUID) l.get("id"), (String) l.get("name"), (Integer) l.get("weight"))).toList();
        int priceWeight = (Integer) t.get("priceWeight");
        var rows = db.fetch("SELECT b.id, b.supplier_id, c.name, b.received_at, u.name, b.amount, b.terms, b.points FROM purchasing.tender_bid b JOIN contacts.contact c ON c.id = b.supplier_id JOIN platform.app_user u ON u.id = b.entered_by WHERE b.tender_id = ?::uuid ORDER BY b.received_at, b.id", id);
        var lowest = rows.stream().map(r -> r.get(5, BigDecimal.class)).filter(java.util.Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        var bids = new ArrayList<Bid>();
        for (var r : rows) {
            var amount = r.get(5, BigDecimal.class);
            var given = points(r.get(7, JSONB.class));
            var price = amount == null ? null : lowest.multiply(BigDecimal.valueOf(100)).divide(amount, 1, RoundingMode.HALF_UP);
            BigDecimal total = null;
            if (amount != null && points.stream().allMatch(p -> given.containsKey(p.id().toString()))) {
                total = price.multiply(BigDecimal.valueOf(priceWeight));
                for (var p : points) total = total.add(BigDecimal.valueOf((long) given.get(p.id().toString()) * p.weight()));
                total = total.movePointLeft(2).setScale(1, RoundingMode.HALF_UP);
            }
            bids.add(new Bid(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, OffsetDateTime.class), r.get(4, String.class), amount, r.get(6, String.class), price, given, total));
        }
        if (!t.is("state", "RUNNING")) bids.sort(Comparator.comparing(Bid::total, Comparator.nullsLast(Comparator.reverseOrder())));
        var closes = (OffsetDateTime) t.get("closesAt");
        return new View(t.text("state"), closes, !closes.isAfter(OffsetDateTime.now()), priceWeight, points, bids, t.link("winnerId"), t.text("awardReason"), Actor.current().can(TENDER + ".edit"), Actor.current().can(AWARD));
    }

    /** Sending it again before the closing time takes the place of the first one. */
    void bid(UUID id, NewBid wish) {
        records.getObject().need(TENDER, id, ".edit");
        if (wish.supplierId() == null) throw Problem.invalidField("supplierId", "Choose a supplier.");
        if (wish.amount() == null || wish.amount().signum() <= 0) throw Problem.invalidField("amount", "Enter the price.");
        if (wish.terms() != null && wish.terms().length() > 5000) throw Problem.invalidField("terms", "Use at most 5,000 characters.");
        var t = records.getObject().lock(TENDER, id);
        if (!t.is("state", "RUNNING")) throw Problem.conflict("This tender takes no bids now.");
        if (!((OffsetDateTime) t.get("closesAt")).isAfter(OffsetDateTime.now())) throw Problem.conflict("The closing time has passed.");
        var supplier = contacts.get(wish.supplierId());
        if (supplier.blocked()) throw Problem.invalidField("supplierId", "This contact is blocked: " + supplier.blockReason());
        boolean again = db.fetchOne("SELECT 1 FROM purchasing.tender_bid WHERE tender_id = ?::uuid AND supplier_id = ?::uuid LIMIT 1", id, wish.supplierId()) != null;
        db.execute("""
                INSERT INTO purchasing.tender_bid (company_id, tender_id, supplier_id, sealed, entered_by) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?, ?::uuid)
                ON CONFLICT (company_id, tender_id, supplier_id) DO UPDATE SET sealed = excluded.sealed, entered_by = excluded.entered_by, received_at = now()""",
                id, wish.supplierId(), run(Cipher.ENCRYPT_MODE, place(id, wish.supplierId()), json.writeValueAsBytes(new Content(wish.amount(), wish.terms())), null), Actor.current().userId());
        history.add(TENDER, id, (again ? "replaced the bid of " : "received a bid of ") + supplier.name());
    }

    void open(Rec t) {
        if (((OffsetDateTime) t.get("closesAt")).isAfter(OffsetDateTime.now())) throw Problem.conflict("Bids stay closed until " + companies.get().date(((OffsetDateTime) t.get("closesAt")).atZoneSameInstant(companies.get().timeZone()).toLocalDate()) + ", " + ((OffsetDateTime) t.get("closesAt")).atZoneSameInstant(companies.get().timeZone()).toLocalTime().withSecond(0).withNano(0) + ".");
        var bids = db.fetch("SELECT id, supplier_id, sealed FROM purchasing.tender_bid WHERE tender_id = ?::uuid", t.id());
        if (bids.isEmpty()) throw Problem.conflict("There are no bids. Cancel this tender, or make a new one.");
        for (var b : bids) {
            var stored = b.get(2, byte[].class);
            var content = json.readValue(run(Cipher.DECRYPT_MODE, place(t.id(), b.get(1, UUID.class)), Arrays.copyOfRange(stored, NONCE, stored.length), Arrays.copyOf(stored, NONCE)), Content.class);
            db.execute("UPDATE purchasing.tender_bid SET amount = ?, terms = ? WHERE id = ?::uuid", content.amount(), content.terms(), b.get(0, UUID.class));
        }
        var values = new HashMap<String, Object>(Map.of("state", "OPENED", "openedAt", OffsetDateTime.now()));
        values.put("openedById", Actor.current().userId());
        records.getObject().set(TENDER, t.id(), values, "opened the bids");
    }

    void rate(UUID id, UUID bid, Map<String, Integer> given) {
        Actor.current().require(AWARD);
        var t = records.getObject().lock(TENDER, id);
        if (!t.is("state", "OPENED")) throw Problem.conflict("Points are given after the bids are opened, and before the award.");
        var known = t.lines("points").stream().map(l -> l.get("id").toString()).toList();
        for (var e : given.entrySet()) if (!known.contains(e.getKey()) || e.getValue() == null || e.getValue() < 0 || e.getValue() > 100) throw Problem.invalidField("points", "Give between 0 and 100 points.");
        if (db.execute("UPDATE purchasing.tender_bid SET points = ?::jsonb WHERE id = ?::uuid AND tender_id = ?::uuid", JSONB.valueOf(json.writeValueAsString(given)), bid, id) == 0) throw Problem.notFound();
        history.add(TENDER, id, "gave points to a bid");
    }

    void award(UUID id, Award wish) {
        Actor.current().require(AWARD);
        records.getObject().lock(TENDER, id);
        var view = view(id);
        if (!view.state().equals("OPENED")) throw Problem.conflict("Open the bids first.");
        var bid = view.bids().stream().filter(b -> b.id().equals(wish.bid())).findFirst().orElseThrow(Problem::notFound);
        if (view.bids().stream().anyMatch(b -> b.total() == null)) throw Problem.conflict("Give every bid its points first.");
        boolean best = view.bids().stream().noneMatch(b -> b.total().compareTo(bid.total()) > 0);
        if (!best && (wish.reason() == null || wish.reason().isBlank())) throw Problem.invalidField("reason", "This is not the bid with the most points. Say why it wins.");
        var values = new HashMap<String, Object>(Map.of("state", "AWARDED", "winnerId", bid.supplierId(), "awardedOn", companies.get().today()));
        values.put("awardReason", wish.reason() == null || wish.reason().isBlank() ? "Most points: " + bid.total().stripTrailingZeros().toPlainString() : wish.reason().strip());
        records.getObject().set(TENDER, id, values, "awarded to " + bid.supplier());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Integer> points(JSONB stored) { return json.readValue(stored.data(), Map.class); }

    /** Sealed text that is copied to another tender or supplier does not open. */
    private static byte[] place(UUID tender, UUID supplier) { return (tender + " " + supplier).getBytes(); }

    private byte[] run(int mode, byte[] place, byte[] content, byte[] known) {
        try {
            var nonce = known == null ? new byte[NONCE] : known;
            if (known == null) random.nextBytes(nonce);
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(place);
            var made = cipher.doFinal(content);
            return known != null ? made : ByteBuffer.allocate(NONCE + made.length).put(nonce).put(made).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("A sealed bid cannot be read. The secret key of the app may have changed.", e);
        }
    }
}
