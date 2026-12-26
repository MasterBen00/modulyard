package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.inventory.Inventory;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small workshop that builds shelves: two levels of lists, one order finished, one under way and one planned. */
@Component
class SampleManufacturing implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Production production;

    SampleManufacturing(Records records, DSLContext db, Company.Current companies, Production production) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.production = production;
    }

    @Override public int order() { return 75; }

    private UUID item(String name, UUID unit, Object cost, Object price) {
        return records.create(Catalogue.ITEM, price == null ? Map.of("name", name, "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "cost", cost) : Map.of("name", name, "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "cost", cost, "salesPrice", price));
    }

    @Override
    public void load(String company) {
        // One of the two sample companies makes things. The other one only sells.
        if (!company.startsWith("Harbour") || db.fetchOne("SELECT 1 FROM manufacturing.material_list LIMIT 1") != null) return;
        var today = companies.get().today();
        db.execute("INSERT INTO manufacturing.settings (company_id, overhead) VALUES (?::uuid, 15) ON CONFLICT DO NOTHING", Actor.current().requireCompany());
        for (var reason : List.of("Broken", "Wrong size", "Scratched")) records.create(REASON, Map.of("name", reason));
        var saw = records.create(CENTRE, Map.of("name", "Saw", "labourRate", 180, "machineRate", 120));
        var bench = records.create(CENTRE, Map.of("name", "Workbench", "labourRate", 200));
        var paint = records.create(CENTRE, Map.of("name", "Paint room", "labourRate", 180, "machineRate", 60));
        var piece = db.fetchSingle("SELECT i.unit_id FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE coalesce(u.decimals, 0) = 0 ORDER BY i.id LIMIT 1").get(0, UUID.class);
        var board = item("Pine board 240 cm", piece, 420, null);
        var screw = item("Wood screw", piece, 2, null);
        var tin = item("White paint, 1 litre", piece, 640, null);
        var frame = item("Shelf frame", piece, 1300, null);
        var shelf = item("Standing shelf", piece, 3200, 5400);
        var warehouse = db.fetchSingle("SELECT id FROM inventory.warehouse ORDER BY id LIMIT 1").get(0, UUID.class);
        records.act(Inventory.RECEIPT, records.create(Inventory.RECEIPT, Map.of("kind", "OPENING", "date", today, "warehouseId", warehouse, "lines", List.of(Map.of("itemId", board, "quantity", 120, "cost", 420), Map.of("itemId", screw, "quantity", 1500, "cost", 2), Map.of("itemId", tin, "quantity", 12, "cost", 640)))), "receive");

        var frames = records.create(LIST, Map.of("itemId", frame, "lines", List.of(Map.of("itemId", board, "quantity", 2, "step", 1), Map.of("itemId", screw, "quantity", 12, "waste", 5, "step", 2)),
                "steps", List.of(Map.of("name", "Cut", "centreId", saw, "setupMinutes", 10, "runMinutes", 6, "instructions", "Cut two sides of 180 cm and two feet of 30 cm. Wear glasses."), Map.of("name", "Join", "centreId", bench, "runMinutes", 12, "instructions", "Drill first, then use six screws on each side."))));
        var shelves = records.create(LIST, Map.of("itemId", shelf, "lines", List.of(Map.of("itemId", frame, "quantity", 1, "step", 1), Map.of("itemId", board, "quantity", 3, "step", 1), Map.of("itemId", screw, "quantity", 20, "waste", 5, "step", 1), Map.of("itemId", tin, "quantity", 1, "step", 2, "taken", "HAND")),
                "steps", List.of(Map.of("name", "Build", "centreId", bench, "runMinutes", 25, "instructions", "Fix five shelves, 35 cm apart. Check with the spirit level."), Map.of("name", "Paint", "centreId", paint, "setupMinutes", 15, "runMinutes", 20, "instructions", "Two thin coats. Leave it for four hours."))));
        records.act(LIST, frames, "use");
        records.act(LIST, shelves, "use");
        records.create(PLAN, Map.of("name", "Finished shelf", "itemId", shelf, "moment", "END", "questions", List.of(Map.of("question", "Does it stand straight?"), Map.of("question", "Is the paint even?"), Map.of("question", "Height in cm", "least", 179, "most", 181))));

        var first = order(frame, 10, today.minusDays(3), today, false);
        work(first, 1, 10, 0, 75);
        work(first, 2, 9, 1, 130);
        records.act(ORDER, first, "finish");

        var second = order(shelf, 6, today.minusDays(1), today.plusDays(2), true);
        work(second, 1, 4, 0, 95);
        production.take(production.working(second), List.of(new Production.Take(production.materials(second).getLast().id(), null, new BigDecimal(4), List.of())));
        work(second, 2, 2, 0, 50);
        records.create(ORDER, Map.of("itemId", frame, "quantity", 15, "startsOn", today.plusDays(2), "dueOn", today.plusDays(5), "warehouseId", warehouse));
    }

    private UUID order(UUID item, int quantity, java.time.LocalDate starts, java.time.LocalDate due, boolean urgent) {
        var id = records.create(ORDER, Map.of("itemId", item, "quantity", quantity, "startsOn", companies.get().today(), "dueOn", due, "urgent", urgent));
        records.change(ORDER, id, records.get(ORDER, id).version(), Map.of("startsOn", starts));
        records.act(ORDER, id, "release");
        return id;
    }

    private void work(UUID order, int step, int good, int scrap, int minutes) {
        var job = production.jobs(order).get(step - 1).id();
        production.addTime(production.working(order), job, new BigDecimal(minutes));
        var reason = scrap == 0 ? null : db.fetchSingle("SELECT id FROM manufacturing.scrap_reason WHERE name = 'Wrong size'").get(0, UUID.class);
        production.report(production.working(order), job, new Production.Report(new BigDecimal(good), new BigDecimal(scrap), reason, null, List.of()));
    }
}
