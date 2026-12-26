package com.modulyard.subscriptions.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.subscriptions.Subscriptions;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SubscriptionsReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    /** Months after the first one that a customer group is looked at. */
    private static final int[] LATER = {1, 2, 3, 6, 9, 12, 18, 24};
    private static final int MOST_ROWS = 500;

    private final DSLContext db;
    private final com.modulyard.platform.Company.Current companies;

    SubscriptionsReports(DSLContext db, com.modulyard.platform.Company.Current companies) {
        this.companies = companies;
        this.db = db;
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal all) { return all.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(all, 1, RoundingMode.HALF_UP); }

    @Bean
    Report subscriptionsIncome() {
        return new Report("subscriptions.income", "Recurring income", "What all subscriptions bring in each month before tax, and why it changed. Usage, set-up fees, coupons with an end and free trials are not in it.", SubscriptionsTypes.REPORTS, List.of(FROM, TO), a -> {
            LocalDate from = a.date("from"), to = a.date("to");
            if (from.plusYears(5).isBefore(to)) throw Problem.invalidField("to", "Choose at most five years.");
            var months = new HashMap<YearMonth, HashMap<String, BigDecimal>>();
            for (var r : db.fetch("SELECT date_trunc('month', date)::date, kind, sum(amount) FROM subscriptions.movement WHERE date BETWEEN ?::date AND ?::date GROUP BY 1, 2", from, to)) {
                months.computeIfAbsent(YearMonth.from(r.get(0, LocalDate.class)), k -> new HashMap<>()).put(r.get(1, String.class), r.get(2, BigDecimal.class));
            }
            var open = db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM subscriptions.movement WHERE date < ?::date", from).get(0, BigDecimal.class);
            var kinds = List.of("NEW", "RETURNED", "GROWTH", "REDUCTION", "LOST");
            var all = new Object[8];
            all[0] = "Total";
            all[1] = open;
            var sheet = sheet(text("Month"), money("At the start"), money("New"), money("Returned"), money("Growth"), money("Reduction"), money("Lost"), money("At the end"));
            for (var month = YearMonth.from(from); !month.isAfter(YearMonth.from(to)); month = month.plusMonths(1)) {
                var row = new Object[8];
                row[0] = month.format(MONTH);
                row[1] = open;
                for (int i = 0; i < kinds.size(); i++) {
                    var amount = months.getOrDefault(month, new HashMap<>()).getOrDefault(kinds.get(i), BigDecimal.ZERO);
                    row[i + 2] = amount;
                    all[i + 2] = Report.sum((BigDecimal) all[i + 2], amount);
                    open = open.add(amount);
                }
                row[7] = open;
                sheet.row(0, null, row);
            }
            all[7] = open;
            var now = db.fetchSingle("SELECT (SELECT coalesce(sum(monthly), 0) FROM subscriptions.subscription WHERE NOT test) - (SELECT coalesce(sum(amount), 0) FROM subscriptions.movement)").get(0, BigDecimal.class);
            if (now.signum() != 0) sheet.problem("The changes do not add up to the income of the subscriptions. Please tell your administrator.");
            return sheet.total(all).note("A pause counts as lost, and starting again as returned. A customer with more subscriptions is new only once.").done();
        });
    }

    @Bean
    Report subscriptionsPlans() {
        return new Report("subscriptions.plans", "Income by plan", "Running subscriptions as they are now, with their income each month before tax. Add-ons count for the plan they belong to.", SubscriptionsTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Plan"), number("Running"), number("In trial"), number("Paused"), money("Income each month"), number("Part %"));
            var rows = db.fetch("SELECT p.id, p.name, count(*) FILTER (WHERE s.state = 'ACTIVE'), count(*) FILTER (WHERE s.state = 'TRIAL'), count(*) FILTER (WHERE s.state = 'PAUSED'), sum(s.monthly) FROM subscriptions.subscription s JOIN subscriptions.plan p ON p.id = s.plan_id WHERE NOT s.test AND s.state IN ('ACTIVE', 'TRIAL', 'PAUSED') GROUP BY p.id ORDER BY 6 DESC, 2");
            var all = rows.stream().map(r -> r.get(5, BigDecimal.class)).reduce(BigDecimal.ZERO, BigDecimal::add);
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : rows) {
                sheet.row(0, "/r/" + Subscriptions.PLAN + "/" + r.get(0), r.get(1), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5), percent(r.get(5, BigDecimal.class), all));
                for (int i = 0; i < 3; i++) sum[i] = sum[i].add(r.get(i + 2, BigDecimal.class));
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], all, null).done();
        });
    }

    /** Income of customers who started in the same month, at the end of each later month. */
    @Bean
    Report subscriptionsGroups() {
        return new Report("subscriptions.groups", "Customer groups", "Customers who started in the same month, and how many of them still paid later. Or how much of their first income is left.", SubscriptionsTypes.REPORTS,
                List.of(FROM, TO, Field.choice("what", "Show", "CUSTOMERS", "Customers who stayed", "INCOME", "Income that stayed").startingWith("CUSTOMERS")), a -> {
            boolean income = "INCOME".equals(a.text("what"));
            var last = YearMonth.from(a.date("to"));
            class Group {
                int customers;
                BigDecimal first = BigDecimal.ZERO;
                final BigDecimal[] later = new BigDecimal[LATER.length];
            }
            var groups = new TreeMap<YearMonth, Group>();
            record Move(UUID contact, YearMonth month, BigDecimal amount) {}
            var rows = db.resultQuery("SELECT s.contact_id, date_trunc('month', m.date)::date, sum(m.amount) FROM subscriptions.movement m JOIN subscriptions.subscription s ON s.id = m.subscription_id WHERE m.date <= ?::date GROUP BY 1, 2 ORDER BY 1, 2", last.atEndOfMonth())
                    .fetch(r -> new Move(r.get(0, UUID.class), YearMonth.from(r.get(1, LocalDate.class)), r.get(2, BigDecimal.class)));
            for (int i = 0; i < rows.size();) {
                int end = i;
                while (end < rows.size() && rows.get(end).contact().equals(rows.get(i).contact())) end++;
                var month = rows.get(i).month();
                if (!month.isBefore(YearMonth.from(a.date("from")))) {
                    var group = groups.computeIfAbsent(month, k -> new Group());
                    group.customers++;
                    group.first = group.first.add(rows.get(i).amount());
                    for (int n = 0; n < LATER.length && !month.plusMonths(LATER[n]).isAfter(last); n++) {
                        var left = BigDecimal.ZERO;
                        for (int j = i; j < end && !rows.get(j).month().isAfter(month.plusMonths(LATER[n])); j++) left = left.add(rows.get(j).amount());
                        group.later[n] = Report.sum(group.later[n], income ? left : left.signum() > 0 ? BigDecimal.ONE : BigDecimal.ZERO);
                    }
                }
                i = end;
            }
            var columns = new Report.Column[LATER.length + 3];
            columns[0] = text("Started in");
            columns[1] = number("Customers");
            columns[2] = money("First income");
            for (int n = 0; n < LATER.length; n++) columns[n + 3] = number("After " + LATER[n] + (LATER[n] == 1 ? " month %" : " months %"));
            var sheet = sheet(columns);
            groups.forEach((month, group) -> {
                var row = new Object[columns.length];
                row[0] = month.format(MONTH);
                row[1] = BigDecimal.valueOf(group.customers);
                row[2] = group.first;
                for (int n = 0; n < LATER.length; n++) row[n + 3] = group.later[n] == null ? null : percent(group.later[n], income ? group.first : BigDecimal.valueOf(group.customers));
                sheet.row(0, null, row);
            });
            return sheet.note("Income can be above 100% when customers who stay pay more than at the start.").done();
        });
    }

    /** What the boxes of running subscriptions need, to buy or make it in time. */
    @Bean
    Report subscriptionsBoxes(Boxes boxes, Store store, com.modulyard.platform.records.Records records) {
        return new Report("subscriptions.boxes", "Goods for boxes", "What goes into the boxes that are planned from today until a day, when everybody stays and pays. Boxes that are ready already are not in it.", SubscriptionsTypes.REPORTS, List.of(TO), a -> {
            var today = companies.get().today();
            var to = a.date("to") == null || a.date("to").isBefore(today) ? today.plusDays(30) : a.date("to");
            if (to.isAfter(today.plusYears(1))) throw Problem.invalidField("to", "Choose at most one year.");
            class Need { String name, unit; int boxes; BigDecimal quantity = BigDecimal.ZERO; LocalDate first; }
            var needs = new java.util.HashMap<java.util.UUID, Need>();
            for (var r : db.fetch("SELECT s.id, s.box_anchor, s.next_box_on, s.at_end, s.next_on FROM subscriptions.subscription s JOIN subscriptions.plan p ON p.id = s.plan_id WHERE s.state = 'ACTIVE' AND NOT s.test AND s.archived_at IS NULL AND p.box_every IS NOT NULL AND s.next_box_on <= ?::date", to)) {
                var s = store.sub(records.get(Subscriptions.SUBSCRIPTION, r.get(0, java.util.UUID.class)));
                var rhythm = boxes.rhythm(s);
                var contents = boxes.contents(s);
                for (var day = r.get(2, LocalDate.class); !day.isAfter(to) && (s.atEnd().equals("RENEW") || day.isBefore(s.nextOn())); day = rhythm.after(r.get(1, LocalDate.class), day)) for (var c : contents) {
                    var need = needs.computeIfAbsent(c.item(), k -> new Need());
                    need.name = c.name();
                    need.unit = c.unit();
                    need.boxes++;
                    need.quantity = need.quantity.add(c.quantity());
                    if (need.first == null || day.isBefore(need.first)) need.first = day;
                }
            }
            var sheet = sheet(text("Item"), number("Needed"), text("Unit"), number("Boxes"), date("First on"));
            needs.values().stream().sorted(java.util.Comparator.comparing((Need n) -> n.first).thenComparing(n -> n.name)).forEach(n -> sheet.row(0, null, n.name, n.quantity, n.unit, BigDecimal.valueOf(n.boxes), n.first));
            return sheet.done();
        });
    }

    @Bean
    Report subscriptionsUsage() {
        return new Report("subscriptions.usage", "Usage", "What customers used on these days. Repeated reports count once.", SubscriptionsTypes.REPORTS, List.of(FROM, TO, Field.link("plan", "Plan", Subscriptions.PLAN)), a -> {
            var sheet = sheet(text("Customer"), text("Subscription"), text("Counted"), number("Used"), number("Not billed yet"), date("Last"));
            var rows = db.fetch("""
                    SELECT s.id, c.name, s.number, min(e.unit), sum(e.quantity), sum(e.quantity) FILTER (WHERE e.bill_id IS NULL), max(e.at AT TIME ZONE k.time_zone)::date
                      FROM subscriptions.usage_event e JOIN subscriptions.subscription s ON s.id = e.subscription_id JOIN contacts.contact c ON c.id = s.contact_id JOIN platform.company k ON k.id = s.company_id
                     WHERE NOT s.test AND e.at >= ?::date::timestamp AT TIME ZONE k.time_zone AND e.at < (?::date + 1)::timestamp AT TIME ZONE k.time_zone AND (?::uuid IS NULL OR s.plan_id = ?::uuid)
                     GROUP BY s.id, c.id, lower(e.unit) ORDER BY 5 DESC, 2 LIMIT ?""", a.date("from"), a.date("to"), a.link("plan"), a.link("plan"), MOST_ROWS);
            for (var r : rows) sheet.row(0, "/r/" + Subscriptions.SUBSCRIPTION + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6, LocalDate.class));
            return (rows.size() == MOST_ROWS ? sheet.note("These are the " + MOST_ROWS + " highest.") : sheet).done();
        });
    }

    @Bean
    Report subscriptionsLeaving() {
        return new Report("subscriptions.leaving", "Why customers leave", "Subscriptions that ended in these days, and what they brought in each month before.", SubscriptionsTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Reason"), number("Subscriptions"), number("Part of all %"), money("Lost each month"), number("Months they stayed"));
            var rows = db.fetch("""
                    SELECT CASE s.left_because WHEN 'PRICE' THEN 'Too expensive' WHEN 'UNUSED' THEN 'Not used enough' WHEN 'MISSING' THEN 'Something was missing' WHEN 'OTHER_FIRM' THEN 'Went to somebody else' WHEN 'SERVICE' THEN 'Not happy with the service'
                             WHEN 'CLOSED' THEN 'Business closed or moved' WHEN 'OTHER' THEN 'Something else' ELSE CASE WHEN s.end_reason = ? THEN 'Did not pay' ELSE 'No reason given' END END, count(*),
                           coalesce(sum(-(SELECT m.amount FROM subscriptions.movement m WHERE m.subscription_id = s.id AND m.kind = 'LOST' ORDER BY m.id DESC LIMIT 1)), 0), round(avg((s.ended_on - coalesce(s.since, s.starts_on)) / 30.4375), 1)
                      FROM subscriptions.subscription s WHERE NOT s.test AND s.state = 'ENDED' AND s.archived_at IS NULL AND s.ended_on BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 2 DESC, 1""", Life.NOT_PAID, a.date("from"), a.date("to"));
            var all = BigDecimal.valueOf(rows.stream().mapToLong(r -> r.get(1, Long.class)).sum());
            var lost = BigDecimal.ZERO;
            for (var r : rows) {
                lost = lost.add(r.get(2, BigDecimal.class));
                sheet.row(0, null, r.get(0), r.get(1), percent(r.get(1, BigDecimal.class), all), r.get(2), r.get(3));
            }
            return sheet.total("Total", all, null, lost, null).done();
        });
    }

    @Bean
    Report subscriptionsForecast(com.modulyard.platform.Company.Current companies) {
        return new Report("subscriptions.forecast", "Income forecast", "What the subscriptions may bring in each month. Known counts everybody who runs now and takes off who already said they leave. The next column also loses customers as fast as in the last six months. The last one also wins them as fast.", SubscriptionsTypes.REPORTS, List.of(), a -> {
            var today = companies.get().today();
            var start = YearMonth.from(today);
            var now = db.fetchSingle("SELECT coalesce(sum(monthly), 0) FROM subscriptions.subscription WHERE NOT test AND archived_at IS NULL AND state IN ('TRIAL', 'ACTIVE')").get(0, BigDecimal.class);
            var leaving = new HashMap<YearMonth, BigDecimal>();
            for (var r : db.fetch("SELECT date_trunc('month', next_on)::date, sum(monthly) FROM subscriptions.subscription WHERE NOT test AND archived_at IS NULL AND state IN ('TRIAL', 'ACTIVE') AND at_end <> 'RENEW' GROUP BY 1")) leaving.put(YearMonth.from(r.get(0, LocalDate.class)), r.get(1, BigDecimal.class));
            // Only whole months count, and only from the first movement on, so a young company is not measured by empty months.
            var first = db.fetchSingle("SELECT min(date) FROM subscriptions.movement").get(0, LocalDate.class);
            var from = start.minusMonths(6);
            if (first != null && YearMonth.from(first).isAfter(from)) from = YearMonth.from(first);
            var months = java.time.temporal.ChronoUnit.MONTHS.between(from, start);
            BigDecimal lose = BigDecimal.ZERO, win = BigDecimal.ZERO;
            var context = java.math.MathContext.DECIMAL64;
            for (var month = from; month.isBefore(start); month = month.plusMonths(1)) {
                var r = db.fetchSingle("SELECT coalesce(sum(amount) FILTER (WHERE date < ?::date), 0), coalesce(-sum(amount) FILTER (WHERE date >= ?::date AND kind IN ('LOST', 'REDUCTION')), 0), coalesce(sum(amount) FILTER (WHERE date >= ?::date AND amount > 0), 0) FROM subscriptions.movement WHERE date < ?::date", month.atDay(1), month.atDay(1), month.atDay(1), month.plusMonths(1).atDay(1));
                if (r.get(0, BigDecimal.class).signum() > 0) lose = lose.add(r.get(1, BigDecimal.class).divide(r.get(0, BigDecimal.class), context));
                win = win.add(r.get(2, BigDecimal.class));
            }
            if (months > 0) {
                lose = lose.divide(BigDecimal.valueOf(months), context).min(BigDecimal.ONE);
                win = win.divide(BigDecimal.valueOf(months), context);
            }
            var sheet = sheet(text("Month"), money("Known"), money("If customers leave as before"), money("And new ones come as before"));
            BigDecimal known = now, low = now, high = now;
            int places = com.modulyard.platform.Company.decimals(companies.get().currencyCode());
            for (int i = 0; i < 12; i++) {
                var month = start.plusMonths(i);
                var gone = leaving.getOrDefault(month, BigDecimal.ZERO);
                known = known.subtract(gone);
                if (i > 0) {
                    // Who already said they leave is part of the usual loss, so they are not taken off twice.
                    low = low.subtract(low.multiply(lose).max(gone)).max(BigDecimal.ZERO);
                    high = high.subtract(high.multiply(lose).max(gone)).add(win).max(BigDecimal.ZERO);
                } else {
                    low = low.subtract(gone);
                    high = high.subtract(gone);
                }
                sheet.row(0, null, month.format(MONTH), known.setScale(places, RoundingMode.HALF_UP), low.setScale(places, RoundingMode.HALF_UP), high.setScale(places, RoundingMode.HALF_UP));
            }
            return sheet.note(months < 1 ? "There is no whole month to learn from yet, so all three are the same." : "Learned from " + months + (months == 1 ? " month" : " months") + ". A month lost " + lose.multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP) + "% on average. This is a calculation and not a promise.").done();
        });
    }
}
