package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.PLAN;

import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sample sizes, and charts that show when a measured value starts to wander.
 * The sizes are the single samples for normal inspection at general level II of MIL-STD-105E, tables I and II-A,
 * which ISO 2859-1 and ANSI/ASQ Z1.4 share.
 */
@RestController
class Samples {

    /** @param size how many to look at; @param most how many of these may be bad */
    record Sample(int size, int most) {}

    private static final int[] LOTS = {8, 15, 25, 50, 90, 150, 280, 500, 1200, 3200, 10_000, 35_000, 150_000, 500_000};
    /** For the code letters A to R without I and O. The last one is only reached through the arrows of the table. */
    private static final int[] SIZES = {2, 3, 5, 8, 13, 20, 32, 50, 80, 125, 200, 315, 500, 800, 1250, 2000};
    private static final int[] MOST = {1, 2, 3, 5, 7, 10, 14, 21};
    /** The levels from strict to mild. Each step moves the whole column of the table up by one letter. */
    private static final List<String> LEVELS = List.of("A650", "A400", "A250", "A150", "A100", "A065");

    /** Null when every piece has to be looked at. */
    static Sample of(String level, BigDecimal lot) {
        int zero = LEVELS.indexOf(level);
        if (zero < 0) return null;
        int letter = 0;
        while (letter < LOTS.length && lot.compareTo(BigDecimal.valueOf(LOTS[letter])) > 0) letter++;
        Sample found;
        // The arrows of the table: letters without a number of their own use the nearest one that has.
        if (letter <= zero + 1) found = new Sample(SIZES[zero], 0);
        else {
            int row = Math.clamp(letter - zero - 3, 0, MOST.length - 1);
            found = new Sample(SIZES[zero + 3 + row], MOST[row]);
        }
        return lot.compareTo(BigDecimal.valueOf(found.size())) <= 0 ? null : found;
    }

    private final DSLContext db;
    private final Records records;

    Samples(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    /** @param odd why this one stands out, or null */
    record Point(UUID check, String number, LocalDate date, BigDecimal value, String odd) {}
    /** @param from and to where values fall when nothing special happens; @param capability how well the values fit between the limits, at least 1.33 is usually wanted */
    record Chart(String question, BigDecimal least, BigDecimal most, BigDecimal middle, BigDecimal from, BigDecimal to, BigDecimal capability, List<Point> points) {}

    /** The last 100 results of every measured question. The limits come from how much one value differs from the one before. */
    @GetMapping("/api/manufacturing/quality-plans/{id}/charts")
    @Transactional(readOnly = true)
    public List<Chart> charts(@PathVariable UUID id) {
        records.get(PLAN, id);
        var charts = new ArrayList<Chart>();
        for (var q : db.fetch("SELECT question, least, most FROM manufacturing.quality_question WHERE parent_id = ?::uuid AND (least IS NOT NULL OR most IS NOT NULL) ORDER BY position", id)) {
            var rows = db.fetch("""
                    SELECT * FROM (SELECT c.id, c.number, c.decided_on, a.measured FROM manufacturing.quality_answer a JOIN manufacturing.quality_check c ON c.id = a.parent_id
                     WHERE c.plan_id = ?::uuid AND c.state = 'DONE' AND a.question = ? AND a.measured IS NOT NULL ORDER BY c.id DESC LIMIT 100) x ORDER BY x.id""", id, q.get(0));
            charts.add(chart(q.get(0, String.class), q.get(1, BigDecimal.class), q.get(2, BigDecimal.class), rows.map(r -> new Point(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class), null))));
        }
        return charts;
    }

    static Chart chart(String question, BigDecimal least, BigDecimal most, List<Point> points) {
        // With fewer values the limits would say more about chance than about the work.
        if (points.size() < 8) return new Chart(question, least, most, null, null, null, null, points);
        double sum = 0, moves = 0;
        for (int i = 0; i < points.size(); i++) {
            sum += points.get(i).value().doubleValue();
            if (i > 0) moves += Math.abs(points.get(i).value().doubleValue() - points.get(i - 1).value().doubleValue());
        }
        double middle = sum / points.size(), spread = moves / (points.size() - 1) / 1.128, from = middle - 3 * spread, to = middle + 3 * spread;
        var marked = new ArrayList<Point>();
        int side = 0, row = 0;
        for (var p : points) {
            double v = p.value().doubleValue();
            int now = (int) Math.signum(v - middle);
            row = now != 0 && now == side ? row + 1 : now == 0 ? 0 : 1;
            side = now;
            var odd = v < from - 1e-9 || v > to + 1e-9 ? "Outside the usual range" : row >= 8 ? "Eight or more in a row on the same side" : null;
            marked.add(new Point(p.check(), p.number(), p.date(), p.value(), odd));
        }
        BigDecimal capability = null;
        if (spread > 0) {
            double up = most == null ? Double.MAX_VALUE : (most.doubleValue() - middle) / (3 * spread), down = least == null ? Double.MAX_VALUE : (middle - least.doubleValue()) / (3 * spread);
            capability = BigDecimal.valueOf(Math.min(up, down)).setScale(2, RoundingMode.HALF_UP);
        }
        return new Chart(question, least, most, round(middle), round(from), round(to), capability, marked);
    }

    private static BigDecimal round(double value) { return BigDecimal.valueOf(value).round(new java.math.MathContext(6)); }
}
