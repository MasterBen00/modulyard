# Every way to extend the app

Use the first one in this list that does the job.

1. Settings, roles and custom fields. No code.
2. A module of your own, next to ours. This page is about it.
3. Changing our modules. It works, but a later version of Modulyard will write over it.

Your own modules live in `backend/modules/<yours>` and `web/src/modules/<yours>`, and are listed under `own` in `modulyard.json`. Updates never write there.

## Using another module

1. Add it in your module's `pom.xml`, copied from how `modulyard-platform` is listed.
2. Add its name to `NEEDS` in your `...Module.java`. This also makes its tables first.

`--fields "customer:link(contacts.contact)"` does both for you. You may use the classes directly in a module's package, never the ones in `internal`.

## In Java

Each of these is a Spring bean you provide. The core or the module finds it by itself.

| Provide | From | To |
|---|---|---|
| `RecordType` | platform | add a kind of record, with its rules, buttons and paper. Use `RecordType.forSetUp` for how the company works, so new Staff can see but not change it |
| `ModuleManifest` | platform | name the module and its permissions. Set `restricted` for things most employees should not see |
| `ModuleTables` | platform | have your migrations run |
| `Report` | platform | add a report. It gets questions, a table, a PDF and a spreadsheet |
| `NumberSeries` | platform | number documents without gaps |
| `Daily` | platform | do something each morning for each company |
| `Jobs.Handler` | platform | do something later, again and again until it works |
| `Approvable` | platform | let companies make approval rules for your record |
| `OpenDocument` | platform | let someone outside answer a record through a secret address |
| `Connector` | platform | talk to a payment, SMS, courier or other service |
| `Connections.Receiver` | platform | react to a message that a connected service sent |
| `SampleData.Part` | platform | fill the sample companies |
| `Insights` | platform | give figures for dashboards, checks for the morning summary and the health check, how to undo your records, and a ready dashboard |
| `DocumentCheck` | accounting | stop an invoice or bill before it is posted |
| `ItemUse` | catalogue | say that an item was used, so its units stay as they are |
| `Goods` | catalogue | move goods for orders. The stock module provides it, so only do this in an app without that module |

And these you can ask for in a constructor:

| Ask for | To |
|---|---|
| `Records` | find, add and change any record, with the person's permissions |
| `Company.Current` | read the company's currency, today's date, and write amounts its way |
| `Numbers` | take the next document number |
| `Approvals` | ask the right people for approval |
| `Notifications` | tell people something |
| `Jobs` | queue work, or an email with `jobs.add(Email.KIND, new Email(...))` |
| `OpenLinks` | make and send a secret address |
| `Throttle` | slow down repeated use of your public pages |
| `Connections` | use whichever payment or SMS service the company chose |
| `History` | add a line to a record's history |
| `Versions` | keep how a document looked |
| `Ledger` (accounting) | write in the books |
| `Settlements` (accounting) | see what a customer owes |
| `CustomerPage` (subscriptions) | send a customer to the page where they pay, change or cancel a subscription |
| `Stock` (inventory) | see how much there is |
| `Prices`, `ItemLookup` (catalogue) | find a price or an item |
| `ContactLookup` (contacts) | read a contact's tags and terms |

### A report

```java
@Bean
Report repairsByState(DSLContext db) {
    return new Report("workshop.by_state", "Repairs by state", "How many jobs there are, and what they are worth.",
            Workshop.REPAIR_JOB + ".view", List.of(), answers -> {
        var sheet = Report.sheet(Report.text("State"), Report.number("Jobs"), Report.money("Worth"));
        // The database only shows this company's rows.
        db.fetch("SELECT state, count(*)::numeric, sum(price) FROM workshop.repair_job WHERE archived_at IS NULL GROUP BY state ORDER BY state")
                .forEach(r -> sheet.row(0, null, r.get(0), r.get(1), r.get(2)));
        return sheet.done();
    });
}
```

### Taking lists over from other software

A `MoveIn` bean adds a step to the page **Move in**. It says which headings of the other software go into which of your fields, and changes its words into yours:

```java
@Bean
MoveIn jobsMoveIn() {
    return MoveIn.of("workshop.repair_job", 50, "Repair jobs", "Only the open ones.",
            new MoveIn.From("SHEET.jobs", "Jobs", "Save the sheet as .xlsx.", MoveIn.columns("Job", "name", "Status", "state", "Client", "customerId"))
                    .values(Map.of("state", Map.of("open", "NEW", "*", "DONE"))));
}
```

