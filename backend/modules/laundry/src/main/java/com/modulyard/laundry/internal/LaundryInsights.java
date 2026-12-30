package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;
import static com.modulyard.laundry.internal.LaundryTypes.REPORTS;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class LaundryInsights {

    @Bean Insights laundryFigures(DSLContext db) {
        return new Insights("laundry", List.of(
                new Watch("laundry.late", "Late laundry orders", Watch.Kind.LATE, "These orders are past their promised day.", REPORTS,
                        d -> Watch.rows(db, TICKET, "SELECT t.number,t.id FROM laundry.ticket t WHERE " + LaundryReports.LATE + " ORDER BY t.promised_on", d)),
                new Watch("laundry.waiting", "Laundry still here", Watch.Kind.CHECK, "These orders have been ready for a while.", REPORTS,
                        d -> Watch.rows(db, TICKET, "SELECT t.number,t.id FROM laundry.ticket t WHERE " + LaundryReports.UNCOLLECTED + " ORDER BY t.ready_on", d)),
                new Watch("laundry.loss", "Missing laundry", Watch.Kind.CHECK, "These pieces need to be found or written off.", REPORTS,
                        d -> Watch.rows(db, PIECE, "SELECT tag,id FROM laundry.piece WHERE missing AND NOT written_off ORDER BY tag")),
                new Watch("laundry.claim_open", "Open laundry claims", Watch.Kind.CHECK, "These claims need a decision.", REPORTS,
                        d -> Watch.rows(db, CLAIM, "SELECT name,id FROM laundry.claim WHERE decision = 'OPEN' ORDER BY opened_on"))),
                List.of(
                        new Figure("laundry.charged", "Counter charges", "Charges on orders taken in this time.", REPORTS, Kind.MONEY, Better.MORE, false,
                                "/reports/laundry.turnover?from={from}&to={to}", between(db, "SELECT coalesce(sum(total),0) FROM laundry.ticket WHERE taken_on BETWEEN ?::date AND ?::date")),
                        new Figure("laundry.tags", "Laundry tags", "Tagged pieces and bags taken in this time.", REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false,
                                "/reports/laundry.turnover?from={from}&to={to}", between(db, "SELECT coalesce(sum(piece_count),0) FROM laundry.ticket WHERE taken_on BETWEEN ?::date AND ?::date"))),
                List.of(),
                new Dashboard("Laundry", List.of(number("laundry.charged"), number("laundry.tags"), report("laundry.late", "TABLE", Map.of()), report("laundry.uncollected", "TABLE", Map.of()))));
    }
}
