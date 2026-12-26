# Start in ten minutes

You will make your own app from Modulyard, open it, and add something of your own. You do not need to know Java or Vue for this page. Never used a terminal? Take [the slower guide](../using/1-set-up.md) instead.

## Before you begin

Install these two, and start Docker Desktop:

- Docker Desktop
- Node 24 or newer

`node cli/modulyard.mjs doctor` tells you if something is missing. To work on the code later you also need Java 25 or newer.

## 1. Make the app

In the Modulyard folder:

```powershell
node cli/modulyard.mjs new ../repair-desk --name "Repair Desk" --kit wholesale --country BD --package com.example.repairs
```

| Part | What it does |
|---|---|
| `../repair-desk` | the new folder, next to this one |
| `--name` | shown to people, in emails and on the sign-in page |
| `--kit` | a ready choice of modules, roles, shortcuts and a sample company. `node cli/modulyard.mjs kits` lists them |
| `--modules contacts,sales` | instead of a kit, or on top of one. Modules they need come along, and the command says why |
| `--country` | chosen first when someone signs up |
| `--package` | the Java package for your own code |
| `--brand "#0b6cff"` | the colour a new company starts with |

Leave everything out to be asked instead: `node cli/modulyard.mjs new`.

## 2. Start it

```powershell
cd ../repair-desk
```

```powershell
node dev.mjs full
```

The first start downloads and builds everything, so give it some minutes. It ends with the address of your app. Sign in as `owner@modulyard.test`. The password is `MODULYARD_SAMPLE_PASSWORD` in the file `.env`, made at random for this app only.

Look around. The sample company already bought, sold and was paid.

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
| `node dev.mjs test` | runs all tests |
| `node dev.mjs backup` | saves the database and files in `backups/` |
| `node dev.mjs restore backups/<folder> --yes` | puts them back |
| `node dev.mjs save-company <name or id>` | saves one company in a folder of its own |
| `node dev.mjs restore-company <folder> --yes` | puts that company back and leaves the others alone |
| `node dev.mjs down` | stops everything and keeps the data |
| `node dev.mjs` | shows every command |

Next: [build a module of your own](2-your-own-module.md).
