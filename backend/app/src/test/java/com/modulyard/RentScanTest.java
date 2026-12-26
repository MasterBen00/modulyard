package com.modulyard;

import static com.modulyard.RentalDesk.line;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** A label leads to the thing, and to the rental that has it. */
class RentScanTest extends IntegrationTest {

    @Test
    void aLabelLeadsToTheRental() {
        var owner = signUp("Rent scan");
        var desk = new RentalDesk(owner);
        var free = owner.get("/api/rental/scan?code=cam-1").ok().body();
        assertThat(free.get("unit").asString()).isEqualTo(desk.one);
        assertThat(free.get("contract").isNull()).isTrue();
        var contract = desk.reserved(1, 3, List.of(line(desk.camera, 1)));
        assertThat(owner.get("/api/rental/scan?code=CAM-1").ok().body().get("contract").asString()).isEqualTo(contract);
        owner.get("/api/rental/scan?code=nothing").is(409);
        signUp("Elsewhere").get("/api/rental/scan?code=CAM-1").is(409);
    }
}
