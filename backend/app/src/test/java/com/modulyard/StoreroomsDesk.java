package com.modulyard;

import static com.modulyard.Fill.with;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;

/** Steps in a storage house that several tests take: one house that never closes, a floor, and rooms A and B at 310 a month with a deposit of 100. */
class StoreroomsDesk {

    static final String HOUSE = "storerooms.house", FLOOR = "storerooms.floor", ROOM = "storerooms.room", CONTRACT = "storerooms.contract", GOODS = "storerooms.goods", ORDER = "storerooms.store_order", ROUND = "storerooms.round", WAIT = "storerooms.waiting";
    static final ZoneId ZONE = ZoneId.of("Asia/Dhaka");
    static final String TERMS = "Pay on time. Keep nothing alive in the room.";
    final IntegrationTest.Browser owner;
    final String account, house, floor, a, b, ada, email = IntegrationTest.newEmail();

    StoreroomsDesk(IntegrationTest.Browser owner, Object... more) {
        this.owner = owner;
        account = Books.account(owner);
        var h = with("name", "North House", "online", true, "payOnline", false, "terms", TERMS, "opens", "00:00", "closes", "00:00", "noticeDays", 0, "riseDays", 10, "reminderDays", 3, "blockDays", 14, "warningDays", 28, "lateDays", 7, "lateFee", 25, "coverBasic", 1, "coverExtended", 2);
        h.putAll(with(more));
        house = Fill.add(owner, HOUSE, h);
        floor = Fill.add(owner, FLOOR, with("name", "Ground", "houseId", house));
        a = room("A", 310, 1);
        b = room("B", 310, 2);
        ada = person("Ada", email);
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(ZONE).plusDays(ahead); }
    static LocalDate month(int ahead) { return com.modulyard.platform.Today.in(ZONE).withDayOfMonth(1).plusMonths(ahead); }

    String person(String name, String email) { return Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", email)); }
    String room(String name, Object price, int column) {
        return Fill.add(owner, ROOM, with("name", name, "floorId", floor, "kind", "ROOM", "size", "SMALL", "area", 4, "price", price, "deposit", 100, "gridRow", 1, "gridColumn", column, "outOfUse", false));
    }
    IntegrationTest.Answer rent(String room, LocalDate from, Object... more) {
        var v = with("roomId", room, "contactId", ada, "startsOn", from, "signature", "Ada", "agreed", true, "requestKey", UUID.randomUUID());
        v.putAll(with(more));
        return owner.post("/api/storerooms/contracts", v);
    }
    String rented(String room, LocalDate from, Object... more) { return rent(room, from, more).ok().body().get("id").asString(); }
    JsonNode info(String contract) { return owner.get("/api/storerooms/contracts/" + contract).ok().body(); }
    IntegrationTest.Answer act(String contract, String what, Object... values) { return owner.post("/api/storerooms/contracts/" + contract + "/" + what, with(values)); }
    JsonNode bill(String contract) { return owner.get("/api/accounting/running/" + CONTRACT + "/" + contract).ok().body(); }
    BigDecimal charged(String contract) { return number(bill(contract), "charged"); }
    IntegrationTest.Answer pay(String contract, Object amount) { return owner.post("/api/accounting/running/" + CONTRACT + "/" + contract + "/payments", with("amount", amount, "accountId", account, "method", "CASH", "requestId", UUID.randomUUID())); }
    static BigDecimal number(JsonNode n, String field) { return new BigDecimal(n.get(field).asString()); }
    /** What n days of a month cost at this price, rounded to two places. */
    static BigDecimal part(String price, LocalDate from) {
        int all = from.lengthOfMonth();
        return new BigDecimal(price).multiply(BigDecimal.valueOf(all - from.getDayOfMonth() + 1)).divide(BigDecimal.valueOf(all), 2, java.math.RoundingMode.HALF_UP);
    }

    String open() { return "/api/open/storerooms/" + owner.companyId(); }
    Map<String, Object> asks(String room, String email) {
        return with("roomId", room, "startsOn", day(0), "insurance", "NONE", "goodsValue", 0, "name", "Bea", "email", email, "terms", TERMS, "signature", "Bea", "agreed", true, "requestKey", UUID.randomUUID());
    }
    String code(String contract) { return info(contract).get("passes").get(0).get("code").asString(); }

    // The controller of a gate signs every question with the key of its house.
    static String sign(String key, String text) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
    Map<String, Object> question(String code, long secondsAgo) {
        var key = owner.get("/api/storerooms/houses/" + house + "/gate").ok().body().get("key").asString();
        var at = String.valueOf(Instant.now().getEpochSecond() - secondsAgo);
        var nonce = UUID.randomUUID().toString();
        return with("code", code, "at", at, "nonce", nonce, "signature", sign(key, code + "." + at + "." + nonce));
    }
    IntegrationTest.Answer gate(Map<String, Object> question) { return owner.post(open() + "/gate/" + house, question); }
    String knock(String code) {
        var answer = gate(question(code, 0)).ok().body();
        return answer.get("open").asBoolean() ? "OPEN" : answer.get("reason").asString();
    }
}
