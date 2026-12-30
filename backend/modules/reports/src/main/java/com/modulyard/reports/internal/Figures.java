package com.modulyard.reports.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Period;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Careful;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The business figures of every module, their history and their targets. */
@RestController
@RequestMapping("/api/figures")
class Figures {

    record View(String key, String module, String title, String about, Kind kind, Figure.Better better, boolean onDay, boolean average) {}
    /** @param target for the months of the period, or null; @param before and yearBefore null when there is nothing to compare with */
    record Value(LocalDate from, LocalDate to, BigDecimal value, LocalDate beforeFrom, LocalDate beforeTo, BigDecimal before, BigDecimal yearBefore, BigDecimal target, String link, OffsetDateTime madeAt) {}
    record Point(LocalDate from, LocalDate to, BigDecimal value, BigDecimal before) {}
    record Trend(String step, List<Point> points, OffsetDateTime madeAt) {}
    record Target(@NotNull(message = "Choose a figure.") String figure, @NotNull(message = "Choose a month.") LocalDate month, BigDecimal amount) {}

    private final Map<String, Figure> figures = new LinkedHashMap<>();
    private final Map<String, String> modules = new LinkedHashMap<>();
    private final Company.Current companies;
    private final Careful careful;
    private final DSLContext db;

    Figures(ObjectProvider<Insights> insights, Company.Current companies, Careful careful, DSLContext db) {
        insights.stream().forEach(i -> i.figures().forEach(f -> {
            if (figures.put(f.key(), f) != null) throw new IllegalStateException("Two figures are called " + f.key());
            modules.put(f.key(), i.module());
        }));
        this.companies = companies;
        this.careful = careful;
        this.db = db;
    }

    /** A figure is about everything, so it needs access to everything behind it. */
    boolean allowed(String key) {
        var figure = figures.get(key);
        return figure != null && Actor.current().scopeOf(figure.permission()).equals(Optional.of(Scope.ALL));
    }

    java.util.Collection<Figure> everything() { return figures.values(); }

    /** Null when no module has it any more. */
    Figure known(String key) { return figures.get(key); }

    Figure figure(String key) {
        if (!figures.containsKey(key)) throw Problem.notFound();
        if (!allowed(key)) throw Problem.notAllowed("Your role does not include this figure.");
        return figures.get(key);
    }

    @GetMapping
    List<View> all() {
        Actor.current().requireCompany();
        return figures.values().stream().filter(f -> allowed(f.key())).map(f -> new View(f.key(), modules.get(f.key()), f.title(), f.about(), f.kind(), f.better(), f.onDay(), f.average())).toList();
    }

    @GetMapping("/{key}/value")
    Value value(@PathVariable String key, @RequestParam(required = false) String preset, @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        var figure = figure(key);
        return careful.read(() -> {
            var span = Periods.of(preset, from, to, companies.get());
            var before = span.before();
            var link = figure.link() == null ? null : figure.link().replace("{from}", span.from().toString()).replace("{to}", span.to().toString());
            return new Value(span.from(), span.to(), figure.of(span.period()), before.from(), before.to(), figure.of(before.period()), figure.of(span.yearBefore().period()), target(figure, span), link, com.modulyard.platform.reports.ReportsCopy.moment());
        });
    }

    /** Whole months count, so the target of a month that is not over is the one to reach by its end. */
    private BigDecimal target(Figure figure, Periods.Span span) {
        var last = span.to().withDayOfMonth(1);
        var first = figure.onDay() || figure.average() ? last : span.from().withDayOfMonth(1);
        var row = db.fetchSingle("SELECT sum(amount), count(*) FROM reports.target WHERE figure = ? AND month BETWEEN ?::date AND ?::date", figure.key(), first, last);
        // With a month missing the sum would look like an easy target.
        return row.get(1, Long.class) == ChronoUnit.MONTHS.between(first, last) + 1 ? row.get(0, BigDecimal.class) : null;
    }

    @GetMapping("/{key}/trend")
    Trend trend(@PathVariable String key, @RequestParam(required = false) String preset, @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        var figure = figure(key);
        return careful.read(() -> {
            var span = Periods.of(preset, from, to, companies.get());
            long days = ChronoUnit.DAYS.between(span.from(), span.to()) + 1;
            var step = days <= 31 ? "DAY" : days <= 100 ? "WEEK" : days <= 1100 ? "MONTH" : "YEAR";
            var points = new ArrayList<Point>();
            for (var day = Periods.start(step, span.from()); !day.isAfter(span.to()); day = Periods.next(step, day)) {
                var start = day.isBefore(span.from()) ? span.from() : day;
                var end = Periods.next(step, day).minusDays(1);
                if (end.isAfter(span.to())) end = span.to();
                var earlier = span.months() > 0 ? new Period(start.minusMonths(span.months()), end.plusDays(1).minusMonths(span.months()).minusDays(1)) : new Period(start.minusDays(span.days()), end.minusDays(span.days()));
                // The 31st has no partner in a shorter month.
                points.add(new Point(start, end, figure.of(new Period(start, end)), earlier.to().isBefore(earlier.from()) ? null : figure.of(earlier)));
            }
            return new Trend(step, points, com.modulyard.platform.reports.ReportsCopy.moment());
        });
    }

    @GetMapping("/targets")
    @Transactional(readOnly = true)
    public List<Target> targets(@RequestParam LocalDate from, @RequestParam LocalDate to) {
        Actor.current().requireCompany();
        return db.resultQuery("SELECT figure, month, amount FROM reports.target WHERE month BETWEEN ?::date AND ?::date ORDER BY figure, month", from, to)
                .fetch(r -> new Target(r.get(0, String.class), r.get(1, LocalDate.class), r.get(2, BigDecimal.class))).stream().filter(t -> allowed(t.figure())).toList();
    }

    /** Without an amount the target is removed. */
    @PutMapping("/targets")
    @Transactional
    public void setTarget(@Valid @RequestBody Target target) {
        Actor.current().require(ReportsModule.TARGETS);
        figure(target.figure());
        var month = target.month().withDayOfMonth(1);
        if (target.amount() == null) db.execute("DELETE FROM reports.target WHERE figure = ? AND month = ?::date", target.figure(), month);
        else db.execute("INSERT INTO reports.target (company_id, figure, month, amount) VALUES (?::uuid, ?, ?::date, ?) ON CONFLICT (company_id, figure, month) DO UPDATE SET amount = excluded.amount",
                Actor.current().companyId(), target.figure(), month, target.amount());
    }
}
