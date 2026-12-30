package com.modulyard;

import static com.modulyard.DeliveryDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Jobs for sales orders and returns, when sales is in the app. */
class DeliveryWithSalesTest extends IntegrationTest {

    private static final String SOURCES = "/api/delivery/sources/";

    @Test
    void anOrderBecomesAJobAndIsCancelledWithIt() {
        var owner = signUp("Order jobs");
        var s = new SalesDesk(owner, Map.of("addresses", List.of(Map.of("purpose", "DELIVERY", "line1", "Green Road 3", "city", "Dhaka"))));
        var d = new DeliveryDesk(owner);
        var draft = s.draft("sales.order", Map.of(), List.of(SalesDesk.work("Table", 500)));
        owner.post(SOURCES + "sales.order/" + draft, Map.of()).is(409);
        var order = s.order(Map.of(), SalesDesk.work("Table", 500));
        var job = owner.post(SOURCES + "sales.order/" + order, Map.of("cashDue", 500)).ok().body().get("id").asString();
        assertThat(d.text(job, "address")).isEqualTo("Green Road 3, Dhaka");
        assertThat(d.text(job, "goods")).contains("Table");
        assertThat(d.text(job, "goodsValue")).startsWith("5");
        s.act("sales.order", order, "cancel").ok();
        assertThat(d.text(job, "state")).isEqualTo("CANCELLED");

        // Without stock in this company, a confirmed order is what starts a job by itself.
        d.settings("autoJobs", true).ok();
        var quiet = s.order(Map.of(), SalesDesk.work("Chair", 100));
        assertThat(d.count("job", "source_id = ?::uuid", quiet)).isZero();
        everything().sql("UPDATE platform.company SET modules_off = '{inventory}' WHERE id = ?").param(owner.companyId()).update();
        var auto = s.order(Map.of(), SalesDesk.work("Chair", 100));
        assertThat(d.count("job", "source_id = ?::uuid AND state = 'NEW'", auto)).isEqualTo(1);
    }

    @Test
    void cashFromTheDoorPaysTheInvoiceOnce() {
        var owner = signUp("Door cash");
        var books = new Books(owner);
        var s = new SalesDesk(owner, Map.of("addresses", List.of(Map.of("purpose", "DELIVERY", "line1", "Green Road 3", "city", "Dhaka"))));
        var d = new DeliveryDesk(owner);
        // One is billed, one is not yet, and one was paid by hand before the driver came back.
        String billed = s.order(Map.of(), SalesDesk.work("Table", 500)), later = s.order(Map.of(), SalesDesk.work("Chair", 100)), known = s.order(Map.of(), SalesDesk.work("Lamp", 50));
        var jobs = new java.util.ArrayList<String>();
        for (var o : List.of(billed, later, known)) jobs.add(owner.post(SOURCES + "sales.order/" + o, Map.of("cashDue", o.equals(billed) ? 500 : o.equals(later) ? 100 : 50)).ok().body().get("id").asString());
        var first = s.bill(billed);
        var third = s.bill(known);
        var driver = d.driver("Rahim", owner);
        var route = d.route(driver, jobs.toArray(String[]::new));
        send(owner, "START", "routeId", route).ok();
        int[] cash = {500, 100, 50};
        for (int i = 0; i < 3; i++) send(owner, "DONE", "stopId", d.stop(route, jobs.get(i)), "cash", cash[i]).ok();
        var box = books.account("1010");
        var by = Fill.add(owner, "accounting.receipt", Map.of("contactId", s.customer, "kind", "PAYMENT", "date", d.today().toString(), "accountId", box, "amount", 50, "lines", List.of(Map.of("documentId", third, "amount", 50))));
        s.act("accounting.receipt", by, "post").ok();

        var handover = owner.post("/api/delivery/handovers", Map.of("driver", driver, "amount", 650, "key", java.util.UUID.randomUUID())).ok().body().get("id").asString();
        var path = "/api/delivery/handovers/" + handover + "/deposit";
        addMember(owner, "Staff").post(path, Map.of("bankId", box, "version", 1)).is(403);
        owner.post(path, Map.of("version", 1)).is(422);
        var before = everything().sql("SELECT count(*) FROM accounting.receipt WHERE company_id = ?").param(owner.companyId()).query(Integer.class).single();
        owner.post(path, Map.of("bankId", box, "version", 1)).ok();
        owner.post(path, Map.of("bankId", box, "version", 1)).ok();
        assertThat(everything().sql("SELECT count(*) FROM accounting.receipt WHERE company_id = ?").param(owner.companyId()).query(Integer.class).single()).isEqualTo(before + 2);
        assertThat(owner.get("/api/records/accounting.invoice/" + first).ok().body().get("record").get("values").get("state").asString()).isEqualTo("PAID");
        assertThat(owner.get(path).ok().body().get("parcels").toString()).contains("\"byHand\":true", "\"byHand\":false");
        d.step(HANDOVER, handover, "cancel").is(409);
        // The money that came before the invoice waits as paid ahead.
        assertThat(everything().sql("SELECT sum(unused) FROM accounting.receipt WHERE company_id = ?").param(owner.companyId()).query(java.math.BigDecimal.class).single()).isEqualByComparingTo("100");
        books.check();
    }

