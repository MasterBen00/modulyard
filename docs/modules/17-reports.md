# 17 Reports and dashboards

Turn records from every module into answers.

**Used by:** owners, managers, analysts. **Needs:** 00.

## V1

- [x] Ready-made dashboard for each installed module
- [x] Number, trend, bar, line, table and target widgets
- [x] Dashboard editor with drag and resize
- [x] Report builder: source, columns, filters, groups and totals
- [x] Pivot table with drill-down to records
- [x] Compare with last period, last year or target
- [x] Saved, shared and private reports
- [x] PDF, Excel and CSV output
- [x] Scheduled email reports
- [x] Last updated time on every report
- [x] One agreed definition for each business figure

## Full

- [x] Reports with fields of linked records, also from other modules, such as sales for each town of the customer
- [x] Columns worked out from the other columns
- [x] Alerts when a figure crosses a limit or changes unusually
- [x] Goals with owners and progress
- [x] Forecasts with a range, never one falsely exact number
- [x] Funnel chart: how many went on from step to step
- [x] Map, customer group and flow charts: any report can show a world map by country, a shaded table or a flow between two groups. Borders are simplified, from Natural Earth
- [x] Wall screen mode
- [x] Embedded charts for portals and custom apps: any saved report, for everybody or for one customer at a time
- [x] Read-only data feed for outside reporting tools: any saved report as CSV with an API key
- [x] Business review pack with charts and written notes
- [x] Plain-language questions, showing the filters used (the AI helper)
- [x] Data quality checks (the health check in the core)
- [x] Separate reporting copy when the amount of data needs it

## Must always be true

- A report shows only records its viewer may see, including totals.
- The same figure is equal on every dashboard.
- Scheduled reports use the receiver's permissions at sending time.
- Slow reports cannot block daily work.

## Explain it

Every figure has its definition, filters, update time and underlying records.

## Main records

Metric, Data source, Report, Dashboard, Widget, Schedule, Target, Alert, Snapshot.

## How it works here

Each module describes its figures, checks and undo rules once, in one class called `<Module>Insights` (package `platform.insight`).

- **Figure:** a name, an exact meaning, a permission and one query. Dashboards, trends, targets and the figures page all use that query, so a figure cannot differ between them.
- **Watch:** finds records somebody should look at. Late, unpaid, low and unusual ones are in the summary on the home page; mistakes in the records are in the health check.
- **Undo:** says which button takes a kind of record back, what else changes, or why it is not possible and what to do instead.
- **Report builder:** adds up any kind of record the person may see. Its totals go through the same permission rules as lists.
- Reports and figures run at most four at a time and stop after 30 seconds, so they cannot slow down daily work.
- An emailed report is made separately for each receiver, with their own permissions on that morning.

## Alerts

Nobody has to set this up: once a week, every figure of last week is compared with the 8 weeks before it. The ones far from usual are in the summary on the home page, for people whose role has "Hear about figures that are far from usual" and includes the figure. A figure that was mostly empty before is left out.

Under "Figures and goals", each person adds their own alerts: a figure above or below a limit, or far from usual. They are checked every morning with the rights the person has that day. A message comes once, and again only after the figure came back to normal. "Far from usual" compares the last 7 days with the 8 weeks before: more than 3 times the usual difference between weeks, and at least a tenth.

## Goals

A goal is a figure, an amount, a time and a person. "On track" compares today with an even speed from the start to the goal. Sums start at zero. A figure that is so on a day, such as stock value, starts where it stood when the goal was made. The person hears once when a goal falls behind, is reached or is missed. "Wall screen" fills the screen with a dashboard and gets new figures every five minutes.

## Charts on other pages

Open a saved report and choose "Show on other pages". There are two ways:

- **Everybody with the address sees all of it.** Copy the piece of page into any website. Nobody signs in, so share only what everybody may know.
- **Only the records of one**, such as one customer. The address needs a signature that ends, which your own program makes on its server with the secret. Our customer page does it by itself when you tick "Show it to customers on their own page".

A chart is made with the rights that the person who shared it has at that moment, and stops when they may not share any more. It is made again every 5 minutes at most, shows up to 200 rows, and never leads to a record.

## A second database for reports

Most companies do not need this. When big reports slow down daily work, `node dev.mjs reports-copy` makes a second database that PostgreSQL keeps the same as the first, usually within a second. Reports, dashboards, goals and alerts then read there; nothing is ever written there. On a server, set `MODULYARD_REPORTS_DB_URL` to any PostgreSQL read replica, which uses the same user and password.

Each report says from which moment its figures are. When the copy is away or more than a minute behind (`MODULYARD_REPORTS_DB_OLDEST_SECONDS`), reports read the main database until it is back, and the log says so. The copy is no backup: what is deleted by mistake is gone there too.
