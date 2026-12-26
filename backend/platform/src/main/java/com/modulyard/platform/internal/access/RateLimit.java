package com.modulyard.platform.internal.access;

import com.modulyard.platform.Problem;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Slows down guessing from one address. Kept in memory, so each copy of the app counts alone. */
@Component
public class RateLimit {

    private static final long WINDOW = 10 * 60_000L;
    private record Count(long startedAt, int used) {}

    private final ConcurrentHashMap<String, Count> counts = new ConcurrentHashMap<>();
    private final int limit;

    RateLimit(@Value("${modulyard.public-requests-per-10-minutes:60}") int limit) {
        this.limit = limit;
    }

    public void use(String action, String address) {
        use(action, address, limit, WINDOW);
    }

    /** @param window in milliseconds */
    public void use(String action, String address, int limit, long window) {
        long now = System.currentTimeMillis();
        if (counts.size() > 10_000) counts.values().removeIf(c -> now - c.startedAt() > WINDOW);
        var count = counts.compute(action + " " + address, (k, c) ->
                c == null || now - c.startedAt() > window ? new Count(now, 1) : new Count(c.startedAt(), c.used() + 1));
        if (count.used() > limit) throw Problem.tooMany("Too many requests. Wait a little, then try again.");
    }

    /** This one was no guess, so it does not count. */
    public void giveBack(String action, String address) { counts.computeIfPresent(action + " " + address, (k, c) -> c.used() <= 1 ? null : new Count(c.startedAt(), c.used() - 1)); }
}
