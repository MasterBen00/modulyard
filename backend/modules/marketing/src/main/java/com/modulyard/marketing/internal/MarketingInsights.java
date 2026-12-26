package com.modulyard.marketing.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.marketing.Marketing;
import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MarketingInsights {

    private static final String SEE = Marketing.CAMPAIGN + ".view";

    private static String day(String column) { return "(" + column + " AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))::date"; }

    private static Figure figure(DSLContext db, String key, String title, String about, Kind kind, Better better, String report, String sql, String moment) {
        return new Figure("marketing." + key, title, about, MarketingTypes.REPORTS, kind, better, false, "/reports/marketing." + report + "?from={from}&to={to}", between(db, sql + " AND " + day(moment) + " BETWEEN ?::date AND ?::date"));
    }

    @Bean
    Insights marketingInsight(DSLContext db) {
        return new Insights("marketing", List.of(
                new Watch("marketing.stopped", "Campaigns that wait for you", Watch.Kind.LATE, "They stopped by themselves, or somebody has to choose the winner of a test. Open one to see what to do.", SEE, day -> Watch.rows(db, Marketing.CAMPAIGN, """
                        SELECT name || ': ' || coalesce(stop_reason, 'choose the winner'), id FROM marketing.campaign WHERE archived_at IS NULL AND (state IN ('PAUSED', 'DRAFT') AND stop_reason IS NOT NULL OR state = 'CHOOSING' AND choose_at IS NULL) ORDER BY id DESC""")),
                new Watch("marketing.brand", "Brand files you may soon not use", Watch.Kind.LATE, "The licence ends in 14 days or less. Renew it, or take the file out of your campaigns and pages.", com.modulyard.marketing.Marketing.BRAND_ASSET + ".edit", day -> Watch.rows(db, com.modulyard.marketing.Marketing.BRAND_ASSET,
                        "SELECT name || ', until ' || use_until, id FROM marketing.brand_asset WHERE archived_at IS NULL AND use_until <= ?::date + 14 ORDER BY use_until, id", day)),
                new Watch("marketing.posts", "Social posts that should be out", Watch.Kind.LATE, "Their day has passed. Post them and say so, or give them another day.", Marketing.POST + ".view", day -> Watch.rows(db, Marketing.POST,
                        "SELECT name || ', ' || post_on, id FROM marketing.post WHERE archived_at IS NULL AND state <> 'POSTED' AND post_on < ?::date ORDER BY post_on, id", day)),
                new Watch("marketing.stuck", "Campaigns that do not move", Watch.Kind.LATE, "Nothing was sent for a day although people are waiting. Pause it and continue it, and look at the background work.", SEE, day -> Watch.rows(db, Marketing.CAMPAIGN, """
                        SELECT name, id FROM marketing.campaign WHERE archived_at IS NULL AND worked_at < now() - interval '1 day' AND (state = 'SENDING' OR state = 'SCHEDULED' AND send_at < now() - interval '1 day') ORDER BY id DESC""")),
                new Watch("marketing.bounces", "Campaigns with a lot of mail that came back", Watch.Kind.UNUSUAL, "More than 5 in 100 came back in the last two weeks. Old or bought address lists do that, and mail providers then trust you less.", SEE, day -> Watch.rows(db, Marketing.CAMPAIGN, """
                        SELECT c.name || ': ' || count(m.bounced_at) || ' of ' || count(*), c.id FROM marketing.campaign c JOIN marketing.message m ON m.campaign_id = c.id WHERE c.started_at > now() - interval '14 days' AND (m.sent_at IS NOT NULL OR m.state = 'FAILED')
                         GROUP BY c.id HAVING count(m.bounced_at) >= 3 AND count(m.bounced_at) * 20 > count(*) ORDER BY c.id DESC""")),
                new Watch("marketing.answers", "Form answers nobody has answered", Watch.Kind.LATE, "They came more than 2 days ago and are still new. Answer them, then mark them as answered.", Marketing.ENTRY + ".view", day -> Watch.rows(db, Marketing.ENTRY,
                        "SELECT e.name || ', ' || f.name, e.id FROM marketing.entry e JOIN marketing.form f ON f.id = e.form_id WHERE e.state = 'NEW' AND e.archived_at IS NULL AND " + day("e.created_at") + " < ?::date - 2 ORDER BY e.created_at, e.id", day))),
                List.of(
                        figure(db, "sent", "Campaign mails sent", "Mails of campaigns that were handed to the mail server in these days.", Kind.WHOLE_NUMBER, Better.NEITHER, "campaigns", "SELECT count(*) FROM marketing.message WHERE sent_at IS NOT NULL", "sent_at"),
                        figure(db, "click_rate", "Clicked %", "Of the people whose mail was sent in these days and did not come back, how many pressed a link. Programs that check links do not count.", Kind.DECIMAL, Better.MORE, "campaigns", "SELECT round(100.0 * count(clicked_at) / nullif(count(*), 0), 1) FROM marketing.message WHERE sent_at IS NOT NULL AND bounced_at IS NULL", "sent_at").asAverage(),
                        figure(db, "left", "People who left", "Addresses that stopped all campaign mail in these days.", Kind.WHOLE_NUMBER, Better.LESS, "permissions", "SELECT count(DISTINCT consent_id) FROM marketing.consent_event WHERE what = 'LEFT'", "at"),
                        figure(db, "permissions", "New permissions", "Addresses that said yes to mail in these days, by a form or written down by hand.", Kind.WHOLE_NUMBER, Better.MORE, "permissions", "SELECT count(DISTINCT consent_id) FROM marketing.consent_event WHERE what = 'GAVE'", "at"),
                        figure(db, "answers", "Form answers", "Answers that came in through forms in these days.", Kind.WHOLE_NUMBER, Better.MORE, "sources", "SELECT count(*) FROM marketing.entry WHERE archived_at IS NULL", "created_at")),
                List.of(
                        new Undo(Marketing.CAMPAIGN, r -> switch (r.text("state")) {
                            case "SCHEDULED" -> Step.by("unschedule", "Nothing is sent. The campaign is a draft again.");
                            case "SENDING", "CHOOSING", "PAUSED" -> Step.by("stop", "Nobody else gets it. Mail that already left cannot be called back.", "The rest of the audience");
                            case "SENT", "STOPPED" -> Step.never("Mail that was sent cannot be called back. Send a short correction to the same audience instead.");
                            default -> null;
                        }),
                        new Undo(Marketing.CONSENT, r -> r.is("blocked", "BOUNCE") ? Step.by("unblock", "The address can get mail again.") : r.is("state", "LEFT") ? Step.never("Only the person can come back, with a form or the page that every mail links to.") : null),
                        new Undo(Marketing.ENTRY, r -> r.is("state", "DONE") ? Step.by("reopen", "The answer is new again.") : null)),
                new Dashboard("Marketing", List.of(number("marketing.sent"), number("marketing.click_rate"), number("marketing.permissions"), number("marketing.left"), report("marketing.campaigns", "TABLE", Map.of()), trend("marketing.answers", "BAR"), report("marketing.sources", "BAR", Map.of()), trend("marketing.permissions", "LINE"))));
    }
}
