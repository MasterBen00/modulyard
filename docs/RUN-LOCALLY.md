# Run Modulyard on your computer

New to this? [Set it up, step by step](using/1-set-up.md) explains every step.

There are two ways. To try the app, use [everything in Docker](#everything-in-docker). To change the code, use [live reload](#work-on-the-code).

Run all commands in the `modulyard` folder, unless a step says otherwise. On a Mac or Linux they are the same.

## What to install

| Program | Needed for |
|---|---|
| [Git](https://git-scm.com/downloads) | downloading the code |
| [Docker Desktop](https://www.docker.com/products/docker-desktop/) | everything. Start it before you run a command |
| [Node 24 or newer](https://nodejs.org/) | everything |
| Java 25 or newer (a JDK, such as [Temurin](https://adoptium.net/)) | working on the backend, and running its tests |
| [Flutter](https://docs.flutter.dev/get-started/install) | the phone app |
| Google Chrome | the browser tests of the public website |

Maven does not have to be installed. This tells you if something is missing:

```powershell
node cli/modulyard.mjs doctor
```

## Everything in Docker

```powershell
node dev.mjs full
```

The first start downloads and builds everything, so it takes some minutes. Later starts are faster. It also adds two sample companies, Bright Studio and Harbour Wholesale.

1. Open http://localhost:8088
2. Sign in as `owner@modulyard.test`. The password is `MODULYARD_SAMPLE_PASSWORD` in the file `.env`, which the first start makes for you.
3. Change the company at the top left.

After you change code, run `node dev.mjs full` again. It builds what changed and keeps your data.

Stop everything, and keep the data:

```powershell
node dev.mjs down
```

## Work on the code

Here the database and the other services run in Docker, and the backend and the web app run directly on your computer. Changes to the web app show at once.

If `full` is running, stop it first with `node dev.mjs down`: both use port 8080.

```powershell
node dev.mjs up
```

The first time, add the sample companies. Skip this if you ran `full` before.

```powershell
node dev.mjs sample-data
```

Start the backend and leave it running:

```powershell
node dev.mjs backend
```

In a second terminal, start the web app:

```powershell
node dev.mjs web
```

Open http://localhost:5173 and sign in as above. After a change in Java code, stop the backend with Ctrl+C and start it again.

## The public website

The pages for visitors are a project of their own in `site`. It does not need Docker or the app.

```powershell
cd site
```

```powershell
npm ci
```

```powershell
npm run dev
```

`npm ci` is needed only the first time. `npm run dev` prints the address, normally http://localhost:4321. To choose the port yourself:

```powershell
npm run dev -- --port 4328
```

More is in the [README of the site](../site/README.md).

## The phone app

Start the app with `node dev.mjs full`, start an emulator or connect a phone, then:

```powershell
node dev.mjs phone
```

The address to enter in the phone app is in its [README](../mobile/README.md#run-it).

## Addresses

| What | Address |
|---|---|
| App, with `full` | http://localhost:8088 |
| App, with `web` | http://localhost:5173 |
| Emails the app sent | http://localhost:8025. Nothing leaves your computer |
| File storage console | http://localhost:9001 |
| Database | `localhost:5440`, database `modulyard` |

The ports and the random passwords are in `.env`. Everything can be reached from this computer only. Never share `.env` or put it in git.

## All commands

| Command | What it does |
|---|---|
| `node dev.mjs full` | Builds and starts everything in Docker, with sample data |
| `node dev.mjs up` | Starts only the database, files, mail and PDF services |
| `node dev.mjs backend` | Runs the backend on this computer. Needs `up` and Java |
| `node dev.mjs web` | Runs the web app with live reload. Needs `backend` |
| `node dev.mjs phone` | Runs the phone app. Needs Flutter |
| `node dev.mjs phone-key` | Makes the key that signs the Android app, once. Needs Java |
| `node dev.mjs phone-build` | Builds the Android app as a file people can install. Needs Flutter and the key |
| `node dev.mjs sample-data` | Adds the sample companies. Safe to repeat. Needs `up` and Java |
| `node dev.mjs test` | Runs the backend, web and generator tests, and those of the phone app when Flutter is installed. Needs Docker and Java. Browser tests are `e2e` |
| `node dev.mjs e2e` | Runs the browser tests against `full`. Add a file name to run only that one |
| `node cli/bad-day.mjs` | Makes an app, sells without a pause, and stops the database and the server, fills the disk, cuts the power and puts a backup back. Then every sale, the books and the stock must agree. Takes 5 minutes |
| `node dev.mjs check-generator` | Makes new apps from the kits, tests, starts and removes them. Takes long |
| `node dev.mjs check-update 0.3.0` | Makes an app from that release, fills it, updates it and compares all data. Add a kit's name to take only its modules |
| `node dev.mjs types` | Writes the TypeScript names of all records and fields again |
| `node dev.mjs backup` | Saves the database and files in `backups/` |
| `node dev.mjs restore <folder> --yes` | Puts a backup back. **This replaces all data you have now** |
| `node dev.mjs save-company <name or id>` | Saves one company in a folder of its own |
| `node dev.mjs restore-company <folder> --yes` | Puts that company back and leaves the others alone |
| `node dev.mjs reports-copy` | Makes a second database that follows the main one, so heavy reports do not slow down work. `off` removes it |
| `node dev.mjs down` | Stops everything and keeps the data |
| `node dev.mjs reset --yes` | Stops everything. **This deletes all local data** |

The browser tests leave made-up records in the sample companies.

## When something goes wrong

| What you see | What to do |
|---|---|
| "Cannot connect to the Docker daemon", or a missing `docker_engine` pipe | Start Docker Desktop and wait until it says it is running |
| "port is already allocated" or "address already in use" | Another program uses that port. Change it in `.env`, for example `WEB_PORT=8090`, and start again. If it is port 8080, `full` and `backend` may both be running |
| The page does not open after `full` | `docker compose --profile full ps` shows what runs, `docker compose logs backend` shows why the backend stopped |
| The password is not accepted | Copy `MODULYARD_SAMPLE_PASSWORD` from the `.env` in this folder. Each generated app has a `.env` of its own |
| `node dev.mjs backend` cannot find Java, or says the version is wrong | Run `java -version`. It must be 25 or newer |
| The database refuses the password after `.env` was deleted | The data still has the old passwords. Put the old `.env` back. If you do not need the data, use `node dev.mjs reset --yes` and start again |
| An email did not arrive | Look at http://localhost:8025. Local emails stay there |

## Next

- [Start in ten minutes](guide/1-start.md): make an app of your own with the generator
- [Testing](guide/4-testing.md): which tests there are and how to write one
- [Put it on a server](guide/9-on-a-server.md)
- [Host it without Docker](guide/10-without-docker.md)
