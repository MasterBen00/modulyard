package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
import static com.modulyard.charity.internal.Settings.with;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Money with a purpose. Each fund is a cost centre, so everything booked on it counts, also bills and wages. */
@Component
class Funds {

    /** @param in gifts, grants and other income; @param out every cost */
    record Balance(UUID id, String name, boolean restricted, BigDecimal opening, BigDecimal in, BigDecimal out, BigDecimal left) {}

    /** What came in and went out, until a day. */
    static final String MONEY = """
            SELECT f.id, f.name, f.restricted, f.opening, coalesce(m.came, 0), coalesce(m.went, 0), f.opening + coalesce(m.came, 0) - coalesce(m.went, 0), coalesce(m.before, 0) FROM charity.fund f LEFT JOIN LATERAL (
                SELECT sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)) FILTER (WHERE a.kind IN ('INCOME', 'OTHER_INCOME') AND e.date >= ?::date) AS came, sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) FILTER (WHERE a.kind IN ('EXPENSE', 'COST_OF_SALES') AND e.date >= ?::date) AS went,
                       sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)) FILTER (WHERE e.date < ?::date) AS before
                  FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' AND e.date <= ?::date JOIN accounting.account a ON a.id = l.account_id AND a.kind IN ('INCOME', 'OTHER_INCOME', 'EXPENSE', 'COST_OF_SALES')
                 WHERE l.cost_centre_id = f.cost_centre_id) m ON true WHERE\s""";
    private static final LocalDate EVER = LocalDate.of(1900, 1, 1), ALWAYS = LocalDate.of(9999, 1, 1);

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Ledger ledger;
    private final Company.Current companies;
    private final History history;

    Funds(DSLContext db, ObjectProvider<Records> records, Ledger ledger, Company.Current companies, History history) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.companies = companies;
        this.history = history;
    }

    List<Balance> balances() { return db.resultQuery(MONEY + "f.archived_at IS NULL ORDER BY f.usual DESC, f.name", EVER, EVER, EVER, ALWAYS).fetch(Funds::balance); }
    Balance balance(UUID fund) { return db.resultQuery(MONEY + "f.id = ?::uuid", EVER, EVER, EVER, ALWAYS, fund).fetchSingle(Funds::balance); }
    private static Balance balance(org.jooq.Record r) { return new Balance(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class)); }

    void check(Draft d) {
        if (d.link("costCentreId") != null && db.fetchOne("SELECT 1 FROM charity.fund WHERE cost_centre_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("costCentreId"), d.isNew() ? null : d.before().id()) != null) d.problem("costCentreId", "Another fund uses this cost centre.");
        if (d.link("costCentreId") == null && d.problems().isEmpty()) d.set("costCentreId", Actor.withModuleRights(() -> records.getObject().make(Accounting.COST_CENTRE, with("name", "Fund: " + d.text("name")))));
    }
    void archive(Rec f) {
        if (f.yes("usual")) throw Problem.conflict("Gifts without a purpose go here.");
        if (balance(f.id()).left().signum() != 0) throw Problem.conflict("Money is left in this fund. Move it to another one first.");
        if (db.fetchOne("SELECT 1 FROM charity.gift WHERE fund_id = ?::uuid AND state = 'EXPECTED' UNION ALL SELECT 1 FROM charity.promise WHERE fund_id = ?::uuid AND state IN ('ACTIVE', 'PAUSED') UNION ALL SELECT 1 FROM charity.appeal WHERE fund_id = ?::uuid AND state = 'OPEN' LIMIT 1", f.id(), f.id(), f.id()) != null) throw Problem.conflict("Gifts for this fund are still expected.");
    }

    /** Where gifts go that have no purpose. Made the first time. */
    UUID usual() {
        var known = db.fetchOne("SELECT id FROM charity.fund WHERE usual");
        if (known != null) return known.get(0, UUID.class);
        // One after the other, when two people are first at the same moment.
        db.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "charity fund " + Actor.current().requireCompany());
        known = db.fetchOne("SELECT id FROM charity.fund WHERE usual");
        return known != null ? known.get(0, UUID.class) : Actor.withModuleRights(() -> records.getObject().make(FUND, with("name", "General purposes", "purpose", "Whatever is needed most", "opening", BigDecimal.ZERO, "restricted", false, "usual", true)));
    }
    UUID centre(UUID fund) { return db.fetchSingle("SELECT cost_centre_id FROM charity.fund WHERE id = ?::uuid", fund).get(0, UUID.class); }
    UUID income() { return ledger.accountOrAdd("DONATIONS", "4300", "Gifts and donations", "INCOME"); }

    /** Stops when a fund with a purpose has less than this. Nobody else can spend from it until the transaction ends. */
    void spend(UUID fund, BigDecimal amount) {
        var f = db.fetchSingle("SELECT restricted, name FROM charity.fund WHERE id = ?::uuid FOR UPDATE", fund);
        var left = balance(fund).left();
        if (f.get(0, Boolean.class) && left.compareTo(amount) < 0) throw Problem.invalidField("amount", "Only " + companies.get().money(left.max(BigDecimal.ZERO)) + " is left in " + f.get(1) + ".");
    }
    void move(Rec from, UUID to, BigDecimal amount, String why) {
        if (to == null || to.equals(from.id()) || db.fetchOne("SELECT 1 FROM charity.fund WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", to) == null) throw Problem.invalidField("to", "Choose another fund.");
        Gifts.positive(amount, companies.get());
        if (Settings.blank(why) == null) throw Problem.invalidField("why", "Write down why. An auditor asks for this.");
        spend(from.id(), amount);
        var other = db.fetchSingle("SELECT name FROM charity.fund WHERE id = ?::uuid", to).get(0, String.class);
        var text = "From " + from.text("name") + " to " + other + ": " + why.strip();
        ledger.post(new Ledger.Posting(companies.get().today(), "GENERAL", text, new Ledger.Source(FUND, from.id(), from.text("name")), List.of(Ledger.Line.of(income(), amount).about(text, centre(from.id())), Ledger.Line.of(income(), amount.negate()).about(text, centre(to))), List.of()));
        history.add(FUND, from.id(), "gave " + companies.get().money(amount) + " to " + other);
        history.add(FUND, to, "got " + companies.get().money(amount) + " from " + from.text("name"));
    }
}
