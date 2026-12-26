package com.modulyard.purchasing.internal;

import static com.modulyard.purchasing.Purchasing.ORDER;
import static com.modulyard.purchasing.Purchasing.SUPPLIER_QUOTE;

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

/** Requests for prices and orders, as a supplier sees them after signing in. */
@Configuration
class PortalBuying {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Notifications notifications;
    private final History history;

    PortalBuying(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Notifications notifications, History history) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.notifications = notifications;
        this.history = history;
    }

    private void tell(Rec about, String text, String type) { if (about.get("ownerId") != null) notifications.remind(Notifications.Kind.ALERT, List.of(about.link("ownerId")), text, type, about.id()); }

    @Bean
    PortalPart portalPriceRequests() {
        return new PortalPart() {
            @Override public About about() { return new About("requests", "We ask for your prices", "purchasing", 50); }
            @Override public List<Item> items(UUID contact) {
                var today = companies.get().today();
                return db.resultQuery("""
                        SELECT q.id, r.number, r.date, r.answer_by, q.state, r.state, q.total, q.days, q.valid_until FROM purchasing.supplier_quote q JOIN purchasing.quote_request r ON r.id = q.quote_request_id
                         WHERE q.contact_id = ?::uuid AND r.state IN ('SENT', 'DONE') AND q.archived_at IS NULL ORDER BY r.date DESC, q.id DESC LIMIT 100""", contact).fetch(r -> {
                    var until = r.get(3, LocalDate.class);
                    boolean answered = !r.get(4, String.class).equals("WAITING"), open = r.get(5, String.class).equals("SENT") && (until == null || !until.isBefore(today));
                    var about = new ArrayList<String>();
                    if (open && until != null) about.add("Answer by " + companies.get().date(until));
                    var asks = new ArrayList<PortalPart.Ask>();
                    for (var l : db.fetch("SELECT l.id, l.description, l.quantity, u.name, l.price FROM purchasing.supplier_quote_line l LEFT JOIN catalogue.unit u ON u.id = l.unit_id WHERE l.parent_id = ?::uuid ORDER BY l.position", r.get(0))) {
                        var what = l.get(1, String.class) + ", " + companies.get().number(l.get(2, BigDecimal.class)) + (l.get(3) == null ? "" : " " + l.get(3));
                        about.add(what);
                        asks.add(new PortalPart.Ask(l.get(0).toString(), "Price for one: " + what, "NUMBER", false, l.get(4) == null ? null : l.get(4, BigDecimal.class).stripTrailingZeros().toPlainString()));
                    }
                    asks.add(new PortalPart.Ask("days", "Delivery in days", "NUMBER", false, r.get(7) == null ? null : r.get(7).toString()));
                    asks.add(new PortalPart.Ask("until", "Prices hold until", "DATE", false, r.get(8) == null ? null : r.get(8).toString()));
                    asks.add(new PortalPart.Ask("reference", "Your number", "TEXT", false, null));
                    return new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), answered ? companies.get().currencyCode() + " " + companies.get().money(r.get(6, BigDecimal.class)) : null,
                            switch (r.get(4, String.class)) { case "CHOSEN" -> "We chose your offer"; case "NOT_CHOSEN" -> "Not chosen"; case "RECEIVED" -> "We got your prices"; default -> open ? "Waits for your prices" : "Ended"; }, open && !answered, about, null,
                            open && (!answered || r.get(4, String.class).equals("RECEIVED")) ? List.of(new Act("price", answered ? "Change your prices" : "Enter your prices", asks)) : List.of());
                });
            }
            @Override public String run(String act, UUID contact, UUID item, Map<String, String> values, String who) {
                var quote = records.getObject().get(SUPPLIER_QUOTE, item);
                var lines = quote.lines("lines").stream().<Map<String, Object>>map(HashMap::new).toList();
                boolean any = false;
                for (var line : lines) {
                    var price = values.get(line.get("id").toString());
                    line.put("price", price == null ? null : new BigDecimal(price));
                    any |= price != null;
                }
                if (!any) throw Problem.invalid("Enter at least one price.");
                if (values.get("days") != null && !values.get("days").matches("\\d{1,4}")) throw Problem.invalidField("days", "Enter a whole number of days.");
                var change = new HashMap<String, Object>(Map.of("lines", lines));
                if (values.get("days") != null) change.put("days", Integer.valueOf(values.get("days")));
                if (values.get("until") != null) change.put("validUntil", LocalDate.parse(values.get("until")));
                if (values.get("reference") != null) change.put("reference", values.get("reference"));
                records.getObject().change(SUPPLIER_QUOTE, item, quote.version(), change);
                history.add(SUPPLIER_QUOTE, item, "prices entered by " + who + " on the portal");
                tell(quote, who + " entered prices for " + quote.text("number"), SUPPLIER_QUOTE);
                return "Thank you. We got your prices.";
            }
        };
    }

    @Bean
    PortalPart portalPurchaseOrders() {
        return new PortalPart() {
            @Override public About about() { return new About("purchase_orders", "Our orders with you", "purchasing", 60); }
            @Override public List<Item> items(UUID contact) {
                return db.resultQuery("SELECT id, number, date, expected_on, confirmed_on, total, state FROM purchasing.purchase_order WHERE contact_id = ?::uuid AND state IN ('ORDERED', 'DONE', 'CANCELLED') AND archived_at IS NULL ORDER BY date DESC, id DESC LIMIT 100", contact).fetch(r -> {
                    var state = r.get(6, String.class);
                    boolean open = state.equals("ORDERED"), confirmed = r.get(4) != null;
                    var expected = r.get(3, LocalDate.class);
                    var text = expected == null ? null : expected.toString();
                    return new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), companies.get().currencyCode() + " " + companies.get().money(r.get(5, BigDecimal.class)), open ? confirmed ? "Confirmed" : "Waits for your answer" : state.equals("DONE") ? "Finished" : "Cancelled",
                            open && !confirmed, open && expected != null ? List.of("We expect it on " + companies.get().date(expected)) : List.of(), ORDER,
                            open ? List.of(new Act("ship", "It is on its way", List.of(new Ask("date", "Arrives on", "DATE", true, text), new Ask("note", "Courier, number and what is in it", "LONG", false, null))),
                                    new Act("bill", "Send your bill number", List.of(new Ask("number", "Your bill number", "TEXT", true, null), new Ask("date", "Date of the bill", "DATE", true, null), new Ask("amount", "Total with tax", "NUMBER", true, null)))) : List.of());
                });
            }
            @Override public String run(String act, UUID contact, UUID item, Map<String, String> values, String who) {
                var order = records.getObject().get(ORDER, item);
                if (act.equals("ship")) {
                    var date = LocalDate.parse(values.get("date"));
                    if (date.isBefore(companies.get().today().minusDays(31)) || date.isAfter(companies.get().today().plusYears(1))) throw Problem.invalidField("date", "Check this date.");
                    var text = "on its way, says " + who + ", arrives " + companies.get().date(date) + (values.get("note") == null ? "" : ": " + values.get("note"));
                    records.getObject().set(ORDER, item, Map.of("expectedOn", date), text);
                    tell(order, order.text("number") + " is " + text, ORDER);
                    return "Thank you. We expect it on " + companies.get().date(date) + ".";
                }
                var text = "bill " + values.get("number") + " of " + companies.get().date(LocalDate.parse(values.get("date"))) + " over " + companies.get().money(new BigDecimal(values.get("amount"))) + ", says " + who;
                history.add(ORDER, item, text);
                tell(order, order.text("number") + ": " + text, ORDER);
                return "Thank you. We check your bill. You see it here once it is in our books.";
            }
        };
    }
}
