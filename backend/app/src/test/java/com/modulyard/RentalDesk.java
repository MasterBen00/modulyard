package com.modulyard;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Rental steps that several tests take: cameras as single units, and counted chairs. */
class RentalDesk {

    static final String CONTRACT = "rental.contract", ITEM = "rental.item", UNIT = "rental.unit", BLOCK = "rental.block", RATE = "rental.rate", DAMAGE = "rental.damage", PAPER = "rental.customer_document", KIND = "rental.document_kind";
    /** The smallest PNG there is. */
    static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

    final IntegrationTest.Browser owner;
    final String rate, camera, one, two, chair, customer;

    RentalDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        rate = Fill.add(owner, RATE, Map.of("name", "Usual", "prices", List.of(Map.of("per", "DAY", "price", 100), Map.of("per", "WEEK", "price", 500))));
        camera = Fill.add(owner, ITEM, with("name", "Camera", "kind", "UNIT", "rateId", rate, "deposit", 200, "worth", 900, "prepareMinutes", 60, "graceMinutes", 30, "latePer", "HOUR", "latePrice", 10, "lateMostDay", 50, "lateMost", 120));
        one = unit(camera, "CAM-1");
        two = unit(camera, "CAM-2");
        chair = Fill.add(owner, ITEM, with("name", "Chair", "kind", "COUNTED", "rateId", rate, "stock", 10, "worth", 40));
        customer = customer("Rena");
    }

    static LocalDate day(int ahead) { return LocalDate.now().plusDays(ahead); }
    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    static Map<String, Object> line(String item, int quantity) { return with("itemId", item, "quantity", quantity); }

    String unit(String item, String name) { return Fill.add(owner, UNIT, Map.of("name", name, "itemId", item, "state", "READY")); }
    String customer(String name) { return Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", IntegrationTest.newEmail())); }

    IntegrationTest.Answer tryQuote(int from, int to, List<?> lines, Object... more) {
        var values = with("contactId", customer, "startDate", day(from), "endDate", day(to), "lines", lines);
        values.putAll(with(more));
        return owner.post("/api/records/" + CONTRACT, values);
    }
    String quote(int from, int to, List<?> lines, Object... more) { return tryQuote(from, to, lines, more).ok().body().get("id").asString(); }
    String reserved(int from, int to, List<?> lines, Object... more) {
        var id = quote(from, to, lines, more);
        act(CONTRACT, id, "reserve").ok();
        return id;
    }

    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    String state(String contract) { return values(CONTRACT, contract).get("state").asString(); }
    JsonNode view(String contract) { return owner.get("/api/rental/contracts/" + contract).ok().body(); }
    JsonNode money(String contract) { return owner.get("/api/rental/contracts/" + contract + "/money").ok().body(); }
    IntegrationTest.Answer post(String contract, String path, Object... values) { return owner.post("/api/rental/contracts/" + contract + "/" + path, with(values)); }

    IntegrationTest.Answer out(String contract, Object... more) {
        var values = with("key", UUID.randomUUID(), "person", "Rena", "signature", PNG);
        values.putAll(with(more));
        return owner.post("/api/rental/contracts/" + contract + "/out", values);
    }
    /** Everything that is still out, in good order. */
    List<Map<String, Object>> pieces(String contract) {
        var all = new ArrayList<Map<String, Object>>();
        for (var l : view(contract).get("lines")) if (!l.get("kit").asBoolean() && l.get("back").isNull()) all.add(with("hire", l.get("id").asString(), "damaged", 0, "missing", 0));
        return all;
    }
    IntegrationTest.Answer back(String contract, List<?> pieces, Object... more) {
        var values = with("key", UUID.randomUUID(), "person", "Rena", "pieces", pieces);
        values.putAll(with(more));
        return owner.post("/api/rental/contracts/" + contract + "/back", values);
    }

    /** Moves a rental into the past, as if it had been made and handed over earlier. */
    void earlier(String contract, String time) {
        // The database refuses to change the times of a signed contract, so its rules rest for this one step.
        IntegrationTest.everything().sql("""
                DO $$ BEGIN
                    PERFORM set_config('session_replication_role', 'replica', true);
                    UPDATE rental.contract SET start_date = (start_date - interval 'TIME')::date, end_date = (end_date - interval 'TIME')::date, starts_at = starts_at - interval 'TIME', ends_at = ends_at - interval 'TIME' WHERE id = 'ID';
                    UPDATE rental.hire SET starts_at = starts_at - interval 'TIME', ends_at = ends_at - interval 'TIME', out_at = out_at - interval 'TIME' WHERE contract_id = 'ID';
                    UPDATE rental.taken SET starts_at = starts_at - interval 'TIME', ends_at = ends_at - interval 'TIME', during = tstzrange(lower(during) - interval 'TIME', upper(during) - interval 'TIME') WHERE contract_id = 'ID';
                END $$""".replace("TIME", time).replace("ID", contract)).update();
    }
}
