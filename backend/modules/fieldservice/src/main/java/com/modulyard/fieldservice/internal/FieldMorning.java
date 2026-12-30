package com.modulyard.fieldservice.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Visits and charges of the plans, and a word to customers the day before. */
@Component
class FieldMorning implements Daily {

    private final Plans plans;
    private final Visits visits;

    FieldMorning(Plans plans, Visits visits) {
        this.plans = plans;
        this.visits = visits;
    }

    @Override
    public void run(LocalDate today) {
        plans.daily(today);
        visits.daily(today);
    }
}
