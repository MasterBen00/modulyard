# 14 Subscriptions

Repeat billing for plans, memberships, services and usage.

**Used by:** billing, sales, customers. **Needs:** 01, 02.

This follows ideas already proven in Ledgerline, our existing billing project. Its design can be reused; its code is written for a different platform.

## V1

- [x] Plans with weekly, monthly, yearly or custom periods
- [x] Fixed, per person, tiered and usage prices
- [x] Price versions, so existing customers can keep an old price
- [x] Trials, set-up fees, coupons and add-ons
- [x] Start, pause, resume, cancel now or cancel at period end
- [x] Upgrade and downgrade with part-period amounts
- [x] Preview of the next invoice
- [x] Automatic invoices and renewal notices
- [x] Usage reports that ignore repeated events
- [x] Failed payment retries and reminders
- [x] Customer self-service page
- [x] Test clock to move time forward
- [x] Reports: recurring income, new, growth, reduction, lost and customer groups

## Full

- [x] Contracts with minimum use, yearly increase and renewal terms
- [x] Prepaid credits with expiry and order of use
- [x] Plan features and limits checked through an API
- [x] Card saved at the payment service, and taken for each invoice. Stripe is included; the card number never comes here
- [x] Income recognised over the service period, with one entry after each month
- [x] Parent accounts paying for child accounts: invoices, collected payments and mails go to whoever pays. Choose it before the start
- [x] Partner and reseller plans
- [x] Usage limits, alerts and spending caps: a mail at 80% and at the limit, and other systems can ask whether it is reached. Usage that still comes in after that is charged
- [x] Cancellation reasons, with easy cancellation
- [x] Offers to somebody who wants to cancel
- [x] Bulk price change with preview and notice
- [x] Membership cards with a code, on paper or on the phone of the member; doors that say which plans may come in, when and how often
- [x] Physical item subscriptions with delivery schedule
- [x] Forecast of income and lost customers

## How boxes work

For goods that go out again and again, such as coffee each month. Open a plan, say **how often** goods are sent and **what is in each box**. One customer can have other goods: enter them on their subscription. With a price for each person, everybody gets the goods once.

- Each morning the app makes the boxes ready whose day has come, or some days before when the plan says so. With the stock module each box is a delivery that reserves the goods; sending it there marks the box as sent. Without it, press "It is sent".
- The customer gets a mail when a box is sent. On their own page they can skip the next box, choose another day (later boxes move along) or give another address. The setting that lets customers change their plan covers this too.
- A box waits during a free trial, a pause and while a payment is late. After a wait of more than a week the days are counted anew, so two boxes do not come shortly after each other.
- The report **Goods for boxes** says what to buy or make for the coming weeks.

Good to know: the price of the plan pays for the goods, and a skipped box does not make it cheaper. Boxes have no invoice and no delivery price of their own. Goods that come back are a normal customer return in the stock module.

## How partners work

Make a **partner agreement** for a contact, then choose that partner on a subscription before it starts.

- **A reseller** sells your plans itself. It pays for its customers, so all invoices and mails go to the reseller, and every price is lower by the agreed percent. The invoice line says so. Set-up fees stay the same.
- **A partner on commission** brings customers, who pay you as always. The report **Partner commission** says what the partner gets from bills that are paid, and what was given back counts against it.

An agreement can be for some plans only, and commission for the first months of a customer only. After the first bill it cannot change: end it and make a new one. A new percent counts from the next period of each customer. In the portal a partner sees its customers and what it earned with them this year.

**Paying the commission.** Add a **Commission payout**: choose the partner and a day. It takes the commission of every bill that was paid until that day and is in no payout yet, and makes a draft bill from the partner. Post and pay that bill as any other. Commission is never in two payouts, and what you gave back to a customer later is taken off the next one. For a wrong payout, archive its bill first and then the payout; the commission is open again. The partner sees the payouts in the portal under **Your commission**.

## How features and limits work

Write on a plan or add-on **what it gives**, such as `projects` at most 3, or `support` without a limit. Your own app asks before it lets a customer do something:

```
GET /api/m/subscriptions/features?subscription=SUB-2026-0001
Authorization: Bearer <a key for the API that may see subscriptions>
```

The answer adds the plan and its add-ons together. Something that is also sent as usage, such as `gb`, comes with what was used in this period and what is left. A subscription that is paused or ended gives nothing. Customers who used 80% or more stand on the morning list.

## Must always be true

- One period is billed once, even if a job runs twice.
- A repeated usage event counts once.
- A price change affects only customers chosen for it.
- Moving monthly dates handles short months the same way every time.
- Income movement totals explain the full change between two months.

