package com.modulyard;

import static com.modulyard.Fill.with;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Steps of a charity that several tests take: funds, appeals, gifts, and what the books say. */
class CharityDesk {

    static final String FUND = "charity.fund", APPEAL = "charity.appeal", FUNDRAISER = "charity.fundraiser", GIVER = "charity.giver", GIFT = "charity.gift", PROMISE = "charity.promise", GRANT = "charity.grant_won", BOX = "charity.box", CLAIM = "charity.claim", HELP = "charity.help", GIVEN = "charity.given", VOLUNTEER = "charity.volunteer", SHIFT = "charity.shift";

    final IntegrationTest.Browser owner;
    final String bank;

    CharityDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        bank = Books.account(owner);
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(ZoneId.of("Asia/Dhaka")).plusDays(ahead); }
    static String at(int ahead, int hour) { return day(ahead).atTime(hour, 0).atZone(ZoneId.of("Asia/Dhaka")).toOffsetDateTime().toString(); }

    void settings(Object... more) {
        var v = with("pageOpen", true, "howToPay", "Our bank", "amounts", List.of(10, 50), "accountId", bank, "remind", true, "twoPeople", false, "helpOpen", true, "volunteersOpen", true);
        v.putAll(with(more));
        owner.put("/api/charity/settings", v).ok();
    }
    String person(String name) { return Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", IntegrationTest.newEmail())); }
    String fund(String name, boolean restricted) { return Fill.add(owner, FUND, with("name", name, "restricted", restricted, "opening", 0)); }
    String appeal(Object... more) {
        var v = with("name", "Roof", "goal", 1000, "listed", true, "names", true);
        v.putAll(with(more));
        var id = Fill.add(owner, APPEAL, v);
        act(APPEAL, id, "open").ok();
        return id;
    }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    String text(String type, String id, String field) { var v = values(type, id).get(field); return v.isNull() ? null : v.asString(); }
    BigDecimal number(String type, String id, String field) { return new BigDecimal(values(type, id).get(field).asString()); }
    JsonNode rows(String type) { return owner.post("/api/records/" + type + "/find", with()).ok().body().get("rows"); }

    Map<String, Object> row(Object amount, Object... more) {
        var v = with("kind", "MONEY", "amount", amount, "anonymous", false, "tax", false, "expected", false, "requestId", UUID.randomUUID());
        v.putAll(with(more));
        return v;
    }
    IntegrationTest.Answer take(List<Map<String, Object>> rows) { return owner.post("/api/charity/gifts", with("accountId", bank, "method", "CASH", "rows", rows)); }
    String gift(Object amount, Object... more) { return take(List.of(row(amount, more))).ok().body().get("ids").get(0).asString(); }
    /** What is left in a fund, from the books. */
    BigDecimal left(String fund) { return new BigDecimal(owner.get("/api/charity/funds/" + fund).ok().body().get("balance").get("left").asString()); }
    BigDecimal balance(String role) {
        return IntegrationTest.everything().sql("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' WHERE l.company_id = ? AND a.role = ?").param(owner.companyId()).param(role).query(BigDecimal.class).single();
    }

    String open() { return "/api/open/charity/" + owner.companyId(); }
    Map<String, Object> give(Object amount, Object... more) {
        var v = with("amount", amount, "later", true, "name", "Ada Giver", "email", IntegrationTest.newEmail(), "agreed", true, "anonymous", false, "tax", false, "website", "");
        v.putAll(with(more));
        return v;
    }
    String key(String table, String id) { return IntegrationTest.everything().sql("SELECT key::text FROM charity." + table + " WHERE id = ?::uuid").param(id).query(String.class).single(); }
    String idOf(String table, String key) { return IntegrationTest.everything().sql("SELECT id::text FROM charity." + table + " WHERE key = ?::uuid").param(key).query(String.class).single(); }
    String volunteer(String name, Object... more) {
        var v = with("name", name, "email", IntegrationTest.newEmail());
        v.putAll(with(more));
        var id = Fill.add(owner, VOLUNTEER, v);
        act(VOLUNTEER, id, "accept").ok();
        return id;
    }
    String shift(int ahead, int hour, int needed, Object... more) {
        var v = with("name", "Kitchen", "startsAt", at(ahead, hour), "endsAt", at(ahead, hour + 3), "needed", needed, "listed", true);
        v.putAll(with(more));
        return Fill.add(owner, SHIFT, v);
    }
}
