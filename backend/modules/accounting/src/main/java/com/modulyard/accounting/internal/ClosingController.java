package com.modulyard.accounting.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.util.UUID;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Closing months, so finished figures stay as they were reported. */
@RestController
@RequestMapping("/api/accounting/months")
class ClosingController {

    /** @param drafts documents dated in the month that are not posted */
    record Month(YearMonth month, boolean closed, long entries, long drafts, long unmatched) {}
    record Review(long drafts, long unmatched, List<String> missingRequired) {}
    record Ask(YearMonth month) {}

    private static final String DRAFTS = java.util.stream.Stream.of("entry", "invoice", "bill", "receipt", "supplier_payment", "transfer", "cash_entry", "payment_run")
            .map(t -> "SELECT date FROM accounting." + t + " WHERE state = 'DRAFT' AND archived_at IS NULL").collect(java.util.stream.Collectors.joining(" UNION ALL "));

    private final DSLContext db;
    private final Company.Current companies;
    private final History history;
    private final CloseSteps steps;

    ClosingController(DSLContext db, Company.Current companies, History history, CloseSteps steps) {
        this.steps = steps;
        this.db = db;
        this.companies = companies;
        this.history = history;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Month> months() {
        Actor.current().require(AccountingTypes.CLOSE);
        var last = YearMonth.from(companies.get().today());
        return db.resultQuery("""
                WITH earliest AS (
                    SELECT least(?::date, (SELECT min(date) FROM accounting.entry WHERE state = 'POSTED'),
                        (SELECT min(date) FROM (%s) draft), (SELECT min(date) FROM accounting.bank_line WHERE state = 'NEW')) AS first
                ), m AS (
                    SELECT generate_series(greatest(date_trunc('month', earliest.first), ?::date), ?::date, interval '1 month')::date AS first FROM earliest
                )
                SELECT m.first, coalesce((SELECT locked_until FROM accounting.settings) >= (m.first + interval '1 month - 1 day')::date, false),
                       coalesce(e.n, 0), coalesce(d.n, 0), coalesce(b.n, 0)
                  FROM m LEFT JOIN (SELECT date_trunc('month', date)::date AS first, count(*) AS n FROM accounting.entry WHERE state = 'POSTED' GROUP BY 1) e ON e.first = m.first
                       LEFT JOIN (SELECT date_trunc('month', x.date)::date AS first, count(*) AS n FROM (%s) x GROUP BY 1) d ON d.first = m.first
                       LEFT JOIN (SELECT date_trunc('month', date)::date AS first, count(*) AS n FROM accounting.bank_line WHERE state = 'NEW' GROUP BY 1) b ON b.first = m.first
                 ORDER BY 1 DESC""".formatted(DRAFTS, DRAFTS), last.atDay(1), last.minusMonths(35).atDay(1), last.atDay(1))
                .fetch(r -> new Month(YearMonth.from(r.get(0, LocalDate.class)), r.get(1, Boolean.class), r.get(2, Long.class), r.get(3, Long.class), r.get(4, Long.class)));
    }

    @GetMapping("/{month}/review")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Review review(@PathVariable YearMonth month) {
        Actor.current().require(AccountingTypes.CLOSE);
        requirePast(month);
        var unmatched = db.fetchSingle("SELECT count(*) FROM accounting.bank_line WHERE state = 'NEW' AND date <= ?::date", month.atEndOfMonth()).get(0, Long.class);
        return new Review(draftsThrough(month), unmatched, steps.missing(month));
    }

    private long draftsThrough(YearMonth month) {
        return db.fetchSingle("SELECT count(*) FROM (" + DRAFTS + ") draft WHERE date <= ?::date", month.atEndOfMonth()).get(0, Long.class);
    }

    private void requirePast(YearMonth month) {
        if (month == null || !month.isBefore(YearMonth.from(companies.get().today()))) throw Problem.invalid("A month can be closed once it is over.");
    }

    /** The checklist. Whoever may not close months gets only their own steps. */
    @GetMapping("/{month}/steps")
    @Transactional(readOnly = true)
    public List<CloseSteps.Step> steps(@PathVariable YearMonth month) {
        Actor.current().requireCompany();
        return steps.of(month);
    }

    record Tick(boolean done, String note) {}

    @PostMapping("/{month}/steps/{id}")
    @Transactional
    public void tick(@PathVariable YearMonth month, @PathVariable UUID id, @RequestBody Tick tick) {
        Actor.current().requireCompany();
        steps.tick(month, id, tick.done(), tick.note());
    }

    /** Closes this month and all before it. */
    @PostMapping("/close")
    @Transactional
    public void close(@RequestBody Ask ask) {
        Actor.current().require(AccountingTypes.CLOSE);
        lock();
        requirePast(ask.month());
        var drafts = draftsThrough(ask.month());
        if (drafts > 0) throw Problem.conflict(drafts == 1 ? "One document up to then is still a draft. Post it, move its date or archive it first." : drafts + " documents up to then are still drafts. Post them, move their dates or archive them first.");
        steps.need(ask.month());
        db.execute("UPDATE accounting.settings SET locked_until = greatest(locked_until, ?::date)", ask.month().atEndOfMonth());
        history.add("company", Actor.current().companyId(), "closed the books", Map.of("until", new History.Change(null, ask.month().toString())));
    }

    /** Opens this month and all after it. */
    @PostMapping("/open")
    @Transactional
    public void open(@RequestBody Ask ask) {
        Actor.current().require(AccountingTypes.REOPEN);
        lock();
        if (ask.month() == null) throw Problem.invalid("Choose a month.");
        db.execute("UPDATE accounting.settings SET locked_until = least(locked_until, ?::date)", ask.month().atDay(1).minusDays(1));
        history.add("company", Actor.current().companyId(), "opened the books again", Map.of("from", new History.Change(null, ask.month().toString())));
    }

    private void lock() {
        if (db.fetchOne("SELECT 1 FROM accounting.settings FOR UPDATE") == null) throw Problem.conflict("Set up accounting first.");
    }
}