## Explain it

Each invoice line shows dates, price version, usage and the part-period calculation.

## Main records

Plan, Price version, Subscription, Subscription item, Usage event, Credit balance, Renewal, Retry schedule, Entitlement.

## How V1 works

**Plans and prices.** A plan has a period: any number of days, weeks, months or years. Its price has versions, and a version that a customer has can no longer be changed. A new version is for new customers. To move others, open the version, choose the customers and see the old and new amount of each. They pay it from their next period and get an email. Fixed parts and people are paid ahead, usage is paid afterwards. An add-on needs the same period as its plan.

**Periods.** Every period is counted from the first day, never from the one before. So 31 January is followed by 28 February and then 31 March. After a pause, or a change to a plan with another period, counting starts again on that day.

**One bill for each period.** The database accepts one bill for each subscription and period. It does not matter if the daily job runs twice, or twice at the same moment. After days without the app, each missed period gets its own invoice, dated on the day it is made. A bill is a normal posted invoice in Accounting, so tax, receipts and statements work as always. A bill of zero makes no invoice.

**Changes to the day.** The day of the change counts as not used yet. The customer gets back the unused share of what was really billed, and pays the new plan for the same days. If more goes back than is paid, a credit note is made, and the next invoice uses it. The preview and the real invoice are made by the same code. If the amount is no longer the one that was shown, nothing changes and the new amount is shown first.

**Coupons, trials and set-up fees.** A coupon in percent counts for the plan and its add-ons, one with an amount only for the plan. Usage and set-up fees get no coupon. Usage in a free trial is free. The set-up fee is on the first paid bill.

**Late payments.** With a payment service under Connections, an account in the settings and the customer's reference on the subscription, the app collects each invoice and tries again on the days you choose. Without them the customer gets reminders on those days. After the last day the subscription is paused, ended or left alone, as you choose. Nobody is stopped without a try or reminder first. While the payment service has not answered, nothing is collected again, so nobody pays twice.

Use **Billing exceptions** to review charges awaiting a result. When Connections confirms a charge, the receipt appears under the customer's accounting records and the invoice balance updates. If Connections delivers the same final result again, the attempt keeps its recorded outcome and the original receipt. Investigate any discrepancy between that receipt and the provider's statement before requesting another charge.

**The customer's page.** Every email has a private link that works for 400 days. The customer sees the plan, next invoice and invoices, and can change to plans that are marked for customers, pause and cancel. Cancelling is always possible, takes one step and counts from the end of the period. "Stop all links" makes every older link useless.

**Test clock.** Only a subscription marked as a test has a clock of its own. Moving it shows the bills until that day. They are kept beside the subscription and never become invoices, and a test sends no emails, collects nothing and is in no report. This way time can only be moved where no real customer or book is touched. The mark cannot be changed after the start.

**Recurring income.** This is the price of one month before tax, without usage, set-up fees, trials and coupons that end. Every change is written down on its day as new, growth, reduction, lost or returned, so the start of a month plus its changes is always its end. A pause counts as lost. Somebody with two subscriptions is new once, and lost when both are gone.

**Paying.** On their own page customers open each invoice, pay what is open, and can let you take the next ones by themselves. The card is saved at the payment service. When a card is refused the usual reminders start. If the service did not answer, the same payment is asked again the next morning, and it is never taken twice.

**Coupon later.** A coupon can be added to a running subscription, and counts from the next invoice.

**Made again.** When an invoice was fully credited in Accounting, **Make it again** on the bill writes a new one with today's price and customer.

**Limits.** At most 500 customers are moved to a price at once. A credit with several tax rates is refused if only its taxed part goes below zero. SSLCommerz cannot save a card, so its customers pay each invoice themselves. See [getting paid online](02-accounting.md#getting-paid-online) for what was tested.

## Reporting usage

1. Make a role with only the permission "Send usage, for other systems", and an API key with that role.
2. Send what was used, at most 1000 events at once, to `/api/m/subscriptions/usage` with the header `Authorization: Bearer <key>`:

```
{"events": [{"id": "event-1", "subscription": "SUB-2026-0004", "unit": "GB", "quantity": 12.5, "at": "2026-12-24T10:00:00Z"}]}
```

The `id` makes it harmless to send an event twice: it counts once, and the answer says how many were counted and how many were repeated. Without `at` it is now.

**An offer to stay.** Subscription settings can name a coupon for somebody who wants to cancel. The customer sees it next to the button that cancels, never instead of it: cancelling stays one step, as the law asks for in many countries. Each subscription gets the offer once, and only while no other coupon runs.
