package com.modulyard;

import static com.modulyard.LaundryDesk.*;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class LaundryFill implements Fill {

    @Override public void fill(IntegrationTest.Browser owner) {
        var l = new LaundryDesk(owner);
        var pack = l.sell(3, l.today.plusMonths(1));
        var order = owner.post(API + ORDER, l.take(List.of(l.line(1, "prepaidId", pack)))).ok().body();
        var tag = tag(order, 0);
        var load = id(l.post("/loads", "requestId", UUID.randomUUID(), "programId", l.program(false, false, 40), "tags", List.of(tag)));
        l.post("/loads/" + load + "/finish", "checkedHeat", 40).ok();
        l.post("/claims", "tag", tag, "kind", "DAMAGE", "reason", "Loose button").ok();
        var next = l.today.plusDays(1);
        var round = id(l.post("/rounds", "requestId", UUID.randomUUID(), "day", next, "driver", "Nadia"));
        var stop = id(owner.post(API + "/stops", l.visit(l.window(next, 2), next)));
        l.post("/stops/" + stop + "/assign", "roundId", round).ok();
        var contract = l.contract();
        var prev = l.today.withDayOfMonth(1).minusDays(1);
        l.count(contract, prev, 10, 12, 1).ok();
        l.post("/linen/" + contract + "/bill", "month", prev.withDayOfMonth(1)).ok();
    }
}