The same file is recognised when somebody imports it from the list.

**Check first** runs the same record creation as import, with the person's current permissions. It rolls back batches of up to 50 records and uses the same error messages and rows-to-fix file. Queue mail, webhooks and other outside work with `Jobs` in the record transaction so they only run after a real save.

Use `MoveIn.also` when an existing field is saved by a separate module operation, such as recording an asset's opening value. The operation receives the new record id and the values for those fields. Call the module's normal permission and validation checks. It runs inside the same transaction as the record, during the check as well as during import. The last argument takes the operation back when somebody undoes the import.

### Stopping an invoice

```java
@Component
class NoInvoiceWithoutJob implements DocumentCheck {
    @Override
    public void beforePosting(String type, Rec document) {
        if (type.equals(Accounting.INVOICE) && document.text("reference") == null) throw Problem.invalid("Write the job number in the reference.");
    }
}
```

## Events

Write a method with `@EventListener` and the event as its parameter. It runs in the same transaction as what happened. If your method throws a `Problem`, the person sees it and nothing is saved. For slow or unsure work, such as calling a service, add a job in the listener instead.

| Event | From | When |
|---|---|---|
| `RecordChanged(type, id, action)` | platform | any record was added, changed, archived or restored, or a button moved it on |
| `ApprovalDecided(type, id, approved, note)` | platform | everybody who was asked said yes, or somebody said no |
| `DocumentPosted(type, id)` | accounting | an invoice, bill or credit note was posted |
| `Goods.Done(type, id, number, date, cancelled, restId, lines)` | catalogue | goods arrived, left or were returned, or that was cancelled |

```java
/** A new customer gets a first repair job. */
@EventListener
void contactAdded(RecordChanged change) {
    if (!change.type().equals(Contacts.CONTACT) || !change.created()) return;
    // The person who added the contact may not be allowed to add jobs. The module is.
    Actor.withModuleRights(() -> records.make(Workshop.REPAIR_JOB, Map.of("name", "First check", "customerId", change.id())));
}
```

`RecordChanged` fires for your own changes too, so check the type and action first, or your listener will call itself.

## In the web app

Lists and forms are drawn from the record types. `web/src/modules/<yours>/index.ts` adds the rest:

| Slot | What goes there |
|---|---|
| `icons` | an icon for each kind of record |
| `firstSteps` | what a new company does first in your module: the kind of record, a title and why it helps. It ticks itself when the first record exists |
| `panels` | something beside a record. It is given `type` and `record`, and may be for a record of another module |
| `links` and `routes` | pages of your own, in your part of the menu |

`web/src/app.json` holds the app's name, first country and the shortcuts on the home page.

The menu **Developer**, which only owners see, has **Live work**: what each request and job did, with its queries, permissions, events and time. It works where `MODULYARD_DEVELOPER` is true, as it is on your own computer. **Screen parts** shows every part running, with its text to copy. Its **Theme builder** makes the look of the app from one colour: buttons, links, corners, light and dark, always easy to read. It gives you the file `web/src/core/look.css`. The generator does the same with `--brand "#b71c1c"`. When you do not need the menu any more, delete `web/src/modules/developer`: nothing else uses it.

Use these so your pages look like the rest:

| From `web/src/core` | For |
|---|---|
| `records/client.ts` | reading and changing records with checked field names |
| `api.ts` | your own addresses: `get`, `post`, `put`, `remove` |
| `format.ts` | amounts, numbers and dates the company's way |
| `ui/PageHeader.vue`, `ui/TextField.vue`, `ui/FormField.vue`, `ui/ModalDialog.vue` | headings, fields and dialogs |
| `ui/form.ts`, `ui/toast.ts` | sending a form, showing problems beside fields, and short messages |
| classes `panel`, `input`, `link`, `text-quiet`, `text-bad`, `text-brand` | the look, light and dark |

