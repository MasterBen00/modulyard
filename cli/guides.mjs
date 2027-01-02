// The pages that a new app gets about itself: its README, how to run it, and what its modules can do.
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'

const MODULES = join('docs', 'modules')
/** Pages for every app, whatever its modules are. */
const ALWAYS = ['platform', 'connections', 'developer-kit']
/** Two modules on one page. */
const SHARED = { catalogue: 'contacts', payroll: 'hr' }
/** Pages whose file does not start with the name of the module. */
const MODULE_NAMES = new Set(['accounting', 'inventory', 'purchasing', 'sales', 'crm', 'hr', 'projects', 'helpdesk', 'bookings', 'pos', 'manufacturing', 'assets', 'subscriptions', 'marketing', 'documents', 'reports', 'website', 'delivery', 'rental', 'restaurant', 'hotel', 'school', 'gym', 'repairs', 'property', 'chat', 'learning', 'risk', 'contacts', 'platform', 'connections', 'developer-kit'])
const NAMES = { field: 'fieldservice', point: 'pos', team: 'chat', developer: 'developer-kit' }
export const pageOf = (module) => SHARED[module] ?? module

/** From the feature list of Modulyard, with what is still open, to a page for people who use it. */
export function forPeople(text) {
  return `${text.replaceAll('\r\n', '\n')
    .replace(/^# \d+ /, '# ')
    .replace(/ ?\*\*Needs:\*\*.*$/m, '')
    .replace(/^- \[ \] .*\n(?: {2,}.*\n)*/gm, '')
    .replace(/^- \[x\] /gm, '- ')
    .replace(/^## V1\b/gm, '## What it can do')
    .replace(/^## Full\b/gm, '## And more')
    .replace(/^## How V1 works/gm, '## How it works')
    .replace(/^## Must always be true/gm, '## What you can count on')
    .replace(/^## Explain it/gm, '## An example')
    // A heading that has nothing left under it.
    .replace(/^(?:#{2,} .*|\*\*[^*]+\*\*)\n+(?=## |$(?![\s\S]))/gm, '')
    .trimEnd()}\n`
}

/** In an app the feature lists have no numbers, and those of other modules are not there. Then only the words of the link stay. */
export const linksToPages = (text, pages) => text.replace(/\[([^\]]+)\]\(((?:\.\.\/modules\/)?)\d+-([a-z]+)[a-z-]*\.md(#[^)]*)?\)/g, (link, words, folder, first, part = '') => {
  const name = NAMES[first] ?? first
  if (name in pages) return `[${words}](${folder}${name}.md${part})`
  // Other guides have numbers too, such as "11-email.md".
  return folder || MODULE_NAMES.has(name) ? words : link
})

/** @returns the pages about these modules: the name of each to its text */
export function modulePages(source, modules) {
  const wanted = new Set([...ALWAYS, ...modules.map(pageOf)])
  const pages = {}
  const folder = join(source, MODULES)
  for (const file of existsSync(folder) ? readdirSync(folder).sort() : []) {
    const text = readFileSync(join(folder, file), 'utf8')
    const numbered = /^\d+-([a-z]+)/.exec(file)
    // An app that was made from another app gets the pages of that one.
    const name = numbered ? NAMES[numbered[1]] ?? numbered[1] : file.replace(/\.md$/, '')
    if (wanted.has(name)) pages[name] = numbered ? forPeople(text) : text.replaceAll('\r\n', '\n')
  }
  for (const name of Object.keys(pages)) pages[name] = linksToPages(pages[name], pages)
  return pages
}
const titleOf = (page) => /^# (.+)/.exec(page)?.[1]

const PASSWORD = `The password was made for you, in the file \`.env\`. This shows it:

\`\`\`powershell
Select-String SAMPLE_PASSWORD .env
\`\`\`

On a Mac or Linux: \`grep SAMPLE_PASSWORD .env\`. Copy what comes after the \`=\` sign.`

const FIRST = (mail) => `No sample companies are in it, so the first thing you do is make your own account:

1. Choose **Create an account** on the sign-in page.
2. Fill in your name, an email address, a password, and your company. You are its owner, and signed in at once.
3. Check the settings it shows and choose **Finish setup**. [Your first day](LINK) goes on from there.

Emails do not leave your computer. All emails of this app, such as one for a forgotten password, arrive at http://localhost:${mail}.

Do you want sample companies after all? Change \`"samples": false\` to \`true\` in \`modulyard.json\`, and run \`node dev.mjs full\`.`

