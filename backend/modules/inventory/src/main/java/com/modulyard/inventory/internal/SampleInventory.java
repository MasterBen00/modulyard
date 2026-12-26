package com.modulyard.inventory.internal;

import static com.modulyard.inventory.Inventory.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The goods behind last month's sample bills and invoices. */
@Component
class SampleInventory implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;

    SampleInventory(Records records, DSLContext db, Company.Current companies) {
        this.records = records;
        this.db = db;
        this.companies = companies;
    }

    @Override public int order() { return 40; }

    private UUID find(String table, String column, String value) {
        return db.fetchSingle("SELECT id FROM " + table + " WHERE " + column + " = ? LIMIT 1", value).get(0, UUID.class);
    }

    private UUID run(String type, Map<String, Object> values, String... actions) {
        var id = records.create(type, values);
        for (var action : actions) records.act(type, id, action);
        return id;
    }

    private static Map<String, Object> line(UUID item, int quantity, Object... more) {
        var line = new LinkedHashMap<String, Object>(Map.of("itemId", item, "quantity", quantity));
        for (int i = 0; i < more.length; i += 2) line.put((String) more[i], more[i + 1]);
        return line;
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM inventory.warehouse LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        var first = companies.get().today().withDayOfMonth(1).minusMonths(1);
        var main = records.create(WAREHOUSE, Map.of("name", wholesale ? "Main warehouse" : "Studio store"));
        var shelf = records.create(LOCATION, Map.of("warehouseId", main, "label", "Shelf 1", "barcode", "SHELF-1"));
        var supplier = find("contacts.contact", "name", wholesale ? "Padma Packaging" : "Paperworks Printing");
        var buyer = find("contacts.contact", "name", wholesale ? "Karim Traders" : "Oak and Ash Cafe");
        if (!wholesale) {
            var poster = find("catalogue.item", "code", "POSTER-A2");
            run(RECEIPT, Map.of("contactId", supplier, "date", first.plusDays(1), "warehouseId", main, "locationId", shelf, "lines", List.of(line(poster, 60, "cost", 7))), "receive");
            run(DELIVERY, Map.of("contactId", buyer, "date", first.plusDays(4), "warehouseId", main, "lines", List.of(line(poster, 40))), "deliver");
            records.create(REORDER_RULE, Map.of("itemId", poster, "warehouseId", main, "atLeast", 25, "fillTo", 100, "supplierId", supplier));
            return;
        }
        var biscuits = find("catalogue.item", "code", "BIS-100");
        var juice = find("catalogue.item", "code", "JUI-250");
        var other = find("contacts.contact", "name", "Meghna Stores");
        records.create(ITEM_RULE, Map.of("itemId", juice, "tracking", "BATCH", "issueFirst", "EXPIRING"));
        run(RECEIPT, Map.of("contactId", supplier, "date", first.plusDays(1), "warehouseId", main, "reference", "S-1041", "lines", List.of(line(biscuits, 2000, "cost", 18),
                line(juice, 900, "cost", 21, "lots", List.of("J-2209"), "expiresOn", first.plusMonths(3)), line(juice, 600, "cost", 21, "lots", List.of("J-2231"), "expiresOn", first.plusMonths(7)))), "receive");
        run(DELIVERY, Map.of("contactId", buyer, "date", first.plusDays(4), "warehouseId", main, "lines", List.of(line(biscuits, 1200), line(juice, 600))), "reserve", "deliver");
        run(DELIVERY, Map.of("contactId", other, "date", first.plusDays(9), "warehouseId", main, "lines", List.of(line(biscuits, 500))), "deliver");
        run(ADJUSTMENT, Map.of("reason", "DAMAGED", "date", first.plusDays(12), "note", "Water on the lowest carton", "locationId", find("inventory.location", "label", "Main"), "lines", List.of(line(biscuits, 24))), "post");
        run(DELIVERY, Map.of("contactId", buyer, "warehouseId", main, "urgent", true, "lines", List.of(line(biscuits, 400), line(juice, 120))), "reserve");
        var shop = records.create(WAREHOUSE, Map.of("name", "City shop"));
        run(TRANSFER, Map.of("fromId", find("inventory.location", "name", "Main warehouse / Main"), "toId", find("inventory.location", "name", "City shop / Main"), "lines", List.of(line(juice, 96))), "send");
        records.create(REORDER_RULE, Map.of("itemId", biscuits, "warehouseId", main, "atLeast", 500, "fillTo", 2400, "supplierId", supplier));
        records.create(REORDER_RULE, Map.of("itemId", juice, "warehouseId", shop, "atLeast", 48, "fillTo", 240, "supplierId", supplier));
    }
}
