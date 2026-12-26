package com.modulyard.delivery.internal;

import com.modulyard.delivery.internal.Geo.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Shares jobs between drivers and finds a good order for each: short ways, inside the promised times, the load and the working hours.
 * It starts with whatever fits best next, then moves and turns parts around for as long as that helps. Good, but not proven to be the best.
 * All times are minutes of the day.
 */
final class DayPlan {

    /** @param from not before; @param to not after; @param only the driver who must do it, or null; @param first the driver stands there already */
    record Task(UUID id, Point place, double from, double to, double kg, int parcels, boolean collects, Set<String> needs, UUID only, boolean first) {}
    /** @param start where the driver is; @param running has left already, so nothing more can be loaded at the depot */
    record Van(UUID id, Point start, double begins, double ends, double mostKg, double mostParcels, Set<String> skills, boolean running) {}
    interface Road { double minutes(double at, double km); }
    record Result(Map<UUID, List<Task>> ways, Map<UUID, String> left) {}
    /** @param etas when the driver reaches each task; @param bad how far it breaks times, hours and load, zero is fine */
    record Way(double km, double waits, double end, double bad, List<Double> etas) {
        double cost() { return bad * 1000 + km + waits * 0.02 + (etas.isEmpty() ? 0 : 3); }
    }

    private static final double SAME = 1e-6;
    private static final long LONGEST = 4_000_000_000L;

    private final Point depot;
    private final double stay;
    private final Road road;
    private final long began = System.nanoTime();

    DayPlan(Point depot, double stay, Road road) {
        this.depot = depot;
        this.stay = stay;
        this.road = road;
    }

    Way way(Van van, List<Task> tasks) {
        double time = van.begins(), km = 0, waits = 0, bad = 0, kg = 0, parcels = 0;
        var here = van.start();
        var etas = new ArrayList<Double>(tasks.size());
        for (var t : tasks) if (!t.collects()) { kg += t.kg(); parcels += t.parcels(); }
        double heaviest = kg, fullest = parcels;
        for (var t : tasks) {
            double far = Geo.km(here, t.place());
            km += far;
            time += t.first() ? 0 : road.minutes(time, far);
            etas.add(time);
            if (time < t.from()) { waits += t.from() - time; time = t.from(); }
            bad += Math.max(0, time - t.to());
            time += stay;
            int way = t.collects() ? 1 : -1;
            kg += way * t.kg();
            parcels += way * t.parcels();
            heaviest = Math.max(heaviest, kg);
            fullest = Math.max(fullest, parcels);
            if (t.place() != null) here = t.place();
        }
        if (!tasks.isEmpty()) {
            double home = Geo.km(here, depot);
            km += home;
            time += road.minutes(time, home);
            bad += Math.max(0, time - van.ends());
        }
        if (heaviest > van.mostKg()) bad += 100 * (heaviest - van.mostKg()) / Math.max(1, van.mostKg());
        if (fullest > van.mostParcels()) bad += 100 * (fullest - van.mostParcels()) / Math.max(1, van.mostParcels());
        return new Way(km, waits, time, bad, etas);
    }

    static boolean may(Van van, Task t) {
        if (t.only() != null) return t.only().equals(van.id());
        return van.skills().containsAll(t.needs()) && (!van.running() || t.collects());
    }

    private record Spot(int van, int at, double more) {}

    /** The best place for a task on one way, or null. A way that is late already may not get worse. */
    private Spot spot(Van van, int index, List<Task> tasks, Way now, Task t) {
        if (!may(van, t)) return null;
        Spot best = null;
        for (int at = !tasks.isEmpty() && tasks.getFirst().first() ? 1 : 0; at <= tasks.size(); at++) {
            tasks.add(at, t);
            var then = way(van, tasks);
            tasks.remove(at);
            if (then.bad() > now.bad() + SAME) continue;
            double more = then.cost() - now.cost();
            if (best == null || more < best.more() - SAME) best = new Spot(index, at, more);
        }
        return best;
    }

    /** @param known what the drivers have already, in the order they have it */
    Result make(List<Van> vans, Map<UUID, List<Task>> known, List<Task> open) {
        var ways = new ArrayList<List<Task>>();
        for (var v : vans) ways.add(new ArrayList<>(known.getOrDefault(v.id(), List.of())));
        var todo = new ArrayList<>(open);
        for (int i = 0; i < vans.size(); i++) turn(vans.get(i), ways.get(i));
        insert(vans, ways, todo);
        for (boolean better = true; better && !late(); ) {
            better = false;
            for (int i = 0; i < vans.size(); i++) better |= turn(vans.get(i), ways.get(i));
            better |= move(vans, ways);
            int before = todo.size();
            if (better && before > 0) insert(vans, ways, todo);
        }
        var result = new LinkedHashMap<UUID, List<Task>>();
        for (int i = 0; i < vans.size(); i++) result.put(vans.get(i).id(), ways.get(i));
        var left = new LinkedHashMap<UUID, String>();
        for (var t : todo) left.put(t.id(), why(vans, t));
        return new Result(result, left);
    }

