package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;
import static com.modulyard.pharmacy.internal.Care.blank;
import static com.modulyard.pharmacy.internal.Care.plain;

import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** The book of controlled medicines, where lines are only added, and the temperatures of the fridges. */
@Component
class Book {

    record Line(UUID id, OffsetDateTime at, String kind, BigDecimal change, BigDecimal balance, String text, String witness, String person, UUID fill, String fillNumber) {}
    /** @param quantity what came in, was destroyed, or was counted */
    record Entry(String kind, BigDecimal quantity, String text, String witness) {}
    record Reading(UUID id, OffsetDateTime at, BigDecimal degrees, boolean good, String note, String person) {}

    private final DSLContext db;
    private final ObjectProvider<Notifications> notifications;
    private final ThreadLocal<Boolean> quiet = ThreadLocal.withInitial(() -> false);

    Book(DSLContext db, ObjectProvider<Notifications> notifications) {
        this.db = db;
        this.notifications = notifications;
    }

    /** Our own movements of stock are written down when something is handed out, and not twice. */
    <T> T quietly(Supplier<T> work) {
        quiet.set(true);
        try { return work.get(); } finally { quiet.remove(); }
    }
    BigDecimal balance(UUID medicine) {
        var last = db.fetchOne("SELECT balance FROM pharmacy.register WHERE medicine_id = ?::uuid ORDER BY place DESC LIMIT 1", medicine);
        return last == null ? BigDecimal.ZERO : last.get(0, BigDecimal.class);
    }
    void write(UUID medicine, String kind, BigDecimal change, UUID fill, String text, String witness) {
        var name = db.fetchSingle("SELECT name FROM pharmacy.medicine WHERE id = ?::uuid FOR UPDATE", medicine).get(0);
        var balance = balance(medicine).add(change);
        if (balance.signum() < 0) throw Problem.conflict("The book says that there are only " + plain(balance(medicine)) + " of " + name + ". Count it and correct the book first.");
        db.execute("INSERT INTO pharmacy.register (company_id, medicine_id, place, kind, change, balance, fill_id, text, witness, user_id) VALUES (?::uuid, ?::uuid, (SELECT coalesce(max(r.place), 0) + 1 FROM pharmacy.register r WHERE r.medicine_id = ?::uuid), ?, ?, ?, ?::uuid, ?, ?, ?::uuid)",
                Actor.current().requireCompany(), medicine, medicine, kind, change, balance, fill, text, witness, Actor.current().userId());
    }
    void enter(UUID medicine, Entry e) {
        var m = db.fetchOne("SELECT controlled FROM pharmacy.medicine WHERE id = ?::uuid FOR UPDATE", medicine);
        if (m == null || !m.get(0, Boolean.class)) throw Problem.notFound();
        if (e.kind() == null || !List.of("IN", "COUNT", "DESTROYED").contains(e.kind())) throw Problem.invalidField("kind", "Choose what happened.");
        boolean count = e.kind().equals("COUNT");
        if (e.quantity() == null || (count ? e.quantity().signum() < 0 : e.quantity().signum() <= 0)) throw Problem.invalidField("quantity", count ? "Use 0 or more." : "Enter more than 0.");
        var change = count ? e.quantity().subtract(balance(medicine)) : e.kind().equals("IN") ? e.quantity() : e.quantity().negate();
        boolean differs = count && change.signum() != 0;
        if ((differs || e.kind().equals("DESTROYED")) && blank(e.text()) == null) throw Problem.invalidField("text", differs ? "The book says " + plain(balance(medicine)) + ". Write down why it differs." : "Write down why and how.");
        if (!e.kind().equals("IN") && blank(e.witness()) == null) throw Problem.invalidField("witness", "Who was with you?");
        write(medicine, e.kind(), change, null, blank(e.text()) == null && count ? "Counted, and right" : blank(e.text()), blank(e.witness()));
    }
    List<Line> lines(UUID medicine) {
        return db.fetch("SELECT r.id, r.at, r.kind, r.change, r.balance, r.text, r.witness, u.name, r.fill_id, f.number FROM pharmacy.register r LEFT JOIN platform.app_user u ON u.id = r.user_id LEFT JOIN pharmacy.fill f ON f.id = r.fill_id WHERE r.medicine_id = ?::uuid ORDER BY r.place DESC LIMIT 500", medicine)
                .map(r -> new Line(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, UUID.class), r.get(9, String.class)));
    }

    /** Controlled medicines that came in or left with a document of the stock module. */
    @EventListener
    void moved(Goods.Done done) {
        if (done.cancelled() || quiet.get()) return;
        boolean in = done.type().equals("inventory.receipt");
        if (!in && !done.type().equals("inventory.delivery")) return;
        for (var l : done.lines()) {
            if (l.quantity().signum() == 0) continue;
            var m = db.fetchOne("SELECT id FROM pharmacy.medicine WHERE item_id = ?::uuid AND controlled AND archived_at IS NULL", l.item());
            if (m != null) write(m.get(0, UUID.class), in ? "IN" : "OUT", in ? l.quantity() : l.quantity().negate(), null, (in ? "Came in with " : "Left with ") + done.number(), null);
        }
    }

    // ---- fridges

    void read(UUID fridge, BigDecimal degrees, String note) {
        var f = db.fetchOne("SELECT name, lowest, highest, owner_id FROM pharmacy.fridge WHERE id = ?::uuid AND archived_at IS NULL", fridge);
        if (f == null) throw Problem.notFound();
        if (degrees == null || degrees.abs().compareTo(BigDecimal.valueOf(100)) > 0) throw Problem.invalidField("degrees", "Enter the temperature.");
        boolean good = degrees.compareTo(f.get(1, BigDecimal.class)) >= 0 && degrees.compareTo(f.get(2, BigDecimal.class)) <= 0;
        if (!good && blank(note) == null) throw Problem.invalidField("note", "This is outside " + plain(f.get(1, BigDecimal.class)) + " to " + plain(f.get(2, BigDecimal.class)) + ". Write down what you did about it.");
        db.execute("INSERT INTO pharmacy.reading (company_id, fridge_id, degrees, good, note, user_id) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::uuid)", Actor.current().requireCompany(), fridge, degrees, good, blank(note), Actor.current().userId());
        if (!good && f.get(3) != null && !f.get(3).equals(Actor.current().userId())) notifications.getObject().send(Notifications.Kind.ALERT, List.of(f.get(3, UUID.class)), f.get(0) + " is at " + plain(degrees) + " °C. Look at what is in it.", FRIDGE, fridge);
    }
    List<Reading> readings(UUID fridge) {
        return db.fetch("SELECT r.id, r.at, r.degrees, r.good, r.note, u.name FROM pharmacy.reading r LEFT JOIN platform.app_user u ON u.id = r.user_id WHERE r.fridge_id = ?::uuid ORDER BY r.at DESC LIMIT 200", fridge)
                .map(r -> new Reading(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, BigDecimal.class), r.get(3, Boolean.class), r.get(4, String.class), r.get(5, String.class)));
    }
}
