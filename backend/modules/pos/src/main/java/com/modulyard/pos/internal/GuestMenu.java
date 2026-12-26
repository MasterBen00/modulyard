package com.modulyard.pos.internal;

import com.modulyard.catalogue.Prices;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** The menu behind the code on a table. What guests ask for waits until somebody of the staff takes it. */
@Component
class GuestMenu {

    record Dish(UUID id, String name, String about, String contains, String price, boolean soldOut) {}
    record Part(String name, String about, List<Dish> dishes) {}
    record Menu(String company, String table, boolean order, boolean taxIncluded, List<Part> parts) {}
    record Wanted(UUID item, Integer quantity, String note) {}
    record Asking(UUID id, String kind, List<Wanted> dishes, String note) {}
    record Asked(UUID item, String name, int quantity, String note) {}
    record Ask(UUID id, UUID tableId, String table, String kind, String state, List<Asked> dishes, String note, OffsetDateTime at) {}
    record Card(UUID id, String name, String area, String key) {}

    /** One table cannot fill the screen of the staff. */
    private static final int WAITING = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DSLContext db;
    private final PosRules rules;
    private final Prices prices;
    private final Company.Current companies;
    private final JsonMapper json;

    GuestMenu(DSLContext db, PosRules rules, Prices prices, Company.Current companies, JsonMapper json) {
        this.db = db;
        this.rules = rules;
        this.prices = prices;
        this.companies = companies;
        this.json = json;
    }

    /** The company comes first, so that a page without a sign-in knows where to look. */
    private static String key(UUID company) {
        var secret = new byte[12];
        RANDOM.nextBytes(secret);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(ByteBuffer.allocate(28).putLong(company.getMostSignificantBits()).putLong(company.getLeastSignificantBits()).put(secret).array());
    }

