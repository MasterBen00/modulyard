# Testing

`node dev.mjs test` runs the backend and web tests, and those of the phone app when Flutter is installed. Browser tests have a command of their own, `node dev.mjs e2e`, and need the app running with `node dev.mjs full`. Backend tests start the whole app once, with a real PostgreSQL in Docker, and use it the way a browser does. Put yours in `backend/app/src/test/java/com/modulyard`, and extend `IntegrationTest`.

## Run only some tests

After a change in one module, run just its tests. It is much faster than everything. The tests are in `backend/app/src/test/java/com/modulyard`, and their names begin with the module, such as `ContactsTest`. You need Docker running and Java 25, but the app itself does not have to run.

In the `backend` folder, on Windows:

```powershell
.\mvnw.cmd verify "-Dtest=ContactsTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

On a Mac or Linux:

```shell
./mvnw verify -Dtest=ContactsTest -Dsurefire.failIfNoSpecifiedTests=false
```

`-Dtest=Contacts*` runs all that begin with that word, and `-Dtest=Store*Test,Website*Test` runs several groups.

## Compare the screens with the server

The screens say in TypeScript what they expect from each address, and the server decides what it sends. This compares the two, and names every place where they differ. Run it after you change what a page reads or what an endpoint answers.

In the `backend` folder, run `WebAnswersTest` as above. It writes down what the server answers. Then, in the `web` folder:

```shell
node check-answers.mjs
```

`node dev.mjs test` does both.

## Check that everybody can read a page

`web/e2e/readable.spec.ts` opens a page of each sort in light and dark and looks for pale text, fields without a name and small links. Add the address of your page to its list. A page of your own with `PageHeader` names itself in the browser tab; any other page calls `usePageTitle(() => 'My page')`.

## Keep it quick with much data

`BigCompanyTest` makes a company with 100,000 contacts, items, orders, invoices, tickets and tasks, and gives every list, some reports and Home a time limit. Add a line there for a list or report of your own that can grow large. Three habits keep most code quick:

- Ask the database once for all rows, not once for each row. `Stock.levels` and `Goods.levels` answer for many items at a time.
- Read a whole list with `records.each(...)`. Page after page takes longer with each page.
- Add an index that starts with `company_id` for every column you search or add up by.

In the web app, `useFirst` with `ShowMore.vue` draws the first rows of a long list and more on request.

## Run all backend tests

In the `backend` folder, on Windows:

```powershell
.\mvnw.cmd verify
```

On a Mac or Linux:

```shell
./mvnw verify
```

- It can take 15 minutes or more. Do not start a second one meanwhile, because they disturb each other.
- Your data is safe. The tests make their own database in Docker and remove it afterwards.
- `BUILD SUCCESS` at the end means that all passed. After `BUILD FAILURE`, the lines above it name the test and what it expected.

## Try a whole business year

Some mistakes show only after months: a rounding that adds up, a month end, a return of something bought at another price. Tests whose names end in `YearTest` live through a made-up year. On each day something is bought, sold, sent back or paid, and the morning work is done. The test writes down by itself what should come out, and compares it with the app at every month end.

`Mornings.live` goes through the days. In an app with Accounting, `BusinessYear` also checks every account and closes each month:

```java
try (var y = new BusinessYear(owner).everyDays(4)) {
    y.capital(1000);
    y.live(day -> {
        // Do something in the app, then say which accounts it moved.
        y.move("1100", "4000", 50);
    });
}
```

When the two differ, the message names the day and each account, with what it holds and what it should hold. One year takes about a minute.

## Let GitHub run the tests

GitHub can run them after every push, so you see when a change broke something. The file [tests.yml](https://github.com/MasterBen00/modulyard/blob/main/.github/workflows/tests.yml) of Modulyard shows how. A new app does not have this file. Copy only the parts `backend` and `web` into `.github/workflows/tests.yml` of your app, because the others test Modulyard itself.

The results are on the page **Actions** of your repository. To stop a run, open it and choose **Cancel workflow**. A failed test there does not change your app or your server.

## What you can use

| Helper | What it does |
|---|---|
| `signUp("Meghna Repairs")` | makes a new company in Bangladesh, and gives you its owner's browser. Every test can have its own, so tests never disturb each other |
| `addMember(owner, "Staff")` | invites a person with that role, and gives you their browser |
| `signIn(email)` | a second browser for the same person |
| `browser.get / post / put / delete / upload / download` | calls the app. `.ok()` expects success, `.is(422)` another status, `.body()` is the answer |
| `add(owner, "workshop.repair_job", Map.of(...))` | adds a record and gives its id (from `Fill`) |
| `owner.daily()` | does the work of the morning for that company |
| `Today.pretend(LocalDate.of(2030, 6, 3))` | makes it that day until it is closed. Use try-with-resources |
| `emailedToken(email)` | the secret part of the newest link emailed to someone. No email is really sent |
| `everything()` | reads the database as an administrator, to check what is really stored |

Payment, SMS and other services are pretend ones in tests, and never go outside.

## `Fill`

Every module has a class ending in `Fill` that adds at least one row to each of its tables. A shared test then checks for every table that a second company sees none of it. It fails when a table is empty, so add a row when you add a table.

## Browser tests

`node dev.mjs e2e` runs `web/e2e/*.spec.ts` against a started app, on a desktop and a phone size. Copy a short one, such as `contacts.spec.ts`, to begin.

## What to test

Test the rules you wrote, with one example you worked out by hand. The core already tests lists, forms, permissions, imports and history.
