package com.modulyard.platform.internal.approvals;

import com.modulyard.platform.Approvals;
import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Each morning: reminds people of approvals that take too long, and lets the next person decide. */
@Component
class LateApprovals implements Daily {

    private final Approvals approvals;

    LateApprovals(Approvals approvals) { this.approvals = approvals; }

    @Override
    public void run(LocalDate today) { approvals.remindLate(); }
}
