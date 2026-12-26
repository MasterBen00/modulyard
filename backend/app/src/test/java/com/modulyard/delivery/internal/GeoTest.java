package com.modulyard.delivery.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.delivery.internal.Geo.Point;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class GeoTest {

    @Test
    void distancesAreRight() {
        // Dhaka airport to Chattogram airport, about 219 km as the crow flies.
        assertThat(Geo.km(new Point(23.8433, 90.3978), new Point(22.2496, 91.8133))).isBetween(225.0, 235.0);
        assertThat(Geo.km(new Point(0, 179.9), new Point(0, -179.9))).isBetween(22.0, 22.5);
        assertThat(Geo.km(null, new Point(1, 1))).isZero();
    }

    @Test
    void theOrderIsShortAndKeepsEveryStop() {
        var random = new Random(7);
        for (int round = 0; round < 30; round++) {
            var depot = new Point(23.8, 90.4);
            var stops = new ArrayList<Point>();
            for (int i = 0; i < 7; i++) stops.add(new Point(23.7 + random.nextDouble() / 5, 90.3 + random.nextDouble() / 5));
            var order = Geo.order(depot, depot, stops);
            assertThat(order).containsExactlyInAnyOrder(0, 1, 2, 3, 4, 5, 6);
            double found = way(depot, stops, order), best = Double.MAX_VALUE;
            for (var other : all(List.of(0, 1, 2, 3, 4, 5, 6))) best = Math.min(best, way(depot, stops, other));
            // Not always the very best, but near it.
            assertThat(found).isLessThanOrEqualTo(best * 1.15);
        }
    }

    private static double way(Point depot, List<Point> stops, List<Integer> order) {
        var way = new ArrayList<Point>(List.of(depot));
        order.forEach(i -> way.add(stops.get(i)));
        way.add(depot);
        return Geo.length(way);
    }

    private static List<List<Integer>> all(List<Integer> of) {
        if (of.isEmpty()) return List.of(List.of());
        var found = new ArrayList<List<Integer>>();
        for (var first : of) {
            var rest = new ArrayList<>(of);
            rest.remove(first);
            for (var end : all(rest)) {
                var one = new ArrayList<>(List.of(first));
                one.addAll(end);
                found.add(one);
            }
        }
        return found;
    }

    @Test
    void stopsWithoutAPlaceComeLast() {
        var here = new Point(1, 1);
        var stops = new ArrayList<Point>(java.util.Arrays.asList(null, new Point(1, 3), null, new Point(1, 2)));
        assertThat(Geo.order(here, null, stops)).containsExactly(3, 1, 0, 2);
        assertThat(Geo.order(null, null, Collections.singletonList(null))).containsExactly(0);
        assertThat(Geo.order(null, null, List.of())).isEmpty();
    }

    @Test
    void manyStopsAreOrderedQuickly() {
        var random = new Random(3);
        var stops = new ArrayList<Point>();
        for (int i = 0; i < 200; i++) stops.add(new Point(random.nextDouble(), random.nextDouble()));
        long start = System.nanoTime();
        assertThat(Geo.order(stops.getFirst(), stops.getFirst(), stops)).hasSize(200);
        assertThat(System.nanoTime() - start).isLessThan(3_000_000_000L);
    }

    @Test
    void sillyPhoneTimesAreMadePossible() {
        Instant now = Instant.parse("2026-05-01T10:00:00Z"), start = Instant.parse("2026-05-01T08:00:00Z");
        assertThat(DriverWork.when("2026-05-01T09:00:00Z", start, now)).isEqualTo("2026-05-01T09:00:00Z");
        assertThat(DriverWork.when("2026-05-01T15:00:00+06:00", start, now)).isEqualTo("2026-05-01T09:00:00Z");
        assertThat(DriverWork.when("2031-01-01T00:00:00Z", start, now)).isEqualTo(now);
        assertThat(DriverWork.when("1970-01-01T00:00:00Z", start, now)).isEqualTo(start);
        assertThat(DriverWork.when("yesterday", start, now)).isEqualTo(now);
        assertThat(DriverWork.when(null, null, now)).isEqualTo(now);
    }
}
