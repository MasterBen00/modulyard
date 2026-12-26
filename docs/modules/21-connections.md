# 21 Connections

One safe place for every link to an outside service.

**Used by:** administrators, developers. **Needs:** 00.

The small shared design under "Base" is built in Stage 1, so other modules never make their own version.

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

**Limits:** lists come in, they are not sent out. Nothing is removed here when it disappears there. Lines of a record, such as the items of an order, cannot be matched yet. The practice services are the only ones for payment, SMS, courier and the like; each real one needs an account and is its own connector.

## Full

- [ ] Payment, SMS, WhatsApp, courier, bank and map connectors, chosen by demand
- [ ] Online marketplace stock, price and order sync
- [ ] Google and Microsoft calendar, contacts and files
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
