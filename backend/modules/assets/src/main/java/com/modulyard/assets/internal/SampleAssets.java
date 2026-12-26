package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Things a small company owns, a van that needs service, a breakdown, and a count of one room. The rates are invented. */
@Component
class SampleAssets implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Holding holding;
    private final Values values;
    private final Meters meters;
    private final Orders orders;
    private final Audits audits;

    SampleAssets(Records records, DSLContext db, Company.Current companies, Settings settings, Holding holding, Values values, Meters meters, Orders orders, Audits audits) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.holding = holding;
        this.values = values;
        this.meters = meters;
        this.orders = orders;
        this.audits = audits;
    }

    @Override public int order() { return 99; }

    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    private UUID account(String code) {
        var row = db.fetchOne("SELECT id FROM accounting.account WHERE code = ?", code);
        return row == null ? null : row.get(0, UUID.class);
    }

    private UUID contact(String name) {
        var row = db.fetchOne("SELECT id FROM contacts.contact WHERE name = ? LIMIT 1", name);
        return row == null ? null : row.get(0, UUID.class);
    }

    private void worth(UUID asset, String account, LocalDate date, int cost, Values.Terms terms) {
        if (settings.booksReady() && account(account) != null) values.start(records.lock(ASSET, asset), new Values.Start(false, "OPENING", null, BigDecimal.valueOf(cost), null, account(account), date, terms));
    }

    private void give(UUID asset, UUID person, UUID contact, UUID place, LocalDate back, String condition, String note) {
        holding.handOver(records.lock(ASSET, asset), new Holding.HandOver(null, person, contact, place, back, condition, note, null, null));
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM assets.asset LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        int size = wholesale ? 100 : 1;
        var today = companies.get().today();
        var start = today.minusMonths(1).withDayOfMonth(1);
        var me = Actor.current().userId();
        settings.save(new Settings.Values(BigDecimal.valueOf(wholesale ? 150 : 25), me, true, null));

        var office = records.create(CATEGORY, with("name", "Office equipment", "method", "STRAIGHT", "lifeMonths", 48, "residualPercent", 10, "assetAccountId", account("1500"), "depreciationAccountId", account("1590")));
        var vehicles = records.create(CATEGORY, with("name", "Vehicles", "method", "DECLINING", "lifeMonths", 96, "ratePercent", 25, "residualPercent", 5, "assetAccountId", account("1510"), "depreciationAccountId", account("1590")));
        var building = records.create(PLACE, Map.of("name", wholesale ? "Head office" : "Studio building"));
        var front = records.create(PLACE, Map.of("name", wholesale ? "Accounts room" : "Front room", "parentId", building));
        var back = records.create(PLACE, Map.of("name", wholesale ? "Warehouse floor" : "Print room", "parentId", building));
        var yard = records.create(PLACE, Map.of("name", wholesale ? "Yard" : "Bicycle shed"));
        var supplier = contact(wholesale ? "Padma Packaging" : "Paperworks Printing");

        // What the opening balance of the books has as furniture and equipment, named one by one.
        var laptop = asset("Laptop for the office", office, front, "LT-48213", supplier, today.minusMonths(7), today.plusDays(21));
        var printer = asset(wholesale ? "Label printer" : "Large format printer", office, back, "PR-90077", supplier, today.minusMonths(14), today.plusMonths(10));
        var desk = asset(wholesale ? "Cash safe" : "Drawing table", office, front, null, null, today.minusMonths(20), null);
        worth(laptop, "1500", start, 450 * size, null);
        worth(printer, "1500", start, 550 * size, null);
        worth(desk, "1500", start, 200 * size, new Values.Terms(null, null, null, null, 120, null, null, null));
        var feeder = records.create(ASSET, with("name", "Paper feeder", "categoryId", office, "parentId", printer, "serial", "PF-1180"));
        var van = asset(wholesale ? "Delivery van" : "Cargo bicycle", vehicles, yard, wholesale ? "VAN-2207-B" : "CB-551", null, today.minusMonths(11), today.plusMonths(13));
        worth(van, "3900", start, wholesale ? 1_800_000 : 2_400, null);
        give(laptop, me, null, front, null, "GOOD", "For work at home and in the office");
        give(van, null, contact(wholesale ? "Karim Traders" : "Oak and Ash Cafe"), yard, today.plusDays(3), "GOOD", "Lent for a few days");

        var km = records.create(METER, Map.of("name", "Odometer", "assetId", van, "unit", "km"));
        int far = wholesale ? 18_400 : 940;
        meters.read(km, new Meters.Read(today.minusDays(40), BigDecimal.valueOf(far), null, null));
        meters.read(km, new Meters.Read(today.minusDays(6), BigDecimal.valueOf(far + (wholesale ? 1_350 : 160)), null, null));
        var service = records.create(CHECKLIST, Map.of("name", "Service", "lines", List.of(Map.of("text", "Brakes work", "needed", true), Map.of("text", "Tyres have enough air", "needed", true), Map.of("text", "Lights work", "needed", true), Map.of("text", "Cleaned", "needed", false))));
        records.create(PLAN, with("name", "Service", "assetId", van, "dueBy", "EITHER", "every", 6, "everyUnit", "MONTH", "nextOn", today.plusDays(40), "daysBefore", 7, "meterId", km, "everyUse", wholesale ? 5_000 : 1_000, "nextAt", wholesale ? 20_000 : 1_500, "checklistId", service, "assigneeId", me, "instructions", "Use the usual workshop."));
        records.create(PLAN, with("name", "Clean and check", "assetId", printer, "dueBy", "DATE", "every", 1, "everyUnit", "MONTH", "nextOn", today.plusDays(9), "assigneeId", me));

        // One repair from the first message to the end, and one breakdown that waits for an answer.
        var jam = records.create(REQUEST, Map.of("title", "Paper gets stuck", "assetId", printer, "priority", "HIGH", "stopped", true, "detail", "It stops after a few pages, and a red light comes on."));
        records.act(REQUEST, jam, "order");
        var order = db.fetchSingle("SELECT id FROM assets.work_order WHERE request_id = ?::uuid", jam).get(0, UUID.class);
        orders.start(records.lock(WORK_ORDER, order), new Orders.Begin("PAID", "The rollers wear out with use, so the warranty does not cover them"));
        var now = records.get(WORK_ORDER, order);
        records.change(WORK_ORDER, order, now.version(), Map.of("checks", List.of(Map.of("text", "Prints ten pages without a stop", "needed", true, "done", true)), "labour", List.of(with("personId", me, "date", today, "hours", new BigDecimal("1.5"))),
                "costs", List.of(Map.of("description", "New rollers", "amount", 18 * size))));
        orders.finish(records.lock(WORK_ORDER, order), new Orders.Finish(new BigDecimal("4"), "New rollers fitted and tested.", "WEAR"));
        records.create(REQUEST, Map.of("title", wholesale ? "Left mirror is broken" : "The bell does not ring", "assetId", van, "priority", "NORMAL", "stopped", false));
        records.create(WORK_ORDER, with("title", "Fix the loose drawer", "assetId", desk, "kind", "REPAIR", "priority", "LOW", "dueOn", today.minusDays(2), "assigneeId", me));

        var audit = records.create(AUDIT, Map.of("placeId", building, "placesBelow", true));
        audits.found(records.lock(AUDIT, audit), laptop, true);
        audits.found(records.lock(AUDIT, audit), feeder, true);
    }

    private UUID asset(String name, UUID category, UUID place, String serial, UUID supplier, LocalDate bought, LocalDate warranty) {
        return records.create(ASSET, with("name", name, "categoryId", category, "placeId", place, "serial", serial, "supplierId", supplier, "boughtOn", bought, "warrantyUntil", warranty, "warrantyTerms", warranty == null ? null : "Repair at the supplier, without parts that wear out."));
    }
}