const LIVE = `\`\`\`powershell
node dev.mjs down
\`\`\`

\`\`\`powershell
node dev.mjs up
\`\`\`

\`\`\`powershell
node dev.mjs backend
\`\`\`

Leave that running. In a **second terminal**, in the same folder:

\`\`\`powershell
node dev.mjs web
\`\`\``

const row = (module, why, pages) => {
  const title = titleOf(pages[pageOf(module)] ?? '')
  return `| \`${module}\` | ${why} | ${title ? `[${title}](docs/modules/${pageOf(module)}.md)` : ''} |`
}

export const readme = (name, ports, chosen, pages, empty) => `# ${name}

A business app of your own, made with [Modulyard](https://github.com/MasterBen00/modulyard). This folder is the whole project: change anything you like.

- [Start it](#start-it)
${empty ? '' : '- [Start with your own company](#start-with-your-own-company)\n'}- [Work on the code](#work-on-the-code)
- [Add your own features](#add-your-own-features)
- [Put it on a server](#put-it-on-a-server)
- [Get updates](#get-updates)
- [What is inside](#what-is-inside)
- [All guides](#all-guides)

## Start it

You need [Docker Desktop](https://www.docker.com/products/docker-desktop/) running, and [Node 24 or newer](https://nodejs.org/). In this folder:

\`\`\`powershell
node dev.mjs full
\`\`\`

This starts everything: the server, the web app and the database. The first time it downloads and builds them, so it takes some minutes.

${empty ? `Then open **http://localhost:${ports.WEB_PORT}**. ${FIRST(ports.MAIL_PORT).replace('LINK', 'docs/using/2-first-day.md')}` : `Then open **http://localhost:${ports.WEB_PORT}** and sign in as \`owner@modulyard.test\`. ${PASSWORD}`}

| To | Run |
|---|---|
| stop it and keep the data | \`node dev.mjs down\` |
| start it again | \`node dev.mjs full\` |
| find out why it does not start | \`node cli/modulyard.mjs doctor\` |
| see every command | \`node dev.mjs\` |

${empty ? '' : `## Start with your own company

You first see a sample company with made-up data, to try things in. Click its name at the top left and choose **New company** to begin with an empty one. [Your first day](docs/using/2-first-day.md) goes on from there.

