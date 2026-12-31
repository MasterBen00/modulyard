package com.modulyard;

import static com.modulyard.HrDesk.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.hr.ClaimApproved;
import com.modulyard.hr.ClaimRepaid;
import com.modulyard.hr.WorkRecords;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Today;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import tools.jackson.databind.JsonNode;

@Import(HrTest.Heard.class)
class HrTest extends IntegrationTest {

    @TestConfiguration
    static class Heard {
        final List<Object> events = new CopyOnWriteArrayList<>();
        @EventListener void on(ClaimApproved e) { events.add(e); }
        @EventListener void on(ClaimRepaid e) { events.add(e); }
    }

    @Autowired Heard heard;
    @Autowired WorkRecords work;

    private static int minutes(JsonNode day, String what) { return day.get(what + "Minutes").asInt(); }

    /** All at the same moment. @return how many went well */
    private static int atOnce(List<Callable<Answer>> calls) throws Exception {
        try (var threads = Executors.newFixedThreadPool(calls.size())) {
            int fine = 0;
            for (var done : threads.invokeAll(calls)) {
                assertThat(done.get().status()).as("%s", done.get().body()).isIn(200, 409, 422);
                if (done.get().status() == 200) fine++;
            }
            return fine;
        }
    }

    // ---- attendance

    @Test
    void aDayIsPlannedWorkedLateEarlyAndOvertime() {
        var d = new HrDesk(signUp("Days"));
        var ada = d.person("Ada");
        // 2025-03-02 is a Sunday.
        d.came(ada, "2025-03-02", "08:50", "17:00");
        d.came(ada, "2025-03-03", "9:20", "18:30");
        d.came(ada, "2025-03-04", "09:00", "12:00");
        d.came(ada, "2025-03-04", "12:30", "16:00");
        d.came(ada, "2025-03-07", "10:00", "13:00");
        d.make("hr.holiday", "name", "Free day", "date", "2025-03-05");
        d.came(ada, "2025-03-05", "09:00", "11:00");

        var sunday = d.day(ada, "2025-03-02");
        assertThat(List.of(minutes(sunday, "planned"), minutes(sunday, "present"), minutes(sunday, "worked"), minutes(sunday, "late"), minutes(sunday, "overtime"))).containsExactly(420, 480, 420, 0, 0);
        var monday = d.day(ada, "2025-03-03");
        assertThat(List.of(minutes(monday, "worked"), minutes(monday, "late"), minutes(monday, "early"), minutes(monday, "overtime"))).containsExactly(490, 20, 0, 70);
        // Half an hour out at lunch is a part of the break, and the other half is still taken off.
        var tuesday = d.day(ada, "2025-03-04");
        assertThat(List.of(minutes(tuesday, "present"), minutes(tuesday, "worked"), minutes(tuesday, "early"), minutes(tuesday, "overtime"))).containsExactly(390, 360, 60, 0);
        var holiday = d.day(ada, "2025-03-05");
        assertThat(holiday.get("holiday").asString()).isEqualTo("Free day");
        assertThat(List.of(minutes(holiday, "planned"), minutes(holiday, "worked"), minutes(holiday, "overtime"))).containsExactly(0, 120, 120);
        assertThat(d.day(ada, "2025-03-06").get("absent").asString()).isEqualTo("1");
        var friday = d.day(ada, "2025-03-07");
        assertThat(friday.get("dayOff").asBoolean()).isTrue();
        assertThat(minutes(friday, "overtime")).isEqualTo(180);
        var totals = d.time(ada, "2025-03-02", "2025-03-08").get("totals");
        assertThat(List.of(totals.get("plannedDays").asInt(), totals.get("workedDays").asInt(), minutes(totals, "overtime"), minutes(totals, "dayOff"), minutes(totals, "holiday"), totals.get("daysOff").asInt(), totals.get("holidays").asInt())).containsExactly(4, 5, 370, 180, 120, 2, 1);

        d.tryMake(ATTENDANCE, "employeeId", ada, "day", "2025-03-03", "fromTime", "18:00", "toTime", "19:00").is(422);
        d.tryMake(ATTENDANCE, "employeeId", ada, "day", "2025-03-03", "fromTime", "nine").is(422);
        d.tryMake(ATTENDANCE, "employeeId", ada, "day", "2024-12-01", "fromTime", "09:00").is(422);
        d.make(ATTENDANCE, "employeeId", ada, "day", "2025-03-06", "fromTime", "09:00");
        var open = d.day(ada, "2025-03-06");
        assertThat(open.get("incomplete").asBoolean()).isTrue();
        assertThat(open.get("absent").asString()).isEqualTo("0");
        assertThat(minutes(open, "worked")).isZero();
    }

    @Test
    void freeMinutesAndSmallOvertimeFollowTheShift() {
        var d = new HrDesk(signUp("Grace"));
        var ada = d.person("Ada");
        var strict = d.shift("Strict", "08:00", "16:00", 0, "graceMinutes", 10, "overtimeAfter", 30, "countEarly", true);
        d.make("hr.roster", "employeeId", ada, "day", "2025-03-02", "shiftId", strict);
        d.make("hr.roster", "employeeId", ada, "day", "2025-03-03", "shiftId", strict);
        d.came(ada, "2025-03-02", "08:10", "16:20");
        d.came(ada, "2025-03-03", "07:20", "16:00");
        var first = d.day(ada, "2025-03-02");
        assertThat(List.of(minutes(first, "late"), minutes(first, "worked"), minutes(first, "overtime"))).containsExactly(0, 490, 0);
        var second = d.day(ada, "2025-03-03");
        assertThat(List.of(minutes(second, "worked"), minutes(second, "overtime"))).containsExactly(520, 40);
        // Its past stays as it was.
        d.edit("hr.shift", strict, "graceMinutes", 0).is(422);
        d.edit("hr.shift", strict, "name", "Early").ok();
    }

    @Test
    void aNightShiftBelongsToTheDayItStartsAlsoInAnotherTimeZone() {
        var d = new HrDesk(signUp("Nights"));
        var london = d.make("organisation.branch", "name", "London");
        d.make("hr.branch_time", "branchId", london, "timeZone", "Europe/London");
        var night = d.shift("Night", "22:00", "06:00", 60);
        d.use(d.week("Nights", night, List.of("MONDAY", "TUESDAY", "SATURDAY")), "2025-01-01", "branchId", london);
        var guard = d.person("Guard", "branchId", london);
        var code = d.text(EMPLOYEE, guard, "code");

        // Monday evening to Tuesday morning in London, sent with the offset of Dhaka.
        punches(d, code, "2025-03-04T03:50:00+06:00", "2025-03-04T12:30:00+06:00");
        var row = d.time(guard, "2025-03-03", "2025-03-04").get("days");
        var monday = row.get(0);
        assertThat(monday.get("sessions").get(0).get("from").asString()).isEqualTo("21:50");
        assertThat(monday.get("sessions").get(0).get("to").asString()).isEqualTo("06:30");
        assertThat(List.of(minutes(monday.get("figures"), "planned"), minutes(monday.get("figures"), "worked"), minutes(monday.get("figures"), "overtime"))).containsExactly(420, 450, 30);
        assertThat(row.get(1).get("sessions").size()).isZero();

        // Without an offset it is the clock of the branch. Coming after midnight still belongs to the shift of the day before.
        punches(d, code, "2025-03-05T00:15:00", "2025-03-05T06:00:00");
        var tuesday = d.day(guard, "2025-03-04");
        assertThat(List.of(minutes(tuesday, "late"), minutes(tuesday, "worked"))).containsExactly(135, 285);
        // Typed in, the same words mean the same moments. The answer shows them in the time of Dhaka.
        d.came(guard, "2025-03-10", "00:15", "06:00");
        assertThat(d.values(ATTENDANCE, d.time(guard, "2025-03-10", "2025-03-10").get("days").get(0).get("sessions").get(0).get("id").asString()).get("startedAt").asString()).startsWith("2025-03-11T06:15");

        // The night the clocks go forward is an hour shorter.
        d.came(guard, "2025-03-29", "22:00", "06:00");
        var short_ = d.day(guard, "2025-03-29");
        assertThat(List.of(minutes(short_, "planned"), minutes(short_, "worked"), minutes(short_, "overtime"))).containsExactly(360, 360, 0);
    }

