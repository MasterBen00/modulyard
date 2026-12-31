package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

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
class CharityInsights {

    @Bean
    Insights charityFigures(DSLContext db) {
        var see = CharityTypes.REPORTS;
        var got = " FROM charity.gift g WHERE " + CharityReports.GOT;
        return new Insights("charity", List.of(
                new Watch("charity.thank", "Gifts without a thank you", Watch.Kind.LATE, "They came more than three days ago. Call or write, then say so on the gift.", GIFT + ".edit", d -> Watch.rows(db, GIFT, "SELECT g.number || ', ' || g.name, g.id FROM charity.gift g WHERE g.archived_at IS NULL AND g.state = 'RECEIVED' AND g.thanked_on IS NULL AND g.date < ?::date - 3 ORDER BY g.amount DESC, g.id", d)),
                new Watch("charity.expected", "Gifts that did not come", Watch.Kind.CHECK, "They were promised more than two weeks ago. Look at your bank, or let them go.", GIFT + ".edit", d -> Watch.rows(db, GIFT, "SELECT g.number || ', ' || g.name, g.id FROM charity.gift g WHERE g.archived_at IS NULL AND g.state = 'EXPECTED' AND g.due_on < ?::date - 14 ORDER BY g.due_on, g.id", d)),
                new Watch("charity.refused", "Regular gifts with a problem", Watch.Kind.CHECK, "The card was refused, or the payment service did not keep it.", PROMISE + ".edit", d -> Watch.rows(db, PROMISE, "SELECT p.name, p.id FROM charity.promise p WHERE p.archived_at IS NULL AND p.state <> 'ENDED' AND p.trouble IS NOT NULL ORDER BY p.amount DESC, p.id")),
                new Watch("charity.funds", "Funds below zero", Watch.Kind.LATE, "More went out than came in. Move money from general purposes, or look at the costs.", see, d -> Watch.rows(db, FUND, """
                        WITH moved AS MATERIALIZED (SELECT l.cost_centre_id, sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)) AS amount FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED'
                          JOIN accounting.account a ON a.id = l.account_id AND a.kind IN ('INCOME', 'OTHER_INCOME', 'EXPENSE', 'COST_OF_SALES') WHERE l.cost_centre_id IS NOT NULL GROUP BY 1)
                        SELECT f.name, f.id FROM charity.fund f WHERE f.archived_at IS NULL AND f.opening + coalesce((SELECT m.amount FROM moved m WHERE m.cost_centre_id = f.cost_centre_id), 0) < 0 ORDER BY f.name""")),
                new Watch("charity.grants", "Reports and answers for grants", Watch.Kind.CHECK, "Due within two weeks: something we owe, or the last day to ask.", GRANT + ".edit", d -> Watch.rows(db, GRANT, "SELECT g.name, g.id FROM charity.grant_won g WHERE g.archived_at IS NULL AND (g.state = 'IDEA' AND g.ask_until <= ?::date + 14 OR g.state = 'WON' AND EXISTS (SELECT 1 FROM charity.grant_task t WHERE t.parent_id = g.id AND t.done_on IS NULL AND t.due_on <= ?::date + 14)) ORDER BY g.name, g.id", d, d)),
                new Watch("charity.help", "Requests for help that wait", Watch.Kind.LATE, "Somebody asked more than three days ago, or it is time to look again.", HELP + ".edit", d -> Watch.rows(db, HELP, "SELECT h.number || ', ' || h.name, h.id FROM charity.help h WHERE h.archived_at IS NULL AND (h.state = 'ASKED' AND h.created_at < now() - interval '3 days' OR h.again_on <= ?::date AND h.state = 'AGREED') ORDER BY h.id", d)),
                new Watch("charity.boxes", "Boxes to empty", Watch.Kind.CHECK, "They stand out there longer than planned.", BOX + ".edit", d -> Watch.rows(db, BOX, "SELECT b.name || coalesce(', ' || b.place, ''), b.id FROM charity.box b WHERE b.archived_at IS NULL AND b.state = 'OUT' AND greatest(b.out_on, b.counted_on) + b.days <= ?::date ORDER BY b.name, b.id", d)),
                new Watch("charity.shifts", "Times without enough people", Watch.Kind.CHECK, "They start within a week.", SHIFT + ".edit", d -> Watch.rows(db, SHIFT, "SELECT s.name, s.id FROM charity.shift s WHERE s.archived_at IS NULL AND s.state = 'OPEN' AND s.coming < s.needed AND s.starts_at BETWEEN now() AND now() + interval '7 days' ORDER BY s.starts_at, s.id")),
                new Watch("charity.checks", "Background checks that end", Watch.Kind.CHECK, "Within a month, or already.", VOLUNTEER + ".edit", d -> Watch.rows(db, VOLUNTEER, "SELECT v.name, v.id FROM charity.volunteer v WHERE v.archived_at IS NULL AND v.state = 'ACTIVE' AND v.checked_until <= ?::date + 30 ORDER BY v.checked_until, v.id", d))),
                List.of(
                        new Figure("charity.gifts", "Gifts", "Money and things that came in this time, without what was given back.", see, Kind.MONEY, Better.MORE, false, "/reports/charity.months?from={from}&to={to}", between(db, "SELECT coalesce(sum(g.amount), 0)" + got)),
                        new Figure("charity.people", "Givers", "People and organisations that gave in this time.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/charity.givers?from={from}&to={to}", between(db, "SELECT count(DISTINCT g.contact_id)" + got)),
                        new Figure("charity.given", "Help given", "Money and the worth of things and time.", see, Kind.MONEY, Better.MORE, false, "/reports/charity.help?from={from}&to={to}", between(db, "SELECT coalesce(sum(v.amount), 0) FROM charity.given v WHERE v.state = 'GIVEN' AND v.date BETWEEN ?::date AND ?::date")),
                        new Figure("charity.volunteered", "Hours of volunteers", "Written down in this time.", see, Kind.DECIMAL, Better.MORE, false, "/reports/charity.hours?from={from}&to={to}", between(db, "SELECT coalesce(sum(s.hours), 0) FROM charity.signup s JOIN charity.shift h ON h.id = s.shift_id WHERE s.state = 'CAME' AND h.starts_at::date BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(GIFT, r -> r.is("state", "RECEIVED") ? Step.never("Choose \"Give it back\" on its page. The money and the books follow.") : r.is("state", "EXPECTED") ? Step.by("cancel", "It is not expected any more.") : Step.never("Write down a new gift.")),
                        new Undo(PROMISE, r -> r.is("state", "ACTIVE") ? Step.by("pause", "No gift is asked for until it goes on.") : r.is("state", "PAUSED") ? Step.by("resume", "It goes on with the next day it is due.") : Step.never("Start a new regular gift.")),
                        new Undo(APPEAL, r -> r.is("state", "OPEN") ? Step.by("close", "Nobody can give to it any more. The gifts stay.") : Step.by("open", "People can give to it.")),
                        new Undo(GIVEN, r -> r.is("state", "GIVEN") ? Step.by("undo", "The books are put right. Get the money or things back yourself.") : Step.never("Give it again on the request."))),
                new Dashboard("Charity", List.of(number("charity.gifts"), number("charity.people"), number("charity.given"), number("charity.volunteered"), trend("charity.gifts", "BAR"), report("charity.funds", "TABLE", Map.of()), report("charity.appeals", "TABLE", Map.of()))));
    }
}
