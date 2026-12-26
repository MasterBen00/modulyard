package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Invented people with contracts, some weeks of attendance, leave and expenses. */
@Component
class SampleHr implements SampleData.Part {

    /** @param boss place in the list, or -1 */
    private record Someone(String name, String position, String department, int boss, String wage) {}

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final BangladeshStart bangladesh;
    private final PrivateDetails details;
    private final Claims claims;
    private final Earning earning;
    private final Planning planning;
    private final People people;

    SampleHr(Records records, DSLContext db, Company.Current companies, BangladeshStart bangladesh, PrivateDetails details, Claims claims, Earning earning, Planning planning, People people) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.bangladesh = bangladesh;
        this.details = details;
        this.claims = claims;
        this.earning = earning;
        this.planning = planning;
        this.people = people;
    }

    @Override public int order() { return 95; }

    private UUID make(String type, Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) if (pairs[i + 1] != null) values.put((String) pairs[i], pairs[i + 1]);
        return records.create(type, values);
    }

    private UUID named(String type, String table, String name) {
        var there = db.fetchOne("SELECT id FROM " + table + " WHERE name = ? ORDER BY id LIMIT 1", name);
        return there != null ? there.get(0, UUID.class) : make(type, "name", name);
    }

    private UUID id(String table, String name) { return db.fetchSingle("SELECT id FROM " + table + " WHERE name = ? ORDER BY id LIMIT 1", name).get(0, UUID.class); }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM hr.employee LIMIT 1") != null) return;
        boolean harbour = company.startsWith("Harbour");
        var today = companies.get().today();
        var start = today.minusDays(60);
        var staff = harbour ? List.of(new Someone("Sam Owner", "Managing director", "Office", -1, "180000"), new Someone("Nadia Rahman", "Operations manager", "Warehouse", 0, "85000"), new Someone("Kamal Hossain", "Sales manager", "Sales", 0, "82000"),
                new Someone("Rafiq Islam", "Storekeeper", "Warehouse", 1, "32000"), new Someone("Sumi Akter", "Packer", "Warehouse", 1, "24000"), new Someone("Jamal Uddin", "Night guard", "Warehouse", 1, "22000"), new Someone("Tania Sultana", "Sales officer", "Sales", 2, "38000"), new Someone("Imran Khan", "Sales officer", "Sales", 2, "36000"))
                : List.of(new Someone("Sam Owner", "Director", "Office", -1, "6200"), new Someone("Priya Shah", "Studio lead", "Studio", 0, "4300"), new Someone("Tom Ellis", "Designer", "Studio", 1, "3100"), new Someone("Grace Okafor", "Developer", "Studio", 1, "3600"), new Someone("Leo Martin", "Office assistant", "Office", 0, "2300"));
        if (harbour) {
            var since = LocalDate.of(2026, 4, 10);
            bangladesh.start(new BangladeshStart.Wish(start.isBefore(since) ? since : start, "09:00", false, DayOfWeek.FRIDAY, DayOfWeek.THURSDAY));
        } else office(start);

        var ids = new ArrayList<UUID>();
        for (int i = 0; i < staff.size(); i++) {
            var one = staff.get(i);
            var first = today.minusMonths(20 + i * 5L);
            var id = make(EMPLOYEE, "name", one.name(), "positionId", named(POSITION, "hr.position", one.position()), "departmentId", named("organisation.department", "platform.department", one.department()), "managerId", one.boss() < 0 ? null : ids.get(one.boss()),
                    "userId", i == 0 ? Actor.current().userId() : null, "joinedOn", first, "workEmail", one.name().toLowerCase(java.util.Locale.ROOT).replace(' ', '.') + "@example.test");
            ids.add(id);
            boolean last = i == staff.size() - 1;
            var contract = make(CONTRACT, "employeeId", id, "kind", last ? "FIXED" : "PERMANENT", "startsOn", first, "endsOn", last ? today.plusDays(25) : null, "wageKind", "MONTHLY");
            details.setWage(contract, new BigDecimal(one.wage()));
            make(LEAVE_ENTRY, "employeeId", id, "leaveTypeId", id("hr.leave_type", harbour ? "Annual leave" : "Holiday"), "days", new BigDecimal(6 + i), "name", "Opening balance");
        }
        var second = ids.get(1);
        details.save(second, "PERSONAL", Map.of("address", "12 Example Road", "emergencyName", "A relative", "emergencyRelation", "Sister", "emergencyPhone", "+880 1700 000000"), false);
        details.save(second, "BANK", Map.of("bank", "Example Bank", "accountName", staff.get(1).name(), "accountNumber", "0000 0000 0001"), false);
        make(DOCUMENT, "name", "First aid certificate", "employeeId", second, "kind", "CERTIFICATE", "expiresOn", today.plusDays(20));
        make(DOCUMENT, "name", "Driving licence", "employeeId", ids.get(2), "kind", "PERMIT", "expiresOn", today.plusMonths(7));

        if (harbour) {
            var night = make(SHIFT, "name", "Night", "starts", "22:00", "ends", "07:00", "breakMinutes", 60, "graceMinutes", 10);
            var days = List.of("SUNDAY", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "SATURDAY").stream().map(d -> Map.<String, Object>of("weekday", d, "shiftId", night)).toList();
            make(WEEK_RULE, "weekId", make(WEEK, "name", "Nights", "days", days), "startsOn", start, "employeeId", ids.get(5));
        }
        make(HOLIDAY, "name", "Company day", "date", today.plusDays(12));
        attendance(ids, today);

        make(CHECKLIST, "name", "First days", "kind", "JOINING", "lines", List.of(Map.of("task", "Prepare a desk and a login", "who", "HR", "days", -3), Map.of("task", "Show the workplace", "who", "MANAGER", "days", 0), Map.of("task", "Fill in address and emergency contact", "who", "EMPLOYEE", "days", 7)));
        make(CHECKLIST, "name", "Last days", "kind", "LEAVING", "lines", List.of(Map.of("task", "Collect keys and devices", "who", "MANAGER", "days", 0), Map.of("task", "Close the login", "who", "HR", "days", 0)));

        var travel = make(CLAIM_KIND, "name", "Travel", "limitMonth", new BigDecimal(harbour ? "20000" : "600"), "receiptAbove", new BigDecimal(harbour ? "2000" : "50"));
        var food = make(CLAIM_KIND, "name", "Food with customers", "limitEach", new BigDecimal(harbour ? "5000" : "150"));
        claims.submit(make(CLAIM, "name", "Visit to a customer", "employeeId", ids.get(2), "lines", List.of(line(today.minusDays(6), travel, "Bus and rickshaw", harbour ? "850" : "32"), line(today.minusDays(6), food, "Lunch", harbour ? "1200" : "44"))));
        var paid = make(CLAIM, "name", "Tape and labels", "employeeId", ids.get(3), "lines", List.of(line(today.minusDays(18), travel, "Trip to the shop", harbour ? "400" : "18")));
        claims.submit(paid);
        claims.repaid(List.of(paid), today, "CASH", null);
        make(CLAIM, "name", "Phone calls", "employeeId", ids.get(0), "lines", List.of(line(today.minusDays(2), food, "Coffee with a customer", harbour ? "300" : "9")));

        var leave = id("hr.leave_type", harbour ? "Casual leave" : "Holiday");
        make(LEAVE_REQUEST, "employeeId", ids.get(2), "leaveTypeId", leave, "startsOn", working(ids.get(2), today.plusDays(5)), "note", "Family visit");
        waiting(ids.get(1), leave, working(ids.get(1), today.plusDays(8)));
        waiting(ids.get(4), leave, working(ids.get(4), today.plusDays(8)));
    }

    private void office(LocalDate start) {
        var shift = make(SHIFT, "name", "Office", "starts", "09:00", "ends", "17:30", "breakMinutes", 60, "graceMinutes", 10, "overtimeAfter", 30);
        var days = List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY").stream().map(d -> Map.<String, Object>of("weekday", d, "shiftId", shift)).toList();
        make(WEEK_RULE, "weekId", make(WEEK, "name", "Monday to Friday", "days", days), "startsOn", start);
        var holiday = make(LEAVE_TYPE, "name", "Holiday", "paid", true, "counts", "WORK_DAYS", "halfDays", true, "note", "Invented for this sample company. Fill in what your contracts and the law say.");
        make(LEAVE_RULE, "leaveTypeId", holiday, "startsOn", start, "how", "MONTHLY", "daysAYear", new BigDecimal(24), "carryOver", new BigDecimal(5), "carryMonths", 3);
        make(LEAVE_TYPE, "name", "Unpaid leave", "paid", false, "counts", "WORK_DAYS", "halfDays", true, "mayOverdraw", true);
    }

    private static Map<String, Object> line(LocalDate date, UUID kind, String what, String amount) { return Map.of("date", date, "kindId", kind, "description", what, "amount", new BigDecimal(amount)); }

    private LocalDate working(UUID employee, LocalDate from) {
        var book = planning.book(List.of(employee), from, from.plusDays(14));
        return from.datesUntil(from.plusDays(14)).filter(d -> book.day(employee, d).shift() != null).findFirst().orElseThrow();
    }

    /** Asked for and not answered. Making it the usual way would answer it, as the sample's owner may. */
    private void waiting(UUID employee, UUID type, LocalDate day) {
        var person = people.get(employee);
        var company = Actor.current().requireCompany();
        var name = person.name() + ", " + db.fetchSingle("SELECT name FROM hr.leave_type WHERE id = ?::uuid", type).get(0) + ", " + companies.get().date(day);
        var id = db.fetchSingle("INSERT INTO hr.leave_request (company_id, name, employee_id, leave_type_id, starts_on, ends_on, days, rules_ok, owner_id) VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::date, ?::date, 1, true, ?::uuid) RETURNING id", company, name, employee, type, day, day, person.userId()).get(0, UUID.class);
        db.execute("INSERT INTO hr.leave_day (company_id, request_id, day, part) VALUES (?::uuid, ?::uuid, ?::date, 'FULL')", company, id, day);
    }

    /** Three weeks. Somebody comes late now and then, and one leaving is missing. */
    private void attendance(List<UUID> ids, LocalDate today) {
        var book = planning.book(ids, today.minusDays(21), today);
        for (int i = 0; i < ids.size(); i++) {
            for (var day = today.minusDays(21); day.isBefore(today); day = day.plusDays(1)) {
                var shift = book.day(ids.get(i), day).shift();
                int turn = (day.getDayOfYear() * 7 + i * 3) % 11;
                if (shift == null || turn == 5 && i > 3) continue;
                var from = shift.starts().plusMinutes(turn == 3 ? 25 : turn - 6);
                var to = shift.ends().plusMinutes(turn == 8 ? 75 : turn);
                make(ATTENDANCE, "employeeId", ids.get(i), "day", day, "fromTime", from.toString(), "toTime", i == 3 && day.equals(today.minusDays(4)) ? null : to.toString());
            }
        }
    }
}
