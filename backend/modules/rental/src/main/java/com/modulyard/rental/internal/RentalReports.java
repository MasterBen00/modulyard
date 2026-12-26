package com.modulyard.rental.internal;

import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.reports.Report;
import com.modulyard.rental.Rental;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Whether the things earn their place, and what goes wrong with them. */
@Configuration
class RentalReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    /** What was really out: from the handover until the return, and as planned where that did not happen yet. */
    static final String TIMES = """
            WITH time AS (SELECT h.item_id, h.contract_id, h.unit_id, h.quantity, c.state, h.ends_at, h.out_at, h.back_at, (h.terms->>'grace')::int AS grace, coalesce(h.out_at, h.starts_at) AS began,
                                 coalesce(h.back_at, CASE WHEN h.out_at IS NOT NULL THEN greatest(h.ends_at, now()) ELSE h.ends_at END) AS ended
                            FROM rental.hire h JOIN rental.contract c ON c.id = h.contract_id WHERE NOT h.kit AND c.archived_at IS NULL AND c.state NOT IN ('QUOTE', 'CANCELLED')) """;

    private final DSLContext db;
    private final Company.Current companies;

    RentalReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal all) { return all.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(all, 1, RoundingMode.HALF_UP); }
    private OffsetDateTime start(LocalDate day) { return Contracts.utc(day.atStartOfDay(companies.get().timeZone())); }

    @Bean
    Report rentalUse() {
        return new Report("rental.use", "Use of rental items", "How much of the time each item was with customers. Cleaning time and blocked days are not counted as use.", RentalTypes.REPORTS, List.of(FROM, TO), a -> {
            var from = start(a.date("from"));
            var to = start(a.date("to").plusDays(1));
            var sheet = sheet(text("Item"), number("Pieces"), number("Rentals"), number("Days rented"), number("Used %"));
            var length = BigDecimal.valueOf(java.time.Duration.between(from, to).toHours()).divide(BigDecimal.valueOf(24), 4, RoundingMode.HALF_UP);
            BigDecimal pieces = BigDecimal.ZERO, rentals = BigDecimal.ZERO, days = BigDecimal.ZERO;
            for (var r : db.fetch(TIMES + """
                    SELECT i.id, i.name, CASE i.kind WHEN 'COUNTED' THEN i.stock ELSE (SELECT count(*) FROM rental.unit u WHERE u.item_id = i.id AND u.archived_at IS NULL AND u.state <> 'RETIRED') END, count(DISTINCT t.contract_id),
                           round(coalesce(sum(t.quantity * extract(epoch FROM least(t.ended, ?::timestamptz) - greatest(t.began, ?::timestamptz)) / 86400), 0), 1)
                      FROM rental.item i LEFT JOIN time t ON t.item_id = i.id AND t.began < ?::timestamptz AND t.ended > ?::timestamptz WHERE i.kind <> 'KIT' AND (i.archived_at IS NULL OR t.contract_id IS NOT NULL) GROUP BY i.id ORDER BY 5 DESC, 2""", to, from, to, from)) {
                var have = r.get(2, BigDecimal.class);
                var used = r.get(4, BigDecimal.class);
                sheet.row(0, "/r/" + Rental.ITEM + "/" + r.get(0), r.get(1, String.class), have, r.get(3, BigDecimal.class), used, percent(used, have.multiply(length)));
                pieces = pieces.add(have);
                rentals = rentals.add(r.get(3, BigDecimal.class));
                days = days.add(used);
            }
            return sheet.total("Total", pieces, rentals, days, percent(days, pieces.multiply(length))).note("The number of pieces is the one of today. A rental with two items counts for both.").done();
        });
    }

    /** @return how much of its price a list should have, in percent */
    static int step(BigDecimal used) {
        double u = used.doubleValue();
        return u >= 80 ? 110 : u >= 65 ? 105 : u < 15 ? 90 : 100;
    }

    @Bean
    Report rentalPrices() {
        return new Report("rental.prices", "Ideas for prices", "Which prices could go up or down, from how much the items on them were used. Nothing changes by itself.", RentalTypes.REPORTS, List.of(FROM, TO), a -> {
            var from = start(a.date("from"));
            var to = start(a.date("to").plusDays(1));
            var length = BigDecimal.valueOf(java.time.Duration.between(from, to).toHours()).divide(BigDecimal.valueOf(24), 4, RoundingMode.HALF_UP);
            var sheet = sheet(text("Price list"), number("Pieces"), number("Used %"), text("Price for each"), money("Now"), money("Idea"), text("Why"));
            boolean enough = length.compareTo(BigDecimal.valueOf(27)) >= 0;
            for (var r : db.fetch(TIMES + """
                    , item AS (SELECT i.id, i.rate_id, CASE i.kind WHEN 'COUNTED' THEN i.stock ELSE (SELECT count(*) FROM rental.unit u WHERE u.item_id = i.id AND u.archived_at IS NULL AND u.state <> 'RETIRED') END AS pieces,
                           (SELECT coalesce(sum(t.quantity * extract(epoch FROM least(t.ended, ?::timestamptz) - greatest(t.began, ?::timestamptz)) / 86400), 0) FROM time t WHERE t.item_id = i.id AND t.began < ?::timestamptz AND t.ended > ?::timestamptz) AS days
                      FROM rental.item i WHERE i.kind <> 'KIT' AND i.archived_at IS NULL)
                    SELECT r.id, r.name, p.pieces, p.days, l.per, l.price FROM rental.rate r
                      JOIN (SELECT rate_id, sum(pieces) AS pieces, sum(days) AS days FROM item GROUP BY rate_id) p ON p.rate_id = r.id
                      JOIN LATERAL (SELECT per, price FROM rental.rate_price WHERE parent_id = r.id AND season_id IS NULL ORDER BY array_position(ARRAY['DAY', 'HOUR', 'WEEK', 'MONTH'], per) LIMIT 1) l ON true
                     WHERE r.archived_at IS NULL AND p.pieces > 0 ORDER BY p.days / p.pieces DESC, r.name""", to, from, to, from)) {
                var used = percent(r.get(3, BigDecimal.class), r.get(2, BigDecimal.class).multiply(length));
                int step = enough ? step(used) : 100;
                var price = r.get(5, BigDecimal.class);
                sheet.row(0, "/r/" + Rental.RATE + "/" + r.get(0), r.get(1, String.class), r.get(2, BigDecimal.class), used, Pricing.Per.valueOf(r.get(4, String.class)).word, price,
                        step == 100 ? null : price.multiply(BigDecimal.valueOf(step)).movePointLeft(2).round(new java.math.MathContext(3, RoundingMode.HALF_UP)),
                        !enough ? "Choose 4 weeks or more" : step > 105 ? "Almost always rented" : step > 100 ? "Rented most of the time" : step < 100 ? "Rarely rented" : "Fits");
            }
            return sheet.note("Above 80% use the idea is 10% more, above 65% it is 5% more, and below 15% it is 10% less. Look at the season and at the prices of others too, before you change a price list.").done();
        });
    }

    @Bean
    Report rentalIncome() {
        return new Report("rental.income", "Rental income", "Everything that was charged on these days, less what was taken back. With tax. Deposits are not income.", RentalTypes.REPORTS,
                List.of(FROM, TO, Field.choice("by", "For each", "ITEM", "Item", "CUSTOMER", "Customer").startingWith("ITEM")), a -> {
            boolean customer = "CUSTOMER".equals(a.text("by"));
            var sheet = sheet(text(customer ? "Customer" : "Item"), money("Rent"), money("Late fees"), money("Damage and loss"), money("Other"), money("Total"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT x.id, coalesce(x.name, 'Not for one item'), sum(CASE WHEN c.kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY') THEN c.amount ELSE 0 END), sum(CASE WHEN c.kind = 'LATE' THEN c.amount ELSE 0 END), sum(CASE WHEN c.kind IN ('DAMAGE', 'MISSING', 'REPAIR') THEN c.amount ELSE 0 END), sum(CASE WHEN c.kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY', 'LATE', 'DAMAGE', 'MISSING', 'REPAIR') THEN 0 ELSE c.amount END), sum(c.amount)"
                    + " FROM rental.charge c JOIN rental.contract t ON t.id = c.contract_id LEFT JOIN " + (customer ? "contacts.contact x ON x.id = t.contact_id" : "rental.item x ON x.id = c.item_id") + " WHERE c.made_at >= ?::timestamptz AND c.made_at < ?::timestamptz GROUP BY x.id ORDER BY 7 DESC, 2", start(a.date("from")), start(a.date("to").plusDays(1)))) {
                var n = new BigDecimal[5];
                for (int i = 0; i < 5; i++) sum[i] = sum[i].add(n[i] = r.get(i + 2, BigDecimal.class));
                sheet.row(0, r.get(0) == null ? null : "/r/" + (customer ? Contacts.CONTACT : Rental.ITEM) + "/" + r.get(0), r.get(1, String.class), n[0], n[1], n[2], n[3], n[4]);
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3], sum[4]).done();
        });
    }

    /** Meant for a decision: keep it, sell it, or change its price. */
    @Bean
    Report rentalProfit() {
        return new Report("rental.profit", "Profit of each item", "What each item earned on these days, less what was paid for it on the same days, and how much of its price has come back since you bought it.", RentalTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Item"), money("Earned"), money("Costs"), money("Profit"), money("Bought for"), money("Earned so far, less costs"), number("Price is back %"));
            OffsetDateTime from = start(a.date("from")), to = start(a.date("to").plusDays(1));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("""
                    SELECT i.id, i.name, coalesce(e.now, 0), coalesce(c.now, 0), CASE i.kind WHEN 'COUNTED' THEN i.paid * i.stock ELSE (SELECT sum(coalesce(u.paid, i.paid)) FROM rental.unit u WHERE u.item_id = i.id) END, coalesce(e.ever, 0) - coalesce(c.ever, 0)
                      FROM rental.item i
                      LEFT JOIN (SELECT item_id, sum(amount) FILTER (WHERE made_at >= ?::timestamptz AND made_at < ?::timestamptz) AS now, sum(amount) AS ever FROM rental.charge GROUP BY item_id) e ON e.item_id = i.id
                      LEFT JOIN (SELECT item_id, sum(amount) FILTER (WHERE date BETWEEN ?::date AND ?::date) AS now, sum(amount) AS ever FROM rental.upkeep WHERE archived_at IS NULL GROUP BY item_id) c ON c.item_id = i.id
                     WHERE i.kind <> 'KIT' AND (i.archived_at IS NULL OR e.now IS NOT NULL OR c.now IS NOT NULL) ORDER BY coalesce(e.now, 0) - coalesce(c.now, 0) DESC, i.name""", from, to, a.date("from"), a.date("to"))) {
                BigDecimal earned = r.get(2, BigDecimal.class), cost = r.get(3, BigDecimal.class), paid = r.get(4, BigDecimal.class), ever = r.get(5, BigDecimal.class);
                sheet.row(0, "/r/" + Rental.ITEM + "/" + r.get(0), r.get(1, String.class), earned, cost, earned.subtract(cost), paid, ever, paid == null || paid.signum() == 0 ? null : percent(ever, paid));
                var n = new BigDecimal[] {earned, cost, earned.subtract(cost), paid == null ? BigDecimal.ZERO : paid, ever};
                for (int i = 0; i < 5; i++) sum[i] = sum[i].add(n[i]);
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3], sum[4], null).note("What was earned is with tax, as on the report Rental income. Rent of a kit counts for the kit's line on the contract, so it is not here. Costs are those you add under Costs of items.").done();
        });
    }

    @Bean
    Report rentalLate() {
        return new Report("rental.late", "Late returns", "Items that had to come back on these days and came late, or are still out.", RentalTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Rental"), text("Customer"), text("Item"), text("Due"), text("State"), number("Hours late"));
            var zone = companies.get().timeZone();
            for (var r : db.fetch(TIMES + """
                    SELECT c.id, c.number, p.name, i.name || coalesce(', ' || u.name, ''), t.ends_at, t.back_at IS NULL, round(extract(epoch FROM t.ended - t.ends_at) / 3600, 1)
                      FROM time t JOIN rental.contract c ON c.id = t.contract_id JOIN contacts.contact p ON p.id = c.contact_id JOIN rental.item i ON i.id = t.item_id LEFT JOIN rental.unit u ON u.id = t.unit_id
                     WHERE t.out_at IS NOT NULL AND t.ended > t.ends_at + t.grace * interval '1 minute' AND t.ends_at >= ?::timestamptz AND t.ends_at < ?::timestamptz ORDER BY t.ends_at DESC, c.number, 4""", start(a.date("from")), start(a.date("to").plusDays(1)))) {
                var due = r.get(4, OffsetDateTime.class).atZoneSameInstant(zone);
                sheet.row(0, "/r/" + Rental.CONTRACT + "/" + r.get(0), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), companies.get().date(due.toLocalDate()) + " " + due.toLocalTime().toString().substring(0, 5), r.get(5, Boolean.class) ? "Still out" : "Back", r.get(6, BigDecimal.class));
            }
            return sheet.done();
        });
    }

    @Bean
    Report rentalDamages() {
        return new Report("rental.damages", "Damage and loss", "Damage cases that started on these days, for each item.", RentalTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Item"), number("Cases"), number("Still open"), number("Dropped"), money("Charged"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT i.id, i.name, count(*), count(*) FILTER (WHERE d.state = 'OPEN'), count(*) FILTER (WHERE d.state = 'DROPPED'), coalesce(sum(d.amount) FILTER (WHERE d.state = 'CHARGED'), 0) FROM rental.damage d JOIN rental.item i ON i.id = d.item_id WHERE d.created_at >= ?::timestamptz AND d.created_at < ?::timestamptz GROUP BY i.id ORDER BY 6 DESC, 3 DESC, 2", start(a.date("from")), start(a.date("to").plusDays(1)))) {
                var n = new BigDecimal[4];
                for (int i = 0; i < 4; i++) sum[i] = sum[i].add(n[i] = r.get(i + 2, BigDecimal.class));
                sheet.row(0, "/r/" + Rental.ITEM + "/" + r.get(0), r.get(1, String.class), n[0], n[1], n[2], n[3]);
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3]).done();
        });
    }
}
