package com.modulyard.school.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Puts new fees on the bills. */
@Component
class SchoolMorning implements Daily {

    private final Fees fees;

    SchoolMorning(Fees fees) { this.fees = fees; }

    @Override public void run(LocalDate today) { fees.daily(today); }
}
