package com.modulyard.delivery.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.delivery.internal.DayPlan.Task;
import com.modulyard.delivery.internal.DayPlan.Van;
import com.modulyard.delivery.internal.Geo.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DayPlanTest {

    private static final Point DEPOT = new Point(23.8, 90.4);
    private static final DayPlan PLAN = new DayPlan(DEPOT, 5, (at, km) -> km * 3);

    private static Task task(double lat, double lng, double from, double to, double kg, boolean collects, String... needs) { return new Task(UUID.randomUUID(), new Point(lat, lng), from, to, kg, 1, collects, Set.of(needs), null, false); }
    private static Van van(double kg, double ends, boolean running, String... skills) { return new Van(UUID.randomUUID(), DEPOT, 540, ends, kg, 1e9, Set.of(skills), running); }

    @Test
    void promisedTimesComeBeforeShortWays() {
        var near = task(23.81, 90.4, 0, 1e6, 1, false);
        var far = task(23.90, 90.4, 0, 575, 1, false);
        var v = van(100, 1440, false);
        var way = PLAN.make(List.of(v), Map.of(), List.of(near, far)).ways().get(v.id());
        assertThat(way).containsExactly(far, near);
    }

    @Test
    void loadSkillsAndHoursAreKept() {
        var small = van(10, 1440, false, "lift");
        var big = van(100, 1440, false);
        var gone = van(1000, 1440, true);
        var heavy = task(23.82, 90.4, 0, 1e6, 60, false);
        var lift = task(23.83, 90.4, 0, 1e6, 5, false, "lift");
        var crane = task(23.83, 90.4, 0, 1e6, 5, false, "crane");
        var huge = task(23.83, 90.4, 0, 1e6, 500, false);
        var early = task(23.83, 90.4, 0, 500, 1, false);
        var back = task(23.80, 90.41, 0, 1e6, 500, true);
        var result = PLAN.make(List.of(small, big, gone), Map.of(), List.of(heavy, lift, crane, huge, early, back));
        assertThat(result.ways().get(small.id())).containsExactly(lift);
        assertThat(result.ways().get(big.id())).containsExactly(heavy);
        assertThat(result.ways().get(gone.id())).containsExactly(back);
        assertThat(result.left().get(crane.id())).contains("crane");
        assertThat(result.left().get(huge.id())).isEqualTo("It is too big for every vehicle.");
        assertThat(result.left().get(early.id())).isEqualTo("No driver can be there at the promised time.");
    }

    @Test
    void whatIsCollectedWaitsForRoom() {
        var v = van(10, 1440, false);
        var bring = task(23.85, 90.4, 0, 1e6, 9, false);
        var collect = task(23.82, 90.4, 0, 1e6, 9, true);
        assertThat(PLAN.make(List.of(v), Map.of(), List.of(bring, collect)).ways().get(v.id())).containsExactly(bring, collect);
    }

    @Test
    void aBigDayIsPlannedQuicklyAndNobodyIsLate() {
        var random = new Random(3);
        var vans = new ArrayList<Van>();
        for (int i = 0; i < 10; i++) vans.add(van(200, 1080, false));
        var jobs = new ArrayList<Task>();
        for (int i = 0; i < 200; i++) {
            double from = 540 + random.nextInt(4) * 120;
            jobs.add(task(23.7 + random.nextDouble() / 5, 90.3 + random.nextDouble() / 5, i % 3 == 0 ? from : 0, i % 3 == 0 ? from + 120 : 1e6, 1 + random.nextInt(8), i % 9 == 0));
        }
        long began = System.nanoTime();
        var result = PLAN.make(vans, Map.of(), jobs);
        assertThat(System.nanoTime() - began).isLessThan(8_000_000_000L);
        for (var v : vans) assertThat(PLAN.way(v, result.ways().get(v.id())).bad()).isZero();
        assertThat(result.ways().values().stream().mapToInt(List::size).sum() + result.left().size()).isEqualTo(200);
        assertThat(result.left().size()).isLessThan(20);
    }

    @Test
    void slowHoursTakeLonger() {
        var u = Settings.USUAL;
        var s = new Settings.Values(u.depotName(), null, null, null, "09:00", 60, 5, "ANY", 3, 14, 30, true, true, true, false, false, null, false, null, List.of(new Settings.Slow("08:00", "10:00", 50)));
        assertThat(s.minutes(420, 30)).isEqualTo(30);
        assertThat(s.minutes(480, 30)).isEqualTo(60);
        // An hour at half speed until ten o'clock, then at full speed.
        assertThat(s.minutes(540, 60)).isEqualTo(90);
    }
}
