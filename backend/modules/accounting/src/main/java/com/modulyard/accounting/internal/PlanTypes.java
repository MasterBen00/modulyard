package com.modulyard.accounting.internal;

import static com.modulyard.accounting.Accounting.ACCOUNT;
import static com.modulyard.accounting.Accounting.BILL;
import static com.modulyard.accounting.Accounting.BUDGET;
import static com.modulyard.accounting.Accounting.CLOSE_STEP;
import static com.modulyard.accounting.Accounting.COST_CENTRE;
import static com.modulyard.accounting.Accounting.ENTRY;
import static com.modulyard.accounting.Accounting.INVOICE;
import static com.modulyard.accounting.Accounting.LOAN;
import static com.modulyard.accounting.Accounting.REPEAT;
import static com.modulyard.accounting.Accounting.SPREAD;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What is planned: budgets, and documents that come back. */
@Configuration
class PlanTypes {

    @Bean
    RecordType budget(DSLContext db) {
        return new RecordType(BUDGET, "Budget", "Budgets", "accounting.budget", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.of("startsOn", "First day", Kind.DATE).asRequired(), Field.of("endsOn", "Last day", Kind.DATE).asRequired(),
                Field.link("costCentreId", "Only for cost centre", COST_CENTRE), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("lines", "Accounts", "accounting.budget_line", Field.link("accountId", "Account", ACCOUNT).asRequired(), Field.of("amount", "Amount for the whole time", Kind.MONEY).asRequired(), Field.text("note", "Note")))
                .sortedBy("-startsOn")
                .beforeSave(d -> {
                    if (d.date("startsOn") != null && d.date("endsOn") != null && !d.date("endsOn").isAfter(d.date("startsOn"))) d.problem("endsOn", "This must be after the first day.");
                    var seen = new HashSet<UUID>();
                    var lines = d.lines("lines");
                    for (int i = 0; i < lines.size(); i++) {
                        var account = (UUID) lines.get(i).get("accountId");
                        if (lines.get(i).get("amount") instanceof BigDecimal amount && amount.signum() < 0) d.problem("lines." + i + ".amount", "This cannot be below zero.");
                        if (account == null) continue;
                        if (!seen.add(account)) d.problem("lines." + i + ".accountId", "This account is already in the budget.");
                        else if (db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind IN ('INCOME', 'OTHER_INCOME', 'COST_OF_SALES', 'EXPENSE') LIMIT 1", account) == null) d.problem("lines." + i + ".accountId", "Choose an account for income or costs.");
                    }
                });
    }

    private static final Field STATE = Field.choice("state", "State", "DRAFT", "Draft", "RUNNING", "Running", "DONE", "Finished").asReadOnly();

    private static Optional<String> started(com.modulyard.platform.records.Rec r) {
        return r.text("state").equals("DRAFT") ? Optional.empty() : Optional.of("This is in the books, so it stays as it is.");
    }

    @Bean
    RecordType loan(Instalments instalments) {
        return new RecordType(LOAN, "Loan", "Loans", "accounting.loan", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.choice("direction", "Direction", "BORROWED", "We borrowed", "LENT", "We lent").startingWith("BORROWED").asRequired(), Field.link("contactId", "Who with", Contacts.CONTACT), STATE,
                Field.of("amount", "Amount", Kind.MONEY).asRequired(), Field.of("percent", "Interest a year, percent", Kind.DECIMAL).asRequired(),
                Field.choice("method", "Payments", "EQUAL", "The same amount every month", "PRINCIPAL", "The same part of the loan, and interest on the rest", "INTEREST", "Only interest, and the loan at the end").startingWith("EQUAL").asRequired().hiddenInList(),
                Field.of("startsOn", "Money received or given on", Kind.DATE).startingWith("TODAY").asRequired().hiddenInList(), Field.of("firstOn", "First payment on", Kind.DATE).asRequired().hiddenInList(),
                Field.of("payments", "Number of monthly payments", Kind.WHOLE_NUMBER).startingWith("12").asRequired().hiddenInList(), Field.link("bankId", "Cash or bank account", ACCOUNT).choosingFrom("kind=BANK").asRequired().hiddenInList(),
                Field.link("loanAccountId", "Account for the loan", ACCOUNT).asRequired().hiddenInList(), Field.link("interestAccountId", "Account for the interest", ACCOUNT).hiddenInList(),
                Field.of("inBooks", "The money is already in the books", Kind.YES_NO).hiddenInList(), Field.of("post", "Book each payment by itself on its day", Kind.YES_NO).hiddenInList(),
                Field.of("balance", "Still owed", Kind.MONEY).asReadOnly(), Field.of("nextOn", "Next payment", Kind.DATE).asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList(), Field.link("entryId", "Journal entry", ENTRY).asReadOnly().hiddenInList(),
                Field.lines("lines", "Payment plan", "accounting.loan_line", Field.of("date", "Date", Kind.DATE), Field.of("payment", "Payment", Kind.MONEY), Field.of("principal", "Off the loan", Kind.MONEY), Field.of("interest", "Interest", Kind.MONEY),
                        Field.of("rest", "Still owed", Kind.MONEY), Field.of("paidOn", "Booked on", Kind.DATE), Field.link("entryId", "Entry", ENTRY)).asReadOnly())
                .sortedBy("nextOn").beforeSave(instalments::checkLoan).lockedWhen(PlanTypes::started)
                .action(new Action("start", "Start", LOAN + ".post", true, r -> r.text("state").equals("DRAFT"), instalments::startLoan))
                .action(new Action("pay", "Book the next payment", LOAN + ".post", true, r -> r.text("state").equals("RUNNING"), r -> instalments.payNext(r, false)))
                .action(new Action("repay", "Repay all of it today", LOAN + ".post", true, r -> r.text("state").equals("RUNNING"), instalments::repay));
    }

    @Bean
    RecordType spread(Instalments instalments) {
        return new RecordType(SPREAD, "Spread cost or income", "Spread over months", "accounting.spread", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.choice("kind", "Kind", "COST", "Cost", "INCOME", "Income").startingWith("COST").asRequired(), STATE,
                Field.of("amount", "Amount before tax", Kind.MONEY).asRequired(), Field.link("accountId", "Account for the cost or income", ACCOUNT).asRequired().hiddenInList(), Field.link("costCentreId", "Cost centre", COST_CENTRE).hiddenInList(),
                Field.of("date", "Billed on", Kind.DATE).startingWith("TODAY").asRequired().hiddenInList(), Field.of("startsOn", "First day, or any day of the first month", Kind.DATE).startingWith("TODAY").asRequired().hiddenInList(),
                Field.of("months", "Number of months", Kind.WHOLE_NUMBER).startingWith("12").asRequired().hiddenInList(), Field.of("byDays", "Count by the days in each month, from the first day", Kind.YES_NO).hiddenInList(), Field.link("billId", "Bill", BILL).hiddenInList(), Field.link("invoiceId", "Invoice", INVOICE).hiddenInList(),
                Field.link("waitingId", "Account where the rest waits", ACCOUNT).hiddenInList(), Field.of("isWaiting", "It is already on that account", Kind.YES_NO).hiddenInList(),
                Field.of("balance", "Still to count", Kind.MONEY).asReadOnly(), Field.of("nextOn", "Next", Kind.DATE).asReadOnly(), Field.link("entryId", "Journal entry", ENTRY).asReadOnly().hiddenInList(),
                Field.lines("lines", "Months", "accounting.spread_line", Field.of("date", "Date", Kind.DATE), Field.of("amount", "Amount", Kind.MONEY), Field.link("entryId", "Entry", ENTRY)).asReadOnly())
                .sortedBy("nextOn").beforeSave(instalments::checkSpread).lockedWhen(PlanTypes::started)
                .action(new Action("start", "Start", SPREAD + ".post", true, r -> r.text("state").equals("DRAFT"), instalments::startSpread))
                .action(new Action("finish", "Count the rest today", SPREAD + ".post", true, r -> r.text("state").equals("RUNNING"), instalments::finishSpread));
    }

    @Bean
    RecordType closeStep() {
        return RecordType.forSetUp(CLOSE_STEP, "Month-end step", "Month-end steps", "accounting.close_step", "name",
                Field.text("name", "What has to be done").asRequired().searchable(), Field.link("assigneeId", "Who does it", Field.MEMBER).asRequired(), Field.of("dueDay", "Day of the next month by which it is done", Kind.WHOLE_NUMBER).asRequired().startingWith("5"),
                Field.of("needed", "Needed before the month can be closed", Kind.YES_NO).startingWith("true"), Field.of("about", "How to do it", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("dueDay")
                .beforeSave(d -> {
                    d.setIfEmpty("needed", false);
                    if (d.get("dueDay") instanceof Integer day && (day < 1 || day > 28)) d.problem("dueDay", "Enter a day from 1 to 28.");
                    // So a role that sees only its own records shows people their own steps.
                    if (d.get("assigneeId") != null) d.set("ownerId", d.get("assigneeId"));
                });
    }

    @Bean
    RecordType repeat(Company.Current companies) {
        return new RecordType(REPEAT, "Repeating document", "Repeating documents", "accounting.repeat", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.link("invoiceId", "Copy this invoice", INVOICE).hiddenInList(), Field.link("billId", "Or this bill", BILL).hiddenInList(),
                Field.link("entryId", "Or this journal entry", ENTRY).hiddenInList(),
                Field.choice("every", "Every", "WEEK", "Week", "MONTH", "Month", "QUARTER", "Three months", "HALF_YEAR", "Six months", "YEAR", "Year").startingWith("MONTH").asRequired(),
                Field.of("startsOn", "First time on", Kind.DATE).asRequired().hiddenInList(), Field.of("endsOn", "Not after", Kind.DATE).hiddenInList(), Field.of("nextOn", "Next", Kind.DATE).asReadOnly(), Field.of("lastOn", "Last", Kind.DATE).asReadOnly(),
                Field.of("post", "Post it at once", Kind.YES_NO),
                Field.lines("made", "Made so far", "accounting.repeat_made", Field.of("date", "Date", Kind.DATE), Field.link("invoiceId", "Invoice", INVOICE), Field.link("billId", "Bill", BILL), Field.link("entryId", "Entry", ENTRY)).asReadOnly())
                .sortedBy("nextOn")
                .beforeSave(d -> {
                    var source = source(d);
                    if (source.isEmpty()) {
                        d.problem("invoiceId", "Choose one invoice, bill or journal entry.");
                        return;
                    }
                    var start = d.date("startsOn");
                    if (start == null || d.get("every") == null) return;
                    // Otherwise it would make a document for every date that has passed.
                    boolean moved = d.before() == null || !start.equals(d.before().date("startsOn"));
                    if (moved && start.isBefore(companies.get().today())) d.problem("startsOn", "Choose today or a later day.");
                    if (d.date("endsOn") != null && d.date("endsOn").isBefore(start)) d.problem("endsOn", "This must be on or after the first time.");
                    if (Boolean.TRUE.equals(d.get("post")) && !Actor.current().can(source.get() + ".post")) d.problem("post", "You may not post these yourself.");
                    d.set("nextOn", Repeats.next(start, d.text("every"), d.date("lastOn"), d.date("endsOn")));
                });
    }

    private static Optional<String> source(Draft d) {
        var chosen = Stream.of("invoiceId", "billId", "entryId").filter(f -> d.get(f) != null).toList();
        return chosen.size() == 1 ? Optional.of(List.of(INVOICE, BILL, ENTRY).get(List.of("invoiceId", "billId", "entryId").indexOf(chosen.getFirst()))) : Optional.empty();
    }
}
