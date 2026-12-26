package com.modulyard.delivery.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Distances and the order of stops, worked out here from coordinates. Straight lines only: roads and traffic are not known. */
final class Geo {

    record Point(double lat, double lng) {
        /** Null when there is no place. */
        static Point of(BigDecimal lat, BigDecimal lng) { return lat == null || lng == null ? null : new Point(lat.doubleValue(), lng.doubleValue()); }
    }

    private Geo() {}

    /** Along the surface of the earth. Zero when one of them is not known. */
    static double km(Point a, Point b) {
        if (a == null || b == null) return 0;
        double lat = Math.toRadians(b.lat - a.lat) / 2, lng = Math.toRadians(b.lng - a.lng) / 2;
        double h = Math.pow(Math.sin(lat), 2) + Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat)) * Math.pow(Math.sin(lng), 2);
        return 2 * 6371.0088 * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    static BigDecimal rounded(double km) { return BigDecimal.valueOf(km).setScale(1, RoundingMode.HALF_UP); }

    /** The length of a way through these places. Unknown ones are passed over. */
    static double length(List<Point> way) {
        double all = 0;
        Point last = null;
        for (var p : way) {
            if (p == null) continue;
            all += km(last, p);
            last = p;
        }
        return all;
    }

    /**
     * A short way through all stops: first always the nearest next one, then parts are turned around for as long as that makes it shorter.
     *
     * @param end where the route ends, or null for wherever the last stop is
     * @return the places of the stops in the list; those without a point come last, in the order they had
     */
    static List<Integer> order(Point start, Point end, List<Point> stops) {
        var left = new ArrayList<Integer>();
        var unknown = new ArrayList<Integer>();
        for (int i = 0; i < stops.size(); i++) (stops.get(i) == null ? unknown : left).add(i);
        var way = new ArrayList<Integer>();
        var here = start;
        while (!left.isEmpty()) {
            var from = here;
            var next = from == null ? left.getFirst() : Collections.min(left, java.util.Comparator.comparingDouble(i -> km(from, stops.get(i))));
            left.remove(next);
            way.add(next);
            here = stops.get(next);
        }
        for (boolean better = true; better; ) {
            better = false;
            for (int i = 0; i < way.size() - 1; i++) for (int k = i + 1; k < way.size(); k++) {
                var before = i == 0 ? start : stops.get(way.get(i - 1));
                var after = k == way.size() - 1 ? end : stops.get(way.get(k + 1));
                Point first = stops.get(way.get(i)), last = stops.get(way.get(k));
                if (km(before, last) + km(first, after) < km(before, first) + km(last, after) - 1e-9) {
                    Collections.reverse(way.subList(i, k + 1));
                    better = true;
                }
            }
        }
        way.addAll(unknown);
        return way;
    }
}
