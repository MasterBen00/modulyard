package com.modulyard.catalogue.internal;

import static com.modulyard.catalogue.Catalogue.*;

import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Invented goods and services for local work. */
@Component
class SampleCatalogue implements SampleData.Part {

    private final Records records;

    SampleCatalogue(Records records) {
        this.records = records;
    }

    @Override public int order() { return 20; }

    @Override
    public void load(String company) {
        var piece = records.create(UNIT, Map.of("name", "Piece", "symbol", "pc"));
        var hour = records.create(UNIT, Map.of("name", "Hour", "symbol", "h", "decimals", 2));
        if (company.startsWith("Harbour")) {
            var carton = records.create(UNIT, Map.of("name", "Carton of 24", "symbol", "ctn", "factor", 24, "baseUnitId", piece));
            var food = records.create(CATEGORY, Map.of("name", "Food"));
            var snacks = records.create(CATEGORY, Map.of("name", "Snacks", "parentId", food));
            records.create(ITEM, Map.of("name", "Salted biscuits 100 g", "code", "BIS-100", "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "categoryId", snacks, "salesPrice", 25, "cost", 18,
                    "packs", List.of(Map.of("unitId", carton))));
            records.create(ITEM, Map.of("name", "Mango juice 250 ml", "code", "JUI-250", "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "categoryId", food, "salesPrice", 30, "cost", 21,
                    "packs", List.of(Map.of("unitId", carton, "price", 690))));
            records.create(PRICE_LIST, Map.of("name", "Regular customers", "customerTags", List.of("Regular"), "rules", List.of(Map.of("categoryId", food, "minQuantity", 24, "discount", 5))));
        } else {
            records.create(ITEM, Map.of("name", "Design work", "code", "DESIGN", "kind", "SERVICE", "state", "ACTIVE", "unitId", hour, "salesPrice", 60, "cost", 35));
            records.create(ITEM, Map.of("name", "Printed poster A2", "code", "POSTER-A2", "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "salesPrice", 18, "cost", 7));
        }
    }
}
