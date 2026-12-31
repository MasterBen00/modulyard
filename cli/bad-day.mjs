// The test of a bad day: makes an app, sells without a pause, and meanwhile stops the database, the server, the file store and the mail, fills the disk,
// cuts the power, and puts a backup back. Afterwards everything that was promised to somebody has to be there once, and the books and the stock have to agree.
// node cli/bad-day.mjs    KEEP=1 leaves the app for a look at it, and APP=<its folder> uses it again.
import { spawn, spawnSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { createApp } from './modulyard.mjs'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const app = process.env.APP ?? join(mkdtempSync(join(tmpdir(), 'modulyard-bad-day-')), 'app'), temp = dirname(app)
const sleep = (ms) => new Promise((done) => setTimeout(done, ms))
/** Says nothing, unless it goes wrong. */
const run = (...args) => new Promise((done, fail) => {
  let last = ''
  const it = spawn(args[0], args.slice(1), { cwd: app, stdio: ['ignore', 'pipe', 'pipe'] })
  for (const out of [it.stdout, it.stderr]) out.on('data', (d) => { last = (last + d).slice(-3000) })
  it.on('error', fail).on('close', (code) => (code === 0 ? done() : fail(new Error(`${args.join(' ')} stopped with code ${code}\n${last}`))))
})
const compose = (...args) => run('docker', 'compose', '--profile', 'full', ...args)
function said(input, ...args) {
  const answer = spawnSync(args[0], args.slice(1), { cwd: app, input, encoding: 'utf8', maxBuffer: 1 << 26 })
  if (answer.status !== 0) throw new Error(`${args.join(' ').slice(0, 200)}: ${answer.stderr}`)
  return answer.stdout
}
const ask = (sql) => said(sql, 'docker', 'compose', 'exec', '-T', 'db', 'psql', '-U', 'postgres', '-d', 'modulyard', '-AtqX', '-v', 'ON_ERROR_STOP=1').split('\n').filter(Boolean)

const cookies = {}
let at
/** The answer, or status 0 when nobody answered. */
async function call(method, path, body, wait = 20_000) {
  try {
    const answer = await fetch(at + path, { method, signal: AbortSignal.timeout(wait), body: body && JSON.stringify(body), headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': cookies['XSRF-TOKEN'] ?? '', Cookie: Object.entries(cookies).map((c) => c.join('=')).join('; ') } })
    for (const c of answer.headers.getSetCookie()) { const [, key, value] = /^([^=]+)=([^;]*)/.exec(c); cookies[key] = value }
    const text = await answer.text()
    let json = null
    try { json = text ? JSON.parse(text) : null } catch { /* A page of the web server, not of the app. */ }
    return { status: answer.status, body: json, text }
  } catch (e) {
    return { status: 0, body: null, text: String(e.message) }
  }
}
async function ok(method, path, body) {
  const a = await call(method, path, body)
  if (a.status !== 200) throw new Error(`${method} ${path}: ${a.status} ${a.text.slice(0, 300)}`)
  return a.body
}
const add = async (type, values) => (await ok('POST', `/api/records/${type}`, values)).id

// ---- people at work

const promised = new Map(), invoices = new Set(), refused = new Map()
let open = true, selling = true, desk, done = 0
const nextSale = () => ({ key: randomUUID(), shiftId: desk.shift, sequence: ++desk.sequence, cashierId: desk.cashier, taxIncluded: true, offline: true, soldAt: new Date().toISOString(), total: 20,
  lines: [{ itemId: desk.item, quantity: 2, price: 10, listPrice: 10 }], payments: [{ methodId: desk.cash, amount: 20 }] })
const note = (what, a) => { const key = `${what}: ${a.status} ${a.body?.message ?? a.body?.detail ?? a.text.slice(0, 80)}`; refused.set(key, (refused.get(key) ?? 0) + 1) }
/** As the till does it: the same sale again until it is saved. */
async function till() {
  while (open) {
    if (!selling) { await sleep(100); continue }
    const sale = nextSale()
    for (;;) {
      const a = await call('POST', '/api/pos/sales', sale)
      if (a.status === 200) { promised.set(sale.key, a.body.number); done++; break }
      note('sale', a)
      if (!open) return
      await sleep(500)
    }
  }
}
/** As a person does it: an invoice is only there once the page said so. */
async function office() {
  while (open) {
    if (!selling) { await sleep(100); continue }
    const a = await call('POST', '/api/records/accounting.invoice', { contactId: desk.customer, date: desk.today, dueOn: desk.today, lines: [{ description: 'Work', quantity: 1, price: 50, accountId: desk.income }] })
    if (a.status !== 200) { note('invoice', a); await sleep(500); continue }
    const b = await call('POST', `/api/records/accounting.invoice/${a.body.id}/actions/post`, {})
    if (b.status === 200) { invoices.add(a.body.id); done++ } else { note('posting', b); await sleep(500) }
  }
}

// ---- what has to be true afterwards

const wrong = []
const must = (what, found, wanted = '0') => { if (String(found) !== String(wanted)) wrong.push(`${what}: ${found}, not ${wanted}`) }
async function check(when, { sales = promised, posted = invoices } = {}) {
  selling = false
  // Whatever was on its way when it happened.
  await sleep(3000)
  // What was left undone at a till is done two minutes later. This does not wait so long.
  ask("UPDATE platform.job SET run_at = now() WHERE kind = 'long.pos-goods' AND status = 'waiting'")
  for (let i = 0; i < 120 && Number(ask("SELECT count(*) FROM platform.job WHERE status IN ('waiting', 'running') AND run_at <= now() AND error IS NULL")[0]); i++) await sleep(1000)
  const before = wrong.length, keys = new Set(ask('SELECT client_key FROM pos.sale'))
  must(`${when}, sales that were promised and are gone`, [...sales.keys()].filter((k) => !keys.has(k)).length)
  const there = new Set(ask("SELECT id FROM accounting.invoice WHERE state <> 'DRAFT'"))
  must(`${when}, posted invoices that are gone`, [...posted].filter((k) => !there.has(k)).length)
  must(`${when}, entries that do not balance`, ask("SELECT count(*) FROM (SELECT parent_id FROM accounting.entry_line GROUP BY parent_id HAVING sum(coalesce(debit, 0)) <> sum(coalesce(credit, 0))) x")[0])
  must(`${when}, sales without an entry in the books`, ask("SELECT count(*) FROM pos.sale s WHERE NOT EXISTS (SELECT 1 FROM accounting.entry e WHERE e.source_id = s.id AND e.state = 'POSTED')")[0])
  must(`${when}, posted invoices without an entry`, ask("SELECT count(*) FROM accounting.invoice i WHERE i.state <> 'DRAFT' AND NOT EXISTS (SELECT 1 FROM accounting.entry e WHERE e.id = i.entry_id AND e.state = 'POSTED')")[0])
  must(`${when}, items whose stock is not the sum of their moves`, ask("SELECT count(*) FROM (SELECT item_id, sum(quantity) AS n FROM inventory.stock GROUP BY 1) s JOIN (SELECT item_id, sum(quantity) FILTER (WHERE to_id IS NOT NULL) - coalesce(sum(quantity) FILTER (WHERE from_id IS NOT NULL), 0) AS n FROM inventory.move GROUP BY 1) m USING (item_id) WHERE s.n <> m.n")[0])
  must(`${when}, sold goods that were not taken from the stock`, ask(`SELECT count(*) FROM pos.sale_line WHERE NOT moved AND item_id = '${desk.item}'`)[0])
  must(`${when}, background work that hangs`, ask("SELECT count(*) FROM platform.job WHERE status = 'running' AND run_at < now() - interval '1 minute'")[0])
  console.log(`${wrong.length === before ? 'Good' : 'WRONG'}: ${when}. ${sales.size} sales and ${posted.size} invoices.`)
  for (const [what, n] of refused) console.log(`    ${n} x ${what}`)
  for (const w of wrong.slice(before)) console.log(`    ${w}`)
  refused.clear()
  selling = true
}
/** Until somebody can sell again, without anybody helping the app. */
async function again(what, most = 90) {
  const start = Date.now(), had = done
  while (done <= had + 3) { if (Date.now() - start > most * 1000) throw new Error(`${what}: nobody could sell again after ${most} seconds.`); await sleep(200) }
  console.log(`  Selling again ${Math.round((Date.now() - start) / 1000)} s after: ${what}`)
}

let slug
const backup = join(temp, `backup-${Date.now()}`)
try {
  const made = process.env.APP ? JSON.parse(readFileSync(join(app, 'modulyard.json'), 'utf8')) : createApp({ name: 'Bad day', target: app, package: 'com.example.badday', kit: 'wholesale', modules: ['pos'] }, root)
  slug = made.slug
  at = `http://localhost:${made.port ?? /^WEB_PORT=(\d+)/m.exec(readFileSync(join(app, '.env'), 'utf8'))[1]}`
  // The disk of the database is a small one, so that it can be full. A second container holds it while the database is down.
  writeFileSync(join(app, 'compose.override.yaml'), `services:
  keeper:
    image: postgres:18.7
    entrypoint: ["sleep", "infinity"]
    volumes: ["db-data:/disk"]
volumes:
  db-data:
    driver: local
    driver_opts: { type: tmpfs, device: tmpfs, o: "size=1200m" }
`)
  console.log('The app starts.')
  await run('node', 'dev.mjs', 'full')
  await ok('GET', '/api/auth/start').catch(() => {})
  await ok('POST', '/api/auth/sign-in', { email: 'owner@modulyard.test', password: /^MODULYARD_SAMPLE_PASSWORD=(.+)$/m.exec(readFileSync(join(app, '.env'), 'utf8'))[1] })
  const start = await ok('GET', '/api/pos/start'), cashier = await add('pos.cashier', { name: 'Kim' })
  await ok('PUT', `/api/pos/cashiers/${cashier}/pin`, { pin: '1973' })
  const find = async (type, filters) => (await ok('POST', `/api/records/${type}/find`, { filters, size: 1 })).rows[0]
  const unit = (await find('catalogue.unit', [])).id
  const item = await add('catalogue.item', { name: 'Bad day lamp', kind: 'GOODS', state: 'ACTIVE', salesPrice: 10, unitId: unit })
  // Every shop gets enough of it.
  for (const store of (await ok('POST', '/api/records/inventory.warehouse/find', { size: 50 })).rows) {
    const receipt = await add('inventory.receipt', { contactId: (await find('contacts.contact', [{ field: 'supplier', operator: 'is', value: true }])).id, warehouseId: store.id, date: new Date().toISOString().slice(0, 10), lines: [{ itemId: item, quantity: 100000, unitCost: 4 }] })
    await ok('POST', `/api/records/inventory.receipt/${receipt}/actions/receive`, {})
  }
  desk = { cashier, item, sequence: 0, cash: start.methods.find((m) => m.kind === 'CASH').id, today: new Date().toISOString().slice(0, 10), customer: (await find('contacts.contact', [{ field: 'customer', operator: 'is', value: true }])).id,
    income: (await find('accounting.account', [{ field: 'kind', operator: 'is', value: 'INCOME' }])).id }
  if (process.env.APP) ask("UPDATE pos.shift SET state = 'CLOSED', closed_at = now() WHERE state = 'OPEN'")
  desk.shift = (await ok('POST', '/api/pos/shifts', { tillId: start.tills[0].id, device: `device-${randomUUID()}`, cashierId: cashier, pin: '1973', opening: 100 })).id

  const work = [till(), till(), till(), office(), office()]
  await sleep(4000)
  await check('an ordinary minute')

  await sleep(2000)
  await compose('kill', '-s', 'KILL', 'db')
  await sleep(4000)
  await compose('start', 'db')
  await again('the database stopped at once')
  await check('after the database stopped')

  await sleep(2000)
  await compose('kill', '-s', 'KILL', 'backend')
  await sleep(1000)
  await compose('start', 'backend')
  await again('the server stopped at once', 180)
  await check('after the server stopped')

  await compose('stop', '-t', '1', 'files', 'mail', 'pdf')
  await again('the files, the mail and the PDF maker are away')
  await compose('start', 'files', 'mail', 'pdf')
  await check('after the files, the mail and the PDF maker were away')

  await compose('exec', '-T', 'keeper', 'bash', '-c', 'dd if=/dev/zero of=/disk/ballast bs=1M 2>/dev/null; true')
  await sleep(15_000)
  const full = done
  if (![...refused.keys()].some((said) => said.includes('503 The disk'))) wrong.push(`With a full disk the app says: ${[...refused.keys()].join(', ')}`)
  await sleep(5000)
  console.log(`  With a full disk ${done - full} more were saved in 5 seconds.`)
  await compose('exec', '-T', 'keeper', 'rm', '/disk/ballast')
  // The database may have stopped itself. On a server it is started again by itself.
  await compose('start', 'db')
  await again('there is room on the disk again')
  await check('after the disk was full')

  const saved = new Map(promised), savedInvoices = new Set(invoices)
  await run('node', 'dev.mjs', 'backup', backup)
  await sleep(3000)
  // Everything but the one that holds the small disk.
  await compose('kill', '-s', 'KILL', 'web', 'backend', 'db', 'files', 'mail', 'pdf')
  await sleep(1000)
  await run('node', 'dev.mjs', 'full')
  await again('the power was cut')
  await check('after the power was cut')

  open = false
  await Promise.all(work)
  await run('node', 'dev.mjs', 'restore', backup, '--yes')
  await run('node', 'dev.mjs', 'full')
  await check('from the backup that was made while people sold', { sales: saved, posted: savedInvoices })
  promised.clear(); invoices.clear(); open = true
  // The till knows its later sales itself and goes on counting. Everybody else goes on as they are.
  const more = [till(), office()]
  await again('the backup is back')
  await check('a new sale after the backup is back')
  open = false
  await Promise.all(more)
  if (wrong.length) throw new Error(`A bad day did harm:\n${wrong.map((w) => `  ${w}`).join('\n')}`)
  console.log('\nThe bad day did no harm.')
} finally {
  open = false
  if (slug && !process.env.KEEP) {
    await compose('kill').catch(() => {})
    await run('docker', 'compose', '--profile', 'full', 'down', '-v').catch((e) => console.error(e.message))
    await run('docker', 'image', 'rm', `${slug}-backend`, `${slug}-web`).catch(() => {})
  }
  if (!process.env.KEEP) rmSync(temp, { recursive: true, force: true, maxRetries: 5, retryDelay: 500 })
  else console.log(`The app is in ${app}`)
}
