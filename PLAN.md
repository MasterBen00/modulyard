# Modulyard plan

Written 24 December 2026. On that day the name looked free as a .com, on GitHub and on npm. Trademarks have not been checked.

## The idea

Modulyard is a set of business modules on one shared core. A developer picks modules, runs one command, and gets a complete app with their own name and brand:

```text
modulyard create my-shop --kit=wholesale
modulyard create my-app --modules=crm,projects,accounting
```

There are two kinds of user:

- **Developers** who build and sell an app made from it. They are the first customer.
- **Businesses** who use that app every day.

## What makes it different

We do not compete on module count. We compete on these five points:

1. **You own a normal codebase.** Java, Spring Boot and Vue, with only the modules you picked.
2. **Safe changes.** Your code lives apart from ours and connects at documented points, so updates do not overwrite it.
3. **Every number explains itself.** Click any total, tax, stock value or payslip line to see the records and rules behind it.
4. **Mistakes are reversed, never erased.** Posted money and stock records cannot be edited; a linked correction is added.
5. **Rules have dates.** Tax, prices and pay rules carry start and end dates, so an old document always recalculates the same way.

## Decisions made

| Topic | Decision |
|---|---|
| Where it runs | This PC only until local development is finished. No Git hosting or Cloudflare work for now |
| Local tools | Docker Compose |
| Backend | One Spring Boot app split into strict modules, not microservices |
| Database | PostgreSQL, with company data separated by the database itself |
| Web | Vue and TypeScript |
| Mobile | Flutter, in `mobile/`: approvals, attendance, stock counting and deliveries |
| Language | English only |
| Country rules | Kept in country packs. Bangladesh is the first pack |

## The modules

