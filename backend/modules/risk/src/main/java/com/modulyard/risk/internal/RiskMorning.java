package com.modulyard.risk.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Makes what is due today, marks what ended, and reminds people. */
@Component
class RiskMorning implements Daily {

    private final Duties duties;
    private final Licences licences;
    private final Cases cases;
    private final Ratings ratings;

    RiskMorning(Duties duties, Licences licences, Cases cases, Ratings ratings) {
        this.duties = duties;
        this.licences = licences;
        this.cases = cases;
        this.ratings = ratings;
    }

    @Override
    public void run(LocalDate today) {
        duties.makeDue(today, null);
        licences.daily(today);
        cases.daily(today);
        ratings.daily(today);
    }
}
