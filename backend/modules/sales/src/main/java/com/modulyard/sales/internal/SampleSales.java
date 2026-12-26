package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** This month's quotes and orders of the sample businesses. */
@Component
class SampleSales implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;

    SampleSales(Records records, DSLContext db, Company.Current companies) {
        this.records = records;
        this.db = db;
        this.companies = companies;
    }

    @Override public int order() { return 60; }

    private UUID find(String table, String column, String value) {
        return db.fetchSingle("SELECT id FROM " + table + " WHERE " + column + " = ? LIMIT 1", value).get(0, UUID.class);
    }

    private UUID run(String type, Map<String, Object> values, String... actions) {
        var id = records.create(type, values);
        for (var action : actions) records.act(type, id, action);
        return id;
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM sales.team LIMIT 1") != null || db.fetchOne("SELECT 1 FROM sales.sales_order LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        var today = companies.get().today();
        var me = Actor.current().userId();
        var buyer = find("contacts.contact", "name", wholesale ? "Karim Traders" : "Oak and Ash Cafe");
        var other = find("contacts.contact", "name", wholesale ? "Meghna Stores" : "Northside Gym");
        var first = find("catalogue.item", "code", wholesale ? "BIS-100" : "DESIGN");
        var second = find("catalogue.item", "code", wholesale ? "JUI-250" : "POSTER-A2");
        records.create(AREA, Map.of("name", wholesale ? "Chattogram" : "Leeds", "tag", "Regular"));
        var team = records.create(TEAM, Map.of("name", wholesale ? "Shops" : "Studio", "leaderId", me, "members", List.of(Map.of("personId", me))));
        records.create(TARGET, Map.of("teamId", team, "startsOn", today.withDayOfMonth(1), "endsOn", today.withDayOfMonth(1).plusMonths(1).minusDays(1), "amount", wholesale ? 60000 : 2500));
        run(QUOTE, Map.of("contactId", buyer, "title", wholesale ? "Stock for the spring fair" : "New menu and window posters", "terms", "Pay within 30 days.", "lines", List.of(
                Map.of("itemId", first, "quantity", wholesale ? 480 : 12, "section", wholesale ? "Goods" : "Design"), Map.of("itemId", second, "quantity", wholesale ? 240 : 20, "section", wholesale ? "Goods" : "Print"),
                Map.of("description", wholesale ? "Display stand" : "Hanging the posters", "price", wholesale ? 1500 : 45, "section", "Extras", "optional", true))), "finish");
        run(QUOTE, Map.of("contactId", other, "title", wholesale ? "Monthly delivery" : "Class timetable", "lines", List.of(Map.of("itemId", first, "quantity", wholesale ? 200 : 5))), "finish", "decline");
        run(QUOTE, Map.of("contactId", buyer, "title", wholesale ? "Weekly order" : "Loyalty cards", "lines", List.of(Map.of("itemId", first, "quantity", wholesale ? 240 : 8))), "finish", "accept");
        run(ORDER, Map.of("contactId", buyer, "billing", "ORDER", "lines", List.of(Map.of("itemId", first, "quantity", wholesale ? 96 : 6), Map.of("itemId", second, "quantity", wholesale ? 48 : 10, "discount", 5))), "confirm");
        // They have not paid an old invoice, so this one is held.
        run(ORDER, Map.of("contactId", other, "lines", List.of(Map.of("itemId", first, "quantity", wholesale ? 120 : 4))), "confirm");
    }
}
