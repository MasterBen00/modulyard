#!/usr/bin/env node
// Creates a new app from this one, and adds modules to an app. Run it without arguments to see how.
import { execFileSync, spawn } from 'node:child_process'
import { createHash } from 'node:crypto'
import { cpSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { connect } from 'node:net'
import { tmpdir } from 'node:os'
import { basename, dirname, join, relative, resolve } from 'node:path'
import { createInterface } from 'node:readline/promises'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { parseArgs } from 'node:util'
import { file as lookOf } from '../web/src/core/look.ts'
import { apply, changedSteps, filesOf, plan, remember, remembered, unpack } from './change.mjs'
import { download } from './download.mjs'
import { changeReadme, linksToPages, modulePages, pageOf, readme, runGuide } from './guides.mjs'
import { abilities, ENDING, fingerprint, makeDirectory, open, readAt, seal, sha256 } from './packages.mjs'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
export class Mistake extends Error {}

const read = (...path) => readFileSync(join(...path), 'utf8').replaceAll('\r\n', '\n')
function write(text, ...path) {
  const file = join(...path)
  mkdirSync(dirname(file), { recursive: true })
  writeFileSync(file, text)
}
/** Changes text that must be there, so a renamed file is noticed at once instead of giving a half-made app. */
function change(file, from, to) {
  const text = read(file)
  if (!text.includes(from)) throw new Error(`${file} no longer contains: ${from}`)
  writeFileSync(file, text.replace(from, () => to))
}
export const kits = (source = root) => Object.fromEntries((existsSync(join(source, 'kits')) ? readdirSync(join(source, 'kits')) : []).filter((f) => f.endsWith('.json')).map((f) => [f.slice(0, -5), JSON.parse(read(source, 'kits', f))]))
const folders = (path) => (existsSync(path) ? readdirSync(path, { withFileTypes: true }).filter((e) => e.isDirectory()).map((e) => e.name).sort() : [])
const words = (text) => text.trim().split(/[^A-Za-z0-9]+/).filter(Boolean)
const kebab = (text) => words(text).join('-').toLowerCase()
export const snake = (text) => words(text).join('_').toLowerCase()
const pascal = (text) => words(text).map((w) => w[0].toUpperCase() + w.slice(1).toLowerCase()).join('')
const camel = (text) => pascal(text).replace(/^./, (c) => c.toLowerCase())
export const settings = (app) => JSON.parse(read(app, 'modulyard.json'))
const saveSettings = (app, value) => write(`${JSON.stringify(value, null, 2)}\n`, app, 'modulyard.json')

// Reserved in Java or SQL, or already a part of the core.
// Words that PostgreSQL keeps for itself (pg_get_keywords, catcode R and T). Without quotes they cannot be a column or a schema.
const SQL_WORDS = new Set('all analyse analyze and any array as asc asymmetric authorization binary both case cast check collate collation column concurrently constraint create cross current_catalog current_date current_role current_schema current_time current_timestamp current_user default deferrable desc distinct do else end except false fetch for foreign freeze from full grant group having ilike in initially inner intersect into is isnull join lateral leading left like limit localtime localtimestamp natural not notnull null offset on only or order outer overlaps placing primary references returning right select session_user similar some symmetric system_user table tablesample then to trailing true union unique user using variadic verbose when where window with'.split(' '))
const JAVA_WORDS = 'abstract assert boolean break byte catch char const continue double enum extends final finally float goto if implements instanceof int interface long native private protected record return short static strictfp super switch synchronized this throw throws transient try void volatile while'.split(' ')
const TAKEN = new Set([...SQL_WORDS, ...JAVA_WORDS, 'platform', 'organisation', 'reports', 'app', 'core', 'internal', 'public', 'default', 'class', 'package', 'import', 'new', 'user', 'order', 'group', 'table', 'select', 'information_schema'])

// ---- modules -------------------------------------------------------------

/** What each module needs, read from its own build file. */
export function needs(source = root) {
  return Object.fromEntries(folders(join(source, 'backend', 'modules')).map((name) => [
    name, [...read(source, 'backend', 'modules', name, 'pom.xml').matchAll(/<artifactId>modulyard-([a-z0-9-]+)<\/artifactId>/g)]
      .map((m) => m[1]).filter((n) => !['parent', 'platform', name].includes(n)),
  ]))
}

/** The chosen modules and everything they need, in an order that works, with the reason for each. */
export function resolveModules(chosen, all, kit) {
  const result = new Map()
  const add = (name, why) => {
    if (!all[name]) throw new Mistake(`There is no module called "${name}". Choose from: ${Object.keys(all).join(', ')}.`)
    if (result.has(name)) return
    for (const need of all[name]) add(need, `${name} needs it`)
    if (!result.has(name)) result.set(name, why)
  }
  const reason = (name) => (kit?.modules.includes(name) ? kit.why : 'you chose it')
  for (const name of chosen) add(name, reason(name))
  for (const name of chosen) result.set(name, reason(name))
  return result
}

/** Where a module answers, read from its code: the reports module, for example, does not own /api/reports. */
function addresses(module) {
  const found = new Set()
  for (const file of readdirSync(join(module, 'src', 'main', 'java'), { recursive: true })) {
    if (!file.endsWith('.java')) continue
    for (const [, address] of readFileSync(join(module, 'src', 'main', 'java', file), 'utf8').matchAll(/Mapping\("(\/api\/(?:open\/|m\/)?[a-z-]+)/g)) found.add(address)
  }
  return [...found]
}

const entry = (name, version) => `    <dependency>\n      <groupId>com.modulyard</groupId>\n      <artifactId>modulyard-${name}</artifactId>\n${version ? '      <version>${project.version}</version>\n' : ''}    </dependency>\n`
const deeper = (text) => text.replace(/^(?=.)/gm, '  ')

/** With a line between them, your modules and new ones of ours are not changes of the same place. */
const OWN = '<!-- Your own modules follow. Keep this line: an upgrade changes what is above it. -->\n'

function removeModule(app, name) {
  change(join(app, 'backend', 'pom.xml'), `    <module>modules/${name}</module>\n`, '')
  change(join(app, 'backend', 'pom.xml'), deeper(entry(name, true)), '')
  change(join(app, 'backend', 'app', 'pom.xml'), entry(name), '')
  // An address that the core has too, such as /api/files, does not tell whose test it is.
  const core = addresses(join(app, 'backend', 'platform'))
  const own = addresses(join(app, 'backend', 'modules', name)).filter((a) => !core.includes(a))
  rmSync(join(app, 'backend', 'modules', name), { recursive: true })
  rmSync(join(app, 'web', 'src', 'modules', name), { recursive: true, force: true })
  // A module's tests start with its name.
  const tests = join(app, 'backend', 'app', 'src', 'test', 'java', 'com', 'modulyard')
  rmSync(join(tests, name), { recursive: true, force: true })
  const itsOwn = readdirSync(tests).filter((file) => file.endsWith('.java') && new RegExp(`^${pascal(name)}[A-Z]`).test(file))
  for (const file of itsOwn) rmSync(join(tests, file))
  // So do tests and helpers of other modules that use this one, and whatever uses those helpers in turn.
  let gone = itsOwn.map((file) => file.replace('.java', '')), found
  const uses = (text) => text.includes(`"${name}.`) || own.some((address) => new RegExp(`${address}(?![a-z-])`).test(text)) || gone.some((helper) => new RegExp(`\\b${helper}\\b`).test(text))
  do {
    found = readdirSync(tests).filter((file) => file.endsWith('.java') && uses(readFileSync(join(tests, file), 'utf8')))
    for (const file of found) rmSync(join(tests, file))
    gone = [...gone, ...found.map((file) => file.replace('.java', ''))]
  } while (found.length)
  rmSync(join(app, 'web', 'e2e', `${name}.spec.ts`), { force: true })
  if (pageOf(name) === name) rmSync(join(app, 'docs', 'modules', `${name}.md`), { force: true })
}

const NAMED = 'nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class'
const PLAIN = `@SpringBootApplication(${NAMED})\n`
const ownPackage = (name) => `/** Your own modules live in ${name}, away from the foundation's code. */
@org.springframework.modulith.Modulithic(additionalPackages = "${name}")
@SpringBootApplication(scanBasePackages = {"com.modulyard", "${name}"}, ${NAMED})
`
const mainClass = (app) => join(app, 'backend', 'app', 'src', 'main', 'java', 'com', 'modulyard', 'ModulyardApplication.java')

// ---- new app -------------------------------------------------------------

const LEAVE_OUT = new Set(['node_modules', 'target', 'dist', 'test-results', 'playwright-report', '.git', '.idea', '.vscode', '.env', 'server.env', '.commit', '.modulyard', 'backups', '.dart_tool', '.gradle', '.kotlin', '.flutter-plugins-dependencies', 'local.properties', 'ephemeral', 'Pods'])
const FOUNDATION_ONLY = new Set([join('mobile', 'build'), join('mobile', 'modulyard.iml'), 'PLAN.md', 'ENTERPRISE-PLAN.md', 'README.md', 'LICENSE', 'CONTRIBUTING.md', 'SECURITY.md', '.github', 'site', 'gallery', 'create', 'kits', join('cli', 'bad-day.mjs'), join('cli', 'check-gallery.mjs'), join('docs', 'modules'), join('docs', 'RUN.md'), join('docs', 'images'), join('docs', 'RUN-LOCALLY.md'), join('cli', 'modulyard.test.mjs'), join('cli', 'check.mjs'), 'CODE_OF_CONDUCT.md', join('docs', 'contribute'), join('cli', 'update-check.mjs')])

/** Which commit of Modulyard a download is, or nothing for a folder that somebody works in. */
const commitOf = (source) => (existsSync(join(source, '.commit')) ? read(source, '.commit').trim() : undefined)

/** Always the same for the same name, so two apps can usually run side by side. */
const portStep = (slug) => 10_000 + (createHash('sha256').update(slug).digest().readUInt16BE() % 290) * 100

export function createApp({ name, target, modules, kit: kitName, country, package: base, brand, empty }, source = root) {
  const slug = kebab(name ?? '')
  if (!/^[a-z][a-z0-9-]{1,39}$/.test(slug)) throw new Mistake('Give the app a name that starts with a letter, such as "Repair Desk".')
  if (/["\\<>&{}$`\n]/.test(name)) throw new Mistake('Leave these out of the name: " \\ < > & { } $ `')
  const before = settings(source)
  // An app that already has modules of its own keeps the package they are in.
  const javaPackage = before.own.length ? before.package : base || slug.replaceAll('-', '')
  if (!/^[a-z][a-z0-9]*(\.[a-z][a-z0-9]*)*$/.test(javaPackage) || javaPackage.startsWith('com.modulyard')) throw new Mistake('Use a package of your own, such as com.example.repairs.')
  if (brand && !/^#[0-9a-f]{6}$/i.test(brand)) throw new Mistake('Write the brand colour like #0b6cff.')
  if (country && !/^[A-Z]{2}$/.test(country)) throw new Mistake('Write the country as two capital letters, such as BD or GB.')
  const kit = kitName ? kits(source)[kitName] : undefined
  if (kitName && !kit) throw new Mistake(`There is no kit called "${kitName}". Choose from: ${Object.keys(kits(source)).join(', ')}.`)
  const app = resolve(target || slug)
  if (existsSync(app) && readdirSync(app).length) throw new Mistake(`${app} already has files in it. Choose an empty or new folder.`)
  const from = realpathSync(source)
  if (!relative(from, app).startsWith('..') && resolve(from) !== app && !/^[A-Z]:/i.test(relative(from, app))) throw new Mistake('Choose a folder outside this one.')

  const all = needs(source)
  const chosen = resolveModules(kit ? [...kit.modules, ...(modules ?? [])] : modules ?? Object.keys(all), all, kit && { modules: kit.modules, why: `part of the ${kit.title} kit` })
  cpSync(source, app, { recursive: true, filter: (path) => !LEAVE_OUT.has(basename(path)) && !FOUNDATION_ONLY.has(relative(source, path)) })
  // Those that need others go first.
  for (const module of [...resolveModules(Object.keys(all), all).keys()].reverse()) if (!chosen.has(module)) removeModule(app, module)
  // What the browser keeps for work without a network, when nothing in the app works that way.
  for (const [file, users] of Object.entries({ 'till-worker.js': ['pos'], 'offline-worker.js': ['delivery', 'risk'] })) if (!users.some((m) => chosen.has(m))) rmSync(join(app, 'web', 'public', file), { force: true })

  const main = join(app, 'backend', 'app', 'src', 'main')
  const own = before.own.filter((m) => chosen.has(m))
  if (before.own.length && !own.length) change(mainClass(app), ownPackage(before.package), PLAIN)
  change(join(main, 'resources', 'application.yaml'), `    name: ${before.name === 'Modulyard' ? before.name : JSON.stringify(before.name)}\n`, `    name: ${JSON.stringify(name)}\n`)
  change(join(app, 'web', 'index.html'), `<title>${before.name}</title>`, `<title>${name}</title>`)
  const manifest = JSON.parse(read(source, 'web', 'public', 'app.webmanifest'))
  write(`${JSON.stringify({ ...manifest, name, short_name: name.slice(0, 30) }, null, 2)}\n`, app, 'web', 'public', 'app.webmanifest')
  if (existsSync(join(app, 'mobile'))) nameThePhoneApp(app, before.name, name, `${javaPackage}.mobile`)
  const seen = JSON.parse(read(source, 'web', 'src', 'app.json'))
  write(`${JSON.stringify({ name, country: country ?? seen.country, shortcuts: kit?.shortcuts ?? seen.shortcuts }, null, 2)}\n`, app, 'web', 'src', 'app.json')
  const names = join(app, 'web', 'src', 'core', 'records', 'names.ts')
  writeFileSync(names, read(names).split('\n').filter((line) => { const [, module] = /^  '([a-z0-9]+)\./.exec(line) ?? []; return !module || !(module in all) || chosen.has(module) }).join('\n'))
  if (kit) write(`${JSON.stringify({ title: kit.title, samples: kit.samples, roles: kit.roles }, null, 2)}\n`, main, 'resources', 'kit.json')
  change(join(app, 'compose.yaml'), `name: ${before.slug}\n`, `name: ${slug}\n`)
  if (brand) {
    write(lookOf({ color: brand.toLowerCase(), corners: 0.25, flat: false, grey: 'plain' }), app, 'web', 'src', 'core', 'look.css')
    write(`ALTER TABLE platform.company ALTER COLUMN brand_color SET DEFAULT '${brand.toLowerCase()}';\n`, main, 'resources', 'db', 'migration', 'platform', 'R__brand.sql')
  }
  const step = portStep(slug) - (before.slug === 'modulyard' ? 0 : portStep(before.slug))
  write(read(app, '.env.example').replace(/^(\w+_PORT)=(\d+)$/gm, (_, key, port) => `${key}=${Number(port) + step}`), app, '.env.example')
  saveSettings(app, { name, slug, package: javaPackage, modules: [...chosen.keys()].filter((m) => !own.includes(m)), own, ...((kitName ?? before.kit) && { kit: kitName ?? before.kit }), ...((country ?? before.country) && { country: country ?? before.country }), ...((brand ?? before.brand) && { brand: brand ?? before.brand }), ...(empty && { samples: false }), foundation: before.foundation, ...((commitOf(source) ?? before.commit) && { commit: commitOf(source) ?? before.commit }) })
  // The licence asks for this notice. Under another name, so nobody takes it for the licence of the new app.
  if (before.slug === 'modulyard') cpSync(join(source, 'LICENSE'), join(app, 'LICENSE-MODULYARD'))
  const ports = Object.fromEntries([...read(app, '.env.example').matchAll(/^(\w+_PORT)=(\d+)$/gm)].map((m) => [m[1], m[2]]))
  const port = ports.WEB_PORT
  const pages = modulePages(source, [...chosen.keys()])
  for (const [page, text] of Object.entries(pages)) write(text, app, 'docs', 'modules', `${page}.md`)
  for (const folder of ['using', 'guide']) for (const file of readdirSync(join(app, 'docs', folder)).filter((f) => f.endsWith('.md'))) {
    const text = readFileSync(join(app, 'docs', folder, file), 'utf8')
    const right = withPackage(linksToPages(text, pages), before.slug === 'modulyard' ? GUIDE_PACKAGE : before.package, javaPackage)
    if (right !== text) write(right, app, 'docs', folder, file)
  }
  write(runGuide(name, ports, empty), app, 'docs', 'RUN.md')
  write(readme(name, ports, chosen, pages, empty), app, 'README.md')
  // An app made from another app has things in it that no foundation knows, so it cannot be upgraded from one.
  if (!before.own.length && before.slug === 'modulyard') remember(app)
  return { app, slug, chosen, port }
}

/** Its own name under the icon, and its own id, so two apps can be on one phone. */
// The package in the tutorial. In the copy of an app it is the app's own, so its code can be copied as it is.
const GUIDE_PACKAGE = 'com.example.wholesale'
const withPackage = (text, from, to) => text.replaceAll(`/java/${from.replaceAll('.', '/')}/`, `/java/${to.replaceAll('.', '/')}/`).replaceAll(`package ${from}.`, `package ${to}.`).replaceAll(`import ${from}.`, `import ${to}.`)

function nameThePhoneApp(app, before, name, id) {
  const android = join(app, 'mobile', 'android', 'app')
  change(join(app, 'mobile', 'lib', 'main.dart'), `const appName = '${before.replaceAll("'", "\\'")}'`, `const appName = '${name.replaceAll("'", "\\'")}'`)
  change(join(android, 'src', 'main', 'AndroidManifest.xml'), `android:label="${before}"`, `android:label="${name}"`)
  change(join(app, 'mobile', 'ios', 'Runner', 'Info.plist'), `<string>${before}</string>`, `<string>${name}</string>`)
  const old = /applicationId = "([^"]+)"/.exec(read(android, 'build.gradle.kts'))[1]
  change(join(android, 'build.gradle.kts'), `applicationId = "${old}"`, `applicationId = "${id}"`)
  const project = join(app, 'mobile', 'ios', 'Runner.xcodeproj', 'project.pbxproj')
  writeFileSync(project, read(project).replaceAll(`PRODUCT_BUNDLE_IDENTIFIER = ${old}`, `PRODUCT_BUNDLE_IDENTIFIER = ${id}`))
}

// ---- new module and new record -------------------------------------------

/** Kind in the command: how Java describes it, its database type, and a value for the tests. */
export const KINDS = {
  text: ['TEXT', 'text', '"Some text"'], long: ['LONG_TEXT', 'text', '"Some text"'], number: ['WHOLE_NUMBER', 'integer', '3'], decimal: ['DECIMAL', 'numeric', '2.5'], money: ['MONEY', 'numeric', '10'],
  date: ['DATE', 'date', '"2026-01-31"'], yesno: ['YES_NO', 'boolean', 'true'], email: ['EMAIL', 'text', '"someone@example.test"'], phone: ['PHONE', 'text', '"01700000000"'],
  moment: ['MOMENT', 'timestamptz', '"2026-01-31T09:00:00Z"'], tags: ['TAGS', 'text[]', 'java.util.List.of("one")'], file: ['FILE', 'uuid', null],
}
const CORE_FIELDS = new Set(['id', 'name', 'version', 'custom', 'owner', 'owner_id', 'company', 'company_id', 'created_at', 'updated_at', 'created_by', 'archived_at'])

/** Reads "price:money, state:choice(Open|Done)!, customer:link(contacts.contact)". */
export function readFields(text, modules, samples = new Map()) {
  const result = []
  for (const part of (text ?? '').split(/,(?![^(]*\))/).map((p) => p.trim()).filter(Boolean)) {
    const [, title, kind = 'text', inside, required] = /^([^:]+?)\s*(?::\s*([a-z]+)\s*(?:\(([^)]*)\))?\s*(!)?)?$/.exec(part) ?? []
    if (!title || /["\\<>&{}$`'\n]/.test(title) || !/^[A-Za-z][A-Za-z0-9 ]{0,40}$/.test(title)) throw new Mistake(`"${part}" is not a field. Write it like "bought on:date".`)
    const word = kind !== 'link' && SQL_WORDS.has(snake(title)) ? `${title} value` : title
    const column = snake(word) + (kind === 'link' ? '_id' : '')
    if (CORE_FIELDS.has(column) || result.some((f) => f.column === column)) throw new Mistake(`"${title}" is already a field of every record, or listed twice.`)
    const field = { title: title[0].toUpperCase() + title.slice(1), column, name: camel(column), required: !!required, needs: null }
    const end = `${field.required ? '.asRequired()' : ''}${kind === 'long' ? '.hiddenInList()' : ''}`
    if (kind === 'choice') {
      const options = (inside ?? '').split('|').map((o) => o.trim()).filter(Boolean)
      if (options.length < 2 || options.some((o) => !/^[A-Za-z][A-Za-z0-9 ]*$/.test(o))) throw new Mistake(`Give "${title}" at least two choices, such as choice(Open|Done).`)
      Object.assign(field, { java: `Field.choice("${field.name}", "${field.title}", ${options.map((o) => `"${snake(o).toUpperCase()}", "${o}"`).join(', ')})${end}`, sql: `text CHECK (${column} IN (${options.map((o) => `'${snake(o).toUpperCase()}'`).join(', ')}))`, sample: `"${snake(options[0]).toUpperCase()}"` })
    } else if (kind === 'link') {
      const target = (inside ?? '').trim()
      const module = target.split('.')[0]
      if (!/^[a-z][a-z0-9]*\.[a-z][a-z0-9_]*$/.test(target)) throw new Mistake(`Say what "${title}" links to, such as link(contacts.contact).`)
      if (module !== 'organisation' && !modules.includes(module)) throw new Mistake(`This app has no module called ${module}. It has: ${modules.join(', ')}.`)
      Object.assign(field, { java: `Field.link("${field.name}", "${field.title}", "${target}")${end}`, sql: 'uuid', needs: module === 'organisation' ? null : module, sample: target === 'contacts.contact' ? 'add(owner, "contacts.contact", Map.of("name", "Someone", "kind", "PERSON"))' : samples.get(target) ?? null })
    } else {
      if (!KINDS[kind]) throw new Mistake(`"${kind}" is not a kind of field. Choose from: ${Object.keys(KINDS).join(', ')}, choice(...), link(...).`)
      const [java, sql, sample] = KINDS[kind]
      Object.assign(field, { java: `${java === 'TEXT' ? `Field.text("${field.name}", "${field.title}")` : `Field.of("${field.name}", "${field.title}", Kind.${java})`}${end}`, sql: kind === 'yesno' ? 'boolean NOT NULL DEFAULT false' : sql, sample })
    }
    result.push(field)
  }
  return result
}

/** Reads "New|Start work: In work|Finish: Done". Each step after the first has the words of its button. */
export function splitSteps(text) {
  const steps = (text ?? '').split('|').map((s) => s.trim()).filter(Boolean).map((s, i) => {
    const [button, title] = s.includes(':') ? s.split(':').map((p) => p.trim()) : [s, s]
    if (!/^[A-Za-z][A-Za-z0-9 ]{1,39}$/.test(title) || !/^[A-Za-z][A-Za-z0-9 ]{1,39}$/.test(button) || (!i && s.includes(':'))) throw new Mistake(`"${s}" is not a step. Write them like "New|Start work: In work|Finish: Done".`)
    return { title, button, value: snake(title).toUpperCase(), key: snake(button) }
  })
  if (steps.length === 1) throw new Mistake('Give at least two steps, such as "New|Finish: Done".')
  for (const part of ['value', 'key']) if (new Set(steps.map((s) => s[part])).size < steps.length) throw new Mistake('Two steps have the same name or the same button.')
  return steps
}

const badTitle = (text) => /["\\<>&{}$`'\n]/.test(text)
const homeOf = (app, module) => {
  const config = settings(app)
  const home = join(app, 'backend', 'modules', module)
  return { config, home, base: `${config.package}.${module}`, java: join(home, 'src', 'main', 'java', ...config.package.split('.'), module), migrations: join(home, 'src', 'main', 'resources', 'db', 'migration', module) }
}
const testsOf = (app) => join(app, 'backend', 'app', 'src', 'test', 'java', 'com', 'modulyard')

/** Adds one record type to a module of your own: its table, its description, and a line for the tests. */
export function createRecord({ module, record, plural, fields, number: prefix, steps: path, icon = 'box', samples }, app = root, first = false) {
  const { config, home, base, java, migrations } = homeOf(app, module ?? '')
  if (!config.own.includes(module) && !first) throw new Mistake(`${module ? `${module} is not a module of your own` : 'Say which module gets it'}. ${config.own.length ? `Yours: ${config.own.join(', ')}.` : 'Make one first with: node cli/modulyard.mjs module workshop'}`)
  const title = (record ?? '').trim()
  const table = snake(title)
  if (!/^[a-z][a-z0-9_]{1,39}$/.test(table) || badTitle(title)) throw new Mistake('Give the record a name that starts with a letter, such as "Spare part".')
  if (TAKEN.has(table)) throw new Mistake(`"${title}" is a reserved word. Use two words, such as "Repair ${title.toLowerCase()}".`)
  const plurals = (plural || `${title}s`).trim()
  if (badTitle(plurals)) throw new Mistake('Use only letters, numbers and spaces in titles.')
  const Record = pascal(title)
  const Module = pascal(module)
  const key = `${module}.${table}`
  const file = join(java, 'internal', `${Record}Type.java`)
  if (existsSync(file)) throw new Mistake(`There is already a ${title.toLowerCase()} in ${module}.`)
  const list = readFields(fields, [...config.modules, ...config.own, module], samples)
  const steps = splitSteps(path)
  if (prefix && !/^[A-Z]{2,5}$/.test(prefix)) throw new Mistake('Number papers with two to five capital letters, such as JOB.')
  for (const own of [prefix && 'number', steps.length && 'state'].filter(Boolean)) if (list.some((f) => f.column === own)) throw new Mistake(`The field "${own}" is made for you here. Leave it out.`)
  const number = Math.max(0, ...(existsSync(migrations) ? readdirSync(migrations) : []).map((f) => Number(/^V(\d+)__/.exec(f)?.[1] ?? 0))) + 1
  const columns = [['id', 'uuid PRIMARY KEY DEFAULT uuidv7()'], ['company_id', 'uuid NOT NULL REFERENCES platform.company'], ['name', "text NOT NULL CHECK (btrim(name) <> '')"],
    ...(prefix ? [['number', 'text NOT NULL']] : []),
    ...list.map((f) => [f.column, f.sql.replace(/^(\w+)(?! NOT NULL)/, f.required && !f.sql.includes('NOT NULL') ? '$1 NOT NULL' : '$1')]),
    ...(steps.length ? [['state', `text NOT NULL CHECK (state IN (${steps.map((s) => `'${s.value}'`).join(', ')}))`]] : [])]
  const wide = Math.max(...columns.map(([c]) => c.length))
  const migration = join(migrations, `V${number}__${first ? module : table}.sql`)
  write(`${first ? `-- Once this has run anywhere that matters, leave it alone and add V2__something.sql instead.
CALL platform.open_module_schema('${module}');

` : ''}CREATE TABLE ${key} (
${columns.map(([c, type]) => `    ${c.padEnd(wide)} ${type},`).join('\n')}
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('${key}');
-- Keeps each company's rows away from every other company.
CALL platform.protect_company_table('${key}');
CREATE INDEX ON ${key} USING gin (name platform.gin_trgm_ops);
`, migration)
  const key_ = `${Module}.${table.toUpperCase()}`
  const moves = steps.slice(1).map((s, at) => `
            .action(new RecordType.Action("${s.key}", "${s.button}", ${key_} + ".edit", false, r -> r.text("state").equals("${steps[at].value}"), r -> move(r, "${s.value}", "${s.button}")))`)
  const described = [prefix && 'Field.text("number", "Number").asReadOnly().searchable()', 'Field.text("name", "Name").asRequired().searchable()', ...list.map((f) => f.java),
    steps.length && `Field.choice("state", "State", ${steps.map((s) => `"${s.value}", "${s.title}"`).join(', ')}).asReadOnly().startingWith("${steps[0].value}")`].filter(Boolean)
  const imports = [`${base}.${Module}`, prefix && 'com.modulyard.platform.Company', prefix && 'com.modulyard.platform.NumberSeries', prefix && 'com.modulyard.platform.Numbers', 'com.modulyard.platform.records.Field',
    list.some((f) => f.java.includes('Kind.')) && 'com.modulyard.platform.records.Field.Kind', steps.length && 'com.modulyard.platform.records.Rec', 'com.modulyard.platform.records.RecordType', steps.length && 'com.modulyard.platform.records.Records',
    steps.length && 'java.util.Map', steps.length && 'org.springframework.beans.factory.ObjectProvider', 'org.springframework.context.annotation.Bean', 'org.springframework.context.annotation.Configuration'].filter(Boolean)
  const uses = [steps.length && ['ObjectProvider<Records>', 'records'], prefix && ['Numbers', 'numbers'], prefix && ['Company.Current', 'companies']].filter(Boolean)
  write(`package ${base}.internal;

${imports.map((i) => `import ${i};`).join('\n')}

/** It gets its list, form, permissions, search, import, export, history and API from the core. */
@Configuration
class ${Record}Type {
${uses.length ? `
${steps.length ? '    // Records needs the record types, and this record type needs Records. Asking for it later breaks the circle.\n' : ''}${uses.map(([type, name]) => `    private final ${type} ${name};`).join('\n')}

    ${Record}Type(${uses.map((u) => u.join(' ')).join(', ')}) {
${uses.map(([, name]) => `        this.${name} = ${name};`).join('\n')}
    }
` : ''}${prefix ? `
    /** People choose how the number looks under Settings, Numbering. */
    @Bean
    NumberSeries ${module}${Record}Numbers() {
        return new NumberSeries("${prefix}", "${plurals}");
    }
` : ''}
    @Bean
    RecordType ${module}${Record}() {
        return new RecordType(${key_}, "${title}", "${plurals}", "${key}", "name",
                ${described.join(',\n                ')})${prefix ? `
            .sortedBy("-number")
            .beforeSave(r -> { if (r.isNew() && r.problems().isEmpty()) r.set("number", numbers.next("${prefix}", companies.get().today())); })` : ''}${moves.join('')};
    }
${steps.length ? `
    /** People change the state with the buttons only. The last words appear in the history. */
    private void move(Rec record, String state, String action) {
        records.getObject().set(${key_}, record.id(), Map.of("state", state), action);
    }
` : ''}}
`, file)
  change(join(java, `${Module}.java`), `    private ${Module}() {}`, `    public static final String ${table.toUpperCase()} = "${key}";\n    private ${Module}() {}`)
  // A field that must link to something needs a record there, which only you know how to make.
  const must = list.filter((f) => f.required && f.sample === null)
  write(`package com.modulyard;

import static com.modulyard.Fill.add;

import java.util.Map;
import org.springframework.stereotype.Component;

/** Lets the core's tests check that companies cannot see each other's ${plurals.toLowerCase()}. */
@Component
class ${Module}${Record}Fill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {${must.length ? `\n        // Add what ${must.map((f) => `"${f.title}"`).join(' and ')} should link to first, and put its id here.` : ''}
        add(owner, "${key}", Map.of("name", "First"${list.filter((f) => f.required).map((f) => `, "${f.name}", ${f.sample ?? '"put an id here"'}`).join('')}));
    }
}
`, testsOf(app), `${Module}${Record}Fill.java`)
  if (prefix || steps.length) write(`package com.modulyard;

import static com.modulyard.Fill.add;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ${Module}${Record}StepsTest extends IntegrationTest {

    @Test
    void ${steps.length ? 'itGoesFromStepToStep' : 'itGetsANumber'}() {
        var owner = signUp("${plurals}");
        var path = "/api/records/${key}/" + add(owner, "${key}", Map.of("name", "First"${list.filter((f) => f.required).map((f) => `, "${f.name}", ${f.sample ?? '"put an id here"'}`).join('')}));
${prefix ? `        assertThat(owner.get(path).ok().body().get("record").get("values").get("number").asString()).startsWith("${prefix}");\n` : ''}${steps.slice(1).map((s) => `        owner.post(path + "/actions/${s.key}").ok();
        assertThat(owner.get(path).ok().body().get("record").get("values").get("state").asString()).isEqualTo("${s.value}");\n`).join('')}${steps.length ? `        // A step is done once.
        assertThat(owner.post(path + "/actions/${steps.at(-1).key}").status()).isBetween(400, 499);\n` : ''}    }
}
`, testsOf(app), `${Module}${Record}StepsTest.java`)
  for (const need of new Set(list.map((f) => f.needs).filter((n) => n && n !== module))) addNeed(app, module, need)
  if (!first) change(join(app, 'web', 'src', 'modules', module, 'index.ts'), '  icons: { ', `  icons: { '${key}': 'i-lucide-${icon}', `)
  return { key, file, migration, table, Record, required: list.filter((f) => f.required) }
}

// What modules ask a service of this kind to do, and an example of what they send with it.
const WORK = {
  sms: ['send', 'Map.of("to", "+15550100", "text", "Hello")'],
  payment: ['charge', 'Map.of("to", "customer-1", "amount", "12.50", "currency", "USD", "text", "Invoice 1")'],
  email: ['send', 'Map.of("to", "someone@example.com", "subject", "Hello", "text", "Hello")'],
  courier: ['send', 'Map.of("to", "Someone", "address", "1 Example Street")'],
  bank: ['send', 'Map.of("text", "Hello")'],
  map: ['find', 'Map.of("address", "1 Example Street")'],
  tax: ['send', 'Map.of("number", "INV-1")'],
  marketplace: ['send', 'Map.of("number", "ITEM-1", "stock", 5)'],
}

/** Adds a connector for an outside service to a module of your own, with a test that holds it to the rules. */
export function createConnector({ module, name, kind }, app = root) {
  const { config, base, java } = homeOf(app, module ?? '')
  if (!config.own.includes(module)) throw new Mistake(`${module ? `${module} is not a module of your own` : 'Say which module gets it'}. ${config.own.length ? `Yours: ${config.own.join(', ')}.` : 'Make one first with: node cli/modulyard.mjs module messages'}`)
  const title = (name ?? '').trim()
  const Name = pascal(title)
  if (!/^[A-Z][A-Za-z0-9]{1,39}$/.test(Name) || badTitle(title)) throw new Mistake('Give the service a name that starts with a letter, such as "Bright SMS".')
  if (!WORK[kind]) throw new Mistake(`Say what the service does with --kind: ${Object.keys(WORK).join(', ')}.`)
  const [work, example] = WORK[kind]
  const Class = `${Name}Connector`
  const file = join(java, 'internal', `${Class}.java`)
  const test = join(testsOf(app), `${Class}Test.java`)
  if (existsSync(file) || existsSync(test)) throw new Mistake(`There is already a connector called ${title}.`)
  write(`package ${base}.internal;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Talks to ${title}. Change the addresses, the headers and the names of the values to what its own guide says. */
@Component
class ${Class} implements Connector {

    private static final String LIVE = "https://api.example.com/v1";
    private static final String TRIAL = "https://sandbox.example.com/v1";
    private static final int MOST_BYTES = 1_000_000;
    private final OutsideWeb web;
    private final JsonMapper json;

    ${Class}(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "${kebab(title)}"; }
    @Override public String title() { return "${title}"; }
    @Override public Kind kind() { return Kind.${kind.toUpperCase()}; }

    /** What the company fills in. A secret one is never shown again. */
    @Override public List<Setting> settings() { return List.of(new Setting("key", "Key", true)); }

    @Override
    public Map<String, Object> call(Call call) throws Exception {
        return switch (call.operation()) {
            // It only looks whether the key is good, and changes nothing there.
            case TEST -> read(web.get(address(call, "/account"), headers(call), MOST_BYTES));
            case "${work}" -> read(web.send(address(call, "/${work}"), headers(call), json.writeValueAsBytes(call.data()), MOST_BYTES));
            default -> throw new Refused("${title} cannot do this.");
        };
    }

    private static String address(Call call, String path) { return call.settings().getOrDefault(STAND_IN, call.live() ? LIVE : TRIAL) + path; }

    /** The reference stays the same when a call is repeated, so the service can do the work once. */
    private static Map<String, String> headers(Call call) {
        return Map.of("Authorization", "Bearer " + call.settings().get("key"), "Content-Type", "application/json", "Idempotency-Key", call.reference());
    }

    private Map<String, Object> read(OutsideWeb.Answer answer) {
        return answer.body().length == 0 ? Map.of() : json.readValue(answer.body(), new TypeReference<>() {});
    }
}
`, file)
  write(`package com.modulyard;

import java.util.Map;

/** The rules every connector must keep are in {@link ConnectorKit}. Add tests of your own for what ${title} answers. */
class ${Class}Test extends ConnectorKit {

    @Override protected String connector() { return "${kebab(title)}"; }
    @Override protected Map<String, String> settings() { return Map.of("key", "secret-of-the-test"); }
    @Override protected String operation() { return "${work}"; }
    @Override protected Map<String, Object> data() { return ${example}; }
    @Override protected String answer() { return "{\\"id\\":\\"1\\",\\"status\\":\\"accepted\\"}"; }
}
`, test)
  return { file, test, key: kebab(title) }
}

/** Lets a module of your own use another one: in its build file, for the order of tables, and in what the core knows about it. */
function addNeed(app, module, need) {
  const { home, java } = homeOf(app, module)
  const pom = join(home, 'pom.xml')
  if (read(pom).includes(`<artifactId>modulyard-${need}</artifactId>`)) return
  change(pom, '  </dependencies>\n', `${entry(need)}  </dependencies>\n`)
  const types = join(java, 'internal', `${pascal(module)}Module.java`)
  writeFileSync(types, read(types).replaceAll(/NEEDS = List\.of\(([^)]*)\)/g, (_, now) => `NEEDS = List.of(${now ? `${now}, ` : ''}"${need}")`))
}

export function createModule({ name, title, record, plural, fields, moduleIcon = 'box', icon = 'box', number, steps, samples }, app = root) {
  const module = snake(name ?? '')
  if (!/^[a-z][a-z0-9]{1,29}$/.test(module) || TAKEN.has(module)) throw new Mistake('Give the module a short name of its own, in one word, such as "workshop".')
  if (existsSync(join(app, 'backend', 'modules', module))) throw new Mistake(`There is already a module called ${module}.`)
  const heading = (title || pascal(name)).trim()
  const recordTitle = (record || title || name).trim()
  if (badTitle(heading)) throw new Mistake('Use only letters, numbers and spaces in titles.')
  if (TAKEN.has(snake(recordTitle)) || !/^[a-z][a-z0-9_]{1,39}$/.test(snake(recordTitle)) || badTitle(recordTitle)) throw new Mistake('Give the record a name of its own that starts with a letter, such as "Repair job".')
  const { config, home, base, java } = homeOf(app, module)
  // Read them before anything is written, so a mistake leaves nothing behind.
  readFields(fields, [...config.modules, ...config.own, module], samples)
  splitSteps(steps)
  if (number && !/^[A-Z]{2,5}$/.test(number)) throw new Mistake('Number papers with two to five capital letters, such as JOB.')
  const Module = pascal(module)

  write(`<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>com.modulyard</groupId>
    <artifactId>modulyard-parent</artifactId>
    <version>${/<artifactId>modulyard-parent<\/artifactId>\s*<version>([^<]+)</.exec(read(app, 'backend', 'pom.xml'))[1]}</version>
    <relativePath>../../pom.xml</relativePath>
  </parent>
  <artifactId>modulyard-${module}</artifactId>
  <name>${heading}</name>
  <dependencies>
    <!-- To use another module, add it here, then name it in NEEDS in ${Module}Module.java too. -->
    <dependency>
      <groupId>com.modulyard</groupId>
      <artifactId>modulyard-platform</artifactId>
    </dependency>
  </dependencies>
</project>
`, home, 'pom.xml')
  write(`package ${base};

/** Names other modules need to link to this one. */
public final class ${Module} {

    private ${Module}() {}
}
`, java, `${Module}.java`)
  write(`package ${base}.internal;

import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.records.RecordType;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Tells the core about this module. */
@Configuration
class ${Module}Module {

    private static final List<String> NEEDS = List.of();

    @Bean
    static ModuleTables ${module}Tables() {
        return new ModuleTables("${module}", NEEDS);
    }

    /** Every record type of this module gets its usual permissions. */
    @Bean
    ModuleManifest ${module}Manifest(List<RecordType> types) {
        return new ModuleManifest("${module}", "${heading}", NEEDS, types.stream().filter(t -> t.key().startsWith("${module}.")).flatMap(t -> t.permissions().stream()).toList());
    }
}
`, java, 'internal', `${Module}Module.java`)
  write(`import type { WebModule } from '../../core/modules'

// Lists and forms come from the record types. Add pages of your own with \`links\` and \`routes\`. Icons: lucide.dev/icons
export default {
  key: '${module}',
  title: '${heading}',
  icon: 'i-lucide-${moduleIcon}',
  order: 500,
  icons: { '${module}.${snake(recordTitle)}': 'i-lucide-${icon}' },
} satisfies WebModule
`, app, 'web', 'src', 'modules', module, 'index.ts')
  const made = createRecord({ module, record: recordTitle, plural, fields, number, steps, icon, samples }, app, true)
  const values = `"name", "First"${made.required.map((f) => `, "${f.name}", ${f.sample ?? '"put an id here"'}`).join('')}`
  write(`package com.modulyard;

import static com.modulyard.Fill.add;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ${Module}Test extends IntegrationTest {

    @Test
    void oneIsAddedChangedAndKeptFromOthers() {
        var owner = signUp("${heading}");
        var path = "/api/records/${made.key}/" + add(owner, "${made.key}", Map.of(${values}));
        owner.put(path, Map.of("version", 1, "values", Map.of("name", "Second"))).ok();
        assertThat(owner.get(path).ok().body().get("record").get("values").get("name").asString()).isEqualTo("Second");
        owner.post("/api/records/${made.key}", Map.of()).is(422);
        signUp("Someone else").get(path).is(404);
    }

    @Test
    void seeingDoesNotMeanChanging() {
        var owner = signUp("${heading} roles");
        var path = "/api/records/${made.key}/" + add(owner, "${made.key}", Map.of(${values}));
        owner.post("/api/roles", Map.of("name", "Reader", "permissions", Map.of("${made.key}.view", "ALL"))).ok();
        var reader = addMember(owner, "Reader");
        reader.get(path).ok();
        reader.put(path, Map.of("version", 1, "values", Map.of("name", "Second"))).is(403);
    }
}
`, testsOf(app), `${Module}Test.java`)

  list(app, module, config)
  return { module, key: made.key, home }
}

/** Makes the build and the settings know a module of the app's own. */
function list(app, module, config, more = {}) {
  change(join(app, 'backend', 'pom.xml'), `    ${OWN}`, `    ${OWN}    <module>modules/${module}</module>\n`)
  change(join(app, 'backend', 'pom.xml'), '    </dependencies>\n  </dependencyManagement>', `${deeper(entry(module, true))}    </dependencies>\n  </dependencyManagement>`)
  change(join(app, 'backend', 'app', 'pom.xml'), `    ${OWN}`, `    ${OWN}${entry(module)}`)
  if (!config.own.length) change(mainClass(app), PLAIN, ownPackage(config.package))
  saveSettings(app, { ...config, own: [...config.own, module], ...more })
}

// ---- doctor --------------------------------------------------------------

function tool(command, ...args) {
  try {
    return execFileSync(command, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], timeout: 20_000 }).trim()
  } catch {
    return null
  }
}
const busy = (port) => new Promise((done) => {
  const socket = connect({ port, host: '127.0.0.1', timeout: 1000 })
  const end = (answer) => { socket.destroy(); done(answer) }
  socket.on('connect', () => end(true)).on('error', () => end(false)).on('timeout', () => end(false))
})

async function doctor(app = root) {
  const problems = []
  const check = (good, text, fix) => {
    console.log(`  ${good ? 'OK ' : 'NO '} ${text}`)
    if (!good) problems.push(fix)
  }
  const { slug } = settings(app)
  check(Number(process.versions.node.split('.')[0]) >= 24, `Node ${process.versions.node}`, 'Install Node 24 or newer from nodejs.org.')
  const docker = tool('docker', 'info', '--format', '{{.ServerVersion}}')
  check(docker, docker ? `Docker ${docker} is running` : 'Docker is not running', 'Start Docker Desktop, and wait until it says it is running.')
  const jdk = /"?(\d+)[."]/.exec(tool('java', '--version')?.replace(/^\D+/, '"') ?? '')?.[1]
  console.log(Number(jdk) >= 25 ? `  OK  Java ${jdk}` : '  --  Java 25 or newer was not found. It is only needed for `node dev.mjs backend` and `test`.')
  const example = read(app, '.env.example')
  const env = existsSync(join(app, '.env')) ? read(app, '.env') : null
  if (env === null) console.log('  --  .env does not exist yet. `node dev.mjs full` makes it.')
  else {
    const missing = [...example.matchAll(/^(\w+)=/gm)].map((m) => m[1]).filter((k) => !new RegExp(`^${k}=.+`, 'm').test(env))
    check(!missing.length, missing.length ? `.env has no value for ${missing.join(', ')}` : '.env is complete', 'Delete the empty lines from .env. The next `node dev.mjs full` fills them in.')
  }
  const ours = (docker && tool('docker', 'ps', '--filter', `label=com.docker.compose.project=${slug}`, '--format', '{{.Ports}}')) || ''
  for (const [, key, port] of (env ?? example).matchAll(/^(\w+_PORT)=(\d+)/gm)) {
    // Docker writes neighbours together, such as 9000-9001->.
    if ([...ours.matchAll(/:(\d+)(?:-(\d+))?->/g)].some(([, first, last = first]) => Number(port) >= Number(first) && Number(port) <= Number(last))) continue
    const taken = await busy(Number(port))
    check(!taken, `Port ${port} (${key}) is ${taken ? 'used by another program' : 'free'}`, `Change ${key} in .env to another number.`)
  }
  if (ours) console.log('  OK  This app is running')
  console.log(problems.length ? `\nTo fix it:\n${problems.map((p) => `- ${p}`).join('\n')}` : '\nEverything looks right.')
  if (problems.length) process.exitCode = 1
}

// ---- changing an app ------------------------------------------------------

const madeFiles = (app) => {
  const made = remembered(app)
  if (!made) throw new Mistake('This app does not know how it was made, so its files cannot be told apart from your own changes. Only apps made straight from Modulyard, from version 0.1.0 on, can do this.')
  return made
}
function inTemp(work) {
  const temp = mkdtempSync(join(tmpdir(), 'modulyard-change-'))
  try { return work(join(temp, 'app')) } finally { rmSync(temp, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 }) }
}
/** The files as the foundation in another folder would make them for this app today, with its own generator. */
async function madeBy(from, app, modules) {
  if (!from || !existsSync(join(from, 'kits')) || !existsSync(join(from, 'modulyard.json'))) throw new Mistake('Say where Modulyard is, such as --from ../modulyard. Without --from it is downloaded.')
  const { name, package: base, kit, country, brand, samples } = settings(app)
  const theirs = await import(pathToFileURL(join(resolve(from), 'cli', 'modulyard.mjs')).href)
  return inTemp((target) => {
    const { chosen } = theirs.createApp({ name, target, modules, package: base, kit, country, brand, empty: samples === false }, resolve(from))
    return { next: filesOf(target), chosen: [...chosen.keys()], foundation: settings(from).foundation }
  })
}
const same = (a, b) => Object.keys({ ...a, ...b }).every((name) => a[name] === b[name])

/** Puts one more module, and what it needs, into an app. @returns what changes; `go` does it */
export async function addModule(name, from, app = root) {
  const mine = settings(app)
  if ([...mine.modules, ...mine.own].includes(name)) throw new Mistake(`This app already has ${name}.`)
  const made = madeFiles(app)
  if (!same(made, (await madeBy(from, app, mine.modules)).next)) throw new Mistake(`Modulyard in ${resolve(from)} is not the version this app was made from. Run upgrade first.`)
  const { next, chosen } = await madeBy(from, app, [...mine.modules, name])
  const added = chosen.filter((m) => !mine.modules.includes(m))
  // Its data was to be deleted, and now it is wanted again.
  const drops = added.map((m) => dropFile(app, m)).filter((f) => existsSync(f))
  return { what: plan(app, made, next), added, go(what) { drops.forEach((f) => rmSync(f)); apply(app, what, next); saveSettings(app, { ...mine, modules: chosen }); tellReadme(app, added) } }
}

function tellReadme(app, added, removed = []) {
  const file = join(app, 'README.md')
  if (existsSync(file)) writeFileSync(file, changeReadme(readFileSync(file, 'utf8'), added, removed, modulePages(app, added)))
}

const dropFile = (app, name) => join(app, 'backend', 'app', 'src', 'main', 'resources', 'db', 'migration', 'platform', `R__without_${name}.sql`)

const dropText = (name) => `-- Deletes what the module ${name} kept, for good.\nDROP SCHEMA IF EXISTS ${name} CASCADE;\n`

/** Takes a module out of an app. Its tables stay in the database unless `drop` is set. */
export function takeOutModule(name, app = root, drop = false) {
  const mine = settings(app)
  const bought = mine.installed?.[name]
  if (mine.own.includes(name) && !bought) throw new Mistake(`${name} is a module of your own. Delete its folders yourself.`)
  const all = needs(app)
  if (!all[name]) throw new Mistake(`This app has no module called "${name}". It has: ${Object.keys(all).join(', ')}.`)
  const users = Object.keys(all).filter((m) => all[m].includes(name))
  if (users.length) throw new Mistake(`${users.join(', ')} ${users.length === 1 ? 'needs' : 'need'} ${name}. Take ${users.length === 1 ? 'that' : 'those'} out first.`)
  if (bought) {
    const what = { add: [], update: [], merge: [], clash: [], remove: ownPlaces(app, name), kept: [], write: {} }
    return {
      what, lost: [],
      go(what) {
        apply(app, what)
        change(join(app, 'backend', 'pom.xml'), `    <module>modules/${name}</module>\n`, '')
        change(join(app, 'backend', 'pom.xml'), deeper(entry(name, true)), '')
        change(join(app, 'backend', 'app', 'pom.xml'), entry(name), '')
        for (const folder of [`backend/modules/${name}`, `web/src/modules/${name}`]) rmSync(join(app, folder), { recursive: true, force: true })
        rmSync(join(app, '.modulyard', `${name}${ENDING}`), { force: true })
        if (drop) write(dropText(name), dropFile(app, name))
        const { [name]: gone, ...installed } = mine.installed
        const own = mine.own.filter((m) => m !== name)
        // The place for modules of one's own is made with the first one.
        if (!own.length) change(mainClass(app), ownPackage(mine.package), PLAIN)
        saveSettings(app, { ...mine, own, installed })
      },
    }
  }
  const made = madeFiles(app)
  const next = inTemp((target) => { unpack(made, target); removeModule(target, name); return filesOf(target) })
  const what = plan(app, made, next)
  // A module does not work in halves, so its files go even when somebody changed them.
  const lost = what.kept.filter((f) => next[f] === undefined)
  const more = [`backend/modules/${name}`, `web/src/modules/${name}`].flatMap((folder) => (existsSync(join(app, folder)) ? Object.keys(filesOf(join(app, folder))).map((f) => `${folder}/${f}`) : [])).filter((f) => made[f] === undefined)
  what.kept = what.kept.filter((f) => !lost.includes(f))
  what.remove = [...what.remove, ...lost, ...more]
  return {
    what, lost: [...lost, ...more],
    go(what) {
      apply(app, what, next)
      for (const folder of [`backend/modules/${name}`, `web/src/modules/${name}`]) rmSync(join(app, folder), { recursive: true, force: true })
      if (drop) write(dropText(name), dropFile(app, name))
      saveSettings(app, { ...mine, modules: mine.modules.filter((m) => m !== name) })
      tellReadme(app, [], [name])
    },
  }
}

const later = (a, b) => {
  const [x, y] = [a, b].map((v) => v.split('.').map(Number))
  const i = x.findIndex((n, at) => n !== y[at])
  return i < 0 ? 0 : x[i] - y[i]
}

/** What the versions in between say about the app's own modules, and what they change in them. */
async function updatesFor(from, app, was, now) {
  const folder = join(resolve(from), 'cli', 'updates')
  const versions = (existsSync(folder) ? readdirSync(folder) : []).filter((f) => /^\d+\.\d+\.\d+\.mjs$/.test(f)).map((f) => f.slice(0, -4)).filter((v) => later(v, was) > 0 && later(v, now) <= 0).sort(later)
  const mine = {}
  for (const module of settings(app).own) for (const part of [`backend/modules/${module}`, `web/src/modules/${module}`]) {
    if (existsSync(join(app, part))) for (const [name, text] of Object.entries(filesOf(join(app, part)))) if (!text.startsWith('\0')) mine[`${part}/${name}`] = text
  }
  const before = { ...mine }, notes = [], warnings = []
  for (const version of versions) {
    const { notes: said = [], warnings: warned = [], update } = (await import(pathToFileURL(join(folder, `${version}.mjs`)).href)).default
    notes.push(...said.map((n) => `${version}: ${n}`))
    if (update) for (const name of Object.keys(mine)) if (!/\/db\/migration\//.test(name)) mine[name] = update(mine[name], name)
    warnings.push(...warned)
  }
  const places = warnings.flatMap(({ find, say }) => Object.entries(mine).flatMap(([name, text]) => text.split('\n').flatMap((line, i) => (new RegExp(find.source, find.flags.replace('g', '')).test(line) ? [`${name}:${i + 1}  ${say}`] : []))))
  return { notes, places, own: Object.fromEntries(Object.entries(mine).filter(([name, text]) => text !== before[name])) }
}

/** Brings an app to the version of Modulyard in another folder. */
export async function upgradeApp(from, app = root) {
  const mine = settings(app)
  const made = madeFiles(app)
  const { next, chosen, foundation } = await madeBy(from, app, mine.modules)
  if (later(foundation, mine.foundation) < 0) throw new Mistake(`Modulyard in ${resolve(from)} is version ${foundation}, and this app already has ${mine.foundation}.`)
  const steps = changedSteps(made, next)
  if (steps.length) throw new Mistake(`The new version changes steps that databases already ran, so it cannot be used:\n${steps.map((s) => `  ${s}`).join('\n')}`)
  const { notes, places, own } = await updatesFor(from, app, mine.foundation, foundation)
  const what = plan(app, made, next)
  what.own = Object.keys(own)
  Object.assign(what.write, own)
  return { what, notes, places, was: mine.foundation, foundation, added: chosen.filter((m) => !mine.modules.includes(m)), go(what) { apply(app, what, next); saveSettings(app, { ...mine, modules: chosen, foundation, commit: commitOf(from) }); tellReadme(app, chosen.filter((m) => !mine.modules.includes(m))) } }
}

// ---- packages ------------------------------------------------------------

const ownPlaces = (app, module) => {
  const all = [`backend/modules/${module}`, `web/src/modules/${module}`].flatMap((folder) => (existsSync(join(app, folder)) ? Object.keys(filesOf(join(app, folder))).map((f) => `${folder}/${f}`) : []))
  const tests = 'backend/app/src/test/java/com/modulyard'
  if (existsSync(join(app, tests))) all.push(...readdirSync(join(app, tests)).filter((f) => new RegExp(`^${pascal(module)}([A-Z]\\w*)?\\.java$`).test(f)).map((f) => `${tests}/${f}`))
  if (existsSync(join(app, 'web', 'e2e', `${module}.spec.ts`))) all.push(`web/e2e/${module}.spec.ts`)
  return all.sort()
}
const folderOf = (base) => base.replaceAll('.', '/')
const VERSION = /(<artifactId>modulyard-parent<\/artifactId>\s*<version>)([^<]+)/

/** Puts a module of the app's own in one signed file. */
export function packModule({ name, version, title, about = '', key, to = '.' }, app = root) {
  const { own, package: base, foundation } = settings(app)
  if (!own.includes(name)) throw new Mistake(`This app has no module of its own called "${name}". It has: ${own.join(', ') || 'none'}.`)
  if (!/^\d+\.\d+\.\d+$/.test(version ?? '')) throw new Mistake('Give it a version of three numbers, such as --version 1.0.0')
  if (!key) throw new Mistake('Say where your key is, such as --key ../my-key.pem. It is made there the first time. Keep it safe and secret: only with it can you give out updates.')
  if (!relative(resolve(app), resolve(key)).startsWith('..') && !/^[A-Z]:/i.test(relative(resolve(app), resolve(key)))) throw new Mistake('Keep the key outside the app, so it is not given away with it.')
  // Another app has another Java package, so ours is taken out of the text and the folders.
  const mine = new RegExp(`\\b${base.replaceAll('.', '\\.')}\\.(?=(${own.join('|')})\\b)`, 'g')
  const files = {}
  for (const file of ownPlaces(app, name)) {
    const text = filesOf(join(app, dirname(file)))[basename(file)]
    files[file.replace(`/java/${folderOf(base)}/`, '/java/{{package}}/')] = text.startsWith('\0') ? text : text.replace(mine, '{{package}}.').replace(VERSION, '$1{{version}}')
  }
  const manifest = { name, title: title || pascal(name), about, version, foundation, needs: needs(app)[name] }
  const file = join(to, `${name}-${version}${ENDING}`)
  mkdirSync(to, { recursive: true })
  writeFileSync(file, seal({ manifest, files }, key))
  return { file, manifest, count: Object.keys(files).length, abilities: abilities(name, files, [...settings(app).modules, ...own]) }
}

/** Puts a module of somebody else in an app, or brings it to a newer version. @returns what it is and does; `go` does it */
export function installModule(bytes, app = root) {
  const found = open(bytes)
  if (!found) throw new Mistake('This is not a module package, or somebody changed it after it was signed. Do not use it.')
  const { manifest, key } = found
  const { name, version, foundation } = manifest
  const mine = settings(app)
  if (!/^[a-z][a-z0-9]{1,29}$/.test(name) || TAKEN.has(name) || !/^\d+\.\d+\.\d+$/.test(version)) throw new Mistake('This package has a name or version that is not allowed.')
  const allowed = [`backend/modules/${name}/`, `web/src/modules/${name}/`, 'backend/app/src/test/java/com/modulyard/' + pascal(name), `web/e2e/${name}.spec.ts`]
  const odd = Object.keys(found.files).find((f) => f.includes('..') || f.includes('\\') || f.includes(':') || !allowed.some((a) => f.startsWith(a)))
  if (odd) throw new Mistake(`This package wants to write outside its own folders, at ${odd}. Do not use it.`)
  const before = mine.installed?.[name]
  if (!before && [...mine.modules, ...mine.own].includes(name)) throw new Mistake(`This app already has another module called ${name}.`)
  if (before && before.key !== key) throw new Mistake(`${name} in this app was made by somebody else. An update must come from the same person.`)
  if (before && later(version, before.version) <= 0) throw new Mistake(`This app already has ${name} ${before.version}.`)
  const missing = manifest.needs.filter((n) => ![...mine.modules, ...mine.own].includes(n))
  if (missing.length) throw new Mistake(`${name} needs ${missing.join(', ')}. Add ${missing.length === 1 ? 'it' : 'them'} first.`)
  const [a, b] = [foundation, mine.foundation].map((v) => v.split('.').map(Number))
  if (later(foundation, mine.foundation) > 0) throw new Mistake(`${name} ${version} was made for Modulyard ${foundation}, and this app has ${mine.foundation}. Upgrade first.`)
  const maybe = a[0] !== b[0] || (a[0] === 0 && a[1] !== b[1])
  const here = /<artifactId>modulyard-parent<\/artifactId>\s*<version>([^<]+)/.exec(read(app, 'backend', 'pom.xml'))[1]
  const fit = (files) => Object.fromEntries(Object.entries(files).map(([file, text]) => [file.replace('/java/{{package}}/', `/java/${folderOf(mine.package)}/`), text.startsWith('\0') ? text : text.replaceAll('{{package}}.', `${mine.package}.`).replace(VERSION, `$1${here}`)]))
  const kept = join(app, '.modulyard', `${name}${ENDING}`)
  const made = before && existsSync(kept) ? fit(open(readFileSync(kept)).files) : {}
  const next = fit(found.files)
  const steps = changedSteps(made, next)
  if (steps.length) throw new Mistake(`This version changes steps that databases already ran, so it cannot be used: ${steps.join(', ')}`)
  const what = plan(app, made, next)
  return {
    manifest, what, was: before?.version, maker: fingerprint(key), maybe, abilities: abilities(name, found.files, [...mine.modules, ...mine.own]),
    go(what) {
      apply(app, what)
      mkdirSync(dirname(kept), { recursive: true })
      writeFileSync(kept, bytes)
      const installed = { ...mine.installed, [name]: { version, key } }
      if (before) saveSettings(app, { ...mine, installed })
      else {
        list(app, name, mine, { installed })
        rmSync(dropFile(app, name), { force: true })
      }
    },
  }
}

/** Where people share modules with everybody. */
export const GALLERY = 'https://modulyard.baniamin.com/gallery'
const noGallery = (error) => { throw error instanceof Mistake ? error : new Mistake(`The gallery could not be read. ${error.message}`) }

/** The plans in a gallery. @returns name, title, about, by, needs and what this app lacks for it */
export async function plansAt(at = GALLERY, app = root) {
  const { plans = [] } = JSON.parse((await readAt(at, 'modules.json')).toString('utf8'))
  const mine = settings(app)
  return plans.map((p) => ({ ...p, lacks: p.needs.filter((n) => ![...mine.modules, ...mine.own].includes(n)) }))
}

/** A plan from a file, or the one with this name in the gallery. */
export async function planText(name, at = GALLERY, app = root) {
  if (existsSync(name) || !/^[a-z][a-z0-9]{1,29}$/.test(name)) return readFileSync(name, 'utf8')
  const plan = (await plansAt(at, app).catch(noGallery)).find((p) => p.name === name)
  if (!plan) throw new Mistake(`There is no file and no plan called ${name}. See what there is: directory`)
  if (plan.lacks.length) throw new Mistake(`This plan uses ${plan.lacks.join(', ')}. Add that first: node cli/modulyard.mjs add-module ${plan.lacks[0]} --apply`)
  return (await readAt(at, `plans/${name}.json`).catch(noGallery)).toString('utf8')
}

/** The modules in a directory, and whether they fit this app. */
export async function directory(at, app = root) {
  const { modules } = JSON.parse((await readAt(at, 'modules.json')).toString('utf8'))
  const mine = settings(app)
  return modules.map((m) => {
    const lacks = m.needs.filter((n) => ![...mine.modules, ...mine.own].includes(n))
    const has = mine.installed?.[m.name]
    return { ...m, fits: later(m.foundation, mine.foundation) > 0 ? `needs Modulyard ${m.foundation}` : lacks.length ? `needs ${lacks.join(', ')}` : has ? (later(m.version, has.version) > 0 ? `update from ${has.version}` : 'installed') : 'fits' }
  })
}
async function packageFrom(name, at) {
  if (!at) return readFileSync(name)
  const { modules } = JSON.parse((await readAt(at, 'modules.json')).toString('utf8'))
  const found = modules.find((m) => m.name === name)
  if (!found) throw new Mistake(`There is no ${name} at ${at}.`)
  // Its maker may keep the package elsewhere. What is there must still be the file that the directory promised.
  if (/[\\/:]/.test(found.file) && !/^https:\/\/[a-z0-9.-]+\//i.test(found.file)) throw new Mistake('This directory names a file somewhere else. Do not use it.')
  const bytes = await readAt(at, found.file)
  if (sha256(bytes) !== found.sha256) throw new Mistake(`${found.file} is not the file the directory promised.`)
  return bytes
}

/** How many rows a module keeps in the database of this app, or null when it does not run. */
function rowsOf(app, name) {
  const { slug } = settings(app)
  const id = tool('docker', 'ps', '-q', '--filter', `label=com.docker.compose.project=${slug}`, '--filter', 'label=com.docker.compose.service=db')
  if (!id) return null
  const text = tool('docker', 'exec', id.split('\n')[0], 'psql', '-U', 'postgres', '-d', 'modulyard', '-tA', '-c',
    `SELECT table_name || ' ' || (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM %I.%I', table_schema, table_name), false, true, '')))[1]::text FROM information_schema.tables WHERE table_schema = '${name}' AND table_type = 'BASE TABLE' AND table_name NOT LIKE 'flyway%'`)
  return text === null || text === undefined ? null : text.split('\n').filter(Boolean).map((l) => l.split(' ')).map(([table, n]) => ({ table, rows: Number(n) })).filter((t) => t.rows).sort((a, b) => b.rows - a.rows)
}

function report(what, lost = []) {
  const list = (files, title, most = 15) => {
    if (!files.length) return
    console.log(`\n${title} (${files.length})`)
    for (const f of files.slice(0, most)) console.log(`  ${f}`)
    if (files.length > most) console.log(`  and ${files.length - most} more`)
  }
  console.log(`${what.add.length} new files, ${what.update.length} changed, ${what.remove.length} removed.`)
  list(what.own ?? [], 'Your own modules, changed to fit the new version', 100)
  list(what.merge, 'You changed these too. Both changes are kept')
  list(what.clash, 'You and the new version changed the same place. Look for <<<<<<< in these and choose', 100)
  list(what.kept, 'These stay as you made them, although the new version is different. Compare them yourself', 100)
  list(lost, 'Your own changes in these are lost with the module', 100)
}

/** Everything can be looked at first. Only --apply changes files. */
function finish(app, change, done, applied) {
  if (!applied) return void console.log('\nNothing was changed yet. Do the same with --apply to do it.')
  if (tool('git', '-C', app, 'rev-parse', '--is-inside-work-tree') === 'true' && tool('git', '-C', app, 'status', '--porcelain')) throw new Mistake('\nThere are changes that are not in git yet. Commit them first, so you can go back.')
  change.go(change.what)
  console.log(`\n${done}\n\nNext:\n  node dev.mjs types\n  node dev.mjs test\n  node dev.mjs full`)
}

// ---- command line --------------------------------------------------------

const HELP = `Usage:
  node cli/modulyard.mjs new [folder] --name "Repair Desk" [--kit wholesale] [--modules contacts,catalogue] [--all] [--empty] [--country BD] [--package com.example.repairs] [--brand #0b6cff]
  node cli/modulyard.mjs kits
  node cli/modulyard.mjs module workshop [--title Workshop] [--record "Repair job"] [--plural "Repair jobs"] [--fields "..."] [--number JOB] [--steps "..."]
  node cli/modulyard.mjs record workshop "Spare part" [--plural "Spare parts"] [--fields "..."] [--number PART] [--steps "..."]
  node cli/modulyard.mjs describe "I need a module for car parking" [--yes]
  node cli/modulyard.mjs describe --plan plan.json [--yes]
  node cli/modulyard.mjs connector workshop "Bright SMS" --kind sms
  node cli/modulyard.mjs add-module rental [--from ../modulyard] [--apply]
  node cli/modulyard.mjs remove-module rental [--drop-data] [--apply]
  node cli/modulyard.mjs upgrade [--from ../modulyard] [--apply]
  node cli/modulyard.mjs pack-module workshop --version 1.0.0 --key ../my-key.pem [--title Workshop] [--about "..."] [--to ../packages]
  node cli/modulyard.mjs install-module ../packages/workshop-1.0.0.modulyard.gz [--apply]
  node cli/modulyard.mjs install-module workshop --at https://example.com/modules [--apply]
  node cli/modulyard.mjs directory [https://example.com/modules]          without an address: the gallery
  node cli/modulyard.mjs share plan.json --by yourname --group Services
  node cli/modulyard.mjs make-directory ../packages
  node cli/modulyard.mjs doctor

Give no answers to "new" and it asks. With --empty the app has no sample companies. Without --from, Modulyard is downloaded from GitHub.

Fields: "code, bought on:date, price:money, state:choice(In use|Sold), customer:link(contacts.contact), notes:long"
Kinds: ${Object.keys(KINDS).join(', ')}, choice(...), link(...). Every record has a name already. Put ! behind a kind that must be filled in.
Steps: "New|Start work: In work|Finish: Done". What stands before the colon is on the button.`

/** "my-shop" becomes "My Shop". */
const nameFrom = (folder) => words(basename(resolve(folder))).map((w) => w[0].toUpperCase() + w.slice(1)).join(' ')

/** Asks what was not said. @returns whether somebody is there to answer */
async function ask(values, folder) {
  const said = values.kit || values.all || values.modules !== undefined
  if (!values.name && folder && (said || !process.stdin.isTTY)) values.name = nameFrom(folder)
  if (!process.stdin.isTTY || (values.name && values.empty)) return false
  const all = needs()
  const prompt = createInterface({ input: process.stdin, output: process.stdout })
  const answer = async (question) => (await prompt.question(question)).trim() || undefined
  // Only a clear no counts: the next command, pasted along, may begin with an n too.
  const samples = async () => { values.empty ||= /^no?$/i.test((await answer('Start with a sample company to try things in? (y/n) Press Enter for yes. ')) ?? '') }
  if (values.name) {
    await samples()
    prompt.close()
    console.log('')
    return false
  }
  const instead = folder && nameFrom(folder)
  while (!values.name) values.name = (await answer(`What is the app called?${instead ? ` Press Enter for ${instead}.` : ''} `)) ?? instead
  console.log('\nStart from a kit: a ready choice of modules, roles and sample data.\n')
  for (const [key, kit] of Object.entries(kits())) console.log(`  ${key.padEnd(12)} ${kit.about}`)
  while (!values.kit) {
    values.kit = await answer('\nWhich kit? Press Enter to choose modules yourself. ')
    if (!values.kit) break
    if (!kits()[values.kit]) { console.log(`There is no kit called "${values.kit}".`); values.kit = undefined }
  }
  if (!values.kit) {
    console.log(`\nModules: ${Object.keys(all).join(', ')}`)
    values.modules = await answer('Which ones do you want? Put commas between them, or press Enter for all. ')
  }
  values.country = (await answer('\nWhich country will it mostly be used in? Two letters, such as BD or GB. Press Enter to skip. '))?.toUpperCase()
  values.brand = await answer('Brand colour, such as #0b6cff? Press Enter to keep blue. ')
  await samples()
  prompt.close()
  console.log('')
  return true
}

/** Offers to start the new app, when somebody is there and Docker runs. */
async function offerStart(app) {
  if (!tool('docker', 'info', '--format', '{{.ServerVersion}}')) return
  const prompt = createInterface({ input: process.stdin, output: process.stdout })
  const yes = /^y/i.test(await prompt.question('\nStart it now? The first start takes some minutes. (y/n) '))
  prompt.close()
  if (yes) process.exitCode = await new Promise((done) => spawn(process.execPath, ['dev.mjs', 'full'], { cwd: app, stdio: 'inherit' }).on('exit', (code) => done(code ?? 1)))
}

/** Does something with Modulyard in a folder: the one that was named, or a download that goes away again. */
async function withModulyard(from, commit, work) {
  if (from) return work(from)
  const temp = mkdtempSync(join(tmpdir(), 'modulyard-download-'))
  try {
    console.log('Getting Modulyard from GitHub ...')
    try { await download(temp, commit) } catch (error) { throw new Mistake(error.message) }
    return await work(temp)
  } finally { rmSync(temp, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 }) }
}

async function main([command, ...rest]) {
  const { values, positionals } = parseArgs({ args: rest, allowPositionals: true, options: Object.fromEntries(['name', 'modules', 'kit', 'country', 'package', 'brand', 'title', 'record', 'plural', 'fields', 'kind', 'from', 'version', 'about', 'key', 'to', 'at', 'number', 'steps', 'plan', 'source', 'by', 'group'].map((k) => [k, { type: 'string' }]).concat(['apply', 'drop-data', 'all', 'empty', 'yes'].map((k) => [k, { type: 'boolean' }]))) })
  if (command === 'new') {
    const asked = await ask(values, positionals[0])
    if (!values.name) throw new Mistake('Say how the app is called, such as: my-shop --kit retail')
    if (positionals[0] && !asked && !values.kit && !values.all && values.modules === undefined) console.log('No kit or modules were named, so it gets every module.\n')
    const list = values.modules === undefined ? values.all ? Object.keys(needs()) : undefined : values.modules.split(',').map((m) => m.trim()).filter(Boolean)
    const { app, chosen, port } = createApp({ ...values, target: positionals[0], modules: list })
    console.log(`Made ${values.name} in ${app}\n`)
    for (const [module, why] of chosen) console.log(`  ${module.padEnd(12)} ${why}`)
    console.log(`\nNext:\n  cd "${app}"\n  node dev.mjs full\nThen open http://localhost:${port}\n\nEverything else is in its README.md.`)
    if (asked) await offerStart(app)
  } else if (command === 'module') {
    const { module, home } = createModule({ name: positionals[0], ...values })
    console.log(`Added ${module}.\n  Fields and rules:  ${relative(process.cwd(), home)}\n  Screens:           web/src/modules/${module}\n  Tests:             backend/app/src/test/java/com/modulyard/${pascal(module)}Test.java\n\nSee it with: node dev.mjs full`)
  } else if (command === 'record') {
    const { file, migration, key } = createRecord({ module: positionals[0], record: positionals[1], ...values })
    console.log(`Added ${key}.\n  Fields and rules:  ${relative(process.cwd(), file)}\n  Table:             ${relative(process.cwd(), migration)}\n\nSee it with: node dev.mjs full`)
  } else if (command === 'describe') {
    const { askClaude, makePlanned, readPlan, showPlan, writeQuestion } = await import('./describe.mjs')
    const wish = positionals.join(' ').trim()
    if (!wish && !values.plan) throw new Mistake('Say what the module should do, such as: describe "I need a module for car parking"')
    if (!values.plan && !process.env.ANTHROPIC_API_KEY && !process.env.ANTHROPIC_AUTH_TOKEN) {
      return void console.log(`Wrote ${writeQuestion(wish, root, resolve('module-question.txt'))}\n\n1. Paste all of it into any AI chat, such as Claude or ChatGPT.\n2. Save the answer as plan.json.\n3. node cli/modulyard.mjs describe --plan plan.json\n\nWith a key from platform.claude.com in ANTHROPIC_API_KEY, this asks Claude for you. It costs a few cents.`)
    }
    if (!values.plan) console.log('Asking Claude with your key. This takes up to a minute ...')
    const plan = values.plan ? readPlan(await planText(values.plan, values.at), root) : await askClaude(wish, root)
    console.log(`\n${showPlan(plan)}\n`)
    if (!values.yes) {
      if (!process.stdin.isTTY) return void console.log('Nothing was made yet. Do the same with --yes to make it.')
      const prompt = createInterface({ input: process.stdin, output: process.stdout })
      const said = (await prompt.question('Make this module? (y/n) ')).trim()
      prompt.close()
      if (!/^y(es)?$/i.test(said)) return void console.log('Nothing was made.')
    }
    const { module } = makePlanned(plan, root)
    console.log(`Added ${module}.\n  Fields and rules:  backend/modules/${module}\n  Screens:           web/src/modules/${module}\n  Tests:             backend/app/src/test/java/com/modulyard/${pascal(module)}*.java\n\nAll of it is ordinary code, which you can change.\nSee it with:   node dev.mjs full\nTest it with:  node dev.mjs test\nNot what you meant? git shows what was added, and can take it back.`)
  } else if (command === 'connector') {
    const { file, test } = createConnector({ module: positionals[0], name: positionals[1], kind: values.kind })
    console.log(`Added ${positionals[1]}.\n  What it does:  ${relative(process.cwd(), file)}\n  Its tests:     ${relative(process.cwd(), test)}\n\nPut in the addresses and values from the guide of the service. Test it with: node dev.mjs test`)
  } else if (command === 'kits') {
    for (const [key, kit] of Object.entries(kits())) console.log(`${key.padEnd(12)} ${kit.about}\n${''.padEnd(12)} Modules: ${kit.modules.join(', ')}. Roles: ${kit.roles.map((r) => r.name).join(', ')}.`)
  } else if (command === 'add-module') {
    await withModulyard(values.from, settings(root).commit, async (from) => {
      const change = await addModule(positionals[0], from)
      console.log(`Adds ${change.added.join(', ')}.`)
      report(change.what)
      finish(root, change, `Added ${change.added.join(', ')}.`, values.apply)
    })
  } else if (command === 'remove-module') {
    const name = positionals[0]
    const change = takeOutModule(name, root, values['drop-data'])
    const rows = rowsOf(root, name)
    if (rows === null) console.log(`The database of this app is not running, so I cannot say what ${name} keeps in it.`)
    else if (!rows.length) console.log(`${name} keeps nothing in the database of this computer.`)
    else console.log(`${name} keeps this in the database of this computer:\n${rows.slice(0, 20).map((t) => `  ${t.table.padEnd(28)} ${t.rows}`).join('\n')}${rows.length > 20 ? `\n  and ${rows.length - 20} more tables` : ''}`)
    console.log(values['drop-data'] ? 'All of it is DELETED FOR GOOD at the next start, in every database of this app. Make a backup first: node dev.mjs backup\n' : 'It stays in the database, where nothing uses it. It is there again if you add the module again.\n')
    report(change.what, change.lost)
    finish(root, change, `Took out ${name}.`, values.apply)
  } else if (command === 'upgrade') {
    await withModulyard(values.from, undefined, async (from) => {
      const change = await upgradeApp(from)
      console.log(`From ${change.was} to ${change.foundation}.${change.added.length ? ` Also adds ${change.added.join(', ')}, which other modules need now.` : ''}`)
      for (const note of change.notes) console.log(`  ${note}`)
      report(change.what)
      if (change.places.length) console.log(`\nYour own modules use things that will go (${change.places.length})\n${change.places.map((p) => `  ${p}`).join('\n')}`)
      finish(root, change, change.what.clash.length ? 'Changed. Now choose in the files with <<<<<<<.' : 'Changed.', values.apply)
    })
  } else if (command === 'pack-module') {
    const made = packModule({ name: positionals[0], ...values })
    console.log(`Made ${made.file} with ${made.count} files. What others are told it can do:\n${made.abilities.map((a) => `  ${a}`).join('\n') || '  Only its own records and pages'}`)
  } else if (command === 'install-module') {
    const change = installModule(await packageFrom(positionals[0], values.at))
    const { title, about, version } = change.manifest
    console.log(`${title} ${version}${change.was ? `, now ${change.was}` : ''}\n${about}\nMade by ${change.maker}. Ask the maker, in another way, whether this is their number.\n\nWhat it can do:\n${change.abilities.map((a) => `  ${a}`).join('\n') || '  Only its own records and pages'}\n\nIt runs inside your app, so it could still do more. Install only what you trust or have read.\n`)
    if (change.maybe) console.log('It was made for an older version of Modulyard, so run the tests before you use it.\n')
    report(change.what)
    finish(root, change, `Installed ${change.manifest.name} ${version}.`, values.apply)
  } else if (command === 'directory') {
    const at = positionals[0] ?? values.at ?? GALLERY
    for (const m of await directory(at).catch(noGallery)) console.log(`${m.name.padEnd(16)} ${m.version.padEnd(8)} ${m.fits.padEnd(22)} ${m.title}. ${m.about}\n${''.padEnd(16)} by ${fingerprint(m.key)}`)
    const plans = await plansAt(at)
    if (plans.length) console.log(`\nPlans. They hold no code, and the generator makes the module:\n`)
    for (const p of plans) console.log(`${p.name.padEnd(16)} ${(p.lacks.length ? `needs ${p.lacks.join(', ')}` : 'fits').padEnd(22)} ${p.title}. ${p.about}\n${''.padEnd(16)} by ${p.by}`)
    console.log(`\nTake a plan:    node cli/modulyard.mjs describe --plan <name>${at === GALLERY ? '' : ` --at ${at}`}\nTake a module:  node cli/modulyard.mjs install-module <name> --at ${at}`)
  } else if (command === 'share') {
    const { share } = await import('./gallery.mjs')
    if (!positionals[0]) throw new Mistake('Say what to share: a plan such as plan.json, or a package of pack-module')
    const { made, kind } = share({ ...values, file: positionals[0] }, root)
    console.log(`Wrote ${made}. To put it in the gallery:\n\n1. Open https://github.com/MasterBen00/modulyard/new/main/gallery/${kind}?filename=${basename(made)}\n2. Paste what is in the file, and propose the change. GitHub makes the pull request.\n\nIt is checked there by itself. Everybody can read what you share.`)
  } else if (command === 'make-directory') {
    console.log(`Wrote modules.json with ${makeDirectory(positionals[0]).length} modules. Put the whole folder on a web server.`)
  } else if (command === 'doctor') await doctor()
  else {
    console.log(HELP)
    if (command) process.exitCode = 1
  }
}

if (process.argv[1] && realpathSync(process.argv[1]) === realpathSync(fileURLToPath(import.meta.url))) {
  main(process.argv.slice(2)).catch((error) => {
    console.error(error instanceof Mistake || error.code?.startsWith('ERR_PARSE_ARGS') ? error.message : error)
    process.exitCode = 1
  })
}
