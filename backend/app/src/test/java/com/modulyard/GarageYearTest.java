package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.GarageDesk.CAR_JOB;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A garage for a year: cars come for a service, get new brake pads when they need them, and drive home when they are paid. */
class GarageYearTest extends IntegrationTest {

    private record Car(String job, int price) {}

    @Test
    void carsComeAndGo() {
        var owner = signUp("A year of cars");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var g = new GarageDesk(owner);
            var cars = new ArrayList<String>();
            for (int i = 0; i < 5; i++) cars.add(g.car("DHA-10" + i));
            var here = new ArrayList<Car>();
            y.live(day -> {
                for (var c : List.copyOf(here)) if (y.chance(60)) {
                    boolean later = y.chance(20);
                    if (!later) y.pays(CAR_JOB, c.job, c.price);
                    var invoice = owner.post("/api/repairs/jobs/" + c.job + "/return", with("to", "Ada", "invoice", true, "serviced", true, "unpaid", later)).ok().body().get("invoice").asString();
                    y.invoice(invoice, c.price);
                    y.move("1100", "4000", c.price);
                    if (later) y.paid(invoice, c.price);
                    here.remove(c);
                }
                if (here.size() < 3 && y.chance(60)) {
                    boolean pads = y.chance(40);
                    var car = cars.removeFirst();
                    cars.add(car);
                    var job = owner.post("/api/repairs/jobs", with("contactId", g.ada, "deviceId", car, "problem", "Service", "faults", pads ? List.of(g.service, g.pads) : List.of(g.service))).ok().body().get("id").asString();
                    owner.post("/api/repairs/jobs/" + job + "/yes", with("by", "Ada")).ok();
                    owner.post("/api/repairs/jobs/" + job + "/ready", with("outcome", "FIXED")).ok();
                    here.add(new Car(job, pads ? 180 : 100));
                }
            });
        }
    }
}
