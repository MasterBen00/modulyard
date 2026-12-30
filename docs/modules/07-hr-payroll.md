# 07 HR and payroll

The whole employee journey, from job opening to final payment. Payroll can be left out of a generated app.

**Used by:** HR, managers, every employee. **Needs:** 01.

## V1: HR

- [x] Employee profile, documents, emergency contact and bank details
- [x] Departments, positions, managers and organisation chart
- [x] Contracts, probation, transfers, promotions and full job history
- [x] Reminders for expiring documents and contracts
- [x] Shifts, rosters, weekly days off and public holidays
- [x] Attendance by web, phone, import or device connector
- [x] Corrections with approval, late, early leave and overtime
- [x] Leave types, earning rules, carry-over, half days and approval
- [x] Team calendar with conflict warning
- [x] Expense claims with receipts, limits, approval and repayment
- [x] Employee self-service
- [x] Joining and leaving checklists

## V1: Payroll

- [x] Pay structures with earnings, deductions and formulas
- [x] Monthly, weekly, daily and hourly pay
- [x] Attendance, leave, overtime and bonus as inputs
- [x] Part-month pay, arrears, loans and advances
- [x] Trial run, comparison with last month and unusual change warnings
- [x] Review, approve, lock and pay
- [x] Payslips, bank payment file and accounting entry

## Full

