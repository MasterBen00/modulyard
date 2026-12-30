# Money and control

[Accounting](#accounting) · [Reports](#reports) · [Risk and compliance](#risk-and-compliance)

## Accounting

You do not need to know bookkeeping for daily work. When you post an invoice, a bill or a payment, the app writes the entries.

**The first time**

1. **Accounting settings**, choose a chart of accounts, **Set up accounting**.
2. **Opening balances**, also there: what you had and owed on the day you start. Take the numbers from your old software or ask your accountant.
3. **Tax groups** under Items and prices: your tax rates.

**Every day**

| When | Do this |
|---|---|
| you bill a customer without an order | **Invoices**, add one, **Post** |
| a customer pays | open the invoice, **Receive payment**, **Post** |
| a bill arrives by paper or PDF | **Read a bill** takes the text from it. Check it, then **Make a draft bill** |
| you pay a supplier | open the bill, **Pay this bill**, **Post** |
| you pay something small in cash | **Cash entries** |
| you move money between your accounts | **Transfers** |
| an invoice was wrong | open it, **Start a credit note** |

![Invoices, with what is still open](images/invoices.webp)

**Every week.** Download the statement from your bank as a file. Open **Bank matching**, choose **Import a statement**, and click the match for each line. At many European banks, the lines can [come in by themselves](../modules/02-accounting.md).

**Every month**

1. Match the bank.
2. Look at who has not paid yet, in the reports.
3. Read Profit and loss and the Balance sheet.
4. **Close months**, so nobody changes a finished month by accident.
5. **Tax returns**, if you have to file one.

**Have your accountant check your accounts and tax rates at the start.** It is much easier than correcting a year.

### Get paid online

Customers then pay invoices, orders, bookings and subscriptions by themselves, and the books are kept for you.

**With Stripe**

1. Make an account at [stripe.com](https://stripe.com). Stay in test mode for now.
2. At Stripe, open **Developers**, **API keys** and copy the secret key. It starts with `sk_test_`.
3. In Modulyard, open **Settings**, **Connections**, choose **Stripe** and enter the key. Copy the address for messages that appears.
4. At Stripe, open **Developers**, **Webhooks**, add an endpoint with that address, and choose the events `checkout.session.completed`, `checkout.session.async_payment_succeeded`, `checkout.session.async_payment_failed`, `checkout.session.expired`, `payout.paid`, `charge.refunded` and `charge.dispute.created`. Copy the signing secret, which starts with `whsec_`, into the connection.
5. Send yourself an invoice and pay it with the test card `4242 4242 4242 4242`, any later date and any three digits.
6. When all is well, do the same with the live key and tick **These are live keys**. Pay one small real invoice and give it back.

**With SSLCommerz, in Bangladesh.** Make a sandbox store at [developer.sslcommerz.com](https://developer.sslcommerz.com). Enter its store ID and password as a connection. In their panel, enter the address for messages as the IPN address. For real payments use your live store ID and password, and tick **These are live keys**.

Under **Accounting settings**, choose the bank account your payouts arrive in. [What is booked, and what to do when something does not fit](../modules/02-accounting.md#getting-paid-online).

## Reports

- **Dashboards:** the most important numbers on one page. Make your own with **New dashboard**.
- **All reports:** profit and loss, sales, stock value and many more. Click any number to open what is behind it.
- **Build a report:** choose what it is about and how to group it. No formulas needed.
- **Figures and goals:** set a target and see how far you are.
- **Reports by email:** get a report every day, week or month.

You see only numbers your role may see.

![The profit and loss report](images/profit-loss.webp)

## Risk and compliance

For safety, rules and audits.

- **Licences and insurance:** the app warns you before one ends. Choose **Renew** when you have the new one.
- **Inspections:** go through a checklist on the phone, also without internet. **Plan an action** for what is not good.
- **Incidents:** write down what happened and what you do about it.
- **Risks** and the **Risk map:** what could go wrong, how likely, and how bad.
- **Duties:** what you must do again and again, such as a fire drill.
- **Audits:** work through the questions and end with a report.

Next: [Work together](9-work-together.md) · [All guides](README.md)
