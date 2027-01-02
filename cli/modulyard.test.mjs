import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { cpSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { tmpdir } from 'node:os'
import { basename, dirname, join } from 'node:path'
import { after, test } from 'node:test'
import { gzipSync } from 'node:zlib'
import { fileURLToPath } from 'node:url'
import { filesOf } from './change.mjs'
import { download, getFile, newestRelease, unpackDownload } from './download.mjs'
import { getImages, missingImages } from './images.mjs'
import { makePlanned, question, readPlan, showPlan } from './describe.mjs'
import { checkModules, readGallery, share } from './gallery.mjs'
import { modulePages } from './guides.mjs'
import { makeDirectory } from './packages.mjs'
import { addModule, createApp, createConnector, createModule, createRecord, directory, installModule, kits, needs, packModule, planText, readFields, resolveModules, takeOutModule, upgradeApp } from './modulyard.mjs'

const temp = mkdtempSync(join(tmpdir(), 'modulyard-test-'))
after(() => rmSync(temp, { recursive: true, force: true }))
const files = (dir) => readdirSync(dir, { recursive: true, withFileTypes: true }).filter((e) => e.isFile()).map((e) => join(e.parentPath, e.name)).sort()
const print = (dir) => files(dir).map((f) => f.slice(dir.length) + createHash('sha256').update(readFileSync(f)).digest('hex'))

test('needed modules are added with a reason, before the module that needs them', () => {
  const all = needs()
  assert.deepEqual([...resolveModules(['catalogue'], all)], [['contacts', 'catalogue needs it'], ['catalogue', 'you chose it']])
  assert.throws(() => resolveModules(['nothing'], all), /no module called/)
})

test('the same answers make the same files, without modules left out, secrets or build results', () => {
  const answers = { name: 'Repair Desk', modules: ['contacts'], brand: '#aa3300' }
  const one = createApp({ ...answers, target: join(temp, 'one') }).app
  const two = createApp({ ...answers, target: join(temp, 'two') }).app
  assert.deepEqual(print(one), print(two))
  const names = files(one).map((f) => f.slice(one.length).replaceAll('\\', '/'))
  assert.deepEqual(names.filter((f) => /catalogue|node_modules|\/target\/|\/\.env$|PLAN\.md/i.test(f)), [])
  assert.ok(names.includes('/web/src/modules/contacts/index.ts'))
  assert.doesNotMatch(readFileSync(join(one, 'backend', 'pom.xml'), 'utf8') + readFileSync(join(one, 'backend', 'app', 'pom.xml'), 'utf8'), /catalogue/)
  // The tests of the core stay, whatever is left out. They also watch over modules people make.
  for (const kept of ['Fill', 'CompanySeparationTest', 'ModuleBoundariesTest', 'PushTest']) assert.ok(names.includes(`/backend/app/src/test/java/com/modulyard/${kept}.java`), kept)
  assert.match(readFileSync(join(one, 'LICENSE-MODULYARD'), 'utf8'), /^MIT License/)
  assert.ok(!names.includes('/LICENSE'))
  assert.match(readFileSync(join(one, 'compose.yaml'), 'utf8'), /^name: repair-desk$/m)
  assert.match(readFileSync(join(one, '.env.example'), 'utf8'), /^POSTGRES_PASSWORD=$/m)
  assert.notEqual(createApp({ name: 'Another', target: join(temp, 'three') }).port, JSON.parse(JSON.stringify(createApp({ ...answers, target: join(temp, 'four') }))).port)
})

test('a module is added once, and an app can be made from an app', () => {
  const app = createApp({ name: 'Workshop App', target: join(temp, 'own'), package: 'com.example.shop' }).app
  createModule({ name: 'workshop', record: 'Repair job' }, app)
  assert.ok(existsSync(join(app, 'backend/modules/workshop/src/main/java/com/example/shop/workshop/internal/RepairJobType.java')))
  assert.match(readFileSync(join(app, 'backend/app/pom.xml'), 'utf8'), /modulyard-workshop/)
  // The tutorial in an app shows the folders and names of that app, so its code can be copied as it is.
  const tutorial = (from) => readFileSync(join(from, 'docs/guide/2-your-own-module.md'), 'utf8')
  assert.match(tutorial(app), /java\/com\/example\/shop\/workshop\/internal\/RepairJobType\.java/)
  assert.doesNotMatch(tutorial(app).replace(/in place of .*/, ''), /example[./]wholesale/)
  assert.throws(() => createModule({ name: 'workshop' }, app), /already/)
  assert.throws(() => createModule({ name: 'platform' }, app), /of its own/)
  assert.match(readFileSync(join(app, 'mobile/android/app/src/main/AndroidManifest.xml'), 'utf8'), /android:label="(?!Modulyard")/)
  assert.match(readFileSync(join(app, 'mobile/android/app/build.gradle.kts'), 'utf8'), /applicationId = "(?!app\.modulyard)[a-z.]+\.mobile"/)
  assert.ok(!existsSync(join(app, 'mobile/build')))
  const copy = createApp({ name: 'Second', target: join(temp, 'copy'), modules: ['workshop'] }, app).app
  assert.match(readFileSync(join(copy, 'backend/app/src/main/java/com/modulyard/ModulyardApplication.java'), 'utf8'), /com\.example\.shop/)
  assert.ok(existsSync(join(copy, 'backend/modules/workshop')) && !existsSync(join(copy, 'backend/modules/contacts')))
})

