package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.RentalDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Units stand in a branch, may be brought back to another one, and are moved between them. */
class RentBranchTest extends IntegrationTest {

    private void stands(Browser owner, String unit, String branch) {
        var version = owner.get("/api/records/rental.unit/" + unit).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/rental.unit/" + unit, Map.of("version", version, "values", Map.of("branchId", branch))).ok();
    }

    @Test
    void aOneWayRentalTakesTheUnitAlong() {
        var owner = signUp("Rent branches");
        var desk = new RentalDesk(owner);
        String north = Fill.add(owner, "organisation.branch", Map.of("name", "North")), south = Fill.add(owner, "organisation.branch", Map.of("name", "South"));
        stands(owner, desk.one, north);
        stands(owner, desk.two, south);
        var lines = List.of(line(desk.camera, 1));
        desk.tryQuote(1, 3, lines, "branchId", north, "returnBranchId", south).is(422);
        Fill.add(owner, "rental.route", Map.of("fromId", north, "toId", south, "price", 30, "bothWays", true));
        owner.post("/api/records/rental.route", Map.of("fromId", north, "toId", south, "price", 40)).is(422);

        var trip = desk.reserved(0, 3, lines, "branchId", north, "returnBranchId", south, "startTime", "00:00");
        assertThat(desk.view(trip).get("lines").get(0).get("text").asString()).contains("CAM-1");
        // It is in the south afterwards, so only there it can start again.
        var url = "/api/rental/offer?item=" + desk.camera + "&startDate=" + day(5) + "&startTime=09:00&endDate=" + day(6) + "&endTime=09:00";
        assertThat(owner.get(url + "&branch=" + north).ok().body().get("free").asInt()).isZero();
        assertThat(owner.get(url + "&branch=" + south).ok().body().get("free").asInt()).isEqualTo(2);
        desk.act(CONTRACT, desk.quote(5, 6, lines, "branchId", north), "reserve").is(409);
        // A move brings it home, and then it can.
        var block = with("name", "Drive home", "itemId", desk.camera, "unitId", desk.one, "startsOn", day(4), "endsOn", day(4), "toBranchId", north);
        var move = Fill.add(owner, BLOCK, block);
        var next = desk.reserved(5, 6, lines, "branchId", north);
        // Nobody can move it elsewhere before that one.
        var version = owner.get("/api/records/rental.block/" + move).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/rental.block/" + move, Map.of("version", version, "values", Map.of("toBranchId", south))).is(422);

        desk.out(trip).ok();
        assertThat(desk.money(trip).get("total").asString()).startsWith("430");
        // Brought back to where it started after all: the price for the way is given back.
        desk.back(trip, desk.pieces(trip), "branch", north).ok();
        assertThat(desk.values(UNIT, desk.one).get("branchId").asString()).isEqualTo(north);
        assertThat(desk.money(trip).get("charges").toString()).contains("instead of South", "-30");
        desk.act(CONTRACT, next, "cancel").ok();
        desk.act(BLOCK, move, "end").ok();
        assertThat(desk.values(UNIT, desk.one).get("branchId").asString()).isEqualTo(north);
    }
}
