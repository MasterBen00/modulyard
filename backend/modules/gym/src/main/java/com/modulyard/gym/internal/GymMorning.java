package com.modulyard.gym.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Rent of lockers, goals whose time is over, and mails to people we miss. */
@Component
class GymMorning implements Daily {

    private final Members members;

    GymMorning(Members members) { this.members = members; }

    @Override public void run(LocalDate today) { members.daily(today); }
}
