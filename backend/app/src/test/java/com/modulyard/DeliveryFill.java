package com.modulyard;

import static com.modulyard.DeliveryDesk.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class DeliveryFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var d = new DeliveryDesk(owner);
        Fill.add(owner, AREA, Map.of("name", "Banani", "places", "Banani", "charges", List.of(Map.of("charge", 60)), "windows", List.of(Map.of("starts", "09:00", "ends", "18:00"))));
        var van = Fill.add(owner, VEHICLE, Map.of("name", "Van"));
        var driver = d.driver("Filled driver", owner, "vehicleId", van, "hours", List.of(Map.of("weekday", d.today().getDayOfWeek().name(), "starts", "08:00", "ends", "20:00")), "off", List.of(Map.of("fromDate", d.today().plusDays(9))));
        var job = d.job("cashDue", 100);
        var route = d.route(driver, job);
        IntegrationTest.everything().sql("UPDATE delivery.settings SET check_points = '{Tyres}' WHERE company_id = ?").param(owner.companyId()).update();
        send(owner, "CHECK", "routeId", route, "wrong", List.of("Tyres")).ok();
        send(owner, "START", "routeId", route).ok();
        send(owner, "TEMPERATURE", "routeId", route, "celsius", 4).ok();
        owner.put("/api/delivery/drive/share", Map.of("on", true)).ok();
        owner.post("/api/delivery/drive/spots", Map.of("route", route, "spots", List.of(Map.of("at", java.time.Instant.now().toString(), "lat", 23.8, "lng", 90.4)))).ok();
        send(owner, "DONE", "stopId", d.stop(route, job), "cash", 100, "photos", List.of(PNG)).ok();
        var handoverKey = UUID.randomUUID();
        owner.post("/api/delivery/handovers", Map.of("driver", driver, "amount", 40, "key", handoverKey)).ok();
        IntegrationTest.everything().sql("""
                INSERT INTO delivery.deposit_allocation (company_id, handover_id, job_id, amount)
                SELECT company_id, id, ?::uuid, amount FROM delivery.handover WHERE request_key = ?
                """).params(job, handoverKey).update();
        Fill.add(owner, "delivery.pay_rate", Map.of("name", "Everybody", "fromDate", "2026-01-01", "perStop", 2));
        Fill.add(owner, "delivery.claim", Map.of("jobId", job, "kind", "DAMAGED", "cause", "UNKNOWN", "cameOn", "2026-01-05", "story", "Broken cup"));
        var courier = Fill.add(owner, "delivery.courier", Map.of("name", "Speedy", "charges", List.of(Map.of("charge", 60))));
        owner.post("/api/delivery/jobs/" + d.job() + "/courier", Map.of("courier", courier)).ok();
        var merchant = Fill.add(owner, "delivery.merchant", Map.of("contactId", Fill.add(owner, "contacts.contact", Map.of("name", "Filled shop", "kind", "ORGANISATION")), "charges", List.of(Map.of("charge", 10))));
        var sent = d.job("merchantId", merchant);
        owner.post("/api/delivery/jobs/" + sent + "/courier", Map.of("courier", courier)).ok();
        owner.post("/api/delivery/jobs/" + sent + "/courier-result", Map.of("arrived", true, "cash", 0)).ok();
        Fill.add(owner, "delivery.payout", Map.of("merchantId", merchant, "untilDate", d.today()));
        var north = Fill.add(owner, "delivery.hub", Map.of("name", "North"));
        var south = Fill.add(owner, "delivery.hub", Map.of("name", "South"));
        Fill.add(owner, "delivery.hub", Map.of("name", "West", "ways", List.of(Map.of("toId", north, "viaId", south))));
        Fill.add(owner, "delivery.bag", Map.of("fromId", north, "toId", south));
        Fill.add(owner, "delivery.hub_trip", Map.of("fromId", north, "toId", south));
        // The desk works where it is noon. The others go on where the company is.
        IntegrationTest.everything().sql("UPDATE platform.company SET time_zone = 'Asia/Dhaka' WHERE id = ?").param(owner.companyId()).update();
    }
}
