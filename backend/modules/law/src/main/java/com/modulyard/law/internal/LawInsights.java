package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;
import static com.modulyard.law.internal.LawTypes.*;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Scope;
import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class LawInsights {
    @Bean Insights lawInsights(DSLContext db) {
        var hours = Figure.between(db, """
                SELECT coalesce(round(sum(w.minutes)::numeric / 60, 2), 0)
                FROM law.work w JOIN law.matter m ON m.id = w.matter_id
                WHERE m.archived_at IS NULL AND w.kind = 'TIME' AND w.date BETWEEN ?::date AND ?::date
                """);
        var opened = Figure.between(db, "SELECT count(*)::numeric FROM law.matter WHERE archived_at IS NULL AND opened_on BETWEEN ?::date AND ?::date");
        return new Insights("law", List.of(
                Watch.forRecords("law.due", "Dates to check", Watch.Kind.LATE, "A deadline or hearing is coming up or has passed.", MATTER,
                        day -> Watch.scopedRows(db, MATTER, "m", """
                        SELECT m.number || ': ' || d.name, m.id FROM law.diary d JOIN law.matter m ON m.id = d.matter_id
                        WHERE m.archived_at IS NULL AND d.state = 'OPEN' AND d.warning_on <= ?::date
                        """, "d.due_on, d.id", day)),
                Watch.forRecords("law.retention", "Files to review", Watch.Kind.CHECK, "The day to review how long this file is kept has passed.", MATTER,
                        day -> Watch.scopedRows(db, MATTER, "m", """
                        SELECT m.number || ' ' || m.name, m.id FROM law.matter m
                        WHERE m.archived_at IS NULL AND m.state = 'CLOSED' AND m.kept_until <= ?::date
                        """, "m.kept_until, m.id", day))),
                List.of(new Figure("law.logged_hours", "Hours worked", "Actual hours recorded on matters you can see.", REPORTS, Kind.DECIMAL, Figure.Better.NEITHER, false,
                                "/reports/law.hours?from={from}&to={to}", p -> all() ? hours.apply(p) : null),
                        new Figure("law.opened", "Matters opened", "Matters opened in this period.", REPORTS, Kind.WHOLE_NUMBER, Figure.Better.NEITHER, false,
                                "/reports/law.fields", p -> all() ? opened.apply(p) : null)),
                List.of(), new Dashboard("Law office", List.of(number("law.logged_hours"), number("law.opened"),
                report("law.progress", "TABLE", Map.of()), report("law.unpaid", "TABLE", Map.of()))));
    }

    private static boolean all() { return Actor.current().scopeOf(VIEW).orElse(null) == Scope.ALL; }
}
