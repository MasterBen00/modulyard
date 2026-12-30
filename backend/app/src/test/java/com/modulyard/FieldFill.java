package com.modulyard;

import static com.modulyard.FieldDesk.*;
import static com.modulyard.Fill.add;
import static com.modulyard.Fill.with;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Comes first: it takes parts from the store that a company gets first. */
@Order(1)
@Component
class FieldFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var f = new FieldDesk(owner);
        add(owner, PLAN, with("siteId", f.site, "kindId", f.kind, "startsOn", day(0), "everyMonths", 6, "price", 100));
        var visit = f.visit();
        f.begin(visit);
        f.post(visit, "used", "itemId", f.pump, "quantity", 1).ok();
        f.post(visit, "yes", "by", "Ada", "signature", Fill.PNG).ok();
        f.post(visit, "say", "text", "Soon", "open", true).ok();
        f.finish(visit).ok();
    }
}
