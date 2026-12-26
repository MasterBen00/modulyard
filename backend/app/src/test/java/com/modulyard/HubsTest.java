package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HubsTest extends IntegrationTest {

    @Test
    void parcelsTravelInBagsFromHubToHub() {
        var d = new DeliveryDesk(signUp("Quick parcels"));
        var o = d.owner;
        var last = Fill.add(o, "delivery.hub", Map.of("name", "Sylhet"));
        var middle = Fill.add(o, "delivery.hub", Map.of("name", "Dhaka"));
        var first = Fill.add(o, "delivery.hub", Map.of("name", "Khulna", "ways", List.of(Map.of("toId", last, "viaId", middle))));
        o.put("/api/records/delivery.hub/" + middle, Map.of("version", o.get("/api/records/delivery.hub/" + middle).ok().body().get("record").get("version").asInt(), "values", Map.of("ways", List.of(Map.of("toId", last, "viaId", first))))).is(422);
        var area = Fill.add(o, DeliveryDesk.AREA, Map.of("name", "North", "hubId", last));
        var job = d.job("areaId", area, "parcels", 2);
        var code = d.text(job, "number");
        var said = scan(o, first, code + "-1");
        assertThat(said.get("toward").asString()).isEqualTo("Dhaka");
        assertThat(said.get("text").asString()).contains("on the way to Sylhet");
        scan(o, first, code + "-2");
        var bag = o.get("/api/delivery/hubs/" + first).ok().body().get("leaving").get(0);
        assertThat(bag.get("parcels").asInt()).isEqualTo(2);
        var driver = d.driver("Rana", o);
        var route = d.route(driver, job);
        o.post("/api/delivery/hubs/" + first + "/take-out", Map.of("code", code + "-2")).ok();
        scan(o, first, code + "-2");
        DeliveryDesk.send(o, "START", "routeId", route).is(409);

        var trip = Fill.add(o, "delivery.hub_trip", Map.of("fromId", first, "toId", middle));
        d.step("delivery.hub_trip", trip, "leave").is(409);
        d.step("delivery.bag", bag.get("id").asString(), "close").ok();
        d.step("delivery.hub_trip", trip, "leave").ok();
        assertThat(d.view(job).get("parcels").get(0).get("place").asString()).isEqualTo("MOVING");
        assertThat(scan(o, last, bag.get("number").asString()).get("tone").asString()).isEqualTo("BAD");
        assertThat(scan(o, middle, bag.get("number").asString()).get("text").asString()).contains("2 parcels");
        assertThat(d.values("delivery.hub_trip", trip).get("state").asString()).isEqualTo("ARRIVED");
        assertThat(scan(o, middle, code + "-1").get("toward").asString()).isEqualTo("Sylhet");
        // One parcel was not inside.
        d.step("delivery.bag", bag.get("id").asString(), "missing").ok();
        assertThat(d.view(job).get("parcels").get(1).get("place").asString()).isEqualTo("LOST");
        assertThat(scan(o, middle, code + "-2").get("toward").asString()).isEqualTo("Sylhet");

        var second = d.owner.get("/api/delivery/hubs/" + middle).ok().body().get("leaving").get(0).get("id").asString();
        d.step("delivery.bag", second, "close").ok();
        d.step("delivery.hub_trip", Fill.add(o, "delivery.hub_trip", Map.of("fromId", middle, "toId", last)), "leave").ok();
        // Scanned without the bag: it is here all the same.
        assertThat(scan(o, last, code + "-1").get("text").asString()).isEqualTo("Delivered from here: North.");
        scan(o, last, code + "-2");
        assertThat(o.get("/api/delivery/hubs/" + last).ok().body().get("toDeliver").asInt()).isEqualTo(2);
        DeliveryDesk.send(o, "START", "routeId", route).ok();
        assertThat(o.get("/api/reports/delivery.hubs").ok().body().get("result").get("rows")).hasSize(3);
        assertThat(everything().sql("SELECT count(*) FROM delivery.parcel WHERE company_id = ? AND (hub_id IS NOT NULL OR bag_id IS NOT NULL)").param(o.companyId()).query(Long.class).single()).isZero();
        addMember(o, "Staff").get("/api/delivery/hubs/" + last).is(403);
    }

    private static tools.jackson.databind.JsonNode scan(Browser who, String hub, String code) { return who.post("/api/delivery/hubs/" + hub + "/scan", Map.of("code", code)).ok().body(); }
}
