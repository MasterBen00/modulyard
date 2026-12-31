# Starter tasks

Check for an open issue or pull request before you start. Each task below has a current behaviour or a test gap you can check in the named files. Use the [contribution guide](https://github.com/MasterBen00/modulyard/blob/main/CONTRIBUTING.md) for setup and test commands.

## 1. Point readers to the country rules

- **Files.** `docs/ARCHITECTURE.md` and the code it should point to, `backend/modules/hr/src/main/java/com/modulyard/hr/internal/BangladeshStart.java` and `backend/modules/payroll/src/main/java/com/modulyard/payroll/internal/Start.java`.
- **Done.** Replace the reference to `backend/countries/bd/`, which is absent, with pointers to where HR and Payroll set up their Bangladesh rules.
- **Test.** Open both paths from the updated guide and check that each file does the job the guide describes.

## 2. Say which tests the local command runs

- **Files.** `docs/RUN-LOCALLY.md`, `docs/guide/4-testing.md` and `dev.mjs`.
- **Done.** Fix the two guides. The local setup table lists phone tests without a condition, and the testing guide says the command runs everything. Explain that `test()` runs the phone checks only when Flutter is available and that browser tests have a separate command.
- **Test.** Compare the revised wording with `test()`, `hasFlutter()` and `e2e()` in `dev.mjs`.

## 3. Reject impossible dates in calendar links

- **Files.** `web/src/modules/bookings/times.ts`, `web/src/modules/bookings/times.test.ts` and `web/src/modules/bookings/CalendarPage.vue`.
- **Done.** Make `isDay` check the date as well as its shape. Today it accepts `2027-02-30` and the calendar uses that value from the address. A bad date should use the calendar's existing fallback.
- **Test.** Add cases for `2027-02-30`, `2027-13-01` and the valid leap day `2028-02-29`. Run `npm run test` in `web`. Open `/bookings/calendar?day=2027-02-30` while signed in and check that the calendar opens on today.

## 4. Keep recents usable when storage is full

- **Files.** `web/src/core/recents.ts` and `web/src/core/recents.test.ts`.
- **Done.** `opened` updates the list in memory but a failed storage write still throws. Keep the list usable for the current session when the browser refuses to write it.
- **Test.** Make `Storage.setItem` fail in a unit test. Check that `opened` returns normally and the page still appears in `recentsOf`. Run `npm run test` in `web`.

## 5. Skip captions with invalid seconds

- **Files.** `web/src/modules/learning/captions.ts` and `web/src/modules/learning/captions.test.ts`.
- **Done.** Skip a cue with a seconds field of 60 or more. The current parser accepts two digits without checking their range and can turn malformed text into a different time.
- **Test.** Put a cue from `00:60.000` to `01:02.000` before a valid cue in a WebVTT fixture. Check that only the valid cue is returned. Run `npm run test` in `web`.

## 6. Keep the map ruler short at close zoom

- **Files.** `web/src/core/ui/map.ts`, `web/src/core/ui/map.test.ts` and `web/src/core/ui/PlaceMap.vue`.
- **Done.** The ruler aims to fit within one quarter of the map. At zoom 18 near the equator, the smallest current option is about 84 pixels, wider than a quarter of a 320-pixel map. Add a shorter distance so the ruler can fit.
- **Test.** Add that case alongside the existing ruler test. Check that the bar fits within 80 pixels and represents a positive distance. Run `npm run test` in `web`.

## 7. Let a user retry the same import file

- **Files.** `web/src/core/records/ImportPage.vue`, `web/src/core/ui/FileButton.vue` and `web/e2e/records.spec.ts`.
- **Done.** The import page keeps the selected file in the input after an error. Clear the selection so choosing the same file again starts a fresh upload. The record attachment handler in `web/src/core/records/FileInput.vue` already clears its input after an upload attempt.
- **Test.** In the browser spec, have the first upload of a sample CSV fail and check that the file input is empty after the error. Choose the same file again in the browser and check that it uploads and shows the column matching screen.

## 8. Run the scanner tests with the generator checks

- **Files.** `cli/scan-folder.test.mjs`, `dev.mjs` and `.github/workflows/tests.yml`.
- **Done.** The scanner already has a test with a stand-in for uploads. The local test runner and GitHub's generator job currently select only `cli/modulyard.test.mjs`. Include the scanner test in both.
- **Test.** Run the updated Node test invocation on its own. The output should include the generator tests and the scanner test named “sends a file once it has stopped growing, and never loses one”.

## 9. Check what a kit copies into a new app

- **Files.** `cli/modulyard.mjs`, `cli/modulyard.test.mjs` and `kits/agency.json`.
- **Done.** The kit test named “every kit names modules that exist, and leaves its roles and shortcuts in the app” checks roles and country but never reads the copied shortcuts or sample list. Assert that the shortcuts in `web/src/app.json` and the samples in `backend/app/src/main/resources/kit.json` match the selected kit in each generated copy.
- **Test.** Run `node --test cli/modulyard.test.mjs`. Check that the new assertions would fail if one shortcut or sample company were dropped during generation.

## 10. Cover form errors and retries with a unit test

- **Files.** `web/src/core/ui/form.ts`, `web/src/core/api.ts` and a new `web/src/core/ui/form.test.ts`.
- **Done.** There is no unit test for `useForm`. Cover a rejected `Problem` with field messages, then a successful retry. Check that the first result is false, the retry clears both error states, and `busy` goes back to false.
- **Test.** Run `npm run test` in `web`. Use a rejected promise in the test. No backend is needed.

## 11. Test money with different decimal counts

- **Files.** `web/src/core/format.ts` and `web/src/core/format.test.ts`.
- **Done.** The money tests only use a company with BDT. Cover explicit currency codes with zero and three decimal places, including the code shown next to the amount.
- **Test.** Format `12` in JPY and `12.5` in KWD. Expect `JPY 12` and `KWD 12.500` using the same company fixture. Run `npm run test` in `web`.

## 12. Cover the saved form layout limit

- **Files.** `backend/platform/src/main/java/com/modulyard/platform/internal/records/FormLayouts.java` and `backend/app/src/test/java/com/modulyard/FormLayoutTest.java`.
- **Done.** The API refuses more than 500 layout parts. The existing test covers required fields, headings and permissions but leaves this limit unchecked. Save a valid layout, send 501 parts, and check that the API returns 422 and keeps the saved layout.
- **Test.** Use the [single-class backend test command](../guide/4-testing.md#run-only-some-tests) with `FormLayoutTest`.
