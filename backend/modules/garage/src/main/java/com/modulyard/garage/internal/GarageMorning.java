package com.modulyard.garage.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Letters about inspections and work that was put off. */
@Component
class GarageMorning implements Daily {

    private final Cars cars;

    GarageMorning(Cars cars) { this.cars = cars; }

    @Override public void run(LocalDate today) { cars.daily(today); }
}
