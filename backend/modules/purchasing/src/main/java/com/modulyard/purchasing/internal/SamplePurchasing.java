package com.modulyard.purchasing.internal;

import static com.modulyard.purchasing.Purchasing.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What the sample businesses are buying now. */
@Component
class SamplePurchasing implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;

    SamplePurchasing(Records records, DSLContext db, Company.Current companies) {
        this.records = records;
        this.db = db;
        this.companies = companies;
    }

    @Override public int order() { return 50; }

    private UUID find(String table, String column, String value) {
        return db.fetchSingle("SELECT id FROM " + table + " WHERE " + column + " = ? LIMIT 1", value).get(0, UUID.class);
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM purchasing.purchase_order LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        var today = companies.get().today();
        var supplier = find("contacts.contact", "name", wholesale ? "Padma Packaging" : "Paperworks Printing");
        var main = find("catalogue.item", "code", wholesale ? "BIS-100" : "POSTER-A2");
        records.create(SUPPLIER_PRICE, Map.of("contactId", supplier, "itemId", main, "price", wholesale ? 18 : 7));
        records.create(SUPPLIER_PRICE, Map.of("contactId", supplier, "itemId", main, "price", wholesale ? 17 : 6, "minQuantity", wholesale ? 1000 : 50));
        var order = records.create(ORDER, Map.of("contactId", supplier, "expectedOn", today.plusDays(6), "terms", "Deliver between 9 and 5.", "lines", List.of(Map.of("itemId", main, "quantity", wholesale ? 1200 : 80))));
        records.act(ORDER, order, "place");
        records.create(ORDER, Map.of("contactId", supplier, "lines", List.of(Map.of("description", "Printed carton labels", "quantity", 500, "price", 2))));
        var request = records.create(REQUEST, Map.of("reason", "The old one no longer holds charge", "neededOn", today.plusDays(10), "lines", List.of(Map.of("description", "Hand scanner", "quantity", 1, "price", wholesale ? 4500 : 60))));
        records.act(REQUEST, request, "ask");
        var ask = records.create(QUOTE_REQUEST, Map.of("lines", List.of(Map.of("description", "Shelving, 2 m high", "quantity", 4)), "suppliers", List.of(Map.of("contactId", supplier))));
        records.act(QUOTE_REQUEST, ask, "send");
    }
}
