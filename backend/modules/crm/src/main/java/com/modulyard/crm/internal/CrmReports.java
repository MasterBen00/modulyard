package com.modulyard.crm.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.crm.Crm;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class CrmReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field PIPELINE = Field.link("pipeline", "Pipeline", Crm.PIPELINE);
    private static final Field OWNER = Field.link("owner", "Owner", Field.MEMBER);

    private final DSLContext db;
    private final Company.Current companies;

    CrmReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    private static String deal(Object id) { return "/r/" + Crm.DEAL + "/" + id; }

    private static BigDecimal percent(long part, long all) {
        return all == 0 ? null : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(all), 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal amount(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }

    @Bean
    Report crmPipeline() {
        return new Report("crm.pipeline", "Pipeline", "Open deals in each stage now. Open a stage to see its deals.", CrmTypes.REPORTS, List.of(PIPELINE, OWNER), a -> {
            int decimals = Company.decimals(companies.get().currencyCode());
            var sheet = sheet(text("Stage"), number("Deals"), money("Value"), money("Weighted by chance"), number("Average days here"));
            long count = 0;
            BigDecimal value = BigDecimal.ZERO, weighted = BigDecimal.ZERO;
            UUID pipeline = null;
            for (var r : db.fetch("SELECT p.id, p.name, s.id, s.label, count(d.id), coalesce(sum(d.value), 0), coalesce(sum(round(d.value * d.chance / 100, " + decimals + ")), 0), round(avg(extract(epoch FROM now() - v.entered_at) / 86400), 1)" + """
                      FROM crm.pipeline p JOIN crm.stage s ON s.pipeline_id = p.id LEFT JOIN crm.deal d ON d.stage_id = s.id AND d.state = 'OPEN' AND d.archived_at IS NULL AND (?::uuid IS NULL OR d.owner_id = ?::uuid)
                      LEFT JOIN crm.stage_visit v ON v.deal_id = d.id AND v.left_at IS NULL
                     WHERE (?::uuid IS NULL OR p.id = ?::uuid) GROUP BY p.id, s.id HAVING count(d.id) > 0 OR (p.archived_at IS NULL AND s.archived_at IS NULL) ORDER BY p.position, p.id, s.position, s.id""", a.link("owner"), a.link("owner"), a.link("pipeline"), a.link("pipeline"))) {
                if (!r.get(0).equals(pipeline)) sheet.heading(r.get(1, String.class));
                pipeline = r.get(0, UUID.class);
                sheet.row(1, "/reports/crm.forecast?stage=" + r.get(2) + (a.link("owner") == null ? "" : "&owner=" + a.link("owner")), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7));
                count += r.get(4, Long.class);
                value = value.add(r.get(5, BigDecimal.class));
                weighted = weighted.add(r.get(6, BigDecimal.class));
            }
            return sheet.total("Total", count, value, weighted, null).done();
        });
    }

    @Bean
    Report crmForecast() {
        return new Report("crm.forecast", "Forecast", "What open deals may bring, by the month they are expected. Weighted means value times chance. Leave a question empty to see everything.", CrmTypes.REPORTS, List.of(
                Field.choice("ahead", "How far ahead", "1", "This month", "3", "3 months", "6", "6 months", "12", "12 months"), PIPELINE, Field.link("stage", "Stage", Crm.STAGE), OWNER), a -> {
            var company = companies.get();
            var today = company.today();
            var ahead = a.text("ahead") == null ? null : today.withDayOfMonth(1).plusMonths(Integer.parseInt(a.text("ahead")));
            var sheet = sheet(text("Deal"), text("Customer"), text("Stage"), text("Owner"), date("Expected on"), money("Value"), number("Chance %"), money("Weighted"));
            BigDecimal value = BigDecimal.ZERO, weighted = BigDecimal.ZERO, allValue = BigDecimal.ZERO, allWeighted = BigDecimal.ZERO;
            String part = null;
            // Every total is added up from the rows above it, so they cannot differ.
            for (var r : db.fetch("""
                    SELECT d.id, d.name, c.name, s.name, u.name, d.expected_on, d.value, d.chance FROM crm.deal d JOIN contacts.contact c ON c.id = d.contact_id JOIN crm.stage s ON s.id = d.stage_id LEFT JOIN platform.app_user u ON u.id = d.owner_id
                     WHERE d.state = 'OPEN' AND d.archived_at IS NULL AND (?::uuid IS NULL OR d.pipeline_id = ?::uuid) AND (?::uuid IS NULL OR d.stage_id = ?::uuid) AND (?::uuid IS NULL OR d.owner_id = ?::uuid) AND (?::date IS NULL OR d.expected_on < ?::date)
                     ORDER BY d.expected_on NULLS LAST, d.id""", a.link("pipeline"), a.link("pipeline"), a.link("stage"), a.link("stage"), a.link("owner"), a.link("owner"), ahead, ahead)) {
                var on = r.get(5, LocalDate.class);
                var next = on == null ? "No expected date" : on.isBefore(today) ? "The date has passed" : on.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH));
                if (!next.equals(part)) {
                    if (part != null) sheet.total("Total, " + part, null, null, null, null, value, null, weighted);
                    sheet.heading(part = next);
                    value = weighted = BigDecimal.ZERO;
                }
                var worth = amount(r.get(6, BigDecimal.class));
                var likely = worth.multiply(r.get(7, BigDecimal.class)).divide(BigDecimal.valueOf(100), Company.decimals(company.currencyCode()), RoundingMode.HALF_UP);
                sheet.row(1, deal(r.get(0)), r.get(1), r.get(2), r.get(3), r.get(4), on, r.get(6), r.get(7), likely);
                value = value.add(worth);
                weighted = weighted.add(likely);
                allValue = allValue.add(worth);
                allWeighted = allWeighted.add(likely);
            }
            if (part != null) sheet.total("Total, " + part, null, null, null, null, value, null, weighted);
            if (ahead != null) sheet.note("Deals with no expected date are left out. Leave How far ahead empty to see them.");
            return sheet.total("Total", null, null, null, null, allValue, null, allWeighted).done();
        });
    }

    @Bean
    Report crmConversion() {
        return new Report("crm.conversion", "Conversion", "How many leads become deals, and how many deals go on from each stage.", CrmTypes.REPORTS, List.of(FROM, TO, PIPELINE), a -> {
            var zone = companies.get().timeZone().getId();
            var sheet = sheet(text("Step"), number("Came in"), number("Went on"), number("Went on %"), number("Average days"));
            var leads = db.fetchSingle("SELECT count(*), count(*) FILTER (WHERE state = 'CONVERTED'), round(avg(closed_on - (created_at AT TIME ZONE ?)::date) FILTER (WHERE state = 'CONVERTED'), 1) FROM crm.lead WHERE archived_at IS NULL AND (created_at AT TIME ZONE ?)::date BETWEEN ?::date AND ?::date", zone, zone, a.date("from"), a.date("to"));
            if (a.link("pipeline") == null) sheet.heading("Leads").row(1, null, "Leads added", leads.get(0), leads.get(1), percent(leads.get(1, Long.class), leads.get(0, Long.class)), leads.get(2));
            UUID pipeline = null;
            // A deal counts once for each stage it entered in these days, and went on when it later reached a further stage or was won.
            for (var r : db.fetch("""
                    WITH came AS (SELECT v.deal_id, v.stage_id, min(v.entered_at) AS first, sum(extract(epoch FROM coalesce(v.left_at, now()) - v.entered_at)) / 86400 AS days FROM crm.stage_visit v JOIN crm.deal d ON d.id = v.deal_id
                                   WHERE d.archived_at IS NULL AND (v.entered_at AT TIME ZONE ?)::date BETWEEN ?::date AND ?::date GROUP BY 1, 2)
                    SELECT p.id, p.name, s.label, count(k.deal_id), count(k.deal_id) FILTER (WHERE d.state = 'WON' OR EXISTS (SELECT 1 FROM crm.stage_visit n JOIN crm.stage t ON t.id = n.stage_id WHERE n.deal_id = k.deal_id AND n.entered_at > k.first AND t.pipeline_id = s.pipeline_id AND t.position > s.position)), round(avg(k.days), 1)
                      FROM crm.stage s JOIN crm.pipeline p ON p.id = s.pipeline_id LEFT JOIN came k ON k.stage_id = s.id LEFT JOIN crm.deal d ON d.id = k.deal_id
                     WHERE (?::uuid IS NULL OR p.id = ?::uuid) GROUP BY p.id, s.id HAVING count(k.deal_id) > 0 OR (p.archived_at IS NULL AND s.archived_at IS NULL) ORDER BY p.position, p.id, s.position, s.id""", zone, a.date("from"), a.date("to"), a.link("pipeline"), a.link("pipeline"))) {
                if (!r.get(0).equals(pipeline)) sheet.heading(r.get(1, String.class));
                pipeline = r.get(0, UUID.class);
                sheet.row(1, null, r.get(2), r.get(3), r.get(4), percent(r.get(4, Long.class), r.get(3, Long.class)), r.get(5));
            }
            var closed = db.fetchSingle("SELECT count(*), count(*) FILTER (WHERE state = 'WON'), round(avg(closed_on - (created_at AT TIME ZONE ?)::date), 1) FROM crm.deal WHERE state <> 'OPEN' AND archived_at IS NULL AND closed_on BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR pipeline_id = ?::uuid)", zone, a.date("from"), a.date("to"), a.link("pipeline"), a.link("pipeline"));
            return sheet.heading("Closed deals").row(1, "/reports/crm.reasons?from=" + a.date("from") + "&to=" + a.date("to"), "Closed, and won", closed.get(0), closed.get(1), percent(closed.get(1, Long.class), closed.get(0, Long.class)), closed.get(2)).done();
        });
    }

    @Bean
    Report crmSources() {
        return new Report("crm.sources", "Sources", "Where leads and deals came from, for those added in these days.", CrmTypes.REPORTS, List.of(FROM, TO), a -> {
            var zone = companies.get().timeZone().getId();
            var sheet = sheet(text("Source"), number("Leads"), number("Converted"), number("Converted %"), number("Deals"), number("Won"), money("Open value"), money("Won value"));
            long leads = 0, converted = 0, deals = 0, won = 0;
            BigDecimal open = BigDecimal.ZERO, value = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    WITH l AS (SELECT source_id, count(*) AS n, count(*) FILTER (WHERE state = 'CONVERTED') AS done FROM crm.lead WHERE archived_at IS NULL AND (created_at AT TIME ZONE ?)::date BETWEEN ?::date AND ?::date GROUP BY 1),
                         d AS (SELECT source_id, count(*) AS n, count(*) FILTER (WHERE state = 'WON') AS won, coalesce(sum(value) FILTER (WHERE state = 'OPEN'), 0) AS open, coalesce(sum(value) FILTER (WHERE state = 'WON'), 0) AS value FROM crm.deal WHERE archived_at IS NULL AND (created_at AT TIME ZONE ?)::date BETWEEN ?::date AND ?::date GROUP BY 1)
                    SELECT coalesce(s.name, 'No source'), coalesce(l.n, 0), coalesce(l.done, 0), coalesce(d.n, 0), coalesce(d.won, 0), coalesce(d.open, 0), coalesce(d.value, 0) FROM (SELECT source_id FROM l UNION SELECT source_id FROM d) x
                      LEFT JOIN crm.source s ON s.id = x.source_id LEFT JOIN l ON l.source_id IS NOT DISTINCT FROM x.source_id LEFT JOIN d ON d.source_id IS NOT DISTINCT FROM x.source_id ORDER BY 7 DESC, 2 DESC, 1""", zone, a.date("from"), a.date("to"), zone, a.date("from"), a.date("to"))) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), percent(r.get(2, Long.class), r.get(1, Long.class)), r.get(3), r.get(4), r.get(5), r.get(6));
                leads += r.get(1, Long.class);
                converted += r.get(2, Long.class);
                deals += r.get(3, Long.class);
                won += r.get(4, Long.class);
                open = open.add(r.get(5, BigDecimal.class));
                value = value.add(r.get(6, BigDecimal.class));
            }
            return sheet.total("Total", leads, converted, percent(converted, leads), deals, won, open, value).done();
        });
    }

    @Bean
    Report crmActivity() {
        return new Report("crm.activity", "Activity", "Calls, meetings, emails and notes that were done, for each person.", CrmTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Person"), number("Calls"), number("Meetings"), number("Emails"), number("Notes"), number("All"));
            long[] totals = new long[5];
            for (var r : db.fetch("""
                    SELECT coalesce(u.name, 'Nobody'), count(*) FILTER (WHERE a.kind = 'CALL'), count(*) FILTER (WHERE a.kind = 'MEETING'), count(*) FILTER (WHERE a.kind = 'EMAIL'), count(*) FILTER (WHERE a.kind = 'NOTE'), count(*)
                      FROM crm.activity a LEFT JOIN platform.app_user u ON u.id = a.owner_id WHERE a.done AND a.archived_at IS NULL AND a.date BETWEEN ?::date AND ?::date GROUP BY a.owner_id, u.name ORDER BY 6 DESC, 1""", a.date("from"), a.date("to"))) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
                for (int i = 0; i < 5; i++) totals[i] += r.get(i + 1, Long.class);
            }
            return sheet.total("Total", totals[0], totals[1], totals[2], totals[3], totals[4]).done();
        });
    }

    @Bean
    Report crmReasons() {
        return new Report("crm.reasons", "Won and lost", "Closed deals with the reason that was given.", CrmTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Deal"), text("Customer"), text("Owner"), date("Closed on"), money("Value"), text("Note"));
            BigDecimal value = BigDecimal.ZERO;
            String part = null;
            for (var r : db.fetch("""
                    SELECT d.state, coalesce(r.name, 'No reason given'), d.id, d.name, c.name, u.name, d.closed_on, d.value, d.close_note FROM crm.deal d JOIN contacts.contact c ON c.id = d.contact_id LEFT JOIN crm.reason r ON r.id = d.reason_id LEFT JOIN platform.app_user u ON u.id = d.owner_id
                     WHERE d.state <> 'OPEN' AND d.archived_at IS NULL AND d.closed_on BETWEEN ?::date AND ?::date ORDER BY d.state DESC, 2, d.closed_on, d.id""", a.date("from"), a.date("to"))) {
                var next = (r.get(0).equals("WON") ? "Won: " : "Lost: ") + r.get(1);
                if (!next.equals(part)) {
                    if (part != null) sheet.total("Total", null, null, null, value, null);
                    sheet.heading(part = next);
                    value = BigDecimal.ZERO;
                }
                sheet.row(1, deal(r.get(2)), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
                value = value.add(amount(r.get(7, BigDecimal.class)));
            }
            if (part != null) sheet.total("Total", null, null, null, value, null);
            return sheet.done();
        });
    }

    @Bean
    Report crmAttention() {
        return new Report("crm.attention", "Deals that need attention", "Open deals with no next step, or where nothing happened for a while.", CrmTypes.REPORTS, List.of(PIPELINE, OWNER), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Deal"), text("Customer"), text("Owner"), text("Why"), date("Last activity"), money("Value"));
            for (var r : db.fetch("WITH now_there AS (SELECT ?::date AS today, ?::text AS zone) SELECT d.id, d.name, c.name, u.name, d.value, p.idle_days, " + Deals.NO_NEXT_STEP + ", " + Deals.LAST_ACTIVITY + """
                      FROM crm.deal d CROSS JOIN now_there JOIN crm.pipeline p ON p.id = d.pipeline_id JOIN contacts.contact c ON c.id = d.contact_id LEFT JOIN platform.app_user u ON u.id = d.owner_id
                     WHERE d.state = 'OPEN' AND d.archived_at IS NULL AND (?::uuid IS NULL OR p.id = ?::uuid) AND (?::uuid IS NULL OR d.owner_id = ?::uuid) ORDER BY 8, d.id""", today, companies.get().timeZone().getId(), a.link("pipeline"), a.link("pipeline"), a.link("owner"), a.link("owner"))) {
                var alerts = Deals.alerts(r.get(6, Boolean.class), r.get(7, LocalDate.class), r.get(5, Integer.class), today);
                if (!alerts.isEmpty()) sheet.row(0, deal(r.get(0)), r.get(1), r.get(2), r.get(3), String.join(". ", alerts), r.get(7), r.get(4));
            }
            return sheet.done();
        });
    }
}
