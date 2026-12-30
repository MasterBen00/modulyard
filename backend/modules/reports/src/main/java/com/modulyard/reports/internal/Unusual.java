package com.modulyard.reports.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Period;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.insight.Watch.Finding;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Careful;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Compares last week with the 8 weeks before it, for every figure, and shows the strangest ones in the morning summary. */
@Component
class Unusual implements Jobs.Handler<Unusual.Week>, Daily {

    static final String KIND = "reports.unusual";
    private static final int WEEKS = 8, MOST = 10, KEPT_WEEKS = 26;

    record Week(LocalDate endsOn) {}
    private record Strange(String figure, BigDecimal value, BigDecimal usual, double away) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Jobs jobs;
    private final Figures figures;
    private final Careful careful;

    Unusual(DSLContext db, TransactionTemplate transaction, Jobs jobs, Figures figures, Careful careful) {
        this.db = db;
        this.transaction = transaction;
        this.jobs = jobs;
        this.figures = figures;
        this.careful = careful;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Week> payloadType() { return Week.class; }

    @Override
    public void run(LocalDate today) {
        var sunday = today.with(TemporalAdjusters.previous(DayOfWeek.SUNDAY));
        // The first one to write the week looks at it, so it is done once.
        if (db.execute("INSERT INTO reports.unusual_week (company_id, ends_on) VALUES (platform.current_company(), ?::date) ON CONFLICT DO NOTHING", sunday) == 0) return;
        db.execute("DELETE FROM reports.unusual_week WHERE ends_on < ?::date", sunday.minusWeeks(KEPT_WEEKS));
        jobs.add(KIND, new Week(sunday));
    }

    @Override
    public void run(Week week) {
        var found = new ArrayList<Strange>();
        for (var figure : figures.everything()) {
            try {
                var one = careful.read(() -> look(figure, week.endsOn()));
                if (one != null) found.add(one);
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(Unusual.class).warn("The figure {} could not be compared with other weeks: {}", figure.key(), e.toString());
            }
        }
        found.sort((a, b) -> Double.compare(b.away(), a.away()));
        transaction.executeWithoutResult(s -> found.stream().limit(MOST).forEach(o -> db.execute(
                "INSERT INTO reports.unusual (company_id, ends_on, figure, value, usual, away) VALUES (platform.current_company(), ?::date, ?, ?, ?, ?) ON CONFLICT DO NOTHING", week.endsOn(), o.figure(), o.value(), o.usual(), BigDecimal.valueOf(o.away()))));
    }

    private static Strange look(Figure figure, LocalDate last) {
        var value = figure.of(week(last));
        if (value == null) return null;
        var before = new ArrayList<BigDecimal>();
        for (int i = 1; i <= WEEKS; i++) {
            var one = figure.of(week(last.minusWeeks(i)));
            if (one == null) return null;
            before.add(one);
        }
        return strange(value, before) instanceof Strange s ? new Strange(figure.key(), s.value(), s.usual(), s.away()) : null;
    }

    /** Null when it is normal, or when most weeks before had nothing: a first sale is not strange. */
    static Strange strange(BigDecimal value, List<BigDecimal> before) {
        if (before.stream().filter(b -> b.signum() != 0).count() < WEEKS - 2 || Alerts.unusual(value, before) == null) return null;
        double middle = before.stream().mapToDouble(BigDecimal::doubleValue).average().orElseThrow();
        double usual = Math.sqrt(before.stream().mapToDouble(b -> Math.pow(b.doubleValue() - middle, 2)).sum() / (before.size() - 1));
        return new Strange(null, value, BigDecimal.valueOf(middle), Math.abs(value.doubleValue() - middle) / Math.max(usual, Math.abs(middle) / 10));
    }

    private static Period week(LocalDate last) { return new Period(last.minusDays(6), last); }

    /** Each person sees only the figures their role includes. */
    @Bean
    static Insights reportInsights(DSLContext db, ObjectProvider<Figures> figures, Company.Current companies) {
        return new Insights("reports", List.of(new Watch("reports.unusual", "Far from what is usual", Watch.Kind.UNUSUAL,
                "Last week, Monday to Sunday, compared with the 8 weeks before. It can be good news, a mistake in the records, or something to look into.", ReportsModule.UNUSUAL, day -> {
            var known = figures.getObject();
            var found = new ArrayList<Finding>();
            for (var row : db.fetch("SELECT figure, value, usual, ends_on FROM reports.unusual WHERE ends_on >= ?::date - 7 ORDER BY ends_on DESC, away DESC, figure", day)) {
                var key = row.get(0, String.class);
                if (!known.allowed(key) || found.stream().anyMatch(f -> f.link().endsWith("#" + key))) continue;
                var figure = known.known(key);
                BigDecimal value = row.get(1, BigDecimal.class), usual = row.get(2, BigDecimal.class);
                found.add(new Finding(figure.title() + ": " + shown(companies.get(), figure, value) + ", much " + (value.compareTo(usual) > 0 ? "more" : "less") + " than the usual " + shown(companies.get(), figure, usual), "/figures#" + key));
            }
            return found;
        })), List.of(), List.of(), null);
    }

    private static String shown(Company company, Figure figure, BigDecimal value) {
        return figure.kind() == Kind.MONEY ? company.money(value) : value.setScale(figure.kind() == Kind.WHOLE_NUMBER ? 0 : 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
