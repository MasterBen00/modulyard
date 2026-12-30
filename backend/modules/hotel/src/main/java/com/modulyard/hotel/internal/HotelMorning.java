package com.modulyard.hotel.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Closes yesterday, reminds guests who come soon, ends old offers and forgets old registration cards. */
@Component
class HotelMorning implements Daily {

    private final Stays stays;
    private final Desk desk;

    HotelMorning(Stays stays, Desk desk) {
        this.stays = stays;
        this.desk = desk;
    }

    @Override public void run(LocalDate today) {
        desk.daily(today);
        stays.daily(today);
    }
}
