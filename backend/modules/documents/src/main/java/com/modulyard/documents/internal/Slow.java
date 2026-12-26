package com.modulyard.documents.internal;

import com.modulyard.platform.Problem;
import java.util.concurrent.ConcurrentHashMap;

/** Counts what one address does on public pages. Kept in memory, so each copy of the app counts alone. */
final class Slow {

    private static final long WINDOW = 10 * 60_000L;
    private record Count(long startedAt, int used) {}

    private final ConcurrentHashMap<String, Count> counts = new ConcurrentHashMap<>();
    private final int limit;

    /** @param limit for each address in 10 minutes */
    Slow(int limit) {
        this.limit = limit;
    }

    /** Stops somebody who used all turns, without using one. */
    void check(String who) {
        var count = counts.get(who);
        if (count != null && count.used() >= limit && System.currentTimeMillis() - count.startedAt() <= WINDOW) throw tooMany();
    }

    void use(String who) {
        long now = System.currentTimeMillis();
        if (counts.size() > 10_000) counts.values().removeIf(c -> now - c.startedAt() > WINDOW);
        var count = counts.compute(who, (k, c) -> c == null || now - c.startedAt() > WINDOW ? new Count(now, 1) : new Count(c.startedAt(), c.used() + 1));
        if (count.used() > limit) throw tooMany();
    }

    private static Problem tooMany() {
        return Problem.tooMany("Too many requests. Wait a little, then try again.");
    }
}
