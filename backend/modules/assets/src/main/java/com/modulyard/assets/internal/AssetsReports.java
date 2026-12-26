package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class AssetsReports {

    private static final Field ON = Field.of("on", "On", Kind.DATE), FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    private static final Field ONLY = Field.link("category", "Only category", CATEGORY);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    /** Every change that counted on a day. What was undone later still counted then. */
    static final String WORTH = "worth AS (SELECT v.asset_id, sum(v.cost) AS cost, sum(v.depreciation) AS depreciated FROM assets.value_change v WHERE v.date <= ?::date AND (v.undone_on IS NULL OR v.undone_on > ?::date) GROUP BY v.asset_id)";
    /**
     * The accounts of the register, with what it says and what the books say on a day. An asset keeps its accounts after it left.
     * An undone value has none any more, and adds up to nothing.
     */
    static final String BOOKS = "WITH " + WORTH + """
            , register AS (SELECT account, sum(amount) AS amount FROM (SELECT a.asset_account_id AS account, coalesce(w.cost, 0) AS amount FROM assets.asset a LEFT JOIN worth w ON w.asset_id = a.id
                           UNION ALL SELECT a.depreciation_account_id, -coalesce(w.depreciated, 0) FROM assets.asset a LEFT JOIN worth w ON w.asset_id = a.id) x WHERE account IS NOT NULL GROUP BY account)
            SELECT c.id, c.code || ' ' || c.name, r.amount, coalesce((SELECT sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id
                   WHERE l.account_id = c.id AND e.state = 'POSTED' AND e.date <= ?::date), 0) AS books FROM register r JOIN accounting.account c ON c.id = r.account""";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Values values;
    private final Company.Current companies;

    AssetsReports(DSLContext db, ObjectProvider<Records> records, Values values, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.values = values;
        this.companies = companies;
    }

    private static BigDecimal add(BigDecimal a, BigDecimal b) { return Report.sum(a, b); }
    private static BigDecimal amount(org.jooq.Record r, int at) { return r.get(at, BigDecimal.class); }
    private static String asset(UUID id) { return "/r/" + ASSET + "/" + id; }

    @Bean
    Report assetsValue() {
        return new Report("assets.value", "Value of assets", "What each asset cost, how much of that is depreciated, and what is left in the books on a day.", Values.SEE, List.of(ON, ONLY), a -> {
            var on = a.date("on");
            var sheet = sheet(text("Asset"), text("Number"), text("Category"), money("Cost"), money("Depreciated"), money("Book value"));
            BigDecimal cost = BigDecimal.ZERO, gone = BigDecimal.ZERO;
            for (var r : db.fetch("WITH " + WORTH + " SELECT a.id, a.name, a.number, c.name, w.cost, w.depreciated FROM worth w JOIN assets.asset a ON a.id = w.asset_id JOIN assets.category c ON c.id = a.category_id WHERE w.cost > 0 AND (?::uuid IS NULL OR c.id = ?::uuid) ORDER BY c.name, a.number",
                    on, on, a.link("category"), a.link("category"))) {
                sheet.row(0, asset(r.get(0, UUID.class)), r.get(1), r.get(2), r.get(3), amount(r, 4), amount(r, 5), amount(r, 4).subtract(amount(r, 5)));
                cost = cost.add(amount(r, 4));
                gone = gone.add(amount(r, 5));
            }
            return sheet.total("Total", null, null, cost, gone, cost.subtract(gone)).done();
        });
    }

    @Bean
    Report assetsBooks() {
        return new Report("assets.books", "Register and books", "Compares the asset accounts in the books with what the register adds up to. They should be the same.", Values.SEE, List.of(ON), a -> {
            var on = a.date("on");
            var sheet = sheet(text("Account"), money("Register"), money("Books"), money("Difference"));
            BigDecimal register = BigDecimal.ZERO, books = BigDecimal.ZERO;
            boolean differs = false;
            for (var r : db.fetch(BOOKS + " ORDER BY 2", on, on, on)) {
                sheet.row(0, "/r/accounting.account/" + r.get(0), r.get(1), amount(r, 2), amount(r, 3), amount(r, 3).subtract(amount(r, 2)));
                register = register.add(amount(r, 2));
                books = books.add(amount(r, 3));
                differs |= amount(r, 2).compareTo(amount(r, 3)) != 0;
            }
            sheet.total("Total", register, books, books.subtract(register));
            if (differs) sheet.problem("Someone posted to these accounts without the register. Record those assets with an opening value from the same account, or correct the entry.");
            return sheet.done();
        });
    }

    @Bean
    Report assetsLocation() {
        return new Report("assets.location", "Where assets are", "Each asset with its place and who has it now. Parts are where the asset is that they belong to.", AssetsTypes.REPORTS, List.of(Field.link("place", "Only place", PLACE), ONLY), a -> {
            var sheet = sheet(text("Asset"), text("Number"), text("With"), date("Since"), date("Expected back"), text("Part of"));
            var place = "\0";
            int count = 0;
            for (var r : db.fetch("WITH RECURSIVE " + Holding.TOP + """
                    SELECT a.id, a.name, a.number, coalesce(u.name, c.name), h.started_at::date, h.due_back_on, CASE WHEN o.id <> a.id THEN o.name END, coalesce(p.name, 'No place')
                      FROM top JOIN assets.asset a ON a.id = top.id JOIN assets.asset o ON o.id = top.root LEFT JOIN assets.place p ON p.id = o.place_id LEFT JOIN platform.app_user u ON u.id = o.holder_id
                      LEFT JOIN contacts.contact c ON c.id = o.holder_contact_id LEFT JOIN assets.assignment h ON h.asset_id = o.id AND h.ended_at IS NULL
                     WHERE a.archived_at IS NULL AND a.state <> 'DISPOSED' AND (?::uuid IS NULL OR o.place_id = ?::uuid) AND (?::uuid IS NULL OR a.category_id = ?::uuid) ORDER BY p.name NULLS LAST, p.id, a.number""", a.link("place"), a.link("place"), a.link("category"), a.link("category"))) {
                if (!place.equals(r.get(7))) sheet.heading(place = r.get(7, String.class));
                sheet.row(1, asset(r.get(0, UUID.class)), r.get(1), r.get(2), r.get(3), r.get(4, LocalDate.class), r.get(5, LocalDate.class), r.get(6));
                count++;
            }
            return sheet.note(count == 1 ? "1 asset." : count + " assets.").done();
        });
    }

    @Bean
    Report assetsCost() {
        return new Report("assets.cost", "Cost of maintenance", "What finished work orders cost, for each asset. Labour is hours times the rate. These amounts are for comparing and are not posted, as wages, stock and bills are in the books already.", Values.SEE, List.of(FROM, TO, ONLY), a -> {
            var sheet = sheet(text("Asset"), text("Number"), number("Orders"), number("Hours"), money("Labour"), money("Parts"), money("Outside"), money("Total"));
            var sums = new BigDecimal[6];
            for (var r : db.fetch("SELECT a.id, a.name, a.number, count(*), sum(w.labour_hours), sum(w.labour_cost), sum(w.parts_cost), sum(w.outside_cost), sum(w.total_cost) FROM assets.work_order w JOIN assets.asset a ON a.id = w.asset_id WHERE w.state = 'DONE' AND w.archived_at IS NULL AND w.finished_on BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR a.category_id = ?::uuid) GROUP BY a.id ORDER BY sum(w.total_cost) DESC, a.number",
                    a.date("from"), a.date("to"), a.link("category"), a.link("category"))) {
                sheet.row(0, asset(r.get(0, UUID.class)), r.get(1), r.get(2), amount(r, 3), amount(r, 4), amount(r, 5), amount(r, 6), amount(r, 7), amount(r, 8));
                for (int i = 0; i < 6; i++) sums[i] = add(sums[i], amount(r, i + 3));
            }
            return sheet.total("Total", null, sums[0], sums[1], sums[2], sums[3], sums[4], sums[5]).done();
        });
    }

    @Bean
    Report assetsDowntime() {
        return new Report("assets.downtime", "Downtime", "How many hours assets could not be used, from finished work orders.", AssetsTypes.REPORTS, List.of(FROM, TO, ONLY), a -> {
            var sheet = sheet(text("Asset"), text("Number"), number("Times"), number("Hours"), number("Longest"));
            BigDecimal times = BigDecimal.ZERO, hours = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT a.id, a.name, a.number, count(*), sum(w.downtime_hours), max(w.downtime_hours) FROM assets.work_order w JOIN assets.asset a ON a.id = w.asset_id WHERE w.state = 'DONE' AND w.archived_at IS NULL AND w.downtime_hours > 0 AND w.finished_on BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR a.category_id = ?::uuid) GROUP BY a.id ORDER BY sum(w.downtime_hours) DESC, a.number",
                    a.date("from"), a.date("to"), a.link("category"), a.link("category"))) {
                sheet.row(0, asset(r.get(0, UUID.class)), r.get(1), r.get(2), amount(r, 3), amount(r, 4), amount(r, 5));
                times = times.add(amount(r, 3));
                hours = hours.add(amount(r, 4));
            }
            return sheet.total("Total", null, times, hours, null).done();
        });
    }

    @Bean
    Report assetsFailures() {
        return new Report("assets.failures", "Failures", "How often assets break, from finished repairs. Days between failures are the days asked for, divided by the repairs. Hours to repair are the hours it could not be used.", AssetsTypes.REPORTS, List.of(FROM, TO, ONLY), a -> {
            var sheet = sheet(text("Asset"), text("Number"), number("Repairs"), number("Days between failures"), number("Hours to repair"), text("Most common cause"));
            BigDecimal repairs = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT a.id, a.name, a.number, count(*), round((?::date - greatest(?::date, coalesce(a.bought_on, ?::date)) + 1)::numeric / count(*), 1), round(avg(w.downtime_hours), 1),
                           CASE mode() WITHIN GROUP (ORDER BY w.cause) WHEN 'WEAR' THEN 'Worn out' WHEN 'MISUSE' THEN 'Used wrongly' WHEN 'NO_CARE' THEN 'Not looked after' WHEN 'PART' THEN 'Bad part' WHEN 'POWER' THEN 'Power or supply' WHEN 'ACCIDENT' THEN 'Accident' WHEN 'OTHER' THEN 'Something else' END
                      FROM assets.work_order w JOIN assets.asset a ON a.id = w.asset_id WHERE w.state = 'DONE' AND w.kind = 'REPAIR' AND w.archived_at IS NULL AND w.finished_on BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR a.category_id = ?::uuid) GROUP BY a.id ORDER BY count(*) DESC, a.number""",
                    a.date("to"), a.date("from"), a.date("from"), a.date("from"), a.date("to"), a.link("category"), a.link("category"))) {
                sheet.row(0, asset(r.get(0, UUID.class)), r.get(1), r.get(2), amount(r, 3), amount(r, 4), amount(r, 5), r.get(6));
                repairs = repairs.add(amount(r, 3));
            }
            return sheet.total("Total", null, repairs, null, null, null).done();
        });
    }

    @Bean
    Report assetsReplace() {
        return new Report("assets.replace", "Repair or replace", "What each asset cost to keep in the last 12 months against its price. The books keep the price from when it was bought, so ask for a price of today before you decide.", Values.SEE,
                List.of(ON, ONLY, Field.of("percent", "Point out when keeping costs this % of the price", Kind.WHOLE_NUMBER).startingWith("50")), a -> {
            var sheet = sheet(text("Asset"), text("Number"), number("Age in years"), money("Price"), money("Left in the books"), money("Keeping it, 12 months"), money("Keeping it, 12 months before"), number("% of the price"), number("Hours not usable"), text("Look at it"));
            int from = a.values().get("percent") instanceof Integer n ? n : 50;
            for (var r : db.fetch("""
                    SELECT a.id, a.name, a.number, round((?::date - a.bought_on) / 365.25, 1), nullif(a.cost, 0), nullif(a.book_value, 0), w.now, w.before, round(100 * w.now / nullif(a.cost, 0)), w.hours
                      FROM assets.asset a CROSS JOIN LATERAL (SELECT coalesce(sum(o.total_cost) FILTER (WHERE o.finished_on > ?::date - 365), 0) AS now, coalesce(sum(o.total_cost) FILTER (WHERE o.finished_on <= ?::date - 365), 0) AS before, coalesce(sum(o.downtime_hours) FILTER (WHERE o.finished_on > ?::date - 365), 0) AS hours
                             FROM assets.work_order o WHERE o.asset_id = a.id AND o.state = 'DONE' AND o.archived_at IS NULL AND o.finished_on > ?::date - 730 AND o.finished_on <= ?::date) w
                     WHERE a.archived_at IS NULL AND a.state <> 'DISPOSED' AND w.now + w.before > 0 AND (?::uuid IS NULL OR a.category_id = ?::uuid) ORDER BY w.now / nullif(a.cost, 0) DESC NULLS LAST, w.now DESC, a.number""",
                    a.date("on"), a.date("on"), a.date("on"), a.date("on"), a.date("on"), a.date("on"), a.link("category"), a.link("category"))) {
                var part = amount(r, 8);
                sheet.row(0, asset(r.get(0, UUID.class)), r.get(1), r.get(2), amount(r, 3), amount(r, 4), amount(r, 5), amount(r, 6), amount(r, 7), part, amount(r, 9), part != null && part.compareTo(BigDecimal.valueOf(from)) >= 0 ? "Replacing may cost less" : null);
            }
            return sheet.done();
        });
    }

    @Bean
    Report assetsOverdue() {
        return new Report("assets.overdue", "Overdue work", "Work orders that should have been finished before this day, oldest first.", AssetsTypes.REPORTS, List.of(ON), a -> {
            var sheet = sheet(text("Work"), text("Number"), text("Asset"), text("Who does it"), text("Priority"), date("Due on"), number("Days late"));
            int count = 0;
            for (var r : db.fetch("SELECT w.id, w.title, w.number, a.name, u.name, initcap(w.priority), w.due_on, ?::date - w.due_on FROM assets.work_order w JOIN assets.asset a ON a.id = w.asset_id LEFT JOIN platform.app_user u ON u.id = w.assignee_id WHERE w.state IN ('OPEN', 'STARTED') AND w.archived_at IS NULL AND w.due_on < ?::date ORDER BY w.due_on, w.number", a.date("on"), a.date("on"))) {
                sheet.row(0, "/r/" + WORK_ORDER + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6, LocalDate.class), amount(r, 7));
                count++;
            }
            return sheet.note(count == 0 ? "Nothing is late." : null).done();
        });
    }

    @Bean
    Report assetsDepreciationPlan() {
        return new Report("assets.depreciation_plan", "Depreciation plan", "What is posted and what is still to come, month by month or for each asset. Assets that lose value by use are only counted for months that are posted.", Values.SEE,
                List.of(FROM, Field.of("last", "Until, empty for a year from now", Kind.DATE), Field.choice("by", "Show", "MONTH", "Months", "ASSET", "Assets"), ONLY), a -> {
            var until = a.date("last") == null ? companies.get().today().plusYears(1) : a.date("last");
            YearMonth first = YearMonth.from(a.date("from")), last = YearMonth.from(until);
            if (last.isBefore(first)) throw Problem.invalidField("last", "This is before the first month.");
            if (first.plusYears(50).isBefore(last)) throw Problem.invalidField("last", "Choose at most 50 years.");
            boolean byAsset = "ASSET".equals(a.text("by"));
            var months = new TreeMap<YearMonth, BigDecimal[]>();
            var sheet = byAsset ? sheet(text("Asset"), text("Number"), money("Posted"), money("Still to come"), money("Book value then")) : sheet(text("Month"), money("Posted"), money("Still to come"), money("Total"));
            BigDecimal posted = BigDecimal.ZERO, coming = BigDecimal.ZERO, worth = BigDecimal.ZERO;
            for (var id : db.fetch("SELECT id FROM assets.asset WHERE archived_at IS NULL AND (?::uuid IS NULL OR category_id = ?::uuid) AND id IN (SELECT asset_id FROM assets.value_change WHERE undone_on IS NULL) ORDER BY number", a.link("category"), a.link("category")).getValues(0, UUID.class)) {
                var asset = records.getObject().get(ASSET, id);
                BigDecimal before = BigDecimal.ZERO, after = BigDecimal.ZERO;
                for (var r : db.fetch("SELECT month, depreciation FROM assets.value_change WHERE asset_id = ?::uuid AND undone_on IS NULL AND kind = 'DEPRECIATION' AND month BETWEEN ?::date AND ?::date", id, first.atDay(1), last.atDay(1))) {
                    before = before.add(amount(r, 1));
                    var cell = months.computeIfAbsent(YearMonth.from(r.get(0, LocalDate.class)), m -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                    cell[0] = cell[0].add(amount(r, 1));
                }
                var book = asset.number("bookValue");
                for (var p : values.planned(asset, last)) {
                    book = p.bookValue();
                    var month = YearMonth.from(p.month());
                    if (month.isBefore(first)) continue;
                    after = after.add(p.amount());
                    var cell = months.computeIfAbsent(month, m -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                    cell[1] = cell[1].add(p.amount());
                }
                if (byAsset && (before.signum() != 0 || after.signum() != 0)) sheet.row(0, asset(id), asset.text("name"), asset.text("number"), before, after, book);
                posted = posted.add(before);
                coming = coming.add(after);
                if (before.signum() != 0 || after.signum() != 0) worth = worth.add(book);
            }
            if (byAsset) return sheet.total("Total", null, posted, coming, worth).done();
            months.forEach((m, v) -> sheet.row(0, null, m.format(MONTH), v[0], v[1], v[0].add(v[1])));
            return sheet.total("Total", posted, coming, posted.add(coming)).done();
        });
    }
}
