// The real test of an update: makes an app from an older release, fills it, updates it as a person would, and compares all data.
// node dev.mjs check-update 0.3.0 [a kit's name | all]    Without a kit it takes all modules.
import { spawn, spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const [from, kit = 'all'] = process.argv.slice(2)
if (!/^\d+\.\d+\.\d+$/.test(from ?? '')) throw new Error('Say which release the app starts from, such as: node dev.mjs check-update 0.3.0')

const temp = mkdtempSync(join(tmpdir(), 'modulyard-update-'))
const old = join(temp, 'old'), app = join(temp, 'app')
const run = (cwd, ...args) => new Promise((done, fail) => {
  spawn(args[0], args.slice(1), { cwd, stdio: 'inherit' }).on('error', fail).on('exit', (code) => (code === 0 ? done() : fail(new Error(`${args.join(' ')} stopped with code ${code}`))))
})
function said(cwd, input, ...args) {
  const answer = spawnSync(args[0], args.slice(1), { cwd, input, encoding: 'utf8', maxBuffer: 1 << 28 })
  if (answer.status !== 0) throw new Error(`${args.join(' ').slice(0, 200)}: ${answer.stderr}`)
  return answer.stdout
}
const ask = (sql) => said(app, sql, 'docker', 'compose', 'exec', '-T', 'db', 'psql', '-U', 'postgres', '-d', 'modulyard', '-AtqX', '-v', 'ON_ERROR_STOP=1').split('\n').filter(Boolean).map((l) => JSON.parse(l))

/** For every column of every table the number of rows and a sum over all values, each together with the key of its row. */
function picture() {
  const columns = ask(`SELECT json_build_object('t', format('%I.%I', n.nspname, c.relname), 'c', a.attname, 'number', a.atttypid = 'numeric'::regtype, 'key', coalesce(a.attnum = ANY(i.indkey::int2[]), false))
    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
    LEFT JOIN pg_index i ON i.indrelid = c.oid AND i.indisprimary
    WHERE c.relkind IN ('r', 'p') AND NOT c.relispartition AND n.nspname NOT LIKE 'pg_%' AND n.nspname <> 'information_schema' AND c.relname NOT LIKE 'flyway%' ORDER BY n.nspname, c.relname, a.attnum`)
  const tables = Map.groupBy(columns, (c) => c.t)
  const sql = [...tables].map(([table, list]) => {
    const key = list.filter((c) => c.key).map((c) => `"${c.c}"::text`).join(" || ',' || ") || "''"
    return `SELECT json_build_object('t', '${table}', 'rows', count(*), 'sums', json_build_object(${list.slice(0, 50).map((c) => sum(c, key)).join(', ')}), 'more', json_build_object(${list.slice(50).map((c) => sum(c, key)).join(', ')})) FROM ${table};`
  }).join('\n')
  return new Map(ask(sql).map(({ t, rows, sums, more }) => [t, { rows, sums: { ...sums, ...more } }]))
}
// 5 and 5.00 are the same number.
const sum = ({ c, number }, key) => `'${c}', coalesce(sum(hashtextextended(${key} || ':' || coalesce(${number ? `trim_scale("${c}")` : `"${c}"`}::text, '~'), 0)::numeric), 0)::text`

/** What is gone or different. New tables, and new columns, are fine. */
function differences(before, after, moved) {
  const found = []
  for (const [table, was] of before) {
    const now = after.get(table)
    if (!now) { if (was.rows) found.push(`${table} is gone, with ${was.rows} rows`); continue }
    if (now.rows !== was.rows) { found.push(`${table} had ${was.rows} rows, and now ${now.rows}`); continue }
    for (const [old, value] of Object.entries(was.sums)) {
      const column = moved[`${table}.${old}`] ?? old
      if (!(column in now.sums)) { if (was.rows) found.push(`${table}.${column} is gone`) }
      else if (now.sums[column] !== value) found.push(`${table}.${column} has other values`)
    }
  }
  return found
}

const cookies = {}
let at
async function call(path, body) {
  const answer = await fetch(at + path, { method: body ? 'POST' : 'GET', body: body && JSON.stringify(body), headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': cookies['XSRF-TOKEN'] ?? '', Cookie: Object.entries(cookies).map((c) => c.join('=')).join('; ') } })
  for (const c of answer.headers.getSetCookie()) { const [, key, value] = /^([^=]+)=([^;]*)/.exec(c); cookies[key] = value }
  const text = await answer.text()
  if (!answer.ok) throw new Error(`${path}: ${answer.status} ${text}`)
  return text ? JSON.parse(text) : null
}
async function signIn() {
  for (const key of Object.keys(cookies)) delete cookies[key]
  await call('/api/auth/start')
  await call('/api/auth/sign-in', { email: 'owner@modulyard.test', password: /^MODULYARD_SAMPLE_PASSWORD=(.+)$/m.exec(readFileSync(join(app, '.env'), 'utf8'))[1] })
}
const git = (...args) => said(app, undefined, 'git', '-c', 'user.name=Update check', '-c', 'user.email=check@example.test', '-c', 'core.autocrlf=false', ...args)

let slug
try {
  mkdirSync(old)
  said(root, undefined, 'git', 'archive', '--format=tar', '-o', join(temp, 'old.tar'), from)
  said(temp, undefined, 'tar', '-xf', 'old.tar', '-C', 'old')
  // The farm samples of 0.3.0 load only after seven in the morning.
  const farm = join(old, 'backend/modules/farm/src/main/java/com/modulyard/farm/internal/SampleFarm.java')
  if (from === '0.3.0') writeFileSync(farm, readFileSync(farm, 'utf8').replace('day.atTime(hour, 0)', 'day.atTime(0, 1)'))
  const before = await import(pathToFileURL(join(old, 'cli', 'modulyard.mjs')).href)
  const made = before.createApp({ name: `Update ${kit} ${from}`, target: app, package: 'com.example.repairs', ...(kit === 'all' ? { modules: Object.keys(before.needs()) } : { kit }) }, old)
  slug = made.slug
  at = `http://localhost:${made.port}`
  // What people do in their own app: a module of their own, and a change in ours.
  before.createModule({ name: 'workshop', record: 'Repair job' }, app)
  const place = join(app, 'web', 'src', 'core', 'NotFound.vue')
  writeFileSync(place, `${readFileSync(place, 'utf8')}<!-- ours -->\n`)
  git('init', '-q'); git('add', '-A'); git('commit', '-qm', 'Our app')

  console.log(`\n==== An app from ${from}, with ${kit} ====\n`)
  await run(app, 'node', 'dev.mjs', 'full')
  await signIn()
  await call('/api/records/workshop.repair_job', { name: 'Fix the lamp' })
  await run(app, 'docker', 'compose', '--profile', 'full', 'stop', 'backend')
  const was = picture()

  console.log('\n==== The update ====\n')
  await run(app, 'node', 'cli/modulyard.mjs', 'upgrade', '--from', root, '--apply')
  if (!readFileSync(place, 'utf8').includes('<!-- ours -->')) throw new Error('The update lost a change of the app.')
  const clash = spawnSync('git', ['grep', '-l', '-e', '^<<<<<<< yours', '--', 'backend', 'web/src', 'compose.yaml', 'dev.mjs'], { cwd: app, encoding: 'utf8' }).stdout.trim()
  if (clash) throw new Error(`The update left a clash in ${clash}`)

  // Columns that a version gave another name, such as { 'sales.order.note': 'remark' }.
  const moved = {}
  for (const file of readdirSync(join(root, 'cli', 'updates')).filter((f) => f.endsWith('.mjs'))) if (file.slice(0, -4).localeCompare(from, 'en', { numeric: true }) > 0) Object.assign(moved, (await import(pathToFileURL(join(root, 'cli', 'updates', file)).href)).default.moved)

  // First without any background work, so only the update itself can change data.
  const still = join(temp, 'still.yaml')
  writeFileSync(still, 'services: { backend: { environment: { MODULYARD_JOBS_DELAY: 1h } } }\n')
  await run(app, 'docker', 'compose', '-f', 'compose.yaml', '-f', still, '--profile', 'full', 'up', '--build', '--wait')
  await run(app, 'docker', 'compose', '--profile', 'full', 'stop', 'backend')
  const lost = differences(was, picture(), moved)
  if (lost.length) throw new Error(`The update changed data that was there:\n${lost.map((l) => `  ${l}`).join('\n')}`)
  console.log(`\nAll ${[...was.values()].reduce((n, t) => n + t.rows, 0)} rows in ${was.size} tables are as they were.\n`)

  // Then as every day: every kind of record opens and the work in the background gets done.
  await run(app, 'docker', 'compose', '--profile', 'full', 'up', '--wait')
  await signIn()
  const wrong = []
  for (const { key } of await call('/api/records')) await call(`/api/records/${key}/find`, {}).catch((e) => wrong.push(e.message))
  if ((await call('/api/records/workshop.repair_job/find', {})).rows[0]?.values.name !== 'Fix the lamp') wrong.push('The own module lost its record.')
  await call('/api/records/workshop.repair_job', { name: 'After the update' }).catch((e) => wrong.push(e.message))
  let waiting
  for (let i = 0; i < 90; i++) {
    [waiting] = ask("SELECT json_build_object('n', count(*)) FROM platform.job WHERE status IN ('waiting', 'running') AND run_at <= now() AND error IS NULL")
    if (!waiting.n && i > 70) break
    await new Promise((done) => setTimeout(done, 1000))
  }
  wrong.push(...ask("SELECT json_build_object('kind', kind, 'error', left(error, 300)) FROM platform.job WHERE error IS NOT NULL AND status <> 'done'").map((j) => `Background work ${j.kind}: ${j.error}`))
  if (wrong.length) throw new Error(`After the update:\n${wrong.map((l) => `  ${l}`).join('\n')}`)
  console.log(`\nAn app from ${from} with ${kit} was updated. It kept all data, its own module and its own changes, and works.`)
} finally {
  if (slug && !process.env.KEEP) {
    await run(app, 'node', 'dev.mjs', 'reset', '--yes').catch((e) => console.error(e.message))
    await run(app, 'docker', 'image', 'rm', `${slug}-backend`, `${slug}-web`).catch(() => {})
  }
  if (!process.env.KEEP) rmSync(temp, { recursive: true, force: true, maxRetries: 5, retryDelay: 500 })
}
