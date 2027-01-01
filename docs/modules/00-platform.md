# 00 Platform core

The shared base that every app has: sign-in, companies, roles, lists, forms, files and history.

**Used by:** everyone. **Needs:** nothing.

## V1

**Companies and people**
- [x] Many companies on one install, with data kept apart
- [x] One person can belong to several companies and switch between them
- [x] Branches and departments
- [x] Invite, suspend and remove users
- [x] Setup guide for a new company: country, currency, financial year, modules
- [x] First steps for the owner of a new company, from every module in use, which tick themselves

**Login and access**
- [x] Email and password, reset, email confirmation
- [x] Two-step login with an authenticator app and recovery codes
- [x] List of active devices, with sign out everywhere
- [x] Ready-made and custom roles
- [x] Permission by action: view, create, edit, approve, post, export, delete
- [x] Record rules: own, team, branch or all
- [x] Hidden or read-only sensitive fields

**Working with records**
- [x] Lists with search, filters, sorting, grouping, chosen columns and saved views
- [x] Forms, detail pages, board and calendar views
- [x] Bulk edit, archive and restore
- [x] Comments, mentions, followers, tasks and reminders on any record
- [x] Attachments with preview
- [x] Full change history: who, when, old value, new value
- [x] Global search and keyboard command menu
- [x] Warning when two people edit the same record

**Making it fit**
- [x] Custom fields: text, number, money, date, choice, link, yes/no
- [x] Custom field of type file
- [x] Document numbering per type and financial year, with no gaps
- [x] Numbering per branch, with a settings screen
- [x] Logo, colours and printed document layouts
- [x] Number, date and currency formats, including lakh/crore grouping
- [x] Light and dark mode

**Data and messages**
- [x] CSV and Excel import with preview, matching, error file and undo
- [x] CSV and Excel export
- [x] In-app and email notifications, with personal choices
- [x] Background jobs with progress, retry and failure list
- [x] REST API with documentation, limited keys and rate limits

## Full

