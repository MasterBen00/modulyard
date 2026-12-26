package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class DayInStoreTest extends IntegrationTest {

    @Test
    void theStoreNamesTheFirstDayOurDriversHaveRoom() {
        var d = new WebsiteDesk(signUp("Names a day"), port, json);
        var room = new Stockroom(d.owner);
        var item = room.item("Vase", 60);
        d.edit("catalogue.item", item, "salesPrice", 100).ok();
        room.receive(Stockroom.line(item, 3));
        d.product(item);
        d.add("website.delivery_way", Map.of("name", "Our van", "kind", "DELIVER", "takes", "2 to 3 days", "byDrivers", true));
        Fill.add(d.owner, "delivery.driver", Map.of("name", "Asif"));
        d.shopper().takes(item, 1).says(newEmail()).done("CASH");
        var tomorrow = java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(1);
        var promised = everything().sql("SELECT promised_on FROM sales.sales_order WHERE company_id = ?").param(d.owner.companyId()).query(java.time.LocalDate.class).single();
        assertThat(promised).isBetween(tomorrow, tomorrow.plusDays(1));
        assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE company_id = ? AND payload->>'text' LIKE '%We plan to bring it on%'").param(d.owner.companyId()).query(Long.class).single()).isEqualTo(1);
    }
}
