package com.modulyard;

import static com.modulyard.Fill.with;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Steps in field service that several tests take: a kind of visit, a pump in stock, a customer with a boiler, and the owner as technician. */
class FieldDesk {

    static final String VISIT = "fieldservice.visit", SITE = "fieldservice.site", EQUIPMENT = "fieldservice.equipment", PLAN = "fieldservice.plan", WORKER = "fieldservice.worker", KIND = "fieldservice.kind";
    static final List<String> ALL_DAYS = List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");
    final IntegrationTest.Browser owner;
    final Stockroom stock;
    final String me, kind, pump, ada, site, boiler, worker, account, email = IntegrationTest.newEmail();

    FieldDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        account = Books.account(owner);
        me = owner.me().get("userId").asString();
        stock = new Stockroom(owner);
        settings();
        pump = Fill.add(owner, "catalogue.item", with("name", "Pump", "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit, "cost", 25, "salesPrice", 60));
        stock.receive(Stockroom.line(pump, 5));
        kind = Fill.add(owner, KIND, with("name", "Repair", "minutes", 60, "price", 40, "hourPrice", 50, "open", true, "skills", List.of("Heating"), "checks", List.of(with("text", "Tight", "must", true), with("text", "Clean", "must", false))));
        ada = Fill.add(owner, "contacts.contact", with("name", "Ada", "kind", "PERSON", "customer", true, "email", email, "phone", "+880 1711 223344"));
        site = Fill.add(owner, SITE, with("contactId", ada, "address", "1 Lake Road", "access", "Key at the porter", "lat", "23.79", "lng", "90.41"));
        boiler = Fill.add(owner, EQUIPMENT, with("siteId", site, "name", "Boiler", "serial", "B-1"));
        worker = Fill.add(owner, WORKER, with("personId", me, "skills", List.of("heating"), "starts", "08:00", "ends", "17:00", "days", ALL_DAYS));
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(ZoneId.of("Asia/Dhaka")).plusDays(ahead); }
    static OffsetDateTime at(int ahead, int hour) { return day(ahead).atTime(hour, 0).atZone(ZoneId.of("Asia/Dhaka")).toOffsetDateTime(); }
    void settings(Object... more) {
        var v = with("pageOpen", true, "note", "Welcome", "terms", "Keep the way free", "warrantyDays", 90, "aheadDays", 14, "roundMinutes", 15, "tellPlanned", true, "tellDayBefore", true, "tellWay", true, "texts", false, "signature", false, "billDone", false);
        v.putAll(with(more));
        owner.put("/api/fieldservice/settings", v).ok();
    }
    String visit(Object... more) {
        var v = with("siteId", site, "equipmentId", boiler, "kindId", kind, "problem", "No warm water");
        v.putAll(with(more));
        return Fill.add(owner, VISIT, v);
    }
    IntegrationTest.Answer post(String visit, String path, Object... values) { return owner.post("/api/fieldservice/visits/" + visit + "/" + path, with(values)); }
    IntegrationTest.Answer plan(String visit, int ahead, int hour) { return post(visit, "plan", "workerId", worker, "startsAt", at(ahead, hour)); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    String state(String visit) { return values(VISIT, visit).get("state").asString(); }
    JsonNode about(String visit) { return owner.get("/api/fieldservice/visits/" + visit).ok().body(); }
    BigDecimal charged(String type, String id) { return new BigDecimal(owner.get("/api/accounting/running/" + type + "/" + id).ok().body().get("charged").asString()); }
    BigDecimal onHand() { return new BigDecimal(stock.stock(pump).get("level").get("onHand").asString()); }
    void tick(String visit) { owner.put("/api/fieldservice/visits/" + visit + "/checks/0", with("result", "GOOD")).ok(); }
    /** Planned, begun, and with a yes to what it costs so far. */
    void begin(String visit) {
        plan(visit, 0, 23).ok();
        post(visit, "arrive").ok();
        post(visit, "yes", "by", "Ada").ok();
        tick(visit);
    }
    IntegrationTest.Answer finish(String visit, Object... more) {
        var v = with("outcome", "FIXED", "found", "New pump", "worked", 50);
        v.putAll(with(more));
        return owner.post("/api/fieldservice/visits/" + visit + "/finish", v);
    }
    String page(String visit) { var parts = about(visit).get("page").asString().split("/"); return "/api/open/fieldservice/" + parts[parts.length - 2] + "/visit/" + parts[parts.length - 1]; }
    static UUID uuid() { return UUID.randomUUID(); }
}
