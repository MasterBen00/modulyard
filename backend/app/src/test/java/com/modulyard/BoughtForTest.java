package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BoughtForTest extends IntegrationTest {

    @Test
    void goodsAreBoughtForACustomerOrderAndAProject() {
        var owner = signUp("Bought for");
        new Books(owner);
        var stock = new Stockroom(owner);
        var lamp = stock.item("Lamp", 50);
        var supplier = Fill.add(owner, "contacts.contact", Map.of("name", "Lamp maker", "kind", "ORGANISATION", "supplier", true));
        Fill.add(owner, "purchasing.supplier_price", Map.of("contactId", supplier, "itemId", lamp, "price", 30));
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Buyer", "kind", "ORGANISATION", "customer", true, "email", newEmail()));
        var sold = Fill.add(owner, "sales.order", Map.of("contactId", customer, "lines", List.of(Map.of("itemId", lamp, "quantity", 5, "price", 50))));
        var path = "/api/purchasing/bought-for/sales.order/" + sold;
        assertThat(owner.get(path).ok().body().get("needs")).as("a draft needs nothing").isEmpty();
        owner.post("/api/records/sales.order/" + sold + "/actions/confirm").ok();
        var need = owner.get(path).ok().body().get("needs").get(0);
        assertThat(new java.math.BigDecimal(need.get("missing").asString())).isEqualByComparingTo("5");
        assertThat(need.get("supplier").asString()).isEqualTo(supplier);
        owner.post(path, Map.of("rows", List.of(Map.of("item", lamp, "amount", 5)))).is(422);
        owner.post(path, Map.of("rows", List.of(Map.of("item", lamp, "supplier", supplier, "amount", 5)))).ok();
        var after = owner.get(path).ok().body();
        assertThat(new java.math.BigDecimal(after.get("needs").get(0).get("missing").asString())).isEqualByComparingTo("0");
        assertThat(after.get("orders")).hasSize(1);

        var project = Fill.add(owner, "projects.project", Map.of("name", "Garden", "contactId", customer));
        var label = owner.get("/api/records/projects.project/" + project).ok().body().get("record").get("values").get("costCentreId").asString();
        var bought = Fill.add(owner, "purchasing.order", Map.of("contactId", supplier, "projectId", project, "lines", List.of(Map.of("description", "Trees", "quantity", 2, "price", 100))));
        assertThat(owner.get("/api/records/purchasing.order/" + bought).ok().body().get("record").get("values").get("costCentreId").asString()).isEqualTo(label);
        owner.post("/api/records/purchasing.order", Map.of("contactId", supplier, "projectId", project, "salesOrderId", sold, "lines", List.of(Map.of("description", "Trees", "quantity", 2, "price", 100)))).is(422);
        assertThat(new java.math.BigDecimal(owner.get("/api/purchasing/bought-for/projects.project/" + project).ok().body().get("total").asString())).isEqualByComparingTo("200");

        // A request keeps what it is for when it becomes an order.
        var request = Fill.add(owner, "purchasing.request", Map.of("reason", "Stones", "projectId", project, "lines", List.of(Map.of("description", "Stones", "quantity", 1, "price", 10, "supplierId", supplier))));
        owner.post("/api/records/purchasing.request/" + request + "/actions/ask").ok();
        owner.post("/api/records/purchasing.request/" + request + "/actions/order").ok();
        assertThat(owner.get("/api/purchasing/bought-for/projects.project/" + project).ok().body().get("orders")).hasSize(2);

        // Somebody else sees neither the order nor what was bought for it.
        assertThat(signUp("Other").get(path).status()).isEqualTo(404);
    }

    @Test
    void aSupplierSendsGoodsStraightToTheCustomer() {
        var owner = signUp("Straight");
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var lamp = stock.item("Lamp", 30);
        var vase = stock.item("Vase", 10);
        stock.rule(vase, "SERIAL");
        var supplier = Fill.add(owner, "contacts.contact", Map.of("name", "Lamp maker", "kind", "ORGANISATION", "supplier", true));
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Buyer", "kind", "ORGANISATION", "customer", true, "email", newEmail()));
        // Someone else waits for the same goods for longer, and must not get these.
        stock.act("inventory.delivery", stock.delivery(Stockroom.line(lamp, 9)), "reserve").ok();
        var sold = Fill.add(owner, "sales.order", Map.of("contactId", customer, "address", "5 Long Road", "lines", List.of(Map.of("itemId", lamp, "quantity", 5, "price", 50), Map.of("itemId", vase, "quantity", 1, "price", 40))));
        var order = Map.of("contactId", supplier, "salesOrderId", sold, "straight", true, "lines", List.of(Map.of("itemId", lamp, "quantity", 5, "price", 30)));
        owner.post("/api/records/purchasing.order", order).is(422);
        owner.post("/api/records/sales.order/" + sold + "/actions/confirm").ok();
        var path = "/api/purchasing/bought-for/sales.order/" + sold;
        assertThat(owner.get(path).ok().body().get("straight").asBoolean()).isTrue();
        owner.post(path, Map.of("straight", true, "rows", List.of(Map.of("item", lamp, "supplier", supplier, "amount", 5)))).ok();
        var bought = owner.get(path).ok().body().get("orders").get(0).get("id").asString();
        assertThat(books.get("purchasing.order", bought).get("shipTo").asString()).isEqualTo("Buyer\n5 Long Road");
        books.act("purchasing.order", bought, "place");
        books.act("purchasing.order", bought, "there");
        assertThat(books.get("purchasing.order", bought).get("state").asString()).isIn("DONE", "ORDERED");
        var lines = books.get("sales.order", sold).get("lines");
        assertThat(lines.get(0).get("delivered").asDouble()).isEqualTo(5);
        assertThat(lines.get(1).path("delivered").asDouble(0)).isZero();
        assertThat(stock.value()).as("nothing stays with us").isEqualByComparingTo("0");

        // Numbered goods: the one the supplier sent is the one the customer has.
        var second = Fill.add(owner, "purchasing.order", Map.of("contactId", supplier, "salesOrderId", sold, "straight", true, "lines", List.of(Map.of("itemId", vase, "quantity", 1, "price", 10))));
        books.act("purchasing.order", second, "place");
        owner.post("/api/records/purchasing.order/" + second + "/actions/there").is(422);
        var receipt = stock.get("inventory.receipt", stock.find("inventory.receipt", "state", "WAITING").get(0).get("id").asString());
        var values = receipt.get("values").get("lines").get(0);
        owner.put("/api/records/inventory.receipt/" + receipt.get("id").asString(), Map.of("version", receipt.get("version").asInt(), "values", Map.of("lines", List.of(Map.of("id", values.get("id").asString(), "itemId", vase, "quantity", 1, "cost", 10, "lots", List.of("V-7")))))).ok();
        books.act("inventory.receipt", receipt.get("id").asString(), "receive");
        assertThat(books.get("sales.order", sold).get("lines").get(1).get("delivered").asDouble()).isEqualTo(1);
        books.check();
    }
}
