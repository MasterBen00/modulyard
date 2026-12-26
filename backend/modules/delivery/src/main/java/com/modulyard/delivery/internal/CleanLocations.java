package com.modulyard.delivery.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Where drivers were is kept only for as many days as the settings say. The distance of the route stays. */
@Component
class CleanLocations implements Daily {

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Settings settings;

    CleanLocations(DSLContext db, TransactionTemplate transaction, Settings settings) {
        this.db = db;
        this.transaction = transaction;
        this.settings = settings;
    }

    @Override
    public void run(LocalDate today) {
        transaction.executeWithoutResult(t -> {
            db.execute("DELETE FROM delivery.location WHERE at < now() - ? * interval '1 day'", settings.get().locationDays());
            db.execute("UPDATE delivery.attempt SET lat = NULL, lng = NULL WHERE lat IS NOT NULL AND at < now() - ? * interval '1 day'", settings.get().locationDays());
        });
    }
}
