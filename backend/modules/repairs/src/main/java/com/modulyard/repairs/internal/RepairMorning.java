package com.modulyard.repairs.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Reminders to collect, to answer a price, and for the next service. */
@Component
class RepairMorning implements Daily {

    private final Bench bench;
    private final Things things;

    RepairMorning(Bench bench, Things things) {
        this.bench = bench;
        this.things = things;
    }

    @Override
    public void run(LocalDate today) {
        bench.daily(today);
        things.daily(today);
    }
}