`}## Work on the code

To see changes of screens at once, run the parts separately. For this you also need Java 25 or newer.

${LIVE}

Open the address that the last command shows. After a change in Java code, stop \`backend\` with Ctrl+C and start it again. More is in [Run it on your computer](docs/RUN.md).

Before you change anything, put the project in git, so you can always go back:

\`\`\`powershell
git init
\`\`\`

\`\`\`powershell
git add .
\`\`\`

\`\`\`powershell
git commit -m "${name}"
\`\`\`

## Add your own features

| You want | How |
|---|---|
| more fields, other roles, your logo and colours | in the app, under **Settings**. No code |
| a new part, with its own records and screens | the command below |
| to connect other software | an API key under **Settings**, and [the clients](clients/README.md) |

This makes a Workshop menu with a list, form, search, permissions, history, an API and tests:

\`\`\`powershell
node cli/modulyard.mjs module workshop --title Workshop --record "Repair job" --fields "promised on:date, price:money"
\`\`\`

Or say in plain words what you need, and [let an AI plan it](docs/guide/2-your-own-module.md#or-describe-it):

\`\`\`powershell
node cli/modulyard.mjs describe "I need a module for car parking"
\`\`\`

Or take one that somebody shared in [the gallery](https://modulyard.baniamin.com/gallery/):

\`\`\`powershell
node cli/modulyard.mjs directory
\`\`\`

| Your code | Folder |
|---|---|
| on the server, in Java | \`backend/modules/workshop\` |
| screens, in Vue and TypeScript | \`web/src/modules/workshop\` |

Keep your code in modules of your own. Updates never touch those. The [tutorial](docs/guide/2-your-own-module.md) builds one step by step. Run all tests with \`node dev.mjs test\`.

## Put it on a server

- [With Docker](docs/guide/9-on-a-server.md): one server, with https, backups and updates.
- [Without Docker](docs/guide/10-without-docker.md): at AWS, Hostinger and others, step by step.

## Get updates

Both commands download what they need and first only show what would change. Add \`--apply\` to do it. They need git, with your work committed.

| To | Run |
|---|---|
| bring in the newest Modulyard | \`node cli/modulyard.mjs upgrade\` |
| add another module | \`node cli/modulyard.mjs add-module projects\` |

Your data and your own modules stay. [Get the latest version](docs/guide/6-change-an-app.md#get-the-latest-version) shows it step by step.

## What is inside

| Module | Why it is here | What it can do |
|---|---|---|
| \`platform\` | every app has it: sign-in, companies, roles, lists, forms, files, history | ${pages.platform ? `[${titleOf(pages.platform)}](docs/modules/platform.md)` : ''} |
${[...chosen].map(([module, why]) => row(module, why, pages)).join('\n')}

## All guides

**For people who use the app**

- [New here? Start with this page](docs/using/README.md)
- [Set it up, step by step](docs/using/1-set-up.md)
- [Your first day](docs/using/2-first-day.md)
- [Kit workflows and module guide index](docs/using/12-kits-and-modules.md)
- [Upgrade Modulyard](docs/using/13-upgrade.md)
- [Find your way around](docs/using/3-around-the-app.md)
- [Sell](docs/using/4-sell.md)
- [Open your online store](docs/using/11-online-store.md)
- [Buy, store, make and deliver](docs/using/5-stock.md)
- [Services](docs/using/6-services.md)
- [People](docs/using/7-people.md)
- [Money and control](docs/using/8-money.md)
- [Work together](docs/using/9-work-together.md)
- [Word list](docs/using/10-words.md)

**For developers**

- [Run it on your computer](docs/RUN.md)
- [Start in ten minutes](docs/guide/1-start.md)
- [Tutorial: a module of your own](docs/guide/2-your-own-module.md)
- [Every way to extend the app](docs/guide/3-extend.md)
- [Testing](docs/guide/4-testing.md)
- [How it is put together](docs/ARCHITECTURE.md), and [why](docs/guide/5-decisions.md)
- [Add or remove a module, and upgrade](docs/guide/6-change-an-app.md)
- [Versions, and what you can count on](docs/guide/7-versions.md)
- [Give a module to others, or take one](docs/guide/8-share-a-module.md)
- [Put it on a server](docs/guide/9-on-a-server.md)
- [Host it without Docker](docs/guide/10-without-docker.md)
- [Send real email](docs/guide/11-email.md)
- [Commands and settings](docs/guide/12-commands-and-settings.md)
- [Use the app from your own program](clients/README.md)

## Licence

The app is yours, under any licence you choose. The parts that come from Modulyard are under the MIT licence: keep [LICENSE-MODULYARD](LICENSE-MODULYARD) with the code.
`

/** @param ports what .env.example says */
export const runGuide = (name, ports, empty) => `# Run ${name} on your computer

Run all commands in the folder of this app. On a Mac or Linux they are the same.

There are two ways. To use the app, start [everything in Docker](#everything-in-docker). To change the code, use [live reload](#work-on-the-code).

## What to install

| Program | Needed for |
|---|---|
| [Docker Desktop](https://www.docker.com/products/docker-desktop/) | everything. Start it before you run a command |
| [Node 24 or newer](https://nodejs.org/) | everything |
| [Git](https://git-scm.com/downloads) | keeping versions of your code, and updates |
| Java 25 or newer (a JDK, such as [Temurin](https://adoptium.net/)) | working on the backend, and running its tests |
| [Flutter](https://docs.flutter.dev/get-started/install) | the phone app |

Maven does not have to be installed. This tells you if something is missing:

\`\`\`powershell
node cli/modulyard.mjs doctor
\`\`\`

## Everything in Docker

\`\`\`powershell
node dev.mjs full
\`\`\`

This starts the Java backend, the web app, the database and the other services together. You do not start any of them yourself, and you do not need Java.

${empty ? `Open http://localhost:${ports.WEB_PORT}. ${FIRST(ports.MAIL_PORT).replace('LINK', 'using/2-first-day.md')}` : `1. Open http://localhost:${ports.WEB_PORT}
2. Sign in as \`owner@modulyard.test\`. ${PASSWORD.replaceAll('\n', '\n   ').replaceAll(/^ +$/gm, '')}`}