| # | Module | Needs | Connects to when present |
|---|---|---|---|
| 00 | [Platform core](docs/modules/00-platform.md) | none | everything |
| 01 | [Contacts and catalogue](docs/modules/01-contacts-catalogue.md) | 00 | everything |
| 02 | [Accounting](docs/modules/02-accounting.md) | 01 | 03, 04, 05, 06, 07, 08, 09, 10, 11, 12, 13, 14, 15, 19, 20, 22, 23, 25 |
| 03 | [Inventory](docs/modules/03-inventory.md) | 01 | 02, 04, 05, 11, 12, 13, 19, 20, 22 |
| 04 | [Purchasing](docs/modules/04-purchasing.md) | 01 | 02, 03, 12, 26 |
| 05 | [Sales](docs/modules/05-sales.md) | 01 | 02, 03, 06, 08, 09, 11, 12, 14, 20, 22 |
| 06 | [CRM](docs/modules/06-crm.md) | 01 | 02, 05, 09, 10, 15, 19, 23 |
| 07 | [HR and payroll](docs/modules/07-hr-payroll.md) | 01 | 02, 08, 10, 20, 25, 26 |
| 08 | [Projects and timesheets](docs/modules/08-projects.md) | 01 | 02, 05, 07, 09 |
| 09 | [Help desk](docs/modules/09-helpdesk.md) | 01 | 02, 05, 06, 08, 13, 14, 20, 23 |
| 10 | [Bookings](docs/modules/10-bookings.md) | 01, 02 | 06, 07, 19, 22, 23, 25 |
| 11 | [Point of sale](docs/modules/11-point-of-sale.md) | 01, 02, 03 | 05, 15, 20 |
| 12 | [Manufacturing and quality](docs/modules/12-manufacturing.md) | 01, 03 | 02, 04, 05, 13, 26 |
| 13 | [Assets and maintenance](docs/modules/13-assets-maintenance.md) | 01, 02 | 03, 09, 12, 20, 22, 23, 26 |
| 14 | [Subscriptions](docs/modules/14-subscriptions.md) | 01, 02 | 05, 09, 19, 25 |
| 15 | [Marketing](docs/modules/15-marketing.md) | 01 | 02, 06, 11, 19 |
| 16 | [Documents and signing](docs/modules/16-documents.md) | 00 | everything |
| 17 | [Reports and dashboards](docs/modules/17-reports.md) | 00 | everything |
| 18 | [Developer kit](docs/modules/18-developer-kit.md) | 00 | everything |
| 19 | [Website and online store](docs/modules/19-website-store.md) | 01, 05 | 02, 03, 06, 10, 14, 15, 20, 22, 25 |
| 20 | [Delivery](docs/modules/20-delivery.md) | 01 | 02, 03, 05, 07, 09, 11, 13, 19, 22 |
| 21 | [Connections](docs/modules/21-connections.md) | 00 | everything |
| 22 | [Rental](docs/modules/22-rental.md) | 01 | 02, 03, 05, 10, 13, 19, 20 |
| 23 | [Property](docs/modules/23-property.md) | 01 | 02, 06, 09, 10, 13 |
| 24 | [Team chat](docs/modules/24-team-chat.md) | 00 | everything |
| 25 | [Learning](docs/modules/25-learning.md) | 01 | 02, 07, 10, 14, 19 |
| 26 | [Risk and compliance](docs/modules/26-risk-compliance.md) | 01 | 04, 07, 12, 13 |
| 27 | [Restaurant](docs/modules/27-restaurant.md) | 01, 02, 11 | 03, 04, 06, 19 |
| 28 | [Hotel](docs/modules/28-hotel.md) | 01, 02 | 03, 11, 19 |
| 29 | [School](docs/modules/29-school.md) | 01, 02 | 06, 19, 25 |
| 30 | [Gym](docs/modules/30-gym.md) | 01, 02, 10, 14 | 11, 13, 15, 19 |
| 31 | [Repair shop](docs/modules/31-repairs.md) | 01, 02 | 03, 04, 11, 19 |
| 32 | [Field service](docs/modules/32-field-service.md) | 01, 02 | 03, 04, 07, 15 |
| 33 | [Construction](docs/modules/33-construction.md) | 01, 02, 08 | 03, 04, 07 |
| 34 | [Pharmacy](docs/modules/34-pharmacy.md) | 01, 02 | 03, 04, 11, 19 |
| 35 | [Events and tickets](docs/modules/35-events.md) | 01, 02 | 19 |
| 36 | [Charity](docs/modules/36-charity.md) | 01, 02 | 19 |
| 37 | [Car workshop](docs/modules/37-garage.md) | 01, 02, 31 | 07, 19 |
| 38 | [Farm](docs/modules/38-farm.md) | 01, 02, 03 | 05, 13 |
| 39 | [Law office](docs/modules/39-law.md) | 01, 02 | 05, 21 |
| 40 | [Laundry](docs/modules/40-laundry.md) | 01, 02 | 11, 20, 21 |
| 41 | [Storage for others](docs/modules/41-storerooms.md) | 01, 02 | 05, 21 |

Modules 16, 17, 18, 21 and 24 connect to every module, so they are not repeated in each row.

A module must work with only the modules in its "Needs" column. A connection turns on when both modules are present.

## Reading the feature lists

- **V1** is what we build first. The module is useful with these alone.
- **Full** makes it a rich, complete module.
- **Must always be true** lists rules that get automated tests before the screens are built.

## Build order

Each stage ends with something that works on this PC. A stage is finished only when its check passes.

### Stage 0: Local setup (finished 24 December 2026)
Docker Compose, empty backend and web app, database migrations, test setup, sample data command.
**Check:** from a clean copy, one command starts everything, and a page shows data read from the database.

### Stage 1: Platform core (V1, finished 24 December 2026)
Companies, login, roles, lists and forms, custom fields, files, audit history, background jobs. Also the "Base" part of [Connections](docs/modules/21-connections.md), so every later module uses the same design for outside services.
**Check:** two companies exist side by side, and an automated test that tries to read the other company's data fails for every table.

### Stage 2: Contacts, catalogue and the first generator (finished 24 December 2026)
Module 01 plus a small version of the generator, so the module design is proven early.
**Check:** a generated app with a different name and one custom module starts, and its tests pass.

