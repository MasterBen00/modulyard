package com.modulyard.storerooms.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Bills of a new month, late payers, and rooms for those who wait. */
@Component
class StoreroomsMorning implements Daily {

    private final StorageContracts contracts;
    private final StorageMoney money;
    private final LatePayers late;
    private final Rooms rooms;
    private final Gate gate;

    StoreroomsMorning(StorageContracts contracts, StorageMoney money, LatePayers late, Rooms rooms, Gate gate) {
        this.contracts = contracts;
        this.money = money;
        this.late = late;
        this.rooms = rooms;
        this.gate = gate;
    }

    @Override
    public void run(LocalDate today) {
        contracts.serialize();
        contracts.expire();
        money.start();
        late.daily();
        rooms.offer();
        gate.forget();
    }
}