    @Test
    void anOpenDispatchJobStopsASplitFromChangingItsCargo() {
        var owner = signUp("Do not change cargo");
        new Books(owner);
        var stock = new Stockroom(owner);
        var item = stock.item("Chair", 10);
        var second = stock.add("inventory.warehouse", Map.of("name", "Second store"));
        stock.receive(Stockroom.line(item, 4, "cost", 10));
        var delivery = stock.add(Stockroom.DELIVERY, Map.of("warehouseId", stock.main, "contactId", stock.contact,
                "address", "Green Road 3, Dhaka", "lines", List.of(Stockroom.line(item, 4))));
        stock.act(Stockroom.DELIVERY, delivery, "reserve").ok();
        owner.post(SOURCES + Stockroom.DELIVERY + "/" + delivery, Map.of()).ok();
        var doc = stock.get(Stockroom.DELIVERY, delivery);
        var line = doc.get("values").get("lines").get(0).get("id").asString();
        var rejected = owner.post("/api/inventory/deliveries/" + delivery + "/split", Map.of("warehouse", second,
                "version", doc.get("version").asInt(), "quantities", Map.of(line, 2))).is(409);
        assertThat(rejected.body().toString()).contains("Cancel the dispatch job");
        assertThat(stock.get(Stockroom.DELIVERY, delivery)).isEqualTo(doc);
    }

    @Test
    void proofOnAStockShipmentCanBeFoundFromTheOrderWithTheRightPermissions() {
        var owner = signUp("Shipment proof");
        new Books(owner);
        var stock = new Stockroom(owner);
        var sales = new SalesGoodsDesk(owner, Map.of("addresses", List.of(Map.of("purpose", "DELIVERY", "line1", "Green Road 3", "city", "Dhaka"))));
        var item = stock.item("Table", 10);
        stock.receive(Stockroom.line(item, 2, "cost", 10));
        var order = sales.order(Map.of("warehouseId", stock.main), Stockroom.line(item, 2, "price", 20));
        var shipment = sales.only(Stockroom.DELIVERY, "READY");
        var job = owner.post(SOURCES + Stockroom.DELIVERY + "/" + shipment, Map.of()).ok().body().get("id").asString();
        var delivery = new DeliveryDesk(owner);
        var courier = addMember(owner, "Staff");
        var route = delivery.route(delivery.driver("Courier", courier), job);
        send(courier, "START", "routeId", route).ok();
        send(courier, "DONE", "stopId", delivery.stop(route, job), "photos", List.of(PNG)).ok();
        var fromOrder = SOURCES + "sales.order/" + order;
        var found = owner.get(fromOrder).ok().body().get(0);
        assertThat(found.get("id").asString()).isEqualTo(job);
        assertThat(found.get("proof").get(0).asString()).isEqualTo("PHOTO");
        assertThat(owner.get(SOURCES + Stockroom.DELIVERY + "/" + shipment).ok().body().get(0).get("proof").get(0).asString()).isEqualTo("PHOTO");
        owner.post("/api/roles", Map.of("name", "Own jobs", "permissions", Map.of("sales.order.view", "ALL", "inventory.delivery.view", "ALL", "delivery.job.view", "OWN"))).ok();
        assertThat(addMember(owner, "Own jobs").get(fromOrder).ok().body().size()).isZero();
        owner.post("/api/roles", Map.of("name", "No stock", "permissions", Map.of("sales.order.view", "ALL", "delivery.job.view", "ALL"))).ok();
        assertThat(addMember(owner, "No stock").get(fromOrder).ok().body().size()).isZero();
    }
}