- [x] Hiring: openings, careers page, applications, interviews, scores and offers (details of people who were not chosen are erased after 6 months)
- [x] Goals, reviews, feedback from colleagues and improvement plans
- [x] Skills and certificates with expiry. Courses are in Learning
- [x] Shift swaps, open shifts and staffing needs
- [ ] Location or face check for attendance, only with consent and a legal review
- [x] Provident fund: both parts from the payslips, profit, payout and balance report. Gratuity: days for each year, in the leaving rules
- [x] Benefits and insurance
- [x] Final settlement: unused leave, leaving pay and notice in the last pay run, which also takes the whole loan
- [x] Discipline and grievance cases with strict access
- [x] Surveys with protected anonymity
- [x] Salary planning, pay bands and budget
- [x] Company property given to staff (in Assets)
- [x] Headcount, turnover, absence and cost reports
- [x] Letters and certificates from templates (Documents: a template for employees, filled from the person's record)

## Bangladesh pack

- [x] Leave, overtime, festival bonus and income tax rules, each with dates
- [x] Final settlement rules

Rules must be taken from current law and reviewed by a professional before real use.

## Must always be true

- Only allowed people see salaries, and each view is logged.
- An approved pay run never changes; corrections go in a later run.
- The same inputs and rule dates always give the same payslip.
- Net pay equals earnings minus deductions, and equals the bank file.
- Leave balance equals leave earned minus leave used and expired.

## Explain it

Each payslip line shows its formula, inputs, rule date and attendance days.

## Main records

Employee, Contract, Position, Shift, Attendance, Leave request, Leave ledger, Expense claim, Pay structure, Pay rule, Pay run, Payslip, Loan.

## How to use HR

**Start.** Open HR, HR settings. A company in Bangladesh can start with the working week and the leave of the Labour Act (see below). Others make a shift, a working week, a "Week in use" (for everybody, a branch, a department or one person), and their kinds of leave with rules. Then add employees. "Signs in as" links an employee to their login, and without it My HR stays closed for them.

**Who may see what.** Only the Owner role starts with the rights to see people's records, salaries, bank details and identity numbers. Make a role such as "HR" under Settings and give it what it needs. A manager needs no right: they see the attendance, leave and claims of everybody below them under My team, and never a salary. Everybody with "Use My HR" (the Staff and Manager roles have it) sees their own things.

**Private details.** Wages, bank details, identity numbers, home address and emergency contact are not fields of a record. They are encrypted in the database, so they are never in a list, search, export, print, report, history or the records API. They are opened one at a time, and each look is written down. The employee sees who looked, and nobody can change that log.

**Contracts and wages.** A contract that has begun keeps its first day and its kind of wage. For a raise, use "New terms": the old contract ends the day before and the new one follows. Position, department, branch and manager are kept in the job history; use "Transfer or promote" with the day it starts.

**Working time.** The day follows the shift, in the time zone of the branch (set it under "Branch time zones"; without one, the company's time zone counts). A night shift belongs to the day on which it starts. Late and early minutes count only after the minutes the shift allows, and overtime only from the minutes the shift says. A manager changes single days of their team in the roster.

**Corrections, leave and claims.** They are sent from My HR. The manager answers, or anybody above that manager, or somebody with the right "Answer … for any manager". Approval rules of the company (Organisation, Approval rules) can ask for more people, for example for large claims. Nobody approves their own request, except somebody with nobody above them when HR settings allow it. Leave cannot be changed after it was asked for: take it back and ask again.

**Leave.** Every day earned, used or expired is a line in the leave ledger, and the balance is their sum. Lines are never changed; a mistake gets an opposite line. A rule has a first day, so a new rule does not change the past. Days are earned at the start of the leave year, each month, or from days worked. Leave is counted again when a holiday, roster or working week changes.

**Claims.** A kind of expense can have a limit for each expense, a limit for each month, and an amount from which a receipt is needed. "Mark as paid back" writes down the day and the way. It sends no money.

With Accounting set up, an approved claim is in the books at once: a cost, and a debt to the person on the account "Expenses to pay back to employees". Paying it back clears the debt, whether that is from the bank, in cash or with the wages. Give each kind of expense its account; without one it is "Expenses paid back to employees". An expense can be for a project, and then counts as a cost of that project. Other expenses go to the label with the name of the person's department, when there is one. People can only choose projects that they may see. Claims approved before Accounting was set up go into the books when they are paid back.

**Joining and leaving.** Make a list for each under "Joining and leaving lists". The joining list starts by itself for somebody who joins today or later. "Leaves the company" ends the contract, takes back later leave and starts the leaving list. "End their sign-in after the last day" also closes their way into the app: the last day is still a working day, and the next morning they cannot open the company any more. What they made stays. HR never shuts out an owner of the company. That owner is told instead.

## How to use payroll

**Start.** Set up accounting and HR first: each person needs a contract with its wage. Open Payroll, Payroll settings, and make the first pay structure. In Bangladesh it comes with the rules listed below; elsewhere it is one line that pays the wage of the contract. Then set "Attendance counts from". Until that day everybody counts as having worked as planned.

**Who may do what.** Only the Owner role starts with the rights of payroll. Amounts of one person need "See salaries" of HR, and the bank file also needs the right to see bank details. Approving and paying are rights of their own. Everybody with "Use My payslips" sees their own approved payslips, once HR has linked their login to their employee card.

**Pay structures.** A structure is a list of lines: earnings, deductions, employer costs, and steps that only other lines use. A line is a fixed amount, a percent of something, or a formula. Fixed amounts follow the days in a part month, unless you say otherwise. The editor shows what each line comes to for figures you type. Formulas know `+ - * /`, brackets, comparisons, `and`, `or`, `not`, `min`, `max`, `round` and `if`. They can use the contract and attendance, your own rates, numbers entered for a person, and other lines. An unknown name or lines that need each other are refused when you save. Dividing by zero stops the run for that person and says where.

**Dates.** A structure pays somebody once it is put in use from a day, for everybody, a branch, a department or one person; the closest one wins. Rates and tax rules have a first day too. After an approved run used a structure, it stays as it is: copy it, change the copy, and put that in use from a later day.

**Extras, loans and tax profiles.** "Extra pay and deductions" holds a bonus, a deduction or a number (such as pieces made) for one person on a day; the next run uses it once. A loan or advance is paid out first, and then each run takes its instalment. It never takes more than what is owed, or more than the limits in the settings leave the person. A tax profile says which tax group somebody is in, what they invested, and what they earned this tax year before Modulyard. Without that last figure, somebody who starts in the middle of a tax year has too little tax withheld; the run warns about it.

**A pay run.** Make one for a month or a week, and press "Work out". That makes trial payslips; nobody is told and nothing is paid, so repeat it as often as you like. Look at the warnings and at "Show amounts", which compares each person and each line with the run before. Red warnings, such as no wage or net pay below zero, must be put right, or leave that person out and say whether the next run pays it. Then send it for approval. Whoever made the run does not approve it, unless nobody else has that right. The approval rules of the company (Organisation, Approval rules) can name others.

**After approval** the run, its payslips and what it used never change; the database refuses it, also for the app itself. The entry goes into the books and people get their payslips. Download the bank file, pay at your bank, and press "Mark as paid", which clears what was owed. The app sends no money. People without bank details are in the file as "Cash", so its sum is always the net pay.

**Payment review.** Open an approved or paid run to compare its approved net pay with the net paid in the books and wages still owed. A returned transfer reduces the net paid until a retry is recorded. The review follows your journal entries, so compare it with your bank statement when closing the run. Use the journal links on the run and on returned transfers to check individual entries. The review requires access to the run and all payslips and salaries. Downloading the full bank file also requires access to all employees' bank details. A bank file downloaded from a paid run still lists the approved amounts. Use the returned transfer workflow to record a retry after your bank pays it.

**Corrections.** Change the contract, attendance or leave. The next run works out the last months again (3, unless you change it) and pays or takes the difference, on lines that say for which run. When it cannot wait, make an extra run and tick corrections.

**An extra run.** For money between two periods, such as an Eid bonus or something that was forgotten, make a pay run of the kind "Something extra", choose the day and say what it is for. It pays the extra pay and deductions up to that day, and when you ask for it a festival bonus, corrections of earlier runs or expense claims. It pays no wage and takes no loan instalment. Income tax is what this pay adds to the tax of the year, so the usual months go on as before.

**Two festival bonuses a year.** The settings say how many a person gets in a calendar year (2 with the Bangladesh start). A run that gives more, or a second one within a month, shows a warning.

**Part months.** A monthly or weekly wage is paid by calendar days: 10 of 30 days is a third. A raise in the middle gives two parts, each with its own days and rules.

**The books.** One entry for each run: wage costs, what is owed to people, tax, loans and employer costs. It has totals only and no names. Costs go to the cost centre with the same name as the department. A department with fewer people than the settings say is put together with others, as one person's cost is one person's pay.

### What a payslip keeps, and why

HR stores wages encrypted. A payslip holds the same secret and more, so its whole content (wage, lines, attendance, tax, rates and their sources) is one frozen, encrypted document. The key comes from the secret key of the app, and the document is tied to its company, run and employee, so it cannot be moved to somebody else. Amounts are not fields of the payslip, so they cannot get into lists, search, exports, history, notifications, the records API or the reports builder. What follows from that:

- Opening a payslip, showing the amounts of a run, the bank file and reports by person are each written down. The person sees who looked under My payslips, and nobody can change that log.
- The totals of a run are plain, so that lists and figures work, and need "See salaries". With one person in a run, the total is their pay.
- Amounts of loans, extras and tax profiles are plain in the database, so that they can be imported. They are hidden from everybody without "See salaries".
- **Keep the secret key of the app safe.** Without it no payslip can ever be opened again.

## Attendance from a device

A clock or any script can send arrivals with an API key whose role has "Send arrivals and leavings from a device":

```
POST /api/m/hr/punches
Authorization: Bearer <your API key>
Content-Type: application/json

{ "device": "Front door", "punches": [ { "id": "88121", "person": "EMP-2026-0004", "at": "2026-12-24T08:58:00+06:00", "direction": "IN" } ] }
```

`person` is the staff number and `at` is best sent with its offset; without one it is read in the time zone of the person's branch. `direction` is `IN` or `OUT`; leave it out if the device does not know. The answer has a result for each line: `saved`, `known` (sent before), `ignored` or `refused` with the problem. Sending the same line again changes nothing, so a device may repeat after a lost connection. Files are imported under Attendance, Import.

## For payroll

`com.modulyard.hr.WorkRecords` gives, for a person and a period, contracts, days and hours, leave, holidays and claims to repay. Its Javadoc says what each figure means. The events `ClaimApproved` and `ClaimRepaid` tell other modules about claims.

## Other countries

HR settings offers a working week and the least yearly leave of the law: 5.6 weeks in the United Kingdom (at most 28 days), 4 weeks in the European Union, and one day for every 20 days worked in India. In the United States no law of the whole country gives paid leave, so only the week is made. They were read on 30 December 2026 and **no lawyer has checked them**.

In India only people who worked 180 days in the calendar year have a right to it. The app does not check that limit.

Income tax and social insurance on wages are not included for these countries. Add your own lines and rates in the pay structure, or keep payroll with your accountant.

## Bangladesh starting settings

Read on 24 December 2026. **A professional must review these before real use.** They are offered from 10 April 2026, the day of the last amendment read.

Sources: [Labour Act 2006, chapter 9, as amended](https://bdlaws.minlaw.gov.bd/act-952/act-chapter-print-1039.html), [the whole Act](http://bdlaws.minlaw.gov.bd/act-details-952.html), [Labour (Amendment) Act 2026](https://bdlaws.minlaw.gov.bd/act-print-1672.html).

| Section | What it says | What is made |
|---|---|---|
| 100, 101 | 8 hours a day, 1 hour break when work is longer than 6 hours | A shift of 9 hours with a break of 60 minutes |
| 103 | One day off a week in a factory or industry, one and a half in a shop or office | The working week, on the days you choose |
| 115 | Casual leave: 10 days in a calendar year, paid, not carried over | Casual leave with its rule |
| 116 | Sick leave: 14 days in a calendar year, paid, with a medical certificate, not carried over | Sick leave with its rule |
| 117 | Annual leave after one year: 1 day for every 18 worked in the 12 months before, up to a balance of 40 (factory) or 60 (shop, office) | Annual leave with its rule |
| Amendment 2026, 16 | Maternity leave: 60 days before and 60 days after the birth | The kind of leave only |

For you to fill in, because the law leaves it open or we did not confirm it: when work starts, the weekdays off, the dates of the 13 paid festival days (section 118), who has a right to maternity leave, and the special numbers for tea gardens, newspapers and road transport. Ask the professional also whether paid leave and holidays count as "days worked" in section 117; here only days with attendance count. The limits of sections 102 and 108 (48 hours a week, 60 with overtime) are not checked by the app.

## Bangladesh pay rules

Read on 24 December 2026. **A professional must review these before real use.** Each rate says in the app where it comes from. Labour rules are offered from 10 April 2026 and the tax rule from 1 July 2026 to 30 June 2027; a run after that warns that no tax is withheld until you add the rule of the next year.

Official sources: Labour Act 2006, chapters [2](https://bdlaws.minlaw.gov.bd/act-952/act-chapter-print-1032.html), [9](https://bdlaws.minlaw.gov.bd/act-952/act-chapter-print-1039.html) and [10](https://bdlaws.minlaw.gov.bd/act-952/act-chapter-print-1040.html); [Labour (Amendment) Act 2026](https://bdlaws.minlaw.gov.bd/act-print-1672.html); [Income Tax Act 2023](https://nbr.gov.bd/uploads/acts/Income_tax_act_2023.pdf); [Finance Act 2026](https://bdlaws.minlaw.gov.bd/act-print-1725.html).

Not official: the Labour Rules 2015 were only found as a scan on archive.org, and the tax slabs in the [PwC Worldwide Tax Summaries](https://taxsummaries.pwc.com/bangladesh/individual/taxes-on-personal-income) (reviewed 16 December 2026), because the schedule of the Finance Act could not be read.

| Rule | What it says | Official? |
|---|---|---|
| Act, 108 | Overtime at twice the ordinary rate of basic pay and dearness allowance | Yes |
| Act, 123 | Wages within 7 working days after the period. The setting counts calendar days, which is stricter | Yes |
| Act, 125 | Which deductions are allowed; for absence never more than the wages of that time | Yes |
| Rules, 102 | The hourly rate: a month is 208 hours, a week 48, a day 8 | No, check it |
| Rules, 111 | Festival bonus after one year of service, at most one month of basic pay. You enter the percent in the run; the app counts how many a person had in the calendar year and warns above two | No, check it |
| Rules, 115 | Absence: one thirtieth of the monthly basic pay for each day | No, check it |
| Rules, 117 | An instalment of an advance is at most a third of the wages. The rest of this rule (at most two months of wages, paid back in a year) is not checked | No, check it |
| Income tax, part without tax | A third of the pay, at most 500,000 | Yes |
| Income tax, first part at 0% | 400,000; women and people of 65 or older 450,000; people with a disability and third gender 525,000; 50,000 more for the parent of a child with a disability | PwC |
| Income tax, the same for war-wounded freedom fighters | 550,000 | Not confirmed |
| Income tax, then | 10% of 300,000, 15% of 400,000, 20% of 500,000, 25% of 2,000,000, 30% of the rest | PwC |
| Lowest tax | 5,000, or 1,000 for a new taxpayer | PwC |
| Rebate | The lowest of 3% of the taxable income, 10% of what was invested, and 750,000 | PwC |
| Tax Act, 86 | Tax is withheld at the average rate for the expected pay of the year, and put right within the year | Yes |

**For you to fill in,** because the law leaves it open: how much of the wage is basic pay, house rent and medical.

**No rule was found for** how a part month is divided (calendar days are used) and what unpaid leave takes (the whole wage of those days). Ask the professional about both.

**Not built in:** the surcharge on wealth, the flat rate for foreigners who do not live in Bangladesh, minimum wages of a trade, and fines.

**Leaving,** read on 24 December 2026 in the Labour Act 2006, sections [11](https://bdlaws.minlaw.gov.bd/act-952/section-29079.html), [20](https://bdlaws.minlaw.gov.bd/act-952/section-30090.html), [22](https://bdlaws.minlaw.gov.bd/act-952/section-30092.html), [23](https://bdlaws.minlaw.gov.bd/act-952/section-30093.html), [26](https://bdlaws.minlaw.gov.bd/act-952/section-29913.html), [27](https://bdlaws.minlaw.gov.bd/act-952/section-29914.html) and [28](https://bdlaws.minlaw.gov.bd/act-952/section-29915.html), and section 19 in chapter 2. The rules are under "Leaving rules". Ask the professional about: a day as one thirtieth of a month, the income tax on leaving pay (the app counts it as taxable), what a company with gratuity owes, 45 days after a death at work, and temporary workers.

**Provident fund.** Add two lines to the pay structure, one deduction and one employer cost, both with the fund's own account. Then add the fund and name those two lines. The report "Provident fund" shows what each person has. Profit is entered for each person, and is booked as a cost of the company. The percents, who may join and when the company's part belongs to the employee are the rules of your fund: nothing is preset.

**Skills.** Give each skill a name and how many months its proof holds. A position lists the skills it needs, with a level from 1 to 5. The report "Skills that are missing" shows who does not have them, has too low a level, or whose proof ran out. HR and the person are reminded once before the last day. When a skill is checked again, change "Checked on" and the last day moves along.

## Benefits

A benefit has a provider, a policy and what it costs in a month. People see their own under My HR. Without "Take it from pay" the amounts are for planning only. With a first day there, each pay run takes the person's part from the wage and books yours as a cost, both by the days the benefit holds, to the account "Benefits to pay to their providers". Pay the provider from that account. The person's part does not lower taxable pay; ask your accountant if it should.

## Headcount and returned payroll transfers

Create a **Headcount plan** for a position and department. It counts active and joining employees and unfilled places committed to open or approved requisitions across branches. A second person approves a requisition before it can open. Closing or withdrawing a requisition releases its remaining places.

For a paid run, payroll staff with access to salaries can record a returned transfer using the bank's date and reference. The app restores the amount to wages payable. Once a retry payment is confirmed, record its date, account and reference to clear the payable. The pay run and original payslip figures stay frozen.

The Bangladesh integration fixture in `PeopleOperationsTest` uses an October 2026 monthly run and a 30,000 wage for the employee whose payment is returned. It verifies the payable before and after the retry, unchanged approved slip figures, replay of the same bank references, and an adjustment in the November run after a backdated raise. Run it from `backend` with Docker running.

```powershell
.\mvnw.cmd -B -q -pl app -am '-Dtest=PeopleOperationsTest,PayrollTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```