    private JsonNode punches(HrDesk d, String code, String... moments) {
        var all = new ArrayList<Map<String, Object>>();
        for (var at : moments) all.add(Map.of("person", code, "at", at));
        return d.owner.post("/api/m/hr/punches", Map.of("device", "Door", "punches", all)).ok().body();
    }

    @Test
    void devicesMaySendTwiceInAnyOrderAndAtOnce() throws Exception {
        var d = new HrDesk(signUp("Devices"));
        var ada = d.person("Ada");
        var code = d.text(EMPLOYEE, ada, "code");
        punches(d, code, "2025-03-02T17:00:00");
        punches(d, code, "2025-03-02T13:00:00", "2025-03-02T12:15:00");
        punches(d, code, "2025-03-02T09:00:00", "2025-03-02T09:00:20");
        var sessions = d.time(ada, "2025-03-02", "2025-03-02").get("days").get(0).get("sessions");
        assertThat(sessions.size()).isEqualTo(2);
        assertThat(sessions.get(0).get("from").asString() + sessions.get(0).get("to").asString() + sessions.get(1).get("from").asString() + sessions.get(1).get("to").asString()).isEqualTo("09:0012:1513:0017:00");
        assertThat(punches(d, code, "2025-03-02T09:00:00").get(0).get("result").asString()).isEqualTo("known");

        var same = new ArrayList<Callable<Answer>>();
        for (int i = 0; i < 6; i++) same.add(() -> d.owner.post("/api/m/hr/punches", Map.of("device", "Door", "punches", List.of(Map.of("person", code, "at", "2025-03-03T09:00:00", "id", "x1", "direction", "IN"), Map.of("person", code, "at", "2025-03-03T17:00:00", "id", "x2", "direction", "OUT")))));
        assertThat(atOnce(same)).isEqualTo(6);
        assertThat(minutes(d.day(ada, "2025-03-03"), "worked")).isEqualTo(420);
        assertThat(d.count("SELECT count(*) FROM hr.punch WHERE company_id = ? AND key LIKE '%x_'", d.owner.companyId())).isEqualTo(2);

        // One wrong card does not stop the others.
        var mixed = d.owner.post("/api/m/hr/punches", Map.of("device", "Door", "punches", List.of(Map.of("person", "nobody", "at", "2025-03-04T09:00:00"), Map.of("person", code, "at", "soon"), Map.of("person", code, "at", "2025-03-04T09:00:00")))).ok().body();
        assertThat(mixed.valueStream().map(a -> a.get("result").asString()).toList()).containsExactly("refused", "refused", "saved");
    }

    @Test
    void aDeviceUsesAnApiKeyThatCanDoNothingElse() throws Exception {
        var d = new HrDesk(signUp("Key"));
        var code = d.text(EMPLOYEE, d.person("Ada"), "code");
        d.owner.post("/api/roles", Map.of("name", "Door", "permissions", Map.of("hr.punch.create", "ALL"))).ok();
        var door = d.owner.post("/api/api-keys", Map.of("name", "Door", "roleId", d.owner.roleId("Door"))).ok().body().get("key").asString();
        var staff = d.owner.post("/api/api-keys", Map.of("name", "Other", "roleId", d.owner.roleId("Staff"))).ok().body().get("key").asString();
        var body = json.writeValueAsString(Map.of("device", "Door", "punches", List.of(Map.of("person", code, "at", "2025-03-03T09:00:00+06:00"))));
        assertThat(call(door, "POST", "/api/m/hr/punches", body).body()).contains("saved");
        assertThat(call(staff, "POST", "/api/m/hr/punches", body).statusCode()).isEqualTo(403);
        assertThat(call(door, "POST", "/api/records/hr.employee/find", "{}").statusCode()).isEqualTo(403);
        assertThat(call(door, "GET", "/api/hr/me", null).statusCode()).isIn(401, 403);
    }

