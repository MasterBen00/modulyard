package com.modulyard.pos.internal;

import com.modulyard.catalogue.Collecting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Hands over orders that were made elsewhere, and takes the money for them into this shift. */
@Component
class Collections {

    record Handed(UUID key, UUID shiftId, UUID cashierId, UUID methodId, String reference) {}

    private final DSLContext db;
    private final PosRules rules;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Collecting> places;

    Collections(DSLContext db, PosRules rules, ObjectProvider<Records> records, ObjectProvider<Collecting> places) {
        this.db = db;
        this.rules = rules;
        this.records = records;
        this.places = places;
    }

    boolean any() { return places.stream().findAny().isPresent(); }

    List<Collecting.Order> waiting(String text) { return places.orderedStream().flatMap(p -> p.waiting(text).stream()).toList(); }

    void hand(String type, UUID id, Handed h) {
        if (h.key() == null) throw Problem.invalid("This has no key.");
        var shift = records.getObject().lock(com.modulyard.pos.Pos.SHIFT, h.shiftId());
        if (!shift.is("state", "OPEN")) throw Problem.conflict("This shift is closed.");
        // The answer got lost on the way: it is done already.
        if (db.fetchOne("SELECT 1 FROM pos.deposit WHERE client_key = ? LIMIT 1", h.key().toString()) != null) return;
        var cashier = rules.cashier(h.cashierId()).id();
        var place = places.orderedStream().filter(p -> p.type().equals(type)).findFirst().orElseThrow(Problem::notFound);
        var order = place.need(id);
        if (order.toPay().signum() <= 0) {
            place.collected(id, null, null);
            return;
        }
        if (h.methodId() == null) throw Problem.invalidField("methodId", "Choose how it is paid.");
        var method = records.getObject().get(com.modulyard.pos.Pos.METHOD, h.methodId());
        if (!List.of("CASH", "CARD", "WALLET").contains(method.text("kind"))) throw Problem.invalidField("methodId", "This is paid in cash, by card or with a wallet.");
        boolean cash = method.is("kind", "CASH");
        db.execute("INSERT INTO pos.deposit (company_id, order_type, order_id, order_number, shift_id, cashier_id, method_id, amount, reference, client_key) VALUES (?::uuid, ?, ?::uuid, ?, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?)", Actor.current().requireCompany(), type, id, order.number(),
                shift.id(), cashier, method.id(), order.toPay(), h.reference() == null || h.reference().isBlank() ? null : h.reference().strip(), h.key().toString());
        place.collected(id, cash ? records.getObject().get(com.modulyard.pos.Pos.TILL, shift.link("tillId")).link("accountId") : method.link("accountId"), method.text("kind"));
    }
}
