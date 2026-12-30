package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.PASS;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Ledger.Line;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** The price of a pass is a promise until the customer had something for it. It waits as income received ahead and counts at the end of each month. */
@Component
class PassIncome implements Daily {

    private final DSLContext db;
    private final Ledger ledger;
    private final Company.Current companies;

    PassIncome(DSLContext db, Ledger ledger, Company.Current companies) {
        this.db = db;
        this.ledger = ledger;
        this.companies = companies;
    }

    private UUID waiting() { return ledger.accountOrAdd("DEFERRED", "2210", "Income received ahead", "CURRENT_LIABILITY"); }

    @EventListener
    void posted(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.INVOICE)) return;
        credited(posted.id());
        for (var pass : db.fetch("SELECT id, number FROM bookings.pass WHERE invoice_id = ?::uuid AND income <> 'INVOICE' AND state = 'ACTIVE' FOR UPDATE", posted.id())) {
            // Without tax, and only the line of the pass when somebody added more to the invoice.
            var line = db.fetchOne("""
                    SELECT a.id, least(n.net, (SELECT -sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) FROM accounting.entry_line l WHERE l.parent_id = a.entry AND l.account_id = a.id)), a.date
                      FROM (SELECT l.account_id AS id, e.id AS entry, e.date FROM accounting.entry e JOIN accounting.entry_line l ON l.parent_id = e.id JOIN accounting.account c ON c.id = l.account_id
                             WHERE e.source_type = ? AND e.source_id = ?::uuid AND e.state = 'POSTED' AND e.reverses_id IS NULL AND c.kind IN ('INCOME', 'OTHER_INCOME') ORDER BY l.credit DESC NULLS LAST LIMIT 1) a,
                           (SELECT sum(x.amount - CASE WHEN i.tax_included THEN coalesce(x.tax, 0) ELSE 0 END) AS net FROM accounting.invoice_line x JOIN accounting.invoice i ON i.id = x.parent_id
                             WHERE x.parent_id = ?::uuid AND ((SELECT count(*) FROM accounting.invoice_line y WHERE y.parent_id = x.parent_id) = 1 OR position(? IN coalesce(x.description, '')) > 0)) n
                    """, Accounting.INVOICE, posted.id(), posted.id(), pass.get(1));
            if (line == null || line.get(1) == null || line.get(1, BigDecimal.class).signum() <= 0) continue;
            move(pass.get(0, UUID.class), pass.get(1, String.class), line.get(0, UUID.class), line.get(2, LocalDate.class), line.get(1, BigDecimal.class).negate(), "Paid ahead: pass ");
            db.execute("UPDATE bookings.pass SET set_aside = ?, earned = 0, income_account_id = ?::uuid, counted_on = NULL WHERE id = ?::uuid", line.get(1), line.get(0), pass.get(0));
        }
    }

    /** A credit note takes income back, so what still waits for the pass comes free by as much. */
    private void credited(UUID credit) {
        for (var p : db.fetch("""
                SELECT p.id, p.number, p.income_account_id, p.set_aside, p.earned, c.date, (SELECT sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) FROM accounting.entry_line l WHERE l.parent_id = c.entry_id AND l.account_id = p.income_account_id)
                  FROM bookings.pass p JOIN accounting.invoice c ON c.against_id = p.invoice_id WHERE c.id = ?::uuid AND c.kind = 'CREDIT' AND p.set_aside > p.earned FOR UPDATE OF p""", credit)) {
            var back = p.get(6, BigDecimal.class);
            if (back == null || back.signum() <= 0) continue;
            var free = back.min(p.get(3, BigDecimal.class).subtract(p.get(4, BigDecimal.class)));
            move(p.get(0, UUID.class), p.get(1, String.class), p.get(2, UUID.class), p.get(5, LocalDate.class), free, "Credited: pass ");
            db.execute("UPDATE bookings.pass SET set_aside = set_aside - ? WHERE id = ?::uuid", free, p.get(0));
        }
    }

    /** Above zero counts as income, below zero is set aside. */
    private void move(UUID pass, String number, UUID income, LocalDate day, BigDecimal amount, String what) {
        var closed = db.fetchOne("SELECT locked_until FROM accounting.settings FOR SHARE").get(0, LocalDate.class);
        ledger.post(new Ledger.Posting(closed != null && !day.isAfter(closed) ? closed.plusDays(1) : day, "GENERAL", what + number, new Ledger.Source(PASS, pass, number),
                List.of(Line.of(income, amount.negate()), Line.of(waiting(), amount)), List.of()));
    }

    @Override
    public void run(LocalDate today) {
        var end = today.with(TemporalAdjusters.lastDayOfMonth());
        var month = end.equals(today) ? today : today.withDayOfMonth(1).minusDays(1);
        // What ends in the middle of a month counts at once.
        for (var p : db.fetch("""
                SELECT p.id, p.number, p.income, p.set_aside, p.earned, p.income_account_id, p.starts_on, p.ends_on, p.visits, (p.state = 'CANCELLED' OR p.ends_on < ?::date) AS over
                  FROM bookings.pass p
                 WHERE p.set_aside <> p.earned AND (p.counted_on IS NULL OR p.counted_on < ?::date OR p.state = 'CANCELLED' OR p.ends_on < ?::date) ORDER BY p.id FOR UPDATE
                """, today, month, today)) {
            var id = p.get(0, UUID.class);
            boolean over = p.get(9, Boolean.class);
            var all = p.get(3, BigDecimal.class);
            var day = over ? today : month;
            var share = over ? BigDecimal.ONE : share(id, p.get(2, String.class), p.get(6, LocalDate.class), p.get(7, LocalDate.class), p.get(8, Integer.class), month);
            var earned = all.multiply(share).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP).min(all).max(p.get(4, BigDecimal.class));
            var more = earned.subtract(p.get(4, BigDecimal.class));
            if (more.signum() != 0) move(id, p.get(1, String.class), p.get(5, UUID.class), day, more, "Earned: pass ");
            db.execute("UPDATE bookings.pass SET earned = ?, counted_on = ?::date WHERE id = ?::uuid", earned, day, id);
        }
    }

    private BigDecimal share(UUID pass, String way, LocalDate from, LocalDate to, Integer visits, LocalDate until) {
        long done, all;
        if (way.equals("VISITS") && visits != null) {
            done = db.fetchSingle("SELECT coalesce(sum(pass_visits), 0) FROM bookings.booking WHERE pass_id = ?::uuid AND date <= ?::date AND " + Passes.COUNTS, pass, until).get(0, Long.class);
            all = visits;
        } else {
            done = Math.max(0, until.toEpochDay() - from.toEpochDay() + 1);
            all = to.toEpochDay() - from.toEpochDay() + 1;
        }
        return BigDecimal.valueOf(Math.min(done, all)).divide(BigDecimal.valueOf(all), 12, RoundingMode.HALF_UP);
    }
}
