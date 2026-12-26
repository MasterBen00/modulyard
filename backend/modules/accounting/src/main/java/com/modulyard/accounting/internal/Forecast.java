package com.modulyard.accounting.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static java.math.BigDecimal.ZERO;

import com.modulyard.platform.Actor;
import com.modulyard.platform.CashAhead;
import com.modulyard.platform.CashAhead.Expected;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** How much money there will be in the coming weeks, from what is already known. */
@Configuration
class Forecast {

    private final DSLContext db;
    private final Company.Current companies;
    private final List<CashAhead> others;
    private final Cheques cheques;

    Forecast(DSLContext db, Company.Current companies, List<CashAhead> others, Cheques cheques) {
        this.db = db;
        this.companies = companies;
        this.others = others;
        this.cheques = cheques;
    }

    /** Invoices or bills that are not paid yet, less payments and credits nobody matched to one. */
    private List<Expected> open(String side, LocalDate today, LocalDate last, int late) {
        return db.fetch("""
                SELECT greatest(CASE WHEN o.owed THEN p.due_on + ?::int ELSE ?::date END, ?::date), sum(CASE WHEN o.owed THEN p.amount ELSE -p.amount END) * ?::int FROM accounting.open_item o CROSS JOIN LATERAL accounting.parts_of(o) p
                 WHERE o.side = ? AND o.balance > 0 GROUP BY 1""",
                late, today, today, side.equals("CUSTOMER") ? 1 : -1, side).stream().map(r -> new Expected(r.get(0, LocalDate.class), r.get(1, BigDecimal.class))).filter(e -> !e.day().isAfter(last)).toList();
    }

    private List<Expected> repeats(boolean income, LocalDate today, LocalDate last, int late) {
        var found = new ArrayList<Expected>();
        String type = income ? "invoice" : "bill";
        for (var r : db.fetch("SELECT r.starts_on, r.every, r.last_on, r.ends_on, d.total, greatest(d.due_on - d.date, 0) FROM accounting.repeat r JOIN accounting." + type + " d ON d.id = r." + type + "_id WHERE r.archived_at IS NULL AND r.next_on IS NOT NULL AND d.kind = 'NORMAL'")) {
            var after = r.get(2, LocalDate.class);
            while (true) {
                var next = Repeats.next(r.get(0, LocalDate.class), r.get(1, String.class), after, r.get(3, LocalDate.class));
                if (next == null || next.isAfter(last)) break;
                after = next;
                var paid = next.plusDays(r.get(5, Integer.class) + late);
                if (!paid.isAfter(last)) found.add(new Expected(paid.isBefore(today) ? today : paid, income ? r.get(4, BigDecimal.class) : r.get(4, BigDecimal.class).negate()));
            }
        }
        return found;
    }

    @Bean
    Report cashForecast() {
        return new Report("accounting.cash_forecast", "Cash forecast", "How much money there will be each week, from invoices, bills, orders and wages that are already known.", AccountingTypes.REPORTS,
                List.of(Field.choice("weeks", "How far", "4", "4 weeks", "8", "8 weeks", "13", "13 weeks", "26", "26 weeks").startingWith("13"), Field.of("late", "Customers pay this many days late", Kind.WHOLE_NUMBER)), a -> {
            var today = companies.get().today();
            int weeks = a.text("weeks") == null ? 13 : Integer.parseInt(a.text("weeks"));
            int late = a.values().get("late") instanceof Integer n ? Math.clamp(n, 0, 365) : 0;
            var last = today.plusWeeks(weeks).minusDays(1);
            var parts = new LinkedHashMap<String, List<Expected>>();
            parts.put("Invoices", open("CUSTOMER", today, last, late));
            parts.put("Bills", open("SUPPLIER", today, last, 0));
            parts.put("Cheques", cheques.ahead(today, last));
            parts.put("Invoices that repeat", repeats(true, today, last, late));
            parts.put("Bills that repeat", repeats(false, today, last, 0));
            var hidden = new ArrayList<String>();
            for (var other : others) {
                if (Actor.current().can(other.permission())) parts.put(other.title(), other.until(today, last));
                else hidden.add(other.title());
            }
            var balance = db.fetchSingle("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id WHERE e.state = 'POSTED' AND a.kind = 'BANK'").get(0, BigDecimal.class);
            var sheet = sheet(text("What"), date("From"), money("In"), money("Out"), money("Left at the end"));
            sheet.row(0, null, "Cash and bank now", today, null, null, balance);
            BigDecimal allIn = ZERO, allOut = ZERO;
            LocalDate below = null;
            for (int week = 0; week < weeks; week++) {
                final int now = week;
                BigDecimal in = ZERO, out = ZERO;
                var lines = new ArrayList<Object[]>();
                for (var part : parts.entrySet()) {
                    BigDecimal comes = ZERO, goes = ZERO;
                    for (var e : part.getValue()) {
                        if (ChronoUnit.DAYS.between(today, e.day()) / 7 != now) continue;
                        if (e.amount().signum() > 0) comes = comes.add(e.amount());
                        else goes = goes.subtract(e.amount());
                    }
                    if (comes.signum() != 0 || goes.signum() != 0) lines.add(new Object[] {part.getKey(), null, none(comes), none(goes), null});
                    in = in.add(comes);
                    out = out.add(goes);
                }
                balance = balance.add(in).subtract(out);
                allIn = allIn.add(in);
                allOut = allOut.add(out);
                if (below == null && balance.signum() < 0) below = today.plusWeeks(week);
                sheet.row(0, null, "Week " + (week + 1), today.plusWeeks(week), in, out, balance);
                for (var line : lines) sheet.row(1, null, line);
            }
            sheet.total("All", null, allIn, allOut, balance);
            if (below != null) sheet.problem("The money runs out in the week from " + companies.get().date(below) + ".");
            return sheet.note("What is late already is expected in the first week. Drafts, new sales, taxes and other costs are not in here." + (hidden.isEmpty() ? "" : " Left out, because you may not see it: " + String.join(", ", hidden) + ".")).done();
        });
    }

    private static BigDecimal none(BigDecimal amount) { return amount.signum() == 0 ? null : amount; }
}
