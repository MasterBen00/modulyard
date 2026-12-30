package com.modulyard;

import static com.modulyard.PharmacyDesk.*;
import static com.modulyard.Fill.add;
import static com.modulyard.Fill.with;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class PharmacyFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var p = new PharmacyDesk(owner);
        add(owner, INTERACTION, with("firstId", p.warfarin, "secondId", p.ibuprofen, "severity", "AVOID", "text", "Bleeding"));
        var strong = p.medicine("Morphine", p.opioid, 2, "controlled", true);
        var plan = add(owner, PLAN, with("name", "Health fund", "contactId", p.room.contact, "patientPercent", 20, "patientFixed", 0, "claimDays", 30, "lines", List.of(with("medicineId", strong, "covered", true, "most", 1))));
        var patient = p.patient("Ada", "planId", plan, "memberNumber", "M-1", "noAllergies", false, "allergies", List.of(with("substanceId", p.penicillin, "text", "Rash")), "takes", List.of(with("substanceId", p.warfarin, "text", "Each day")));
        var rx = p.rx(patient, line(strong, 10, 10, 2), line(p.medicine("Amoxicillin", p.amoxicillin, 1), 10, 10, 0));
        var fill = p.prepared(rx);
        for (var f : p.fill(fill).get("findings").get("list")) owner.post("/api/pharmacy/fills/" + fill + "/findings/" + f.get("id").asString(), Map.of("text", "Fine")).ok();
        p.act(FILL, fill, "check").ok();
        p.give(fill, "proof", "Passport").ok();
        owner.post("/api/pharmacy/claims", with("planId", plan, "until", day(0))).ok();
        var fridge = add(owner, FRIDGE, with("name", "Cold", "lowest", 2, "highest", 8, "everyHours", 24));
        owner.post("/api/pharmacy/fridges/" + fridge + "/readings", with("degrees", 4)).ok();
        owner.post(p.open(patient) + "/ask", with("bornOn", "1980-05-17", "text", "May I drive?")).ok();
    }
}
