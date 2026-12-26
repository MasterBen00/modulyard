package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.ORDER;
import static com.modulyard.sales.Sales.QUOTE;

import com.modulyard.contacts.PortalPart;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Quotes, orders and returns, as a customer sees them after signing in. */
@Configuration
class PortalSales {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Notifications notifications;
    private final History history;

    PortalSales(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Notifications notifications, History history) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.notifications = notifications;
        this.history = history;
    }

    private String money(BigDecimal n) { return companies.get().currencyCode() + " " + companies.get().money(n); }
    private void tell(Rec about, String text, String type, UUID id) { if (about.get("ownerId") != null) notifications.remind(Notifications.Kind.ALERT, List.of(about.link("ownerId")), text, type, id); }

    @Bean
    PortalPart portalQuotes() {
        return new PortalPart() {
            @Override public About about() { return new About("quotes", "Quotes", "sales", 10); }
            @Override public List<Item> items(UUID contact) {
                var today = companies.get().today();
                return db.resultQuery("SELECT id, number, title, date, valid_until, total, state FROM sales.quote WHERE contact_id = ?::uuid AND state IN ('READY', 'ACCEPTED', 'DECLINED', 'EXPIRED') AND archived_at IS NULL ORDER BY date DESC, id DESC LIMIT 100", contact).fetch(r -> {
                    var state = r.get(6, String.class);
                    var until = r.get(4, LocalDate.class);
                    boolean open = state.equals("READY") && (until == null || !until.isBefore(today));
                    return new Item(r.get(0, UUID.class), r.get(1, String.class) + (r.get(2) == null ? "" : ", " + r.get(2)), r.get(3, LocalDate.class), money(r.get(5, BigDecimal.class)), open ? "Waits for your answer" : switch (state) { case "ACCEPTED" -> "Accepted"; case "DECLINED" -> "Declined"; default -> "Ended"; },
                            open, open && until != null ? List.of("Valid until " + companies.get().date(until)) : List.of(), QUOTE, List.of());
                });
            }
        };
    }

    @Bean
    PortalPart portalOrders() {
        return new PortalPart() {
            @Override public About about() { return new About("orders", "Orders", "sales", 20); }
            @Override public List<Item> items(UUID contact) {
                return db.resultQuery("""
                        SELECT o.id, o.number, o.date, o.promised_on, o.total, o.state, o.reference, (SELECT coalesce(sum(l.quantity), 0) FROM sales.sales_order_line l WHERE l.parent_id = o.id), (SELECT coalesce(sum(l.delivered), 0) FROM sales.sales_order_line l WHERE l.parent_id = o.id)
                          FROM sales.sales_order o WHERE o.contact_id = ?::uuid AND o.state IN ('CONFIRMED', 'DONE', 'CANCELLED') AND o.archived_at IS NULL ORDER BY o.date DESC, o.id DESC LIMIT 100""", contact).fetch(r -> {
                    var state = r.get(5, String.class);
                    boolean cancelled = state.equals("CANCELLED"), some = r.get(8, BigDecimal.class).signum() > 0, all = r.get(8, BigDecimal.class).compareTo(r.get(7, BigDecimal.class)) >= 0;
                    var about = new ArrayList<String>();
                    if (r.get(6) != null) about.add("Your number " + r.get(6));
                    if (state.equals("CONFIRMED") && !all && r.get(3) != null) about.add("Promised for " + companies.get().date(r.get(3, LocalDate.class)));
                    var acts = new ArrayList<Act>(List.of(new Act("again", "Order again", List.of(new Ask("note", "Anything that is different this time?", "LONG", false, null)))));
                    if (some && !cancelled) acts.add(new Act("return", "Send something back", List.of(new Ask("note", "What would you like to send back, and why?", "LONG", true, null))));
                    return new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), money(r.get(4, BigDecimal.class)), cancelled ? "Cancelled" : state.equals("DONE") ? "Finished" : all ? "Delivered" : some ? "Partly delivered" : "Confirmed", false, about, ORDER, acts);
                });
            }
            @Override public String run(String act, UUID contact, UUID item, Map<String, String> values, String who) {
                var order = records.getObject().get(ORDER, item);
                var note = values.get("note");
                if (act.equals("return")) {
                    history.add(ORDER, item, who + " wants to send something back: " + note);
                    tell(order, who + " wants to send something back from order " + order.text("number") + ": " + note, ORDER, item);
                    return "We got your message and tell you how to send it back.";
                }
                // A draft quote with today's prices. Someone looks at it before it counts.
                var lines = new ArrayList<Map<String, Object>>();
                for (var l : order.lines("lines")) {
                    var line = new HashMap<String, Object>();
                    for (var f : List.of("itemId", "description", "quantity", "unitId", "taxGroupId")) if (l.get(f) != null) line.put(f, l.get(f));
                    if (l.get("itemId") == null) line.put("price", l.get("price"));
                    lines.add(line);
                }
                if (lines.isEmpty()) throw Problem.conflict("This order has nothing that can be ordered again.");
                var quote = new HashMap<String, Object>(Map.of("contactId", contact, "title", "Again: " + order.text("number"), "lines", lines));
                quote.put("ownerId", order.get("ownerId"));
                if (note != null) quote.put("note", who + " wrote: " + note);
                var id = records.getObject().make(QUOTE, quote);
                tell(order, who + " would like the same as order " + order.text("number") + " again", QUOTE, id);
                return "Thank you. We check it and send you a quote with today's prices.";
            }
        };
    }

    @Bean
    PortalPart portalReturns() {
        return new PortalPart() {
            @Override public About about() { return new About("returns", "Returns", "sales", 40); }
            @Override public List<Item> items(UUID contact) {
                return db.resultQuery("SELECT id, number, date, state, credited, refunded FROM sales.customer_return WHERE contact_id = ?::uuid AND state <> 'CANCELLED' AND archived_at IS NULL ORDER BY date DESC, id DESC LIMIT 100", contact).fetch(r -> {
                    var credit = r.get(4, BigDecimal.class);
                    var paid = r.get(5, BigDecimal.class);
                    return new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), credit == null || credit.signum() == 0 ? null : money(credit), r.get(3, String.class).equals("DONE") ? paid != null && paid.signum() > 0 ? "Paid back" : "Finished" : "We wait for it", false, List.of(), null, List.of());
                });
            }
        };
    }
}
