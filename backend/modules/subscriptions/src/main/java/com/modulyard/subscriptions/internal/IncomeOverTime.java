package com.modulyard.subscriptions.internal;

import static com.modulyard.platform.reports.Report.*;
import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.accounting.ItemAccounts;
import com.modulyard.accounting.Ledger;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Counts what was paid ahead as income only when its time has passed. An invoice books everything as income at once. After each month
 * one entry moves the part for later days to a debt, and the next month moves back what was earned since.
 */
@Configuration
class IncomeOverTime implements Daily {

    /** Without tax, so much of each line is for days after the given one. A bill can include tax, so its own net amount decides. */
    private static final String AHEAD = """
            SELECT b.subscription_id, p.item_id, l.ends_on,
                   l.amount * CASE WHEN t.amount = 0 THEN 1 ELSE b.net / t.amount END * (l.ends_on - greatest(?::date, l.starts_on - 1)) / (l.ends_on - l.starts_on + 1) AS amount
              FROM subscriptions.bill b JOIN subscriptions.subscription s ON s.id = b.subscription_id AND NOT s.test JOIN subscriptions.bill_line l ON l.bill_id = b.id JOIN subscriptions.plan p ON p.id = l.plan_id
              CROSS JOIN LATERAL (SELECT sum(x.amount) AS amount FROM subscriptions.bill_line x WHERE x.bill_id = b.id) t
             WHERE l.kind IN ('TIME', 'COUPON', 'CREDIT') AND l.ends_on > ?::date AND b.made_on <= ?::date AND (b.invoice_id IS NOT NULL OR b.total = 0)""";

    private final DSLContext db;
    private final Ledger ledger;
    private final ItemLookup items;
    private final ItemAccounts accounts;
    private final Company.Current companies;

    IncomeOverTime(DSLContext db, Ledger ledger, ItemLookup items, ItemAccounts accounts, Company.Current companies) {
        this.db = db;
        this.ledger = ledger;
        this.items = items;
        this.accounts = accounts;
        this.companies = companies;
    }

    private boolean active() {
        var r = db.fetchOne("SELECT active FROM subscriptions.income_setting");
        return r != null && r.get(0, Boolean.class);
    }

    @Override
    public void run(LocalDate today) {
        var end = today.withDayOfMonth(1).minusDays(1);
        var closed = db.fetchOne("SELECT locked_until FROM accounting.settings");
        if (closed == null || db.fetchOne("SELECT 1 FROM subscriptions.income_wait WHERE month_end >= ?::date LIMIT 1", end) != null) return;
        var before = new LinkedHashMap<UUID, BigDecimal>();
        for (var r : db.fetch("SELECT account_id, amount FROM subscriptions.income_wait WHERE month_end = (SELECT max(month_end) FROM subscriptions.income_wait)")) before.put(r.get(0, UUID.class), r.get(1, BigDecimal.class));
        // Switched off, everything that still waits becomes income.
        var now = active() ? waiting(end) : Map.<UUID, BigDecimal>of();
        var all = new LinkedHashSet<>(now.keySet());
        all.addAll(before.keySet());
        var lines = new ArrayList<Ledger.Line>();
        var sum = BigDecimal.ZERO;
        for (var account : all) {
            var change = now.getOrDefault(account, BigDecimal.ZERO).subtract(before.getOrDefault(account, BigDecimal.ZERO));
            if (change.signum() == 0) continue;
            lines.add(Ledger.Line.of(account, change));
            sum = sum.add(change);
        }
        if (lines.isEmpty()) return;
        if (sum.signum() != 0) lines.add(Ledger.Line.of(ledger.accountOrAdd("DEFERRED", "2210", "Income received ahead", "CURRENT_LIABILITY"), sum.negate()));
        var locked = closed.get(0, LocalDate.class);
        var date = locked == null || end.isAfter(locked) ? end : locked.plusDays(1);
        var entry = ledger.post(new Ledger.Posting(date, "GENERAL", "Subscriptions paid for the time after " + companies.get().date(end), null, lines, List.of()));
        for (var account : all) db.execute("INSERT INTO subscriptions.income_wait (company_id, month_end, account_id, amount, entry_id) VALUES (platform.current_company(), ?::date, ?::uuid, ?, ?::uuid)", end, account, now.getOrDefault(account, BigDecimal.ZERO), entry);
    }

    private Map<UUID, BigDecimal> waiting(LocalDate day) {
        var found = new LinkedHashMap<UUID, BigDecimal>();
        for (var r : db.fetch("SELECT item_id, sum(amount) FROM (" + AHEAD + ") a GROUP BY item_id ORDER BY item_id", day, day, day)) {
            var item = r.get(0, UUID.class);
            found.merge(item == null ? ledger.account("SALES") : accounts.sales(items.get(item)), r.get(1, BigDecimal.class), BigDecimal::add);
        }
        int decimals = Company.decimals(companies.get().currencyCode());
        found.replaceAll((account, amount) -> amount.setScale(decimals, RoundingMode.HALF_UP));
        found.values().removeIf(a -> a.signum() == 0);
        return found;
    }

    @Bean
    Report subscriptionsAhead() {
        return new Report("subscriptions.ahead", "Paid for later", "What customers were billed for days after today, before tax. It is income only when these days have passed.", SubscriptionsTypes.REPORTS, List.of(), a -> {
            var today = companies.get().today();
            int decimals = Company.decimals(companies.get().currencyCode());
            var sheet = sheet(text("Subscription"), text("Customer"), date("Billed until"), money("For later days"));
            var sum = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT s.id, s.number, c.name, max(a.ends_on), sum(a.amount) FROM (" + AHEAD + ") a JOIN subscriptions.subscription s ON s.id = a.subscription_id JOIN contacts.contact c ON c.id = s.contact_id GROUP BY s.id, s.number, c.name HAVING round(sum(a.amount), 4) <> 0 ORDER BY 5 DESC, s.id", today, today, today)) {
                var amount = r.get(4, BigDecimal.class).setScale(decimals, RoundingMode.HALF_UP);
                sheet.row(0, "/r/" + SUBSCRIPTION + "/" + r.get(0), r.get(1), r.get(2), r.get(3), amount);
                sum = sum.add(amount);
            }
            return sheet.total("Total", null, null, sum).done();
        });
    }

    @RestController
    static class Web {

        record Setting(boolean active) {}

        private final IncomeOverTime income;
        private final DSLContext db;

        Web(IncomeOverTime income, DSLContext db) {
            this.income = income;
            this.db = db;
        }

        @GetMapping("/api/subscriptions/income") @Transactional(readOnly = true)
        public Setting incomeSetting() {
            Actor.current().require(SubscriptionsTypes.SETTINGS);
            return new Setting(income.active());
        }

        @PutMapping("/api/subscriptions/income") @Transactional
        public void saveIncomeSetting(@RequestBody Setting setting) {
            Actor.current().require(SubscriptionsTypes.SETTINGS);
            db.execute("INSERT INTO subscriptions.income_setting (company_id, active) VALUES (platform.current_company(), ?) ON CONFLICT (company_id) DO UPDATE SET active = excluded.active", setting.active());
        }
    }
}
