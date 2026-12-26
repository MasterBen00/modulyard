package com.modulyard.property.internal;

import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.reports.Report;
import com.modulyard.property.Property;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Whether the property is let, paid for, and what it costs. */
@Configuration
class PropertyReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);

    private final DSLContext db;
    private final Company.Current companies;

    PropertyReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal all) { return all.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(all, 1, RoundingMode.HALF_UP); }
    private LocalDate day(LocalDate asked) { return asked == null ? companies.get().today() : asked; }

    @Bean
    Report propertyOccupancy() {
        return new Report("property.occupancy", "Occupancy", "How many units of each property are let on one day. Shared areas are not counted.", PropertyTypes.REPORTS, List.of(Field.of("on", "On", Kind.DATE).startingWith("TODAY")), a -> {
            var on = day(a.date("on"));
            var sheet = sheet(text("Property"), number("Units"), number("Let"), number("Empty"), number("Let %"), money("Usual rent of empty units"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("""
                    SELECT p.id, p.name, count(u.id), count(l.id), count(u.id) - count(l.id), coalesce(sum(u.rent) FILTER (WHERE l.id IS NULL), 0) FROM property.property p JOIN property.unit u ON u.property_id = p.id AND u.kind <> 'SHARED' AND NOT property.divided(u.id) AND u.archived_at IS NULL
                      LEFT JOIN property.lease l ON l.unit_id = u.id AND l.state IN ('ACTIVE', 'NOTICE', 'ENDED') AND l.starts_on <= ?::date AND coalesce(l.last_on, l.ends_on, 'infinity') >= ?::date WHERE p.archived_at IS NULL GROUP BY p.id ORDER BY p.name, p.id""", on, on)) {
                var n = new BigDecimal[4];
                for (int i = 0; i < 4; i++) sum[i] = sum[i].add(n[i] = r.get(i + 2, BigDecimal.class));
                sheet.row(0, "/r/" + Property.PROPERTY + "/" + r.get(0), r.get(1, String.class), n[0], n[1], n[2], percent(n[1], n[0]), n[3]);
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], percent(sum[1], sum[0]), sum[3]).done();
        });
    }

    @Bean
    Report propertyIncome() {
        return new Report("property.income", "Property income", "What was charged for periods that begin on these days, less what was taken back. With tax. Deposits are not income.", PropertyTypes.REPORTS, List.of(FROM, TO, Field.choice("by", "For each", "PROPERTY", "Property", "UNIT", "Unit", "PAYER", "Who pays").startingWith("PROPERTY")), a -> {
            var by = a.text("by") == null ? "PROPERTY" : a.text("by");
            var sheet = sheet(text(switch (by) { case "UNIT" -> "Unit"; case "PAYER" -> "Who pays"; default -> "Property"; }), money("Rent"), money("Fees"), money("Utilities"), money("Shared costs"), money("Other"), money("Total"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            var x = switch (by) { case "UNIT" -> "(SELECT u.id, u.name || ', ' || q.name AS name FROM property.unit u JOIN property.property q ON q.id = u.property_id) x ON x.id = c.unit_id"; case "PAYER" -> "contacts.contact x ON x.id = c.contact_id"; default -> "property.property x ON x.id = c.property_id"; };
            var type = switch (by) { case "UNIT" -> Property.UNIT; case "PAYER" -> Contacts.CONTACT; default -> Property.PROPERTY; };
            for (var r : db.fetch("SELECT x.id, x.name, " + String.join(", ", List.of("RENT", "FEE", "UTILITY", "SHARED", "OTHER").stream().map(k -> "coalesce(sum(c.amount) FILTER (WHERE c.kind = '" + k + "'), 0)").toList()) + ", sum(c.amount) FROM property.charge c JOIN " + x + " WHERE c.from_date BETWEEN ?::date AND ?::date GROUP BY x.id, x.name ORDER BY 8 DESC, 2", a.date("from"), a.date("to"))) {
                var n = new BigDecimal[6];
                for (int i = 0; i < 6; i++) sum[i] = sum[i].add(n[i] = r.get(i + 2, BigDecimal.class));
                sheet.row(0, "/r/" + type + "/" + r.get(0), r.get(1, String.class), n[0], n[1], n[2], n[3], n[4], n[5]);
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3], sum[4], sum[5]).done();
        });
    }

    @Bean
    Report propertyOverdue() {
        return new Report("property.overdue", "Overdue rent and charges", "Invoices of tenants and owners that should have been paid.", PropertyTypes.REPORTS, List.of(), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Who pays"), text("Place"), text("Invoice"), text("Pay by"), number("Days late"), money("Still open"));
            var all = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT i.id, c.name, x.place, i.number, i.due_on, i.balance FROM accounting.invoice i JOIN contacts.contact c ON c.id = i.contact_id
                      JOIN LATERAL (SELECT coalesce(u.name || ', ', '') || p.name AS place FROM property.charge g JOIN property.property p ON p.id = g.property_id LEFT JOIN property.unit u ON u.id = g.unit_id WHERE g.invoice_id = i.id LIMIT 1) x ON true
                     WHERE i.state = 'OPEN' AND i.kind <> 'CREDIT' AND i.due_on < ?::date ORDER BY i.due_on, c.name, i.number""", today)) {
                sheet.row(0, "/r/accounting.invoice/" + r.get(0), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), companies.get().date(r.get(4, LocalDate.class)), BigDecimal.valueOf(ChronoUnit.DAYS.between(r.get(4, LocalDate.class), today)), r.get(5, BigDecimal.class));
                all = all.add(r.get(5, BigDecimal.class));
            }
            return sheet.total("Total", null, null, null, null, all).done();
        });
    }

    @Bean
    Report propertyExpenses() {
        return new Report("property.expenses", "Property expenses", "Shared costs that were approved, and the cost of repairs, on these days.", PropertyTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Property"), money("Shared costs"), money("Of these, charged"), money("Repairs"), money("Total"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("""
                    SELECT p.id, p.name, coalesce(c.approved, 0), coalesce(c.charged, 0), coalesce(r.cost, 0), coalesce(c.approved, 0) + coalesce(r.cost, 0) FROM property.property p
                      LEFT JOIN (SELECT property_id, sum(amount) AS approved, sum(amount) FILTER (WHERE state = 'SHARED') AS charged FROM property.cost WHERE state IN ('APPROVED', 'SHARED') AND to_date BETWEEN ?::date AND ?::date GROUP BY property_id) c ON c.property_id = p.id
                      LEFT JOIN (SELECT property_id, sum(cost) AS cost FROM property.repair WHERE state = 'DONE' AND archived_at IS NULL AND done_on BETWEEN ?::date AND ?::date GROUP BY property_id) r ON r.property_id = p.id
                     WHERE c.approved IS NOT NULL OR r.cost IS NOT NULL ORDER BY 6 DESC, 2""", a.date("from"), a.date("to"), a.date("from"), a.date("to"))) {
                var n = new BigDecimal[4];
                for (int i = 0; i < 4; i++) sum[i] = sum[i].add(n[i] = r.get(i + 2, BigDecimal.class));
                sheet.row(0, "/r/" + Property.PROPERTY + "/" + r.get(0), r.get(1, String.class), n[0], n[1], n[2], n[3]);
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3]).note("A repair that is also shared as a cost is counted in both.").done();
        });
    }

    /** For people who let the homes of others. It pays out only rent that really came in. */
    @Bean
    Report propertyOwnerStatement() {
        return new Report("property.owner_statement", "Statement for an owner", "The rent of each unit of one owner, what was really paid, less repairs in the unit and your own fee. By the share of the owner.", PropertyTypes.REPORTS,
                List.of(Field.link("ownerId", "Owner", Contacts.CONTACT).asRequired(), FROM, TO, Field.of("fee", "Your fee, % of the rent that was paid", Kind.DECIMAL).startingWith("0")), a -> {
            var fee = a.values().get("fee") instanceof BigDecimal f ? f : BigDecimal.ZERO;
            if (fee.signum() < 0 || fee.compareTo(BigDecimal.valueOf(100)) > 0) throw com.modulyard.platform.Problem.invalidField("fee", "Enter between 0 and 100.");
            int decimals = Company.decimals(companies.get().currencyCode());
            var sheet = sheet(text("Unit"), number("Share %"), money("Rent"), money("Of this paid"), money("Repairs"), money("Fee"), money("For the owner"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("""
                    SELECT u.id, u.name || ', ' || p.name, o.share, coalesce(c.rent, 0), coalesce(c.paid, 0), coalesce(r.cost, 0) FROM property.unit_owner o JOIN property.unit u ON u.id = o.parent_id JOIN property.property p ON p.id = u.property_id
                      LEFT JOIN (SELECT g.unit_id, sum(g.amount) AS rent, sum(CASE WHEN i.total <> 0 THEN g.amount * (i.total - i.balance) / i.total ELSE 0 END) AS paid
                                   FROM property.charge g LEFT JOIN accounting.invoice i ON i.id = g.invoice_id AND i.state IN ('OPEN', 'PAID') WHERE g.kind = 'RENT' AND g.from_date BETWEEN ?::date AND ?::date GROUP BY g.unit_id) c ON c.unit_id = u.id
                      LEFT JOIN (SELECT unit_id, sum(cost) AS cost FROM property.repair WHERE state = 'DONE' AND archived_at IS NULL AND done_on BETWEEN ?::date AND ?::date GROUP BY unit_id) r ON r.unit_id = u.id
                     WHERE o.contact_id = ?::uuid ORDER BY p.name, u.name, u.id""", a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.link("ownerId"))) {
                var share = r.get(2, BigDecimal.class);
                java.util.function.Function<BigDecimal, BigDecimal> mine = x -> x.multiply(share).divide(BigDecimal.valueOf(100), decimals, RoundingMode.HALF_UP);
                BigDecimal rent = mine.apply(r.get(3, BigDecimal.class)), paid = mine.apply(r.get(4, BigDecimal.class)), repairs = mine.apply(r.get(5, BigDecimal.class));
                var ours = paid.multiply(fee).divide(BigDecimal.valueOf(100), decimals, RoundingMode.HALF_UP);
                var n = new BigDecimal[] {rent, paid, repairs, ours, paid.subtract(repairs).subtract(ours)};
                for (int i = 0; i < 5; i++) sum[i] = sum[i].add(n[i]);
                sheet.row(0, "/r/" + Property.UNIT + "/" + r.get(0), r.get(1, String.class), share, n[0], n[1], n[2], n[3], n[4]);
            }
            return sheet.total("Total", null, sum[0], sum[1], sum[2], sum[3], sum[4]).note("Rent is with tax, for periods that begin on these days. The share is the one of today. A payment to the owner is not made here: add it as a bill in accounting.").done();
        });
    }

    /** The same amount every year, so nobody is asked for a large sum in the year the roof breaks. */
    @Bean
    Report propertyLongPlan() {
        return new Report("property.long_plan", "What to save for large work", "The large work of the coming years, and the same amount to put aside each year so that the fund is never empty.", PropertyTypes.REPORTS,
                List.of(Field.link("propertyId", "Property", Property.PROPERTY).asRequired(), Field.of("saved", "In the fund now", Kind.MONEY).startingWith("0"), Field.of("years", "Years to look ahead", Kind.WHOLE_NUMBER).startingWith("20"), Field.of("rise", "Prices rise each year by %", Kind.DECIMAL).startingWith("0")), a -> {
            var saved = a.values().get("saved") instanceof BigDecimal s ? s : BigDecimal.ZERO;
            var rise = a.values().get("rise") instanceof BigDecimal x ? x : BigDecimal.ZERO;
            int years = a.values().get("years") instanceof Integer n ? n : 20;
            if (years < 1 || years > 60) throw com.modulyard.platform.Problem.invalidField("years", "Enter between 1 and 60 years.");
            if (rise.signum() < 0 || rise.compareTo(BigDecimal.valueOf(100)) > 0) throw com.modulyard.platform.Problem.invalidField("rise", "Enter between 0 and 100.");
            int first = companies.get().today().getYear(), decimals = Company.decimals(companies.get().currencyCode());
            var factor = BigDecimal.ONE.add(rise.movePointLeft(2));
            var cost = new BigDecimal[years];
            var what = new java.util.ArrayList<java.util.List<String>>();
            for (int i = 0; i < years; i++) { cost[i] = BigDecimal.ZERO; what.add(new java.util.ArrayList<>()); }
            for (var r : db.fetch("SELECT name, year, every, cost FROM property.big_work WHERE property_id = ?::uuid AND archived_at IS NULL ORDER BY year, name", a.link("propertyId"))) {
                // Work that should have been done already is work for this year.
                for (int year = Math.max(first, r.get(1, Integer.class)); year < first + years; year += r.get(2) == null ? years : r.get(2, Integer.class)) {
                    int i = year - first;
                    cost[i] = cost[i].add(r.get(3, BigDecimal.class).multiply(factor.pow(i)).setScale(decimals, RoundingMode.HALF_UP));
                    what.get(i).add(r.get(0, String.class));
                }
            }
            BigDecimal yearly = BigDecimal.ZERO, needed = saved.negate();
            for (int i = 0; i < years; i++) {
                needed = needed.add(cost[i]);
                yearly = yearly.max(needed.divide(BigDecimal.valueOf(i + 1), decimals, RoundingMode.CEILING));
            }
            var sheet = sheet(text("Year"), text("Work"), money("Cost"), money("Put aside"), money("In the fund after it"));
            BigDecimal fund = saved, all = BigDecimal.ZERO;
            for (int i = 0; i < years; i++) {
                fund = fund.add(yearly).subtract(cost[i]);
                all = all.add(cost[i]);
                sheet.row(0, null, String.valueOf(first + i), String.join(", ", what.get(i)), cost[i], yearly, fund);
            }
            return sheet.total("Total", null, all, yearly.multiply(BigDecimal.valueOf(years)), fund).note("The first year is this one. Interest on the fund is not counted.").done();
        });
    }

    @Bean
    Report propertyExpiry() {
        return new Report("property.expiry", "Leases that end", "Leases whose last day has passed or comes soon, and who moves in after.", PropertyTypes.REPORTS, List.of(Field.choice("within", "Ends within", "30", "30 days", "60", "60 days", "90", "90 days", "180", "180 days", "365", "A year").startingWith("90")), a -> {
            var until = companies.get().today().plusDays(a.text("within") == null ? 90 : Integer.parseInt(a.text("within")));
            var sheet = sheet(text("Lease"), text("Tenant"), text("Unit"), text("Last day"), text("State"), money("Rent"), text("Next tenant"));
            for (var r : db.fetch("""
                    SELECT l.id, l.number, c.name, u.name || ', ' || p.name, coalesce(l.last_on, l.ends_on), l.state, l.rent,
                           (SELECT nc.name FROM property.lease n JOIN contacts.contact nc ON nc.id = n.contact_id WHERE n.unit_id = l.unit_id AND n.state = 'ACTIVE' AND n.starts_on > coalesce(l.last_on, l.ends_on) ORDER BY n.starts_on LIMIT 1)
                      FROM property.lease l JOIN contacts.contact c ON c.id = l.contact_id JOIN property.unit u ON u.id = l.unit_id JOIN property.property p ON p.id = u.property_id
                     WHERE l.state IN ('ACTIVE', 'NOTICE') AND l.archived_at IS NULL AND coalesce(l.last_on, l.ends_on) <= ?::date ORDER BY 5, 2""", until))
                sheet.row(0, "/r/" + Property.LEASE + "/" + r.get(0), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), companies.get().date(r.get(4, LocalDate.class)), r.get(5, String.class).equals("NOTICE") ? "Notice given" : "Running", r.get(6, BigDecimal.class), r.get(7) == null ? "" : r.get(7, String.class));
            return sheet.done();
        });
    }
}
