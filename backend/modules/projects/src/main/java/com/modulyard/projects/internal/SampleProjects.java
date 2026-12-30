package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Two projects under way: one billed by time, one by milestone, with hours, a cost and an invoice. */
@Component
class SampleProjects implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final ProjectBilling billing;

    SampleProjects(Records records, DSLContext db, Company.Current companies, ProjectBilling billing) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.billing = billing;
    }

    @Override public int order() { return 70; }

    private UUID find(String table, String column, String value) {
        return db.fetchSingle("SELECT id FROM " + table + " WHERE " + column + " = ? LIMIT 1", value).get(0, UUID.class);
    }

    private UUID task(UUID project, String name, String state, LocalDate starts, LocalDate due, Object hours, Object... more) {
        var values = new HashMap<String, Object>(Map.of("projectId", project, "name", name, "state", state, "startsOn", starts, "dueOn", due, "people", List.of(Map.of("userId", Actor.current().userId()))));
        values.put("plannedHours", hours);
        for (int i = 0; i < more.length; i += 2) values.put((String) more[i], more[i + 1]);
        return records.create(TASK, values);
    }

    private static List<Map<String, Object>> after(UUID... tasks) { return java.util.Arrays.stream(tasks).map(t -> Map.<String, Object>of("taskId", t)).toList(); }

    private void time(UUID project, UUID task, LocalDate day, Object hours, String note, String... actions) {
        var id = records.create(TIME, new HashMap<>(Map.of("projectId", project, "taskId", task, "date", day, "hours", hours, "note", note)));
        for (var action : actions) records.act(TIME, id, action);
    }

    /** The working day this many working days before today. */
    private static LocalDate back(LocalDate today, int days) {
        var day = today;
        while (days > 0) if (List.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY).contains((day = day.minusDays(1)).getDayOfWeek())) continue; else days--;
        return day;
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM projects.project LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        var me = Actor.current().userId();
        var today = companies.get().today();
        int size = wholesale ? 25 : 1;
        db.execute("INSERT INTO projects.settings (company_id, rate, cost_rate) VALUES (?::uuid, ?, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), 60 * size, 30 * size);
        var lead = records.create(ROLE, Map.of("name", wholesale ? "Site lead" : "Designer"));
        records.create(ROLE, Map.of("name", wholesale ? "Helper" : "Developer"));
        records.create(RATE, Map.of("roleId", lead, "rate", 65 * size, "costRate", 32 * size));
        var template = records.create(TEMPLATE, Map.of("name", wholesale ? "Shop fitting" : "Small website", "billing", "TIME", "budgetHours", 60, "lines", List.of(
                Map.of("name", wholesale ? "Measure the shop" : "Agree what is needed", "days", 2, "plannedHours", 6), Map.of("name", wholesale ? "Draw the plan" : "Design", "startDay", 2, "days", 5, "plannedHours", 20, "waitsFor", 1),
                Map.of("name", wholesale ? "Build shelves" : "Build pages", "startDay", 7, "days", 7, "plannedHours", 28, "waitsFor", 2), Map.of("name", wholesale ? "Hand over" : "Go live", "startDay", 14, "days", 1, "plannedHours", 6, "waitsFor", 3, "milestone", true))));

        var starts = back(today, 12);
        var first = records.create(PROJECT, Map.of("name", wholesale ? "Karim Traders shop fitting" : "Cafe website", "contactId", find("contacts.contact", "name", wholesale ? "Karim Traders" : "Oak and Ash Cafe"), "billing", "TIME", "startsOn", starts, "endsOn", today.plusDays(16),
                "budget", 2400 * size, "budgetHours", 60, "members", List.of(Map.of("userId", me, "roleId", lead)), "description", wholesale ? "New shelves and lights for the front shop." : "A new site with the menu, opening hours and table bookings."));
        var a = task(first, wholesale ? "Measure the shop" : "Agree what is needed", "DOING", starts, back(today, 10), 6);
        var b = task(first, wholesale ? "Draw the plan" : "Design", "DOING", back(today, 9), back(today, 4), 18, "waits", after(a), "priority", "HIGH");
        var c = task(first, wholesale ? "Build shelves" : "Build pages", "DOING", back(today, 3), today.plusDays(9), 26, "waits", after(b), "labels", List.of(wholesale ? "workshop" : "website"),
                "checklist", List.of(Map.of("text", wholesale ? "Order wood" : "Home page", "done", true), Map.of("text", wholesale ? "Cut and paint" : "Menu page"), Map.of("text", wholesale ? "Fix to the wall" : "Bookings")));
        task(first, wholesale ? "Take photos of the old shelves" : "Collect photos", "TODO", back(today, 5), back(today, 1), 3, "partOfId", c, "priority", "LOW");
        task(first, wholesale ? "Hand over" : "Go live", "TODO", today.plusDays(14), today.plusDays(16), 4, "waits", after(c), "milestone", true);
        time(first, a, starts, 3.5, wholesale ? "Measured both rooms" : "First talk with the owner", "send", "approve");
        time(first, a, back(today, 11), 2, wholesale ? "Agreed the wishes" : "Wrote down the pages", "send", "approve");
        time(first, b, back(today, 8), 6, "First version", "send", "approve");
        time(first, b, back(today, 7), 5.25, "Changes after feedback", "send", "approve");
        finish(a);
        finish(b);
        billing.bill(first, new ProjectBilling.Ask(back(today, 11), "TASK", null, null, null, false));
        time(first, c, back(today, 2), 4, wholesale ? "Cut the wood" : "Home page", "send", "approve");
        time(first, c, back(today, 1), 6.5, wholesale ? "Painted" : "Menu page", "send");
        time(first, c, today, 1.5, wholesale ? "Second coat" : "Started bookings");
        var label = db.fetchSingle("SELECT cost_centre_id FROM projects.project WHERE id = ?::uuid", first).get(0, UUID.class);
        records.act(Accounting.CASH_ENTRY, records.create(Accounting.CASH_ENTRY, Map.of("direction", "SPENT", "date", back(today, 6), "bankId", find("accounting.account", "code", "1000"), "accountId", find("accounting.account", "code", "6000"),
                "description", wholesale ? "Paint and screws" : "Stock photos", "amount", 85 * size, "costCentreId", label)), "post");

        var second = records.create(PROJECT, Map.of("name", wholesale ? "Meghna Stores cold room" : "Gym brand refresh", "contactId", find("contacts.contact", "name", wholesale ? "Meghna Stores" : "Northside Gym"), "billing", "MILESTONE", "startsOn", today.minusDays(5), "endsOn", today.plusDays(40), "budget", 1800 * size));
        var plan = task(second, wholesale ? "Plan agreed" : "Logo agreed", "DONE", today.minusDays(5), today.minusDays(1), 12, "milestone", true, "amount", 900 * size);
        task(second, wholesale ? "Cold room running" : "Signs and posters ready", "TODO", today, today.plusDays(35), 30, "milestone", true, "amount", 2100 * size, "waits", after(plan));
        task(second, "Weekly call with the client", "TODO", today.plusDays(2), today.plusDays(2), 0.5, "repeats", "WEEKLY", "notBillable", true);
        var now = records.create(SPRINT, Map.of("name", "Sprint 1", "projectId", second, "goal", wholesale ? "The room is cold" : "The first signs are up", "startsOn", today.minusDays(6), "endsOn", today.plusDays(7)));
        records.create(SPRINT, Map.of("name", "Sprint 2", "projectId", second, "startsOn", today.plusDays(8)));
        int points = 2;
        for (var name : wholesale ? List.of("Order the cooler", "Seal the walls", "Lay the cables", "Test the door") : List.of("Pick the colours", "Draw the front sign", "Order the posters", "Hang the first sign")) {
            var id = task(second, name, "TODO", today.minusDays(6), today.plusDays(points), 6, "points", points++, "sprintId", now);
            if (points == 4) finish(id);
        }
        records.act(SPRINT, now, "start");
        records.create(BOOKING, Map.of("userId", me, "projectId", first, "startsOn", today.minusDays(3), "endsOn", today.plusDays(18), "hours", 16));
        records.create(BOOKING, Map.of("userId", me, "projectId", second, "startsOn", today.plusDays(4), "endsOn", today.plusDays(32), "hours", 20));
        records.create(PROJECT, Map.of("name", wholesale ? "River branch opening" : "Portfolio site", "billing", "NONE", "state", "PLANNED", "startsOn", today.plusDays(20), "templateId", template));
    }

    private void finish(UUID task) { records.change(TASK, task, records.get(TASK, task).version(), Map.of("state", "DONE")); }
}
