package com.modulyard.farm.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Closes the feed of the past month. */
@Component
class FarmMorning implements Daily {

    private final Herds herds;

    FarmMorning(Herds herds) { this.herds = herds; }

    @Override public void run(LocalDate today) { herds.month(today); }
}
