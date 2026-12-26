package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What happens by itself each morning. Two pieces of work, so trouble in the books does not stop the maintenance. */
final class AssetsMorning {

    private AssetsMorning() {}

    @Component
    static class AssetsMaintenanceDaily implements Daily {
        private final DSLContext db;
        private final Plans plans;
        private final People people;
        private final Company.Current companies;

        AssetsMaintenanceDaily(DSLContext db, Plans plans, People people, Company.Current companies) {
            this.db = db;
            this.plans = plans;
            this.people = people;
            this.companies = companies;
        }

        @Override
        public void run(LocalDate today) {
            plans.makeDue(today, null);
            for (var r : db.fetch("SELECT h.id, a.id, a.number || ' ' || a.name, h.due_back_on, h.holder_id FROM assets.assignment h JOIN assets.asset a ON a.id = h.asset_id WHERE h.ended_at IS NULL AND h.due_back_on <= ?::date", today)) {
                if (!people.first(r.get(0, UUID.class), "BACK", r.get(3, LocalDate.class))) continue;
                var text = r.get(2) + " is expected back on " + companies.get().date(r.get(3, LocalDate.class));
                if (r.get(4) != null) people.remind(List.of(r.get(4, UUID.class)), text, ASSET, r.get(1, UUID.class));
                people.remind(people.holders(Holding.GIVE).stream().filter(p -> !p.equals(r.get(4))).toList(), text, ASSET, r.get(1, UUID.class));
            }
        }
    }

    @Component
    static class AssetsDepreciationDaily implements Daily {
        private final DSLContext db;
        private final Values values;
        private final Settings settings;
        private final People people;

        AssetsDepreciationDaily(DSLContext db, Values values, Settings settings, People people) {
            this.db = db;
            this.values = values;
            this.settings = settings;
            this.people = people;
        }

        @Override
        public void run(LocalDate today) {
            if (!settings.get().autoDepreciation() || !settings.booksReady()) return;
            var month = YearMonth.from(today).minusMonths(1);
            var problem = values.run(month, null).problem();
            if (problem == null) return;
            var asset = db.fetchOne("SELECT id FROM assets.asset WHERE method IN ('STRAIGHT', 'DECLINING', 'UNITS') AND state <> 'DISPOSED' AND book_value > residual AND archived_at IS NULL ORDER BY id LIMIT 1").get(0, UUID.class);
            if (people.first(asset, "CLOSED", month.atDay(1))) people.remind(people.holders(Values.POST), "Depreciation was not posted. " + problem, ASSET, asset);
        }
    }
}
