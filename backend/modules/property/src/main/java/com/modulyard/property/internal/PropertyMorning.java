package com.modulyard.property.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Charges the periods that begin, and makes the invoices when the company wants that. */
@Component
class PropertyMorning implements Daily {

    private final Leases leases;
    private final Money money;
    private final Settings settings;
    private final FrontDesk desk;

    PropertyMorning(Leases leases, Money money, Settings settings, FrontDesk desk) {
        this.leases = leases;
        this.money = money;
        this.settings = settings;
        this.desk = desk;
    }

    @Override
    public void run(LocalDate today) {
        leases.chargeAll();
        desk.remind(today);
        if (settings.get().automatic()) for (var r : money.ready()) money.invoice(r.contact(), r.lease(), r.unit(), true);
    }
}
