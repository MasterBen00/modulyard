package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.*;

import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class AccountingTypes {

    static final String SETTINGS = "accounting.settings.manage";
    static final String REPORTS = "accounting.reports.view";
    static final String CLOSE = "accounting.books.close";
    static final String REOPEN = "accounting.books.reopen";
    static final String BANK = "accounting.bank.match";
    static final String SETTLE = "accounting.settle";
    static final String APPROVE_RUN = PAYMENT_RUN + ".approve";

    private static final String[] METHODS = {"CASH", "Cash", "BANK", "Bank transfer", "CHEQUE", "Cheque", "CARD", "Card", "WALLET", "Mobile wallet", "OTHER", "Other"};

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData accountingPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Invoices and credit notes", "accounting.invoice"),
                com.modulyard.platform.PersonalData.Place.of("Bills", "accounting.bill"),
                com.modulyard.platform.PersonalData.Place.of("Receipts", "accounting.receipt"),
                com.modulyard.platform.PersonalData.Place.of("Supplier payments", "accounting.supplier_payment"),
                com.modulyard.platform.PersonalData.Place.of("Amounts owed and paid", "accounting.open_item").busyWhen("t.balance > 0", "Money is still open between you and this contact."),
                com.modulyard.platform.PersonalData.Place.of("Cheques received", "accounting.cheque_in").busyWhen("t.state = 'WAITING'", "A cheque is still waiting for the bank."),
                com.modulyard.platform.PersonalData.Place.of("Cheques given", "accounting.cheque_out").busyWhen("t.state = 'WAITING'", "A cheque is still waiting for the bank."),
                com.modulyard.platform.PersonalData.Place.of("Payment plans", "accounting.payment_plan").busyWhen("t.state = 'RUNNING'", "A payment plan is still running."),
                com.modulyard.platform.PersonalData.Place.of("Loans", "accounting.loan").busyWhen("t.state = 'RUNNING'", "A loan is still running."));
    }

    @Bean
    static ModuleTables accountingTables() {
        return new ModuleTables("accounting", List.of("contacts", "catalogue"));
    }

    @Bean
    RecordType account(DSLContext db, Exchange exchange, AccountUse use) {
        return new RecordType(ACCOUNT, "Account", "Chart of accounts", "accounting.account", "name",
                Field.text("code", "Code").asRequired().searchable(), Field.text("name", "Name").asRequired().searchable(),
                Field.choice("kind", "Kind", "BANK", "Cash and bank", "RECEIVABLE", "Owed by customers", "CURRENT_ASSET", "Current asset", "FIXED_ASSET", "Fixed asset",
                        "PAYABLE", "Owed to suppliers", "CURRENT_LIABILITY", "Current liability", "LONG_LIABILITY", "Long-term liability", "EQUITY", "Owner's equity",
                        "INCOME", "Sales income", "COST_OF_SALES", "Cost of sales", "EXPENSE", "Expense", "OTHER_INCOME", "Other income").asRequired(),
                Field.text("currency", "Kept in another currency").hiddenInList().onlyWith("kind"),
                Field.text("role", "Used by the app for").asReadOnly().hiddenInList()).sortedBy("code")
                .beforeSave(draft -> {
                    var id = draft.isNew() ? null : draft.before().id();
                    if (exists(db, "SELECT EXISTS (SELECT 1 FROM accounting.account WHERE code = ? AND id IS DISTINCT FROM ?::uuid)", draft.text("code"), id)) draft.problem("code", "Another account has this code.");
                    boolean foreign = exchange.foreign(draft);
                    if (foreign && !"BANK".equals(draft.text("kind"))) draft.problem("currency", "Only a cash or bank account can be kept in another currency.");
                    if (foreign && draft.get("role") != null) draft.problem("currency", "The app uses this account, so it stays in your own currency. Add another account.");
                    if (id != null && !java.util.Objects.equals(draft.before().get("currency"), draft.get("currency")) && exists(db, "SELECT EXISTS (SELECT 1 FROM accounting.entry_line WHERE account_id = ?::uuid)", id))
                        draft.problem("currency", "This account is already in use, so its currency stays the same. Add another account.");
                    if (id != null && !draft.before().get("kind").equals(draft.get("kind"))) {
                        if (draft.get("role") != null) draft.problem("kind", "The app uses this account, so its kind stays the same.");
                        else if (use.any(id)) draft.problem("kind", "This account is already in use, so its kind stays the same.");
                    }
                })
                .beforeArchive(r -> {
                    // The drawer of a till that is gone may go as well.
                    if (r.text("role") != null && !r.text("role").startsWith("TILL_")) throw com.modulyard.platform.Problem.conflict("The app posts to this account by itself, so it cannot be archived. You can give it another name or code.");
                    var still = use.still(r);
                    if (still != null) throw com.modulyard.platform.Problem.conflict("This account is still used by " + still + ". Choose another account there first.");
                });
    }

    static boolean exists(DSLContext db, String sql, Object... values) {
        return db.fetchSingle(sql, values).get(0, Boolean.class);
    }

    @Bean
    RecordType costCentre() {
        return new RecordType(COST_CENTRE, "Cost centre", "Cost centres", "accounting.cost_centre", "name", Field.text("name", "Name").asRequired().searchable());
    }

    @Bean
    RecordType itemAccounts(DSLContext db) {
        return new RecordType(ITEM_ACCOUNTS, "Item account rule", "Item accounts", "accounting.item_accounts", "name",
                Field.text("name", "For").asReadOnly(), Field.link("itemId", "Item", Catalogue.ITEM).hiddenInList(), Field.link("categoryId", "Or a whole category", Catalogue.CATEGORY).hiddenInList(),
                Field.link("salesAccountId", "Sales go to", ACCOUNT), Field.link("purchaseAccountId", "Purchases go to", ACCOUNT))
                .beforeSave(draft -> {
                    if ((draft.get("itemId") == null) == (draft.get("categoryId") == null)) {
                        draft.problem("itemId", "Choose an item or a category.");
                        return;
                    }
                    boolean item = draft.get("itemId") != null;
                    var chosen = draft.get(item ? "itemId" : "categoryId");
                    draft.set("name", db.fetchSingle("SELECT name FROM catalogue." + (item ? "item" : "category") + " WHERE id = ?::uuid", chosen).get(0, String.class));
                    if (exists(db, "SELECT EXISTS (SELECT 1 FROM accounting.item_accounts WHERE coalesce(item_id, category_id) = ?::uuid AND id IS DISTINCT FROM ?::uuid)", chosen, draft.isNew() ? null : draft.before().id())) {
                        draft.problem(item ? "itemId" : "categoryId", "There is already a rule for this.");
                    }
                });
    }

    @Bean
    RecordType withholding() {
        return new RecordType(WITHHOLDING, "Withholding tax", "Withholding taxes", "accounting.withholding", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.of("withTax", "Counted on the amount with VAT or sales tax", Kind.YES_NO).hiddenInList(), Field.text("source", "Where the rate is published"),
                Field.lines("rates", "Rates", "accounting.withholding_rate", Field.of("startsOn", "From", Kind.DATE).asRequired(), Field.of("percent", "Percent", Kind.DECIMAL).asRequired()))
                .beforeSave(draft -> {
                    var rates = draft.lines("rates");
                    if (rates.isEmpty()) draft.problem("rates", "Add at least one rate.");
                    var dates = new java.util.HashSet<Object>();
                    for (int i = 0; i < rates.size(); i++) {
                        var percent = (BigDecimal) rates.get(i).get("percent");
                        if (percent.signum() < 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0) draft.problem("rates." + i + ".percent", "Use between 0 and 100.");
                        if (!dates.add(rates.get(i).get("startsOn"))) draft.problem("rates." + i + ".startsOn", "Two rates start on this day.");
                    }
                });
    }

    // ---- entries typed in by hand

    @Bean
    RecordType entry(DSLContext db, Ledger ledger, ObjectProvider<Settlements> settlements, Company.Current companies) {
        return new RecordType(ENTRY, "Journal entry", "Journal entries", "accounting.entry", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY").asRequired(),
                Field.choice("journal", "Journal", "GENERAL", "General", "SALES", "Sales", "PURCHASES", "Purchases", "CASH", "Cash and bank", "STOCK", "Stock", "PAYROLL", "Payroll", "OPENING", "Opening balances").asReadOnly(),
                Field.text("description", "Description"), Field.choice("state", "State", "DRAFT", "Draft", "POSTED", "Posted").asReadOnly(),
                Field.link("reversesId", "Reverses", ENTRY).asReadOnly().hiddenInList(),
                Field.lines("lines", "Lines", "accounting.entry_line",
                        Field.link("accountId", "Account", ACCOUNT).asRequired(), Field.link("contactId", "Contact", Contacts.CONTACT), Field.link("costCentreId", "Cost centre", COST_CENTRE),
                        Field.of("debit", "Debit", Kind.MONEY), Field.of("credit", "Credit", Kind.MONEY), Field.of("foreignAmount", "In the currency of the account", Kind.DECIMAL)))
                .sortedBy("-date")
                .beforeSave(draft -> {
                    draft.setIfEmpty("number", "Draft");
                    draft.setIfEmpty("state", "DRAFT");
                    draft.setIfEmpty("journal", "GENERAL");
                    int decimals = Company.decimals(companies.get().currencyCode());
                    var lines = draft.lines("lines");
                    for (int i = 0; i < lines.size(); i++) {
                        var debit = (BigDecimal) lines.get(i).get("debit");
                        var credit = (BigDecimal) lines.get(i).get("credit");
                        if ((debit != null && debit.signum() < 0) || (credit != null && credit.signum() < 0)) draft.problem("lines." + i + ".debit", "Use the other column instead of a minus sign.");
                        else if ((value(debit).signum() == 0) == (value(credit).signum() == 0)) draft.problem("lines." + i + ".debit", "Enter a debit or a credit.");
                        // On the same side as the amount in our own money.
                        var foreign = (BigDecimal) lines.get(i).get("foreignAmount");
                        if (foreign != null) lines.get(i).put("foreignAmount", value(credit).signum() > 0 ? foreign.abs().negate() : foreign.abs());
                        if (value(debit).add(value(credit)).stripTrailingZeros().scale() > decimals) draft.problem("lines." + i + ".debit", "Use at most " + decimals + " digits after the point.");
                    }
                })
                .lockedWhen(r -> r.text("state").equals("POSTED") ? Optional.of("This entry is posted, so it stays as it is. Reverse it to correct a mistake.") : Optional.empty())
                .action(new Action("post", "Post", ENTRY + ".post", true, AccountingTypes::draft, r -> {
                    var lines = new ArrayList<Ledger.Line>();
                    for (var line : r.lines("lines")) {
                        lines.add(new Ledger.Line((UUID) line.get("accountId"), value((BigDecimal) line.get("debit")).subtract(value((BigDecimal) line.get("credit"))), (UUID) line.get("contactId"), null, r.text("description"), null, null, (BigDecimal) line.get("foreignAmount")));
                    }
                    ledger.postTyped(r.id(), new Ledger.Posting(r.date("date"), r.text("journal"), r.text("description"), null, lines, List.of()));
                }))
                .action(new Action("reverse", "Reverse", ENTRY + ".post", true,
                        r -> r.text("state").equals("POSTED") && r.get("reversesId") == null && List.of("GENERAL", "OPENING").contains(r.text("journal"))
                                && !exists(db, "SELECT EXISTS (SELECT 1 FROM accounting.entry WHERE reverses_id = ?::uuid OR (id = ?::uuid AND source_id IS NOT NULL))", r.id(), r.id()),
                        r -> ledger.reverse(r.id(), companies.get().today(), settlements.getObject())));
    }

    static BigDecimal value(BigDecimal number) {
        return number == null ? BigDecimal.ZERO : number;
    }

    static boolean draft(Rec record) {
        return record.text("state").equals("DRAFT");
    }

    static Optional<String> notDraft(Rec record) {
        return draft(record) ? Optional.empty() : Optional.of("This is posted, so it stays as it is.");
    }

    // ---- invoices and bills

    @Bean
    RecordType invoice(Documents documents, Company.Current companies, Instalments instalments, ObjectProvider<Settlements> settlements, InvoiceMail mail) {
        return document(documents, companies, true).action(new Action("write_off", "Write off as bad debt", ENTRY + ".post", true,
                r -> r.text("state").equals("OPEN") && !r.text("kind").equals("CREDIT"), r -> instalments.writeOff(r, settlements.getObject())))
                .action(new Action("send", "Send by email", INVOICE + ".edit", true, r -> !draft(r), mail::send));
    }

    @Bean
    RecordType bill(Documents documents, Company.Current companies) {
        return document(documents, companies, false);
    }

    private static RecordType document(Documents documents, Company.Current companies, boolean sales) {
        var key = Documents.type(sales);
        var table = sales ? "accounting.invoice" : "accounting.bill";
        var fields = new ArrayList<>(List.of(
                Field.text("number", "Number").asReadOnly().searchable(),
                Field.link("contactId", sales ? "Customer" : "Supplier", Contacts.CONTACT).choosingFrom(sales ? "customer=true" : "supplier=true").asRequired(),
                Field.choice("kind", "Kind", "NORMAL", Documents.title(sales, "NORMAL"), "CREDIT", Documents.title(sales, "CREDIT"), "DEBIT", Documents.title(sales, "DEBIT")).startingWith("NORMAL"),
                Field.choice("state", "State", "DRAFT", "Draft", "OPEN", "Open", "PAID", "Settled").asReadOnly(),
                Field.of("date", "Date", Kind.DATE).startingWith("TODAY"), Field.of("dueOn", "Due", Kind.DATE),
                Field.text("reference", sales ? "Customer's order number" : "Supplier's number").hiddenInList(),
                Field.link("againstId", sales ? "Corrects invoice" : "Corrects bill", key).choosingFrom("kind=NORMAL").hiddenInList(),
                Field.link("branchId", "Branch", "organisation.branch").hiddenInList(),
                Field.text("currency", "Currency, when it is not your own").hiddenInList(), Field.of("rate", "What one of it is in your own currency", Kind.DECIMAL).hiddenInList().onlyWith("currency"),
                Field.of("taxIncluded", "Prices include tax", Kind.YES_NO).hiddenInList()));
        if (!sales) fields.add(Field.of("sameReferenceOk", "Not a duplicate", Kind.YES_NO).hiddenInList());
        fields.addAll(List.of(
                Field.of("address", "Address", Kind.LONG_TEXT).asReadOnly().hiddenInList(),
                Field.lines("lines", "Lines", table + "_line",
                        Field.link("itemId", "Item", Catalogue.ITEM), Field.text("description", "Description"), Field.of("quantity", "Quantity", Kind.DECIMAL).startingWith("1"), Field.link("unitId", "Unit", Catalogue.UNIT),
                        Field.of("foreignPrice", "Price in its currency", Kind.MONEY).onlyWith("currency"), Field.of("price", "Price", Kind.MONEY), Field.of("discount", "Discount %", Kind.DECIMAL), Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP),
                        Field.link("accountId", "Account", ACCOUNT), Field.link("costCentreId", "Cost centre", COST_CENTRE),
                        Field.of("taxPercent", "Tax %", Kind.DECIMAL).asReadOnly(), Field.of("foreignTax", "Tax in its currency", Kind.MONEY).onlyWith("currency").asReadOnly(), Field.of("foreignAmount", "Amount in its currency", Kind.MONEY).onlyWith("currency").asReadOnly(), Field.of("tax", "Tax amount", Kind.MONEY).asReadOnly(), Field.of("amount", "Amount", Kind.MONEY).asReadOnly()),
                Field.of("foreignNet", "Before tax in its currency", Kind.MONEY).onlyWith("currency").asReadOnly().hiddenInList(), Field.of("foreignTax", "Tax in its currency", Kind.MONEY).onlyWith("currency").asReadOnly().hiddenInList(),
                Field.of("foreignTotal", "Total in its currency", Kind.MONEY).onlyWith("currency").asReadOnly().hiddenInList(), Field.of("foreignBalance", "Still open in its currency", Kind.MONEY).onlyWith("currency").asReadOnly().hiddenInList(),
                Field.of("net", "Before tax", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("tax", "Tax", Kind.MONEY).asReadOnly().hiddenInList(),
                Field.of("rounding", "Rounding", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("total", "Total", Kind.MONEY).asReadOnly(),
                Field.of("balance", "Still open", Kind.MONEY).asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(),
                Field.link("entryId", "Journal entry", ENTRY).asReadOnly().hiddenInList()));
        return new RecordType(key, Documents.title(sales, "NORMAL"), sales ? "Invoices" : "Bills", table, "number", fields.toArray(Field[]::new))
                .sortedBy("-date").beforeSave(d -> documents.check(d, sales)).lockedWhen(AccountingTypes::notDraft)
                .printed(r -> Documents.title(sales, r.text("kind")), r -> {
                    var company = companies.get();
                    boolean foreign = r.get("currency") != null;
                    return "In words: " + Words.amount(r.number(foreign ? "foreignTotal" : "total"), foreign ? r.text("currency") : company.currencyCode(), company.numberFormat().equals("south_asian"));
                }, "kind", "state", "branchId", "sameReferenceOk", "taxIncluded", "entryId", "balance", "foreignBalance", "lines.accountId", "lines.costCentreId", "lines.itemId")
                // The other side reads their own currency; the tax and the total also stay in ours, as tax offices ask.
                .notPrintedFor(r -> r.get("currency") == null ? java.util.Set.of() : java.util.Set.of("net", "rounding", "lines.price", "lines.tax", "lines.amount"))
                .action(new Action("post", "Post", key + ".post", true, AccountingTypes::draft, r -> documents.post(r, sales)))
                .action(new Action("currency", "Use the contact's currency", key + ".edit", false, r -> draft(r) && r.get("currency") == null && documents.otherCurrency(r) != null, r -> documents.useCurrency(r, sales)))
                .action(new Action("credit", sales ? "Start a credit note" : "Start a supplier credit", key + ".create", false,
                        r -> !draft(r) && !r.text("kind").equals("CREDIT"), r -> documents.startCredit(r, sales)).asNew());
    }

    // ---- receipts and supplier payments

    @Bean
    RecordType receipt(Payments payments) {
        return payment(payments, true);
    }

    @Bean
    RecordType supplierPayment(Payments payments) {
        return payment(payments, false);
    }

    private static RecordType payment(Payments payments, boolean sales) {
        var key = Payments.type(sales);
        var table = sales ? "accounting.receipt" : "accounting.supplier_payment";
        return new RecordType(key, sales ? "Receipt" : "Supplier payment", sales ? "Receipts" : "Supplier payments", table, "number",
                Field.text("number", "Number").asReadOnly().searchable(),
                Field.link("contactId", sales ? "Customer" : "Supplier", Contacts.CONTACT).choosingFrom(sales ? "customer=true" : "supplier=true").asRequired(),
                Field.choice("kind", "Kind", "PAYMENT", sales ? "Money received" : "Money paid", "REFUND", sales ? "Refund to the customer" : "Refund from the supplier").startingWith("PAYMENT"),
                Field.choice("state", "State", "DRAFT", "Draft", "POSTED", "Posted", "REVERSED", "Reversed").asReadOnly(),
                Field.of("date", "Date", Kind.DATE).startingWith("TODAY"), Field.link("accountId", "Cash or bank account", ACCOUNT).choosingFrom("kind=BANK").asRequired(),
                Field.choice("method", "Method", METHODS).hiddenInList(), Field.text("reference", "Reference or cheque number").hiddenInList(),
                Field.text("currency", "Currency, when it is not your own").hiddenInList(), Field.of("rate", "What one of it is in your own currency", Kind.DECIMAL).hiddenInList().onlyWith("currency"), Field.of("foreignAmount", "Amount in its currency", Kind.MONEY).onlyWith("currency"),
                Field.of("amount", "Amount", Kind.MONEY), Field.link("withholdingId", "Withholding tax", WITHHOLDING).hiddenInList(), Field.of("foreignWithheld", "Tax withheld in its currency", Kind.MONEY).onlyWith("currency").hiddenInList(),
                Field.of("withheld", "Tax withheld", Kind.MONEY).hiddenInList(), Field.of("foreignUnused", "Not used yet in its currency", Kind.MONEY).onlyWith("currency").asReadOnly().hiddenInList(), Field.of("unused", "Not used yet", Kind.MONEY).asReadOnly(), Field.link("branchId", "Branch", "organisation.branch").hiddenInList(),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(), Field.link("entryId", "Journal entry", ENTRY).asReadOnly().hiddenInList(),
                Field.lines("lines", sales ? "Settles these invoices" : "Settles these bills", table + "_line",
                        Field.link("documentId", sales ? "Invoice" : "Bill", Documents.type(sales)).choosingFrom("state=OPEN").asRequired(), Field.of("amount", "Amount", Kind.MONEY).moneyIn("currency")))
                .sortedBy("-date").beforeSave(d -> payments.check(d, sales)).lockedWhen(AccountingTypes::notDraft)
                .printed(r -> r.text("kind").equals("REFUND") ? "Refund" : sales ? "Receipt" : "Payment advice", r -> null, "kind", "state", "branchId", "entryId", "unused", "foreignUnused", "note")
                .action(new Action("post", "Post", key + ".post", true, AccountingTypes::draft, r -> payments.post(r, sales)))
                .action(new Action("reverse", "Reverse", key + ".post", true, r -> r.text("state").equals("POSTED"), r -> payments.reverse(r, sales)));
    }

    @Bean
    RecordType transfer(Payments payments) {
        return new RecordType(TRANSFER, "Transfer", "Transfers", "accounting.transfer", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.choice("state", "State", "DRAFT", "Draft", "POSTED", "Posted", "REVERSED", "Reversed").asReadOnly(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY"),
                Field.link("fromId", "From", ACCOUNT).choosingFrom("kind=BANK").asRequired(), Field.link("toId", "To", ACCOUNT).choosingFrom("kind=BANK").asRequired(),
                Field.of("amount", "Amount in your own currency", Kind.MONEY).asRequired(), Field.of("foreignAmount", "Amount in the currency of the account, if that is another", Kind.DECIMAL).hiddenInList(), Field.of("fee", "Fee", Kind.MONEY).hiddenInList(), Field.text("reference", "Reference").hiddenInList(),
                Field.link("entryId", "Journal entry", ENTRY).asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(payments::checkTransfer).lockedWhen(AccountingTypes::notDraft)
                .action(new Action("post", "Post", TRANSFER + ".post", true, AccountingTypes::draft, payments::postTransfer))
                .action(new Action("reverse", "Reverse", TRANSFER + ".post", true, r -> r.text("state").equals("POSTED"), r -> payments.reverseSimple(TRANSFER, r)));
    }

    @Bean
    RecordType cashEntry(Payments payments) {
        return new RecordType(CASH_ENTRY, "Cash entry", "Cash entries", "accounting.cash_entry", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.choice("direction", "Direction", "SPENT", "Spent", "RECEIVED", "Received").asRequired(),
                Field.choice("state", "State", "DRAFT", "Draft", "POSTED", "Posted", "REVERSED", "Reversed").asReadOnly(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY"),
                Field.link("bankId", "Cash or bank account", ACCOUNT).choosingFrom("kind=BANK").asRequired(), Field.link("accountId", "What it was for", ACCOUNT).asRequired(),
                Field.text("description", "Description").asRequired(), Field.of("amount", "Amount, with any tax", Kind.MONEY).asRequired(), Field.of("foreignAmount", "Amount in the currency of the account, if that is another", Kind.DECIMAL).hiddenInList(), Field.link("taxGroupId", "Tax inside it", Catalogue.TAX_GROUP).hiddenInList(),
                Field.link("costCentreId", "Cost centre", COST_CENTRE).hiddenInList(), Field.text("reference", "Reference").hiddenInList(), Field.link("entryId", "Journal entry", ENTRY).asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(payments::checkCash).lockedWhen(AccountingTypes::notDraft)
                .action(new Action("post", "Post", CASH_ENTRY + ".post", true, AccountingTypes::draft, payments::postCash))
                .action(new Action("reverse", "Reverse", CASH_ENTRY + ".post", true, r -> r.text("state").equals("POSTED"), r -> payments.reverseSimple(CASH_ENTRY, r)));
    }

    @Bean
    RecordType paymentRun(Payments payments) {
        return new RecordType(PAYMENT_RUN, "Payment run", "Payment runs", "accounting.payment_run", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.choice("state", "State", "DRAFT", "Waiting for approval", "PAID", "Paid").asReadOnly(), Field.of("date", "Payment date", Kind.DATE).startingWith("TODAY"),
                Field.of("dueUntil", "Bills due until", Kind.DATE), Field.link("accountId", "Pay from", ACCOUNT).choosingFrom("kind=BANK").asRequired(), Field.choice("method", "Method", METHODS).hiddenInList(),
                Field.of("total", "Total", Kind.MONEY).asReadOnly(),
                Field.lines("lines", "Bills to pay (leave empty to add all that are due)", "accounting.payment_run_line", Field.link("documentId", "Bill", BILL).choosingFrom("state=OPEN").asRequired(), Field.of("amount", "Amount", Kind.MONEY)))
                .sortedBy("-date").beforeSave(payments::checkRun).lockedWhen(AccountingTypes::notDraft)
                .action(new Action("approve", "Approve and pay", APPROVE_RUN, true, AccountingTypes::draft, payments::payRun));
    }

    @Bean
    ModuleManifest accountingManifest(RecordType account, RecordType costCentre, RecordType itemAccounts, RecordType withholding, RecordType entry, RecordType invoice, RecordType bill,
            RecordType receipt, RecordType supplierPayment, RecordType transfer, RecordType cashEntry, RecordType paymentRun, RecordType budget, RecordType repeat, RecordType closeStep, RecordType loan, RecordType spread, RecordType chequeIn, RecordType chequeOut, RecordType paymentPlan, RecordType debtReserve, RecordType bankGuarantee, RecordType chequePaperType, RecordType exchangeRate, RecordType statementLayout, RecordType taxForm, RecordType taxReturn, RecordType withholdingCertificate, RecordType onlinePayment, RecordType onlineRefund, RecordType onlinePayout) {
        var all = new ArrayList<Permission>(List.of(new Permission(REPORTS, "See accounting reports", false), new Permission(SETTINGS, "Change accounting settings and opening balances", false),
                new Permission(CLOSE, "Close a month", false), new Permission(REOPEN, "Open a closed month again", false), new Permission(BANK, "Import and match bank statements", false),
                new Permission(SETTLE, "Match payments and credits to invoices and bills", false), new Permission(APPROVE_RUN, "Approve payment runs", false)));
        for (var type : List.of(entry, invoice, bill, receipt, supplierPayment, transfer, cashEntry, loan, spread, chequeIn, chequeOut, bankGuarantee, taxReturn, withholdingCertificate, onlineRefund, onlinePayout)) all.add(new Permission(type.key() + ".post", "Post " + type.pluralTitle().toLowerCase(java.util.Locale.ROOT), false));
        for (var type : List.of(invoice, receipt, chequeIn, chequeOut, bill, supplierPayment, cashEntry, transfer, paymentRun, entry, budget, repeat, loan, spread, closeStep, account, costCentre, itemAccounts, withholding)) all.addAll(type.permissions());
        for (var type : List.of(taxReturn, withholdingCertificate, taxForm, exchangeRate, statementLayout, paymentPlan, debtReserve, bankGuarantee, chequePaperType, onlinePayment, onlineRefund, onlinePayout)) all.addAll(type.permissions());
        return new ModuleManifest("accounting", "Accounting", List.of("contacts", "catalogue"), all, true);
    }

    @Bean NumberSeries invoiceNumbers() { return new NumberSeries("INV", "Invoices"); }
    @Bean NumberSeries creditNoteNumbers() { return new NumberSeries("CN", "Credit notes"); }
    @Bean NumberSeries debitNoteNumbers() { return new NumberSeries("DN", "Debit notes"); }
    @Bean NumberSeries receiptNumbers() { return new NumberSeries("RCP", "Receipts"); }
    @Bean NumberSeries refundNumbers() { return new NumberSeries("RFD", "Refunds to customers"); }
    @Bean NumberSeries billNumbers() { return new NumberSeries("BILL", "Bills"); }
    @Bean NumberSeries supplierCreditNumbers() { return new NumberSeries("SCN", "Supplier credits"); }
    @Bean NumberSeries supplierDebitNumbers() { return new NumberSeries("SDN", "Supplier debit notes"); }
    @Bean NumberSeries paymentNumbers() { return new NumberSeries("PAY", "Supplier payments"); }
    @Bean NumberSeries supplierRefundNumbers() { return new NumberSeries("SRF", "Refunds from suppliers"); }
    @Bean NumberSeries transferNumbers() { return new NumberSeries("TRF", "Transfers"); }
    @Bean NumberSeries cashNumbers() { return new NumberSeries("CSH", "Cash entries"); }
    @Bean NumberSeries runNumbers() { return new NumberSeries("RUN", "Payment runs"); }
    @Bean NumberSeries entryNumbers() { return new NumberSeries("JE", "Journal entries"); }
}
