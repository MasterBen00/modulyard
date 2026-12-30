# 18 Developer kit

What turns Modulyard from a business app into a foundation.

**Used by:** developers. **Needs:** 00.

## V1

**Generator**
- [x] Interactive and one-line app creation
- [x] Choose name, brand, package, modules, kit and country
- [x] Adds needed modules automatically and explains why
- [x] Leaves out code and tables for modules not chosen
- [x] Creates Docker files, settings, sample data and first administrator
- [x] `doctor` command that finds common setup problems

**Building**
- [x] Generate a new module: tables, API, permissions, screens and tests
- [x] Generate a new record type inside a module
- [x] Documented Java extension points and screen slots
- [x] Event list with examples
- [x] Test tools: sample company, users, clock and fake mail
- [x] Typed web client made from the API

**Learning**
- [x] Ten-minute start guide
- [x] Tutorial: build a small custom module
- [x] Guide for each extension type
- [x] Architecture guide and decision notes

## Full

- [x] `upgrade` command with check, preview and report of custom code affected
- [x] Add or remove a module in an existing app, with data warnings
- [x] Version rules, warnings before removal, and automated update steps
- [x] Module packages from other developers, with declared permissions
- [x] Module directory with compatibility and signed packages
- [x] Component gallery for screens
- [x] Theme builder
- [x] Web and Flutter client packages
- [x] Developer panel: events, jobs, queries, permissions and timing
- [x] Data move tools for other business software and spreadsheets
- [x] Deployment recipes: one server with https, backups and updates, and other ways ([guide](../guide/9-on-a-server.md))

## Starter kits

| Kit | Modules besides 00, 01, 16, 17 | Good for |
|---|---|---|
| **Wholesale** | 02, 03, 04, 05 | Distributors, importers |
| **Agency** | 02, 05, 06, 08, 09 | Software, design, consulting |
| **Retail shop** | 02, 03, 04, 11, 15 | Shops, pharmacies, restaurants |
| **Online shop** | 02, 03, 04, 05, 15, 19, 20, 21 | Brands selling online |
| **Courier company** | 02, 07, 09, 20, 21 | Parcel and local delivery |
| **Rental company** | 02, 03, 13, 21, 22 | Cars, cameras, tools, clothes |
| **Property manager** | 02, 09, 21, 23 | Apartments, offices, markets |
| **Training centre** | 02, 05, 06, 10, 19, 21, 25 | Coaching, courses |
| **Salon** | 02, 06, 10, 15 | Salons, studios, tutors |
| **Small factory** | 02, 03, 04, 05, 07, 12, 13 | Garments, food, furniture |

A kit includes suitable roles, menus, dashboard, settings and a realistic sample company. There are fifteen kits, and each one is made, tested and started by `node dev.mjs check-generator`.

## Must always be true

- Every kit builds, starts and passes its tests before a release.
- Updates never write inside a developer's own module folder.
- A public extension point is not removed without a warning release first.
- The same generator version and answers create the same files.
- A generated app has no secret or password shared with another app.

## Explain it

The generator lists every module it added, what needed it, and what each part created.

## Main records

Module manifest, Kit, Extension point, Generator answers, App lock file, Upgrade report.
## Rehearse an upgrade locally

Generate a disposable app from the current release and add a custom module. From that app, run `node cli/modulyard.mjs upgrade --from <candidate-folder>` to inspect the changes. Repeat with `--apply` in the disposable app. Verify the custom module is still present and boot the updated app with `node dev.mjs full`. Run the custom module's generated integration test to check record operations and permissions.
