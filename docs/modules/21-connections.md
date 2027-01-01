# 21 Connections

One safe place for every link to an outside service.

**Used by:** administrators, developers. **Needs:** 00.

## What is ready, and what you bring

Modulyard is free and has no service of its own behind it. Money, parcels, text messages and maps go through companies you choose. **You need your own account there, and you agree on the price with them.** Nothing is sent through us.

| For | Built in | Anything else |
|---|---|---|
| Card and wallet payments | Stripe, SSLCommerz | your own connector |
| Text messages | Twilio, or any service that takes them at a web address | your own connector |
| Email | any mail server (SMTP), see [Send real email](../guide/11-email.md) | |
| Calendars | Google Calendar, Microsoft 365 | your own connector |
| Couriers | EasyPost, which reaches many couriers, see [Delivery](20-delivery.md) | your own connector |
| Banks | Enable Banking, which reads accounts at most European banks, see [Accounting](02-accounting.md). Everywhere else, import the file of your bank | your own connector |
| Online marketplaces | eBay: orders come in, stock numbers and parcel numbers go out, see [Sales](05-sales.md#selling-on-ebay) | your own connector |
| Card readers at the till | Stripe Terminal, see [Point of sale](11-point-of-sale.md#a-card-reader-beside-the-till). Any other card machine works too: type the amount on it yourself | your own connector |
| Booking sites, door locks, tax offices | nothing | your own connector |

The built-in ones were made after the guides of each service and are tested with a stand-in that answers like it. Payments with Stripe and SSLCommerz were also tried with their real test services, see [what was tried](02-accounting.md#getting-paid-online). We had no live accounts, so try yours with test keys first.

A connector is one Java class. A developer makes it with one command and fills in the addresses from the guide of the service: [A connector for a real service](../guide/3-extend.md#a-connector-for-a-real-service). It then appears under Settings, Connections, and the store, invoices and bookings use it like a built-in one.

## V1

**Base**
- [x] One connector contract for payment, SMS, email, courier, bank, map, tax and marketplace services
- [x] Encrypted keys, separate for test and live use
- [x] A fake version of every connector type for local work and tests
- [x] Log of each call with private details hidden
- [x] Retry with growing delay, and a list of failed work

**Manage**
- [x] Connection screen with status, last success and test button
- [x] Sign in to outside services where they support it, with key renewal
- [x] Incoming messages checked for a real signature
- [x] Field matching with preview
- [x] Scheduled and immediate sync
- [x] Replay one failed item or many
- [x] Alerts when a connection stops

## How V1 works

- **Connecting:** each kind of work has one service at a time. Keys are stored encrypted and never shown again. A connector can refuse live keys in test mode.
- **Signing in:** the person says yes on the service's own page and comes back. The key we get is renewed shortly before it ends.
- **Messages from a service:** every connection has its own address. A message is checked, saved, answered and only then handled. The same message counts once.
- **Lists:** choose a list, match its values with our fields, try the first items, then save. The try really runs and is then undone, so every rule is checked.
- **Both sides changed:** our value stays, and the page of the list shows which one and can take theirs. A list can also be set so that theirs always wins. A field that nobody changed here follows the service.
- **Trouble:** three failures in a row, or a key that is no longer accepted, tell everybody who may repair the connection, once.
- **List at a web address** is a real connector that needs no account: it reads a CSV or JSON list from an https address, never from inside your own network.

- **Lines:** a list inside an item, such as the rows of an order, can fill the lines of a record. A CSV list that repeats the order number in every row works too: write "yes" in the last setting of the connection. A line keeps its place, so what is already known about it stays.
- **Items that are gone:** a record can stay, or be archived when its item is no longer in the list, and it comes back with the item. This only happens after the whole list was read, and never when most of it is missing at once.
- **Lists that go out:** in any list, open **More**, then **Send to another system**. The columns and filters you see go with it, as JSON or CSV. The other system reads it at a secret address, or it is put on your file server every hour, day or week. Another Modulyard can follow such a list. Up to 20,000 rows.

**Limits:** each service needs your own account there.

## Full

- [x] Payment: Stripe, and SSLCommerz for Bangladesh. See [getting paid online](02-accounting.md#getting-paid-online)
- [x] Text messages: Twilio, or any service that takes them at a web address
- [x] WhatsApp through Meta's Cloud API, in both directions. See [help desk](09-helpdesk.md)
- [x] Couriers through EasyPost: prices, labels, cancelling and tracking
- [x] Bank lines through Enable Banking, read only
- [x] Card readers at the till through Stripe Terminal
- [x] Online marketplace: orders, stock and parcel numbers with eBay
- [ ] Prices to online marketplaces
- [ ] Map connectors, chosen by demand
- [x] Google and Microsoft calendar, for each person (checked against a stand-in)
- [ ] Google and Microsoft contacts and files
- [x] Backup provider when the first one fails, where repeating is safe: SMS, email and maps, never payments, couriers or tax
- [x] Visual sync builder with conditions
- [x] File exchange by SFTP: read a list, put reports there on a schedule
- [x] Electronic data exchange with large buyers: orders in and invoices out as UBL 2.1 or EDIFACT D.96A files, by hand or over an SFTP server
- [x] Usage, cost and limit tracking per service, by calendar month (UTC) and with a price per use you enter
- [x] Conflict rules when both sides change: ours stays or theirs wins, and theirs can be taken for one item
- [x] Connector generator and test kit for developers
- [x] AI model connector with spending limit (Claude, with the company's own key)
- [x] Ready packages for Zapier and n8n in `clients/`, and hooks that Make and other programs can use

## Must always be true

- Keys never appear in logs, exports, errors or the browser.
- A repeated incoming message has one effect.
- A payment is never sent again until its first result is known.
- Test connections cannot use live keys.
- One company's connection never handles another's data.

Each real connector needs an account with that provider and must follow its terms.

## Explain it

Any synced value shows where it came from, when, and which rule changed it.

## Main records

Connector, Connection, Secret reference, Outgoing call, Incoming message, Field map, Sync run, Sync item, Conflict.
## Reconcile a sync run

Open a completed run and choose **Reconcile run**. The item list shows added, changed, unchanged, failed and left-out rows. It also identifies fields where a local edit was kept. The outcome links to the local record when the viewer may open it. Replaying failed rows creates a separate run and preserves the original outcome. Earlier runs created before reconciliation was installed show their original totals.

Open a list under **Settings → Connections** to see whether a worker is waiting to start the read, reading now, or waiting until the next retry. Check the next attempt time before requesting another read. Repeated requests for the same active list reuse that run. An overdue schedule shows when the read was due. The last read without row errors can be a scheduled or manual read, or a completed replay. If an active run has no job, record the list and run before asking an administrator to investigate.

When a service returns HTTP 429 during a list read, the same run can retry up to three times and resume from the most recent saved page. When the provider asks the app to wait, the app uses that wait if it fits within one hour. The run shows a failure if the wait exceeds an hour or the retry attempts run out. Check the provider's limits before starting another read.

## Text messages

Bookings and deliveries can tell customers by text message. Numbers can be written in any way. Without a country code the country of the company counts. A number that cannot be read gets no message, and nothing else stops.

**Another SMS service** works with most local companies. Their guide shows an address and what to send there. Write it like this:

| Their guide says | You enter |
|---|---|
| `POST https://sms.example.com/api` | that address |
| `api_key=XXX&number=88017...&message=Hello` | `api_key={key}&number={digits}&message={text}` |
| or JSON: `{"to":"+88017...","text":"Hello"}` | `{"to":"{to}","text":"{text}"}` |

Some services answer that all is well and write the problem in the text. Enter such words, for example `invalid, not enough balance`, so the message counts as failed. A key belongs in what is sent, never in the address.

**Tested** with a stand-in that answers like the services, not with a live account. Send one message to your own phone first.
