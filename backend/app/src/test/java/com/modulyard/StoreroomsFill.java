package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.StoreroomsDesk.*;

import org.springframework.stereotype.Component;

@Component
class StoreroomsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var s = new StoreroomsDesk(owner);
        var c = s.rented(s.a, month(-1), "secondName", "Sam", "secondEmail", IntegrationTest.newEmail());
        s.pay(c, 2000).is(422);
        s.pay(c, s.bill(c).get("left").asString()).ok();
        s.act(c, "rise", "day", day(40), "price", 330).ok();
        s.knock(s.code(c));
        var goods = s.act(c, "goods", "description", "Files", "quantity", 5, "place", "Rack 1", "monthly", 1, "movement", 2).ok().body().get("id").asString();
        owner.post("/api/storerooms/goods/" + goods + "/order", with("quantity", 1, "kind", "RETURN")).ok();
        owner.post("/api/storerooms/waiting", with("houseId", s.house, "size", "LARGE", "name", "Cleo", "email", IntegrationTest.newEmail())).ok();
        owner.post("/api/storerooms/rounds", with("floorId", s.floor, "name", "Locks", "dueOn", day(0))).ok();
        // Only a late payer has a step, and nobody here is late yet.
        IntegrationTest.everything().sql("INSERT INTO storerooms.debt_step (company_id, contract_id, invoice_id, step, on_date) SELECT c.company_id, c.id, i.id, 'REMINDER', current_date FROM storerooms.contract c JOIN accounting.invoice i ON i.company_id = c.company_id WHERE c.id = ?::uuid LIMIT 1").param(c).update();
    }
}
