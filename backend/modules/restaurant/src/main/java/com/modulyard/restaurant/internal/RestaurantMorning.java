package com.modulyard.restaurant.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Reminds the guests of tomorrow, and ends quotes that nobody answered. */
@Component
class RestaurantMorning implements Daily {

    private final Reservations reservations;
    private final Events events;

    RestaurantMorning(Reservations reservations, Events events) {
        this.reservations = reservations;
        this.events = events;
    }

    @Override public void run(LocalDate today) {
        reservations.remind(today);
        events.daily(today);
    }
}
