package com.modulyard.platform;

import com.modulyard.platform.internal.access.RateLimit;
import org.springframework.stereotype.Component;

/** Slows down repeated requests from one address to a module's own public pages. */
@Component
public class Throttle {

    private final RateLimit limit;

    Throttle(RateLimit limit) {
        this.limit = limit;
    }

    /** @param action a name for what is counted, such as "helpdesk form" */
    public void use(String action, String address) {
        limit.use(action, address);
    }

    /** @param most how often in 10 minutes */
    public void use(String action, String address, int most) {
        limit.use(action, address, most, 10 * 60_000L);
    }

    /** Only wrong tries count: what was right is taken off again. */
    public void giveBack(String action, String address) { limit.giveBack(action, address); }
}