test('every kit names modules that exist, and leaves its roles and shortcuts in the app', () => {
  for (const [key, kit] of Object.entries(kits())) {
    resolveModules(kit.modules, needs())
    const { app, chosen } = createApp({ name: `Kit ${key}`, target: join(temp, `kit-${key}`), kit: key, country: 'GB' })
    assert.ok(kit.modules.every((m) => [...chosen.keys()].includes(m)))
    const server = JSON.parse(readFileSync(join(app, 'backend/app/src/main/resources/kit.json'), 'utf8'))
    assert.deepEqual([server.roles, server.samples], [kit.roles, kit.samples])
    const web = JSON.parse(readFileSync(join(app, 'web/src/app.json'), 'utf8'))
    assert.deepEqual([web.country, web.shortcuts], ['GB', kit.shortcuts])
  }
  assert.throws(() => createApp({ name: 'No kit', target: join(temp, 'nokit'), kit: 'nothing' }), /no kit called/)
})

test('every role of a kit has a shortcut it may open', () => {
  for (const [key, kit] of Object.entries(kits())) for (const role of kit.roles) {
    const scope = (permission) => Object.entries(role.permissions).filter(([p]) => new RegExp(`^${p.replaceAll('.', '[.]').replaceAll('*', '.*')}$`).test(permission)).at(-1)?.[1] ?? 'NONE'
    assert.ok(kit.shortcuts.some((s) => scope(s.permission) !== 'NONE'), `${role.name} of ${key} has no shortcut`)
  }
})

test('fields become a table and a description, and a link adds what it needs', () => {
  const { app } = createApp({ name: 'Fields App', target: join(temp, 'fields'), modules: ['contacts'], package: 'com.example.f' })
  createModule({ name: 'garage', record: 'Repair job', fields: 'customer:link(contacts.contact), state:choice(Open|In work)!, price:money, notes:long' }, app)
  const { file, migration } = createRecord({ module: 'garage', record: 'Spare part', fields: 'job:link(garage.repair_job), bought on:date' }, app)
  assert.match(readFileSync(migration, 'utf8'), /bought_on +date,/)
  assert.match(migration, /V2__spare_part/)
  assert.match(readFileSync(file, 'utf8'), /Field\.link\("jobId", "Job", "garage\.repair_job"\)/)
  const main = join(app, 'backend/modules/garage')
  assert.match(readFileSync(join(main, 'pom.xml'), 'utf8'), /modulyard-contacts/)
  assert.match(readFileSync(join(main, 'src/main/java/com/example/f/garage/internal/GarageModule.java'), 'utf8'), /NEEDS = List\.of\("contacts"\)/)
  assert.throws(() => createRecord({ module: 'garage', record: 'Spare part' }, app), /already a spare part/)
  assert.throws(() => createRecord({ module: 'contacts', record: 'Thing' }, app), /not a module of your own/)
  for (const wrong of ['a:nothing', 'state:choice(One)', 'x:link(sales.order)', 'name', 'a, a', 'a";drop:text']) assert.throws(() => readFields(wrong, ['contacts']), undefined, wrong)
})

test('a server with little memory gets smaller settings', () => {
  const here = fileURLToPath(new URL('..', import.meta.url)), at = join(temp, 'server'), env = join(at, 'deploy', 'server.env')
  mkdirSync(at)
  cpSync(join(here, 'deploy'), join(at, 'deploy'), { recursive: true, filter: (f) => !f.endsWith('server.env') && !f.endsWith('backups') })
  cpSync(join(here, 'modulyard.json'), join(at, 'modulyard.json'))
  const made = (kB) => {
    rmSync(env, { force: true })
    writeFileSync(join(at, 'memory'), `MemTotal:       ${kB} kB\n`)
    const done = spawnSync('bash', ['deploy/server.sh', 'setup', 'app.example.com'], { cwd: at, encoding: 'utf8', env: { ...process.env, MEMINFO: 'memory' } })
    assert.equal(done.status, 0, done.stderr)
    return Object.fromEntries(readFileSync(env, 'utf8').split('\n').filter((l) => /^(BACKEND_MEMORY|HEAP_PERCENT|DB_CONNECTIONS|PDFS_AT_ONCE)=/.test(l)).map((l) => l.split('=')))
  }
  assert.deepEqual(made(2014436), { BACKEND_MEMORY: '900m', HEAP_PERCENT: '45', DB_CONNECTIONS: '6', PDFS_AT_ONCE: '1' })
  assert.deepEqual(made(4014436), { BACKEND_MEMORY: '2g', HEAP_PERCENT: '65', DB_CONNECTIONS: '20', PDFS_AT_ONCE: '2' })
})

test('a field may be called From or Order, which the database keeps for itself', () => {
  const [from, order, user] = readFields('From:moment!, Order:number, User:link(contacts.contact)', ['contacts'])
  assert.deepEqual([from.title, from.column, from.name], ['From', 'from_value', 'fromValue'])
  assert.deepEqual([order.column, user.column], ['order_value', 'user_id'])
  assert.throws(() => readFields('From, From value', []), /listed twice/)
  for (const name of ['from', 'static']) assert.throws(() => createModule({ name }, join(temp, 'one')), /short name of its own/)
})

