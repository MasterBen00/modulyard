package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The chart of accounts and settings. */
@RestController
@RequestMapping("/api/accounting")
public class Setup {

    record Template(String key, String title, int accounts, String taxSource) {}
    record Settings(boolean ready, List<Template> templates, String suggested, LocalDate lockedUntil, BigDecimal roundTo, int paymentDays, List<Integer> reminderDays, BigDecimal lateFeePercent, int lateFeeDays, boolean lateFeePost, boolean payOnline, UUID payoutAccount, boolean taxByPayment) {}
    record Choice(String template) {}
    record Change(BigDecimal roundTo, Integer paymentDays, List<Integer> reminderDays, BigDecimal lateFeePercent, Integer lateFeeDays, Boolean lateFeePost, Boolean payOnline, UUID payoutAccount, Boolean taxByPayment) {}

    private final DSLContext db;
    private final Records records;
    private final History history;
    private final Company.Current companies;

    Setup(DSLContext db, Records records, History history, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.history = history;
        this.companies = companies;
    }

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public Settings settings() {
        Actor.current().requireCompany();
        var templates = Charts.ALL.stream().map(c -> new Template(c.key(), c.title(), c.accounts().size(), c.taxSource())).toList();
        var suggested = Charts.forCountry(companies.get().countryCode()).key();
        var row = db.fetchOne("SELECT locked_until, round_to, payment_days, reminder_days, late_fee_percent, late_fee_days, late_fee_post, pay_online, payout_account_id, tax_by_payment FROM accounting.settings");
        if (row == null) return new Settings(false, templates, suggested, null, null, 30, List.of(), null, 0, false, true, null, false);
        return new Settings(true, templates, suggested, row.get(0, LocalDate.class), row.get(1, BigDecimal.class), row.get(2, Integer.class), List.of(row.get(3, Integer[].class)), row.get(4, BigDecimal.class), row.get(5, Integer.class), row.get(6, Boolean.class), row.get(7, Boolean.class), row.get(8, UUID.class), row.get(9, Boolean.class));
    }

    @PostMapping("/setup")
    @Transactional
    public void setUp(@RequestBody Choice choice) {
        Actor.current().require(AccountingTypes.SETTINGS);
        var chart = Charts.ALL.stream().filter(c -> c.key().equals(choice.template())).findFirst().orElseThrow(() -> Problem.invalidField("template", "Choose one from the list."));
        setUp(chart);
    }

    void setUp(Charts.Chart chart) {
        var company = Actor.current().requireCompany();
        if (db.execute("INSERT INTO accounting.settings (company_id) VALUES (?::uuid) ON CONFLICT DO NOTHING", company) == 0) throw Problem.conflict("Accounting is already set up.");
        for (var a : chart.accounts()) db.execute("INSERT INTO accounting.account (company_id, code, name, kind, role) VALUES (?::uuid, ?, ?, ?, ?)", company, a.code(), a.name(), a.kind(), a.role());
        for (var t : chart.taxes()) {
            if (AccountingTypes.exists(db, "SELECT EXISTS (SELECT 1 FROM catalogue.tax_group WHERE lower(name) = lower(?))", t.name())) continue;
            var id = db.fetchSingle("INSERT INTO catalogue.tax_group (company_id, name, source, not_claimable) VALUES (?::uuid, ?, ?, ?) RETURNING id", company, t.name(), chart.taxSource(), !t.claimable()).get(0, UUID.class);
            db.execute("INSERT INTO catalogue.tax_rate (company_id, parent_id, position, starts_on, percent) VALUES (?::uuid, ?::uuid, 0, ?::date, ?::numeric)", company, id, chart.taxFrom(), t.percent());
        }
        for (var w : chart.withholdings()) {
            var id = db.fetchSingle("INSERT INTO accounting.withholding (company_id, name, source, with_tax) VALUES (?::uuid, ?, ?, ?) RETURNING id", company, w.name(), chart.withholdingSource(), w.withTax()).get(0, UUID.class);
            db.execute("INSERT INTO accounting.withholding_rate (company_id, parent_id, position, starts_on, percent) VALUES (?::uuid, ?::uuid, 0, ?::date, ?::numeric)", company, id, chart.withholdingFrom(), w.percent());
        }
        history.add("company", company, "set up accounting", Map.of("chart", new History.Change(null, chart.title())));
    }

    @PutMapping("/settings")
    @Transactional
    public void change(@RequestBody Change change) {
        var actor = Actor.current();
        actor.require(AccountingTypes.SETTINGS);
        if (change.roundTo() != null && change.roundTo().signum() <= 0) throw Problem.invalidField("roundTo", "This must be more than zero.");
        if (change.paymentDays() == null || change.paymentDays() < 0 || change.paymentDays() > 3650) throw Problem.invalidField("paymentDays", "Enter a number of days.");
        var days = change.reminderDays() == null ? new Integer[0] : change.reminderDays().stream().distinct().sorted().toArray(Integer[]::new);
        for (var day : days) if (day < 0 || day > 365) throw Problem.invalidField("reminderDays", "Use between 0 and 365.");
        var fee = change.lateFeePercent();
        if (fee != null && (fee.signum() <= 0 || fee.compareTo(BigDecimal.valueOf(100)) > 0)) throw Problem.invalidField("lateFeePercent", "Use more than 0 and at most 100, or leave it empty.");
        int feeDays = change.lateFeeDays() == null ? 0 : change.lateFeeDays();
        if (feeDays < 0 || feeDays > 365) throw Problem.invalidField("lateFeeDays", "Use between 0 and 365.");
        if (change.payoutAccount() != null && db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind = 'BANK' AND currency IS NULL AND archived_at IS NULL LIMIT 1", change.payoutAccount()) == null) throw Problem.invalidField("payoutAccount", "Choose a bank account in your own currency.");
        if (db.execute("UPDATE accounting.settings SET round_to = ?, payment_days = ?, reminder_days = ?::integer[], late_fee_percent = ?, late_fee_days = ?, late_fee_post = ?, pay_online = coalesce(?::boolean, pay_online), payout_account_id = ?::uuid, tax_by_payment = coalesce(?::boolean, tax_by_payment)", change.roundTo(), change.paymentDays(), days,
                fee, feeDays, Boolean.TRUE.equals(change.lateFeePost()), change.payOnline(), change.payoutAccount(), change.taxByPayment()) == 0) throw Problem.conflict("Set up accounting first.");
        history.add("company", actor.companyId(), "changed accounting settings");
    }

    record Source(String type, UUID id, String number, UUID reversedBy, String reversedByNumber) {}

    /** The document behind a journal entry. */
    @GetMapping("/entries/{id}/source")
    @Transactional(readOnly = true)
    public Source source(@org.springframework.web.bind.annotation.PathVariable UUID id) {
        records.get(Accounting.ENTRY, id);
        return db.resultQuery("SELECT e.source_type, e.source_id, e.source_number, r.id, r.number FROM accounting.entry e LEFT JOIN accounting.entry r ON r.reverses_id = e.id WHERE e.id = ?::uuid", id)
                .fetchSingle(r -> new Source(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, String.class)));
    }
}
