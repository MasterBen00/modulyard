package com.modulyard.pos.internal;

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
import com.modulyard.pos.Pos;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PosInsights {

    private static final String BETWEEN = "?from={from}&to={to}";

    @Bean
    Insights tillInsights(DSLContext db) {
        return new Insights("pos", List.of(
                Watch.forQueue("pos.stock_pending", "Receipts awaiting stock movement", Watch.Kind.UNUSUAL,
                        "Open the saved receipt, correct the stock problem and run the stock movement again.", Pos.SALE,
                        day -> Watch.scopedRows(db, Pos.SALE, "s", """
                                SELECT s.number || coalesce(' · ' || s.goods_problem, ''), s.id
                                FROM pos.sale s WHERE s.goods = 'WAITING'
                                """, "s.sold_at, s.id")),
                Watch.forQueue("pos.settlement", "Shift settlement differences", Watch.Kind.UNUSUAL,
                        "Open the shift to explain the difference or review an explanation.", Pos.SHIFT,
                        day -> Watch.scopedRows(db, Pos.SHIFT, "s", """
                                SELECT s.name || CASE WHEN e.explanation IS NULL THEN ' · Needs explanation' ELSE ' · Awaiting review' END, s.id
                                FROM pos.shift s
                                LEFT JOIN pos.shift_settlement e ON e.company_id = s.company_id AND e.shift_id = s.id AND e.revision = s.settlement_revision
                                WHERE s.state = 'CLOSED' AND e.reviewed_at IS NULL AND EXISTS (
                                    SELECT 1 FROM pos.shift_settlement_amount a
                                    WHERE a.company_id = s.company_id AND a.shift_id = s.id AND a.expected <> a.counted)
                                """, "s.closed_at DESC, s.id")),
                new Watch("pos.check", "Till sales somebody should check", Watch.Kind.CHECK, "They were kept because the customer had already left. Open one, read why, and press Checked.", Pos.SALE + ".view", day -> Watch.rows(db, Pos.SALE,
                        "SELECT number || ': ' || to_check, id FROM pos.sale WHERE to_check IS NOT NULL ORDER BY sold_at")),
                new Watch("pos.card_payment", "Card payments without a receipt", Watch.Kind.CHECK, "A customer paid on the card reader, and the sale was not finished. Give it back to the card, or say that you dealt with it.", Pos.CARD_PAYMENT + ".view", day -> Watch.rows(db, Pos.CARD_PAYMENT, """
                        SELECT p.name || ', ' || t.name, p.id FROM pos.card_payment p JOIN pos.till t ON t.id = p.till_id
                         WHERE p.state = 'PAID' AND p.refund_of_id IS NULL AND p.sale_id IS NULL AND NOT p.settled AND p.asked_at < now() - interval '15 minutes'
                           AND NOT EXISTS (SELECT 1 FROM pos.card_payment b WHERE b.refund_of_id = p.id) ORDER BY p.asked_at""")),
                new Watch("pos.card_refund", "Money that did not go back to a card", Watch.Kind.CHECK, "Open it, read why, and try again. Or give the money back in another way and say that you dealt with it.", Pos.CARD_PAYMENT + ".view", day -> Watch.rows(db, Pos.CARD_PAYMENT,
                        "SELECT name || coalesce(': ' || problem, ''), id FROM pos.card_payment WHERE refund_of_id IS NOT NULL AND state = 'FAILED' AND NOT settled ORDER BY asked_at")),
                new Watch("pos.goods", "Sold goods that are still in stock", Watch.Kind.CHECK, "The stock could not be changed. It is tried again each morning. Correct the stock, then press Take from stock now.", Pos.SALE + ".view", day -> Watch.rows(db, Pos.SALE,
                        "SELECT number || coalesce(': ' || goods_problem, ''), id FROM pos.sale WHERE goods = 'WAITING' AND sold_at < now() - interval '10 minutes' ORDER BY sold_at")),
                new Watch("pos.layaway", "Kept goods nobody collected", Watch.Kind.LATE, "Call the customer. Keep the goods longer, or cancel at the till and give the deposit back.", Pos.LAYAWAY + ".view", day -> Watch.rows(db, Pos.LAYAWAY,
                        "SELECT l.number || ', ' || n.name || ', kept until ' || l.keep_until, l.id FROM pos.layaway l JOIN contacts.contact n ON n.id = l.contact_id JOIN platform.company c ON c.id = l.company_id WHERE l.state = 'OPEN' AND l.keep_until < (now() AT TIME ZONE c.time_zone)::date ORDER BY l.keep_until")),
                new Watch("pos.open", "Shifts that were never closed", Watch.Kind.LATE, "Count the cash and close the shift.", Pos.SHIFT + ".view", day -> Watch.rows(db, Pos.SHIFT,
                        "SELECT s.name || ', open since ' || to_char(s.opened_at AT TIME ZONE c.time_zone, 'YYYY-MM-DD HH24:MI'), s.id FROM pos.shift s JOIN platform.company c ON c.id = s.company_id WHERE s.state = 'OPEN' AND s.opened_at < now() - interval '16 hours' ORDER BY s.opened_at")),
                new Watch("pos.difference", "Cash that was not right this week", Watch.Kind.UNUSUAL, "Open the shift to see each receipt and cash movement.", Pos.SHIFT + ".view", day -> Watch.rows(db, Pos.SHIFT,
                        "SELECT name || ': ' || CASE WHEN difference > 0 THEN difference || ' too much' ELSE -difference || ' missing' END, id FROM pos.shift WHERE state = 'CLOSED' AND difference <> 0 AND closed_at > now() - interval '7 days' ORDER BY abs(difference) DESC"))),
                List.of(
                        new Figure("pos.sales", "Till sales", "What the tills sold in these days, before tax and less what came back.", PosTypes.REPORTS, Kind.MONEY, Better.MORE, false, "/reports/pos.sales" + BETWEEN, between(db, PosReports.SOLD + "SELECT sum(net) FROM sold")),
                        new Figure("pos.receipts", "Receipts", "How many sales the tills made in these days, without returns.", PosTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/pos.sales" + BETWEEN, between(db, "SELECT count(*) FROM pos.sale WHERE total >= 0 AND date BETWEEN ?::date AND ?::date")),
                        new Figure("pos.average", "Average receipt", "What a customer pays on average, with tax. Returns do not count.", PosTypes.REPORTS, Kind.MONEY, Better.MORE, false, "/reports/pos.sales" + BETWEEN, between(db, "SELECT round(avg(total), 2) FROM pos.sale WHERE total > 0 AND date BETWEEN ?::date AND ?::date")).asAverage(),
                        new Figure("pos.margin", "Till margin", "Till sales less the cost of the goods. An item without a cost counts as all margin.", PosTypes.MARGIN, Kind.MONEY, Better.MORE, false, "/reports/pos.margin" + BETWEEN, between(db, PosReports.SOLD + "SELECT sum(net) - sum(coalesce(cost, 0)) FROM sold"))),
                List.of(new Undo(Pos.SALE, r -> Step.never("A finished sale never changes. Take the goods back at the till with this receipt number.")),
                        new Undo(Pos.CASH_MOVE, r -> Step.never("Move the cash the other way at the till, with a note.")),
                        new Undo(Pos.SHIFT, r -> r.is("state", "CLOSED") ? Step.never("A closed shift stays closed. Open the till again for new sales.") : null)),
                new Dashboard("Shop", List.of(number("pos.sales"), number("pos.receipts"), number("pos.average"), number("pos.margin"), trend("pos.sales", "BAR"), report("pos.sales", "BAR", Map.of("by", "HOUR")), report("pos.sales", "BAR", Map.of("by", "ITEM")),
                        report("pos.payments", "BAR", Map.of()))));
    }
}
