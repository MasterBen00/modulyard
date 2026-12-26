package com.modulyard.reports.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Figure.Period;
import com.modulyard.platform.records.Field.Kind;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The review of a month: chosen figures with a few words about each, and what probably comes next. */
@RestController
class Reviews {

    record Part(String figure, String note) {}
    /** @param saved false while nobody wrote anything for this month; the figures are then those of the month before @param hidden how many figures this person's role leaves out */
    record Review(LocalDate month, boolean saved, String summary, List<Part> parts, int hidden, boolean canWrite) {}
    record Change(LocalDate month, String summary, List<Part> parts) {}
    /** @param low and @param high in 8 of 10 cases it ends between them; both null when there is too little to go by */
    record Forecast(LocalDate month, BigDecimal low, BigDecimal high, int months) {}

    private static final int MOST = 30, USUAL = 6;

    private final DSLContext db;
    private final Figures figures;
    private final Company.Current companies;
    private final com.modulyard.platform.reports.Careful careful;

    Reviews(DSLContext db, Figures figures, Company.Current companies, com.modulyard.platform.reports.Careful careful) {
        this.db = db;
        this.figures = figures;
        this.companies = companies;
        this.careful = careful;
    }

    @GetMapping("/api/figure-review")
    @Transactional(readOnly = true)
    public Review review(@RequestParam LocalDate month) {
        Actor.current().requireCompany();
        var first = month.withDayOfMonth(1);
        var latest = db.fetchSingle("SELECT max(month) FROM reports.review WHERE month <= ?::date", first).get(0, LocalDate.class);
        boolean canWrite = Actor.current().can(ReportsModule.TARGETS);
        if (latest == null) return new Review(first, false, null, figures.all().stream().limit(USUAL).map(f -> new Part(f.key(), null)).toList(), 0, canWrite);
        boolean saved = latest.equals(first);
        var rows = db.fetch("SELECT figure, note FROM reports.review WHERE month = ?::date ORDER BY position", latest);
        var parts = rows.stream().filter(r -> r.get(0) != null && figures.allowed(r.get(0, String.class))).map(r -> new Part(r.get(0, String.class), saved ? r.get(1, String.class) : null)).toList();
        int hidden = (int) rows.stream().filter(r -> r.get(0) != null && figures.known(r.get(0, String.class)) != null).count() - parts.size();
        // The summary may tell about any figure in it.
        var summary = !saved || hidden > 0 ? null : rows.stream().filter(r -> r.get(0) == null).map(r -> r.get(1, String.class)).filter(Objects::nonNull).findFirst().orElse(null);
        return new Review(first, saved, summary, parts, hidden, canWrite && hidden == 0);
    }

    @PutMapping("/api/figure-review")
    @Transactional
    public void write(@RequestBody Change change) {
        Actor.current().require(ReportsModule.TARGETS);
        if (change.month() == null) throw Problem.invalidField("month", "Choose a month.");
        var parts = change.parts() == null ? List.<Part>of() : change.parts();
        if (parts.isEmpty() || parts.size() > MOST) throw Problem.invalidField("parts", "Choose 1 to " + MOST + " figures.");
        var seen = new HashSet<String>();
        for (var p : parts) {
            figures.figure(p.figure());
            if (!seen.add(p.figure())) throw Problem.invalidField("parts", "A figure is here twice.");
        }
        var month = change.month().withDayOfMonth(1);
        for (var old : db.fetch("SELECT figure FROM reports.review WHERE month = ?::date AND figure IS NOT NULL", month).getValues(0, String.class))
            if (figures.known(old) != null && !figures.allowed(old)) throw Problem.conflict("This review has figures your role does not include, so you cannot change it.");
        db.execute("DELETE FROM reports.review WHERE month = ?::date", month);
        add(month, null, 0, change.summary());
        for (int i = 0; i < parts.size(); i++) add(month, parts.get(i).figure(), i + 1, parts.get(i).note());
    }

    private void add(LocalDate month, String figure, int position, String note) {
        var text = note == null || note.isBlank() ? null : note.strip();
        if (text != null && text.length() > 5000) throw Problem.invalidField("note", "Use at most 5,000 characters.");
        db.execute("INSERT INTO reports.review (company_id, month, figure, position, note, written_by) VALUES (?::uuid, ?::date, ?, ?, ?, ?::uuid)", Actor.current().requireCompany(), month, figure, position, text, Actor.current().userId());
    }

    // ---- what probably comes next

    /** For the month after this one, from the 12 months before it. */
    @GetMapping("/api/figures/{key}/forecast")
    Forecast forecast(@PathVariable String key, @RequestParam LocalDate after) {
        var figure = figures.figure(key);
        return careful.read(() -> {
            var next = after.withDayOfMonth(1).plusMonths(1);
            var today = companies.get().today();
            var values = new ArrayList<Double>();
            for (int i = 12; i >= 1; i--) {
                var from = next.minusMonths(i);
                var to = from.plusMonths(1).minusDays(1);
                // A month that is not over would pull everything down.
                if (!to.isBefore(today)) break;
                var value = figure.of(new Period(from, to));
                // Months before the company began say nothing.
                if (value != null && (!values.isEmpty() || value.signum() != 0)) values.add(value.doubleValue());
            }
            var range = range(values);
            if (range == null) return new Forecast(next, null, null, values.size());
            int decimals = figure.kind() == Kind.WHOLE_NUMBER ? 0 : 2;
            return new Forecast(next, BigDecimal.valueOf(range[0]).setScale(decimals, RoundingMode.FLOOR), BigDecimal.valueOf(range[1]).setScale(decimals, RoundingMode.CEILING), values.size());
        });
    }

    /** The one-sided 90% point of Student's t for 4 to 10 degrees of freedom: NIST/SEMATECH e-Handbook of Statistical Methods, table 1.3.6.7.2. */
    private static final double[] T = {1.533, 1.476, 1.440, 1.415, 1.397, 1.383, 1.372};

    /** A straight line through the months, with the 80% prediction interval around it. Null with fewer than 6 months. It knows nothing of seasons. */
    static double[] range(List<Double> values) {
        int n = values.size();
        if (n < 6 || n > 12) return null;
        double middle = (n - 1) / 2.0, mean = values.stream().mapToDouble(v -> v).average().orElseThrow(), xx = 0, xy = 0, left = 0;
        for (int i = 0; i < n; i++) {
            xx += (i - middle) * (i - middle);
            xy += (i - middle) * (values.get(i) - mean);
        }
        double slope = xy / xx;
        for (int i = 0; i < n; i++) left += Math.pow(values.get(i) - mean - slope * (i - middle), 2);
        double guess = mean + slope * (n - middle);
        double room = T[n - 6] * Math.sqrt(left / (n - 2)) * Math.sqrt(1 + 1.0 / n + (n - middle) * (n - middle) / xx);
        // What was never below zero is not expected to go there.
        boolean positive = values.stream().allMatch(v -> v >= 0);
        return new double[] {positive ? Math.max(0, guess - room) : guess - room, positive ? Math.max(0, guess + room) : guess + room};
    }
}