[Nuxt UI](https://ui.nuxt.com) components such as `UButton` and `UIcon` work everywhere without importing them.

## Addresses of your own

```java
@RestController
class WorkshopController {
    @GetMapping("/api/workshop/today")
    @Transactional(readOnly = true)
    List<Rec> today() {
        Actor.current().require(Workshop.REPAIR_JOB + ".view");
        ...
    }
}
```

`@Transactional` is not optional: it is when the database learns which company is asking. Without it, no rows come back.

## Tables of your own

Every table with company data needs `company_id`, and this line in its migration:

```sql
CALL platform.protect_company_table('workshop.my_table');
```

A test fails if you forget it. Links between tables use both columns, so a row can never point into another company: `FOREIGN KEY (company_id, job_id) REFERENCES workshop.repair_job (company_id, id)`.

## From outside

Make a key under Settings, API keys. `GET /api/records/openapi.json` describes every kind of record your key may use, with the company's custom fields. Most tools can make a client from it. Ready ones for JavaScript, TypeScript, Dart and Flutter are in [`clients/`](../../clients/README.md).

An AI assistant speaks to `/mcp`. Your own record types, actions and reports are there without any work, because its tools read the same descriptions as the screens. Write clear titles for fields and a good `about` for reports: that is what it reads. Mark what must never leave the app with a `viewPermission` on the field, or a `KeptPrivate` bean for a whole type. See [Your own assistant](../using/9-work-together.md#your-own-assistant).

## A connector for a real service

Start with a ready one in a module of your own:

```
node cli/modulyard.mjs connector workshop "Bright SMS" --kind sms
```

It makes the connector and a test. Put in the addresses and values from the service's own guide. The test uses `ConnectorKit`, where a stand-in answers instead of the service. It checks that a wrong key, a refusal and a broken service are told apart, that our reference is sent along, that a secret never shows in a message, and that test keys never reach the live address.

By hand: implement `Connector` and make it a Spring bean. Only `call` is needed. Add the rest when the service has it:

| Method | When |
|---|---|
| `signIn()` | people sign in on the service's page; return an `OAuth` with its two addresses |
| `listens()`, `read()` | it sends messages; check them with `Signatures` before you believe anything |
| `feeds()`, `pull()` | it has lists, such as customers or products |
| `wrongKeys()` | its test and live keys look different |

Throw `Refused` when the service said no, `KeyRefused` when our key is no longer good, and anything else when trying again can help. Pass `call.reference()` on, so a repeated payment is not paid twice. For an address that a person typed, use `OutsideWeb`: it cannot be tricked into reading your own network.

### What a payment service has to answer

Kind `PAYMENT`. Amounts are text such as `"1250.50"`, never the smallest unit.

| Operation | Gets | Gives |
|---|---|---|
| `page` | `amount`, `currency`, `text`, `email`, `back`, `reference`, `save`, `minutes` | `id` and `url` of the page to pay on |
| `look` | `id` | `state` (`OPEN`, `PENDING`, `PAID`, `ENDED`), `amount`, `currency`, `payment`, and if known `fee`, `payRef` for a saved card, `warning` |
| `refund` | `payment`, `amount`, `currency` | `id`. When repeating is not safe, throw `Refused` if no answer came |
| `charge` | `to` (the `payRef`), `amount`, `currency`, `text` | `id`, `payment`. Throw `Refused` if you cannot save cards |
| `payouts` | nothing | `payouts`: the newest numbers, or an empty list |
| `payout` | `id` | `state`, `amount`, `currency`, `arrives`, `lines` with `kind`, `payment`, `refund`, `amount`, `fee` |

### Let customers pay for something of yours

Ask `OnlinePayments.start(...)` of Accounting for the address of the page, and send the customer there. Provide an `OnlineSubject` bean with the same key: `paid` is called once when the money is there, and `refunded` when it went back. The store, subscriptions and bookings work this way.

### A bill that stays open

A hotel stay, a year at school or a repair collects charges for days before one invoice is made. Accounting has this ready:

1. Provide a `RunningBillType` bean. It names your record type, the permissions, the whole price when you know it, and when the bill is closed.
2. Call `RunningBills.open(type, record, contact, reference, branch)`, then `charge(...)` for each thing. Every charge has a key of its own, so doing it twice charges once. `sync(...)` makes a group of charges equal to what you want now.
3. Show `RunningBill.vue` in the panel of your record. It has the charges, payments ahead, paying online, refunds and the invoice.

Hotel, school, gym, repair shop and field service all work this way; their code shows how.

### A website of your own in front of the store

The built-in website has designs to choose from and needs no developer. To build your own with React, Vue or anything else, or a phone app, use the [store API](../modules/19-website-store.md#your-own-design-or-app). Products, prices, baskets and orders stay in Modulyard.

### Text messages

Use `Texting.send(phone, text, reference)`. It reads numbers written in any way, and does nothing when no service is connected.

### Services that call you

Set `listens()` and check the signature in `read`. A service that first asks with GET whether the address is yours is answered in `greeted`.