test('a described module is checked as a plan, and only the generator writes code', () => {
  const app = createApp({ name: 'Park App', target: join(temp, 'park'), modules: ['contacts'] }).app
  const field = (title, kind, more) => ({ title, kind, required: false, choices: [], link: '', ...more })
  const plan = () => ({ name: 'parking', title: 'Car parking', about: 'From the barrier to the payment.', icon: 'car', records: [
    { title: 'Space', plural: 'Spaces', number: '', icon: 'square-parking', steps: [], fields: [field('Size', 'choice', { required: true, choices: ['Normal', 'Large'] })] },
    { title: 'Stay', plural: 'Stays', number: 'STY', icon: 'car', steps: ['Inside', 'Pay: Paid'], fields: [field('Space', 'link', { required: true, link: 'parking.space' }), field('Branch', 'link', { required: true, link: 'organisation.branch' })] },
  ] })
  const before = print(app)
  const refused = (change, why) => { const bad = plan(); change(bad); assert.throws(() => readPlan(JSON.stringify(bad), app), why) }
  refused((p) => { p.name = '../../x' }, /one word/)
  refused((p) => { p.name = 'contacts' }, /already/)
  refused((p) => { p.title = 'Car "); System.exit(1); //' }, /letters, digits/)
  refused((p) => { p.records[0].plural = 'Spaces */ class X {}' }, /letters, digits/)
  refused((p) => { p.records[0].fields[0].choices = ['Normal', "x')); DROP"] }, /letters, digits/)
  refused((p) => { p.records[0].fields[0].kind = 'constructor' }, /not a kind/)
  refused((p) => { p.records[1].steps = ['Inside', 'Pay: Paid"'] }, /not a step/)
  refused((p) => { p.records[1].number = 'sty' }, /capital letters/)
  refused((p) => { p.records.reverse() }, /links to "parking.space"/)
  refused((p) => { p.records[0].fields.push(field('State', 'text')); p.records[0].steps = ['New', 'Done'] }, /made for you/)
  assert.throws(() => readPlan('Sorry, I cannot do that.', app), /not a plan/)
  assert.deepEqual(print(app), before)

  const good = readPlan(`Here it is:\n${JSON.stringify(plan())}\nAnything else?`, app)
  assert.deepEqual(good.notes.length, 1)
  assert.match(showPlan(good), /Steps +Inside > Paid/)
  makePlanned(good, app)
  const at = (path) => readFileSync(join(app, path), 'utf8')
  const java = files(join(app, 'backend/modules/parking')).find((f) => f.endsWith('StayType.java'))
  assert.match(readFileSync(java, 'utf8'), /new NumberSeries\("STY", "Stays"\)[\s\S]*Action\("pay", "Pay"/)
  assert.match(at('backend/app/src/test/java/com/modulyard/ParkingStayStepsTest.java'), /"spaceId", add\(owner, "parking\.space", Map\.of\("name", "First", "size", "NORMAL"\)\)/)
  assert.match(at('web/src/modules/parking/index.ts'), /'parking\.space': 'i-lucide-square-parking'/)
  // What is there now can be linked to, and its numbers are taken.
  assert.match(question('More parking', app), /Taken: STY\.[\s\S]*parking\.stay \(stay\)/i)
})

test('the gallery holds only what works, and its plans and modules go into an app', async () => {
  const root = fileURLToPath(new URL('..', import.meta.url))
  const { plans } = readGallery(join(root, 'gallery'), root)
  const app = createApp({ name: 'Gallery App', target: join(temp, 'gallery-app'), modules: ['contacts'] }).app
  assert.ok(!existsSync(join(app, 'gallery')))
  // Made together, so no two take the same name, number or class.
  for (const plan of plans.filter((p) => p.needs.every((n) => n === 'contacts'))) makePlanned(readPlan(JSON.stringify(plan), app), app)

  const own = createApp({ name: 'Maker', target: join(temp, 'gallery-maker'), modules: ['contacts'] }).app
  createModule({ name: 'workshop', title: 'Workshop', fields: 'Customer:link(contacts.contact)' }, own)
  const packed = packModule({ name: 'workshop', version: '1.0.0', title: 'Workshop', about: 'Repairs from start to finish.', key: join(temp, 'maker-key.pem'), to: temp }, own)
  const source = 'https://github.com/maker/workshop', at = `${source}/releases/download/1.0.0/workshop-1.0.0.modulyard.gz`
  const folder = join(temp, 'gallery')
  for (const kind of ['plans', 'modules']) mkdirSync(join(folder, kind), { recursive: true })
  share({ file: packed.file, by: 'maker', group: 'Services', source, at, to: join(folder, 'modules') }, own)
  writeFileSync(join(temp, 'my-plan.json'), `The plan:\n${JSON.stringify({ ...plans[0], by: undefined, group: undefined })}`)
  share({ file: join(temp, 'my-plan.json'), by: 'somebody', group: 'Office', to: join(folder, 'plans') }, own)
  assert.throws(() => share({ file: join(temp, 'my-plan.json'), by: '<b>x</b>', group: 'Office', to: temp }, own), /"by"/)
  assert.throws(() => share({ file: packed.file, by: 'maker', group: 'Services', to: temp }, own), /--source/)

  const { modules } = readGallery(folder, root), known = Object.keys(needs()), get = async () => readFileSync(packed.file)
  await checkModules(modules, known, get)
  await assert.rejects(checkModules([{ ...modules[0], can: ['Nothing at all'] }], known, get), /"can" does not say/)
  await assert.rejects(checkModules([{ ...modules[0], about: 'Something else entirely.' }], known, get), /"about" does not say/)
  const wrong = (change, why) => {
    const bad = structuredClone(modules[0])
    change(bad)
    writeFileSync(join(folder, 'modules', 'workshop.json'), JSON.stringify(bad))
    assert.throws(() => readGallery(folder, root), why)
  }
  wrong((m) => { m.source = 'javascript:alert(1)' }, /"source"/)
  wrong((m) => { m.file = 'http://example.com/a.gz' }, /"file"/)
  wrong((m) => { m.about = 'Look <script>here</script>' }, /"about"/)
  wrong((m) => { m.name = 'other' }, /name of the module/)

  // The gallery as the site gives it out.
  const site = join(temp, 'gallery-site')
  mkdirSync(join(site, 'plans'), { recursive: true })
  writeFileSync(join(site, 'modules.json'), JSON.stringify({ modules: [], plans: [{ name: 'parking', needs: ['contacts'] }, { name: 'shopping', needs: ['catalogue'] }] }))
  writeFileSync(join(site, 'plans', 'parking.json'), '{"name":"parking"}')
  assert.equal(await planText('parking', site, own), '{"name":"parking"}')
  await assert.rejects(planText('shopping', site, own), /add-module catalogue/)
  await assert.rejects(planText('nothing', site, own), /no plan called nothing/)
  assert.match(await planText(join(temp, 'my-plan.json')), /^The plan/)
})

test('a connector comes with a test of the rules', () => {
  const app = createApp({ name: 'Talks', target: join(temp, 'talks'), modules: [], package: 'com.example.talks' }).app
  createModule({ name: 'messages', record: 'Text line' }, app)
  const { file, test: made, key } = createConnector({ module: 'messages', name: 'Bright SMS', kind: 'sms' }, app)
  assert.equal(key, 'bright-sms')
  assert.match(readFileSync(file, 'utf8'), /class BrightSmsConnector implements Connector[\s\S]*Kind\.SMS/)
  assert.match(readFileSync(made, 'utf8'), /extends ConnectorKit/)
  assert.ok(existsSync(join(dirname(made), 'ConnectorKit.java')))
  assert.throws(() => createConnector({ module: 'messages', name: 'Bright SMS', kind: 'sms' }, app), /already/)
  assert.throws(() => createConnector({ module: 'messages', name: 'Other', kind: 'magic' }, app), /--kind/)
  assert.throws(() => createConnector({ module: 'contacts', name: 'Other', kind: 'sms' }, app), /not a module of your own/)
})

test('nothing is written over, and odd names are refused', () => {
  createApp({ name: 'Full', target: join(temp, 'full') })
  assert.throws(() => createApp({ name: 'Full', target: join(temp, 'full') }), /already has files/)
  for (const name of ['', '9', 'A"b', '$x']) assert.throws(() => createApp({ name, target: join(temp, 'bad') }))
  assert.ok(!existsSync(join(temp, 'bad')))
})

const foundation = join(dirname(fileURLToPath(import.meta.url)), '..')
const edit = (file, from, to) => { const text = readFileSync(file, 'utf8'); assert.ok(text.includes(from), `${file}: ${from}`); writeFileSync(file, text.replace(from, () => to)) }

test('a module can be added and taken out again, and your own changes stay', async () => {
  const app = createApp({ name: 'Growing', target: join(temp, 'growing'), modules: ['contacts'], package: 'com.example.growing', brand: '#0f766e' }).app
  createModule({ name: 'workshop', record: 'Repair job' }, app)
  edit(join(app, 'web/src/app.json'), '"Growing"', '"Growing fast"')
  const before = filesOf(app)

  await assert.rejects(() => addModule('rental', undefined, app), /Say where Modulyard is/)
  const more = await addModule('crm', foundation, app)
  assert.deepEqual(more.added, ['crm'])
  assert.deepEqual([more.what.clash, more.what.kept], [[], []])
  assert.deepEqual(filesOf(app), before, 'looking changes nothing')
  more.go(more.what)
  const pom = readFileSync(join(app, 'backend/pom.xml'), 'utf8')
  assert.match(pom, /modules\/crm/)
  assert.match(pom, /modules\/workshop/)
  assert.match(readFileSync(join(app, 'web/src/app.json'), 'utf8'), /Growing fast/)
  assert.ok(existsSync(join(app, 'web/src/modules/crm/index.ts')))

  assert.throws(() => takeOutModule('contacts', app), /crm/)
  assert.throws(() => takeOutModule('workshop', app), /of your own/)
  writeFileSync(join(app, 'web/src/modules/crm/mine.ts'), 'export {}\n')
  const less = takeOutModule('crm', app, true)
  assert.deepEqual(less.lost, ['web/src/modules/crm/mine.ts'])
  less.go(less.what)
  const drop = 'backend/app/src/main/resources/db/migration/platform/R__without_crm.sql'
  const { [drop]: sql, ...after } = filesOf(app)
  assert.match(sql, /DROP SCHEMA IF EXISTS crm CASCADE/)
  assert.deepEqual(after, before, 'everything is as before')
  assert.ok(!JSON.parse(readFileSync(join(app, 'modulyard.json'), 'utf8')).modules.includes('crm'))

  const again = await addModule('crm', foundation, app)
  again.go(again.what)
  assert.ok(!existsSync(join(app, drop)), 'its data is wanted again')
})

test('an upgrade brings what is new, keeps what is yours, and shows where both changed the same', async () => {
  const next = join(temp, 'next')
  const skip = new Set(['node_modules', 'target', 'dist', 'build', 'backups', 'test-results', '.idea', '.dart_tool', '.gradle', '.env', 'mobile'])
  cpSync(foundation, next, { recursive: true, filter: (path) => !skip.has(basename(path)) })
  const app = createApp({ name: 'Older', target: join(temp, 'older'), modules: ['contacts'], empty: true }, next).app
  createModule({ name: 'workshop', record: 'Repair job' }, app)
  const now = JSON.parse(readFileSync(join(foundation, 'modulyard.json'), 'utf8')).foundation
  const later = now.replace(/\d+$/, (last) => Number(last) + 1)
  edit(join(next, 'modulyard.json'), `"${now}"`, `"${later}"`)
  writeFileSync(join(next, `cli/updates/${now}.mjs`), "export default { notes: ['Old news.'] }")
  writeFileSync(join(next, `cli/updates/${later}.mjs`), "export default { notes: ['Better lists.'], warnings: [{ find: /order: \\d+/, say: 'Say where it stands.' }], update: (text) => text.replaceAll('Workshop', 'Work place') }")
  edit(join(next, 'web/src/core/theme.ts'), "'system' | 'light' | 'dark'", "'system' | 'light' | 'dark' | 'dim'")
  edit(join(next, 'web/src/core/NotFound.vue'), '<template>', '<template><!-- new -->')
  writeFileSync(join(next, 'web/src/core/new.ts'), 'export {}\n')
  rmSync(join(next, 'web/src/core/ui/ScanBox.vue'))
  // Yours: another place of one file, the same place of the other.
  writeFileSync(join(app, 'web/src/core/theme.ts'), `${readFileSync(join(app, 'web/src/core/theme.ts'), 'utf8')}export const mine = 1\n`)
  edit(join(app, 'web/src/core/NotFound.vue'), '<template>', '<template><!-- mine -->')

  const change = await upgradeApp(next, app)
  assert.deepEqual([change.was, change.foundation], [now, later])
  assert.equal(JSON.parse(readFileSync(join(app, 'modulyard.json'), 'utf8')).samples, false)
  assert.match(readFileSync(join(app, 'docs/RUN.md'), 'utf8'), /Create an account/)
  assert.deepEqual(change.what.add.filter((f) => !f.startsWith('cli/')), ['web/src/core/new.ts'])
  assert.deepEqual(change.what.merge, ['web/src/core/theme.ts'])
  assert.deepEqual(change.what.clash, ['web/src/core/NotFound.vue'])
  assert.deepEqual(change.what.remove, ['web/src/core/ui/ScanBox.vue'])
  assert.deepEqual(change.notes, [`${later}: Better lists.`])
  assert.match(change.places.join(), /^web\/src\/modules\/workshop\/index\.ts:\d+ {2}Say where it stands\.$/)
  assert.ok(change.what.own.includes('web/src/modules/workshop/index.ts'))
  change.go(change.what)
  assert.match(readFileSync(join(app, 'web/src/modules/workshop/index.ts'), 'utf8'), /Work place/)
  assert.match(readFileSync(join(app, 'web/src/core/theme.ts'), 'utf8'), /'dim'[\s\S]*mine = 1/)
  assert.match(readFileSync(join(app, 'web/src/core/NotFound.vue'), 'utf8'), /<<<<<<< yours[\s\S]*>>>>>>> new/)
  const nothing = (await upgradeApp(next, app)).what
  assert.deepEqual(nothing.write, {})

  const step = readdirSync(join(next, 'backend/modules/contacts/src/main/resources/db/migration/contacts')).find((f) => f.startsWith('V1_'))
  const file = join(next, 'backend/modules/contacts/src/main/resources/db/migration/contacts', step)
  writeFileSync(file, `${readFileSync(file, 'utf8')}-- changed\n`)
  await assert.rejects(() => upgradeApp(next, app), /already ran/)
})

test('a module can be given to another app, signed, and brought up to date', async () => {
  const maker = createApp({ name: 'Maker', target: join(temp, 'maker'), modules: ['contacts'], package: 'com.maker' }).app
  createModule({ name: 'workshop', record: 'Repair job', fields: 'customer:link(contacts.contact)' }, maker)
  const key = join(temp, 'keys', 'maker.pem'), to = join(temp, 'packages')
  assert.throws(() => packModule({ name: 'workshop', version: '1.0.0', key: join(maker, 'key.pem'), to }, maker), /outside the app/)
  const one = packModule({ name: 'workshop', version: '1.0.0', about: 'Repairs.', key, to }, maker)
  assert.deepEqual(one.manifest.needs, ['contacts'])

  const app = createApp({ name: 'Taker', target: join(temp, 'taker'), modules: ['contacts'], package: 'org.taker.app' }).app
  const before = filesOf(app)
  const first = readFileSync(one.file)
  const change = installModule(first, app)
  assert.deepEqual(change.abilities, [])
  assert.deepEqual(filesOf(app), before)
  change.go(change.what)
  const type = readFileSync(join(app, 'backend/modules/workshop/src/main/java/org/taker/app/workshop/internal/RepairJobType.java'), 'utf8')
  assert.match(type, /^package org\.taker\.app\.workshop\.internal;/)
  assert.ok(!Object.entries(filesOf(app)).some(([f, t]) => !f.startsWith('cli/') && (t.includes('com.maker') || t.includes('{{package}}'))))
  assert.match(readFileSync(join(app, 'backend/pom.xml'), 'utf8'), /modules\/workshop/)
  assert.throws(() => installModule(first, app), /already has workshop 1\.0\.0/)

  // The taker changed one file, and the maker another one.
  const page = 'web/src/modules/workshop/index.ts'
  writeFileSync(join(app, page), `${readFileSync(join(app, page), 'utf8')}// mine\n`)
  const java = 'backend/modules/workshop/src/main/java/com/maker/workshop/internal/RepairJobType.java'
  writeFileSync(join(maker, java), readFileSync(join(maker, java), 'utf8').replace('"Repair job"', '"Repair"'))
  writeFileSync(join(maker, 'backend/modules/workshop/src/main/java/com/maker/workshop/internal/Hook.java'), 'package com.maker.workshop.internal;\n// "/api/open/repairs" java.net.http.HttpClient UPDATE contacts.contact SET\n')
  const two = packModule({ name: 'workshop', version: '1.1.0', key, to }, maker)
  const update = installModule(readFileSync(two.file), app)
  assert.equal(update.was, '1.0.0')
  assert.equal(update.abilities.length, 4, update.abilities.join())
  update.go(update.what)
  assert.match(readFileSync(join(app, page), 'utf8'), /mine/)
  assert.match(readFileSync(join(app, 'backend/modules/workshop/src/main/java/org/taker/app/workshop/internal/RepairJobType.java'), 'utf8'), /"Repair"/)

  // Somebody else's key, and changed bytes.
  const other = packModule({ name: 'workshop', version: '2.0.0', key: join(temp, 'keys', 'other.pem'), to: join(temp, 'other') }, maker)
  assert.throws(() => installModule(readFileSync(other.file), app), /somebody else/)
  assert.throws(() => installModule(first.subarray(0, first.length - 40), app), /not a module package/)

  assert.equal(makeDirectory(to)[0].version, '1.1.0')
  assert.equal((await directory(to, app))[0].fits, 'installed')
  const less = takeOutModule('workshop', app)
  less.go(less.what)
  assert.deepEqual(filesOf(app), before)
  assert.equal((await directory(to, app))[0].fits, 'fits')
})

/** Where the headings of a page can be linked to, the way GitHub names them. */
const anchors = (text) => [...text.matchAll(/^#+ (.*)$/gm)].map(([, h]) => h.replace(/[*`]/g, '').trim().toLowerCase().replace(/[^\p{L}\p{N}_ -]/gu, '').replaceAll(' ', '-'))

test('every guide comes along, about the modules in the app, and no link leads nowhere', () => {
  for (const [folder, answers] of Object.entries({ everything: {}, shop: { kit: 'online-shop' }, small: { modules: [] } })) {
    const { app, chosen, port } = createApp({ name: `Guides ${folder}`, target: join(temp, `guides-${folder}`), ...answers })
    const pages = files(app).filter((f) => f.endsWith('.md') && !/[\\/](ios|android)[\\/]/.test(f))
    const wrong = []
    for (const page of pages) {
      const text = readFileSync(page, 'utf8')
      assert.doesNotMatch(text, /^- \[[ x]\]|\*\*Needs:/m, page)
      for (const [, link] of text.replace(/```[\s\S]*?```/g, '').matchAll(/\]\(([^)\s]+)\)/g)) {
        if (/^(https?|mailto):/.test(link)) continue
        const [path, anchor] = link.split('#')
        const to = path ? join(dirname(page), path) : page
        if (!existsSync(to) || (anchor && !anchors(readFileSync(to, 'utf8')).includes(anchor))) wrong.push(`${page.slice(app.length)}: ${link}`)
      }
    }
    assert.deepEqual(wrong, [])
    const there = readdirSync(join(app, 'docs', 'modules'))
    assert.equal(there.includes('crm.md'), chosen.has('crm'))
    for (const page of ['platform.md', 'connections.md', 'developer-kit.md']) assert.ok(there.includes(page))
    const guides = (from) => ['using', 'guide'].map((f) => readdirSync(join(from, 'docs', f)).filter((n) => n.endsWith('.md')))
    assert.deepEqual(guides(app), guides(foundation))
    const readme = readFileSync(join(app, 'README.md'), 'utf8')
    for (const name of guides(app).flat()) assert.ok(readme.includes(`/${name})`), `the README names ${name}`)
    for (const module of chosen.keys()) assert.match(readme, new RegExp(`^\\| \`${module}\` \\| .*docs/modules/`, 'm'))
    assert.match(readFileSync(join(app, 'docs', 'RUN.md'), 'utf8'), new RegExp(`localhost:${port}`))
  }
  assert.equal(Object.keys(modulePages(foundation, Object.keys(needs()))).length, readdirSync(join(foundation, 'docs', 'modules')).length, 'every feature list has its page')
})

test('a README follows the modules, and keeps what you wrote', async () => {
  const app = createApp({ name: 'Readme', target: join(temp, 'readme'), modules: ['contacts'] }).app
  const file = join(app, 'README.md')
  writeFileSync(file, `${readFileSync(file, 'utf8')}\nOur own words.\n`)
  const more = await addModule('crm', foundation, app)
  more.go(more.what)
  assert.match(readFileSync(file, 'utf8'), /^\| `crm` \| added later \| \[CRM\]\(docs\/modules\/crm\.md\) \|$/m)
  const less = takeOutModule('crm', app)
  less.go(less.what)
  assert.doesNotMatch(readFileSync(file, 'utf8'), /`crm`/)
  assert.match(readFileSync(file, 'utf8'), /Our own words\./)
  assert.ok(!existsSync(join(app, 'docs/modules/crm.md')))
})

test('an app made empty says so in its guides', () => {
  const made = (name, answers) => createApp({ name, target: join(temp, name.toLowerCase()), modules: ['contacts'], ...answers }).app
  const [empty, full] = [made('Bare', { empty: true }), made('Filled', {})]
  const text = (app, file) => readFileSync(join(app, file), 'utf8')
  for (const file of ['README.md', 'docs/RUN.md']) {
    assert.match(text(empty, file), /Create an account/)
    assert.doesNotMatch(text(empty, file), /owner@modulyard|#start-with-your-own-company|LINK/)
    assert.match(text(full, file), /owner@modulyard/)
  }
  assert.equal(JSON.parse(text(empty, 'modulyard.json')).samples, false)
  assert.ok(!('samples' in JSON.parse(text(full, 'modulyard.json'))))
})

test('without a commit the newest release is taken, never unfinished work', async () => {
  const answers = (location) => async () => ({ headers: new Headers(location ? { location } : {}) })
  assert.equal(await newestRelease(answers('https://github.com/MasterBen00/modulyard/releases/tag/0.3.0')), '0.3.0')
  await assert.rejects(newestRelease(answers('https://github.com/MasterBen00/modulyard/releases')), /which version/)
  await assert.rejects(newestRelease(async () => { throw new TypeError('fetch failed') }, 1), /internet connection/)
})

test('a download from GitHub is unpacked, remembers its commit, and stays in its folder', () => {
  const commit = 'a'.repeat(40)
  const entry = (name, kind, text, mode = '0000644') => {
    const head = Buffer.alloc(512)
    head.write(name.slice(0, 100)); head.write(mode, 100); head.write(Buffer.byteLength(text).toString(8).padStart(11, '0'), 124); head.write(kind, 156)
    return Buffer.concat([head, Buffer.from(text), Buffer.alloc((512 - (Buffer.byteLength(text) % 512)) % 512)])
  }
  const long = `top/${'deep/'.repeat(30)}file.txt`
  const pack = (...parts) => gzipSync(Buffer.concat([...parts, Buffer.alloc(1024)]))
  const to = join(temp, 'download')
  assert.equal(unpackDownload(pack(entry('pax_global_header', 'g', `52 comment=${commit}\n`), entry('top/', '5', ''), entry('top/a.txt', '0', 'one'), entry('top/site/b.txt', '0', 'no'), entry('x', 'x', `${long.length + 10} path=${long}\n`), entry('short', '0', 'two')), to), commit)
  assert.deepEqual(files(to).map((f) => f.slice(to.length + 1).replaceAll('\\', '/')).sort(), ['.commit', 'a.txt', `${'deep/'.repeat(30)}file.txt`])
  assert.throws(() => unpackDownload(pack(entry('top/../../out.txt', '0', 'bad')), join(temp, 'outside')), /outside/)
})

test('a slow line may take its time, silence stops it, and a broken one goes on where it was', async () => {
  const wait = (ms) => new Promise((done) => setTimeout(done, ms))
  const text = 'piece '.repeat(6)
  let asked = []
  const server = createServer(async (request, answer) => {
    const from = Number(/bytes=(\d+)-/.exec(request.headers.range ?? '')?.[1] ?? 0)
    asked.push(from)
    if (request.url === '/missing') return answer.writeHead(404).end('no')
    if (request.url === '/never') return
    // Each time only two pieces come.
    if (request.url === '/breaks' || request.url === '/changes') {
      const all = request.url === '/changes' && asked.length === 2 ? 99 : text.length
      answer.writeHead(from ? 206 : 200, { 'content-length': text.length - from, ...(from ? { 'content-range': `bytes ${from}-${text.length - 1}/${all}` } : {}) })
      const end = Math.min(text.length, request.url === '/changes' && asked.length > 2 ? 99 : from + 12)
      return answer.write(text.slice(from, end), () => (end === text.length ? answer.end() : setTimeout(() => answer.destroy(), 50)))
    }
    answer.writeHead(200, { 'content-length': text.length })
    for (let i = 0; i < 6; i++) { answer.write('piece '); await wait(150); if (i === 1 && (request.url === '/silent' || (request.url === '/restarts' && asked.length === 1))) return request.url === '/silent' ? undefined : answer.destroy() }
    answer.end()
  })
  await new Promise((done) => server.listen(0, '127.0.0.1', done))
  const get = async (path, more) => { asked = []; return getFile(`http://127.0.0.1:${server.address().port}/${path}`, { quiet: 500, pause: 5, tries: 2, ...more }) }
  try {
    const sizes = []
    // Takes 0.9 seconds in all, which is longer than the 0.5 that may pass without anything.
    assert.equal((await get('slow', { told: (n) => sizes.push(n) })).bytes.toString(), text)
    assert.equal(sizes.at(-1), 36)
    assert.equal((await get('breaks')).bytes.toString(), text)
    assert.deepEqual(asked, [0, 12, 24])
    assert.equal((await get('restarts')).bytes.toString(), text, 'a server that cannot go on sends all of it again')
    assert.equal((await get('changes', { tries: 3 })).bytes.toString(), text, 'never two halves of different files')
    for (const path of ['silent', 'never']) { await assert.rejects(get(path), path); assert.equal(asked.length, 2) }
    const missing = await get('missing')
    assert.deepEqual([missing.answer.status, missing.bytes], [404, undefined])
  } finally { server.closeAllConnections(); server.close() }
})

test('a release comes as its small file, and older ones and commits whole from GitHub', async () => {
  const good = gzipSync(Buffer.alloc(1024))
  let asked = []
  const github = (small) => async (address) => {
    asked.push(`${address}`.replace(/^https:\/\/[^/]+\/MasterBen00\/modulyard\//, ''))
    if (address.endsWith('/latest')) return { headers: new Headers({ location: 'https://github.com/MasterBen00/modulyard/releases/tag/0.5.0' }) }
    return address.includes('/releases/') && !small ? new Response('no', { status: 404 }) : new Response(good)
  }
  const to = join(temp, 'releases')
  await download(to, undefined, { ask: github(true) })
  assert.deepEqual(asked.splice(0), ['releases/latest', 'releases/download/0.5.0/modulyard.tar.gz'])
  await download(to, undefined, { ask: github(false) })
  assert.deepEqual(asked.splice(0), ['releases/latest', 'releases/download/0.5.0/modulyard.tar.gz', 'tar.gz/refs/tags/0.5.0'])
  await download(to, 'abc', { ask: github(true) })
  assert.deepEqual(asked, ['tar.gz/abc'])
  await assert.rejects(download(to, 'abc', { pause: 1, ask: async () => { throw new TypeError('terminated') } }), /internet connection/)
})

test('a line that is gone for a while is waited for, longer each time', async () => {
  const good = gzipSync(Buffer.alloc(1024)), waited = []
  const gone = (times) => { let asked = 0; return async (address) => {
    if (++asked <= times) throw new TypeError('fetch failed')
    return address.endsWith('/latest') ? { headers: new Headers({ location: 'https://github.com/MasterBen00/modulyard/releases/tag/0.5.0' }) } : new Response(good)
  } }
  const options = { pause: 1, waits: (wait) => waited.push(wait) }
  await download(join(temp, 'gone'), 'abc', { ...options, ask: gone(6) })
  assert.deepEqual(waited.splice(0), [1, 2, 4, 8, 16, 30])
  await assert.rejects(download(join(temp, 'gone'), 'abc', { ...options, ask: gone(7) }), /internet connection/)
  await download(join(temp, 'gone'), undefined, { ...options, ask: gone(2) })
  await assert.rejects(download(join(temp, 'gone'), undefined, { ...options, ask: gone(3) }), /internet connection/)
})

test('only images that are not here yet are fetched, and what an app is built on only before the first time', () => {
  const services = { db: { image: 'postgres:18' }, copy: { image: 'postgres:18' }, mail: { image: 'mail:1' }, backend: { build: { context: 'b' } }, web: { build: { context: 'w', dockerfile: 'Other' }, image: 'mine/web' } }
  const files = { 'b/Dockerfile': '# FROM a comment\nFROM --platform=$BUILDPLATFORM jdk:25 AS build\nRUN x\nFROM jre:25\nCOPY --from=build a b\n', 'w/Other': 'FROM node:24 AS build\nfrom build as next\nFROM $BASE\nFROM nginx' }
  const missing = (...here) => missingImages(services, (folder, file) => files[`${folder}/${file}`], (image) => here.includes(image), 'shop')
  assert.deepEqual(missing(), ['postgres:18', 'mail:1', 'jdk:25', 'jre:25', 'node:24', 'nginx'])
  assert.deepEqual(missing('mail:1', 'shop-backend', 'nginx'), ['postgres:18', 'node:24'])
  assert.deepEqual(missing('postgres:18', 'mail:1', 'shop-backend', 'mine/web'), [])
})

test('an image that breaks off is fetched again, and the app starts also when it never comes', async () => {
  const asked = []
  const line = (breaks) => async (image) => { asked.push(image); if (image === 'b' && asked.filter((x) => x === 'b').length <= breaks) throw new Error('reset by peer') }
  const quick = { pauses: [1, 1], say: () => {} }
  assert.equal(await getImages(['a', 'b', 'c'], line(2), quick), true)
  assert.deepEqual(asked.splice(0), ['a', 'b', 'b', 'b', 'c'])
  assert.equal(await getImages(['a', 'b', 'c'], line(9), quick), false)
  assert.deepEqual(asked, ['a', 'b', 'b', 'b'])
})

/** The app that updates reads these with its own older generator, so a mistake here stops every update. */
test('what each version says about itself can be read by the update', async () => {
  const folder = new URL('./updates/', import.meta.url)
  for (const file of readdirSync(folder).filter((f) => f.endsWith('.mjs'))) {
    const { notes = [], warnings = [], moved = {}, update } = (await import(new URL(file, folder))).default
    for (const n of notes) assert.equal(typeof n, 'string', file)
    for (const w of warnings) assert.ok(w.find instanceof RegExp && typeof w.say === 'string', `${file}: a warning needs find and say`)
    for (const [from, to] of Object.entries(moved)) assert.match(`${from} ${to}`, /^\w+\.\w+\.\w+ \w+$/, file)
    if (update) assert.equal(update('nothing of ours', 'a.txt'), 'nothing of ours', file)
  }
})
