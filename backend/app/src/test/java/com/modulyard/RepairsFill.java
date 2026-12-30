package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.RentalDesk.with;
import static com.modulyard.RepairsDesk.*;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
class RepairsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var r = new RepairsDesk(owner);
        var job = r.take("111", "code", "1234", "signature", RentalDesk.PNG, "checks", List.of(look("Touch", "BAD")));
        r.post(job, "yes", "by", "Ada").ok();
        r.post(job, "parts").ok();
        r.post(job, "start").ok();
        owner.post("/api/repairs/clock/stop").ok();
        r.post(job, "say", "text", "Soon", "open", true).ok();
        var loaner = add(owner, LOANER, with("name", "Loan phone", "kindId", r.phone));
        add(owner, LOAN, with("loanerId", loaner, "jobId", job, "dueOn", day(3)));
    }
}
