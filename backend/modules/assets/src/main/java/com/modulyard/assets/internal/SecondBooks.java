package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.ASSET;
import static com.modulyard.assets.Assets.BOOK;
import static com.modulyard.assets.Assets.CATEGORY;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Counts what assets lose a second time by other rules, a year at a time, as tax laws do. The accounts stay as they are. */
@Configuration
class SecondBooks {

    /** @param first percent of a usual year that counts in the year it was bought; @param most the cost above this does not count */
    record Rule(String way, BigDecimal rate, BigDecimal first, BigDecimal most) {}
    record Bought(LocalDate on, BigDecimal cost) {}
    /** @param gone what was left when the asset was sold or thrown away */
    record Year(BigDecimal start, BigDecimal added, BigDecimal lost, BigDecimal gone, BigDecimal end) {}

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final DSLContext db;
    private final Company.Current companies;

    SecondBooks(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Bean
    RecordType assetsBook() {
        return RecordType.forSetUp(BOOK, "Second book", "Second books", "assets.book", "name", Field.text("name", "Name, such as Tax").asRequired().searchable(),
                Field.lines("rules", "Rules", "assets.book_rule", Field.link("categoryId", "Category", CATEGORY).asRequired(), Field.choice("way", "Each year it loses", "REDUCING", "A part of what is left", "STRAIGHT", "A part of the price").asRequired(),
                        Field.of("rate", "Percent a year", Kind.DECIMAL).asRequired(), Field.of("firstYear", "In the first year, % of that", Kind.DECIMAL), Field.of("mostCost", "Count at most this price", Kind.MONEY)),
                Field.of("note", "Note, such as the law it follows", Kind.LONG_TEXT).hiddenInList()).beforeSave(SecondBooks::check);
    }

    private static void check(Draft d) {
        var seen = new HashSet<Object>();
        for (int i = 0; i < d.lines("rules").size(); i++) {
            var line = d.lines("rules").get(i);
            var at = "rules." + i + ".";
            if (line.get("firstYear") == null) line.put("firstYear", HUNDRED);
            if (line.get("rate") instanceof BigDecimal r && (r.signum() <= 0 || r.compareTo(HUNDRED) > 0)) d.problem(at + "rate", "Enter more than 0 and at most 100.");
            var first = (BigDecimal) line.get("firstYear");
            if (first.signum() < 0 || first.compareTo(BigDecimal.valueOf(1000)) > 0) d.problem(at + "firstYear", "Enter a number from 0 to 1000.");
            if (line.get("mostCost") instanceof BigDecimal m && m.signum() <= 0) d.problem(at + "mostCost", "Enter more than 0, or leave it empty.");
            if (line.get("categoryId") != null && !seen.add(line.get("categoryId"))) d.problem(at + "categoryId", "There is a rule for this category already.");
        }
    }

    /**
     * The year that begins on this day, after going through all years before it. In the year an asset leaves it loses nothing more, and
     * what was left goes out.
     */
    static Year year(Rule rule, List<Bought> bought, LocalDate left, LocalDate start, LocalDate firstStart, int decimals) {
        BigDecimal rest = BigDecimal.ZERO, counted = BigDecimal.ZERO;
        for (var from = firstStart; ; from = from.plusYears(1)) {
            var next = from.plusYears(1);
            var added = BigDecimal.ZERO;
            for (var b : bought) if (!b.on().isBefore(from) && b.on().isBefore(next)) added = added.add(b.cost());
            if (rule.most() != null) added = added.min(rule.most().subtract(counted)).max(BigDecimal.ZERO);
            boolean leaves = left != null && left.isBefore(next);
            var old = rule.way().equals("STRAIGHT") ? counted : rest;
            var lost = leaves ? BigDecimal.ZERO : old.add(added.multiply(rule.first()).divide(HUNDRED)).multiply(rule.rate()).divide(HUNDRED, decimals, RoundingMode.HALF_UP).min(rest.add(added));
            var gone = leaves ? rest.add(added) : BigDecimal.ZERO;
            var end = rest.add(added).subtract(lost).subtract(gone);
            if (!from.isBefore(start)) return new Year(rest, added, lost, gone, end);
            if (leaves) return new Year(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
            rest = end;
            counted = counted.add(added);
        }
    }

    @Bean
    Report assetsSecondBook() {
        return new Report("assets.second_book", "Second book", "What assets lose in one business year by the rules of a second book, next to their value in the accounts. Nothing is posted. Ask a tax adviser which rates apply.", Values.SEE,
                List.of(Field.link("book", "Book", BOOK), Field.of("on", "The business year with this day", Kind.DATE)), a -> {
            var sheet = sheet(text("Asset"), text("Category"), money("At the start"), money("Bought"), money("Lost in the year"), money("Sold or gone"), money("At the end"), money("In the accounts"), money("Difference"));
            var book = a.link("book") != null ? a.link("book") : db.fetch("SELECT id FROM assets.book WHERE archived_at IS NULL ORDER BY name, id LIMIT 1").getValues(0, UUID.class).stream().findFirst().orElse(null);
            if (book == null) return sheet.note("There is no second book yet. Add one under \"Second books\" with a rule for each category.").done();
            var company = companies.get();
            var start = company.yearStart(a.date("on") == null ? company.today() : a.date("on"));
            var end = start.plusYears(1).minusDays(1);
            var sums = new BigDecimal[7];
            java.util.Arrays.fill(sums, BigDecimal.ZERO);
            int found = 0;
            for (var r : db.fetch("""
                    SELECT a.id, a.name, c.name, u.way, u.rate, u.first_year, u.most_cost, (SELECT max(d.date) FROM assets.disposal d WHERE d.asset_id = a.id AND d.state = 'DONE' AND d.archived_at IS NULL),
                           (SELECT coalesce(sum(v.cost - v.depreciation), 0) FROM assets.value_change v WHERE v.asset_id = a.id AND v.undone_on IS NULL AND v.date <= ?::date)
                      FROM assets.asset a JOIN assets.category c ON c.id = a.category_id JOIN assets.book_rule u ON u.category_id = c.id AND u.parent_id = ?::uuid WHERE a.archived_at IS NULL ORDER BY c.name, a.number, a.id LIMIT 10000""", end, book)) {
                // An asset that was here before the books began counts from the day it was bought.
                var bought = db.resultQuery("SELECT CASE WHEN v.kind = 'OPENING' THEN coalesce(a.bought_on, v.date) ELSE v.date END, v.cost FROM assets.value_change v JOIN assets.asset a ON a.id = v.asset_id WHERE v.asset_id = ?::uuid AND v.undone_on IS NULL AND v.kind IN ('PURCHASE', 'OPENING', 'IMPROVEMENT') AND v.cost > 0", r.get(0))
                        .fetch(b -> new Bought(b.get(0, LocalDate.class), b.get(1, BigDecimal.class)));
                var first = bought.stream().map(Bought::on).min(java.util.Comparator.naturalOrder()).orElse(null);
                if (first == null || first.isAfter(end)) continue;
                var y = year(new Rule(r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class)), bought, r.get(7, LocalDate.class), start, company.yearStart(first), Company.decimals(company.currencyCode()));
                if (y.start().signum() == 0 && y.added().signum() == 0) continue;
                var accounts = r.get(8, BigDecimal.class);
                var row = new BigDecimal[] {y.start(), y.added(), y.lost(), y.gone(), y.end(), accounts, accounts.subtract(y.end())};
                for (int i = 0; i < row.length; i++) sums[i] = sums[i].add(row[i]);
                sheet.row(0, "/r/" + ASSET + "/" + r.get(0), r.get(1), r.get(2), row[0], row[1], row[2], row[3], row[4], row[5], row[6]);
                found++;
            }
            sheet.note("Business year from " + company.date(start) + " to " + company.date(end) + ". Assets in a category without a rule are left out.");
            return found == 0 ? sheet.done() : sheet.total("Total", null, sums[0], sums[1], sums[2], sums[3], sums[4], sums[5], sums[6]).done();
        });
    }
}
