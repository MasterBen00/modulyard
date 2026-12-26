package com.modulyard.sales.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.sales.Sales.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.contacts.PortalPart;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Distributors, dealers and shops that sell our goods on, with the stock they still have and what they claim back. */
@Configuration
class Dealers {

    private static final int DEEPEST = 10;
    private static final List<String> LEVELS = List.of("DISTRIBUTOR", "DEALER", "RETAILER");

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Notifications notifications;

    Dealers(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.notifications = notifications;
    }

    @Bean NumberSeries dealerClaimNumbers() { return new NumberSeries("DCL", "Dealer claims"); }

    @Bean
    RecordType salesDealer() {
        return new RecordType(DEALER, "Dealer", "Dealers", "sales.dealer", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).choosingFrom("customer=true").asRequired().hiddenInList(),
                Field.choice("level", "Level", "DISTRIBUTOR", "Distributor", "DEALER", "Dealer", "RETAILER", "Shop").startingWith("DEALER").asRequired(), Field.link("aboveId", "Buys from", DEALER), Field.link("areaId", "Sales area", AREA),
                Field.of("reportEvery", "Reports its stock every so many days", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("daysWanted", "Should have goods for so many days", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("since", "Dealer since", Kind.DATE).hiddenInList(),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(this::check).beforeArchive(r -> {
                    if (db.fetchOne("SELECT 1 FROM sales.dealer WHERE above_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.invalid("Others still buy from this dealer. Give them another one first.");
                });
    }

    private void check(Draft d) {
        if (d.get("contactId") == null) return;
        d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0, String.class));
        var id = d.isNew() ? null : d.before().id();
        if (db.fetchOne("SELECT 1 FROM sales.dealer WHERE contact_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("contactId"), id) != null) d.problem("contactId", "This customer is a dealer already.");
        for (var name : List.of("reportEvery", "daysWanted")) if (d.get(name) instanceof Integer n && (n < 1 || n > 365)) d.problem(name, "Enter 1 to 365.");
        var at = d.link("aboveId");
        for (int deep = 0; at != null; deep++) {
            var row = db.fetchOne("SELECT above_id, level FROM sales.dealer WHERE id = ?::uuid", at);
            if (row == null) return;
            if (at.equals(id) || deep >= DEEPEST) {
                d.problem("aboveId", "This goes round in a circle.");
                return;
            }
            if (deep == 0 && d.get("level") != null && LEVELS.indexOf(row.get(1, String.class)) > LEVELS.indexOf(d.text("level"))) d.problem("aboveId", "Choose one of the same level or above.");
            at = row.get(0, UUID.class);
        }
    }

    // ---- what they have left

    @Bean
    RecordType salesDealerStock() {
        return new RecordType(DEALER_STOCK, "Stock report of a dealer", "Stock reports of dealers", "sales.dealer_stock", "name", Field.text("name", "Name").asReadOnly().hiddenInList(), Field.link("dealerId", "Dealer", DEALER).asRequired(), Field.of("date", "Counted on", Kind.DATE).startingWith("TODAY").asRequired(),
                Field.lines("lines", "What is there", "sales.dealer_stock_line", Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.of("quantity", "In stock", Kind.DECIMAL).asRequired(), Field.of("received", "Came in since the last report", Kind.DECIMAL), Field.of("sold", "Sold since", Kind.DECIMAL).asReadOnly()),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-date").beforeSave(this::count)
                // A change here would make the sales that a later report worked out wrong.
                .lockedWhen(r -> later(r) ? Optional.of("There is a newer report of this dealer. Change that one instead.") : Optional.empty())
                .beforeArchive(r -> { if (later(r)) throw Problem.invalid("There is a newer report of this dealer, which counts on from this one."); });
    }

    private boolean later(Rec r) {
        return db.fetchOne("SELECT 1 FROM sales.dealer_stock WHERE dealer_id = ?::uuid AND date > ?::date AND archived_at IS NULL LIMIT 1", r.link("dealerId"), r.date("date")) != null;
    }

    private void count(Draft d) {
        d.setIfEmpty("date", companies.get().today());
        if (d.get("dealerId") == null) return;
        var dealer = db.fetchSingle("SELECT name, contact_id FROM sales.dealer WHERE id = ?::uuid", d.link("dealerId"));
        var id = d.isNew() ? null : d.before().id();
        var date = d.date("date");
        d.set("name", dealer.get(0) + ", " + companies.get().date(date));
        if (date.isAfter(companies.get().today())) d.problem("date", "This day is still to come.");
        var next = db.fetchOne("SELECT date FROM sales.dealer_stock WHERE dealer_id = ?::uuid AND date >= ?::date AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL ORDER BY date DESC LIMIT 1", d.link("dealerId"), date, id);
        if (next != null) d.problem("date", "There is a report of " + companies.get().date(next.get(0, LocalDate.class)) + " already. Reports go forward in time.");
        if (d.lines("lines").isEmpty()) d.problem("lines", "Say what is there.");
        var before = db.fetchOne("SELECT id, date FROM sales.dealer_stock WHERE dealer_id = ?::uuid AND date < ?::date AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL ORDER BY date DESC LIMIT 1", d.link("dealerId"), date, id);
        var had = new HashMap<UUID, BigDecimal>();
        if (before != null) db.fetch("SELECT item_id, quantity FROM sales.dealer_stock_line WHERE parent_id = ?::uuid", before.get(0)).forEach(r -> had.put(r.get(0, UUID.class), r.get(1, BigDecimal.class)));
        var came = before == null ? Map.<UUID, BigDecimal>of() : delivered(dealer.get(1, UUID.class), before.get(1, LocalDate.class), date);
        var seen = new HashSet<UUID>();
        for (int i = 0; i < d.lines("lines").size(); i++) {
            var line = d.lines("lines").get(i);
            var item = (UUID) line.get("itemId");
            var quantity = (BigDecimal) line.get("quantity");
            if (item == null || quantity == null) continue;
            if (!seen.add(item)) d.problem("lines." + i + ".itemId", "This item is here twice.");
            if (quantity.signum() < 0) d.problem("lines." + i + ".quantity", "This cannot be below zero.");
            if (line.get("received") instanceof BigDecimal r && r.signum() < 0) d.problem("lines." + i + ".received", "This cannot be below zero.");
            if (before == null) {
                line.put("sold", null);
                continue;
            }
            if (line.get("received") == null) line.put("received", came.getOrDefault(item, BigDecimal.ZERO));
            line.put("sold", had.getOrDefault(item, BigDecimal.ZERO).add((BigDecimal) line.get("received")).subtract(quantity));
        }
    }

    /** What we brought them, less what came back, in the item's own unit. */
    private Map<UUID, BigDecimal> delivered(UUID contact, LocalDate after, LocalDate until) {
        var sums = new HashMap<UUID, BigDecimal>();
        db.fetch("""
                SELECT l.item_id, sum(CASE k.way WHEN 'MOVED' THEN k.quantity ELSE -k.quantity END * coalesce((SELECT p.quantity FROM catalogue.item_pack p WHERE p.parent_id = l.item_id AND p.unit_id = l.unit_id), 1))
                  FROM sales.sales_order o JOIN sales.sales_order_line l ON l.parent_id = o.id JOIN accounting.order_link k ON k.order_line_id = l.id
                 WHERE o.contact_id = ?::uuid AND k.way IN ('MOVED', 'BACK') AND k.state = 'DONE' AND k.moved_on > ?::date AND k.moved_on <= ?::date AND l.item_id IS NOT NULL GROUP BY 1""", contact, after, until)
                .forEach(r -> sums.put(r.get(0, UUID.class), r.get(1, BigDecimal.class).max(BigDecimal.ZERO)));
        return sums;
    }

    // ---- what they ask back

    @Bean
    RecordType salesDealerClaim() {
        return new RecordType(DEALER_CLAIM, "Dealer claim", "Dealer claims", "sales.dealer_claim", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("dealerId", "Dealer", DEALER).asRequired(),
                Field.choice("kind", "For", "PRICE_DROP", "Price went down", "DAMAGED", "Damaged goods", "OFFER", "An offer they gave for us", "WARRANTY", "Warranty", "OTHER", "Something else").asRequired(),
                Field.choice("state", "State", "OPEN", "Waits for an answer", "ACCEPTED", "Accepted", "REFUSED", "Refused").asReadOnly(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY"),
                Field.lines("lines", "What they claim", "sales.dealer_claim_line", Field.link("itemId", "Item", Catalogue.ITEM), Field.text("description", "Description"), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired(), Field.of("each", "For each", Kind.MONEY), Field.of("agreed", "We accept how many", Kind.DECIMAL)),
                Field.of("asked", "Asked", Kind.MONEY).asReadOnly(), Field.of("agreed", "We give", Kind.MONEY).asReadOnly(), Field.of("note", "What happened", Kind.LONG_TEXT).hiddenInList(), Field.of("answer", "Our answer", Kind.LONG_TEXT).hiddenInList(),
                Field.link("creditId", "Credit note", Accounting.INVOICE).asReadOnly().hiddenInList())
                .sortedBy("-number").beforeSave(this::claim).lockedWhen(r -> "OPEN".equals(r.text("state")) ? Optional.empty() : Optional.of("This claim has its answer."))
                .action(new Action("fill", "Fill in what they have", DEALER_CLAIM + ".edit", false, r -> "OPEN".equals(r.text("state")) && r.is("kind", "PRICE_DROP") && r.lines("lines").isEmpty(), this::fill))
                .action(new Action("accept", "Accept and start a credit note", Accounting.INVOICE + ".create", true, r -> "OPEN".equals(r.text("state")), this::accept))
                .action(new Action("refuse", "Refuse", DEALER_CLAIM + ".edit", true, r -> "OPEN".equals(r.text("state")), r -> {
                    if (r.text("answer") == null) throw Problem.invalidField("answer", "Write why, so the dealer knows.");
                    records.getObject().set(DEALER_CLAIM, r.id(), Map.of("state", "REFUSED", "agreed", BigDecimal.ZERO), "refused");
                }));
    }

    private void claim(Draft d) {
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("date", companies.get().today());
        if (d.isNew()) d.set("number", numbers.next("DCL", d.date("date")));
        BigDecimal asked = BigDecimal.ZERO, agreed = BigDecimal.ZERO;
        for (int i = 0; i < d.lines("lines").size(); i++) {
            var line = d.lines("lines").get(i);
            if (line.get("itemId") == null && line.get("description") == null) d.problem("lines." + i + ".description", "Choose an item or say what it is.");
            if (!(line.get("quantity") instanceof BigDecimal quantity)) continue;
            if (quantity.signum() <= 0) d.problem("lines." + i + ".quantity", "Enter a quantity above zero.");
            var each = line.get("each") instanceof BigDecimal e ? e : BigDecimal.ZERO;
            var ok = line.get("agreed") instanceof BigDecimal a ? a : quantity;
            if (each.signum() < 0) d.problem("lines." + i + ".each", "This cannot be below zero.");
            if (ok.signum() < 0 || ok.compareTo(quantity) > 0) d.problem("lines." + i + ".agreed", "Enter 0 to " + companies.get().number(quantity) + ".");
            asked = asked.add(round(quantity.multiply(each)));
            agreed = agreed.add(round(ok.multiply(each)));
        }
        d.set("asked", asked);
        d.set("agreed", agreed);
    }

    private BigDecimal round(BigDecimal n) { return n.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    private void fill(Rec claim) {
        var last = db.fetchOne("SELECT id FROM sales.dealer_stock WHERE dealer_id = ?::uuid AND date <= ?::date AND archived_at IS NULL ORDER BY date DESC LIMIT 1", claim.link("dealerId"), claim.date("date"));
        if (last == null) throw Problem.conflict("This dealer has not reported its stock yet.");
        var lines = db.resultQuery("SELECT item_id, quantity FROM sales.dealer_stock_line WHERE parent_id = ?::uuid AND quantity > 0 ORDER BY position", last.get(0)).fetch(r -> new HashMap<String, Object>(Map.of("itemId", r.get(0, UUID.class), "quantity", r.get(1, BigDecimal.class))));
        if (lines.isEmpty()) throw Problem.conflict("Nothing was left at the last report.");
        records.getObject().change(DEALER_CLAIM, claim.id(), claim.version(), new HashMap<>(Map.of("lines", lines)));
    }

    private void accept(Rec claim) {
        if (claim.number("agreed") == null || claim.number("agreed").signum() <= 0) throw Problem.invalid("Enter what we give for each first, or refuse the claim.");
        var contact = db.fetchSingle("SELECT contact_id FROM sales.dealer WHERE id = ?::uuid", claim.link("dealerId")).get(0, UUID.class);
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : claim.lines("lines")) {
            var many = l.get("agreed") == null ? (BigDecimal) l.get("quantity") : (BigDecimal) l.get("agreed");
            if (many.signum() == 0 || l.get("each") == null || ((BigDecimal) l.get("each")).signum() == 0) continue;
            // Without the item, as no goods move. The words say what it is for.
            var what = l.get("description") != null ? l.get("description") : db.fetchSingle("SELECT name FROM catalogue.item WHERE id = ?::uuid", l.get("itemId")).get(0, String.class);
            lines.add(new HashMap<>(Map.of("description", what + ", claim " + claim.text("number"), "quantity", many, "price", l.get("each"))));
        }
        var credit = Actor.withModuleRights(() -> records.getObject().make(Accounting.INVOICE, new HashMap<>(Map.of("kind", "CREDIT", "contactId", contact, "lines", lines))));
        records.getObject().set(DEALER_CLAIM, claim.id(), Map.of("state", "ACCEPTED", "creditId", credit), "accepted");
    }

    // ---- reminders, the portal and reports

    @Bean
    Daily dealerReportsDue() {
        return today -> db.fetch("""
                SELECT d.id, d.name, d.owner_id, coalesce(s.last, d.since, d.created_at::date) + d.report_every AS due FROM sales.dealer d
                  LEFT JOIN LATERAL (SELECT max(date) AS last FROM sales.dealer_stock WHERE dealer_id = d.id AND archived_at IS NULL) s ON true
                 WHERE d.archived_at IS NULL AND d.report_every IS NOT NULL AND d.owner_id IS NOT NULL AND coalesce(s.last, d.since, d.created_at::date) + d.report_every = ?::date - 1""", today)
                .forEach(r -> notifications.remind(Notifications.Kind.REMINDER, List.of(r.get(2, UUID.class)), r.get(1) + " has not reported its stock yet. It was due on " + companies.get().date(r.get(3, LocalDate.class)) + ".", DEALER, r.get(0, UUID.class)));
    }

    /** What they bought in the last year or reported last. */
    private Map<UUID, String> goods(UUID dealer) {
        var all = new LinkedHashMap<UUID, String>();
        db.fetch("""
                SELECT i.id, i.name FROM catalogue.item i WHERE i.archived_at IS NULL AND (
                    EXISTS (SELECT 1 FROM sales.dealer d JOIN sales.sales_order o ON o.contact_id = d.contact_id JOIN sales.sales_order_line l ON l.parent_id = o.id WHERE d.id = ?::uuid AND l.item_id = i.id AND o.state IN ('CONFIRMED', 'DONE') AND o.date > ?::date - 365 AND i.kind = 'GOODS')
                    OR EXISTS (SELECT 1 FROM sales.dealer_stock_line l WHERE l.item_id = i.id AND l.parent_id = (SELECT id FROM sales.dealer_stock WHERE dealer_id = ?::uuid AND archived_at IS NULL ORDER BY date DESC LIMIT 1))) ORDER BY i.name, i.id LIMIT 60""", dealer, companies.get().today(), dealer)
                .forEach(r -> all.put(r.get(0, UUID.class), r.get(1, String.class)));
        return all;
    }

    @Bean
    PortalPart portalDealer() {
        return new PortalPart() {
            @Override public About about() { return new About("dealer", "Stock and claims", "sales", 45); }

            @Override public List<Item> items(UUID contact) {
                var dealer = db.fetchOne("SELECT id FROM sales.dealer WHERE contact_id = ?::uuid AND archived_at IS NULL", contact);
                if (dealer == null) return List.of();
                var id = dealer.get(0, UUID.class);
                var last = db.fetchOne("SELECT date FROM sales.dealer_stock WHERE dealer_id = ?::uuid AND archived_at IS NULL ORDER BY date DESC LIMIT 1", id);
                var acts = new ArrayList<Act>();
                var today = companies.get().today();
                var goods = goods(id);
                if (!goods.isEmpty() && (last == null || last.get(0, LocalDate.class).isBefore(today)))
                    acts.add(new Act("stock", "Report your stock", goods.entrySet().stream().map(g -> new Ask(g.getKey().toString(), g.getValue() + ", how many are there?", "NUMBER", false, null)).toList()));
                acts.add(new Act("claim", "Claim something back", List.of(new Ask("what", "What is it for?", "LONG", true, null), new Ask("amount", "How much do you ask, in " + companies.get().currencyCode() + "?", "NUMBER", true, null))));
                var all = new ArrayList<Item>(List.of(new Item(id, "Your stock", last == null ? null : last.get(0, LocalDate.class), null, last == null ? "Not reported yet" : "Reported", false, List.of(), null, acts)));
                all.addAll(db.resultQuery("SELECT id, number, date, asked, agreed, state, answer, note FROM sales.dealer_claim WHERE dealer_id = ?::uuid AND archived_at IS NULL ORDER BY date DESC, id DESC LIMIT 100", id).fetch(r -> {
                    var state = r.get(5, String.class);
                    var about = new ArrayList<String>();
                    if (r.get(7) != null) about.add(r.get(7, String.class));
                    if (!state.equals("OPEN") && r.get(6) != null) about.add("Our answer: " + r.get(6));
                    var amount = state.equals("ACCEPTED") ? r.get(4, BigDecimal.class) : r.get(3, BigDecimal.class);
                    return new Item(r.get(0, UUID.class), "Claim " + r.get(1), r.get(2, LocalDate.class), companies.get().currencyCode() + " " + companies.get().money(amount), state.equals("OPEN") ? "We look at it" : state.equals("ACCEPTED") ? "Accepted" : "Refused", false, about, null, List.of());
                }));
                return all;
            }

            @Override public String run(String act, UUID contact, UUID item, Map<String, String> values, String who) {
                var dealer = records.getObject().get(DEALER, item);
                if (act.equals("claim")) {
                    var id = records.getObject().make(DEALER_CLAIM, new HashMap<>(Map.of("dealerId", item, "kind", "OTHER", "note", who + ": " + values.get("what"), "lines", List.of(new HashMap<>(Map.of("description", shorten(values.get("what")), "quantity", BigDecimal.ONE, "each", amount(values.get("amount"))))))));
                    tell(dealer, dealer.text("name") + " claims something back.", DEALER_CLAIM, id);
                    return "We got your claim and look at it.";
                }
                var lines = new ArrayList<Map<String, Object>>();
                goods(item).keySet().forEach(g -> { if (values.get(g.toString()) != null && !values.get(g.toString()).isBlank()) lines.add(new HashMap<>(Map.of("itemId", g, "quantity", amount(values.get(g.toString()))))); });
                if (lines.isEmpty()) throw Problem.invalid("Fill in at least one.");
                var id = records.getObject().make(DEALER_STOCK, new HashMap<>(Map.of("dealerId", item, "lines", lines, "note", "Reported by " + who)));
                tell(dealer, dealer.text("name") + " reported its stock.", DEALER_STOCK, id);
                return "Thank you. Your stock is written down.";
            }
        };
    }

    private void tell(Rec dealer, String text, String type, UUID id) { if (dealer.get("ownerId") != null) notifications.remind(Notifications.Kind.ALERT, List.of(dealer.link("ownerId")), text, type, id); }
    private static String shorten(String text) { var line = text.strip().replaceAll("\\s+", " "); return line.length() <= 80 ? line : line.substring(0, 80); }

    private static BigDecimal amount(String text) {
        try {
            var n = new BigDecimal(text.strip().replace(",", ""));
            if (n.signum() >= 0 && n.precision() - n.scale() <= 12) return n;
        } catch (NumberFormatException | NullPointerException ignored) { /* said below */ }
        throw Problem.invalid("Enter a number of zero or more.");
    }

    @Bean
    Report dealerStockReport() {
        return new Report("sales.dealer_stock", "Stock at dealers", "What each dealer had at its last report, how much it sells a day, and how long that lasts.", SalesTypes.REPORTS, List.of(Field.link("dealer", "Dealer", DEALER), Field.link("item", "Item", Catalogue.ITEM)), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Dealer"), text("Item"), date("Counted on"), number("In stock"), number("Sold a day"), number("Lasts days"), text("Look at this"));
            db.fetch("""
                    WITH last AS (SELECT DISTINCT ON (dealer_id) id, dealer_id, date FROM sales.dealer_stock WHERE archived_at IS NULL ORDER BY dealer_id, date DESC)
                    SELECT d.name, i.name, s.date, l.quantity, sold.sold, sold.days, d.days_wanted, d.report_every, s.id FROM last s JOIN sales.dealer d ON d.id = s.dealer_id JOIN sales.dealer_stock_line l ON l.parent_id = s.id JOIN catalogue.item i ON i.id = l.item_id
                      LEFT JOIN LATERAL (SELECT sum(x.sold) AS sold, max(h.date) - min(p.date) AS days FROM sales.dealer_stock h JOIN sales.dealer_stock_line x ON x.parent_id = h.id
                                                JOIN LATERAL (SELECT max(b.date) AS date FROM sales.dealer_stock b WHERE b.dealer_id = h.dealer_id AND b.date < h.date AND b.archived_at IS NULL) p ON true
                                          WHERE h.dealer_id = s.dealer_id AND h.archived_at IS NULL AND x.item_id = l.item_id AND x.sold IS NOT NULL AND h.date > s.date - 180) sold ON true
                     WHERE d.archived_at IS NULL AND (?::uuid IS NULL OR d.id = ?::uuid) AND (?::uuid IS NULL OR i.id = ?::uuid) ORDER BY d.name, i.name, l.id LIMIT 5000""", a.link("dealer"), a.link("dealer"), a.link("item"), a.link("item")).forEach(r -> {
                var sold = r.get(4, BigDecimal.class);
                var days = r.get(5, Integer.class);
                var perDay = sold == null || days == null || days <= 0 || sold.signum() <= 0 ? null : sold.divide(BigDecimal.valueOf(days), 6, RoundingMode.HALF_UP);
                var lasts = perDay == null ? null : r.get(3, BigDecimal.class).divide(perDay, 0, RoundingMode.DOWN);
                var look = new ArrayList<String>();
                if (r.get(3, BigDecimal.class).signum() == 0) look.add("Nothing left");
                else if (lasts != null && r.get(6) != null && lasts.compareTo(BigDecimal.valueOf(r.get(6, Integer.class))) < 0) look.add("Runs low");
                if (sold != null && sold.signum() < 0) look.add("More is there than can be: ask about it");
                if (r.get(7) != null && ChronoUnit.DAYS.between(r.get(2, LocalDate.class), today) > r.get(7, Integer.class)) look.add("Report is late");
                sheet.row(0, "/r/" + DEALER_STOCK + "/" + r.get(8), r.get(0), r.get(1), r.get(2), r.get(3), perDay == null ? null : perDay.setScale(2, RoundingMode.HALF_UP), lasts, look.isEmpty() ? null : String.join(". ", look));
            });
            sheet.note("Sold is what they had, plus what came in, less what is left. It covers at most the last 180 days before the report.");
            return sheet.done();
        });
    }

    @Bean
    Report dealerReport() {
        return new Report("sales.dealers", "Dealers by level", "Who buys from whom, what they ordered from us and what we gave back.", SalesTypes.REPORTS, List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
            var sheet = sheet(text("Dealer"), text("Level"), money("Ordered from us"), money("With everyone below"), money("Claims accepted"), number("Claims waiting"), date("Last stock report"));
            record Row(UUID id, UUID above, String name, String level, BigDecimal bought, BigDecimal claims, BigDecimal waiting, LocalDate last) {}
            var rows = db.resultQuery("""
                    SELECT d.id, d.above_id, d.name, d.level, coalesce((SELECT sum(o.net) FROM sales.sales_order o WHERE o.contact_id = d.contact_id AND o.state IN ('CONFIRMED', 'DONE') AND o.archived_at IS NULL AND o.date BETWEEN ?::date AND ?::date), 0),
                           coalesce((SELECT sum(c.agreed) FROM sales.dealer_claim c WHERE c.dealer_id = d.id AND c.state = 'ACCEPTED' AND c.date BETWEEN ?::date AND ?::date), 0), (SELECT count(*) FROM sales.dealer_claim c WHERE c.dealer_id = d.id AND c.state = 'OPEN' AND c.archived_at IS NULL),
                           (SELECT max(s.date) FROM sales.dealer_stock s WHERE s.dealer_id = d.id AND s.archived_at IS NULL)
                      FROM sales.dealer d WHERE d.archived_at IS NULL ORDER BY d.name, d.id""", a.date("from"), a.date("to"), a.date("from"), a.date("to"))
                    .fetch(r -> new Row(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, LocalDate.class)));
            var below = new LinkedHashMap<UUID, List<Row>>();
            for (var row : rows) below.computeIfAbsent(row.above(), k -> new ArrayList<>()).add(row);
            new Object() {
                BigDecimal all(Row row) { return below.getOrDefault(row.id(), List.of()).stream().map(this::all).reduce(row.bought(), BigDecimal::add); }
                void add(UUID above, int deep) {
                    for (var row : below.getOrDefault(above, List.of())) {
                        sheet.row(deep, "/r/" + DEALER + "/" + row.id(), row.name(), row.level().equals("DISTRIBUTOR") ? "Distributor" : row.level().equals("DEALER") ? "Dealer" : "Shop", row.bought(), all(row), row.claims(), row.waiting(), row.last());
                        add(row.id(), deep + 1);
                    }
                }
            }.add(null, 0);
            sheet.total("Total", null, rows.stream().map(Row::bought).reduce(BigDecimal.ZERO, BigDecimal::add), null, rows.stream().map(Row::claims).reduce(BigDecimal.ZERO, BigDecimal::add), rows.stream().map(Row::waiting).reduce(BigDecimal.ZERO, BigDecimal::add), null);
            sheet.note("Orders are before tax and leave out cancelled ones. What dealers buy from each other is not counted here.");
            return sheet.done();
        });
    }
}
