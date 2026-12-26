# create-modulyard

Makes a business app of your own with one command. It is free and open source: sales, stock, accounting, CRM, projects, staff and more.

You need [Node 24 or newer](https://nodejs.org/), and [Docker Desktop](https://www.docker.com/products/docker-desktop/) to start the app.

```shell
npx create-modulyard@latest
```

It asks for a name and what you want in it. To give the answers at once:

```shell
npx create-modulyard@latest my-shop --kit retail
```

Then start it:

```shell
cd my-shop
node dev.mjs full
```

| Option | What it does |
|---|---|
| `my-shop` | the folder, and the name unless you give `--name` |
| `--kit retail` | a ready set of modules, roles and sample data. `npx create-modulyard@latest kits` lists them |
| `--modules crm,projects` | only these, or on top of a kit. What they need comes along |
| `--all` | every module |
| `--empty` | no sample companies. You create your own account and company |
| `--name "My Shop"` | the name people see |
| `--country GB` | chosen first when someone signs up |
| `--package com.example.shop` | the Java package for your own code |
| `--brand "#0b6cff"` | the colour a new company starts with |

The app is yours. Its README explains how to use it, change it and put it on a server.

[Website](https://modulyard.baniamin.com) · [Starter guide](https://modulyard.baniamin.com/how-it-works/) · [Source](https://github.com/MasterBen00/modulyard)
