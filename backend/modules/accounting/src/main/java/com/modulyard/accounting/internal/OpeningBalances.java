package com.modulyard.accounting.internal;

import com.modulyard.accounting.Ledger;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class OpeningBalances {

    private static final String INVOICES = "Unpaid invoices", BILLS = "Unpaid bills", BOTH = "Unpaid invoices and bills";
    record Line(String file, int row, String account, String contact, String reference, LocalDate date, LocalDate dueOn,
                BigDecimal debit, BigDecimal credit, boolean replaced, String problem) {}
    record Opening(List<Line> lines, BigDecimal debit, BigDecimal credit, String problem, UUID entryId) {}
    private record Account(UUID id, String code, String name, String kind, String currency, String role) {
        boolean control() { return kind.equals("RECEIVABLE") || kind.equals("PAYABLE"); }
    }
    private record Documents(Account account, BigDecimal total) {}
    private record Unpaid(OpeningFile invoices, OpeningFile bills) {}
    private record Draft(List<Line> shown, List<Ledger.Line> lines, Map<String, List<UUID>> contacts) {
        Draft() { this(new ArrayList<>(), new ArrayList<>(), new HashMap<>()); }
    }

    private final DSLContext db;
    private final Records records;
    private final Ledger ledger;
    private final Company.Current companies;

    OpeningBalances(DSLContext db, Records records, Ledger ledger, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.companies = companies;
    }

    @PostMapping("/api/accounting/opening")
    @Transactional
    public Opening opening(@RequestParam("file") MultipartFile file, @RequestParam LocalDate date,
                           @RequestParam(required = false) MultipartFile invoices, @RequestParam(required = false) MultipartFile bills,
                           @RequestParam(required = false) MultipartFile unpaid,
                           @RequestParam(defaultValue = "false") boolean save) throws IOException {
        Actor.current().require(AccountingTypes.SETTINGS);
        if (date.getYear() < 1800 || date.getYear() > 2200) throw Problem.invalidField("date", "Choose a year between 1800 and 2200.");
        var accounts = db.resultQuery("SELECT id, code, name, kind, currency, role FROM accounting.account WHERE archived_at IS NULL")
                .fetch(r -> new Account(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class)));
        var draft = new Draft();
        var trial = new Draft(new ArrayList<>(), new ArrayList<>(), draft.contacts());
        OpeningFile salesFile = null, purchasesFile = null;
        if (unpaid != null) {
            if (invoices != null || bills != null) throw Problem.invalidField("file", "Use one unpaid file or separate files for invoices and bills.");
            var mixed = OpeningFile.read(unpaid);
            if (!mixed.has("type", "side", "document type")) throw Problem.invalidField("file", "Use a Type column with Invoice or Bill in the unpaid file.");
            var groups = split(mixed, draft);
            salesFile = groups.invoices();
            purchasesFile = groups.bills();
        } else {
            if (invoices != null) salesFile = OpeningFile.read(invoices);
            if (bills != null) purchasesFile = OpeningFile.read(bills);
        }
        var sales = documents(salesFile, unpaid == null ? INVOICES : BOTH, "RECEIVABLE", accounts, date, draft);
        var purchases = documents(purchasesFile, unpaid == null ? BILLS : BOTH, "PAYABLE", accounts, date, draft);
        if (unpaid != null) draft.shown().sort(Comparator.comparingInt(Line::row));
        var summaries = trial(OpeningFile.read(file), accounts, sales, purchases, trial);
        trial.shown().addAll(draft.shown());
        trial.lines().addAll(draft.lines());
        var debits = BigDecimal.ZERO;
        var credits = BigDecimal.ZERO;
        for (var line : trial.lines()) {
            debits = debits.add(line.amount().max(BigDecimal.ZERO));
            credits = credits.add(line.amount().negate().max(BigDecimal.ZERO));
        }
        String problem = null;
        if (trial.shown().stream().anyMatch(line -> line.problem() != null)) problem = "Some rows need fixing.";
        else if (differs(sales, summaries)) problem = "The unpaid invoices do not add up to the customer balance in the trial balance.";
        else if (differs(purchases, summaries)) problem = "The unpaid bills do not add up to the supplier balance in the trial balance.";
        else if (debits.compareTo(credits) != 0) problem = "Debits and credits differ by " + companies.get().money(debits.subtract(credits).abs()) + ".";
        else if (trial.lines().stream().filter(l -> l.amount().signum() != 0).count() < 2) problem = "An opening balance needs at least two lines with amounts.";
        UUID entry = null;
        if (!save && problem == null) {
            var locked = db.fetchSingle("SELECT locked_until FROM accounting.settings").get(0, LocalDate.class);
            if (locked != null && !date.isAfter(locked)) problem = "The books are closed until " + locked + ". Use a later date.";
        } else if (save) {
            if (problem != null) throw Problem.invalid(problem);
            entry = ledger.post(new Ledger.Posting(date, "OPENING", "Opening balances", null, trial.lines(), List.of()));
        }
        return new Opening(trial.shown(), debits, credits, problem, entry);
    }

    private static Unpaid split(OpeningFile file, Draft draft) {
        var invoices = new ArrayList<OpeningFile.Row>();
        var bills = new ArrayList<OpeningFile.Row>();
        for (var row : file.rows()) {
            var kind = file.cell(row, "type", "side", "document type");
            switch (kind == null ? "" : kind.toLowerCase(Locale.ROOT)) {
                case "invoice", "customer" -> invoices.add(row);
                case "bill", "supplier" -> bills.add(row);
                default -> draft.shown().add(new Line(BOTH, row.number(), null, file.cell(row, "contact", "customer", "supplier"),
                        file.cell(row, "number", "reference", "invoice number", "bill number"), null, null, BigDecimal.ZERO, BigDecimal.ZERO, false, "Use Invoice or Bill in the Type column."));
            }
        }
        return new Unpaid(invoices.isEmpty() ? null : new OpeningFile(invoices, file.columns()),
                bills.isEmpty() ? null : new OpeningFile(bills, file.columns()));
    }

    private static boolean differs(Documents docs, Map<UUID, BigDecimal> summaries) {
        if (docs == null) return false;
        var amount = summaries.get(docs.account().id());
        return amount != null && amount.compareTo(docs.total()) != 0;
    }

    private Map<UUID, BigDecimal> trial(OpeningFile file, List<Account> accounts, Documents sales, Documents purchases, Draft draft) {
        if (!file.has("account code", "account name", "account")) throw Problem.invalidField("file", "The trial balance needs a column called Account code, Account name or Account.");
        boolean split = file.has("debit") && file.has("credit");
        if (!split && !file.has("amount", "signed amount", "balance")) throw Problem.invalidField("file", "Use Debit and Credit columns or one Amount column.");
        var sums = new HashMap<UUID, BigDecimal>();
        for (var row : file.rows()) {
            var problems = new ArrayList<String>();
            var written = file.cell(row, "account code", "account name", "account");
            var account = account(accounts, written, problems);
            var debitText = split ? file.cell(row, "debit") : null;
            var creditText = split ? file.cell(row, "credit") : null;
            var amountText = file.cell(row, "amount", "signed amount", "balance");
            var signed = BigDecimal.ZERO;
            if (debitText != null || creditText != null) {
                var debit = OpeningFile.amount(debitText, false, problems);
                var credit = OpeningFile.amount(creditText, false, problems);
                if (debit.signum() != 0 && credit.signum() != 0) problems.add("Enter a debit or a credit.");
                signed = debit.subtract(credit);
            } else if (amountText != null) signed = OpeningFile.amount(amountText, true, problems);
            else problems.add("Enter an amount.");
            var name = file.cell(row, "contact");
            var reference = file.cell(row, "reference", "number");
            var due = OpeningFile.date(file.cell(row, "due date"), "the due date", false, problems);
            boolean replaced = false;
            UUID contact = null;
            if (account != null && account.control() && signed.signum() != 0) {
                var details = account.kind().equals("RECEIVABLE") ? sales : purchases;
                if (details != null && details.account().id().equals(account.id())) {
                    if (name == null) {
                        replaced = true;
                        sums.merge(account.id(), signed, BigDecimal::add);
                    } else problems.add("Put this document in the unpaid file for this account.");
                } else contact = contact(name, draft, problems);
            }
            if (account != null && signed.signum() != 0) {
                if (account.currency() != null) problems.add("This account needs an amount in " + account.currency() + " too.");
                if ("STOCK".equals(account.role())) problems.add("This account follows goods in Stock. Count them there and put their trial balance value on Opening balances.");
            }
            show(draft, "Trial balance", row.number(), account, written, name, contact, reference, null, due, signed, replaced, problems);
        }
        return sums;
    }

    private Documents documents(OpeningFile file, String name, String role, List<Account> accounts, LocalDate opening, Draft draft) {
        if (file == null) return null;
        if (!file.has("contact", "customer", "supplier") || !file.has("number", "reference", "invoice number", "bill number") || !file.has("date", "invoice date", "bill date")
                || !file.has("due date") || !file.has("amount", "balance")) {
            throw Problem.invalidField("file", name + " needs columns for Contact, Number, Date, Due date and Amount.");
        }
        var account = accounts.stream().filter(a -> role.equals(a.role())).findFirst().orElseThrow(() -> Problem.invalid("Set up the " + name.toLowerCase(Locale.ROOT) + " account first."));
        var currency = companies.get().currencyCode();
        var seen = new HashSet<List<Object>>();
        var total = BigDecimal.ZERO;
        for (var row : file.rows()) {
            var problems = new ArrayList<String>();
            var contactName = file.cell(row, "contact", "customer", "supplier");
            var contact = contact(contactName, draft, problems);
            var number = file.cell(row, "number", "reference", "invoice number", "bill number");
            if (number == null) problems.add("Enter the document number.");
            else if (contact != null && !seen.add(List.of(contact, number.toLowerCase(Locale.ROOT)))) problems.add("This contact and number appear twice.");
            var date = OpeningFile.date(file.cell(row, "date", "invoice date", "bill date"), "the date", true, problems);
            var due = OpeningFile.date(file.cell(row, "due date"), "the due date", true, problems);
            if (date != null && date.isAfter(opening)) problems.add("This is after the opening balance date.");
            if (date != null && due != null && due.isBefore(date)) problems.add("The due date is before the document date.");
            var amount = OpeningFile.amount(file.cell(row, "amount", "balance"), false, problems);
            if (amount.signum() == 0) problems.add("Enter the amount still unpaid.");
            var writtenCurrency = file.cell(row, "currency");
            if (writtenCurrency != null && !currency.equalsIgnoreCase(writtenCurrency)) problems.add("Use the company currency, " + currency + ".");
            var signed = role.equals("RECEIVABLE") ? amount : amount.negate();
            total = total.add(signed);
            show(draft, name, row.number(), account, null, contactName, contact, number, date, due, signed, false, problems);
        }
        return new Documents(account, total);
    }

    private static Account account(List<Account> accounts, String written, List<String> problems) {
        var found = accounts.stream().filter(a -> a.code().equalsIgnoreCase(written)).toList();
        if (found.isEmpty()) found = accounts.stream().filter(a -> a.name().equalsIgnoreCase(written)).toList();
        if (found.size() != 1) {
            problems.add(found.isEmpty() ? "This account was not found." : "More than one account has this name. Use its code.");
            return null;
        }
        return found.getFirst();
    }

    private UUID contact(String written, Draft draft, List<String> problems) {
        var found = written == null ? List.<UUID>of() : draft.contacts().computeIfAbsent(written.toLowerCase(Locale.ROOT), ignored -> contacts(written));
        if (found.size() == 1) return found.getFirst();
        problems.add(found.isEmpty() ? "Add this contact first, or check the name." : "More than one contact has this name.");
        return null;
    }

    private List<UUID> contacts(String name) {
        var found = new ArrayList<UUID>();
        var filter = List.of(new Records.Filter("name", "contains", name));
        for (int page = 0; ; page++) {
            var matches = records.find(Contacts.CONTACT, new Records.Query(null, filter, null, false, page, 100));
            for (var match : matches.rows()) if (name.equalsIgnoreCase(match.text("name"))) found.add(match.id());
            if (found.size() > 1 || (page + 1) * 100 >= matches.total()) return found;
        }
    }

    private static void show(Draft draft, String file, int row, Account account, String written, String contactName, UUID contact, String reference,
                             LocalDate date, LocalDate due, BigDecimal amount, boolean replaced, List<String> problems) {
        draft.shown().add(new Line(file, row, account == null ? written : account.code() + " " + account.name(), contactName, reference, date, due,
                amount.max(BigDecimal.ZERO), amount.negate().max(BigDecimal.ZERO), replaced, problems.isEmpty() ? null : String.join(" ", problems)));
        if (account != null && !replaced) draft.lines().add(new Ledger.Line(account.id(), amount, contact, null, reference, due).dated(date));
    }
}
