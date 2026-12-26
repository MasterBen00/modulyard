package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Work from a phone that arrives later, twice, or after somebody else was there. */
class OfflineStockTest extends IntegrationTest {

    private static Map<String, Object> did(String item, Object before, Object done) { return Map.of("itemId", item, "before", before, "done", done, "lots", List.of()); }

    @Test
    void workArrivesLate() {
        var owner = signUp("Far shelf");
        var room = new Stockroom(owner);
        var lamp = room.item("Lamp", 5);
        var receipt = room.add("inventory.receipt", Map.of("contactId", room.contact, "warehouseId", room.main, "lines", List.of(Stockroom.line(lamp, 4))));
        var known = owner.get("/api/inventory/offline").ok().body();
        assertThat(known.get("docs").get(0).get("lines").get(0).get("itemName").asString()).isEqualTo("Lamp");
        var at = "/api/inventory/offline/inventory.receipt/" + receipt;

        owner.post(at, Map.of("finish", false, "lines", List.of(did(lamp, 0, 1)))).ok();
        // Somebody else went on from one, so work that began at nothing is not written over it.
        assertThat(owner.post(at, Map.of("finish", false, "lines", List.of(did(lamp, 0, 3)))).status()).isEqualTo(409);
        assertThat(owner.post(at, Map.of("finish", true, "lines", List.of())).status()).isEqualTo(409);
        var all = Map.of("finish", true, "lines", List.of(did(lamp, 1, 4)));
        owner.post(at, all).ok();
        owner.post(at, all).ok();
        assertThat(owner.post(at, Map.of("finish", true, "lines", List.of(did(lamp, 1, 2)))).status()).isEqualTo(409);
        assertThat(room.stock(lamp).get("level").toString()).contains("4");
        assertThat(owner.get("/api/inventory/offline").ok().body().get("docs").size()).isZero();

        var delivery = room.delivery(Stockroom.line(lamp, 3));
        owner.post("/api/records/inventory.delivery/" + delivery + "/actions/reserve").ok();
        var pick = owner.get("/api/inventory/offline").ok().body().get("docs").get(0);
        assertThat(pick.get("places").size()).isEqualTo(1);
        owner.post("/api/inventory/offline/inventory.delivery/" + delivery, Map.of("finish", true, "lines", List.of(did(lamp, 0, 3)))).ok();
        assertThat(room.get("inventory.delivery", delivery).get("values").get("state").asString()).isEqualTo("DONE");
        assertThat(owner.post("/api/inventory/offline/inventory.transfer/" + delivery, all).status()).isEqualTo(404);
    }
}
