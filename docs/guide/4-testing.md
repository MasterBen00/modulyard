# Testing

`node dev.mjs test` runs everything. Tests start the whole app once, with a real PostgreSQL in Docker, and use it the way a browser does. Put yours in `backend/app/src/test/java/com/modulyard`, and extend `IntegrationTest`.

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
