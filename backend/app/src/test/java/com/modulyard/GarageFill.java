package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.Fill.with;
import static com.modulyard.GarageDesk.*;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
class GarageFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var g = new GarageDesk(owner);
        var car = g.car("AB 1");
        var job = g.take(car);
        g.plan(job, g.one, at(1, 9), at(1, 11)).ok();
        var check = g.found(job);
        var file = owner.upload("/api/files/of/" + CHECK + "/" + check, "pads.png", java.util.Base64.getDecoder().decode(PNG)).ok().body().get("id").asString();
        owner.post("/api/garage/checks/" + check + "/lines/" + g.line(check, "Pads").get("id").asString() + "/photos", with("file", file)).ok();
        owner.post("/api/garage/checks/" + check + "/send", with("tell", false)).ok();
        owner.post("/api/garage/checks/" + check + "/answer", with("by", "Ada", "answers", with(g.line(check, "Pads").get("id").asString(), "YES", g.line(check, "Front left").get("id").asString(), "LATER"))).ok();
        var vehicle = owner.post("/api/garage/files/" + car).ok().body().get("id").asString();
        owner.put("/api/records/" + VEHICLE + "/" + vehicle, with("version", owner.get("/api/records/" + VEHICLE + "/" + vehicle).ok().body().get("record").get("version").asInt(), "values", with("engine", "1.5", "dates", List.of(with("text", "Inspection", "onDate", day(20), "everyMonths", 12))))).ok();
        add(owner, TYRES, with("deviceId", car, "season", "WINTER", "state", "STORED", "place", "A1", "rims", "STEEL", "pieces", 4, "frontLeft", 6));
        var drive = add(owner, DRIVE, with("courtesyId", g.courtesy("LC 1"), "jobId", job, "fromAt", at(0, 0), "untilAt", at(2, 0)));
        g.out(drive).ok();
        owner.post("/api/garage/drives/" + drive + "/back", with("meter", 520, "fuel", 7)).ok();
    }
}
