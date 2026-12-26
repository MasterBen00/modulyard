package com.modulyard;

import static com.modulyard.Fill.add;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** HR steps that several tests take. Everybody works Sunday to Thursday from 09:00 to 17:00 with one hour of break, unless a test says otherwise. */
class HrDesk {

    static final String EMPLOYEE = "hr.employee", CONTRACT = "hr.contract", ATTENDANCE = "hr.attendance", LEAVE = "hr.leave_request", ENTRY = "hr.leave_entry", CLAIM = "hr.claim", CORRECTION = "hr.correction", JOB = "hr.job";
    static final List<String> WORKDAYS = List.of("SUNDAY", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY");
    final IntegrationTest.Browser owner;
    final String day;

    HrDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        day = shift("Day", "09:00", "17:00", 60);
        use(week("Usual", day, WORKDAYS), "2025-01-01");
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    String make(String type, Object... pairs) { return add(owner, type, with(pairs)); }
    IntegrationTest.Answer tryMake(String type, Object... pairs) { return owner.post("/api/records/" + type, with(pairs)); }
    JsonNode get(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    JsonNode values(String type, String id) { return get(type, id).get("values"); }
    String text(String type, String id, String field) { return values(type, id).get(field).asString(); }
    IntegrationTest.Answer edit(String type, String id, Object... pairs) { return owner.put("/api/records/" + type + "/" + id, Map.of("version", get(type, id).get("version").asInt(), "values", with(pairs))); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }

    String shift(String name, String starts, String ends, int pause, Object... more) {
        var values = with(more);
        values.putAll(Map.of("name", name, "starts", starts, "ends", ends, "breakMinutes", pause));
        return add(owner, "hr.shift", values);
    }
    String week(String name, String shift, List<String> days) { return make("hr.week", "name", name, "days", days.stream().map(d -> Map.of("weekday", d, "shiftId", shift)).toList()); }
    String use(String week, String from, Object... more) {
        var values = with(more);
        values.putAll(Map.of("weekId", week, "startsOn", from));
        return add(owner, "hr.week_rule", values);
    }

    String person(String name, Object... more) {
        var values = with(more);
        values.put("name", name);
        values.putIfAbsent("joinedOn", "2025-01-01");
        return add(owner, EMPLOYEE, values);
    }
    /** An employee who can sign in. */
    String person(String name, IntegrationTest.Browser login, Object... more) {
        var values = with(more);
        values.put("userId", login.me().get("userId").asString());
        return person(name, values.entrySet().stream().flatMap(e -> java.util.stream.Stream.of(e.getKey(), e.getValue())).toArray());
    }

    String came(String person, String day, String from, String to) { return make(ATTENDANCE, "employeeId", person, "day", day, "fromTime", from, "toTime", to); }

    JsonNode time(String person, String from, String to) { return owner.get("/api/hr/people/" + person + "/time?from=" + from + "&to=" + to).ok().body(); }
    /** The figures of one day. */
    JsonNode day(String person, String day) { return time(person, day, day).get("days").get(0).get("figures"); }

    String leaveType(String name, Object... more) {
        var values = with(more);
        values.putIfAbsent("paid", true);
        values.putIfAbsent("halfDays", true);
        values.put("name", name);
        return add(owner, "hr.leave_type", values);
    }
    void give(String person, String type, String days, String date) { make(ENTRY, "employeeId", person, "leaveTypeId", type, "days", days, "date", date, "name", "Opening balance"); }
    JsonNode balance(IntegrationTest.Browser who, String person, String type) {
        for (var b : who.get("/api/hr/people/" + person + "/balances").ok().body()) if (b.get("typeId").asString().equals(type)) return b;
        throw new AssertionError("No balance");
    }
    BigDecimal left(String person, String type) { return Books.number(balance(owner, person, type).get("balance")); }

    static IntegrationTest.Answer ask(IntegrationTest.Browser who, String type, String from, String to, Object... more) {
        var values = with(more);
        values.putAll(Map.of("leaveTypeId", type, "startsOn", from, "endsOn", to));
        return who.post("/api/hr/me/leave", values);
    }
    static IntegrationTest.Answer decide(IntegrationTest.Browser who, String type, String id, boolean yes) { return who.post("/api/hr/requests/" + type + "/" + id + "/decide", with("yes", yes, "note", yes ? null : "Not now")); }

    int count(String sql, UUID company) { return IntegrationTest.everything().sql(sql).param(company).query(Integer.class).single(); }
}
