#!/usr/bin/env node
// Local development commands. Run `node dev.mjs` to see them.
import { companyTools } from './company.mjs'
import { getImages, missingImages } from './cli/images.mjs'
import { spawn, spawnSync } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { copyFileSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { homedir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = dirname(fileURLToPath(import.meta.url))
const backendDir = join(root, 'backend')
const webDir = join(root, 'web')
const app = JSON.parse(readFileSync(join(root, 'modulyard.json'), 'utf8'))
const windows = process.platform === 'win32'
const mvnw = windows ? '.\\mvnw.cmd' : './mvnw'

const commands = {
  full: [`Build and start everything in Docker${app.samples === false ? '' : ', with sample data'}`, full],
  up: ['Start only the database, files, mail and PDF services', up],
  backend: ['Run the backend on this computer (needs `up`)', backend],
  web: ['Run the web app with live reload (needs `backend`)', web],
  phone: ['Run the phone app on a connected phone or emulator (needs Flutter, and `full` or `backend` and `web`)', phone],
  'phone-key': ['Make the key that signs your Android app, once. With --github, GitHub gets it too, to build releases', phoneKey],
  'phone-build': ['Build the Android app as a file people can install (needs Flutter and `phone-key`)', phoneBuild],
  'sample-data': ['Add the sample companies (needs `up`)', sampleData],
  test: ['Run backend, web and generator tests', test],
  e2e: ['Run browser tests, all or those of one file (needs `full`)', e2e],
  ...(existsSync(join(root, 'cli', 'check.mjs')) && { 'check-generator': ['Make new apps from the kits, test them, start them and remove them', () => run('node', [join('cli', 'check.mjs'), ...process.argv.slice(3)])] }),
  ...(existsSync(join(root, 'cli', 'update-check.mjs')) && { 'check-update': ['Make an app from an older release, update it, and compare all its data: check-update <release> [kit]', () => run('node', [join('cli', 'update-check.mjs'), ...process.argv.slice(3)])] }),
  types: ['Write the TypeScript names of all records and fields again', types],
  backup: ['Save the database and files in a folder (needs `up` or `full`)', backup],
  restore: ['Put a backup back: restore <folder> --yes', restore],
  'save-company': ['Save one company in a folder: save-company <name or id>', saveCompany],
  'restore-company': ['Put one company back, and leave the others alone: restore-company <folder> --yes', restoreCompany],
  'reports-copy': ['Let reports read from a copy of the database, which follows the main one: reports-copy, or reports-copy off', reportsCopy],
  down: ['Stop everything and keep the data', () => compose('--profile', 'full', '--profile', 'reports', 'down')],
  reset: ['Stop everything and delete all local data (needs --yes)', reset],
}

function run(command, args, { cwd = root, env = {} } = {}) {
  return new Promise((resolve, reject) => {
    // .cmd files need a shell on Windows. All arguments here are fixed words.
    const shell = windows && ['npm', 'npx', 'flutter.bat', mvnw].includes(command)
    const child = shell
      ? spawn([command, ...args].join(' '), { cwd, stdio: 'inherit', shell, env: { ...process.env, ...env } })
      : spawn(command, args, { cwd, stdio: 'inherit', env: { ...process.env, ...env } })
    child.on('error', reject)
    child.on('exit', (code) =>
      code === 0 ? resolve() : reject(new Error(`${command} ${args.join(' ')} stopped with code ${code}`)))
  })
}

const compose = (...args) => run('docker', ['compose', ...args])
const HELP = 'More help: docs/using/1-set-up.md, "Something went wrong".'
const ask = (...args) => spawnSync('docker', args, { cwd: root, encoding: 'utf8' })
const containers = (...more) => (ask('compose', '--profile', 'full', '--profile', 'reports', 'ps', ...more, '--format', 'json').stdout ?? '').split('\n').filter((l) => l.startsWith('{')).map((l) => JSON.parse(l))
const free = (port) => new Promise((done) => {
  const server = createServer().once('error', (e) => done(e.code !== 'EADDRINUSE' && e.code !== 'EACCES')).once('listening', () => server.close(() => done(true)))
  server.listen(Number(port), '127.0.0.1')
})

/** Starts containers, and says in plain words what is wrong when they do not start. */
async function start(ports, ...args) {
  const docker = ask('info', '--format', '{{.ServerVersion}}')
  if (docker.error) throw new Error('Docker is not on this computer. Get Docker Desktop from https://www.docker.com/products/docker-desktop/ and start it.')
  if (docker.status !== 0) throw new Error(`Docker is not running. Open Docker Desktop, wait until it says that it runs, and try again.\n\nDocker says: ${docker.stderr.trim().split('\n').at(-1)}`)
  const ours = new Set(containers().flatMap((c) => (c.Publishers ?? []).map((p) => String(p.PublishedPort))))
  const taken = []
  for (const [key, port] of ports) if (!ours.has(port) && !(await free(port))) taken.push(`${key}=${port}`)
  if (taken.length) throw new Error(`Another program uses ${taken.length > 1 ? 'these ports' : 'this port'}: ${taken.join(', ')}. Stop that program, or choose another number in the file .env, and try again.`)
  const { services } = JSON.parse(ask('compose', ...args.slice(0, args.indexOf('up')), 'config', '--format', 'json').stdout || '{}')
  if (services) await getImages(missingImages(services, (folder, file) => readFileSync(join(folder, file), 'utf8'), (image) => ask('image', 'inspect', image).status === 0, app.slug), (image) => run('docker', ['pull', image]))
  try { await compose(...args) } catch (error) {
    const broken = containers('-a').filter((c) => c.Health === 'unhealthy' || (c.State === 'exited' && c.ExitCode !== 0) || c.State === 'restarting')
    for (const { Service } of broken) {
      const said = ask('compose', '--profile', 'full', '--profile', 'reports', 'logs', '--no-log-prefix', '--tail', '300', Service)
      // Without the steps inside Java, which hide the reason.
      const lines = `${said.stdout ?? ''}${said.stderr ?? ''}`.split(/\r?\n/).filter((l) => l.trim() && !/^\s+(at |\.\.\. \d+)/.test(l))
      console.error(`\nThe last lines of "${Service}":\n${lines.slice(-8).map((l) => `  ${l.slice(0, 400)}`).join('\n')}`)
    }
    throw new Error(broken.length ? `This part did not start: ${broken.map((c) => c.Service).join(', ')}. What it said is above. ${HELP}`
      : `Docker could not finish. Look for the first line with "error" above. When it is about a download, such as "429" or "timeout", wait some minutes and run the same command again: what is done already is kept. ${HELP}`)
  }
}
const portsOf = (s, ...without) => Object.entries(s).filter(([key]) => key.endsWith('_PORT') && !key.startsWith('MODULYARD_') && !without.includes(key))

function settings() {
  const file = join(root, '.env')
  // Also adds settings that a newer version needs, without touching the ones already there.
  const current = existsSync(file) ? readFileSync(file, 'utf8') : ''
  const missing = readFileSync(join(root, '.env.example'), 'utf8').split(/\r?\n/)
    .filter((line) => !current || (/^\w+=/.test(line) && !new RegExp(`^${line.split('=')[0]}=`, 'm').test(current)))
    .map((line) => (/^\w+=$/.test(line) ? line + randomBytes(line.includes('SECRET_KEY') ? 32 : 18).toString('hex') : line))
  if (missing.length) {
    writeFileSync(file, `${current}${current && !current.endsWith('\n') ? '\n' : ''}${missing.join('\n')}\n`)
    console.log(current ? 'Added new settings to .env.' : 'Created .env with random local passwords.')
  }
  return Object.fromEntries(
    readFileSync(file, 'utf8').split(/\r?\n/)
      .filter((line) => /^\w+=/.test(line))
      .map((line) => [line.slice(0, line.indexOf('=')), line.slice(line.indexOf('=') + 1)]))
}

/** The test mailbox, unless .env names a real mail service. */
function mail(s) {
  if (!s.MODULYARD_SMTP_HOST) return { MODULYARD_SMTP_HOST: '127.0.0.1', MODULYARD_SMTP_PORT: s.SMTP_PORT }
  // Docker takes the quotes away by itself.
  return Object.fromEntries(Object.entries(s).filter(([key]) => /^MODULYARD_(SMTP_|MAIL_FROM$)/.test(key)).map(([key, value]) => [key, value.replace(/^(['"])(.*)\1$/, '$2')]))
}

function backendEnv() {
  const s = settings()
  return {
    SERVER_ADDRESS: '127.0.0.1',
    SERVER_PORT: s.BACKEND_PORT,
    MODULYARD_DB_URL: `jdbc:postgresql://127.0.0.1:${s.DB_PORT}/modulyard`,
    MODULYARD_OWNER_PASSWORD: s.MODULYARD_OWNER_PASSWORD,
    MODULYARD_APP_PASSWORD: s.MODULYARD_APP_PASSWORD,
    MODULYARD_SECRET_KEY: s.MODULYARD_SECRET_KEY,
    MODULYARD_SAMPLE_PASSWORD: s.MODULYARD_SAMPLE_PASSWORD,
    MODULYARD_WEB_URL: process.env.MODULYARD_WEB_URL ?? 'http://localhost:5173',
    MODULYARD_FAKE_CONNECTORS: 'true',
    MODULYARD_DEVELOPER: 'true',
    MODULYARD_OPERATORS: s.MODULYARD_OPERATORS ?? '',
    ...mail(s),
    MODULYARD_FILES_ACCESS_KEY: s.FILES_ACCESS_KEY,
    MODULYARD_FILES_SECRET_KEY: s.FILES_SECRET_KEY,
    MODULYARD_FILES_URL: `http://127.0.0.1:${s.FILES_PORT}`,
    MODULYARD_PDF_URL: `http://127.0.0.1:${s.PDF_PORT}`,
  }
}

async function full() {
  const s = settings()
  await start(portsOf(s), '--profile', 'full', ...(s.REPORTS_DB_URL ? ['--profile', 'reports'] : []), 'up', '--build', '--wait')
  // Made with --empty: people create their own account and company.
  const samples = app.samples !== false
  if (samples) await compose('run', '--rm', '--no-deps', 'backend', 'sample-data')
  console.log(`\n${app.name} is running: http://localhost:${s.WEB_PORT}`)
  if (samples) console.log('Sign in as:           owner@modulyard.test (the password is MODULYARD_SAMPLE_PASSWORD in .env)')
  else console.log('The first time:       choose "Create an account"')
  console.log(s.MODULYARD_SMTP_HOST ? `Emails are real:      they go out through ${s.MODULYARD_SMTP_HOST}` : `Test emails:          http://localhost:${s.MAIL_PORT}`)
}

async function up() {
  await start(portsOf(settings(), 'WEB_PORT', 'BACKEND_PORT'), 'up', '--wait')
}

async function startBackend(...args) {
  await run(mvnw, ['-q', '-pl', 'app', '-am', 'package', '-DskipTests'], { cwd: backendDir })
  await run('java', ['-jar', 'app/target/modulyard.jar', ...args], { cwd: backendDir, env: backendEnv() })
}

function backend() { return startBackend() }
function sampleData() { return startBackend('sample-data') }

async function installWeb() {
  if (!existsSync(join(webDir, 'node_modules'))) await run('npm', ['ci'], { cwd: webDir })
}

async function web() {
  await installWeb()
  await run('npm', ['run', 'dev'], { cwd: webDir, env: { BACKEND_PORT: settings().BACKEND_PORT } })
}

const phoneDir = join(root, 'mobile')
const flutter = windows ? 'flutter.bat' : 'flutter'
const hasFlutter = () => existsSync(phoneDir) && spawnSync(flutter, ['--version'], { shell: windows, stdio: 'ignore' }).status === 0
async function phone() {
  if (!hasFlutter()) throw new Error('Install Flutter first: https://docs.flutter.dev/get-started/install')
  console.log(`In an Android emulator the address of this computer is 10.0.2.2:${settings().WEB_PORT}, and on an iPhone simulator localhost:${settings().WEB_PORT}.`)
  await run(flutter, ['run', ...process.argv.slice(3)], { cwd: phoneDir })
}

// Android installs a new version over the old one only when the same key signed both. So the key lives outside this folder, where no clean-up or git reaches it.
const phoneId = () => /applicationId = "([^"]+)"/.exec(readFileSync(join(phoneDir, 'android', 'app', 'build.gradle.kts'), 'utf8'))[1]
const keyFolder = () => join(process.env.MODULYARD_KEYS ?? join(homedir(), 'modulyard-keys'), phoneId())
function keytool() {
  // On Windows, java is often only a shortcut that stands apart from the rest of the JDK. Java itself knows where it is.
  const home = /java\.home = (.+)/.exec(spawnSync('java', ['-XshowSettings:properties', '-version'], { encoding: 'utf8' }).stderr ?? '')?.[1].trim()
  const found = [home, process.env.JAVA_HOME].filter(Boolean).map((h) => join(h, 'bin', windows ? 'keytool.exe' : 'keytool')).find(existsSync)
  if (!found) throw new Error('Install Java first (a JDK), such as https://adoptium.net')
  return found
}
function phoneKey() {
  const folder = keyFolder(), key = join(folder, 'key.p12'), password = join(folder, 'password.txt')
  if (!existsSync(key)) {
    mkdirSync(folder, { recursive: true })
    const secret = randomBytes(24).toString('hex')
    writeFileSync(password, secret, { mode: 0o600 })
    const made = spawnSync(keytool(), ['-genkeypair', '-keystore', key, '-storetype', 'PKCS12', '-storepass:env', 'KEY_PASSWORD', '-alias', 'app', '-keyalg', 'RSA', '-keysize', '4096', '-validity', '18250', '-dname', `CN=${phoneId()}`], { encoding: 'utf8', env: { ...process.env, KEY_PASSWORD: secret } })
    if (made.status !== 0) throw new Error(`The key could not be made. ${made.stdout ?? ''}${made.stderr ?? ''}`)
    console.log('Made a key.')
  }
  console.log(`Your key is in ${folder}. Keep a copy of this folder in a safe place, and show it to nobody.\nWithout it, people have to remove the app before they can install a newer one.`)
  if (!process.argv.includes('--github')) return
  for (const [name, input] of [['PHONE_KEY', readFileSync(key).toString('base64')], ['PHONE_KEY_PASSWORD', readFileSync(password, 'utf8').trim()]]) {
    const sent = spawnSync('gh', ['secret', 'set', name], { cwd: root, input, encoding: 'utf8' })
    if (sent.status !== 0) throw new Error(`GitHub did not take it. Is gh installed and signed in (gh auth login)? ${sent.stderr ?? sent.error?.message ?? ''}`)
  }
  console.log('GitHub has the key as the secrets PHONE_KEY and PHONE_KEY_PASSWORD. From now on, every release gets the Android app.')
}
async function phoneBuild() {
  const key = join(keyFolder(), 'key.p12')
  if (!existsSync(key)) throw new Error('There is no key for this app on this computer yet. Make one with `node dev.mjs phone-key`, or put back the copy you kept.')
  if (!hasFlutter()) throw new Error('Install Flutter first: https://docs.flutter.dev/get-started/install')
  // Android takes only a higher number as newer, and minutes only go up.
  await run(flutter, ['build', 'apk', '--release', '--build-name', app.foundation, '--build-number', String(Math.floor(Date.now() / 60_000))],
    { cwd: phoneDir, env: { PHONE_KEY_FILE: key, PHONE_KEY_PASSWORD: readFileSync(join(keyFolder(), 'password.txt'), 'utf8').trim() } })
  const file = join(phoneDir, 'build', `${app.name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'app'}.apk`)
  copyFileSync(join(phoneDir, 'build', 'app', 'outputs', 'flutter-apk', 'app-release.apk'), file)
  console.log(`\nReady: ${file}\nSend it to an Android phone and open it there.`)
}

async function testPhone() {
  await run(flutter, ['analyze'], { cwd: phoneDir })
  await run(flutter, ['test'], { cwd: phoneDir })
}

async function test() {
  await installWeb()
  const results = await Promise.allSettled([
    run(mvnw, ['-q', 'verify'], { cwd: backendDir }),
    run('npm', ['run', 'check'], { cwd: webDir }),
    ...(existsSync(join(root, 'cli', 'modulyard.test.mjs')) ? [run('node', ['--test', join('cli', 'modulyard.test.mjs'), join('cli', 'scan-folder.test.mjs')])] : []),
    ...(hasFlutter() ? [testPhone()] : []),
  ])
  // Needs what the backend tests wrote down.
  if (results[0].status === 'fulfilled' && existsSync(join(webDir, 'check-answers.mjs'))) results.push(...await Promise.allSettled([run('node', ['check-answers.mjs'], { cwd: webDir })]))
  const failed = results.filter((r) => r.status === 'rejected')
  if (failed.length) throw new Error(failed.map((r) => r.reason.message).join('\n'))
  console.log('\nAll tests passed.')
}

async function e2e() {
  await installWeb()
  await run('npx', ['playwright', 'install', 'chromium'], { cwd: webDir })
  await run('npx', ['playwright', 'test', ...process.argv.slice(3)], { cwd: webDir, env: { WEB_URL: `http://localhost:${settings().WEB_PORT}`, SAMPLE_PASSWORD: settings().MODULYARD_SAMPLE_PASSWORD, MAIL_URL: `http://localhost:${settings().MAIL_PORT}` } })
}

function types() { return run(mvnw, ['-q', 'verify', '-Dtest=WebTypesTest', '-Dsurefire.failIfNoSpecifiedTests=false'], { cwd: backendDir }) }

// ---- backup and restore. Both work through the running containers, so nothing else has to be installed.

const inFiles = (folder, ...command) => run('docker', ['run', '--rm', '--mount', `type=volume,source=${app.slug}_files-data,target=/files`, '--mount', `type=bind,source=${folder},target=/backup`, 'postgres:18.7', ...command])

async function backup() {
  settings()
  const folder = resolve(process.argv[3] ?? join(root, 'backups', new Date().toISOString().slice(0, 19).replaceAll(':', '-')))
  if (existsSync(join(folder, 'database.dump'))) throw new Error(`${folder} already holds a backup. Choose another folder.`)
  mkdirSync(folder, { recursive: true })
  // The database first: a file added in between is then only an extra, never a missing one.
  await compose('exec', '-T', 'db', 'pg_dump', '-U', 'postgres', '-Fc', '-f', '/tmp/database.dump', 'modulyard')
  await compose('cp', 'db:/tmp/database.dump', join(folder, 'database.dump'))
  await compose('exec', '-T', 'db', 'rm', '/tmp/database.dump')
  await inFiles(folder, 'tar', '-C', '/files', '-czf', '/backup/files.tar.gz', '.')
  writeFileSync(join(folder, 'backup.json'), `${JSON.stringify({ app: app.slug, name: app.name, foundation: app.foundation, made: new Date().toISOString() }, null, 2)}\n`)
  console.log(`\nSaved in ${folder}\nKeep a copy of MODULYARD_SECRET_KEY from .env in another safe place. Without it, passwords of connected services in this backup cannot be read.`)
}

async function restore() {
  const folder = resolve(process.argv[3] ?? '')
  if (!process.argv[3] || !existsSync(join(folder, 'database.dump')) || !existsSync(join(folder, 'files.tar.gz'))) throw new Error('Say which backup: node dev.mjs restore backups/<folder> --yes')
  // It is written last.
  if (!existsSync(join(folder, 'backup.json'))) throw new Error('This backup was never finished, so it cannot be put back. Choose another one.')
  const about = JSON.parse(readFileSync(join(folder, 'backup.json'), 'utf8'))
  if (about.app !== app.slug) throw new Error(`This backup is of ${about.name}, not of ${app.name}.`)
  if (!process.argv.includes('--yes')) throw new Error(`This replaces everything in ${app.name} with the backup from ${about.made}. To go ahead, add --yes`)
  settings()
  // Before anything stops: files that cannot be read must not replace those that are there.
  await inFiles(folder, 'gzip', '-t', '/backup/files.tar.gz').catch(() => { throw new Error('The files in this backup cannot be read. Nothing was changed.') })
  await compose('up', '--wait', 'db')
  await compose('cp', join(folder, 'database.dump'), 'db:/tmp/database.dump')
  const sql = (text) => compose('exec', '-T', 'db', 'psql', '-q', '-U', 'postgres', '-v', 'ON_ERROR_STOP=1', '-c', text)
  // Fill a new database first. The old one is only replaced once that worked, and people can go on until then.
  await sql('DROP DATABASE IF EXISTS modulyard_restored')
  await sql('CREATE DATABASE modulyard_restored OWNER modulyard_owner')
  await compose('exec', '-T', 'db', 'pg_restore', '-U', 'postgres', '--exit-on-error', '-d', 'modulyard_restored', '/tmp/database.dump').catch(async () => {
    await sql('DROP DATABASE modulyard_restored')
    throw new Error('The database in this backup cannot be read. Nothing was changed.')
  })
  await sql('REVOKE ALL ON DATABASE modulyard_restored FROM PUBLIC')
  await sql('GRANT CONNECT ON DATABASE modulyard_restored TO modulyard_app')
  await compose('--profile', 'full', 'stop', 'web', 'backend', 'files')
  await sql('DROP DATABASE modulyard WITH (FORCE)')
  await sql('ALTER DATABASE modulyard_restored RENAME TO modulyard')
  await compose('exec', '-T', 'db', 'rm', '/tmp/database.dump')
  await inFiles(folder, 'bash', '-c', 'find /files -mindepth 1 -delete && tar -C /files -xzf /backup/files.tar.gz')
  await compose('up', '--wait')
  console.log('\nThe backup is back. Start the app again with: node dev.mjs full')
}

const oneCompany = () => { settings(); return companyTools({ root, app, compose, inFiles }) }

async function saveCompany() {
  const { folder, company } = await oneCompany().save(process.argv[3], process.argv[4])
  console.log(`\n${company.name} is saved in ${folder}\nIt holds everything of this company, also what is private. Keep it in a safe place.`)
}

async function restoreCompany() {
  const { company, made } = await oneCompany().restore(process.argv[3], process.argv.includes('--yes'))
  console.log(`\n${company.name} is as it was on ${made.slice(0, 16).replace('T', ' ')} UTC.`)
}

function setting(name, value) {
  const file = join(root, '.env')
  const lines = readFileSync(file, 'utf8').split(/\r?\n/).filter((line) => line && !line.startsWith(`${name}=`))
  writeFileSync(file, `${[...lines, ...(value ? [`${name}=${value}`] : [])].join('\n')}\n`)
}

async function reportsCopy() {
  const s = settings()
  const sql = (text) => compose('exec', '-T', 'db', 'psql', '-q', '-U', 'postgres', '-v', 'ON_ERROR_STOP=1', '-c', text)
  // An older copy may have missed too much to catch up, so it always starts anew.
  await compose('--profile', 'reports', 'rm', '--stop', '--force', '--volumes', 'db-copy')
  await run('docker', ['volume', 'rm', '--force', `${app.slug}_db-copy-data`])
  if (process.argv[3] === 'off') {
    setting('REPORTS_DB_URL', '')
    console.log('\nReports read from the main database again, after: node dev.mjs full')
    return
  }
  const password = s.MODULYARD_COPY_PASSWORD ?? randomBytes(18).toString('hex')
  setting('MODULYARD_COPY_PASSWORD', password)
  await compose('up', '--wait', 'db')
  await sql("DO $$ BEGIN CREATE ROLE modulyard_copy LOGIN REPLICATION; EXCEPTION WHEN duplicate_object THEN NULL; END $$")
  await sql(`ALTER ROLE modulyard_copy PASSWORD '${password}'`)
  // Lets the copy be away for a while and still catch up.
  await sql("ALTER SYSTEM SET wal_keep_size = '1GB'")
  await compose('exec', '-T', 'db', 'sh', '-c', 'grep -q modulyard_copy "$PGDATA/pg_hba.conf" || echo "host replication modulyard_copy all scram-sha-256" >> "$PGDATA/pg_hba.conf"')
  await sql('SELECT pg_reload_conf()')
  await compose('--profile', 'reports', 'up', '--wait', 'db-copy')
  setting('REPORTS_DB_URL', 'jdbc:postgresql://db-copy:5432/modulyard')
  console.log('\nThe copy follows the main database. Reports read from it after: node dev.mjs full')
}

async function reset() {
  if (!process.argv.includes('--yes')) {
    throw new Error('This deletes the local database and files. To go ahead: node dev.mjs reset --yes')
  }
  await compose('--profile', 'full', '--profile', 'reports', 'down', '--volumes')
}

const chosen = commands[process.argv[2]]
if (!chosen) {
  console.log('Usage: node dev.mjs <command>\n')
  for (const [name, [about]] of Object.entries(commands)) console.log(`  ${name.padEnd(16)} ${about}`)
  process.exit(process.argv[2] ? 1 : 0)
}
try {
  await chosen[1]()
} catch (error) {
  console.error(`\n${error.message}`)
  process.exit(1)
}
