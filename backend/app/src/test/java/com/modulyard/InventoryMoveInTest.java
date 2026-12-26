package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class InventoryMoveInTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void aListOfStockBecomesOneReceiptWithTheValueInOpeningBalances() {
        var owner = signUp("Owner");
        var room = new Stockroom(owner);
        var tea = room.item("Tea", 0);
        room.item("Cups", 0);
        var desk = new MoveDesk(owner, worker);
        var file = desk.upload("inventory.receipt", "Item,Item Name,Warehouse,Balance Qty,Valuation Rate\nTea,Tea,Stores - A,\"1,000\",2.5\nCups,Cups,Stores - A,20,1\n");
        assertThat(file.get("source").asString()).isEqualTo("SUITE.balance");
        var done = desk.bring(file, Map.of("warehouseId", room.main));
        assertThat(done.get("problems").toString()).isEqualTo("[]");
        assertThat(done.get("added").asInt()).isEqualTo(1);
        var receipt = owner.post("/api/records/inventory.receipt/find", Map.of()).ok().body().get("rows").get(0).get("id").asString();
        owner.post("/api/records/inventory.receipt/" + receipt + "/actions/receive").ok();
        assertThat(room.stock(tea).toString()).contains("1000");
    }
}
