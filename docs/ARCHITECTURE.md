# Architecture

## Shape

```mermaid
flowchart TD
  Web[Vue web app] --> API[Spring Boot app]
  Mobile[Flutter phone app] --> API
  API --> Core[Platform core]
  API --> Mods[Business modules]
  API --> Custom[Developer's own modules]
  Mods --> Core
  Custom --> Mods
  Custom --> Core
  API --> DB[(PostgreSQL)]
  API --> Files[(File storage)]
  API --> PDF[PDF maker]
  API --> Mail[Email]
```

One backend app is simpler to run, debug and generate than many services. Sales, stock and money can also be saved together in one database transaction. Module boundaries are still strict.

## Versions

The latest stable versions on 24 December 2026, pinned and tested together. Library versions not listed are chosen by Spring Boot.

| Part | Version | Note |
|---|---|---|
| Java | 25 | Long-term support version. A newer Java can build for it too |
| Spring Boot | 4.2.1 | |
| Spring Modulith | 2.2.0 | Checks module boundaries |
| jOOQ | 3.21.10 | SQL in Java. The free edition supports PostgreSQL 18. Record types describe their own tables, so no classes are generated |
| Flyway | 12.11.0 | Database migrations. 13 is out, but this is the version Spring Boot 4.2 is tested with |
| Testcontainers | 2.0.5 | Tests against a real PostgreSQL |
| PostgreSQL | 18.7 | 19.0 is out, but is a first release. Move when our tools support it |
| Node | 24 | Long-term support, already installed |
| Vue / Vite | 3.5.48 / 8.4.5 | |
| TypeScript | 6.0.3 | The version npm settled on with the Vue type checker. 7.1 has not been tried |
| Tailwind CSS | 4.3.5 | |
| Nuxt UI | 4.13.3 | Free (MIT) Vue components: menus, dialogs, buttons, search. Works without Nuxt. Icons and the Inter font are packed into the app |
| Playwright | 1.66.1 | Browser tests |

## Local development with Docker

| Service | Image | Used for |
|---|---|---|
| `db` | `postgres:18.7` | All data, and the background job queue |
| `files` | `rustfs/rustfs:1.1.0` | S3-style file storage |
| `mail` | `axllent/mailpit:v1.35.1` | Catches every email so none is really sent |
| `pdf` | `gotenberg/gotenberg:9.16.0` | Turns pages into PDF |

- **Daily work:** these four run in Docker. The backend and web app run directly on Windows, because live reload across Docker's Windows file sharing is slow.
- **Full check:** `node dev.mjs full` also builds and runs the backend and web app in Docker.
- You do not need to install Maven. The project includes the Maven wrapper.
- Ports listen on `127.0.0.1` only. Passwords are created at random in a local `.env` file.
- No separate cache or message broker at first. PostgreSQL does both jobs until measurements show a need.

## Folders

```text
modulyard/
  compose.yaml
  dev.mjs                local commands
  docker/                first-run database script
  backend/
    app/                 starts the chosen modules
    platform/            the core
    modules/<name>/      one folder per business module
    bridges/<a>-<b>/     code that connects two optional modules
  web/src/
    core/                layout, lists, forms, design system
    modules/<name>/      screens for each module
  cli/                   the generator
  kits/                  one file for each starter kit
  examples/custom-app/   tests that updates do not break custom code
  docs/
```

There is no separate folder for a country. Each module sets up its own rules when a company starts. For Bangladesh, `BangladeshStart.java` in `backend/modules/hr/src/main/java/com/modulyard/hr/internal/` sets up working hours and leave, and `Start.java` in `backend/modules/payroll/src/main/java/com/modulyard/payroll/internal/` sets up the pay structure.

## Module rules

Each module has a manifest with its name, version, needs, permissions, menus, settings and events.

1. A module may use only the public packages of modules it needs. Everything under `internal` is private.
2. A module owns its database schema. Others never read its tables directly.
3. A module never knows about modules that depend on it. It publishes events instead.
4. Code connecting two optional modules lives in a bridge, included only when both are present.
5. Each module numbers its own database updates, in `db/migration/<schema>`. They run after those of the modules it needs.
6. Dependencies never form a circle. A test checks this on each build.

**Direct call or event?** If both changes must succeed or fail together, such as delivering stock and recording its cost, the bridge does both in one transaction. If the second can happen later, such as sending an email, it uses an event saved with the first change and retried until it works.

## Keeping companies apart

Every business table has a `company_id`. PostgreSQL row-level security checks it, so a forgotten filter in our code cannot leak data.

- The app connects as a database user that cannot bypass the rules.
- The company is set for each transaction, never for the whole connection.
- Background jobs, exports, search and file links carry the company too.
- One automated test finds every table and fails if protection is missing.

## Money, stock and time

- Amounts use exact decimals with a currency, never floating-point numbers.
- Rounding is defined once per currency and document, and stored with the result.
- Posted records cannot change. Corrections are new records linked to the original.
- Creating or paying accepts a request key, so a repeated click or retry happens once.
- Stock changes lock the affected rows in a fixed order, to avoid overselling and deadlocks.
- Moments are stored in UTC. Business dates, such as an invoice date, are plain dates.
- Document numbers are given on posting. Where law requires no gaps, they use a locked counter.

## How developers extend it

From easiest to most powerful:

1. **Settings:** brand, modules, number and date formats.
2. **Custom fields:** added in the admin panel, and available in lists, forms, filters, the API and exports.
3. **Automations:** "when this happens, if this is true, do that".
4. **Extension points:** Java interfaces for pricing, tax, approval and numbering, and named slots in screens.
5. **Own modules:** same structure and abilities as ours.

Changing our module source is possible but unsupported for updates. The guide says so plainly.

## Security

- Passwords use a modern slow hash. Two-step login and passkeys are supported.
- The web app uses secure, HTTP-only session cookies with cross-site protection. API clients use limited tokens.
- Permissions are checked on the server for each action, record and sensitive field.
- Uploaded files are checked for type and size, kept private, and opened through short-lived links.
- Webhooks are signed, and cannot call private network addresses.
- Salary, bank and identity fields are encrypted, and viewing them is logged.

## Tests

| Kind | Covers |
|---|---|
| Rule tests | Money, tax, stock and pay calculations, including random inputs |
| Database tests | Real PostgreSQL, company separation, many users at once |
| Module tests | Boundaries, and each module running with only what it needs |
| Browser tests | The main journeys through the app |
| Generator tests | Every kit is generated, built and started |
| Update tests | The example custom app still works after a new version |
