package com.modulyard;

import java.util.ArrayList;
import java.util.Map;

/** Selling steps with goods, for apps with the stock module. */
class SalesGoodsDesk extends SalesDesk {

    static final String DELIVERY = "inventory.delivery";

    SalesGoodsDesk(IntegrationTest.Browser owner) { super(owner); }
    SalesGoodsDesk(IntegrationTest.Browser owner, Map<String, Object> more) { super(owner, more); }

    /** Hands over some of what waits. The rest gets its own delivery. */
    void deliver(int quantity) {
        var waiting = new ArrayList<>(find(DELIVERY, "state", "READY"));
        waiting.addAll(find(DELIVERY, "state", "WAITING"));
        if (waiting.size() != 1) throw new AssertionError(waiting.size() + " deliveries wait");
        edit(DELIVERY, waiting.getFirst(), Map.of(), Map.of(0, Map.of("picked", quantity))).ok();
        act(DELIVERY, waiting.getFirst(), "deliver").ok();
    }
}
