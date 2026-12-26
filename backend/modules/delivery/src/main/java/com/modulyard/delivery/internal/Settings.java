package com.modulyard.delivery.internal;

import com.modulyard.platform.Actor;
import java.math.BigDecimal;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How deliveries work in this company. Without a saved row the usual values count. */
@Component
class Settings {

    /** @param speed in km an hour, for arrival times; @param sms also needs a connected SMS service */
    record Values(String depotName, String depotAddress, BigDecimal depotLat, BigDecimal depotLng, String startTime, int speed, int stopMinutes, String proof, int mostTries, int locationDays, int trackDays,
            boolean tellPlanned, boolean tellOnWay, boolean tellResult, boolean sms, boolean autoJobs, String note, Boolean pickDay, List<String> checkPoints, List<Slow> slowTimes) {
        Values {
            pickDay = Boolean.TRUE.equals(pickDay);
            slowTimes = slowTimes == null ? List.of() : List.copyOf(slowTimes);
            checkPoints = checkPoints == null ? List.of() : checkPoints.stream().filter(p -> p != null && !p.isBlank()).map(String::strip).distinct().toList();
        }

        /** How long a way takes from a minute of the day on, slower in the hours when traffic is slow. */
        double minutes(double at, double km) {
            double time = at, left = km;
            while (left > 1e-9) {
                double day = time % 1440, until = 1440, pace = speed / 60.0;
                for (var s : slowTimes) {
                    double from = minute(s.from()), to = minute(s.to());
                    if (day >= from && day < to) { pace = speed / 60.0 * s.percent() / 100; until = Math.min(until, to); }
                    else if (day < from) until = Math.min(until, from);
                }
                double far = pace * (until - day);
                if (far >= left) return time + left / pace - at;
                left -= far;
                time += until - day;
            }
            return time - at;
        }
        private static double minute(String time) { return Integer.parseInt(time.substring(0, 2)) * 60 + Integer.parseInt(time.substring(3)); }
        long seconds(java.time.Instant at, double km, java.time.ZoneId zone) { return Math.round(minutes(at.atZone(zone).toLocalTime().toSecondOfDay() / 60.0, km) * 60); }

        Geo.Point depot() { return Geo.Point.of(depotLat, depotLng); }
    }
    /** @param percent how fast it goes then, compared to the usual speed */
    record Slow(String from, String to, int percent) {}

    static final Values USUAL = new Values("Depot", null, null, null, "09:00", 20, 5, "ANY", 3, 14, 30, true, true, true, false, false, null, false, null, null);

    private static final tools.jackson.core.type.TypeReference<List<Slow>> SLOW = new tools.jackson.core.type.TypeReference<>() {};
    private final DSLContext db;
    private final tools.jackson.databind.json.JsonMapper json;

    Settings(DSLContext db, tools.jackson.databind.json.JsonMapper json) {
        this.json = json;
        this.db = db;
    }

    Values get() {
        var r = db.fetchOne("SELECT depot_name, depot_address, depot_lat, depot_lng, start_time, speed, stop_minutes, proof, most_tries, location_days, track_days, tell_planned, tell_on_way, tell_result, sms, auto_jobs, note, pick_day, check_points, slow_times FROM delivery.settings");
        return r == null ? USUAL : new Values(r.get(0, String.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, String.class), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, String.class),
                r.get(8, Integer.class), r.get(9, Integer.class), r.get(10, Integer.class), r.get(11, Boolean.class), r.get(12, Boolean.class), r.get(13, Boolean.class), r.get(14, Boolean.class), r.get(15, Boolean.class), r.get(16, String.class), r.get(17, Boolean.class), List.of(r.get(18, String[].class)), json.readValue(r.get(19, org.jooq.JSONB.class).data(), SLOW));
    }

    void save(Values v) {
        db.execute("""
                INSERT INTO delivery.settings (company_id, depot_name, depot_address, depot_lat, depot_lng, start_time, speed, stop_minutes, proof, most_tries, location_days, track_days, tell_planned, tell_on_way, tell_result, sms, auto_jobs, note, pick_day, check_points, slow_times)
                VALUES (?::uuid, ?, ?, ?::numeric, ?::numeric, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                ON CONFLICT (company_id) DO UPDATE SET depot_name = excluded.depot_name, depot_address = excluded.depot_address, depot_lat = excluded.depot_lat, depot_lng = excluded.depot_lng, start_time = excluded.start_time, speed = excluded.speed,
                    stop_minutes = excluded.stop_minutes, proof = excluded.proof, most_tries = excluded.most_tries, location_days = excluded.location_days, track_days = excluded.track_days, tell_planned = excluded.tell_planned,
                    tell_on_way = excluded.tell_on_way, tell_result = excluded.tell_result, sms = excluded.sms, auto_jobs = excluded.auto_jobs, note = excluded.note, pick_day = excluded.pick_day, check_points = excluded.check_points, slow_times = excluded.slow_times""",
                Actor.current().requireCompany(), v.depotName(), v.depotAddress(), v.depotLat(), v.depotLng(), v.startTime(), v.speed(), v.stopMinutes(), v.proof(), v.mostTries(), v.locationDays(), v.trackDays(),
                v.tellPlanned(), v.tellOnWay(), v.tellResult(), v.sms(), v.autoJobs(), v.note(), v.pickDay(), v.checkPoints().toArray(String[]::new), json.writeValueAsString(v.slowTimes()));
    }
}
