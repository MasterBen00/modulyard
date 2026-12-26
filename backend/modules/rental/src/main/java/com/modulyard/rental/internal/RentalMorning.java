package com.modulyard.rental.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Ends quotes that nobody accepted in time. */
@Component
class RentalMorning implements Daily {

    private final Contracts contracts;
    private final Money money;

    RentalMorning(Contracts contracts, Money money) {
        this.contracts = contracts;
        this.money = money;
    }

    @Override public void run(LocalDate today) {
        contracts.daily(today);
        money.daily(today);
    }
}
