package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.*;

import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A till that is ready to open, with buttons for what the business sells. Nobody has a PIN, so the owner sets one first. */
@Component
class SamplePos implements SampleData.Part {

    private final DSLContext db;
    private final Records records;
    private final PosRules rules;

    SamplePos(DSLContext db, Records records, PosRules rules) {
        this.db = db;
        this.records = records;
        this.rules = rules;
    }

    @Override public int order() { return 97; }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM pos.till LIMIT 1") != null) return;
        rules.addUsual();
        records.create(CASHIER, Map.of("name", company.startsWith("Harbour") ? "Rina" : "Sam"));
        int place = 1;
        for (var item : db.fetch("SELECT id FROM catalogue.item WHERE archived_at IS NULL AND state = 'ACTIVE' AND sales_price IS NOT NULL ORDER BY id LIMIT 6").getValues(0, UUID.class)) records.create(FAVOURITE, Map.of("itemId", item, "place", place++));
    }
}
