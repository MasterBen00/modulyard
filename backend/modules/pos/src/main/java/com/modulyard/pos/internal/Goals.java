package com.modulyard.pos.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import com.modulyard.pos.Pos;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What each cashier should sell, and how far they are. */
@RestController
@RequestMapping("/api/pos/goals")
class Goals {

    /** @param days left, with today @param aDay what is needed on each of them, 0 when it is reached */
    record Goal(LocalDate from, LocalDate to, BigDecimal amount, BigDecimal sold, BigDecimal percent, int days, BigDecimal aDay) {}
    record Row(String cashier, Goal goal) {}

    private final DSLContext db;
    private final Company.Current companies;

    Goals(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    // Not private, as the report calls it through the proxy.
    List<Row> find(UUID cashier, LocalDate from, LocalDate to) {
        var company = companies.get();
        int decimals = Company.decimals(company.currencyCode());
        return db.resultQuery("""
                SELECT k.name, g.starts_on, g.ends_on, g.amount, coalesce((SELECT sum(s.net) FROM pos.sale s WHERE s.cashier_id = g.cashier_id AND s.date BETWEEN g.starts_on AND g.ends_on), 0)
                  FROM pos.goal g JOIN pos.cashier k ON k.id = g.cashier_id
                 WHERE g.archived_at IS NULL AND (?::uuid IS NULL OR g.cashier_id = ?::uuid) AND g.starts_on <= ?::date AND g.ends_on >= ?::date ORDER BY g.starts_on, k.name, g.id""", cashier, cashier, to, from).fetch(r -> {
            LocalDate starts = r.get(1, LocalDate.class), ends = r.get(2, LocalDate.class), today = company.today();
            BigDecimal amount = r.get(3, BigDecimal.class), sold = r.get(4, BigDecimal.class);
            int days = today.isAfter(ends) ? 0 : (int) ChronoUnit.DAYS.between(today.isBefore(starts) ? starts : today, ends) + 1;
            var left = amount.subtract(sold).max(BigDecimal.ZERO);
            return new Row(r.get(0, String.class), new Goal(starts, ends, amount, sold, sold.multiply(BigDecimal.valueOf(100)).divide(amount, 1, RoundingMode.HALF_UP), days, days == 0 ? BigDecimal.ZERO : left.divide(BigDecimal.valueOf(days), decimals, RoundingMode.CEILING)));
        });
    }

    /** Who stands at the till sees the goal of these days. */
    @GetMapping("/{cashier}")
    @Transactional(readOnly = true)
    public List<Goal> now(@PathVariable UUID cashier) {
        Actor.current().require(PosTypes.SELL);
        var today = companies.get().today();
        return find(cashier, today, today).stream().map(Row::goal).toList();
    }

    private static void check(Draft d, DSLContext db) {
        LocalDate from = d.date("startsOn"), to = d.date("endsOn");
        if (from == null || to == null || d.link("cashierId") == null) return;
        if (to.isBefore(from)) d.problem("endsOn", "This is before the first day.");
        if (d.number("amount") != null && d.number("amount").signum() <= 0) d.problem("amount", "Enter more than 0.");
        if (db.fetchOne("SELECT 1 FROM pos.goal WHERE cashier_id = ?::uuid AND archived_at IS NULL AND starts_on <= ?::date AND ends_on >= ?::date AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("cashierId"), to, from, d.isNew() ? null : d.before().id()) != null)
            d.problem("startsOn", "This cashier has another goal for some of these days.");
        d.set("name", db.fetchSingle("SELECT name FROM pos.cashier WHERE id = ?::uuid", d.link("cashierId")).get(0, String.class) + ", " + from + " to " + to);
    }

    @Configuration
    static class Types {
        @Bean
        RecordType posGoal(DSLContext db) {
            return RecordType.forSetUp(Pos.GOAL, "Goal", "Goals of cashiers", "pos.goal", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("cashierId", "Cashier", Pos.CASHIER).asRequired(),
                    Field.of("startsOn", "First day", Kind.DATE).asRequired(), Field.of("endsOn", "Last day", Kind.DATE).asRequired(), Field.of("amount", "Sales before tax", Kind.MONEY).asRequired())
                    .sortedBy("-startsOn").beforeSave(d -> check(d, db));
        }

        @Bean
        Report posGoals(Goals goals) {
            return new Report("pos.goals", "Goals of cashiers", "What each cashier should sell, what they sold so far before tax and less what came back, and what is needed on each day that is left.", PosTypes.REPORTS,
                    List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
                var sheet = sheet(text("Cashier"), date("First day"), date("Last day"), money("Goal"), money("Sold"), number("Reached %"), money("Needed a day"));
                for (var r : goals.find(null, a.date("from"), a.date("to"))) sheet.row(0, null, r.cashier(), r.goal().from(), r.goal().to(), r.goal().amount(), r.goal().sold(), r.goal().percent(), r.goal().aDay());
                return sheet.done();
            });
        }
    }
}
