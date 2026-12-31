package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.TICKET;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class LaundryMorning implements Daily {

    private final DSLContext db;
    private final LaundryStore store;
    private final LaundrySettings settings;
    private final Counter counter;
    private final Rounds rounds;
    private final LaundryLetters letters;

    LaundryMorning(DSLContext db, LaundryStore store, LaundrySettings settings, Counter counter, Rounds rounds, LaundryLetters letters) {
        this.db = db;
        this.store = store;
        this.settings = settings;
        this.counter = counter;
        this.rounds = rounds;
        this.letters = letters;
    }

    @Override public void run(LocalDate today) {
        if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = ?::uuid AND NOT 'laundry' = ANY(modules_off) LIMIT 1", Actor.current().requireCompany()) == null) return;
        rounds.repeat(today);
        var v = settings.get();
        for (var id : db.fetch("""
                SELECT id FROM laundry.ticket WHERE ready_on <= ?::date AND reminded_on IS NULL AND state IN ('READY','PART') AND NOT walk_in ORDER BY id FOR UPDATE
                """, today.minusDays(v.reminderDays())).getValues(0, UUID.class)) {
            var order = store.get(TICKET, id);
            var text = "Order " + order.text("number") + " is still ready to collect.";
            if (v.storageText() != null) text += "\n\n" + v.storageText();
            letters.order(order, "Laundry collection reminder", text, counter.address(id), "reminder");
            db.execute("UPDATE laundry.ticket SET reminded_on = ?::date WHERE id = ?::uuid", today, id);
        }
    }
}
