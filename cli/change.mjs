// Works out what changes in an app when its modules or its foundation change, and keeps what people changed themselves.
// The app remembers the files as they were made, in .modulyard/base.gz. So there are three versions of each file: made, yours and new.
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, relative } from 'node:path'
import { gunzipSync, gzipSync } from 'node:zlib'

const BASE = join('.modulyard', 'base.gz')
/** Not files of the app. Below: made again by a command, or yours from the first day on. */
const SKIP = new Set(['node_modules', 'target', 'dist', 'build', 'test-results', 'playwright-report', '.git', '.idea', '.vscode', '.env', 'backups', '.dart_tool', '.gradle', '.kotlin', '.modulyard', 'ephemeral', 'Pods', 'local.properties', '.flutter-plugins-dependencies'])
const MADE_AGAIN = new Set(['modulyard.json', 'README.md', 'web/src/core/records/names.ts'])

/** Text with one kind of line end, or a text that starts with NUL and holds the bytes. */
const content = (bytes) => (bytes.subarray(0, 8000).includes(0) ? `\0${bytes.toString('base64')}` : bytes.toString('utf8').replaceAll('\r\n', '\n'))
const bytes = (text) => (text.startsWith('\0') ? Buffer.from(text.slice(1), 'base64') : Buffer.from(text))

/** Every file of an app: its path with / to what is in it. */
export function filesOf(app) {
  const found = {}
  const look = (folder) => {
    for (const e of readdirSync(folder, { withFileTypes: true })) {
      if (SKIP.has(e.name)) continue
      const path = join(folder, e.name)
      if (e.isDirectory()) look(path)
      else if (e.isFile()) {
        const name = relative(app, path).replaceAll('\\', '/')
        if (!MADE_AGAIN.has(name)) found[name] = content(readFileSync(path))
      }
    }
  }
  look(app)
  return found
}

export function remember(app, files = filesOf(app)) {
  mkdirSync(join(app, '.modulyard'), { recursive: true })
  const sorted = Object.fromEntries(Object.entries(files).sort(([a], [b]) => (a < b ? -1 : 1)))
  writeFileSync(join(app, BASE), gzipSync(JSON.stringify(sorted)))
}
export const remembered = (app) => (existsSync(join(app, BASE)) ? JSON.parse(gunzipSync(readFileSync(join(app, BASE))).toString('utf8')) : null)
export function unpack(files, target) {
  for (const [name, text] of Object.entries(files)) {
    mkdirSync(dirname(join(target, name)), { recursive: true })
    writeFileSync(join(target, name), bytes(text))
  }
}

/** Both changes in one file. Where they meet, both are left in it between marks. */
function merge(yours, made, next) {
  const temp = mkdtempSync(join(tmpdir(), 'modulyard-merge-'))
  try {
    const paths = Object.entries({ yours, made, new: next }).map(([name, text]) => { writeFileSync(join(temp, name), text); return join(temp, name) })
    try {
      return { text: execFileSync('git', ['merge-file', '-p', '-L', 'yours', '-L', 'made', '-L', 'new', ...paths], { encoding: 'utf8', maxBuffer: 1 << 28, stdio: ['ignore', 'pipe', 'ignore'] }), clash: false }
    } catch (error) {
      if (error.code === 'ENOENT') throw new Error('This needs git, which was not found. Install it from git-scm.com.')
      // The number of places that clash. From 128 on, something else went wrong.
      if (error.status > 0 && error.status < 128) return { text: error.stdout, clash: true }
      throw error
    }
  } finally {
    rmSync(temp, { recursive: true, force: true })
  }
}

/** @returns what happens to each file. Only `write` and `remove` change something. */
export function plan(app, made, next) {
  const result = { add: [], update: [], merge: [], clash: [], remove: [], kept: [], write: {} }
  for (const name of [...new Set([...Object.keys(made), ...Object.keys(next)])].sort()) {
    const was = made[name], will = next[name]
    if (was === will) continue
    const yours = existsSync(join(app, name)) ? content(readFileSync(join(app, name))) : undefined
    if (yours === will) continue
    if (yours === was) {
      if (will === undefined) result.remove.push(name)
      else {
        result[was === undefined ? 'add' : 'update'].push(name)
        result.write[name] = will
      }
    } else if (will === undefined || yours === undefined || was === undefined || [yours, was, will].some((t) => t.startsWith('\0'))) result.kept.push(name)
    else {
      const both = merge(yours, was, will)
      result[both.clash ? 'clash' : 'merge'].push(name)
      result.write[name] = both.text
    }
  }
  return result
}

/** Changes the files, and remembers the new ones as made. */
export function apply(app, what, next) {
  for (const [name, text] of Object.entries(what.write)) {
    const file = join(app, name)
    const old = existsSync(file) ? readFileSync(file) : null
    mkdirSync(dirname(file), { recursive: true })
    // Files keep the line ends they have.
    writeFileSync(file, old?.includes('\r\n') && !text.startsWith('\0') ? Buffer.from(text.replaceAll('\n', '\r\n')) : bytes(text))
  }
  for (const name of what.remove) rmSync(join(app, name), { force: true })
  if (next) remember(app, next)
}

/** A database never runs a numbered step twice, so a new version may add steps but not change old ones. */
export const changedSteps = (made, next) => Object.keys(made).filter((name) => /\/db\/migration\/.*\/V\d[^/]*\.sql$/.test(name) && next[name] !== undefined && next[name] !== made[name])