    static UUID company(String key) {
        try {
            var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(key));
            if (bytes.remaining() == 28) return new UUID(bytes.getLong(), bytes.getLong());
        } catch (IllegalArgumentException e) { /* Not one of ours. */ }
        throw Problem.notFound();
    }

    /** What to print and put on the tables. */
    List<Card> cards() {
        var company = Actor.current().requireCompany();
        for (var id : db.fetch("SELECT id FROM pos.dining_table WHERE archived_at IS NULL AND menu_key IS NULL").getValues(0, UUID.class)) db.execute("UPDATE pos.dining_table SET menu_key = ? WHERE id = ?::uuid AND menu_key IS NULL", key(company), id);
        return db.resultQuery("SELECT id, name, area, menu_key FROM pos.dining_table WHERE archived_at IS NULL ORDER BY area NULLS FIRST, place, name").fetch(r -> new Card(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
    }

    private record Place(UUID id, String name, boolean order) {}
    private Place place(String key) {
        var how = rules.settings().menu();
        var t = how.equals("OFF") ? null : db.fetchOne("SELECT id, name FROM pos.dining_table WHERE menu_key = ? AND archived_at IS NULL", key);
        if (t == null) throw Problem.notFound();
        return new Place(t.get(0, UUID.class), t.get(1, String.class), how.equals("ORDER"));
    }

    Menu menu(String key) {
        var place = place(key);
        var company = companies.get();
        var parts = new LinkedHashMap<UUID, Part>();
        for (var r : db.fetch("""
                SELECT p.id, p.name, p.about, i.id, i.name, d.about, d.contains, d.sold_out, i.unit_id
                  FROM pos.menu_part p JOIN pos.menu_dish d ON d.parent_id = p.id JOIN catalogue.item i ON i.id = d.item_id
                 WHERE p.archived_at IS NULL AND i.archived_at IS NULL AND i.state = 'ACTIVE' ORDER BY p.place, p.name, p.id, d.position LIMIT 1000""")) {
            BigDecimal price;
            try {
                price = prices.find(new Prices.Ask(r.get(3, UUID.class), r.get(8, UUID.class), BigDecimal.ONE, null, null, null)).amount();
            } catch (Problem none) {
                // Nobody orders something without knowing what it costs.
                continue;
            }
            if (price == null) continue;
            parts.computeIfAbsent(r.get(0, UUID.class), id -> new Part(r.get(1, String.class), r.get(2, String.class), new ArrayList<>())).dishes()
                    .add(new Dish(r.get(3, UUID.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), company.currencyCode() + " " + company.money(price), r.get(7, Boolean.class)));
        }
        return new Menu(company.name(), place.name(), place.order(), rules.settings().taxIncluded(), List.copyOf(parts.values()));
    }

    private static String clean(String text, int most) {
        if (text == null || text.isBlank()) return null;
        var one = text.replaceAll("\\p{Cntrl}", " ").strip();
        return one.length() > most ? one.substring(0, most) : one;
    }

    UUID ask(String key, Asking a) {
        var place = place(key);
        if (!place.order()) throw Problem.conflict("Please order with our staff.");
        if (a.id() == null || a.kind() == null || !List.of("ORDER", "HELP", "BILL").contains(a.kind())) throw Problem.invalid("Choose what you want.");
        // The lock keeps two phones at one table from both slipping under the limit.
        db.execute("SELECT 1 FROM pos.dining_table WHERE id = ?::uuid FOR UPDATE", place.id());
        if (db.fetchOne("SELECT 1 FROM pos.guest_ask WHERE id = ?::uuid LIMIT 1", a.id()) != null) return a.id();
        var dishes = new ArrayList<Asked>();
        if (a.kind().equals("ORDER")) {
            if (a.dishes() == null || a.dishes().isEmpty()) throw Problem.invalid("Choose something first.");
            if (a.dishes().size() > 50) throw Problem.invalid("This is a lot at once. Please order with our staff.");
            for (var w : a.dishes()) {
                if (w.quantity() == null || w.quantity() < 1 || w.quantity() > 50) throw Problem.invalid("Choose between 1 and 50 of each.");
                var found = db.fetchOne("SELECT i.name, bool_and(d.sold_out) FROM pos.menu_dish d JOIN pos.menu_part p ON p.id = d.parent_id JOIN catalogue.item i ON i.id = d.item_id WHERE d.item_id = ?::uuid AND p.archived_at IS NULL AND i.archived_at IS NULL AND i.state = 'ACTIVE' GROUP BY i.name", w.item());
                if (found == null) throw Problem.conflict("Something you chose is not on the menu any more. Please look again.");
                if (found.get(1, Boolean.class)) throw Problem.conflict(found.get(0, String.class) + " is sold out. Please choose something else.");
                dishes.add(new Asked(w.item(), found.get(0, String.class), w.quantity(), clean(w.note(), 200)));
            }
        }
        if (db.fetchSingle("SELECT count(*) FROM pos.guest_ask WHERE table_id = ?::uuid AND state = 'NEW' AND asked_at > now() - interval '3 hours'", place.id()).get(0, Integer.class) >= WAITING) throw Problem.conflict("We have not looked at what you sent before. Please wait a moment.");
        db.execute("DELETE FROM pos.guest_ask WHERE asked_at < now() - interval '7 days'");
        db.execute("INSERT INTO pos.guest_ask (id, company_id, table_id, kind, dishes, note) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::jsonb, ?)", a.id(), Actor.current().requireCompany(), place.id(), a.kind(), json.writeValueAsString(dishes), clean(a.note(), 300));
        return a.id();
    }

    /** What became of it, for the phone that asked. */
    String state(String key, UUID ask) {
        var r = db.fetchOne("SELECT state FROM pos.guest_ask WHERE id = ?::uuid AND table_id = ?::uuid", ask, place(key).id());
        if (r == null) throw Problem.notFound();
        return r.get(0, String.class);
    }

    /** What waits for an answer. After three hours nobody waits any more. */
    List<Ask> waiting() {
        return db.resultQuery("SELECT a.id, a.table_id, t.name, a.kind, a.state, a.dishes::text, a.note, a.asked_at FROM pos.guest_ask a JOIN pos.dining_table t ON t.id = a.table_id WHERE a.state = 'NEW' AND a.asked_at > now() - interval '3 hours' ORDER BY a.asked_at")
                .fetch(r -> new Ask(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), List.of(json.readValue(r.get(5, String.class), Asked[].class)), r.get(6, String.class), r.get(7, OffsetDateTime.class)));
    }

    void answer(UUID ask, boolean take) {
        if (db.execute("UPDATE pos.guest_ask SET state = ?, answered_at = now() WHERE id = ?::uuid AND state = 'NEW'", take ? "TAKEN" : "REFUSED", ask) == 0) throw Problem.conflict("Somebody else answered this already.");
    }
}
