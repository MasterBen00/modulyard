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

In **Bank matching**, select the account and choose **Import a statement**. Review the file's transaction count, dates, money in and money out before confirming. The preview leaves the queue untouched. The totals describe the file in the selected account's currency, and confirmation skips transactions already imported for that account. Use the resulting queue to match each new line to a posted entry or record it in the appropriate account.

These files work: **CAMT.053**, 052 and 054 (XML), **MT940**, **OFX** and QFX, and tables as CSV or Excel. Waiting payments that the bank has not booked are left out. A file must hold one account.

**Lines that come in by themselves.** With a connected bank, **Bank matching** shows **Choose the bank account**:

1. Make an account at Enable Banking, which reaches most banks in Europe. Register an application there and give it the web address that Modulyard shows under **Settings**, **Connections**. For your own accounts you add them to the application at Enable Banking.
2. Add **Enable Banking** under **Connections** with the application ID, its private key, the name of your bank and its country. Choose **Sign in** and say yes on the page of your bank.
3. In **Bank matching**, choose the account at the bank and the first day to bring in. Take the day after your last imported statement, so nothing comes twice.

New lines come each morning, or at once with **Read now**. They wait to be matched like lines from a file. Modulyard can only read: it cannot pay from your account. The bank asks you to say yes again after some months, usually three to six. Until then you see the reason in **Bank matching**, and importing a file still works.

In **Close months**, choose **Close** to review all drafts and unmatched bank lines dated through the closing date. The review also lists the required steps still open for the selected month. Clear drafts and complete those steps before confirming. Review unmatched bank lines in **Bank matching**. They stay on the review even when closing is otherwise allowed.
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
- [x] Customers pay online by card, or with a mobile wallet in Bangladesh. The payment, the fee, the payout to your bank and money given back are booked. Stripe and SSLCommerz are included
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

## Other countries

India, the United Kingdom, the United States and the 27 countries of the European Union have a start of their own: names of accounts, tax rates and tax to withhold. Your country is offered first in Accounting settings, and the others are under **Another country**.

| Where | What it makes | Read from |
|---|---|---|
| India | GST 5%, 18% and 40%, inside a state and to another one; TDS for contracts, services, commission and rent | PwC Worldwide Tax Summaries |
| United Kingdom | VAT 20%, 5% and zero; the Construction Industry Scheme at 20% and 30% | GOV.UK |
| United States | Backup withholding of 24%. No sales tax rates: each state and town has its own, so add yours | IRS |
| European Union | The standard and lower VAT rates of your country | Your Europe, of the European Union |

**No accountant has checked these.** They were read on 30 December 2026. Not included: tax returns, e-invoices sent to a government, GST or VAT numbers checked with the office, and special schemes.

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
- **Spread over months.** Starting moves the amount to "Costs paid ahead" or "Income received ahead". On the last day of each month its part moves back. The parts are equal, or follow the days in each month from the first day on, when you tick that.
- **Late fees** are off until a percent is set. Each month a fee becomes a debit note on what is still open, never on another fee. When fees are switched on, older months are not charged.
- **Closed months.** When a day falls in a closed month, the entry is made on the first open day.
- **Bad debts.** "Write off as bad debt" on an invoice moves what is still open to "Bad debts". VAT that was charged is not taken back. To undo it, undo the match on the invoice and reverse the entry.
- **Cheques.** Posting a cheque settles the invoice or bill at once, and the money waits on "Cheques waiting for the bank" or "Cheques given, not paid yet". The bank account moves only with "The bank paid it", never before the date on the cheque. "It bounced" opens the debt again, also after the bank had paid. Enter a fee of the bank as a cash entry. A number from your own chequebook is used once. The cash forecast counts waiting cheques on their date, and the attention list shows those whose date has come.
- **Tax returns.** A tax return form is a list of boxes: sales or purchases before tax, their tax, other boxes added together, or typed in. Accounting settings offer a simple form and the nine boxes of the UK VAT return (HMRC, VAT Notice 700/12). For another country, copy its boxes from the official form. A return works out its boxes from posted documents by their date. Filing moves the tax to "Tax to pay after returns" and freezes it; a document posted into those months later is counted in the next return. The app sends nothing to a tax office: type the figures there and note the reference. Lines without a tax are not counted.
- **Tax when it is paid** (cash accounting). Tick it in Accounting settings, if your tax office allows it. A return then counts an invoice or bill when it is paid, and a part of it when a part is paid. When a payment comes back, the next return takes its tax off again. A sale in cash counts at once. Money paid ahead counts once it is matched to an invoice. What waits stays on the tax accounts. A bad debt costs you only the price, as its tax was never due. Returns that were filed before the change stay as they are, so no document is counted twice; when you change back, the next return takes everything that was still waiting. Documents from before your first return in Modulyard are not counted: add them in a typed box.
- **Withheld tax.** A certificate collects the payments of one supplier or customer on which tax was withheld, each on one certificate only, and prints. Some countries prescribe a layout; ours is a general one. The report "Withheld tax without a certificate" shows what is missing.

## Getting paid online

Connect a payment service under Settings, Connections. From then on these pages have a button to pay: an invoice opened from an email or the customer portal, an order in the store, a subscription and a booking. The customer pays on the page of the service, so no card number ever comes here.

**What is booked.** A payment is a receipt from the customer. It does not go to your bank account yet, but to **1040 Online payments on their way**. When the service pays out, one entry moves the money to your bank, puts the fees on **6900 Bank charges** and empties the account in between. What stays on it is money that has not arrived.

**Nobody is trusted without asking.** A message from the service, or a customer who comes back, only makes the app ask the service what happened. When no message comes, it asks by itself after 5 and 20 minutes, 1 and 6 hours, and every morning for a month.

**When something does not fit**, the payment waits under **Needs a look** and somebody is told: another amount or currency than asked, an invoice that was paid in the meantime, or a customer who asks their bank for the money back. The money is never lost: it is kept as paid ahead.

**Giving back.** Add one under **Money given back online**, choose the payment and press **Give the money back**. Or cancel the order in the store, or refund the booking. The service sends the money to the same card or wallet, and the refund is booked once the service agrees.

| | Stripe | SSLCommerz |
|---|---|---|
| Where | Most countries | Bangladesh |
| Pays with | Cards, and what you switch on at Stripe | Cards, bKash, Nagad, Rocket, bank accounts |
| Save a card for later | Yes | No |
| Payouts and fees booked by themselves | Yes | No. Enter them from your bank statement: bank and bank charges against account 1040 |
| Unanswered refund | Tried again, and done once | Stopped. Look in their panel first |

**Given back at Stripe instead?** The payment then waits under **Needs a look**, so you can book it here too. It is better to give money back here, then both sides agree by themselves.

**What was tried.** Stripe was tried with a real test space: a paid invoice, a refused card, a customer who turns back or closes the page, one who pays in another currency, a store order, a saved card for a subscription, and money given back in part and in full. SSLCommerz was tried with its sandbox and a card: a paid invoice with its fee, a failed and a risky payment, a customer who cancels, turns back or closes the page, a message from them, a store order, and money given back in part and in full. Payouts, fees and disputes of Stripe, and bKash, Nagad and Rocket, were not tried. No real money was moved. Try your own test keys and one small real payment before you open.

**Limits.** One payment service at a time. Payments are in the currency of the company.
