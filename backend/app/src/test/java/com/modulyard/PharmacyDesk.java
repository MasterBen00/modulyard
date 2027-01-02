package com.modulyard;

import static com.modulyard.Fill.with;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps in the pharmacy that several tests take: substances, medicines on the shelf, a doctor and patients. */
class PharmacyDesk {

    static final String MEDICINE = "pharmacy.medicine", SUBSTANCE = "pharmacy.substance", INTERACTION = "pharmacy.interaction", PATIENT = "pharmacy.patient", PRESCRIBER = "pharmacy.prescriber", PLAN = "pharmacy.plan", RX = "pharmacy.prescription", FILL = "pharmacy.fill", CLAIM = "pharmacy.claim", FRIDGE = "pharmacy.fridge", REQUEST = "pharmacy.request", CONTACT = "contacts.contact";
    final IntegrationTest.Browser owner;
    final Stockroom room;
    final String penicillin, amoxicillin, warfarin, ibuprofen, opioid;
    final String doctor;

    PharmacyDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        Books.account(owner);
        room = new Stockroom(owner);
        penicillin = Fill.add(owner, SUBSTANCE, with("name", "Penicillin V", "family", "Penicillins"));
        amoxicillin = Fill.add(owner, SUBSTANCE, with("name", "Amoxicillin", "family", "penicillins"));
        warfarin = Fill.add(owner, SUBSTANCE, with("name", "Warfarin"));
        ibuprofen = Fill.add(owner, SUBSTANCE, with("name", "Ibuprofen"));
        opioid = Fill.add(owner, SUBSTANCE, with("name", "Morphine"));
        doctor = Fill.add(owner, PRESCRIBER, with("name", "Dr Weiss", "licence", "W1"));
        owner.put("/api/pharmacy/settings", with("validDays", 180, "remindDays", 5, "warehouseId", room.main, "secondPerson", false, "fee", 0, "remind", true, "texts", false)).ok();
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(ZoneId.of("Asia/Dhaka")).plusDays(ahead); }
    String item(String name, Object price) { return Fill.add(owner, "catalogue.item", with("name", name, "kind", "GOODS", "state", "ACTIVE", "unitId", room.unit, "salesPrice", price, "cost", 1)); }
    /** On the shelf, 100 of it. */
    String medicine(String name, String substance, Object price, Object... more) {
        var item = item(name, price);
        var v = with("itemId", item, "supply", "PRESCRIPTION", "form", "Tablet", "strength", "10 mg", "lines", List.of(with("substanceId", substance, "amount", "10 mg")));
        v.putAll(with(more));
        var id = Fill.add(owner, MEDICINE, v);
        room.receive(Stockroom.line(item, 100, "cost", 1));
        return id;
    }
    String patient(String name, Object... more) {
        var contact = Fill.add(owner, CONTACT, with("name", name, "kind", "PERSON", "customer", true, "email", IntegrationTest.newEmail()));
        var v = with("contactId", contact, "bornOn", "1980-05-17", "noAllergies", true);
        v.putAll(with(more));
        return Fill.add(owner, PATIENT, v);
    }
    static Map<String, Object> line(String medicine, int quantity, int days, int refills, Object... more) {
        var v = with("medicineId", medicine, "quantity", quantity, "dose", "1 each day", "days", days, "refills", refills);
        v.putAll(with(more));
        return v;
    }
    @SafeVarargs
    final String rx(String patient, Map<String, Object>... lines) { return Fill.add(owner, RX, with("patientId", patient, "prescriberId", doctor, "date", day(-1), "lines", List.of(lines))); }
    IntegrationTest.Answer prepare(String rx) { return owner.post("/api/pharmacy/prescriptions/" + rx + "/prepare", List.of()); }
    String prepared(String rx) { return prepare(rx).ok().body().get("id").asString(); }
    String ready(String rx) {
        var id = prepared(rx);
        act(FILL, id, "check").ok();
        return id;
    }
    JsonNode fill(String id) { return owner.get("/api/pharmacy/fills/" + id).ok().body(); }
    IntegrationTest.Answer give(String id, Object... more) {
        var v = with("to", "The patient", "explained", true, "later", true);
        v.putAll(with(more));
        return owner.post("/api/pharmacy/fills/" + id + "/give", v);
    }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    BigDecimal number(String type, String id, String field) { return new BigDecimal(values(type, id).get(field).asString()); }
    String text(String type, String id, String field) { return values(type, id).get(field).asString(); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    BigDecimal shelf(String medicine) { return new BigDecimal(room.stock(text(MEDICINE, medicine, "itemId")).get("level").get("onHand").asString()); }
    BigDecimal book(String medicine) { return new BigDecimal(owner.get("/api/pharmacy/books/" + medicine).ok().body().get("balance").asString()); }
    String open(String patient) {
        var parts = owner.get("/api/pharmacy/patients/" + patient).ok().body().get("address").asString().split("/");
        return "/api/open/pharmacy/" + parts[parts.length - 2] + "/" + parts[parts.length - 1];
    }
}
