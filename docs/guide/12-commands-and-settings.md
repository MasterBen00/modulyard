# Commands and settings

Everything you can run, and everything you can set. Run commands in the folder of your app.

## Run the app

| Command | What it does |
|---|---|
| `node dev.mjs full` | Build and start everything in Docker |
| `node dev.mjs down` | Stop everything and keep the data |
| `node dev.mjs up` | Start only the database, files, mail and PDF services |
| `node dev.mjs backend` | Run the backend on this computer. Needs `up` |
| `node dev.mjs web` | Run the web app, which shows your changes at once. Needs `backend` |
| `node dev.mjs phone` | Run the phone app on a phone or emulator. Needs Flutter |
| `node dev.mjs phone-key` | Make the key that signs your Android app, once. Needs Java |
| `node dev.mjs phone-build` | Build the Android app as a file people can install. Needs Flutter and the key |
| `node dev.mjs sample-data` | Add the sample companies |
| `node dev.mjs test` | Run the tests |
| `node dev.mjs e2e` | Run the browser tests. Needs `full` |
| `node dev.mjs types` | Write the TypeScript names of all records and fields again |

## Save and put back

| Command | What it does |
|---|---|
| `node dev.mjs backup` | Save the database and files in a folder |
| `node dev.mjs restore <folder> --yes` | Put a backup back. It replaces all data you have now |
| `node dev.mjs save-company <name>` | Save one company |
| `node dev.mjs restore-company <folder> --yes` | Put one company back and leave the others alone |
| `node dev.mjs reports-copy` | Let reports read from a copy of the database. `reports-copy off` stops it |
| `node dev.mjs reset --yes` | **Delete all local data** |

## Make and change an app

| Command | What it does |
|---|---|
| `npx create-modulyard@latest` | Make a new app. It asks what you want |
| `node cli/modulyard.mjs doctor` | Say what is missing on this computer |
| `node cli/modulyard.mjs kits` | Show the ready kits |
| `node cli/modulyard.mjs upgrade` | Show what the latest version would change. `--apply` does it |
| `node cli/modulyard.mjs add-module rental` | Show what adding a module would change. `--apply` does it |
| `node cli/modulyard.mjs remove-module rental` | The same for taking one out. `--drop-data` also deletes its data |
| `node cli/modulyard.mjs module workshop --title Workshop --record "Repair job"` | Make a module of your own |
| `node cli/modulyard.mjs record workshop "Spare part"` | Add a record to your module |
| `node cli/modulyard.mjs describe "I need a module for car parking"` | Let an AI plan a module, look at the plan, and make it. See [the tutorial](2-your-own-module.md#or-describe-it) |
| `node cli/modulyard.mjs connector workshop "Bright SMS" --kind sms` | Begin a connection to an outside service |
| `node cli/modulyard.mjs directory` | See what people share in [the gallery](8-share-a-module.md#the-gallery), and what fits this app |
| `node cli/modulyard.mjs describe --plan parking` | Take a plan of the gallery, look at it, and make the module |
| `node cli/modulyard.mjs share plan.json --by yourname --group Services` | Make an entry for the gallery |
| `node cli/modulyard.mjs pack-module workshop --version 1.0.0 --key ../my-key.pem` | Pack a module for others |
| `node cli/modulyard.mjs install-module <file>` | Put in a module that somebody packed |

What a new app takes: `--name`, `--kit`, `--modules contacts,sales`, `--all`, `--empty` for no sample companies, `--country BD`, `--brand #0b6cff` and `--package com.example.repairs`.

## Look after a server

With Docker, begin with `bash deploy/server.sh`. Without it, begin with `sudo bash deploy/plain.sh`.

| Then | What it does |
|---|---|
| `setup app.example.com` | Make `deploy/server.env` with new passwords |
| `start` | Build and start. Run it again after changing `server.env` |
| `update` | Save a backup, then build and start the new version |
| `backup` | Save the database and files. `--tidy` deletes old backups |
| `restore <folder> --yes` | Put a backup back |
| `status` | Show what runs |
| `logs backend` | Show what it writes |
| `stop` | Stop it and keep the data |
| `carry person@server` | Build on this computer and send the result. Only with Docker |

## Settings on your own computer

They are in `.env`. Start the app again after a change.

| Setting | Meaning |
|---|---|
| `WEB_PORT` | Where you open the app: `http://localhost:<port>` |
| `MAIL_PORT` | Where you read the test emails |
| `BACKEND_PORT`, `DB_PORT`, `FILES_PORT`, `FILES_CONSOLE_PORT`, `SMTP_PORT`, `PDF_PORT` | The ports of the other parts. Change one when another program uses it |
| `MODULYARD_SAMPLE_PASSWORD` | The password of the sample companies |
| `MODULYARD_OPERATORS` | Who may open the page **Operator**. Several addresses with a comma between |
| `MODULYARD_SMTP_HOST` and what goes with it | A real mail service. See [Send real email](11-email.md) |
| `DB_CONNECTIONS` | How many connections to the database, 20 to begin with |
| `TEXT_LANGUAGES` | More languages for reading scans, such as `deu fra ben` |
| `MODULYARD_SECRET_KEY` | Protects stored secrets, such as two-step login. **Never change it**, and keep it with your backups |

## Settings on a server

They are in `deploy/server.env`. Run `start` again after a change.

| Setting | Meaning |
|---|---|
| `WEB_URL` | Where people open the app, such as `https://app.example.com`. All links in emails begin with it |
| `SITE_HOSTS` | The same name, and any others that lead here |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_SECURITY`, `MAIL_FROM` | Your mail service. See [Send real email](11-email.md) |
| `SIGN_UP_OPEN` | May anybody make an account and a company? Set it to `false` after you made yours |
| `OPERATORS` | Who may open the page **Operator** |
| `BACKEND_MEMORY` | How much memory the backend may use, such as `2g` |
| `DB_CONNECTIONS` | How many connections to the database. The database allows 100 in all |
| `TEXT_LANGUAGES` | More languages for reading scans |
| `KEEP_BACKUP_DAYS` | How long `backup --tidy` keeps backups |
| `HTTP_PORT`, `HTTPS_PORT` | Other ports, when a web server is there already. Only with Docker |
| `LEARNING_PLAY_URL` | A second address for bought courses |
| `MAP_TILES_URL`, `MAP_FIND_URL`, `MAP_CREDIT` | Streets under the maps, and a service that finds addresses. See [Contacts](https://modulyard.baniamin.com/docs/modules/contacts-catalogue/) |
| `DELIVERY_ROUTING_URL` | An OSRM service that knows roads, for arrival times of deliveries |
| `CALL_FINDERS`, `CALL_RELAYS`, `CALL_RELAY_SECRET` | Help calls in team chat between different networks. See [Team chat](https://modulyard.baniamin.com/docs/modules/team-chat/) |
| `MODULYARD_SECRET_KEY` and the passwords | Made by `setup`. Leave them, and keep a copy in a safe place |

Everything else, such as currency, tax, roles and numbering, is set in the app itself, under **Settings**.