    private HttpResponse<String> call(String key, String method, String path, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("Authorization", "Bearer " + key)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void thePageRecordsArrivingAndLeaving() {
        var d = new HrDesk(signUp("Web"));
        var staff = addMember(d.owner, "Staff");
        staff.get("/api/hr/me").is(422);
        d.person("Ada", staff);
        staff.post("/api/hr/me/punch", Map.of("direction", "OUT", "key", "0")).is(409);
        staff.post("/api/hr/me/punch", Map.of("direction", "IN", "key", "1")).ok();
        staff.post("/api/hr/me/punch", Map.of("direction", "IN", "key", "1")).ok();
        staff.post("/api/hr/me/punch", Map.of("direction", "IN", "key", "2")).is(409);
        assertThat(staff.get("/api/hr/me").ok().body().get("clockedInAt").isNull()).isFalse();
        staff.post("/api/hr/me/punch", Map.of("direction", "OUT", "key", "3")).ok();
        assertThat(staff.get("/api/hr/me").ok().body().get("clockedInAt").isNull()).isTrue();
    }

    @Test
    void attendanceIsImportedByStaffNumber() {
        var d = new HrDesk(signUp("Import"));
        var ada = d.person("Ada", "code", "A-1");
        d.person("Ada", "code", "A-2");
        var uploaded = d.owner.upload("/api/imports/hr.attendance", "week.csv", "Employee,Working day,Came,Went\nA-1,2025-03-02,09:00,17:00\nA-1,2025-03-03,9:00,18:00\nA-9,2025-03-03,09:00,18:00\n".getBytes()).ok().body();
        var run = "/api/imports/run/" + uploaded.get("id").asString();
        d.owner.post(run + "/start", Map.of("mapping", Map.of("0", "employeeId", "1", "day", "2", "fromTime", "3", "toTime"))).ok();
        jobs.runWaiting();
        assertThat(d.owner.get(run).ok().body().get("added").asInt()).isEqualTo(2);
        assertThat(minutes(d.time(ada, "2025-03-02", "2025-03-03").get("totals"), "worked")).isEqualTo(900);
    }

    @Autowired com.modulyard.platform.internal.jobs.JobWorker jobs;

    // ---- corrections and approval

    /** Ada works for Mia, who works for Bo. Eve is a colleague. */
    private final class Team {
        final HrDesk d;
        final Browser bo, mia, ada, eve;
        final String boId, miaId, adaId, eveId;

        Team(String company) {
            d = new HrDesk(signUp(company));
            bo = addMember(d.owner, "Staff");
            mia = addMember(d.owner, "Staff");
            ada = addMember(d.owner, "Staff");
            eve = addMember(d.owner, "Staff");
            boId = d.person("Bo Boss", bo);
            miaId = d.person("Mia Manager", mia, "managerId", boId);
            adaId = d.person("Ada Example", ada, "managerId", miaId);
            eveId = d.person("Eve Example", eve, "managerId", miaId);
        }
    }

    @Test
    void aCorrectionCountsOnlyAfterTheManagerAgrees() {
        var t = new Team("Corrections");
        var line = t.d.came(t.adaId, "2025-03-02", "09:00", "15:00");
        Map<String, Object> wish = Map.of("attendanceId", line, "day", "2025-03-02", "fromTime", "09:00", "toTime", "17:00", "reason", "The device was off");
        var id = t.ada.post("/api/hr/me/corrections", wish).ok().body().get("id").asString();
        t.ada.post("/api/hr/me/corrections", wish).is(422);
        t.eve.post("/api/hr/me/corrections", wish).is(422);
        assertThat(minutes(t.d.day(t.adaId, "2025-03-02"), "worked")).isEqualTo(300);

        decide(t.ada, CORRECTION, id, true).is(403);
        decide(t.eve, CORRECTION, id, true).is(404);
        assertThat(t.mia.get("/api/hr/team").ok().body().get("waiting").size()).isEqualTo(1);
        assertThat(t.mia.get("/api/notifications").ok().body().toString()).contains("Attendance of Ada Example");
        decide(t.mia, CORRECTION, id, true).ok();
        assertThat(minutes(t.d.day(t.adaId, "2025-03-02"), "worked")).isEqualTo(420);
        assertThat(t.d.text(ATTENDANCE, line, "source")).isEqualTo("CORRECTION");
        assertThat(t.d.owner.get("/api/records/hr.attendance/" + line + "/history").ok().body().toString()).contains("15:00").contains("17:00");
        decide(t.mia, CORRECTION, id, false).is(409);

        var forgotten = t.ada.post("/api/hr/me/corrections", Map.of("day", "2025-03-03", "fromTime", "09:00", "toTime", "17:00", "reason", "Forgot")).ok().body().get("id").asString();
        decide(t.bo, CORRECTION, forgotten, false).ok();
        assertThat(t.ada.get("/api/hr/requests/hr.correction/" + forgotten).ok().body().get("values").get("decisionNote").asString()).isEqualTo("Not now");
        assertThat(minutes(t.d.day(t.adaId, "2025-03-03"), "worked")).isZero();
        t.d.edit(CORRECTION, id, "reason", "x").is(422);
    }

    @Test
    void theCompanysApprovalRulesAreAskedToo() {
        var t = new Team("Rules");
        t.d.make("organisation.approval_rule", "name", "Leave", "appliesTo", LEAVE, "approverId", t.eve.me().get("userId").asString());
        var type = t.d.leaveType("Holiday");
        t.d.give(t.adaId, type, "5", "2025-01-01");
        var id = ask(t.ada, type, "2025-03-02", "2025-03-03").ok().body().get("id").asString();
        decide(t.mia, LEAVE, id, true).ok();
        assertThat(t.d.text(LEAVE, id, "state")).isEqualTo("WAITING");
        assertThat(t.d.left(t.adaId, type)).isEqualByComparingTo("5");
        t.eve.get("/api/hr/requests/hr.leave_request/" + id).ok();
        var question = t.eve.get("/api/my-approvals").ok().body().get(0).get("id").asString();
        t.eve.post("/api/approvals/" + question, Map.of("approve", true)).ok();
        assertThat(t.d.text(LEAVE, id, "state")).isEqualTo("APPROVED");
        assertThat(t.d.left(t.adaId, type)).isEqualByComparingTo("3");
        // Taken back by the person while it is still to come, or by the manager at any time.
        t.ada.post("/api/hr/requests/hr.leave_request/" + id + "/take-back").is(403);
        t.mia.post("/api/hr/requests/hr.leave_request/" + id + "/take-back").ok();
        assertThat(t.d.left(t.adaId, type)).isEqualByComparingTo("5");
    }

    // ---- leave

    /** Balance = earned - used - expired, in what people see and in what is stored. */
    private void ledgerHolds(HrDesk d) {
        for (var person : d.owner.post("/api/records/hr.employee/find").ok().body().get("rows")) for (var b : d.owner.get("/api/hr/people/" + person.get("id").asString() + "/balances").ok().body()) {
            assertThat(Books.number(b.get("balance"))).isEqualByComparingTo(Books.number(b.get("earned")).subtract(Books.number(b.get("used"))).subtract(Books.number(b.get("expired"))));
            assertThat(Books.number(b.get("balance"))).isEqualByComparingTo(everything().sql("SELECT coalesce(sum(CASE kind WHEN 'EARNED' THEN days ELSE -days END), 0) FROM hr.leave_entry WHERE employee_id = ?::uuid AND leave_type_id = ?::uuid")
                    .param(person.get("id").asString()).param(b.get("typeId").asString()).query(BigDecimal.class).single());
        }
    }

    @Test
    void leaveCountsWorkingDaysAndHalves() {
        var t = new Team("Halves");
        var type = t.d.leaveType("Holiday");
        t.d.give(t.adaId, type, "5", "2025-01-01");
        t.d.make("hr.holiday", "name", "Free day", "date", "2025-03-05");
        // Tuesday from midday to Sunday until midday: half, holiday, one, two days off, half.
        var preview = t.ada.post("/api/hr/me/leave/preview", Map.of("leaveTypeId", type, "startsOn", "2025-03-04", "endsOn", "2025-03-09", "startsMidday", true, "endsMidday", true)).ok().body();
        assertThat(Books.number(preview.get("days"))).isEqualByComparingTo("2");
        var id = ask(t.ada, type, "2025-03-04", "2025-03-09", "startsMidday", true, "endsMidday", true).ok().body().get("id").asString();
        ask(t.ada, type, "2025-03-04", "2025-03-04").is(422);
        var morning = ask(t.ada, type, "2025-03-04", "2025-03-04", "endsMidday", true).ok().body().get("id").asString();
        ask(t.ada, type, "2025-03-07", "2025-03-08").is(422);
        decide(t.mia, LEAVE, id, true).ok();
        decide(t.mia, LEAVE, morning, true).ok();
        assertThat(t.d.left(t.adaId, type)).isEqualByComparingTo("2.5");

        t.d.came(t.adaId, "2025-03-09", "13:30", "17:00");
        var sunday = t.d.day(t.adaId, "2025-03-09");
        assertThat(List.of(minutes(sunday, "expected"), minutes(sunday, "late"), minutes(sunday, "worked"))).containsExactly(210, 30, 210 - Math.min(30, 210 - 120));
        assertThat(sunday.get("paidLeave").asString()).isEqualTo("0.5");
        assertThat(t.d.day(t.adaId, "2025-03-04").get("absent").asString()).isEqualTo("0");

        // A holiday that comes later gives the day back.
        var holiday = t.d.make("hr.holiday", "name", "New free day", "date", "2025-03-06");
        assertThat(t.d.left(t.adaId, type)).isEqualByComparingTo("3.5");
        t.d.owner.post("/api/records/hr.holiday/" + holiday + "/archive").ok();
        assertThat(t.d.left(t.adaId, type)).isEqualByComparingTo("2.5");
        ledgerHolds(t.d);
    }

    @Test
    void leaveIsNeverOverdrawnByAskingTwiceAtOnce() throws Exception {
        var t = new Team("Asking");
        var type = t.d.leaveType("Holiday");
        t.d.give(t.adaId, type, "2", "2025-01-01");
        var asks = new ArrayList<Callable<Answer>>();
        for (var day : List.of("2025-03-02", "2025-03-03", "2025-03-04", "2025-03-09", "2025-03-10", "2025-03-11")) asks.add(() -> ask(t.ada, type, day, day));
        assertThat(atOnce(asks)).isEqualTo(2);
        ask(t.ada, type, "2025-04-06", "2025-04-06").is(422);
        assertThat(Books.number(t.d.balance(t.ada, t.adaId, type).get("waiting"))).isEqualByComparingTo("2");

        var free = t.d.leaveType("Unpaid", "paid", false, "mayOverdraw", true);
        ask(t.ada, free, "2025-04-06", "2025-04-10").ok();
    }

    @Test
    void leaveIsNeverOverdrawnByTwoWhoApprove() throws Exception {
        var t = new Team("Approving");
        var type = t.d.leaveType("Holiday");
        t.d.give(t.adaId, type, "4", "2025-01-01");
        var ids = new ArrayList<String>();
        for (var day : List.of("2025-03-02", "2025-03-03", "2025-03-04", "2025-03-05")) ids.add(ask(t.ada, type, day, day).ok().body().get("id").asString());
        // The days went away in the meantime, so only two of the four still fit. HR's own change waits for the same row.
        everything().sql("INSERT INTO hr.leave_entry (company_id, name, employee_id, leave_type_id, date, kind, days) VALUES (?, 'Correction', ?::uuid, ?::uuid, '2025-01-02', 'EARNED', -2)").param(t.d.owner.companyId()).param(t.adaId).param(type).update();
        var calls = new ArrayList<Callable<Answer>>();
        for (var id : ids) {
            calls.add(() -> decide(t.mia, LEAVE, id, true));
            calls.add(() -> decide(t.bo, LEAVE, id, true));
        }
        assertThat(atOnce(calls)).isEqualTo(2);
        assertThat(t.d.left(t.adaId, type)).isEqualByComparingTo("0");
        assertThat(t.d.count("SELECT count(*) FROM hr.leave_entry WHERE company_id = ? AND kind = 'USED'", t.d.owner.companyId())).isEqualTo(2);
        t.d.tryMake(ENTRY, "employeeId", t.adaId, "leaveTypeId", type, "days", "-1", "name", "Too much").is(422);
        ledgerHolds(t.d);
    }

    @Test
    void leaveIsEarnedCarriedOverAndExpiresByDatedRules() throws Exception {
        try (var ignored = Today.pretend(LocalDate.of(2025, 7, 1))) {
            var d = new HrDesk(signUp("Earning"));
            var old = d.person("Old hand", "joinedOn", "2020-01-01");
            var yearly = d.leaveType("Yearly");
            d.make("hr.leave_rule", "leaveTypeId", yearly, "startsOn", "2025-01-01", "endsOn", "2026-12-31", "how", "YEARLY", "daysAYear", 12, "partYear", true, "carryOver", 4, "carryMonths", 3);
            d.make("hr.leave_rule", "leaveTypeId", yearly, "startsOn", "2027-01-01", "how", "YEARLY", "daysAYear", 20, "most", 21);
            d.tryMake("hr.leave_rule", "leaveTypeId", yearly, "startsOn", "2026-06-01", "how", "YEARLY", "daysAYear", 5).is(422);
            var monthly = d.leaveType("Monthly");
            d.make("hr.leave_rule", "leaveTypeId", monthly, "startsOn", "2025-01-01", "how", "MONTHLY", "daysAYear", 12, "afterMonths", 2);
            var fresh = d.person("New hand", "joinedOn", "2025-07-01");
            assertThat(d.left(old, yearly)).isEqualByComparingTo("12");
            assertThat(d.left(fresh, yearly)).isEqualByComparingTo("6");
            assertThat(d.left(old, monthly)).isEqualByComparingTo("6");
            d.make(LEAVE, "employeeId", old, "leaveTypeId", yearly, "startsOn", "2025-07-06", "endsOn", "2025-07-08");
            assertThat(d.left(old, yearly)).isEqualByComparingTo("9");

            try (var later = Today.pretend(LocalDate.of(2025, 8, 30))) {
                d.owner.daily();
                assertThat(d.left(fresh, monthly)).isEqualByComparingTo("0");
            }
            try (var later = Today.pretend(LocalDate.of(2025, 9, 1))) {
                d.owner.daily();
                assertThat(d.left(fresh, monthly)).isEqualByComparingTo("2");
            }
            // Of nine, four are carried over and five expire; the new year brings twelve.
            try (var later = Today.pretend(LocalDate.of(2026, 1, 1))) {
                d.owner.daily();
                d.owner.daily();
                assertThat(d.left(old, yearly)).isEqualByComparingTo("16");
                d.make(LEAVE, "employeeId", old, "leaveTypeId", yearly, "startsOn", "2026-01-04", "endsOn", "2026-01-04");
            }
            // One of the four carried days was used, and the other three expire after three months. A missed morning is caught up.
            try (var later = Today.pretend(LocalDate.of(2026, 4, 5))) {
                d.owner.daily();
                assertThat(d.left(old, yearly)).isEqualByComparingTo("12");
            }
            // From twelve, eight expire; the next rule gives twenty but stops at a balance of 21.
            try (var later = Today.pretend(LocalDate.of(2027, 1, 2))) {
                d.owner.daily();
                var b = d.balance(d.owner, old, yearly);
                assertThat(Books.number(b.get("balance"))).isEqualByComparingTo("21");
                assertThat(Books.number(b.get("expired"))).isEqualByComparingTo("16");
                ledgerHolds(d);
            }
        }
    }

    @Test
    void leaveByDaysWorkedComesAfterAYear() throws Exception {
        try (var ignored = Today.pretend(LocalDate.of(2025, 3, 10))) {
            var d = new HrDesk(signUp("Worked"));
            var ada = d.person("Ada");
            for (var day : List.of("2025-03-02", "2025-03-03", "2025-03-04", "2025-03-05", "2025-03-06")) d.came(ada, day, "09:00", "17:00");
            var type = d.leaveType("Annual");
            d.make("hr.leave_rule", "leaveTypeId", type, "startsOn", "2025-01-01", "how", "WORKED", "workedDays", 2);
            assertThat(d.left(ada, type)).isEqualByComparingTo("0");
            try (var later = Today.pretend(LocalDate.of(2026, 1, 1))) {
                d.owner.daily();
                assertThat(d.left(ada, type)).isEqualByComparingTo("2.5");
            }
        }
    }

    @Test
    void theLedgerCannotBeChanged() {
        var d = new HrDesk(signUp("Ledger"));
        var ada = d.person("Ada");
        var type = d.leaveType("Holiday");
        var line = d.make(ENTRY, "employeeId", ada, "leaveTypeId", type, "days", "3", "name", "Opening balance", "kind", "USED");
        assertThat(d.text(ENTRY, line, "kind")).isEqualTo("EARNED");
        d.edit(ENTRY, line, "days", "9").is(422);
        d.owner.post("/api/records/hr.leave_entry/" + line + "/archive").is(409);
        try (var ignored = Actor.enter(Actor.system(d.owner.companyId()))) {
            for (var sql : List.of("UPDATE hr.leave_entry SET days = 9", "DELETE FROM hr.leave_entry", "DELETE FROM hr.private_view", "UPDATE hr.private_view SET user_id = NULL"))
                assertThatThrownBy(() -> dailyTransaction.executeWithoutResult(s -> db.execute(sql))).hasMessageContaining("permission denied");
        }
    }

    @Autowired org.jooq.DSLContext db;

    // ---- privacy

    @Test
    void salariesAndPrivateDetailsStayHiddenOnEveryRoute() {
        var t = new Team("Private");
        var d = t.d;
        var manager = addMember(d.owner, "Manager");
        d.owner.post("/api/roles", Map.of("name", "Clerk", "permissions", Map.of("hr.employee.view", "ALL", "hr.employee.edit", "ALL", "hr.employee.export", "ALL", "hr.contract.view", "ALL", "hr.contract.edit", "ALL", "hr.contract.export", "ALL", "hr.reports.view", "ALL"))).ok();
        var clerk = addMember(d.owner, "Clerk");
        var contract = d.make(CONTRACT, "employeeId", t.adaId, "wageKind", "MONTHLY");
        d.owner.put("/api/hr/contracts/" + contract + "/wage", Map.of("amount", "71234.5")).ok();
        d.owner.put("/api/hr/people/" + t.adaId + "/details/BANK", Map.of("accountNumber", "SECRET-998877")).ok();
        d.owner.put("/api/hr/people/" + t.adaId + "/details/IDENTITY", Map.of("nationalId", "SECRET-556644")).ok();
        d.owner.put("/api/hr/people/" + t.adaId + "/details/PERSONAL", Map.of("address", "SECRET Lane 5")).ok();
        d.owner.put("/api/hr/people/" + t.adaId + "/details/BANK", Map.of("colour", "x")).is(422);

        var routes = new ArrayList<String>(List.of("/api/hr/contracts/" + contract + "/wage", "/api/hr/people/" + t.adaId + "/looks", "/api/hr/me", "/api/hr/chart", "/api/hr/team", "/api/hr/calendar?from=2025-03-01&to=2025-03-31", "/api/hr/roster?from=2025-03-01&to=2025-03-07",
                "/api/hr/people/" + t.adaId + "/time?from=2025-03-01&to=2025-03-07", "/api/hr/people/" + t.adaId + "/balances", "/api/records/openapi.json", "/api/notifications", "/api/reports", "/api/reports/hr.hours?from=2025-03-01&to=2025-03-07", "/api/reports/hr.balances", "/api/reports/hr.ending", "/api/reports/hr.claims_owed"));
        for (var kind : List.of("BANK", "IDENTITY", "PERSONAL")) routes.add("/api/hr/people/" + t.adaId + "/details/" + kind);
        for (var record : List.of("hr.employee/" + t.adaId, "hr.contract/" + contract)) for (var part : List.of("", "/history", "/linked", "/more", "/comments")) routes.add("/api/records/" + record + part);
        var secret = List.of("71234", "SECRET", "998877");
        for (var who : List.of(t.bo, t.mia, t.eve, manager, clerk)) {
            for (var route : routes) assertThat(String.valueOf(who.get(route).body())).as(route).doesNotContain(secret);
            for (var type : List.of(EMPLOYEE, CONTRACT)) {
                assertThat(String.valueOf(who.post("/api/records/" + type + "/find").body())).doesNotContain(secret);
                assertThat(new String(who.download("POST", "/api/records/" + type + "/export?format=csv", Map.of()).body())).doesNotContain(secret);
            }
            for (var word : secret) assertThat(String.valueOf(who.post("/api/search", Map.of("text", word)).body())).doesNotContain("Ada");
            who.get("/api/hr/contracts/" + contract + "/wage").is(403);
            who.get("/api/hr/people/" + t.adaId + "/details/BANK").is(403);
            who.put("/api/hr/contracts/" + contract + "/wage", Map.of("amount", "1")).is(403);
            who.put("/api/hr/people/" + t.adaId + "/details/BANK", Map.of("bank", "Mine")).is(403);
        }
        // The usual roles begin without any of it.
        manager.post("/api/records/hr.employee/find").is(403);
        manager.get("/api/hr/people/" + t.adaId + "/time?from=2025-03-01&to=2025-03-07").is(404);
        clerk.get("/api/records/hr.contract/" + contract).ok();
        assertThatThrownBy(() -> as(clerk, () -> work.of(UUID.fromString(t.adaId), LocalDate.of(2025, 3, 1), LocalDate.of(2025, 3, 31), "Test"))).hasMessageContaining("permission");

        // Not even those who may see them find them in the history, and the database holds no readable copy.
        assertThat(d.owner.get("/api/records/hr.contract/" + contract + "/history").ok().body().toString()).contains("wage changed").doesNotContain(secret);
        assertThat(d.owner.get("/api/records/hr.employee/" + t.adaId + "/history").ok().body().toString()).contains("bank details changed").doesNotContain(secret);
        for (var table : List.of("hr.wage", "hr.private_detail")) assertThat(everything().sql("SELECT string_agg(encode(sealed, 'escape'), ' ') FROM " + table + " WHERE company_id = ?").param(d.owner.companyId()).query(String.class).single()).doesNotContain(secret);
    }

    private <T> T as(Browser who, java.util.function.Supplier<T> call) {
        var me = who.me();
        var permissions = new java.util.HashMap<String, com.modulyard.platform.Scope>();
        everything().sql("SELECT p.permission FROM platform.role_permission p JOIN platform.membership_role x ON x.role_id = p.role_id JOIN platform.membership m ON m.id = x.membership_id WHERE m.user_id = ?::uuid").param(me.get("userId").asString()).query(String.class).list().forEach(p -> permissions.put(p, com.modulyard.platform.Scope.ALL));
        try (var ignored = Actor.enter(new Actor(UUID.fromString(me.get("userId").asString()), who.companyId(), null, permissions.isEmpty(), permissions))) {
            return dailyTransaction.execute(s -> call.get());
        }
    }

    @Test
    void everyLookAtASalaryIsWrittenDown() {
        var t = new Team("Looks");
        var contract = t.d.make(CONTRACT, "employeeId", t.adaId, "wageKind", "MONTHLY");
        t.d.owner.put("/api/hr/contracts/" + contract + "/wage", Map.of("amount", "50000")).ok();
        assertThat(looks(t)).isZero();
        assertThat(Books.number(t.d.owner.get("/api/hr/contracts/" + contract + "/wage").ok().body().get("amount"))).isEqualByComparingTo("50000");
        assertThat(looks(t)).isEqualTo(1);
        t.d.owner.get("/api/hr/people/" + t.adaId + "/details/BANK").ok();
        assertThat(looks(t)).isEqualTo(2);
        as(t.d.owner, () -> work.of(UUID.fromString(t.adaId), LocalDate.of(2025, 3, 1), LocalDate.of(2025, 3, 31), "Pay run March"));
        // One's own page shows one's own wage, and who else looked.
        assertThat(Books.number(t.ada.get("/api/hr/me/wage").ok().body().get(0).get("amount"))).isEqualByComparingTo("50000");
        assertThat(t.ada.get("/api/hr/me/looks").ok().body().toString()).contains("Pay run March").contains("Contract page").contains("BANK");
        assertThat(t.eve.get("/api/hr/me/wage").ok().body().size()).isZero();
        t.ada.put("/api/hr/me/details/PERSONAL", Map.of("emergencyName", "Sister")).ok();
        assertThat(t.ada.get("/api/hr/me/details/PERSONAL").ok().body().get("emergencyName").asString()).isEqualTo("Sister");
        t.ada.put("/api/hr/me/details/BANK", Map.of("bank", "Mine")).is(405);
    }

    private int looks(Team t) { return t.d.count("SELECT count(*) FROM hr.private_view WHERE company_id = ?", t.d.owner.companyId()); }

    @Test
    void aPersonSeesThemselvesAndAManagerTheTeam() {
        var t = new Team("Sight");
        var type = t.d.leaveType("Sick leave");
        t.d.give(t.adaId, type, "5", "2025-01-01");
        var leave = ask(t.ada, type, "2025-03-02", "2025-03-02").ok().body().get("id").asString();
        var kind = t.d.make("hr.claim_kind", "name", "Travel");
        var claim = t.ada.post("/api/hr/me/claims", Map.of("name", "Trip", "lines", List.of(Map.of("date", "2025-03-01", "kindId", kind, "description", "Bus", "amount", "20")))).ok().body().get("id").asString();
        var receipt = t.ada.upload("/api/hr/claims/" + claim + "/receipts", "bus.pdf", HrFill.PDF).ok().body().get("id").asString();
        t.eve.upload("/api/hr/claims/" + claim + "/receipts", "bus.pdf", HrFill.PDF).is(404);
        t.eve.post("/api/hr/claims/" + claim + "/submit").is(404);
        t.eve.put("/api/hr/me/claims/" + claim, Map.of("name", "Mine")).is(404);

        var time = "/api/hr/people/" + t.adaId + "/time?from=2025-03-01&to=2025-03-07";
        for (var path : List.of(time, "/api/hr/people/" + t.adaId + "/balances", "/api/hr/requests/hr.leave_request/" + leave, "/api/hr/requests/hr.claim/" + claim, "/api/hr/claims/" + claim + "/receipts/" + receipt)) {
            t.ada.get(path).ok();
            t.mia.get(path).ok();
            t.bo.get(path).ok();
            assertThat(t.eve.get(path).status()).as(path).isIn(403, 404);
        }
        // Upwards nothing is seen.
        t.ada.get("/api/hr/people/" + t.miaId + "/balances").is(404);

        // Colleagues learn that somebody is away once it is certain, and never why.
        var month = "/api/hr/calendar?from=2025-03-01&to=2025-03-31";
        assertThat(t.eve.get(month).ok().body().toString()).doesNotContain("2025-03-02").doesNotContain("Sick");
        decide(t.mia, LEAVE, leave, true).ok();
        assertThat(t.eve.get(month).ok().body().toString()).contains("2025-03-02").doesNotContain("Sick");
        assertThat(t.mia.get(month).ok().body().toString()).contains("Sick leave");
        // The next one of the same team gets a warning.
        t.d.give(t.eveId, type, "5", "2025-01-01");
        assertThat(t.eve.post("/api/hr/me/leave/preview", Map.of("leaveTypeId", type, "startsOn", "2025-03-02")).ok().body().get("conflicts").get(0).get("names").toString()).contains("Ada Example");
        // A new claim for somebody else goes to one's own name.
        t.eve.post("/api/hr/me/claims", Map.of("name", "Trip", "employeeId", t.adaId, "lines", List.of())).ok();
        assertThat(t.ada.get("/api/hr/me").ok().body().get("requests").size()).isEqualTo(2);
        // Without a team, a person sees the own days and changes none.
        var own = t.eve.get("/api/hr/roster?from=2025-03-01&to=2025-03-07").ok().body().get("people");
        assertThat(own.size()).isEqualTo(1);
        assertThat(own.get(0).get("id").asString()).isEqualTo(t.eveId);
        assertThat(own.get(0).get("mayChange").asBoolean()).isFalse();
        assertThat(t.mia.get("/api/hr/roster?from=2025-03-01&to=2025-03-07").ok().body().get("people").size()).isEqualTo(2);
        t.mia.put("/api/hr/roster", with("employeeId", t.adaId, "day", "2025-03-02")).is(403);
        t.mia.put("/api/hr/roster", with("employeeId", t.adaId, "day", LocalDate.now().plusDays(9).toString(), "shiftId", t.d.day)).ok();
        t.eve.put("/api/hr/roster", with("employeeId", t.adaId, "day", LocalDate.now().plusDays(9).toString())).is(404);
    }

    // ---- jobs and contracts

    @Test
    void jobChangesKeepTheWholeHistoryAndBeginOnTheirDay() throws Exception {
        try (var ignored = Today.pretend(LocalDate.of(2025, 5, 5))) {
            var d = new HrDesk(signUp("Jobs"));
            var clerk = d.make("hr.position", "name", "Clerk");
            var lead = d.make("hr.position", "name", "Lead");
            var bo = d.person("Bo");
            var ada = d.person("Ada", "positionId", clerk, "managerId", bo);
            d.edit(EMPLOYEE, bo, "managerId", ada).is(422);
            d.make(JOB, "employeeId", ada, "kind", "PROMOTION", "startsOn", "2025-06-01", "positionId", lead);
            assertThat(d.text(EMPLOYEE, ada, "positionId")).isEqualTo(clerk);
            try (var later = Today.pretend(LocalDate.of(2025, 6, 1))) {
                d.owner.daily();
                assertThat(d.text(EMPLOYEE, ada, "positionId")).isEqualTo(lead);
                assertThat(d.text(EMPLOYEE, ada, "managerId")).isEqualTo(bo);
                d.edit(EMPLOYEE, ada, "managerId", null).ok();
                var jobs = d.owner.post("/api/records/hr.job/find", Map.of("filters", List.of(Map.of("field", "employeeId", "operator", "is", "value", ada)))).ok().body().get("rows");
                assertThat(jobs.valueStream().map(j -> j.get("values").get("kind").asString()).toList()).containsExactlyInAnyOrder("JOINED", "PROMOTION", "CHANGE");
                assertThat(d.values(EMPLOYEE, ada).get("managerId").isNull()).isTrue();
            }
            try (var later = Today.pretend(LocalDate.of(2025, 6, 9))) {
                d.edit(JOB, d.owner.post("/api/records/hr.job/find", Map.of("filters", List.of(Map.of("field", "kind", "operator", "is", "value", "PROMOTION")))).ok().body().get("rows").get(0).get("id").asString(), "startsOn", "2025-06-02").is(422);
            }
        }
    }

    @Test
    void contractsFollowEachOtherAndPayCanReadThem() {
        var d = new HrDesk(signUp("Contracts"));
        var ada = d.person("Ada");
        var first = d.make(CONTRACT, "employeeId", ada, "startsOn", "2025-01-01", "wageKind", "MONTHLY", "probationEndsOn", "2025-04-01");
        d.owner.put("/api/hr/contracts/" + first + "/wage", Map.of("amount", "30000")).ok();
        d.tryMake(CONTRACT, "employeeId", ada, "startsOn", "2025-02-01", "wageKind", "MONTHLY").is(422);
        d.act(CONTRACT, first, "confirm").ok();
        d.edit(CONTRACT, first, "wageKind", "DAILY").is(422);
        d.owner.post("/api/hr/contracts/" + first + "/new-terms", Map.of("startsOn", "2025-03-16")).is(422);
        d.owner.post("/api/hr/contracts/" + first + "/new-terms", Map.of("startsOn", "2025-03-16", "amount", "35000")).ok();
        d.came(ada, "2025-03-02", "09:00", "17:00");
        d.came(ada, "2025-03-03", "09:30", "19:00");
        var paid = d.leaveType("Holiday");
        var unpaid = d.leaveType("Unpaid", "paid", false, "mayOverdraw", true);
        d.give(ada, paid, "5", "2025-01-01");
        d.make(LEAVE, "employeeId", ada, "leaveTypeId", paid, "startsOn", "2025-03-04", "endsOn", "2025-03-05");
        d.make(LEAVE, "employeeId", ada, "leaveTypeId", unpaid, "startsOn", "2025-03-06", "endsOn", "2025-03-06", "startsMidday", true);
        d.make("hr.holiday", "name", "Free day", "date", "2025-03-26");

        var march = as(d.owner, () -> work.of(UUID.fromString(ada), LocalDate.of(2025, 3, 1), LocalDate.of(2025, 3, 31), "Pay run"));
        assertThat(march.contracts().stream().map(c -> c.startsOn() + " " + c.endsOn() + " " + c.wageKind() + " " + c.amount() + " " + c.currency()).toList()).containsExactly("2025-01-01 2025-03-15 MONTHLY 30000 BDT", "2025-03-16 null MONTHLY 35000 BDT");
        var sums = march.totals();
        // March 2025 has 22 days from Sunday to Thursday, one of them a holiday.
        assertThat(List.of(sums.plannedDays(), sums.workedDays(), sums.workedMinutes(), sums.lateMinutes(), sums.overtimeMinutes(), sums.daysOff(), sums.holidays())).containsExactly(21, 2, 420 + 510, 30, 90, 9, 1);
        assertThat(sums.paidLeave()).isEqualByComparingTo("2");
        assertThat(sums.unpaidLeave()).isEqualByComparingTo("0.5");
        assertThat(sums.absentDays()).isEqualByComparingTo("16.5");
        assertThat(march.leave().stream().map(l -> l.name() + l.paid() + l.days().stripTrailingZeros().toPlainString()).toList()).containsExactly("Holidaytrue2", "Unpaidfalse0.5");
        assertThat(as(d.owner, () -> work.employed(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)))).isEmpty();
        assertThat(as(d.owner, () -> work.employed(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31)))).hasSize(1);
    }

    @Test
    void leavingEndsWhatIsOpenAndComingBackLeavesAGap() {
        var t = new Team("Leaving");
        var d = t.d;
        d.make("hr.checklist", "name", "Last days", "kind", "LEAVING", "lines", List.of(Map.of("task", "Collect keys", "who", "MANAGER", "days", 0), Map.of("task", "Hand over", "who", "EMPLOYEE", "days", -2)));
        var contract = d.make(CONTRACT, "employeeId", t.adaId, "startsOn", "2025-01-01", "wageKind", "MONTHLY");
        var type = d.leaveType("Holiday");
        d.give(t.adaId, type, "5", "2025-01-01");
        var leave = ask(t.ada, type, "2025-04-06", "2025-04-07").ok().body().get("id").asString();
        decide(t.mia, LEAVE, leave, true).ok();
        d.owner.post("/api/hr/people/" + t.adaId + "/leaves", Map.of("on", "2025-03-31", "reason", "Moves away", "checklist", true)).ok();
        assertThat(d.text(EMPLOYEE, t.adaId, "state")).isEqualTo("LEFT");
        assertThat(d.text(CONTRACT, contract, "endsOn")).isEqualTo("2025-03-31");
        assertThat(d.text(LEAVE, leave, "state")).isEqualTo("CANCELLED");
        assertThat(d.left(t.adaId, type)).isEqualByComparingTo("5");
        var steps = t.mia.get("/api/hr/me").ok().body().get("steps");
        assertThat(steps.size()).isEqualTo(1);
        t.eve.put("/api/hr/steps/" + steps.get(0).get("id").asString() + "/done", Map.of("done", true)).is(403);
        t.mia.put("/api/hr/steps/" + steps.get(0).get("id").asString() + "/done", Map.of("done", true)).ok();
        assertThat(t.mia.get("/api/hr/me").ok().body().get("steps").size()).isZero();

        d.owner.post("/api/hr/people/" + t.adaId + "/comes-back", Map.of("on", "2025-04-10")).ok();
        assertThat(d.text(EMPLOYEE, t.adaId, "state")).isEqualTo("ACTIVE");
        assertThat(d.time(t.adaId, "2025-03-30", "2025-04-13").get("days").size()).isEqualTo(6);
        ledgerHolds(d);
    }

    @Test
    void aTransferKeepsTheHistoryAndWhoeverLeavesCannotSignInAnyMore() throws Exception {
        var t = new Team("Moved and gone");
        var d = t.d;
        var today = LocalDate.now(java.time.ZoneId.of(d.owner.me().get("company").get("timeZone").asString()));
        var branch = Fill.add(d.owner, "organisation.branch", Map.of("name", "North"));
        var type = d.leaveType("Holiday");
        d.give(t.adaId, type, "5", "2025-01-01");
        var day = today.plusDays(20);
        while (day.getDayOfWeek() == java.time.DayOfWeek.FRIDAY || day.getDayOfWeek() == java.time.DayOfWeek.SATURDAY) day = day.plusDays(1);
        var leave = ask(t.ada, type, day.toString(), day.toString()).ok().body().get("id").asString();
        assertThat(decide(t.eve, LEAVE, leave, true).status()).isBetween(400, 499);
        d.make(JOB, "employeeId", t.adaId, "kind", "TRANSFER", "startsOn", today.toString(), "branchId", branch, "managerId", t.eveId);
        assertThat(d.text(EMPLOYEE, t.adaId, "branchId")).isEqualTo(branch);
        // The new manager decides from now on.
        decide(t.eve, LEAVE, leave, true).ok();

        t.ada.get("/api/hr/me").ok();
        d.owner.post("/api/hr/people/" + t.adaId + "/leaves", Map.of("on", today.toString(), "checklist", false, "endSignIn", true)).ok();
        d.owner.daily();
        // The last day is a working day.
        t.ada.get("/api/hr/me").ok();
        assertThat(d.text(LEAVE, leave, "state")).isEqualTo("CANCELLED");
        d.owner.post("/api/hr/people/" + t.adaId + "/leaves", Map.of("on", today.minusDays(1).toString(), "checklist", false, "endSignIn", true)).ok();
        assertThat(t.ada.get("/api/hr/me").status()).isBetween(401, 404);
        assertThat(d.owner.member(t.ada.email).get("active").asBoolean()).isFalse();

        // HR alone never shuts out an owner.
        var me = d.person("Owner", d.owner);
        d.owner.post("/api/hr/people/" + me + "/leaves", Map.of("on", today.minusDays(1).toString(), "checklist", false, "endSignIn", true)).ok();
        d.owner.get("/api/hr/me").ok();
        assertThat(d.owner.member(d.owner.email).get("active").asBoolean()).isTrue();
    }

    @Test
    void datesThatComeNearAreToldOnce() throws Exception {
        try (var ignored = Today.pretend(LocalDate.of(2025, 6, 1))) {
            var t = new Team("Reminders");
            t.d.make("hr.document", "name", "Work permit", "employeeId", t.adaId, "kind", "PERMIT", "expiresOn", "2025-06-20", "remindDays", 14);
            t.d.make(CONTRACT, "employeeId", t.adaId, "kind", "FIXED", "startsOn", "2025-01-01", "endsOn", "2025-06-25", "wageKind", "MONTHLY");
            t.d.owner.daily();
            assertThat(t.d.owner.get("/api/notifications").ok().body().toString()).contains("The contract of Ada Example ends on").doesNotContain("Work permit");
            try (var later = Today.pretend(LocalDate.of(2025, 6, 6))) {
                t.d.owner.daily();
                t.d.owner.daily();
            }
            assertThat(t.d.owner.get("/api/notifications").ok().body().toString().split("Work permit of Ada Example expires", -1)).hasSize(2);
            assertThat(t.ada.get("/api/notifications").ok().body().toString()).contains("Work permit").doesNotContain("contract");
            assertThat(t.mia.get("/api/notifications").ok().body().toString()).doesNotContain("Work permit");
        }
    }

    // ---- expenses

    @Test
    void claimsKeepTheirLimitsAndArePaidBackOnce() throws Exception {
        var t = new Team("Claims");
        var d = t.d;
        var travel = d.make("hr.claim_kind", "name", "Travel", "limitEach", 500, "limitMonth", 800, "receiptAbove", 100);
        var big = claim(t, travel, "2025-03-02", "501");
        t.ada.post("/api/hr/claims/" + big + "/submit").is(422);
        var one = claim(t, travel, "2025-03-02", "400");
        t.ada.post("/api/hr/claims/" + one + "/submit").is(422);
        t.ada.upload("/api/hr/claims/" + one + "/receipts", "bus.exe", "MZ program".getBytes()).is(422);
        t.ada.upload("/api/hr/claims/" + one + "/receipts", "bus.pdf", HrFill.PDF).ok();
        // Both fit alone, and not together.
        var ids = List.of(one, claim(t, travel, "2025-03-05", "450"));
        t.ada.upload("/api/hr/claims/" + ids.get(1) + "/receipts", "taxi.pdf", HrFill.PDF).ok();
        assertThat(atOnce(ids.stream().<Callable<Answer>>map(id -> () -> t.ada.post("/api/hr/claims/" + id + "/submit")).toList())).isEqualTo(1);
        var sent = ids.stream().filter(id -> d.text(CLAIM, id, "state").equals("WAITING")).findFirst().orElseThrow();
        t.ada.put("/api/hr/me/claims/" + sent, Map.of("name", "Other")).is(422);
        d.owner.post("/api/hr/claims/repaid", Map.of("claims", List.of(sent), "on", "2025-03-10", "how", "BANK")).is(409);

        decide(t.mia, CLAIM, sent, true).ok();
        assertThat(d.text(CLAIM, sent, "state")).isEqualTo("APPROVED");
        var owed = as(d.owner, () -> work.of(UUID.fromString(t.adaId), LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31), "Test")).claims();
        assertThat(owed).isEmpty();
        var today = LocalDate.now().plusDays(1);
        assertThat(as(d.owner, () -> work.of(UUID.fromString(t.adaId), today.minusDays(9), today, "Test")).claims()).hasSize(1);
        t.mia.post("/api/hr/claims/repaid", Map.of("claims", List.of(sent), "on", "2025-03-10", "how", "BANK")).is(403);
        var pays = new ArrayList<Callable<Answer>>();
        for (int i = 0; i < 5; i++) pays.add(() -> d.owner.post("/api/hr/claims/repaid", Map.of("claims", List.of(sent), "on", "2025-03-10", "how", "BANK", "reference", "TX 1")));
        assertThat(atOnce(pays)).isEqualTo(1);
        assertThat(heard.events.stream().filter(e -> e instanceof ClaimRepaid r && r.claimId().toString().equals(sent)).count()).isEqualTo(1);
        assertThat(heard.events.stream().filter(e -> e instanceof ClaimApproved a && a.claimId().toString().equals(sent)).count()).isEqualTo(1);
        assertThat(t.ada.get("/api/notifications").ok().body().toString()).contains("Paid back");
        assertThat(as(d.owner, () -> work.of(UUID.fromString(t.adaId), today.minusDays(9), today, "Test")).claims()).isEmpty();
    }

    private String claim(Team t, String kind, String date, String amount) {
        return t.ada.post("/api/hr/me/claims", Map.of("name", "Trip", "lines", List.of(Map.of("date", date, "kindId", kind, "description", "Bus", "amount", amount)))).ok().body().get("id").asString();
    }

    // ---- settings

    @Test
    void theBangladeshStartFollowsTheLabourAct() {
        var owner = signUp("Start");
        Map<String, Object> wish = Map.of("startsOn", "2026-05-01", "shiftStarts", "09:00", "factory", true, "dayOff", "FRIDAY");
        owner.post("/api/hr/start/bangladesh", with("startsOn", "2025-01-01", "shiftStarts", "09:00", "factory", true, "dayOff", "FRIDAY")).is(422);
        owner.post("/api/hr/start/bangladesh", with("startsOn", "2026-05-01", "shiftStarts", "09:00", "factory", false, "dayOff", "FRIDAY")).is(422);
        owner.post("/api/hr/start/bangladesh", wish).ok();
        owner.post("/api/hr/start/bangladesh", wish).is(409);
        var ada = Fill.add(owner, EMPLOYEE, Map.of("name", "Ada", "joinedOn", "2026-05-01"));
        var balances = new java.util.HashMap<String, String>();
        for (var b : owner.get("/api/hr/people/" + ada + "/balances?on=2026-05-01").ok().body()) balances.put(b.get("name").asString(), b.get("balance").asString());
        assertThat(balances).containsEntry("Casual leave", "10").containsEntry("Sick leave", "14").containsEntry("Annual leave", "0").containsEntry("Maternity leave", "0");
        // 2026-05-02 is a Saturday. Six days of eight hours are 48 hours a week.
        assertThat(owner.get("/api/hr/people/" + ada + "/time?from=2026-05-02&to=2026-05-08").ok().body().get("totals").get("plannedMinutes").asInt()).isEqualTo(48 * 60);
        var staff = addMember(owner, "Staff");
        staff.post("/api/hr/start/bangladesh", wish).is(403);
        staff.put("/api/hr/settings", Map.of("leaveYearMonth", 1, "awayLimit", 2, "ownOk", true)).is(403);
        owner.put("/api/hr/settings", Map.of("leaveYearMonth", 7, "awayLimit", 2, "ownOk", true)).is(422);
    }

    @Test
    void nobodyApprovesTheirOwnUnlessTheCompanyAllowsItAndNobodyIsAbove() {
        var d = new HrDesk(signUp("Own"));
        var me = d.person("Owner", d.owner);
        var type = d.leaveType("Holiday");
        d.give(me, type, "5", "2025-01-01");
        var id = ask(d.owner, type, "2025-03-02", "2025-03-02").ok().body().get("id").asString();
        decide(d.owner, LEAVE, id, true).is(403);
        d.owner.put("/api/hr/settings", Map.of("leaveYearMonth", 1, "awayLimit", 2, "ownOk", true)).ok();
        decide(d.owner, LEAVE, id, true).ok();
        assertThat(d.left(me, type)).isEqualByComparingTo("4");
    }

    @Test
    void aPositionShowsWhichSkillsAreMissingAndProofRunsOut() throws Exception {
        var owner = signUp("Skills");
        var d = new HrDesk(owner);
        var today = com.modulyard.platform.Today.in(java.time.ZoneId.of("Asia/Dhaka"));
        String aid = d.make("hr.skill", "name", "First aid", "months", 12), lift = d.make("hr.skill", "name", "Forklift");
        var keeper = d.make("hr.position", "name", "Store keeper", "skills", List.of(Map.of("skillId", aid, "level", 2), Map.of("skillId", lift, "level", 3)));
        d.tryMake("hr.position", "name", "Odd", "skills", List.of(Map.of("skillId", aid, "level", 9))).is(422);
        var ada = d.person("Ada", "positionId", keeper);
        d.person("Ben");
        assertThat(gaps(owner)).isEqualTo(2);
        var held = d.make("hr.skill_held", "employeeId", ada, "skillId", aid, "level", 2, "checkedOn", today.minusMonths(11).toString());
        assertThat(d.text("hr.skill_held", held, "expiresOn")).isEqualTo(today.minusMonths(11).plusMonths(12).toString());
        d.tryMake("hr.skill_held", "employeeId", ada, "skillId", aid, "level", 5).is(422);
        d.make("hr.skill_held", "employeeId", ada, "skillId", lift, "level", 2);
        assertThat(gaps(owner)).isEqualTo(1);
        d.edit("hr.skill_held", held, "expiresOn", today.minusDays(1).toString()).ok();
        assertThat(gaps(owner)).isEqualTo(2);
        owner.daily();
        owner.daily();
        assertThat(everything().sql("SELECT count(*) FROM platform.notification WHERE company_id = ? AND text LIKE 'First aid, Ada ran out%'").param(owner.companyId()).query(Integer.class).single()).isEqualTo(1);
        // Checked again: it holds a year from that day.
        d.edit("hr.skill_held", held, "checkedOn", today.toString()).ok();
        assertThat(d.text("hr.skill_held", held, "expiresOn")).isEqualTo(today.plusMonths(12).toString());
        assertThat(gaps(owner)).isEqualTo(1);
        addMember(owner, "Staff").get("/api/records/hr.skill_held/" + held).is(403);
    }

    private static int gaps(Browser owner) { return owner.get("/api/reports/hr.skill_gaps").ok().body().get("result").get("rows").size(); }

    @Test
    void whoComesInTheNightBeforeTheirFirstShiftIsAtWork() {
        var d = new HrDesk(signUp("First night"));
        // Tuesday is the first day. At one in the morning Monday's shift is nearer, but on Monday they did not work here.
        var person = d.person("Nia", "joinedOn", "2025-03-04");
        var code = d.text(EMPLOYEE, person, "code");
        var answer = d.owner.post("/api/m/hr/punches", Map.of("device", "Door", "punches", List.of(Map.of("person", code, "at", "2025-03-04T01:00:00", "direction", "IN", "id", "n1")))).ok().body().toString();
        assertThat(answer).contains("saved");
        assertThat(d.owner.post("/api/m/hr/punches", Map.of("device", "Door", "punches", List.of(Map.of("person", code, "at", "2025-03-03T09:00:00", "direction", "IN", "id", "n2")))).ok().body().toString()).contains("did not work here");
    }

    @Test
    void raisesArePlannedAndBecomeContractsTogether() {
        var owner = signUp("Pay plans");
        var d = new HrDesk(owner);
        var clerk = d.make("hr.position", "name", "Clerk");
        var ada = d.person("Ada Plan", "positionId", clerk);
        var me = d.person("The Owner", owner);
        d.make("hr.pay_band", "name", "Clerks", "lowest", 20000, "highest", 30000, "positions", List.of(Map.of("positionId", clerk)));
        assertThat(d.tryMake("hr.pay_band", "name", "Again", "lowest", 1, "highest", 2, "positions", List.of(Map.of("positionId", clerk))).status()).isEqualTo(422);
        everything().sql("UPDATE hr.contract SET archived_at = now() WHERE company_id = ?").param(owner.companyId()).update();
        var first = d.make("hr.contract", "employeeId", ada, "kind", "PERMANENT", "wageKind", "MONTHLY");
        owner.put("/api/hr/contracts/" + first + "/wage", Map.of("amount", "25000")).ok();
        var own = d.make("hr.contract", "employeeId", me, "kind", "PERMANENT", "wageKind", "MONTHLY");
        owner.put("/api/hr/contracts/" + own + "/wage", Map.of("amount", "90000")).ok();
        var from = java.time.LocalDate.now().plusMonths(1).withDayOfMonth(1);
        var plan = d.make("hr.pay_plan", "name", "Spring", "startsOn", from.toString(), "budget", 2000);
        var path = "/api/hr/pay-plans/" + plan;
        d.act("hr.pay_plan", plan, "carryOut").is(409);
        owner.put(path + "/contracts/" + own, Map.of("amount", "99000")).is(403);
        owner.put(path + "/contracts/" + first, Map.of("amount", "25000")).is(422);
        owner.put(path + "/contracts/" + first, Map.of("amount", "28000", "why", "Good year")).ok();
        var look = owner.get(path).ok().body();
        assertThat(Books.number(look.get("used"))).isEqualByComparingTo("3000");
        assertThat(look.get("people").get(0).get("band").asString()).isEqualTo("Clerks");
        assertThat(everything().sql("SELECT encode(sealed, 'escape') FROM hr.pay_proposal WHERE plan_id = ?::uuid").param(plan).query(String.class).single()).doesNotContain("28000");
        d.act("hr.pay_plan", plan, "carryOut").is(409);
        owner.put(path + "/contracts/" + first, Map.of("amount", "27000")).ok();
        d.act("hr.pay_plan", plan, "carryOut").ok();
        var next = everything().sql("SELECT id::text FROM hr.contract WHERE employee_id = ?::uuid AND starts_on = ? AND archived_at IS NULL").params(ada, from).query(String.class).single();
        assertThat(Books.number(owner.get("/api/hr/contracts/" + next + "/wage").ok().body().get("amount"))).isEqualByComparingTo("27000");
        assertThat(owner.get(path).ok().body().get("people").size()).isZero();
        var staff = addMember(owner, "Manager");
        staff.get(path).is(403);
    }
}