- [x] Approval builder: steps in order or together, by amount, role or department, with stand-ins and time limits
- [x] Automation builder with test run and run history
- [x] Signed webhooks with retry and replay
- [x] Passkeys, single sign-on, and automatic user setup from a company directory
- [x] Text messages, WhatsApp, and notifications on phones and computers while the app is closed
- [x] Form layout editor: order, headings, width and leaving out fields
- [x] Custom fields that count only for some records, and ones worked out from other numbers
- [x] Kinds of records a company makes itself, with custom fields, rights for each role, lists, import, search, reports and automations
- [x] Customer and supplier portal with its own login: a code by email, access per person, and each module adds its own part
- [x] Any report for several companies side by side with their total, with a rate for each currency, also as a file and by email
- [x] Personal data export and erasure, for each contact
- [x] Data retention rules that run by themselves: each module says what can go, the company says after how many months
- [x] Download all data of a company, and copy it to try things (What if)
- [x] Save one company in a folder of its own and put it back, while the others stay as they are
- [x] Installable web app, with offline support for chosen screens (the till, the driver's route and the risk checks)
- [x] Plans for people offering the app to many companies: a limit for people and files, which modules, a plan for new companies, and a company on hold can read everything and change nothing

**Stand-out features**

- [x] Morning summary: what is late, low, unpaid or unusual today, with a link to fix each item
- [x] Business health check: finds unbilled deliveries, duplicate suppliers, stock that does not match and similar problems
- [x] Undo centre: shows what can be reversed, what else it affects, and why some things cannot be undone
- [x] What-if mode: a separate copy of the company for testing prices, staffing or stock plans, then comparing results
- [x] AI helper: finds, explains and drafts, using only what the person may see
- [x] Your own AI assistant, such as Claude or ChatGPT, looks things up as you and suggests changes that wait for your yes (MCP)

Each module adds its own checks, summary items and undo steps through one shared contract.

## Must always be true

- One company can never read or change another's data, by any route.
- Removing a permission takes effect on the next request.
- Exports, search and the API obey the same permissions as screens.
- History cannot be edited by any user, including administrators.
- A repeated background job does not repeat its effect.
- What-if mode never sends messages, moves money or changes the real company.
- The AI helper never changes a record until a person approves that exact change.
- Undo adds a linked correction and never erases posted history.

## How people connect their own assistant

The app answers at `/mcp` in the Model Context Protocol, versions 2025-03-26 to 2026-07-28, with the tools of the AI helper. Nothing is kept between two requests. An assistant signs in with OAuth 2.1: it registers itself or has a description at its own address, the person presses Allow in the app, and it gets a token that lasts an hour and one to renew it. Both are bound to one person in one company and open no other address. A code or an old token that is used twice closes the connection. An API key whose role has "Connect an own AI assistant" works too, for an assistant without sign-in. What it wants to change is stored as a suggestion, tried out and taken back, and only the person can accept it in the app.

## How the AI helper works

An owner connects Claude under Settings, Connections, with a key from platform.claude.com and the most it may cost in a month. Roles get "Use the AI helper" one by one. Without a connection the helper is off.

- It runs in this app, not at Anthropic: the model asks for a list, a record, a total or a report, and the app answers with the rights that person has at that moment.
- Wages, papers of staff, job applications, leave requests and private fields never go out, even for people who may see them. A module closes its own types and reports with a `KeptPrivate` bean.
- A change is only a suggestion. It is tried out and taken back first, so only what can be saved is shown. Accepting does exactly what was shown, once, and stops when the record changed meanwhile.
- A report it builds is only described to the person: columns, period and filters. The model hears the columns and the number of rows, not what is in them. Accepting saves an ordinary report that only this person sees.
- Conversations are encrypted, seen only by the person who had them, and deleted after 90 days. A copy of the company (what-if mode) leaves them out.
- It uses `claude-opus-5-6`, or `claude-sonnet-5-6` when chosen. Anthropic keeps what was sent for up to 30 days. When the model refuses a question, Anthropic may answer with another of its models.
- Not tested with a real key yet: the tests use a small server that plays Anthropic.

## How what-if mode works

An owner makes a copy of the company under Settings, What if. The copy gets every record with new ids, and its own files. Only the owner who made it can open it, and a band at the top says that it is a copy.

- Left behind: wages, payslips, private details of staff, connections, keys, shared links, waiting work and signed-in customers. So payroll cannot be worked out in a copy.
- Emails and calls to the outside stop in the copy. They look sent there, and nobody gets them.
- "Compare" shows every business figure of the real company beside the same figure of the copy, for the days you choose.
- Changes in a copy cannot be moved to the real company. An owner can have three copies, and removing one deletes everything in it.
- While a copy is made, others wait a moment before they can save. If they are busy for longer than ten seconds, the copy is not made and can be tried again.

A new module needs nothing for this, as the copy reads the tables from the database. A table with a column called `token_hash`, `state_hash` or `sealed` is left out. Code that reaches the outside must ask `Trial` first; email and `OutsideWeb` do so already.

## How automation works

A rule has a record type, a moment (added, changed, each morning), conditions and one action: a task, a notification, an email, a changed field, or a message to another program.

- A rule works with the rights its maker has at that moment. Whoever saves it becomes its maker.
- It runs just after the change, so it never slows down or stops the person who saves.
- A change made by a rule starts no other rule.
- A daily rule handles at most 1,000 records each morning.
- Messages to other programs carry `X-Modulyard-Id`, `X-Modulyard-Time` and `X-Modulyard-Signature`. The signature is the HMAC SHA-256 of the time, a dot and the body, in hexadecimal. The receiver should refuse old times and skip an id it already has. A message is tried six times, and can be sent again by hand with the same id.

## How approvals work

Rules that fit a record are asked step by step; rules with the same step are asked together. A rule asks one person or anyone with a role. After its number of days a second person may decide too. Someone who is away can name a stand-in under "Your account".

## Signing in

- **Passkeys**: under "Your account" a person adds a key that their phone, computer or password manager keeps. It replaces the password and the code. Passkeys work only at the address in `MODULYARD_WEB_URL`, and outside your own computer only with https.
- **Company sign-in**: an owner connects the company's own service with OpenID Connect (code with PKCE) or SAML 2.0. It can add new people whose email ends as the company says, and it can be a must for everybody but owners.
- That service could say that somebody is anybody. So a session from there opens only this company: no other company of the person, no password, no passkeys and not the pages of the server operator.
- **Directory**: Okta, Entra ID and others add and suspend people and put them in roles with SCIM 2.0 at `/api/scim/v2`. A new group is a role that may do nothing until an owner gives it rights. The last owner cannot be suspended, and email addresses cannot be changed from there.

Limits: tested with a practice service only, not yet with a real one. With SAML our question is not signed, and encrypted answers and signing out everywhere are not there. The phone app signs in only with a password.

## Notifications while the app is closed

Under **Your account**, press **Switch on for this device**, and allow it in the browser. Mentions, tasks and alerts then show on that phone or computer. Choose which ones there. On an iPhone or iPad, first add the app to the home screen.

There is nothing to set up. The app must be opened at an address that starts with `https://`. Messages travel through the service of the browser's maker, locked so that only that browser can read them. Signing out switches it off, so the next person on a shared computer sees nothing.

## Explain it

Any user or record can show why access was allowed or refused: the role, the record rule and the company setting behind it.

## Main records

Company, Branch, User, Membership, Role, Permission, Record history, File, Comment, Task, Custom field, Number sequence, Job, Notification, API key.

## Personal data

Each contact has a "Personal data" part, for people with the right "Hand out or erase everything known about a person" (at first only the owner).

- **Download** gives a zip with one CSV file for each kind of information, from every module of the app.
- **Erase** empties the name, phone, email, addresses, notes, comments, files and history everywhere, and cannot be undone. It is refused while something is open, such as an unpaid invoice or a running lease.
- **What stays:** invoices, orders, goods notes and signed contracts, with the address printed on them, because the books and the law need them. So does the list of email addresses that never want an email again.
- Backups made before still hold the data until they are deleted. Employees and applicants are handled in HR.
- A module says what it holds in one `PersonalData` bean (see `Personal.java`). The test `PersonalDataTest` fills every table and looks for what was left behind.

## All data of a company

An owner finds "Download all data" under Settings, Company. It is a zip with one CSV file for each kind of information, taken at one moment. Attached files, passwords, keys and locked payslip amounts are not in it, and it cannot be read back in. To move or restore the whole app, use `node dev.mjs backup` and `node dev.mjs restore`.
## Automation revisions

Save a rule to publish a revision. Use **Try it** to preview matches and output before saving. To restore earlier settings, load that revision into the form and save it as a new revision. Signing keys stay outside revision history. Queued work runs only for the active revision that scheduled it.
