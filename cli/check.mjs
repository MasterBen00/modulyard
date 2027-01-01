// The real test of the generator: makes apps with other names, runs their tests, starts them, uses them, and removes them again.
// node dev.mjs check-generator [small | a kit's name]    Without a name it checks them all, one after another.
import { spawn } from 'node:child_process'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { parseArgs } from 'node:util'
import { createApp, createModule, createRecord, createConnector, kits } from './modulyard.mjs'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')

/** What the tutorial tells people to type: its commands, then its files. */
function followTutorial(app) {
  const guide = readFileSync(join(app, 'docs', 'guide', '2-your-own-module.md'), 'utf8').replaceAll('\r\n', '\n')
  const options = (line) => parseArgs({ args: [...line.matchAll(/"([^"]*)"|(\S+)/g)].map((m) => m[1] ?? m[2]), options: { title: { type: 'string' }, record: { type: 'string' }, fields: { type: 'string' } }, allowPositionals: true })
  const module = options(/^node cli\/modulyard\.mjs module (.+)$/m.exec(guide)[1])
  createModule({ name: module.positionals[0], ...module.values }, app)
  const files = [...guide.matchAll(/^In `([^`]+)`:\n\n```\w+\n([\s\S]*?)^```$/gm)]
  if (files.length < 6) throw new Error('The tutorial has fewer files than expected.')
  for (const [, path, text] of files) { mkdirSync(dirname(join(app, path)), { recursive: true }); writeFileSync(join(app, path), text) }
  const record = options(/^node cli\/modulyard\.mjs record (.+)$/m.exec(guide)[1])
  createRecord({ module: record.positionals[0], record: record.positionals[1], ...record.values }, app)
  createConnector({ module: record.positionals[0], name: 'Bright SMS', kind: 'sms' }, app)
}

async function check(name, answers) {
  console.log(`\n==== ${name} ====\n`)
  const app = join(mkdtempSync(join(tmpdir(), 'modulyard-check-')), 'app')
  const run = (...args) => new Promise((done, fail) => {
    spawn(args[0], args.slice(1), { cwd: app, stdio: 'inherit' }).on('error', fail).on('exit', (code) => (code === 0 ? done() : fail(new Error(`${args.join(' ')} stopped with code ${code}`))))
  })
  const dev = (...args) => run('node', 'dev.mjs', ...args)
  const { port, slug } = createApp({ name, target: app, package: 'com.example.repairs', brand: '#aa3300', ...answers })
  followTutorial(app)
  try {
    await dev('types')
    const results = await Promise.allSettled([dev('test'), dev('full')])
    for (const r of results) if (r.status === 'rejected') throw r.reason
    const at = `http://localhost:${port}`
    if (!(await (await fetch(at)).text()).includes(`<title>${name}</title>`)) throw new Error('The started app does not show its own name.')
    // Sign in and use the new module, through the same web server a person would.
    const cookies = {}
    const call = async (path, body) => {
      const answer = await fetch(at + path, { method: body ? 'POST' : 'GET', body: body && JSON.stringify(body), headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': cookies['XSRF-TOKEN'] ?? '', Cookie: Object.entries(cookies).map((c) => c.join('=')).join('; ') } })
      for (const c of answer.headers.getSetCookie()) { const [, key, value] = /^([^=]+)=([^;]*)/.exec(c); cookies[key] = value }
      if (!answer.ok) throw new Error(`${path}: ${answer.status} ${await answer.text()}`)
      const text = await answer.text()
      return text ? JSON.parse(text) : null
    }
    const signIn = async () => {
      await call('/api/auth/start')
      await call('/api/auth/sign-in', { email: 'owner@modulyard.test', password: /^MODULYARD_SAMPLE_PASSWORD=(.+)$/m.exec(readFileSync(join(app, '.env'), 'utf8'))[1] })
    }
    const names = async () => (await call('/api/records/workshop.repair_job/find', {})).rows.map((r) => r.values.name)
    await signIn()
    const roles = (await call('/api/roles')).roles.map((r) => r.name)
    for (const role of kits()[answers.kit]?.roles ?? []) if (!roles.includes(role.name)) throw new Error(`The company has no role called ${role.name}.`)
    const { id } = await call('/api/records/workshop.repair_job', { name: 'Fix the lamp' })
    if (!id) throw new Error('The new module did not save a record.')

    // What was there at the backup comes back, and what came later goes.
    const backup = join(app, 'backups', 'check')
    await dev('backup', backup)
    await call('/api/records/workshop.repair_job', { name: 'Added later' })
    await dev('restore', backup, '--yes')
    await dev('full')
    await signIn()
    const found = await names()
    if (found.length !== 1 || found[0] !== 'Fix the lamp') throw new Error(`After putting the backup back, the jobs are: ${found.join(', ') || 'none'}`)
    // The same for one company only.
    const company = (await call('/api/auth/start')).me.company.name
    const alone = join(app, 'backups', 'company')
    await dev('save-company', company, alone)
    await call('/api/records/workshop.repair_job', { name: 'Added later' })
    await dev('restore-company', alone, '--yes')
    await signIn()
    const again = await names()
    if (again.length !== 1 || again[0] !== 'Fix the lamp') throw new Error(`After putting the company back, the jobs are: ${again.join(', ') || 'none'}`)
    if (answers.grows) {
      // Another module comes in, keeps something, and goes out again. The app works each time, and what was kept is still there.
      const kinds = async () => (await call('/api/records')).map((t) => t.key)
      await run('node', 'cli/modulyard.mjs', 'add-module', answers.grows, '--from', root, '--apply')
      await dev('full')
      await signIn()
      if (!(await kinds()).some((k) => k.startsWith(`${answers.grows}.`))) throw new Error(`${answers.grows} was added, but the app does not know it.`)
      await run('node', 'cli/modulyard.mjs', 'remove-module', answers.grows, '--apply')
      await dev('full')
      await signIn()
      if ((await kinds()).some((k) => k.startsWith(`${answers.grows}.`))) throw new Error(`${answers.grows} was taken out, but is still there.`)
      if ((await names())[0] !== 'Fix the lamp') throw new Error('The app lost its own records.')
    }
    console.log(`\n${name}: its tests pass, it starts, its own module works, and a backup can be put back.`)
  } finally {
    await dev('reset', '--yes').catch((e) => console.error(e.message))
    await run('docker', 'image', 'rm', `${slug}-backend`, `${slug}-web`).catch(() => {})
    rmSync(join(app, '..'), { recursive: true, force: true, maxRetries: 5, retryDelay: 500 })
  }
}

const all = { small: { modules: ['contacts'], grows: 'crm' }, ...Object.fromEntries(Object.keys(kits()).map((kit) => [kit, { kit, country: 'GB' }])) }
const wanted = process.argv[2]
if (wanted && !all[wanted]) throw new Error(`Choose from: ${Object.keys(all).join(', ')}`)
for (const [key, answers] of Object.entries(all)) if (!wanted || wanted === key) await check(`Check ${key[0].toUpperCase()}${key.slice(1)}`, answers)
