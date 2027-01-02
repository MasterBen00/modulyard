<div align="center">

<img src="site/public/logo.svg" alt="" width="72" height="72">

# Modulyard

**The open source business suite you can turn into your own app.**

Sales, stock, accounting, projects, staff and 36 more modules that work together.<br>
Use it as it is, or generate your own app with only the parts you need.

[Website](https://modulyard.baniamin.com) · [Try a sale in the browser](https://modulyard.baniamin.com/demo/) · [New here? Start with this](docs/using/README.md) · [All modules](https://modulyard.baniamin.com/modules/)

[![Tests](https://github.com/MasterBen00/modulyard/actions/workflows/tests.yml/badge.svg)](https://github.com/MasterBen00/modulyard/actions/workflows/tests.yml)
[![MIT licence](https://img.shields.io/badge/licence-MIT-045ede)](LICENSE)
![Java 25](https://img.shields.io/badge/Java-25-045ede)
![Vue 3](https://img.shields.io/badge/Vue-3-045ede)

<a href="https://modulyard.baniamin.com/#video"><picture><source media="(prefers-reduced-motion: reduce)" srcset="docs/images/demo-still.webp"><img src="docs/images/demo.webp" alt="A quote becomes an order, a delivery, an invoice and a payment" width="100%"></picture></a>

[Watch the whole video, with a voice and subtitles](https://modulyard.baniamin.com/#video)

</div>

| | |
|---|---|
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/deals-dark.webp"><img src="docs/images/deals.webp" alt="Deals on a board by stage, with what each is worth" width="100%"></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/rental-dark.webp"><img src="docs/images/rental.webp" alt="Rental calendar with reservations and a yearly service" width="100%"></picture> |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/dispatch-dark.webp"><img src="docs/images/dispatch.webp" alt="The dispatch board: jobs to plan, a map with the routes of two drivers, and their stops" width="100%"></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/invoices-dark.webp"><img src="docs/images/invoices.webp" alt="Invoices with what is still open" width="100%"></picture> |

## Why Modulyard

- **All of it is free.** Every module is here, under the MIT licence. It stays free, with no fee for each person. Paid [setup and hosting](https://modulyard.baniamin.com/get-help/) are there if you want them.
- **Make it your own app.** One command gives you a separate project with your name, your modules and your own code beside ours. Later updates leave your code alone.
- **Runs on your server.** One script sets up HTTPS, backups and updates.
- **Works without internet** where it matters: the till, the driver's route, stock counts and site checks.
- **Bring your data** from your old software or spreadsheets.

## What is in it

| Part | Modules |
|---|---|
| Sell | CRM, sales, point of sale, website and online store, marketing, subscriptions |
| Stock and supply | Catalogue, inventory, purchasing, manufacturing, delivery |
| Services | Projects, bookings, rental, property, help desk, assets and maintenance |
| For one trade | Restaurant, hotel, school, gym, repair shop, field service, construction, pharmacy, events and tickets, charity, car workshop, farm, law office, laundry, storage for others |
| Money | Accounting, reports, risk and compliance |
| People | HR, payroll, learning |
| Work together | Contacts, documents and wiki, team chat, automation, AI helper, your own AI assistant (MCP) |

Starter kits choose the modules, roles and sample data for you: wholesale, retail, online shop, agency, salon, courier, factory, rental, property, training, restaurant, hotel, school, gym, repair shop, field service, construction, pharmacy, events and tickets, charity, car workshop, farm, law office, laundry and storage for others.

**What is not there yet.** This is a first version. Outside services need your own account. Stripe, SSLCommerz, Twilio, WhatsApp, EasyPost, Enable Banking, eBay, Stripe Terminal, and Google and Microsoft calendars are built in, but were tested with stand-ins and not with live accounts. Only payments with Stripe and SSLCommerz were also tried with their real test services. Banks outside Europe and card terminals of other companies need a [connector of your own](docs/modules/21-connections.md#what-is-ready-and-what-you-bring). The phone app has been built for Android only. Have an accountant check the tax and payroll rules for your country before you rely on them. The open points are the unticked lines in [docs/modules/](docs/modules/).

## Look around first

You need only [Docker Desktop](https://www.docker.com/products/docker-desktop/), running. This starts everything with sample companies, from ready images:

```shell
curl -fLO https://modulyard.baniamin.com/try.yaml
docker compose -f try.yaml up -d --wait
```

Open <http://localhost:8099> and sign in as `owner@modulyard.test` with the password `try-modulyard`. Emails land in <http://localhost:8098>. To delete it all again: `docker compose -f try.yaml down -v`.

This is only for a look, because everybody knows its passwords. For real work make your own app.

## Make your own app

You need [Node 24 or newer](https://nodejs.org/), and [Docker Desktop](https://www.docker.com/products/docker-desktop/) running.

```shell
npx create-modulyard@latest
```

It asks for a name and what you want in it: a ready kit, single modules, or everything. You can also say it at once:

```shell
npx create-modulyard@latest my-shop --kit retail
```

Then start it:

```shell
cd my-shop
node dev.mjs full
```

The first start downloads and builds everything, so it takes some minutes. It ends with the address of your app. Sign in as `owner@modulyard.test`. The password is `MODULYARD_SAMPLE_PASSWORD` in the file `.env`, which is made for you.

Your app is a separate project with its own name, passwords, ports and database. Its README and `docs` folder explain how to use it, run its parts separately, add your own features, update it and put it on a server.

**Never used a terminal?** Follow [Set it up, step by step](docs/using/1-set-up.md). In Windows PowerShell, type `npx.cmd` if it says that running scripts is disabled.

## Work on Modulyard itself

Only for changing Modulyard, not for making an app:

```shell
git clone https://github.com/MasterBen00/modulyard.git
cd modulyard
node dev.mjs full
```

Then open http://localhost:8088. `node dev.mjs down` stops it and keeps the data. **[Run it on your computer](docs/RUN-LOCALLY.md)** has the rest: live reload, the website, the phone app, all commands and addresses, and help when something goes wrong.

## What is in this folder

| Folder | What it is |
|---|---|
| `backend` | The server, in Java with Spring Boot: the core and one folder for each module |
| `web` | The web app, in Vue |
| `mobile` | The [phone app](mobile/README.md), in Flutter |
| `site` | The [public website](site/README.md), in Astro |
| `cli`, `kits` | The generator and the starter kits |
| `create` | The `npx create-modulyard` command |
| `clients` | [Packages for other programs](clients/README.md), with those for Zapier and n8n |
| `deploy` | What runs the app on a server |
| `docs` | The guides below |

## Documentation

**For people who use the app**

| Read | To |
|---|---|
| [New here?](docs/using/README.md) | choose where to start |
| [Set it up](docs/using/1-set-up.md) | install it with one module, a ready kit, or everything |
| [Upgrade Modulyard](docs/using/13-upgrade.md) | back up and update your existing app |
| [Your first day](docs/using/2-first-day.md) | make your company, buy, sell and get paid |
| [Kit workflows and module guide index](docs/using/12-kits-and-modules.md) | learn each kit, find module instructions, and see provider requirements |
| [How to do the everyday jobs](docs/using/README.md#how-to-do-the-everyday-jobs) | use each module |
| [Word list](docs/using/10-words.md) | look up a word |

**For developers**

| Read | To |
|---|---|
| [Run it on your computer](docs/RUN-LOCALLY.md) | start, develop and fix problems locally |
| [Start in ten minutes](docs/guide/1-start.md) | make your own app with the generator |
| [A module of your own](docs/guide/2-your-own-module.md) and [extend the app](docs/guide/3-extend.md) | add your own parts |
| [Testing](docs/guide/4-testing.md) | run and write tests |
| [Change an app](docs/guide/6-change-an-app.md) and [versions](docs/guide/7-versions.md) | add or remove modules, and take in updates |
| [Share a module](docs/guide/8-share-a-module.md) | give a module to another app |
| [Put it on a server](docs/guide/9-on-a-server.md) | set up https, backups and updates |
| [Send real email](docs/guide/11-email.md) | connect your mail service, so customers and colleagues get their emails |
| [Commands and settings](docs/guide/12-commands-and-settings.md) | look up every command and every setting |
| [Host it without Docker](docs/guide/10-without-docker.md) | use AWS, Hostinger or another company, step by step |
| [Architecture](docs/ARCHITECTURE.md) and [decisions](docs/guide/5-decisions.md) | see how it is put together, and why |
| [Feature lists](docs/modules/) and [the plan](PLAN.md) | see what each module does, and what is still open |

## Licence

Open source under the [MIT licence](LICENSE). Use it, change it and sell what you build with it, for free. Keep the copyright notice with copies of the code.

If Modulyard is useful to you, a star helps others find it.

Want to help? Read [CONTRIBUTING.md](CONTRIBUTING.md). Report security problems [in private](SECURITY.md).
