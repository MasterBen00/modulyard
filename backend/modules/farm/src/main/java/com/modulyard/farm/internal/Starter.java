package com.modulyard.farm.internal;

import static com.modulyard.farm.Farm.*;
import static com.modulyard.farm.internal.Settings.with;

import com.modulyard.platform.records.Records;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Examples to change. The days on them are only a start: what counts is the label of the product you buy. */
@Component
class Starter {

    private final DSLContext db;
    private final Records records;

    Starter(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    /** @return how many things are new */
    int add() {
        int n = 0;
        if (db.fetchOne("SELECT 1 FROM farm.field LIMIT 1") == null) {
            Object[][] fields = {{"Home field", "FIELD", 1}, {"Greenhouse", "GREENHOUSE", 0.1}, {"Pasture", "PASTURE", 2}, {"Barn", "BARN", 0.05}};
            for (var f : fields) records.create(FIELD, with("name", f[0], "kind", f[1], "area", f[2], "owned", "OWN", "place", ++n));
        }
        if (db.fetchOne("SELECT 1 FROM farm.product LIMIT 1") == null) {
            Object[][] products = {{"Example spray. Change it to your label", "SPRAY", 7, 24, 0, 0}, {"Example medicine. Change it to your label", "MEDICINE", 0, 0, 4, 28}};
            for (var p : products) { records.create(PRODUCT, with("name", p[0], "kind", p[1], "harvestDays", p[2], "enterHours", p[3], "milkDays", p[4], "meatDays", p[5])); n++; }
        }
        return n;
    }
}
