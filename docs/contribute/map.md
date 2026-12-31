# Where to make a change

Start with the row that matches the change. Paths start at the repository root unless a section gives a different starting folder.

## Backend

In the table below, platform Java paths start at `backend/platform/src/main/java/com/modulyard/platform/`. A business module's Java code starts at `backend/modules/<module>/src/main/java/com/modulyard/<module>/`.

| I want to change | Where to look |
| --- | --- |
| Which modules the suite loads | `backend/pom.xml` builds the modules. `backend/app/pom.xml` puts them on the app's classpath. |
| One module's fields or actions | Its Java files in `internal/`. Start with the Contacts example in `internal/ContactTypes.java`. |
| What another module can call | The Java files directly in the module package. See `Ledger.java` in Accounting and `Goods.java` in Catalogue. |
| Module registration and permissions | The module's `ModuleManifest` bean, such as `contactsManifest` in `internal/ContactTypes.java`. |
| A table or migration | `backend/modules/<module>/src/main/resources/db/migration/<module>/`. Platform Java's `internal/modules/ModuleMigrations.java` orders the migrations. |
| Record reads, writes or metadata | Platform Java's `internal/records/RecordController.java`, `RecordStore.java` and `Types.java` in the same folder. |
| Custom fields or form layouts | Platform Java's `internal/records/CustomFields.java` and `FormLayouts.java`. |
| Sign-in or company switching | Platform Java's `internal/access/AccountController.java`, `Sessions.java` and `Companies.java`. |
| Roles and what a person can do | Platform Java's `Actor.java`, `internal/access/Companies.java` and `internal/access/Members.java`. |
| Company separation | `backend/platform/src/main/resources/db/migration/platform/` and `backend/app/src/test/java/com/modulyard/CompanySeparationTest.java`. |
| Search across records | Platform Java's `internal/records/SearchController.java` and `web/src/core/CommandMenu.vue`. |
| Uploading files | Platform Java's `internal/files/FileController.java`, `internal/files/FileStore.java` and `records/RecordFiles.java`. |
| Importing records | Platform Java's `internal/transfer/Importer.java` and `web/src/core/records/ImportPage.vue`. |
| Background jobs or daily work | Platform Java's `Jobs.java`, `internal/jobs/JobWorker.java` and `internal/jobs/DailyWork.java`. |
| A report or how reports run | The module's reports in its Java `internal/` folder. For the shared runner, see platform Java's `reports/ReportRunner.java`. |
| A connector | Platform Java's `connections/Connector.java` and implementations under `internal/connections/`. Tests can use `backend/app/src/test/java/com/modulyard/ConnectorKit.java`. |
| Country defaults for working hours or payroll tax | HR's `internal/CountryStart.java` and `internal/BangladeshStart.java`, and Payroll's `internal/Start.java` for defaults and `internal/Tax.java` for calculation. |
| Sample company records | Platform Java's `internal/access/SampleCompanies.java` and module implementations of `SampleData.Part`, such as `internal/SampleProjects.java` in Projects. |
| Backend tests or their setup | `backend/app/src/test/java/com/modulyard/`. See `IntegrationTest.java` for test app setup and `Fill.java` for fixtures. |

## Web, phone and website

| I want to change | Where to look |
| --- | --- |
| A module screen, route or menu entry | `web/src/modules/<module>/`, starting with `index.ts`. The shell loads these entries in `web/src/core/modules.ts`. |
| The shared menu or routing | `web/src/core/menu.ts`, `SideMenu.vue` and `router.ts` in the same folder. |
| The shared list or record form | `web/src/core/records/ListPage.vue` and `RecordPage.vue` in the same folder. |
| The typed record client | `web/src/core/records/client.ts` and `backend/app/src/test/java/com/modulyard/WebTypesTest.java`, which writes `web/src/core/records/names.ts`. |
| Number, money or date formatting | `web/src/core/format.ts` and `format.test.ts` in the same folder. |
| Shared buttons, inputs or colours | `web/src/core/ui/`, `web/src/core/look.css` and `web/src/core/theme.ts`. |
| Web unit or browser tests | Unit tests sit beside code in `web/src/`. Browser specs are in `web/e2e/`. |
| Phone screens or offline work | `mobile/lib/`. Start at `mobile/lib/home.dart` for navigation, `mobile/lib/stock/` for counts or `mobile/lib/delivery/` for routes. Tests are in `mobile/test/`. |
| A public website page | `site/src/pages/` and `site/src/components/`. Browser tests are in `site/tests/`. |
| A guide or module page | Source is in `docs/using/`, `docs/guide/` or `docs/modules/`. The site lists guides in `site/src/data/docs.ts` and finds module pages by folder. |

## Generator and local setup

| I want to change | Where to look |
| --- | --- |
| How a new app and its guides are made | `create/index.mjs` starts the generator. `cli/modulyard.mjs` selects and copies modules. `cli/guides.mjs` builds the guides. `cli/modulyard.test.mjs` tests the result. |
| How an app is upgraded | `cli/change.mjs` and the versioned steps in `cli/updates/`. |
| What a kit includes | `kits/<kit>.json` sets modules, roles, sample companies and shortcuts. `site/scripts/sync-app-data.mjs` copies kit data to the site. |
| Local startup or test commands | `dev.mjs`, `compose.yaml` and `.env.example`. GitHub checks are in `.github/workflows/tests.yml`. |
| Deployment or backups | `deploy/` for server setup. `dev.mjs` for full local backups and `company.mjs` for single-company backups. |
