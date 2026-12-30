package com.modulyard.storerooms.internal;

import static com.modulyard.storerooms.Storerooms.GOODS;
import static com.modulyard.storerooms.Storerooms.ORDER;
import static java.math.BigDecimal.ZERO;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.storerooms.internal.StorageContracts.Contract;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Boxes and goods that we keep for others: where they stand, and what happens to them. */
@Component
class Kept {

    record Receive(String description, Integer quantity, String place, BigDecimal monthly, BigDecimal movement) {}
    record Ask(Integer quantity, String kind, String note) {}
    record Goods(UUID id, String number, String description, int quantity, int remaining, int asked, String place, LocalDate receivedOn, BigDecimal monthly, BigDecimal movement) {}
    record Order(UUID id, String number, UUID goods, String goodsNumber, int quantity, String kind, String state, LocalDate askedOn, LocalDate doneOn, String certificate, String note, String place, String customer) {}

    private final DSLContext db;
    private final StorageContracts contracts;
    private final StorageMoney money;
    private final Company.Current companies;
    private final Numbers numbers;
    private final History history;

    Kept(DSLContext db, StorageContracts contracts, StorageMoney money, Company.Current companies, Numbers numbers, History history) {
        this.db = db;
        this.contracts = contracts;
        this.money = money;
        this.companies = companies;
        this.numbers = numbers;
        this.history = history;
    }

    private static int count(Integer quantity, int most) {
        if (quantity == null || quantity < 1 || quantity > most) throw Problem.invalidField("quantity", most < 1 ? "Nothing is left here." : "Enter 1 to " + most + ".");
        return quantity;
    }

    UUID receive(Contract c, Receive r) {
        contracts.active(c);
        var today = contracts.today();
        int quantity = count(r.quantity(), 100_000);
        var movement = contracts.amount(r.movement(), "movement", ZERO);
        var number = numbers.next("STK", today);
        var id = db.fetchSingle("""
                INSERT INTO storerooms.goods (company_id, name, contract_id, description, quantity, remaining, place, received_on, monthly, movement, owner_id, created_by)
                VALUES (?::uuid, ?, ?::uuid, ?, ?, ?, ?, ?::date, ?, ?, ?::uuid, ?::uuid) RETURNING id""", contracts.company(), number, c.id(), StorageContracts.required(r.description(), "description", 1000), quantity, quantity,
                StorageContracts.required(r.place(), "place", 100), today, contracts.amount(r.monthly(), "monthly", ZERO), movement, Actor.current().userId(), Actor.current().userId()).get(0, UUID.class);
        if (movement.signum() > 0) money.charge(c, "in:" + id, quantity + " boxes received, " + number, movement.multiply(BigDecimal.valueOf(quantity)), null);
        history.add(GOODS, id, "received");
        money.bill(c.id());
        return id;
    }

    void place(UUID goods, String place) {
        if (db.execute("UPDATE storerooms.goods SET place = ?, updated_at = now(), version = version + 1 WHERE id = ?::uuid", StorageContracts.required(place, "place", 100), goods) == 0) throw Problem.notFound();
        history.add(GOODS, goods, "moved to " + place.strip());
    }

    /** @param contract only goods of this contract, or null at the desk */
    UUID order(UUID goods, UUID contract, Ask a) {
        var g = db.fetchOptional("SELECT remaining - (SELECT coalesce(sum(o.quantity), 0)::int FROM storerooms.store_order o WHERE o.goods_id = g.id AND o.state = 'ASKED'), contract_id FROM storerooms.goods g WHERE id = ?::uuid AND (?::uuid IS NULL OR contract_id = ?::uuid) FOR UPDATE OF g", goods, contract, contract).orElseThrow(Problem::notFound);
        contracts.active(contracts.get(g.get(1, UUID.class), false));
        if (!List.of("RETURN", "DESTROY").contains(a.kind() == null ? "" : a.kind())) throw Problem.invalidField("kind", "Choose what to do.");
        var today = contracts.today();
        var id = db.fetchSingle("INSERT INTO storerooms.store_order (company_id, name, goods_id, quantity, kind, asked_on, note, owner_id, created_by) VALUES (?::uuid, ?, ?::uuid, ?, ?, ?::date, ?, ?::uuid, ?::uuid) RETURNING id",
                contracts.company(), numbers.next("STO", today), goods, count(a.quantity(), g.get(0, Integer.class)), a.kind(), today, StorageContracts.optional(a.note(), 1000), Actor.current().userId(), Actor.current().userId()).get(0, UUID.class);
        history.add(ORDER, id, contract == null ? "asked at the desk" : "asked by the customer");
        return id;
    }

