package com.modulyard.website.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.website.Website.*;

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
class WebsiteInsights {

    private static final String SEE = STORE_ORDER + ".view";
    private static final String NAMED = "SELECT o.number || ', ' || o.name || ', ' || to_char(o.date, 'FMDD Mon'), o.id FROM website.store_order o WHERE o.archived_at IS NULL AND ";

    @Bean
    Insights websiteFigures(DSLContext db) {
        return new Insights("website", List.of(
                new Watch("website.late", "Online orders not sent yet", Watch.Kind.LATE, "The order can go out, but it is still here after 3 days. Finish its delivery, or tell the customer.", SEE, day -> Watch.rows(db, STORE_ORDER, NAMED
                        + "o.state = 'OPEN' AND o.ready_on IS NULL AND o.date < ?::date - 3 ORDER BY o.date, o.id", day)),
                new Watch("website.review", "Online orders to look at first", Watch.Kind.CHECK, "One of your rules found something. Look at the order before it goes out, then press It is good, or cancel it.", STORE_ORDER + ".edit", day -> Watch.rows(db, STORE_ORDER,
                        "SELECT number || ', ' || name || ': ' || replace(review_why, chr(10), ', '), id FROM website.store_order WHERE review = 'WAITING' AND state IN ('WAITING', 'OPEN') AND archived_at IS NULL ORDER BY id")),
                new Watch("website.refunds", "Money to give back", Watch.Kind.UNPAID, "The customer paid, but the order was cancelled. Open it and give the money back.", WebsiteTypes.MONEY, day -> Watch.rows(db, STORE_ORDER, NAMED
                        + "o.state IN ('CANCELLED', 'EXPIRED') AND o.receipt_id IS NOT NULL AND o.refund_id IS NULL AND o.date <= ?::date ORDER BY o.date, o.id", day)),
                new Watch("website.cash", "Cash orders without a payment", Watch.Kind.UNPAID, "The order went out more than 7 days ago and the cash is not recorded. Ask who brought it.", WebsiteTypes.MONEY, day -> Watch.rows(db, STORE_ORDER, NAMED
                        + "o.state = 'SENT' AND o.pay = 'CASH' AND o.paid_on IS NULL AND o.total > 0 AND o.sent_on < ?::date - 7 ORDER BY o.sent_on, o.id", day)),
                new Watch("website.not_billed", "Sent but no invoice", Watch.Kind.CHECK, "The online order went out, but it has no invoice. Open its sales order and make one.", SEE, day -> Watch.rows(db, STORE_ORDER, NAMED + """
                        o.state = 'SENT' AND o.total > 0 AND o.sent_on < ?::date AND EXISTS (SELECT 1 FROM website.site s WHERE s.invoices) AND NOT EXISTS (SELECT 1 FROM accounting.order_link l JOIN accounting.invoice i ON i.id = l.document_id WHERE l.order_id = o.order_id AND l.way = 'BILLED' AND i.state <> 'DRAFT') ORDER BY o.sent_on, o.id""", day)),
                new Watch("website.messages", "Messages from the website", Watch.Kind.CHECK, "Somebody wrote to you more than a day ago. Answer, and mark it as done.", MESSAGE + ".view", day -> Watch.rows(db, MESSAGE,
                        "SELECT m.title || ', ' || to_char(m.date, 'FMDD Mon'), m.id FROM website.message m WHERE m.state = 'NEW' AND m.archived_at IS NULL AND m.date < ?::date ORDER BY m.date, m.id", day)),
                new Watch("website.questions", "Questions about products", Watch.Kind.CHECK, "Somebody asked about a product more than a day ago. Write the answer and send it.", QUESTION + ".view", day -> Watch.rows(db, QUESTION,
                        "SELECT q.title || ', ' || to_char(q.date, 'FMDD Mon'), q.id FROM website.question q WHERE q.state = 'NEW' AND q.archived_at IS NULL AND q.date < ?::date ORDER BY q.date, q.id", day)),
                new Watch("website.buyers", "Businesses that want to buy", Watch.Kind.CHECK, "They asked for access to the online store. Let them buy, or say no.", com.modulyard.website.Website.BUYER + ".edit", day -> Watch.rows(db, com.modulyard.website.Website.BUYER,
                        "SELECT b.business || ', ' || b.name, b.id FROM website.buyer b WHERE b.state = 'WAITING' AND b.archived_at IS NULL AND b.date <= ?::date ORDER BY b.date, b.id", day)),
                new Watch("website.sellers", "Businesses that want to sell", Watch.Kind.CHECK, "They asked to sell in your store. Let them sell, or say no.", com.modulyard.website.Website.SELLER + ".edit", day -> Watch.rows(db, com.modulyard.website.Website.SELLER,
                        "SELECT s.name, s.id FROM website.seller s WHERE s.state = 'WAITING' AND s.archived_at IS NULL AND s.date <= ?::date ORDER BY s.date, s.id", day)),
                new Watch("website.troubles", "Troubles with sellers", Watch.Kind.CHECK, "A customer says that something is wrong. Read what the seller answers, and decide.", com.modulyard.website.Website.DISPUTE + ".edit", day -> Watch.rows(db, com.modulyard.website.Website.DISPUTE,
                        "SELECT d.title, d.id FROM website.dispute d WHERE d.state = 'OPEN' AND d.archived_at IS NULL AND d.date <= ?::date ORDER BY d.date, d.id", day)),
                new Watch("website.seller_late", "Sellers who are late", Watch.Kind.LATE, "The order was made more than 3 days ago and the seller did not send it. Ask them.", com.modulyard.website.Website.SELLER_ORDER + ".view", day -> Watch.rows(db, com.modulyard.website.Website.SELLER_ORDER,
                        "SELECT o.title, o.id FROM website.seller_order o WHERE o.state = 'TO_SEND' AND o.archived_at IS NULL AND o.date < ?::date - 3 ORDER BY o.date, o.id", day)),
                new Watch("website.no_picture", "Products without a picture", Watch.Kind.CHECK, "The product is for sale online, but customers see no picture of it.", PRODUCT + ".view", day -> Watch.rows(db, PRODUCT,
                        "SELECT p.name, p.id FROM website.product p WHERE p.online AND p.archived_at IS NULL AND cardinality(p.pictures) = 0 AND p.created_at::date < ?::date ORDER BY p.name, p.id", day))),
                List.of(
                        new Figure("website.visitors", "Visitors", "People who looked at the website on these days, counted once a day.", WebsiteTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/website.visits?from={from}&to={to}",
                                between(db, "SELECT coalesce(sum(visitors), 0) FROM website.visit WHERE path = '" + Visits.ALL + "' AND day BETWEEN ?::date AND ?::date")),
                        new Figure("website.orders", "Online orders", "Orders from the store on these days, without the cancelled ones.", WebsiteTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/website.result?from={from}&to={to}",
                                between(db, "SELECT count(*) FROM website.store_order WHERE " + WebsiteReports.SOLD + " AND date BETWEEN ?::date AND ?::date")),
                        new Figure("website.sold", "Sold online", "What the store's orders of these days are worth, with tax and delivery, without the cancelled ones.", WebsiteTypes.REPORTS, Kind.MONEY, Better.MORE, false, "/reports/website.best?from={from}&to={to}",
                                between(db, "SELECT coalesce(sum(total), 0) FROM website.store_order WHERE " + WebsiteReports.SOLD + " AND date BETWEEN ?::date AND ?::date")),
                        new Figure("website.to_send", "Online orders to send", "Orders that can go out now.", SEE, Kind.WHOLE_NUMBER, Better.LESS, true, "/r/website.store_order?filters=%5B%7B%22field%22%3A%22state%22%2C%22operator%22%3A%22is%22%2C%22value%22%3A%22OPEN%22%7D%5D",
                                Figure.on(db, "SELECT count(*) FROM website.store_order WHERE archived_at IS NULL AND state = 'OPEN' AND date <= ?::date"))),
                List.of(
                        new Undo(STORE_ORDER, r -> switch (r.text("state")) {
                            case "WAITING", "OPEN" -> Step.by("cancel", "The order and its sales order are cancelled, and the customer gets an email.", "The goods are free for others again", "A coupon can be used again", "If it is paid, give the money back after that");
                            case "SENT" -> Step.never("It left already. Take the goods back with a return on the sales order, which makes a credit note.");
                            default -> StoreOrders.canRefund(r) ? Step.by("refund", "The customer gets the money back.") : Step.never("The customer was told that it ended. They can order again.");
                        }),
                        new Undo(PAGE, r -> switch (r.text("state")) {
                            case "LIVE" -> Step.by("offline", "Visitors do not see this page any more. You can publish it again.");
                            case "CHANGED" -> Step.by("drop", "The page is again what visitors see now. Your changes are lost.");
                            default -> Step.never("Visitors do not see this page. Archive it if you do not need it.");
                        }),
                        new Undo(MESSAGE, r -> r.is("state", "DONE") ? Step.by("again", "It is on the list of new messages again.") : Step.never("Nothing was done with it yet."))),
                new Dashboard("Website", List.of(number("website.visitors"), number("website.orders"), number("website.sold"), number("website.to_send"), trend("website.visitors", "LINE"), trend("website.sold", "BAR"),
                        report("website.best", "BAR", Map.of()), report("website.visits", "BAR", Map.of()))));
    }
}