    private boolean late() { return System.nanoTime() - began > LONGEST; }

    /** Always places the job next that would lose the most by waiting. */
    private void insert(List<Van> vans, List<List<Task>> ways, List<Task> todo) {
        var spots = new HashMap<UUID, Spot[]>();
        var now = new Way[vans.size()];
        for (int i = 0; i < now.length; i++) now[i] = way(vans.get(i), ways.get(i));
        for (var t : todo) {
            var mine = new Spot[now.length];
            for (int i = 0; i < now.length; i++) mine[i] = spot(vans.get(i), i, ways.get(i), now[i], t);
            spots.put(t.id(), mine);
        }
        while (!todo.isEmpty()) {
            Task next = null;
            Spot where = null;
            double most = Double.NEGATIVE_INFINITY;
            for (var t : todo) {
                Spot best = null, second = null;
                for (var s : spots.get(t.id())) {
                    if (s == null) continue;
                    if (best == null || s.more() < best.more()) { second = best; best = s; }
                    else if (second == null || s.more() < second.more()) second = s;
                }
                if (best == null) continue;
                double regret = (second == null ? 10_000 : second.more()) - best.more() - best.more() * 0.001;
                if (regret > most + SAME) { most = regret; next = t; where = best; }
            }
            if (next == null) return;
            int van = where.van();
            ways.get(van).add(where.at(), next);
            todo.remove(next);
            now[van] = way(vans.get(van), ways.get(van));
            for (var t : todo) spots.get(t.id())[van] = spot(vans.get(van), van, ways.get(van), now[van], t);
        }
    }

    /** Turns parts of one way around while that helps. */
    private boolean turn(Van van, List<Task> tasks) {
        boolean any = false;
        int from = !tasks.isEmpty() && tasks.getFirst().first() ? 1 : 0;
        double cost = way(van, tasks).cost();
        for (boolean better = true; better && !late(); ) {
            better = false;
            for (int i = from; i < tasks.size() - 1; i++) for (int k = i + 1; k < tasks.size(); k++) {
                Collections.reverse(tasks.subList(i, k + 1));
                double then = way(van, tasks).cost();
                if (then < cost - SAME) { cost = then; better = any = true; }
                else Collections.reverse(tasks.subList(i, k + 1));
            }
        }
        return any;
    }

    /** Gives single jobs to another place or driver while that helps. */
    private boolean move(List<Van> vans, List<List<Task>> ways) {
        boolean any = false;
        for (int from = 0; from < vans.size() && !late(); from++) for (int i = 0; i < ways.get(from).size(); i++) {
            var t = ways.get(from).get(i);
            if (t.first()) continue;
            double before = way(vans.get(from), ways.get(from)).cost();
            ways.get(from).remove(i);
            double saved = before - way(vans.get(from), ways.get(from)).cost();
            Spot best = null;
            for (int to = 0; to < vans.size(); to++) {
                var s = spot(vans.get(to), to, ways.get(to), way(vans.get(to), ways.get(to)), t);
                if (s != null && (best == null || s.more() < best.more() - SAME)) best = s;
            }
            if (best != null && best.more() < saved - SAME) {
                ways.get(best.van()).add(best.at(), t);
                any = true;
            } else ways.get(from).add(i, t);
        }
        return any;
    }

    private String why(List<Van> vans, Task t) {
        if (vans.isEmpty()) return "No driver works on this day.";
        var can = vans.stream().filter(v -> v.skills().containsAll(t.needs())).toList();
        if (can.isEmpty()) {
            var missing = new HashSet<>(t.needs());
            for (var v : vans) if (t.needs().stream().filter(v.skills()::contains).count() == t.needs().size() - 1) missing.removeAll(v.skills());
            return "No driver of this day can do this: " + String.join(", ", missing.stream().sorted().toList()) + ".";
        }
        var waits = can.stream().filter(v -> may(v, t)).toList();
        if (waits.isEmpty()) return "Every driver has left already, and this has to be loaded at the depot.";
        if (waits.stream().noneMatch(v -> t.kg() <= v.mostKg() && t.parcels() <= v.mostParcels())) return "It is too big for every vehicle.";
        if (waits.stream().noneMatch(v -> way(v, List.of(t)).bad() < SAME)) return "No driver can be there at the promised time.";
        return "There is no time or room left on any route.";
    }
}
