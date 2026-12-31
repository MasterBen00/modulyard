# Contribute to Modulyard

## Help without code

Try a workflow with sample data. Report a problem you can repeat, explain a missing step in a guide, or share the wording people use in your language. For a country rule, include the official source, its effective date and a worked example.

## Make your first change

1. Fork the repository on GitHub and clone your fork. Create a branch from `main` for one small change. Pick something from the [starter tasks](docs/contribute/starter-tasks.md) or raise an issue for a larger change.
2. Run the suite from your checkout. The [local setup guide](docs/RUN-LOCALLY.md) covers what to install and how to sign in. From the repository root, `node dev.mjs full` builds and starts the suite with sample companies.
3. Make the change and check it with sample data. Use the [code map](docs/contribute/map.md) to find the right files. For a built-in module, follow the [first module tutorial](docs/contribute/first-module.md).
4. Try one backend test class. In `backend`, run the command below in PowerShell with Java 25 and Docker running. The test starts its own app and services. The [testing guide](docs/guide/4-testing.md#run-only-some-tests) has the Mac and Linux command and shows how to select another class.

   ```powershell
   .\mvnw.cmd verify "-Dtest=ContactsTest" "-Dsurefire.failIfNoSpecifiedTests=false"
   ```

5. Try one web test file. In `web`, run `npm ci` to install dependencies. Then run `npm run test -- src/core/format.test.ts`. This runs without the app.
6. Push your branch to your fork and open a pull request into `main`. Link the issue if there is one. Say what changed for users and what you checked.

## Choose what to test

| Change | Checks |
| --- | --- |
| Backend rule or API | Run the affected classes. Run the full backend suite for shared code, module wiring or migrations. If record fields changed, run `node dev.mjs types` from the root and include the updated `web/src/core/records/names.ts`. |
| Web app | In `web`, run `npm run check` for type checking, unit tests and the build. For a changed user journey, start the full app and run its browser spec with `node dev.mjs e2e` and the spec filename. |
| Generator or kit | From the root, run `node --test cli/modulyard.test.mjs`. Use `node dev.mjs check-generator` with the kit name to build, test and start a generated copy. See the [first module tutorial](docs/contribute/first-module.md#6-add-it-to-a-kit-and-document-it) for the site data check. |
| Phone app | In `mobile`, run `flutter analyze` and `flutter test`. |
| Docs or public website | Open the changed links and check the steps against the app. For pages the site publishes, run `npm run check`, `npm run build` and `npm run check:release` in `site` after `npm ci`. |

The site build checks that each new guide under `docs/` is listed in `site/src/data/docs.ts`. It finds pages under `docs/modules/` automatically.

## Review and merge

Reviewers look for a focused change, a clear test or manual check, and docs that match the result. For backend work, check module boundaries, company permissions and [compatibility](docs/guide/7-versions.md). Add a new migration when a migration has already run.

GitHub runs the [Tests workflow](.github/workflows/tests.yml) on pull requests. Address review comments on the same branch. A maintainer reviews the change and merges it into `main` once review and checks are complete.

## Ask for help

Ask in the issue you are working on, or [open an issue](https://github.com/MasterBen00/modulyard/issues/new/choose) if there is none. Use [private reporting](SECURITY.md) for security problems. See the [code of conduct](CODE_OF_CONDUCT.md) for conduct reports.

Contributions are shared under the [MIT licence](LICENSE).
