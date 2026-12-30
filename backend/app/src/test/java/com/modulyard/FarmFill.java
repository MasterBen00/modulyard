package com.modulyard;

import static com.modulyard.FarmDesk.*;
import static com.modulyard.Fill.add;
import static com.modulyard.Fill.with;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
class FarmFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var f = new FarmDesk(owner);
        add(owner, FIELD, with("name", "Rented", "kind", "FIELD", "area", 2, "owned", "RENTED", "landlordId", f.supplier, "note", "Ask first"));
        var p = f.growing(20, 5);
        f.work("SPRAY", p, null, -12, "hours", 2, "otherCost", 5, "weather", "Dry", "lines", used(f.spray, 5)).ok();
        f.harvest(p, 0, 200, "lost", 3, "grade", "First").ok();
        var cow = f.animal("T-1", "FEMALE", "cameFrom", f.supplier, "origin", "BOUGHT");
        f.event(cow, "WEIGHT", -1, "number", 500).ok();
        owner.post("/api/farm/animals/" + cow + "/birth", with("day", day(0).toString(), "young", List.of(with("tag", "T-2", "sex", "FEMALE")), "dead", 0)).ok();
        add(owner, TREATMENT, with("animalId", cow, "productId", f.medicine, "givenOn", day(0).toString(), "reason", "Ill", "vetId", f.supplier, "givenBy", "The vet"));
        f.work("FEED", null, f.cows, 0, "lines", used(f.feed, 10)).ok();
        f.gather(f.hens, 0, 40).ok();
    }
}
