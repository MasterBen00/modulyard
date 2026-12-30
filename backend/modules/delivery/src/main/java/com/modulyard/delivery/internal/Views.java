package com.modulyard.delivery.internal;

import com.modulyard.delivery.internal.Geo.Point;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** What the screens get about routes and stops. */
final class Views {

    /** @param near the point is only the middle of the area */
    record StopView(UUID id, UUID job, String number, String kind, String recipient, String address, int position, String state, String window, LocalDate date, int parcels, BigDecimal weight, BigDecimal cashDue, Double lat, Double lng, boolean near,
            Instant eta, BigDecimal km, Instant arrivedAt, Instant finishedAt, boolean addedLate, List<String> warnings) {}
    record RouteView(UUID id, int version, String number, LocalDate date, UUID driver, String driverName, String vehicle, String state, String startTime, Instant acceptedAt, Instant startedAt, Instant start, Instant end, BigDecimal km, BigDecimal kg, int parcels,
            boolean road, List<String> warnings, List<StopView> stops) {}

    private Views() {}

    static Double lat(Point p) { return p == null ? null : p.lat(); }
    static Double lng(Point p) { return p == null ? null : p.lng(); }

    static RouteView route(Planning.Plan plan) {
        var r = plan.route();
        return new RouteView(r.id(), r.version(), r.number(), r.date(), r.driver(), r.driverName(), r.vehicleName(), r.state(), r.startTime(), r.acceptedAt(), r.startedAt(), plan.start(), plan.end(), Geo.rounded(plan.km()), plan.kg(), plan.parcels(), plan.road(), plan.warnings(), plan.steps().stream().map(x -> {
            var s = x.stop();
            return new StopView(s.id(), s.job(), s.number(), s.kind(), s.recipient(), s.address(), s.position(), s.state(), Clock.window(s.windowFrom(), s.windowTo()), s.date(), s.parcels(), s.weight(), s.cashDue(), lat(s.place()), lng(s.place()), s.near(),
                    x.eta(), Geo.rounded(x.km()), s.arrivedAt(), s.finishedAt(), s.addedLate(), x.warnings());
        }).toList());
    }
}
