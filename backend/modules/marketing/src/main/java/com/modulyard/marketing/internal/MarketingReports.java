package com.modulyard.marketing.internal;

import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.marketing.Marketing;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.platform.reports.Report.Answers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Result;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MarketingReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final String OPENS = "Opened is an estimate: many mail programs load pictures by themselves, and others never do.";

    private final DSLContext db;
    private final Company.Current companies;
    private final Income income;

    MarketingReports(DSLContext db, Company.Current companies, Income income) {
        this.db = db;
        this.companies = companies;
        this.income = income;
    }

    /** Runs with the company's time zone as z.zone and the chosen days as z.first and z.last. */
    private Result<Record> ask(Answers a, String sql) {
        return db.fetch("WITH z AS (SELECT zone, coalesce(first, '-infinity') AS first, coalesce(last, 'infinity') AS last FROM (SELECT ?::text AS zone, ?::date AS first, ?::date AS last) x) " + sql, companies.get().timeZone().getId(), a.date("from"), a.date("to"));
    }

    private static String inside(String moment) { return " (" + moment + " AT TIME ZONE z.zone)::date BETWEEN z.first AND z.last "; }

    static BigDecimal percent(long part, long all) { return all == 0 ? null : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(all), 1, RoundingMode.HALF_UP); }

    @Bean
    Report marketingCampaigns() {
        return new Report("marketing.campaigns", "Campaign results", "What each campaign reached, what it cost and what it brought.", MarketingTypes.REPORTS, List.of(FROM, TO), a -> {
            var earned = income.all();
            var sheet = sheet(text("Campaign"), number("Sent"), number("Delivered"), number("Clicked"), number("Clicked, %"), number("Replied"), number("Left"), number("Opened, estimate"), number("Form answers"), number("Leads"), money("Cost"), money("Income"), money("Income less cost"))
                    .note("Campaigns that started in these days. Delivered means it did not come back. Clicked, replied and left count people, not presses. " + OPENS + " " + earned.about());
            var rows = ask(a, """
                    SELECT c.id, c.name, count(m.id) FILTER (WHERE m.sent_at IS NOT NULL), count(m.id) FILTER (WHERE m.sent_at IS NOT NULL AND m.bounced_at IS NULL), count(m.clicked_at), count(m.replied_at), count(m.left_at), count(coalesce(m.opened_at, m.clicked_at)),
                      (SELECT count(*) FROM marketing.entry e WHERE e.campaign_id = c.id AND e.archived_at IS NULL), (SELECT count(DISTINCT e.lead_id) FROM marketing.entry e WHERE e.campaign_id = c.id AND e.archived_at IS NULL), c.cost
                      FROM z, marketing.campaign c LEFT JOIN marketing.message m ON m.campaign_id = c.id WHERE c.started_at IS NOT NULL AND""" + inside("c.started_at") + "GROUP BY c.id ORDER BY c.started_at DESC, c.id LIMIT 1000");
            var sums = new long[8];
            BigDecimal costs = null, incomes = null;
            for (var r : rows) {
                var cost = r.get(10, BigDecimal.class);
                var earning = earned.from() == null ? null : earned.amounts().getOrDefault(r.get(0, UUID.class), BigDecimal.ZERO);
                sheet.row(0, "/r/" + Marketing.CAMPAIGN + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), percent(r.get(4, Long.class), r.get(3, Long.class)), r.get(5), r.get(6), r.get(7), r.get(8), r.get(9), cost, earning, left(earning, cost));
                for (int i = 0; i < 8; i++) sums[i] += r.get(i + 2, Long.class);
                costs = Report.sum(costs, cost);
                incomes = Report.sum(incomes, earning);
            }
            return sheet.total("Total", sums[0], sums[1], sums[2], percent(sums[2], sums[1]), sums[3], sums[4], sums[5], sums[6], sums[7], costs, incomes, left(incomes, costs)).done();
        });
    }

    @Bean
    Report marketingCredit() {
        return new Report("marketing.credit", "Which campaign gets the credit", "The same income, counted in four ways, when customers used several campaigns before they bought.", MarketingTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Campaign"), money("Used last"), money("Used first"), money("Shared evenly"), money("Newer counts more"));
            var ways = java.util.stream.Stream.of("LAST", "FIRST", "EVEN", "NEWER").map(income::all).toList();
            var sums = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var c : db.fetch("SELECT c.id, c.name FROM marketing.campaign c WHERE c.id = ANY(?::uuid[]) ORDER BY c.started_at DESC NULLS LAST, c.id", (Object) ways.stream().flatMap(w -> w.amounts().keySet().stream()).distinct().toArray(UUID[]::new))) {
                var row = ways.stream().map(w -> w.amounts().getOrDefault(c.get(0, UUID.class), BigDecimal.ZERO)).toList();
                for (int i = 0; i < 4; i++) sums[i] = sums[i].add(row.get(i));
                sheet.row(0, "/r/" + Marketing.CAMPAIGN + "/" + c.get(0), c.get(1), row.get(0), row.get(1), row.get(2), row.get(3));
            }
            var used = income.all();
            return sheet.total("Total", sums[0], sums[1], sums[2], sums[3]).note(used.about() + " That is the way the other reports use; change it in the marketing settings. Newer counts more: a campaign used a week later weighs twice as much.").done();
        });
    }

    @Bean
    Report marketingEffect() {
        return new Report("marketing.effect", "What campaigns really bring", "People who got a campaign next to people who were kept apart, in the 30 days after it began.", MarketingTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Campaign"), number("Got it"), number("Bought, %"), money("For each person"), number("Kept apart"), number("Bought, %"), money("For each person"), money("Brought by the campaign"));
            for (var c : income.compare()) {
                BigDecimal with = each(c.with()), without = each(c.without());
                sheet.row(0, "/r/" + Marketing.CAMPAIGN + "/" + c.campaign(), c.name(), c.with().people(), percent(c.with().buyers(), c.with().people()), with, c.without().people(), percent(c.without().buyers(), c.without().people()), without,
                        with == null || without == null ? null : with.subtract(without).multiply(BigDecimal.valueOf(c.with().people())));
            }
            return sheet.note("Only campaigns where a part of the people got nothing, and only for those who may see all invoices. Invoices are without tax. With fewer than some hundred people in each group, a difference can be chance.").done();
        });
    }

    private static BigDecimal each(Income.Group g) { return g.people() == 0 ? null : g.amount().divide(BigDecimal.valueOf(g.people()), 2, RoundingMode.HALF_UP); }

    @Bean
    Report marketingContribution() {
        return new Report("marketing.contribution", "Campaign contribution", "Posted invoices and credits for the send and holdout groups in the 30 days after a campaign starts.", MarketingTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Campaign"), text("Audience"), number("People"), money("Billed excl. tax"), money("Credits excl. tax"),
                    money("Net sales"), money("Estimated product cost"), money("Estimated margin"), money("Campaign spend"), money("Estimated contribution"));
            for (var campaign : income.contributions()) {
                contribution(sheet, campaign, "Sent", campaign.sent(), campaign.spend());
                contribution(sheet, campaign, "Holdout", campaign.holdout(), BigDecimal.ZERO);
            }
            return sheet.note("The figures use posted invoices and credits for contacts in each group. Product costs use today's item and pack costs. Estimates require permission to see product costs and a cost for every billed line. Contribution is estimated margin less recorded campaign spend.").done();
        });
    }

    private static void contribution(Report.Sheet sheet, Income.CampaignContribution campaign, String label, Income.Contribution group, BigDecimal spend) {
        sheet.row(0, "/r/" + Marketing.CAMPAIGN + "/" + campaign.campaign(), campaign.name(), label, group.people(),
                group.billed(), group.credited(), group.net(), group.linesWithoutCost() == 0 ? group.cost() : null,
                group.margin(), spend, group.margin() == null ? null : group.margin().subtract(spend == null ? BigDecimal.ZERO : spend));
    }

    private static BigDecimal left(BigDecimal income, BigDecimal cost) { return income == null ? null : cost == null ? income : income.subtract(cost); }

    @Bean
    Report marketingSources() {
        return new Report("marketing.sources", "Where form answers come from", "Which forms, campaigns and links bring people.", MarketingTypes.REPORTS, List.of(FROM, TO, Field.choice("by", "Add up by", "SOURCE", "Source", "FORM", "Form", "CAMPAIGN", "Campaign").startingWith("SOURCE")), a -> {
            var by = a.text("by") == null ? "SOURCE" : a.text("by");
            var name = switch (by) {
                case "FORM" -> "(SELECT f.name FROM marketing.form f WHERE f.id = e.form_id)";
                case "CAMPAIGN" -> "coalesce((SELECT c.name FROM marketing.campaign c WHERE c.id = e.campaign_id), 'No campaign')";
                default -> "coalesce(e.source, 'Not known')";
            };
            var sheet = sheet(text(switch (by) { case "FORM" -> "Form"; case "CAMPAIGN" -> "Campaign"; default -> "Source"; }), number("Answers"), number("People"), number("Ticked the permission"), number("Leads"), number("Not answered yet"));
            var sql = ", count(*), count(DISTINCT e.contact_id), count(*) FILTER (WHERE e.agreed), count(DISTINCT e.lead_id), count(*) FILTER (WHERE e.state = 'NEW') FROM z, marketing.entry e WHERE e.archived_at IS NULL AND" + inside("e.created_at");
            for (var r : ask(a, "SELECT " + name + sql + "GROUP BY 1 ORDER BY 2 DESC, 1 LIMIT 1000")) sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            var all = ask(a, "SELECT 'All'" + sql).getFirst();
            return sheet.total("All", all.get(1), all.get(2), all.get(3), all.get(4), all.get(5)).done();
        });
    }

    @Bean
    Report marketingPermissions() {
        return new Report("marketing.permissions", "Permissions", "Who may get mail: how many said yes, left or were blocked, month by month.", MarketingTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Month"), number("Said yes"), number("Left"), number("Blocked, mail came back"), number("Blocked, marked as spam"));
            var counts = "count(*) FILTER (WHERE e.what = 'GAVE'), count(*) FILTER (WHERE e.what = 'LEFT'), count(*) FILTER (WHERE e.what = 'BOUNCED'), count(*) FILTER (WHERE e.what = 'COMPLAINED') FROM z, marketing.consent_event e WHERE" + inside("e.at");
            for (var r : ask(a, "SELECT to_char(e.at AT TIME ZONE z.zone, 'YYYY-MM'), " + counts + "AND e.what IN ('GAVE', 'LEFT', 'BOUNCED', 'COMPLAINED') GROUP BY 1 ORDER BY 1")) sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4));
            var all = ask(a, "SELECT " + counts).getFirst();
            var now = db.fetchSingle("SELECT count(*) FROM marketing.consent WHERE state = 'ALLOWED' AND blocked IS NULL AND archived_at IS NULL").get(0, Long.class);
            return sheet.total("Total", all.get(0), all.get(1), all.get(2), all.get(3)).note(now + (now == 1 ? " address" : " addresses") + " can get mail today.").done();
        });
    }

    @Bean
    Report marketingEvents() {
        return new Report("marketing.events", "Events", "How many people registered for each event, and how many came.", MarketingTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Event"), text("Day"), number("Seats"), number("Registered"), number("On the waiting list"), number("Cancelled"), number("Came"), number("Came, %"));
            for (var r : ask(a, "SELECT e.name, to_char(e.starts_at AT TIME ZONE z.zone, 'YYYY-MM-DD'), e.seats, count(g.id) FILTER (WHERE g.state IN ('COMING', 'CAME')), count(g.id) FILTER (WHERE g.state = 'WAITING'), count(g.id) FILTER (WHERE g.state = 'CANCELLED'), count(g.id) FILTER (WHERE g.state = 'CAME')"
                    + " FROM z CROSS JOIN marketing.event e LEFT JOIN marketing.guest g ON g.event_id = e.id AND g.archived_at IS NULL WHERE" + inside("e.starts_at") + "AND e.archived_at IS NULL AND e.state = 'PLANNED' GROUP BY e.id, z.zone ORDER BY e.starts_at, e.id")) {
                long registered = r.get(3, Long.class), came = r.get(6, Long.class);
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), registered, r.get(4), r.get(5), came, registered == 0 ? null : java.math.BigDecimal.valueOf(100 * came).divide(java.math.BigDecimal.valueOf(registered), 1, java.math.RoundingMode.HALF_UP));
            }
            return sheet.done();
        });
    }
}
