# Set it up, step by step

You need a computer with Windows, macOS or Linux, about 15 GB of free disk space, and an internet connection for the first start.

**Do you already have the folder of your app?** Do step 1 if you have not yet, then go on with [step 4](#4-start-it).

**Do you only want to look around?** Install Docker Desktop, then get [try.yaml](https://modulyard.baniamin.com/try.yaml) and run `docker compose -f try.yaml up -d --wait` in the folder where it is. Open <http://localhost:8099> and sign in as `owner@modulyard.test` with the password `try-modulyard`. Nothing is built, and `docker compose -f try.yaml down -v` deletes it all again.

## 1. Install two free programs

| Program | What it is for | Get it |
|---|---|---|
| Node.js, version 24 or newer | runs the commands below | [nodejs.org](https://nodejs.org/) |
| Docker Desktop | runs the app and its database | [docker.com](https://www.docker.com/products/docker-desktop/) |

[Git](https://git-scm.com/downloads) is not needed now. You want it later, to keep versions of your app and to add modules.

The suggested choices in the installers are fine. Restart the computer if one of them asks for it.

Then **open Docker Desktop** and wait until it says that it is running. It has to be open whenever you use the app.

If Docker Desktop on Windows says that WSL is missing or old, open PowerShell as administrator, run `wsl --install`, and restart. If it says that virtualization is off, follow [Docker's own help](https://docs.docker.com/desktop/troubleshoot-and-support/troubleshoot/topics/).

## 2. Open a terminal

A terminal is a window where you type commands.

- **Windows:** open the Start menu, type `PowerShell`, press Enter.
- **Mac:** press Cmd and Space, type `Terminal`, press Enter.

Copy each command below into it and press Enter. Wait until one is finished before you start the next. If you had a terminal open while you installed the programs, close it and open a new one.

## 3. Make your app

Follow **one** of these: A, B or C. One command makes a folder with your own app in it. If it asks `Ok to proceed? (y)`, press Enter. If Windows says that running scripts is disabled, type `npx.cmd` instead of `npx`.

Would you rather be asked what you want? Then run only this:

```powershell
npx create-modulyard@latest
```

### A. Only one module

This example makes an app with just CRM:

```powershell
npx create-modulyard@latest my-crm --name "My CRM" --modules crm
```

```powershell
cd my-crm
```

`cd` means "go into this folder". Go on with [step 4](#4-start-it).

For another module, change `crm` to its name in this table. Parts it cannot work without are added by themselves.

| Module | Write | Comes with it |
|---|---|---|
| Accounting | `accounting` | Contacts, Items and prices |
| Assets and maintenance | `assets` | Contacts, Items and prices, Accounting |
| Bookings | `bookings` | Contacts, Items and prices, Accounting |
| Contacts | `contacts` | nothing |
| CRM | `crm` | Contacts |
| Delivery | `delivery` | Contacts |
| Documents and wiki | `documents` | nothing |
| Help desk | `helpdesk` | Contacts |
| HR | `hr` | Contacts |
| Items and prices | `catalogue` | Contacts |
| Learning | `learning` | Contacts, Items and prices |
| Manufacturing | `manufacturing` | Contacts, Items and prices, Accounting, Stock |
| Marketing | `marketing` | Contacts |
| Payroll | `payroll` | Contacts, Items and prices, Accounting, HR |
| Point of sale | `pos` | Contacts, Items and prices, Accounting |
| Projects | `projects` | Contacts, Items and prices, Accounting |
| Property | `property` | Contacts, Items and prices, Accounting |
| Purchasing | `purchasing` | Contacts, Items and prices, Accounting |
| Rental | `rental` | Contacts, Items and prices, Accounting |
| Reports | `reports` | nothing |
| Risk and compliance | `risk` | Contacts |
| Sales | `sales` | Contacts, Items and prices, Accounting |
| Stock | `inventory` | Contacts, Items and prices, Accounting |
| Subscriptions | `subscriptions` | Contacts, Items and prices, Accounting |
| Team chat | `chat` | nothing |
| Website and online store | `website` | Contacts, Items and prices, Accounting, Sales |

Two modules? Put a comma between them, without a space: `--modules crm,projects`. You can [add more later](#add-a-module-later).

![The CRM-only app: its menu has just CRM, Contacts and the settings](images/crm-only.webp)

### B. A ready kit

A kit is a set of modules, staff roles and sample data for one kind of business. This example is for a wholesale company:

```powershell
npx create-modulyard@latest my-wholesale --name "My Wholesale" --kit wholesale
```

```powershell
cd my-wholesale
```

Go on with [step 4](#4-start-it).

For another business, change `wholesale` to one of these:

| Kit | For |
|---|---|
| `wholesale` | distributors and importers |
| `retail` | shops, pharmacies and food counters |
| `online-shop` | brands that sell online |
| `agency` | software, design and consulting |
| `salon` | salons, studios and tutors |
| `courier` | parcel and local delivery |
| `factory` | garments, food and furniture |
| `rental` | cars, cameras, tools and clothes |
| `property` | homes, offices and markets |
| `training` | coaching and courses |
| `restaurant` | restaurants, cafés and catering |
| `hotel` | hotels, guest houses and hostels |
| `school` | schools, academies and training centres with classes |
| `gym` | gyms, studios and sports clubs |
| `repair-shop` | repairs of phones, computers, bicycles, cars and appliances |
| `field-service` | heating, cooling, electricity, plumbing, lifts and cleaning at the customer |
| `construction` | builders, contractors and renovation companies |
| `pharmacy` | pharmacies and dispensaries |
| `events` | theatres, conferences, clubs and organisers |
| `charity` | charities, food banks, clubs and places of worship |
| `car-workshop` | garages, tyre shops, van and motorcycle workshops |
| `farm` | fruit, vegetable and grain farms, greenhouses, dairy, eggs and livestock |
| `law-office` | law firms and solo lawyers, notaries and legal clinics |
| `laundry` | laundries, dry cleaners and linen services |
| `storage-rooms` | self storage houses, container yards and companies that keep goods for others |

Not sure? The [kit finder](https://modulyard.baniamin.com/kits/find/) asks a few questions. To add a module to a kit, put both in the command: `--kit wholesale --modules crm`.

Once your app is running, use [your kit's workflow and module guide](12-kits-and-modules.md).

![The home page of an app made from the wholesale kit](images/kit-home.webp)

### C. The whole app

This makes an app with every module:

```powershell
npx create-modulyard@latest my-business --name "My Business" --all
```

```powershell
cd my-business
```

### Without the sample company

The command asks if you want a sample company. It is full of made-up data, so you can try things. Press Enter for yes, or type `n` for an empty app.

To skip the question and get an empty app, add `--empty` to any of the commands above:

```powershell
npx create-modulyard@latest my-shop --kit retail --empty
```

The kit's staff roles are still there.

## 4. Start it

In the folder of your app:

```powershell
node dev.mjs full
```

The first start downloads and builds everything. This can take many minutes. It is ready when you see a line such as:

```text
My CRM is running: http://localhost:45688
```

## 5. Sign in

Did you make the app with `--empty`? Then open that address, choose **Create an account**, and fill in yourself and your company. You are signed in at once, and can go to [Your first day](2-first-day.md).

Otherwise:

1. **Open that address** in your browser. Your number may be another one, because each app gets its own.
2. **Email:** `owner@modulyard.test`
3. **Password:** it was made for you, in a file called `.env` in the folder of your app. This shows it:

   Windows:

   ```powershell
   Select-String SAMPLE_PASSWORD .env
   ```

   Mac or Linux:

   ```shell
   grep SAMPLE_PASSWORD .env
   ```

   Copy everything after the `=` sign.

You are now in a **sample company** with made-up customers and documents. Try anything here. When you are ready for your own, go to [Your first day](2-first-day.md).

## 6. Stop, start again, remove

Run these in the folder of your app.

| To | Run |
|---|---|
| stop the app and keep the data | `node dev.mjs down` |
| start it again, much faster now | `node dev.mjs full` |
| save a copy of all data | `node dev.mjs backup` |
| delete **all data** of this app for good | `node dev.mjs reset --yes` |

Opened a new terminal? Go into the folder first, for example `cd my-crm`.

## Add a module later

This needs [Git](https://git-scm.com/downloads). Your app needs to be in git, and have no unsaved changes there, so you can always go back. The first time only, in the folder of your app:

```powershell
git init
```

```powershell
git add .
```

```powershell
git commit -m "My app"
```

Then see what would change. The command downloads what it needs:

```powershell
node cli/modulyard.mjs add-module projects
```

Run the same command with `--apply` at the end to do it, and start the app again with `node dev.mjs full`. More is in [Change an app](../guide/6-change-an-app.md).

## Good to know

- **Give each app a different name.** Two apps with the same `--name` share one place in Docker, and starting the second stops the first.
- **Only your computer can open it.** Other people cannot reach a `localhost` address. For a team, [put it on a server](../guide/9-on-a-server.md) or [host it without Docker](../guide/10-without-docker.md).
- **Emails do not leave your computer.** The start message shows an address for "Test emails", where you can read them. When you are ready for real ones, [connect a mail service](../guide/11-email.md).
- **Keep `.env` private.** It holds the passwords of your app.

## Something went wrong

| What you see | What to do |
|---|---|
| `node`, `npx`, `git` or `docker` "is not recognized" or "not found" | Install it, then close the terminal and open a new one |
| "running scripts is disabled on this system" | Type `npx.cmd` instead of `npx` |
| "Docker is not running", "Cannot connect to the Docker daemon", or something about `docker_engine` | Open Docker Desktop and wait until it is running |
| "Another program uses this port", or "port is already allocated" | Stop that program. Or open `.env`, change the port, such as `WEB_PORT=8090`, and start again |
| "This part did not start" | The lines above it say why. Often the last one that starts with "Caused by" names the reason |
| An error with "429" or "timeout" | A download server is busy, also after the app tried some times by itself. Wait some minutes and run the same command again. What is done already is kept |
| It stops halfway through the first start | Check the internet connection and the free disk space, then run the same command again |
| The password is not accepted | Copy it from the `.env` in the folder of **this** app, without a space at the end |
| Anything else | Run `node cli/modulyard.mjs doctor`, or see [Windows help](https://modulyard.baniamin.com/how-it-works/windows/) |

Still stuck? [Open an issue](https://github.com/MasterBen00/modulyard/issues) and say what you did and what you saw. Never paste your `.env`.

Next: [Your first day](2-first-day.md)