After you change code, run \`node dev.mjs full\` again. It builds what changed and keeps your data.

Stop everything, and keep the data:

\`\`\`powershell
node dev.mjs down
\`\`\`

## Work on the code

Here the database and the other services run in Docker, and the backend and the web app run directly on your computer. You need Java for this. \`full\` uses the same ports, so stop it first.

${LIVE}

The last command shows an address, normally http://localhost:5173. Open it and sign in as above.

${empty ? '' : `Did you never run \`full\` in this app? Then there is no sample company yet. Add it once, after \`up\`:

\`\`\`powershell
node dev.mjs sample-data
\`\`\`

`}| You changed | What to do |
|---|---|
| a screen, in \`web/\` | nothing, it shows at once |
| Java code, in \`backend/\` | press Ctrl+C in the terminal of \`backend\`, and start it again |
| fields of a record | the same, and then \`node dev.mjs types\` |

## The phone app

Start the app with \`node dev.mjs full\`, start an emulator or connect a phone, then:

\`\`\`powershell
node dev.mjs phone
\`\`\`

The address to enter in the phone app is in its [README](../mobile/README.md#run-it). There you also find how to [give the app to people](../mobile/README.md#before-you-give-it-to-people).

## Addresses

| What | Address |
|---|---|
| The app, with \`full\` | http://localhost:${ports.WEB_PORT} |
| The app, with \`web\` | http://localhost:5173 |
| Emails the app sent | http://localhost:${ports.MAIL_PORT}. Nothing leaves your computer |
| File storage console | http://localhost:${ports.FILES_CONSOLE_PORT} |
| Database | \`localhost:${ports.DB_PORT}\`, database \`modulyard\` |

The ports and the random passwords are in \`.env\`. Is a port used by another program? Change its number there. Everything can be reached from this computer only. Never share \`.env\` or put it in git.

## All commands

| Command | What it does |
|---|---|
| \`node dev.mjs full\` | builds and starts everything in Docker${empty ? '' : ', with sample data'} |
| \`node dev.mjs up\` | starts only the database, files, mail and PDF services |
| \`node dev.mjs backend\` | runs the backend on this computer. Needs \`up\` and Java |
| \`node dev.mjs web\` | runs the web app with live reload. Needs \`backend\` |
| \`node dev.mjs phone\` | runs the phone app. Needs Flutter |
| \`node dev.mjs phone-key\` | makes the key that signs your Android app, once. Needs Java |
| \`node dev.mjs phone-build\` | builds your Android app as a file people can install. Needs Flutter and the key |
| \`node dev.mjs sample-data\` | adds the sample companies. Safe to repeat. Needs \`up\` and Java |
| \`node dev.mjs test\` | runs all tests. Needs Docker and Java |
| \`node dev.mjs e2e\` | runs the browser tests against \`full\`. They use the sample companies. Add a file name to run only that one |
| \`node dev.mjs types\` | writes the TypeScript names of all records and fields again |
| \`node dev.mjs backup\` | saves the database and files in \`backups/\` |
| \`node dev.mjs restore <folder> --yes\` | puts a backup back. **This replaces all data you have now** |
| \`node dev.mjs save-company <name or id>\` | saves one company in a folder of its own |
| \`node dev.mjs restore-company <folder> --yes\` | puts that company back and leaves the others alone |
| \`node dev.mjs reports-copy\` | makes a second database for heavy reports, which follows the main one. \`off\` removes it |
| \`node dev.mjs down\` | stops everything and keeps the data |
| \`node dev.mjs reset --yes\` | stops everything. **This deletes all local data** |

Next: [make a module of your own](guide/2-your-own-module.md), or [put the app on a server](guide/9-on-a-server.md).
`

/** Keeps the table "What is inside" right when modules come and go. Whatever else was written in the README stays. */
export function changeReadme(text, added, removed, pages) {
  const end = text.includes('\r\n') ? '\r\n' : '\n'
  const lines = text.split(end).filter((line) => !removed.some((m) => line.startsWith(`| \`${m}\` | `)))
  const last = lines.findLastIndex((line) => /^\| `[a-z0-9]+` \| .*\(docs\/modules\//.test(line))
  if (last >= 0) lines.splice(last + 1, 0, ...added.filter((m) => !lines.some((line) => line.startsWith(`| \`${m}\` | `))).map((m) => row(m, 'added later', pages)))
  return lines.join(end)
}