### Stage 3: Accounting (V1), finished
**Check:** a month of sample trading gives a balanced trial balance, and the profit report matches a hand-worked example.

### Stage 4: Inventory (V1), finished
**Check:** 50 people reserving the last 10 items at once never oversell, and stock value equals the accounting balance.

### Stage 5: Purchasing and Sales (V1), finished
**Check:** buy 100 items, receive 90, get billed for 100. The system flags the difference. Then sell 40, deliver in two parts, take a part payment and accept one return. Stock and money are both right at the end.

### Stage 6: First release, "Wholesale" kit, finished
Generator finished to V1, sample company, guides, backup and restore.
**Check:** someone who has never seen the project creates and changes an app using only the guide.

**This is the first real finish line.** Everything after it adds to a product that already works.

### Stage 7: Services group (V1), finished
CRM, Projects, Help desk, Documents, Reports (V1 of each), then the "Agency" kit. Morning summary, health check and undo centre are added to the core here.
**Check:** a lead becomes a deal, a project, logged hours and a paid invoice. The Agency kit runs without Inventory or Purchasing. Sharing the core between two very different kits proves it is a foundation.

### Stage 8: People group (V1), finished
HR, then Payroll with the Bangladesh pack.
**Check:** payslips worked by hand from the official rules match ours exactly.

### Stage 9: Shop and booking group (V1), finished
Point of sale, Bookings, Marketing. "Retail shop" and "Salon" kits.
**Check:** the till works for an hour with the network off, then syncs with no lost or doubled sale.

### Stage 10: Making and maintaining group (V1), finished
Manufacturing, Assets, Subscriptions. "Small factory" kit.
**Check:** the cost of a finished item can be traced back to each material and hour used.

### Stage 11: Selling online (V1), finished
Website and online store, Delivery, and the rest of Connections. "Online shop" and "Courier company" kits.
**Check:** a customer orders online, a driver delivers it while offline, collects cash, and the stock, cash and accounts all agree.

### Stage 12: Rental and property group (V1), finished
Rental, Property. "Rental company" and "Property manager" kits.
**Check:** one item is rented, extended, returned damaged and billed correctly. One building's shared costs are split among all units with nothing left over.

### Stage 13: Teamwork group (V1), finished
Team chat, Learning, Risk and compliance. "Training centre" kit.
**Check:** a failed inspection creates an action, assigns a course, and closes only after proof is checked. People without access to a record cannot see it through chat.

### Stage 14: Full features and mobile, finished except what needs others
Remaining "Full" items, chosen by what real users ask for. What-if mode and the AI helper. Flutter app for approvals, attendance, stock counting and deliveries.

Still open, and why: connectors for real payment, SMS, WhatsApp, phone, map and calendar services and for online marketplaces need accounts there. Payment terminals, fiscal devices and door devices need the devices. Push messages need a published phone app. Location checks and tenant screening need a legal review first.

### Later, only when local work is finished
Git hosting, automated builds, public demo, servers and website.

## Rules for every module

A module is finished when it has:

- its V1 features, working through both the screens and the API
- tests for every "Must always be true" rule
- a permission for each action, tested with a user who lacks it
- clear English text, and layouts that work on a phone
- empty, loading and error states
- sample data and a short guide
- lists that stay quick with 100,000 records

## Main risks

| Risk | What we do |
|---|---|
| The project is too big to finish | Stage 6 is a full product by itself. No new module starts before the current check passes |
| Accounting, tax or payroll is wrong | Take rules from official sources, note each source beside the rule, and test with worked examples |
| Modules become tangled | Automated tests fail when a module reaches into another one's private code |
| Updates break developers' apps | Only documented extension points are supported, and each release is tested against a sample custom app |
| It looks like a smaller copy of a bigger product | Put the five differences above into every module from its first version |

## Still to decide

None of these blocks Stage 0.

1. **Name protection.** Check trademarks and register modulyard.com before anything is public.
2. **Licence.** Apache 2.0 lets people build and sell closed apps from it, which fits the goal. AGPL would push hosted versions to share changes.
