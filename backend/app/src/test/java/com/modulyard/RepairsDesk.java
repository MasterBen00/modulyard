package com.modulyard;

import static com.modulyard.Fill.with;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps in a repair shop that several tests take: phones, a screen in stock, a price list, and one customer with a phone. */
class RepairsDesk {

    static final String JOB = "repairs.job", DEVICE = "repairs.device", FAULT = "repairs.fault", KIND = "repairs.kind", WORK = "repairs.work", LOANER = "repairs.loaner", LOAN = "repairs.loan";
    final IntegrationTest.Browser owner;
    final Stockroom stock;
    final String me, phone, screen, newScreen, cleaning, ada, email = IntegrationTest.newEmail(), account;

    RepairsDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        account = Books.account(owner);
        me = owner.me().get("userId").asString();
        stock = new Stockroom(owner);
        settings();
        phone = Fill.add(owner, KIND, with("name", "Phone", "numberName", "IMEI", "asksCode", true, "open", true, "serviceMonths", 6, "things", List.of("Charger"), "checks", List.of(with("text", "Touch", "moment", "BOTH"), with("text", "Calls", "moment", "OUT"))));
        screen = stock.item("Screen", 30);
        stock.receive(Stockroom.line(screen, 5));
        newScreen = Fill.add(owner, FAULT, with("name", "New screen", "kindId", phone, "price", 40, "minutes", 45, "open", true, "warrantyDays", 180, "parts", List.of(with("itemId", screen, "quantity", 1, "price", 60))));
        cleaning = Fill.add(owner, FAULT, with("name", "Cleaning", "kindId", phone, "price", 20, "open", true));
        ada = Fill.add(owner, "contacts.contact", with("name", "Ada", "kind", "PERSON", "customer", true, "email", email, "phone", "+880 1711 223344"));
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()).plusDays(ahead); }
    void settings(Object... more) {
        var v = with("pageOpen", true, "note", "Welcome", "trackOpen", true, "terms", "Save your data", "warrantyDays", 90, "checkFee", 15, "quoteDays", 14, "remindDays", 7, "tellSteps", true, "remindMail", true, "serviceMail", true, "payFirst", true, "warehouseId", stock.main, "distanceUnit", "KM");
        v.putAll(with(more));
        owner.put("/api/repairs/settings", v).ok();
    }
    String device(String serial) { return Fill.add(owner, DEVICE, with("reminders", true, "contactId", ada, "kindId", phone, "brand", "Nova", "model", "X12", "serial", serial)); }
    IntegrationTest.Answer tryTake(Object... more) {
        var v = with("contactId", ada, "problem", "The glass is broken");
        v.putAll(with(more));
        return owner.post("/api/repairs/jobs", v);
    }
    /** A phone of Ada with this number comes in for a new screen. */
    String take(String serial, Object... more) {
        var v = with("device", with("kindId", phone, "brand", "Nova", "model", "X12", "serial", serial), "faults", List.of(newScreen));
        v.putAll(with(more));
        return tryTake(v.entrySet().stream().flatMap(e -> java.util.stream.Stream.of(e.getKey(), e.getValue())).toArray()).ok().body().get("id").asString();
    }
    IntegrationTest.Answer post(String job, String path, Object... values) { return owner.post("/api/repairs/jobs/" + job + "/" + path, with(values)); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    String state(String job) { return values(JOB, job).get("state").asString(); }
    JsonNode about(String job) { return owner.get("/api/repairs/jobs/" + job).ok().body(); }
    JsonNode bill(String job) { return owner.get("/api/accounting/running/" + JOB + "/" + job).ok().body(); }
    BigDecimal charged(String job) { return new BigDecimal(bill(job).get("charged").asString()); }
    IntegrationTest.Answer pay(String job, Object amount) { return owner.post("/api/accounting/running/" + JOB + "/" + job + "/payments", with("amount", amount, "accountId", account, "method", "CASH", "requestId", java.util.UUID.randomUUID())); }
    BigDecimal onHand() { return new BigDecimal(stock.stock(screen).get("level").get("onHand").asString()); }
    /** The page of the repair, as its address in the interface. */
    String page(String job) {
        var address = about(job).get("page").asString();
        return "/api/open/repairs/" + owner.companyId() + "/job/" + address.substring(address.lastIndexOf('/') + 1);
    }
    static List<String> texts(JsonNode list, String field) { var all = new ArrayList<String>(); for (var n : list) all.add(n.get(field).asString()); return all; }
    void change(String type, String id, Object... values) { owner.put("/api/records/" + type + "/" + id, with("version", owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", with(values))).ok(); }
    /** All the way: agreed, repaired, paid and given back. */
    void finish(String job) {
        post(job, "yes", "by", "Ada").ok();
        post(job, "ready", "outcome", "FIXED").ok();
        pay(job, charged(job)).ok();
        post(job, "return", "to", "Ada", "invoice", false, "serviced", false, "unpaid", false).ok();
    }
    static Map<String, Object> look(String text, String before) { return with("text", text, "before", before); }
}
