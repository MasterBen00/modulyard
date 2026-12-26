package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Boxes and pallets of a delivery. */
class InventoryPackagesTest extends IntegrationTest {

    private static final String PACKAGE = "inventory.package";

    private static void change(Stockroom s, String id, Map<String, Object> values, int status) {
        s.owner.put("/api/records/" + PACKAGE + "/" + id, Map.of("version", s.get(PACKAGE, id).get("version").asInt(), "values", values)).is(status);
    }

    private static void weighs(Stockroom s, String id, double weight) { assertThat(s.get(PACKAGE, id).get("values").get("weight").asDouble()).isEqualTo(weight); }

    @Test
    void boxesStandOnPalletsAndTheWeightFollows() {
        var s = new Stockroom(signUp("Owner"));
        var lamp = s.add("catalogue.item", Map.of("name", "Lamp", "kind", "GOODS", "state", "ACTIVE", "unitId", s.unit, "weight", 1.5, "volume", 4));
        var delivery = s.delivery(Stockroom.line(lamp, 10));
        var pallet = s.add(PACKAGE, Map.of("deliveryId", delivery, "kind", "PALLET", "emptyWeight", 20, "mostWeight", 33));
        var other = s.add(PACKAGE, Map.of("deliveryId", delivery, "kind", "PALLET", "emptyWeight", 25));
        var box = s.add(PACKAGE, Map.of("deliveryId", delivery, "kind", "BOX", "insideId", pallet, "emptyWeight", 0.5, "lines", List.of(Map.of("itemId", lamp, "quantity", 6))));
        weighs(s, box, 9.5);
        weighs(s, pallet, 29.5);
        assertThat(s.get(PACKAGE, box).get("values").get("volume").asDouble()).isEqualTo(24);

        // More than is left, more than the pallet carries, and going round in a circle.
        var tooMany = Map.of("deliveryId", delivery, "kind", "BOX", "lines", List.of(Map.of("itemId", lamp, "quantity", 5)));
        assertThat(s.owner.post("/api/records/" + PACKAGE, tooMany).is(422).body().get("fields").get("lines.0.quantity").asString()).contains("Only 4");
        assertThat(s.owner.post("/api/records/" + PACKAGE, Map.of("deliveryId", delivery, "kind", "BOX", "insideId", pallet, "lines", List.of(Map.of("itemId", lamp, "quantity", 4)))).is(422).body().get("detail").asString()).contains("33 kg");
        change(s, pallet, Map.of("insideId", box), 422);

        // Moved to the other pallet, both are right.
        change(s, box, Map.of("insideId", other), 200);
        weighs(s, pallet, 20);
        weighs(s, other, 34.5);
        change(s, box, Map.of("weighed", 10), 200);
        weighs(s, other, 35);

        var path = "/api/inventory/deliveries/" + delivery + "/packages";
        assertThat(s.owner.get(path).ok().body().get("left").get(0).get("quantity").asDouble()).isEqualTo(4);
        s.owner.post(path, Map.of("kind", "BOX")).ok();
        assertThat(s.owner.post(path, Map.of("kind", "BOX")).status()).isEqualTo(409);
        var all = s.owner.get(path).ok().body();
        assertThat(all.get("left").size()).isZero();
        assertThat(all.get("packages").size()).isEqualTo(4);

        assertThat(s.act(PACKAGE, pallet, "close").status()).isEqualTo(422);
        s.act(PACKAGE, box, "close").ok();
        change(s, box, Map.of("note", "Late"), 422);
        assertThat(s.owner.post("/api/records/" + PACKAGE + "/" + other + "/archive", Map.of()).status()).isEqualTo(422);
    }

    @Test
    void anUnknownWeightStaysUnknown() {
        var s = new Stockroom(signUp("Owner"));
        var item = s.item("Vase", 5);
        var delivery = s.delivery(Stockroom.line(item, 1));
        var values = new HashMap<String, Object>(Map.of("deliveryId", delivery, "kind", "BOX", "emptyWeight", 1, "length", 20, "width", 10, "height", 5));
        values.put("lines", List.of(Map.of("itemId", item, "quantity", 1)));
        var box = s.add(PACKAGE, values);
        assertThat(s.get(PACKAGE, box).get("values").get("weight").isNull()).isTrue();
        assertThat(s.get(PACKAGE, box).get("values").get("volume").asDouble()).isEqualTo(1);
    }

    @Test
    void aReceiptTellsWhatGoesStraightOn() {
        var s = new Stockroom(signUp("Owner"));
        var item = s.item("Tray", 5);
        s.act("inventory.delivery", s.delivery(Stockroom.line(item, 4)), "reserve").ok();
        s.act("inventory.delivery", s.delivery(Stockroom.line(item, 5)), "reserve").ok();
        var receipt = s.add("inventory.receipt", Map.of("contactId", s.contact, "warehouseId", s.main, "lines", List.of(Stockroom.line(item, 6, "cost", 5))));
        var path = "/api/inventory/receipts/" + receipt + "/onward";
        var before = s.owner.get(path).ok().body();
        assertThat(before.size()).isEqualTo(2);
        assertThat(before.get(0).get("quantity").asDouble()).isEqualTo(4);
        assertThat(before.get(1).get("quantity").asDouble()).isEqualTo(2);
        s.act("inventory.receipt", receipt, "receive").ok();
        assertThat(s.owner.get(path).ok().body()).hasSize(2);
        assertThat(s.owner.get("/api/inventory/put-away").ok().body()).as("nothing to put away").isEmpty();
    }
}
