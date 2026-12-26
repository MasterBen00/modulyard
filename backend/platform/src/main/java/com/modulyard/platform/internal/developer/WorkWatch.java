package com.modulyard.platform.internal.developer;

import com.modulyard.platform.Actor;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Remembers what the last requests and jobs did, for whoever builds the app. It is off unless `modulyard.developer` is on, keeps
 * everything in memory only, and never holds the values that were sent or stored.
 */
public final class WorkWatch {

    private static final int WORKS = 200;
    private static final int DIFFERENT = 300;

    static volatile boolean on;
    private static final ThreadLocal<Work> NOW = new ThreadLocal<>();
    private static final Deque<Seen> LAST = new ArrayDeque<>();

    public record Query(String sql, int times, double ms, long rows) {}

    public record Check(String permission, boolean allowed, int times) {}

    /** @param queryMs the part of the time that the database took */
    public record Seen(UUID id, UUID companyId, OffsetDateTime at, String kind, String name, String result, boolean good, double ms, double queryMs, int queryCount,
            List<Query> queries, List<Check> checks, List<String> events) {}

    public static final class Work implements AutoCloseable {
        private final String kind;
        private final String name;
        private final OffsetDateTime at = OffsetDateTime.now();
        private final long start = System.nanoTime();
        private final Map<String, Query> queries = new LinkedHashMap<>();
        private final Map<String, Check> checks = new LinkedHashMap<>();
        private final List<String> events = new ArrayList<>();
        private int queryCount;
        private double queryMs;
        private UUID company;
        private String result = "";
        private boolean good = true;

        private Work(String kind, String name) {
            this.kind = kind;
            this.name = name;
            findCompany();
        }

        private void findCompany() {
            if (company == null) company = Actor.find().map(Actor::companyId).orElse(null);
        }

        public void ended(String result, boolean good) {
            this.result = result;
            this.good = good;
        }

        @Override
        public void close() {
            NOW.remove();
            // Work outside any company belongs to nobody who could look at it.
            if (company == null) return;
            var seen = new Seen(UUID.randomUUID(), company, at, kind, name, result, good, since(start), queryMs, queryCount,
                    List.copyOf(queries.values()), List.copyOf(checks.values()), List.copyOf(events));
            synchronized (LAST) {
                LAST.addFirst(seen);
                if (LAST.size() > WORKS) LAST.removeLast();
            }
        }
    }

    private WorkWatch() {}

    static double since(long start) {
        return Math.round((System.nanoTime() - start) / 10_000.0) / 100.0;
    }

    /** Use with try-with-resources, which also takes null. */
    public static Work start(String kind, String name) {
        if (!on || NOW.get() != null) return null;
        var work = new Work(kind, name);
        NOW.set(work);
        return work;
    }

    public static void check(String permission, boolean allowed) {
        var work = on ? NOW.get() : null;
        if (work == null || work.checks.size() >= DIFFERENT && !work.checks.containsKey(permission)) return;
        work.findCompany();
        work.checks.merge(permission, new Check(permission, allowed, 1), (a, b) -> new Check(permission, b.allowed, a.times + 1));
    }

    static void query(String sql, double ms, long rows) {
        var work = NOW.get();
        if (work == null) return;
        work.findCompany();
        work.queryCount++;
        work.queryMs += ms;
        if (work.queries.size() >= DIFFERENT && !work.queries.containsKey(sql)) return;
        work.queries.merge(sql, new Query(sql, 1, ms, rows), (a, b) -> new Query(sql, a.times + 1, a.ms + b.ms, a.rows + b.rows));
    }

    static void event(String name) {
        var work = NOW.get();
        if (work != null && work.events.size() < DIFFERENT) work.events.add(name);
    }

    static List<Seen> of(UUID company) {
        synchronized (LAST) {
            return LAST.stream().filter(s -> s.companyId().equals(company)).toList();
        }
    }
}
