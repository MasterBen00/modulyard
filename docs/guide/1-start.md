# Start in ten minutes

You will make your own app from Modulyard, open it, and add something of your own. You do not need to know Java or Vue for this page. Never used a terminal? Take [the slower guide](../using/1-set-up.md) instead.

**Do you already have the folder of your app?** Go on with [step 2](#2-start-it).

## Before you begin

Install these, and start Docker Desktop:

- Docker Desktop
- Node 24 or newer
- Git, to keep versions of your code
- Java 25 or newer, only to [work on the code](#work-on-the-code)

## 1. Make the app

```powershell
npx create-modulyard@latest wholesale-desk --name "Wholesale Desk" --kit wholesale --country BD --package com.example.wholesale
```

| Part | What it does |
|---|---|
| `wholesale-desk` | the new folder |
| `--name` | shown to people, in emails and on the sign-in page |
| `--kit` | a ready choice of modules, roles, shortcuts and a sample company. `npx create-modulyard@latest kits` lists them |
| `--modules contacts,sales` | instead of a kit, or on top of one. Modules they need come along, and the command says why |
| `--all` | every module |
| `--empty` | no sample companies. The first person chooses **Create an account** |
| `--country` | chosen first when someone signs up |
| `--package` | the Java package for your own code |
| `--brand "#0b6cff"` | the colour a new company starts with |

Leave everything out to be asked instead: `npx create-modulyard@latest`.

In the folder of the app, `node cli/modulyard.mjs doctor` tells you if something on your computer is missing.

## 2. Start it

```powershell
cd wholesale-desk
```

```powershell
node dev.mjs full
```

The first start downloads and builds everything, so give it some minutes. It ends with the address of your app. Sign in as `owner@modulyard.test`. The password is `MODULYARD_SAMPLE_PASSWORD` in the file `.env`, made at random for this app only. An app made with `--empty` has no such account: choose **Create an account**.

Look around. The sample company already bought, sold and was paid.

## Which folder do I work in?

In the folder of **your app**, such as `wholesale-desk`. Everything is in there: the server, the web app, the phone app and these guides. You do not need the code of Modulyard itself.

Your app is a complete project of its own. Put it in your own git repository before you change anything:

```powershell
git init
```

```powershell
git add .
```

```powershell
git commit -m "My app"
```

| To change | Work in |
|---|---|
| your own features, on the server side | `backend/modules/<your module>` |
| your own screens | `web/src/modules/<your module>` |
| the modules that came along | the same two folders. It works, but upgrades are easier if you put your code in a module of your own |

You make your own module in step 4 below. Commit the folder `.modulyard` too, because upgrades need it. The file `.env` holds passwords and stays out of git by itself.

## Work on the code

`node dev.mjs full` builds everything in Docker. While you change code it is easier to run the parts separately, because changes of screens then show at once. Stop `full` first:

```powershell
node dev.mjs down
```

```powershell
node dev.mjs up
```

```powershell
node dev.mjs backend
```

Leave that running. In a second terminal, in the same folder:

```powershell
node dev.mjs web
```

| Command | What it runs |
|---|---|
| `up` | the database, files, test mail and PDF services, in Docker |
| `backend` | the server, in Java |
| `web` | the web app, at the address it shows |
| `phone` | the phone app. Needs Flutter |

After a change in Java code, stop `backend` with Ctrl+C and start it again. If you never ran `full`, add the sample company once with `node dev.mjs sample-data`. Your app has a page with all of this and its own addresses: `docs/RUN.md`.

## 3. Change something without code

- **Settings, Company:** name, logo, colour, and how papers look.
- **Settings, Custom fields:** add "Shop size" to contacts. It appears in the form, list, filters, imports and the API at once.
- **Settings, Roles:** choose what a seller may see.

## 4. Add something of your own

```powershell
node cli/modulyard.mjs module workshop --title Workshop --record "Repair job" --fields "customer:link(contacts.contact), promised on:date, price:money, state:choice(New|In work|Done)!, notes:long"
```

```powershell
node dev.mjs full
```

There is now a Workshop menu with repair jobs. It has a list, form, search, filters, import and export, history, files, comments, permissions and an API, and tests that prove other companies cannot see it.

## 5. Everyday commands

| Command | What it does |
|---|---|
| `node dev.mjs test` | runs the backend and web tests |
| `node dev.mjs backup` | saves the database and files in `backups/` |
| `node dev.mjs restore backups/<folder> --yes` | puts them back |
| `node dev.mjs save-company <name or id>` | saves one company in a folder of its own |
| `node dev.mjs restore-company <folder> --yes` | puts that company back and leaves the others alone |
| `node dev.mjs down` | stops everything and keeps the data |
| `node dev.mjs` | shows every command |

Next: [build a module of your own](2-your-own-module.md).
