# 02 Accounting

A true double-entry ledger, with invoices, bills, payments, tax and reports.

**Used by:** accountants, owners, billing staff. **Needs:** 01.

## V1

**Ledger**
- [x] Chart of accounts with templates
- [x] Journals, manual entries, attachments and reversals
- [x] Financial years, monthly close and lock dates
- [x] Opening balances import with checks
- [x] Cost centres and other reporting labels

**Customers**
- [x] Invoices, credit notes, debit notes and receipts
- [x] Discounts, several taxes, rounding and payment terms
- [x] Part payments, advance payments, and one payment for many invoices
- [x] Customer statements and overdue ageing
- [x] Payment reminders on a schedule

**Suppliers**
- [x] Bills, supplier credits, advances and payments
- [x] Duplicate bill warning
- [x] Due list and payment run with approval

**Cash and bank**
- [x] Bank, cash and mobile wallet accounts, transfers and petty cash
- [x] Statement import, suggested matches and reconciliation

**Tax and reports**
- [x] Tax rules with dates, included or added, and tax withheld
- [x] Trial balance, general ledger, profit and loss, balance sheet, cash flow
- [x] Tax summary, with each figure opening to its source
- [x] PDF and Excel output

## Full

- [x] Several currencies, with exchange gains and losses
- [x] Budgets, limits and actual-versus-budget
- [x] Recurring invoices and entries
- [x] Income and cost spread over months
- [x] Late fees each month, and bad debts written off
- [x] Payment plans and a reserve for doubtful debts
- [x] Cheques: future-dated, bounced and cleared
- [x] Printing on cheque paper: measure the leaf of a bank once, try it on plain paper, then print
- [x] Letters of credit and bank guarantees, given and received, with the money the bank keeps and a warning 30 days before the end. When the bank pays, enter the payment to the supplier yourself
- [x] Loans with repayment schedules, borrowed or lent
- [x] Bank lines remember: a line with the same words as before offers the account and tax that people chose then, and one click confirms it
- [x] Bill reading from PDF or photo, with review: becomes a draft with the file attached; needs the company's own AI connection
- [ ] Payment gateway and mobile wallet connectors, with fee matching
- [x] Transactions between group companies and combined reports
- [x] Month-end checklist with owners and sign-off
- [x] Cash forecast from invoices, bills, orders and payroll
- [x] Read-only access for auditors
- [x] Custom report builder for statements

## Bangladesh pack

- [x] VAT and withholding rules, forms and certificates
- [x] Local chart of accounts and financial year
- [x] Amounts in words

Rates come from current official sources. Each one is stored with its first day and a note of where it was published, so a business can check and change it.

## Must always be true

- Every posted entry balances, in both document and company currency.
- A posted entry is never edited or deleted.
- Nothing posts into a locked period.
- Customer and supplier totals equal their ledger accounts.
- A payment can never settle more than is owed; the rest stays as an advance.

## Explain it

Every report figure opens to entries, then to the document, then to the person and rule that created it.

## Main records

Account, Journal, Entry, Entry line, Period, Invoice, Bill, Payment, Allocation, Tax rule, Bank statement, Reconciliation, Budget.

## How loans, spreading and late fees work

- **Loans.** One payment a month. Interest for a month is a twelfth of the yearly rate, on what is still owed, and the last payment takes the rounding. The plan shows before you start. Banks sometimes count days instead, so compare it with the bank's own plan. "Repay all of it today" counts interest by the day (365 a year).
- **Spread over months.** Starting moves the amount to "Costs paid ahead" or "Income received ahead". On the last day of each month its part moves back. The parts are equal, not counted by days.
- **Late fees** are off until a percent is set. Each month a fee becomes a debit note on what is still open, never on another fee. When fees are switched on, older months are not charged.
- **Closed months.** When a day falls in a closed month, the entry is made on the first open day.
- **Bad debts.** "Write off as bad debt" on an invoice moves what is still open to "Bad debts". VAT that was charged is not taken back. To undo it, undo the match on the invoice and reverse the entry.
- **Cheques.** Posting a cheque settles the invoice or bill at once, and the money waits on "Cheques waiting for the bank" or "Cheques given, not paid yet". The bank account moves only with "The bank paid it", never before the date on the cheque. "It bounced" opens the debt again, also after the bank had paid. Enter a fee of the bank as a cash entry. A number from your own chequebook is used once. The cash forecast counts waiting cheques on their date, and the attention list shows those whose date has come.
- **Tax returns.** A tax return form is a list of boxes: sales or purchases before tax, their tax, other boxes added together, or typed in. Accounting settings offer a simple form and the nine boxes of the UK VAT return (HMRC, VAT Notice 700/12). For another country, copy its boxes from the official form. A return works out its boxes from posted documents by their date. Filing moves the tax to "Tax to pay after returns" and freezes it; a document posted into those months later is counted in the next return. The app sends nothing to a tax office: type the figures there and note the reference. Tax by date of payment (cash accounting) is not offered, and lines without a tax are not counted.
- **Withheld tax.** A certificate collects the payments of one supplier or customer on which tax was withheld, each on one certificate only, and prints. Some countries prescribe a layout; ours is a general one. The report "Withheld tax without a certificate" shows what is missing.
