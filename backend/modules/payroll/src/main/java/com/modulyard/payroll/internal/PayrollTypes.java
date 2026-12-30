package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.hr.Hr;
import com.modulyard.platform.Approvable;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PayrollTypes {

    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field TITLE = Field.text("name", "Title").asReadOnly();
    private static final Field NOTE = Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList();
    private static final Field WHO = Field.link("employeeId", "Employee", Hr.EMPLOYEE).asRequired();
    private static final Field STARTS = Field.of("startsOn", "From", Kind.DATE).startingWith("TODAY").asRequired();
    private static final Field ENDS = Field.of("endsOn", "Until", Kind.DATE);
    private static final Field SOURCE = Field.of("source", "Where this comes from", Kind.LONG_TEXT).hiddenInList();

    @Bean
    static ModuleTables payrollTables() { return new ModuleTables("payroll", List.of("hr", "accounting")); }

    /** Every amount of one person, or of so few that it could be one person's, needs HR's permission to see salaries. */
    private static Field secret(String name, String title) { return Field.of(name, title, Kind.MONEY).sensitive(Hr.SEE_SALARY); }
    private static Field total(String name, String title) { return secret(name, title).asReadOnly().hiddenInList(); }

    @Bean
    RecordType payrollRun(Runs runs) {
        return new RecordType(RUN, "Pay run", "Pay runs", "payroll.run", "name", TITLE, Field.choice("pays", "Pays", "MONTH", "A month", "WEEK", "A week", "EXTRA", "Something extra, between two periods").startingWith("MONTH").asRequired(), Field.text("reason", "What the extra run is for").hiddenInList(), Field.of("startsOn", "First day", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("endsOn", "Last day", Kind.DATE).asReadOnly(),
                Field.of("payOn", "Pay on", Kind.DATE), Field.of("bookOn", "Date in the books", Kind.DATE).hiddenInList(), Field.of("festivalPercent", "Festival bonus, percent", Kind.DECIMAL).hiddenInList(), Field.of("corrections", "Extra run: also pay corrections of earlier runs", Kind.YES_NO).startingWith("false").hiddenInList(), Field.of("claims", "Extra run: also pay back expense claims", Kind.YES_NO).startingWith("false").hiddenInList(),
                Field.choice("state", "State", "DRAFT", "Trial", "WAITING", "Waiting for approval", "APPROVED", "Approved", "PAID", "Paid").asReadOnly(), Field.of("people", "People", Kind.WHOLE_NUMBER).asReadOnly(),
                total("earnings", "Earnings"), total("paidBack", "Expenses paid back"), total("deductions", "Deductions"), secret("net", "Net pay").asReadOnly(), total("employer", "Employer costs"), secret("cost", "Wage cost").asReadOnly(), total("tax", "Income tax"), total("overtime", "Overtime"),
                Field.of("workedAt", "Worked out at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.link("workedById", "Worked out by", Field.MEMBER).asReadOnly().hiddenInList(), Field.link("sentById", "Sent by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("asked", "Approval rules asked somebody", Kind.YES_NO).asReadOnly().hiddenInList(),
                Field.link("approvedById", "Approved by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("approvedAt", "Approved at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.link("entryId", "Journal entry", Accounting.ENTRY).asReadOnly().hiddenInList(),
                Field.of("paidOn", "Paid on", Kind.DATE).asReadOnly(), Field.link("bankAccountId", "Paid from", Accounting.ACCOUNT).asReadOnly().hiddenInList(), Field.text("payReference", "Payment reference").asReadOnly().hiddenInList(), Field.link("payEntryId", "Journal entry of the payment", Accounting.ENTRY).asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-startsOn").beforeSave(runs::check).lockedWhen(Runs::locked).beforeArchive(runs::archive);
    }

    /** Amounts are not fields at all, so no list, export, search, report or API can show one. */
    @Bean
    RecordType payrollPayslip() {
        return new RecordType(PAYSLIP, "Payslip", "Payslips", "payroll.payslip", "name", TITLE.searchable(), Field.text("number", "Number").asReadOnly().searchable(), Field.link("runId", "Pay run", RUN).asReadOnly(), WHO.asReadOnly(), Field.link("departmentId", "Department", "organisation.department").asReadOnly(),
                Field.of("startsOn", "First day", Kind.DATE).asReadOnly(), Field.of("endsOn", "Last day", Kind.DATE).asReadOnly(), Field.choice("state", "State", "DRAFT", "Trial", "APPROVED", "Approved", "PAID", "Paid").asReadOnly())
                .sortedBy("-endsOn").createdBySystem().lockedWhen(p -> Optional.of("A payslip comes from its pay run and is not changed by hand.")).beforeArchive(p -> { throw com.modulyard.platform.Problem.conflict("A payslip stays with its pay run."); });
    }

    // ---- how pay is worked out

    @Bean
    RecordType payrollStructure(SetUp setUp) {
        return RecordType.forSetUp(STRUCTURE, "Pay structure", "Pay structures", "payroll.structure", "name", NAME, Field.lines("lines", "Lines", "payroll.structure_line", Field.text("title", "On the payslip").asRequired(), Field.text("code", "Name in formulas").asRequired(),
                Field.choice("kind", "Kind", "EARNING", "Earning", "DEDUCTION", "Deduction", "EMPLOYER", "Employer cost", "STEP", "Only for other lines").startingWith("EARNING").asRequired(), Field.choice("how", "How", "FIXED", "Fixed amount", "PERCENT", "Percent of", "FORMULA", "Formula").startingWith("FIXED").asRequired(),
                Field.of("amount", "Amount or percent", Kind.DECIMAL), Field.text("base", "Percent of what"), Field.of("formula", "Formula", Kind.LONG_TEXT), Field.of("whole", "Whole amount in a part month too", Kind.YES_NO), Field.of("taxable", "Counts for income tax", Kind.YES_NO), Field.link("accountId", "Account", Accounting.ACCOUNT)), NOTE)
                .beforeSave(setUp::structure).lockedWhen(setUp::structureLocked).beforeArchive(setUp::structureGone)
                .action(new Action("copy", "Copy", STRUCTURE + ".create", false, s -> true, setUp::copy));
    }

    @Bean
    RecordType payrollUse(SetUp setUp) {
        return RecordType.forSetUp(STRUCTURE_USE, "Structure in use", "Structures in use", "payroll.structure_use", "name", TITLE, Field.link("structureId", "Pay structure", STRUCTURE).asRequired(), STARTS, ENDS, Field.link("employeeId", "Only for employee", Hr.EMPLOYEE), Field.link("departmentId", "Only for department", "organisation.department"), Field.link("branchId", "Only for branch", "organisation.branch"))
                .sortedBy("-startsOn").beforeSave(setUp::use);
    }

    @Bean
    RecordType payrollRate(SetUp setUp) {
        return RecordType.forSetUp(RATE, "Rate", "Rates", "payroll.rate", "name", NAME, Field.text("code", "Name in formulas").asRequired(), STARTS, Field.of("value", "Value", Kind.DECIMAL).asRequired(), SOURCE).sortedBy("name").beforeSave(setUp::rate).beforeArchive(setUp::rateGone);
    }

    @Bean
    RecordType payrollInputKind(SetUp setUp) {
        return RecordType.forSetUp(INPUT_KIND, "Kind of extra", "Kinds of extra", "payroll.input_kind", "name", NAME, Field.choice("what", "What it does", "EARNING", "Adds an amount", "DEDUCTION", "Takes off an amount", "QUANTITY", "A number for formulas").asRequired(), Field.text("code", "Name in formulas"),
                Field.of("taxable", "Counts for income tax", Kind.YES_NO), Field.link("accountId", "Account", Accounting.ACCOUNT), NOTE).beforeSave(setUp::kind).beforeArchive(setUp::kindGone);
    }

    @Bean
    RecordType payrollLeavingRule(Leaving leaving) {
        return RecordType.forSetUp(LEAVING_RULE, "Leaving rule", "Leaving rules", "payroll.leaving_rule", "name", NAME, Field.choice("reason", "When somebody", "RESIGNED", "Resigns", "ENDED", "Is let go", "REDUNDANT", "Is not needed any more", "HEALTH", "Cannot work for health reasons", "MISCONDUCT", "Is dismissed for misconduct", "SERIOUS", "Is dismissed for theft, fraud or violence", "RETIRED", "Retires", "DIED", "Dies").asRequired(), STARTS,
                Field.of("noticeMonth", "Days of notice, paid by the month", Kind.WHOLE_NUMBER), Field.of("noticeOther", "Days of notice, everybody else", Kind.WHOLE_NUMBER), Field.of("leastYears", "Only after this many years", Kind.DECIMAL).hiddenInList(), Field.of("halfCounts", "More than half a year counts as a year", Kind.YES_NO).hiddenInList(),
                Field.lines("bands", "Leaving pay. The last line that fits counts for all years", "payroll.leaving_band", Field.of("years", "From this many years", Kind.DECIMAL).asRequired(), Field.of("longer", "Only when it is longer", Kind.YES_NO), Field.of("days", "Days of basic pay for each year", Kind.DECIMAL).asRequired()),
                Field.link("leaveTypeId", "Unused leave that is paid out", Hr.LEAVE_TYPE).hiddenInList(), SOURCE).sortedBy("-startsOn").beforeSave(leaving::check);
    }

    @Bean
    RecordType payrollTaxGroup() { return RecordType.forSetUp(TAX_GROUP, "Tax group", "Tax groups", "payroll.tax_group", "name", NAME); }

    @Bean
    RecordType payrollTaxRule(SetUp setUp) {
        return RecordType.forSetUp(TAX_RULE, "Income tax rule", "Income tax rules", "payroll.tax_rule", "name", NAME, STARTS, ENDS, Field.of("yearMonth", "First month of the tax year, 1 to 12", Kind.WHOLE_NUMBER).startingWith("1").asRequired(),
                Field.of("exemptDivisor", "Part of pay without tax: 3 means one third", Kind.DECIMAL).hiddenInList(), Field.of("exemptMost", "But at most", Kind.MONEY).hiddenInList(), Field.lines("free", "Income without tax, by group. The first is for everybody else", "payroll.tax_free", Field.link("groupId", "Group", TAX_GROUP).asRequired(), Field.of("amount", "Without tax", Kind.MONEY).asRequired()),
                Field.of("extraFree", "Extra for parents or guardians of a disabled person", Kind.MONEY).hiddenInList(), Field.lines("bands", "Bands after that. Leave the last one empty for all the rest", "payroll.tax_band", Field.of("width", "The next", Kind.MONEY), Field.of("percent", "Percent", Kind.DECIMAL).asRequired()),
                Field.of("minimum", "Lowest tax for who has to pay", Kind.MONEY).hiddenInList(), Field.of("minimumNew", "Lowest tax for a new taxpayer", Kind.MONEY).hiddenInList(), Field.of("rebateIncome", "Rebate: at most this percent of taxable income", Kind.DECIMAL).hiddenInList(),
                Field.of("rebateInvested", "Rebate: percent of what was invested", Kind.DECIMAL).hiddenInList(), Field.of("rebateMost", "Rebate: at most", Kind.MONEY).hiddenInList(), SOURCE).sortedBy("-startsOn").beforeSave(setUp::taxRule);
    }

    // ---- one person's

    @Bean
    RecordType payrollInput(SetUp setUp) {
        return new RecordType(INPUT, "Extra pay or deduction", "Extra pay and deductions", "payroll.input", "name", TITLE.hiddenInList(), WHO, Field.link("kindId", "Kind", INPUT_KIND).asRequired(), Field.of("date", "Date. The run that holds this day uses it", Kind.DATE).startingWith("TODAY").asRequired(),
                Field.of("amount", "Amount or number", Kind.DECIMAL).asRequired().sensitive(Hr.SEE_SALARY), Field.link("runId", "Used in", RUN).asReadOnly(), NOTE).sortedBy("-date").beforeSave(setUp::input).lockedWhen(SetUp::inputLocked).beforeArchive(i -> SetUp.inputLocked(i).ifPresent(reason -> { throw com.modulyard.platform.Problem.conflict(reason); }));
    }

    @Bean
    RecordType payrollLoan(Loans loans) {
        return new RecordType(LOAN, "Loan or advance", "Loans and advances", "payroll.loan", "number", Field.text("number", "Number").asReadOnly().searchable(), WHO, Field.choice("kind", "Kind", "LOAN", "Loan", "ADVANCE", "Advance on wages").startingWith("LOAN").asRequired(),
                Field.choice("state", "State", "DRAFT", "Not paid out yet", "OPEN", "Being paid back", "CLOSED", "Paid back").asReadOnly(), secret("amount", "Amount").asRequired(), secret("instalment", "Taken each pay run").asRequired(), Field.of("startsOn", "First taken from", Kind.DATE).startingWith("TODAY").asRequired(), secret("balance", "Still owed").asReadOnly(),
                Field.of("paidOutOn", "Paid out on", Kind.DATE).asReadOnly().hiddenInList(), Field.link("entryId", "Journal entry", Accounting.ENTRY).asReadOnly().hiddenInList(), NOTE).sortedBy("-number").beforeSave(loans::check).lockedWhen(Loans::locked).beforeArchive(loans::archive);
    }

    @Bean
    RecordType payrollTaxProfile(SetUp setUp) {
        return new RecordType(TAX_PROFILE, "Tax profile", "Tax profiles", "payroll.tax_profile", "name", TITLE.hiddenInList(), WHO, STARTS, Field.link("groupId", "Tax group", TAX_GROUP).sensitive(Hr.SEE_SALARY), yes("extra", "Parent or guardian of a disabled person"), yes("newTaxpayer", "Pays tax for the first time"), yes("exempt", "Has a certificate: withhold nothing"),
                secret("invested", "Invested this tax year, for the rebate"), secret("earnedBefore", "Taxable pay this tax year before Modulyard"), secret("withheldBefore", "Tax already withheld this tax year before Modulyard"), NOTE.sensitive(Hr.SEE_SALARY)).sortedBy("-startsOn").beforeSave(setUp::taxProfile);
    }

    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO).sensitive(Hr.SEE_SALARY); }

    @Bean Approvable payrollRunApproval() { return new Approvable(RUN, "Pay runs"); }
    @Bean NumberSeries payrollSlipNumbers() { return new NumberSeries("PSL", "Payslips"); }
    @Bean NumberSeries payrollLoanNumbers() { return new NumberSeries("LOAN", "Loans and advances to employees"); }

    private static Permission secretRight(String key, String title) { return new Permission(key, title, false, Staff.SECRET); }

    /** Everything starts with the owner only, who gives it to payroll in a role of its own. Only "My payslips" is for everybody. */
    @Bean
    com.modulyard.platform.KeptPrivate payrollKeptPrivate() { return new com.modulyard.platform.KeptPrivate(java.util.Set.of("payroll.")); }

    @Bean
    ModuleManifest payrollManifest(RecordType payrollRun, RecordType payrollPayslip, RecordType payrollStructure, RecordType payrollUse, RecordType payrollRate, RecordType payrollInputKind, RecordType payrollTaxGroup, RecordType payrollTaxRule, RecordType payrollInput, RecordType payrollLoan, RecordType payrollTaxProfile, RecordType payrollLeavingRule, RecordType payrollFund, RecordType payrollFundMove) {
        var all = new ArrayList<Permission>(List.of(new Permission(Slips.SELF, "Use My payslips: see own payslips", false), secretRight(Settings.MANAGE, "Change payroll settings"), secretRight(Runs.APPROVE, "Approve pay runs that somebody else made"), secretRight(Runs.PAY, "Mark pay runs as paid, and make the bank file"),
                secretRight(Loans.PAY, "Pay out loans and provident funds, and take money back outside a pay run")));
        for (var type : List.of(payrollRun, payrollPayslip, payrollInput, payrollLoan, payrollTaxProfile, payrollStructure, payrollUse, payrollRate, payrollInputKind, payrollTaxGroup, payrollTaxRule, payrollLeavingRule, payrollFund, payrollFundMove)) type.permissions().forEach(p -> all.add(p.forStaff(Staff.SECRET)));
        return new ModuleManifest("payroll", "Payroll", List.of("hr", "accounting"), all);
    }
}