    void done(UUID id) {
        contracts.serialize();
        var o = db.fetchOptional("SELECT o.name, o.goods_id, o.quantity, o.kind, o.state, g.name, g.contract_id, g.movement, g.description FROM storerooms.store_order o JOIN storerooms.goods g ON g.id = o.goods_id WHERE o.id = ?::uuid FOR UPDATE", id).orElseThrow(Problem::notFound);
        if (!"ASKED".equals(o.get(4))) throw Problem.conflict("This order is finished already.");
        var c = contracts.get(o.get(6, UUID.class), true);
        var today = contracts.today();
        int quantity = o.get(2, Integer.class);
        boolean destroy = "DESTROY".equals(o.get(3));
        db.execute("UPDATE storerooms.goods SET remaining = remaining - ?, updated_at = now(), version = version + 1 WHERE id = ?::uuid", quantity, o.get(1));
        var who = db.fetchOne("SELECT name FROM platform.app_user WHERE id = ?::uuid", Actor.current().userId());
        var words = !destroy ? null : companies.get().name() + " confirms that " + quantity + " boxes of " + o.get(5) + " (" + o.get(8) + "), kept for " + c.number() + ", were destroyed on " + companies.get().date(today) + (who == null ? "." : ". Done by " + who.get(0) + ".");
        db.execute("UPDATE storerooms.store_order SET state = 'DONE', done_on = ?::date, certificate = ?, updated_at = now(), version = version + 1 WHERE id = ?::uuid", today, words, id);
        history.add(ORDER, id, destroy ? "destroyed" : "brought back");
        var movement = o.get(7, BigDecimal.class);
        if (movement.signum() > 0) money.charge(c, "move:" + id, quantity + " boxes " + (destroy ? "destroyed" : "brought back") + ", " + o.get(0), movement.multiply(BigDecimal.valueOf(quantity)), null);
        if (destroy) contracts.mail(c.email(), "Certificate " + o.get(0), words);
        money.bill(c.id());
    }

    void cancel(UUID id) {
        if (db.execute("UPDATE storerooms.store_order SET state = 'CANCELLED', updated_at = now(), version = version + 1 WHERE id = ?::uuid AND state = 'ASKED'", id) == 0) throw Problem.conflict("This order is finished already.");
        history.add(ORDER, id, "cancelled");
    }

    List<Goods> goods(UUID contract) {
        return db.fetch("SELECT g.id, g.name, g.description, g.quantity, g.remaining, (SELECT coalesce(sum(o.quantity), 0)::int FROM storerooms.store_order o WHERE o.goods_id = g.id AND o.state = 'ASKED'), g.place, g.received_on, g.monthly, g.movement FROM storerooms.goods g WHERE g.contract_id = ?::uuid ORDER BY g.name LIMIT 500", contract)
                .map(r -> new Goods(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, String.class), r.get(7, LocalDate.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class)));
    }
    /** @param contract or null for everything that waits */
    List<Order> orders(UUID contract) {
        return db.fetch("""
                SELECT o.id, o.name, g.id, g.name, o.quantity, o.kind, o.state, o.asked_on, o.done_on, o.certificate, o.note, g.place, k.name FROM storerooms.store_order o JOIN storerooms.goods g ON g.id = o.goods_id JOIN storerooms.contract c ON c.id = g.contract_id JOIN contacts.contact k ON k.id = c.contact_id
                 WHERE CASE WHEN ?::uuid IS NULL THEN o.state = 'ASKED' ELSE c.id = ?::uuid END ORDER BY o.state <> 'ASKED', o.name DESC LIMIT 200""", contract, contract)
                .map(r -> new Order(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, String.class), r.get(6, String.class), r.get(7, LocalDate.class), r.get(8, LocalDate.class), r.get(9, String.class), r.get(10, String.class), r.get(11, String.class), r.get(12, String.class)));
    }
}
