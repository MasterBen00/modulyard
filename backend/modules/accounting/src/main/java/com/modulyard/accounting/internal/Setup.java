package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Spreadsheet;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Starting out: the chart of accounts, settings and opening balances. */
@RestController
@RequestMapping("/api/accounting")
public class Setup {

    record Template(String key, String title, int accounts, String taxSource) {}
    record Settings(boolean ready, List<Template> templates, String suggested, LocalDate lockedUntil, BigDecimal roundTo, int paymentDays, List<Integer> reminderDays, BigDecimal lateFeePercent, int lateFeeDays, boolean lateFeePost, boolean payOnline, UUID payoutAccount, boolean taxByPayment) {}
    record Choice(String template) {}
    record Change(BigDecimal roundTo, Integer paymentDays, List<Integer> reminderDays, BigDecimal lateFeePercent, Integer lateFeeDays, Boolean lateFeePost, Boolean payOnline, UUID payoutAccount, Boolean taxByPayment) {}
    record OpeningLine(int row, String account, String contact, String reference, LocalDate dueOn, BigDecimal debit, BigDecimal credit, String problem) {}
    record Opening(List<OpeningLine> lines, BigDecimal debit, BigDecimal credit, String problem, UUID entryId) {}

    private final DSLContext db;
    private final Records records;
    private final Ledger ledger;
    private final History history;
    private final Company.Current companies;

    Setup(DSLContext db, Records records, Ledger ledger, History history, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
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

    /**
     * Reads opening balances from a file with the columns Account code, Debit and Credit, and for customers and suppliers also
     * Contact, Reference and Due date. Nothing is saved until every row is right and both sides are equal.
     */
    @PostMapping("/opening")
    @Transactional
    public Opening opening(@RequestParam("file") MultipartFile file, @RequestParam LocalDate date, @RequestParam(defaultValue = "false") boolean save) throws IOException {
        Actor.current().require(AccountingTypes.SETTINGS);
        var rows = Spreadsheet.read(file.getOriginalFilename(), file.getBytes());
        if (rows.size() < 2) throw Problem.invalidField("file", "This file has no rows.");
        var columns = new HashMap<String, Integer>();
        for (int i = 0; i < rows.getFirst().size(); i++) columns.putIfAbsent(rows.getFirst().get(i).strip().toLowerCase(Locale.ROOT), i);
        for (var needed : List.of("account code", "debit", "credit")) if (!columns.containsKey(needed)) throw Problem.invalidField("file", "The first row needs a column called \"" + needed + "\".");
        record Account(UUID id, String name, String kind, String role) {}
        var accounts = db.resultQuery("SELECT code, id, name, kind, role FROM accounting.account WHERE archived_at IS NULL").fetchMap(r -> r.get(0, String.class), r -> new Account(r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class)));
        var shown = new ArrayList<OpeningLine>();
        var lines = new ArrayList<Ledger.Line>();
        var debits = BigDecimal.ZERO;
        var credits = BigDecimal.ZERO;
        boolean good = true;
        for (int i = 1; i < rows.size(); i++) {
            var row = rows.get(i);
            java.util.function.Function<String, String> cell = name -> columns.containsKey(name) && columns.get(name) < row.size() && !row.get(columns.get(name)).isBlank() ? row.get(columns.get(name)).strip() : null;
            var problems = new ArrayList<String>();
            var account = accounts.get(cell.apply("account code"));
            if (account == null) problems.add("There is no account with this code.");
            else if ("STOCK".equals(account.role())) problems.add("This account follows the goods in Stock. Leave this row out and count the goods in there.");
            var debit = amount(cell.apply("debit"), problems);
            var credit = amount(cell.apply("credit"), problems);
            if (problems.isEmpty() && (debit.signum() == 0) == (credit.signum() == 0)) problems.add("Enter a debit or a credit.");
            UUID contact = null;
            if (account != null && List.of("RECEIVABLE", "PAYABLE").contains(account.kind())) {
                var found = db.fetch("SELECT id FROM contacts.contact WHERE lower(name) = lower(?) AND archived_at IS NULL LIMIT 2", cell.apply("contact")).getValues(0, UUID.class);
                if (found.size() == 1) contact = found.getFirst();
                else problems.add(found.isEmpty() ? "Add this contact first, or check the name." : "Two contacts have this name.");
            }
            LocalDate due = null;
            try {
                if (cell.apply("due date") != null) due = LocalDate.parse(cell.apply("due date"));
            } catch (java.time.format.DateTimeParseException e) {
                problems.add("Write the date as year-month-day.");
            }
            debits = debits.add(debit);
            credits = credits.add(credit);
            good &= problems.isEmpty();
            shown.add(new OpeningLine(i + 1, account == null ? cell.apply("account code") : account.name(), cell.apply("contact"), cell.apply("reference"), due, debit, credit, problems.isEmpty() ? null : String.join(" ", problems)));
            if (account != null) lines.add(new Ledger.Line(account.id(), debit.subtract(credit), contact, null, cell.apply("reference"), due));
        }
        var problem = !good ? "Some rows need fixing." : debits.compareTo(credits) != 0 ? "Debits and credits differ by " + companies.get().money(debits.subtract(credits).abs()) + ". Put the difference on the owner's equity account if it is right." : null;
        UUID entry = null;
        if (save) {
            if (problem != null) throw Problem.invalid(problem);
            entry = ledger.post(new Ledger.Posting(date, "OPENING", "Opening balances", null, lines, List.of()));
        }
        return new Opening(shown, debits, credits, problem, entry);
    }

    private static BigDecimal amount(String text, List<String> problems) {
        if (text == null) return BigDecimal.ZERO;
        try {
            var amount = new BigDecimal(text.replace(",", ""));
            if (amount.signum() < 0) problems.add("Use the other column instead of a minus sign.");
            if (amount.stripTrailingZeros().scale() > 2) problems.add("Use at most two digits after the point.");
            return amount.abs();
        } catch (NumberFormatException e) {
            problems.add("\"" + text + "\" is not a number.");
            return BigDecimal.ZERO;
        }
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
