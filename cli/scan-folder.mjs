#!/usr/bin/env node
/**
 * Watches a folder on this computer, such as the one a scanner saves to, and sends each new file to a folder in Documents.
 *
 *   node cli/scan-folder.mjs <folder on this computer> <address of the app> <id of the folder in Documents>
 *
 * The API key comes from MODULYARD_KEY, so it is not in the list of running programs. Its role needs to add documents.
 * Files that arrived go to the folder "sent" inside it, and files that are not accepted to "not-accepted".
 */
import { existsSync, mkdirSync, readdirSync, readFileSync, renameSync, statSync } from 'node:fs'
import { extname, basename, join } from 'node:path'

const LARGEST = 25 * 1024 * 1024

/** Moves without ever writing over a file that is there. */
export function putAway(from, folder) {
  mkdirSync(folder, { recursive: true })
  const name = basename(from), end = extname(name)
  let to = join(folder, name)
  for (let i = 2; existsSync(to); i++) to = join(folder, `${name.slice(0, name.length - end.length)} ${i}${end}`)
  renameSync(from, to)
}

/** One look at the folder. `seen` holds the sizes of the last look: a scanner may still be writing. @returns how many files were sent */
export async function look(folder, url, id, key, seen, send = fetch) {
  let sent = 0
  const now = new Map()
  for (const entry of readdirSync(folder, { withFileTypes: true })) {
    if (!entry.isFile() || /^[.~]|\.(tmp|part|crdownload)$/i.test(entry.name)) continue
    const path = join(folder, entry.name), { size, mtimeMs } = statSync(path)
    const state = `${size} ${mtimeMs}`
    if (!size || seen.get(entry.name) !== state) { now.set(entry.name, state); continue }
    if (size > LARGEST) { console.log(`${entry.name}: larger than 25 MB`); putAway(path, join(folder, 'not-accepted')); continue }
    const form = new FormData()
    form.append('file', new Blob([readFileSync(path)]), entry.name)
    let answer
    try {
      answer = await send(`${url.replace(/\/+$/, '')}/api/m/documents/folders/${id}/files?note=${encodeURIComponent('From a scanner folder')}`, { method: 'POST', headers: { Authorization: `Bearer ${key}` }, body: form, signal: AbortSignal.timeout(120_000) })
    } catch {
      console.log('The app cannot be reached. The files stay here until it can.')
      return sent
    }
    if (answer.ok) { putAway(path, join(folder, 'sent')); sent++; console.log(`${entry.name}: sent`) }
    // The file is the problem: trying again changes nothing.
    else if (answer.status === 422 || answer.status === 413) { console.log(`${entry.name}: ${(await answer.json().catch(() => ({}))).detail ?? 'not accepted'}`); putAway(path, join(folder, 'not-accepted')) }
    else if ([401, 403, 404].includes(answer.status)) throw new Error('The app does not let this key add files to this folder. Look at the key, its role and the id of the folder.')
    else { now.set(entry.name, state); console.log(`${entry.name}: trying again soon (${answer.status})`) }
  }
  seen.clear()
  for (const [name, state] of now) seen.set(name, state)
  return sent
}

if (process.argv[1] && import.meta.url.endsWith('/' + basename(process.argv[1]))) {
  const [folder, url, id] = process.argv.slice(2)
  const key = process.env.MODULYARD_KEY
  if (!folder || !url || !id || !key) { console.error('Use: MODULYARD_KEY=… node cli/scan-folder.mjs <folder> <address of the app> <id of the folder in Documents>'); process.exit(1) }
  if (!/^https:|^http:\/\/(localhost|127\.0\.0\.1)[:/]?/.test(url)) { console.error('Use an address that begins with https, so nobody on the way can read the key.'); process.exit(1) }
  const seen = new Map()
  console.log(`Watching ${folder}. Stop with Ctrl+C.`)
  for (;;) {
    try { await look(folder, url, id, key, seen) } catch (e) { console.error(e.message); process.exit(1) }
    await new Promise((r) => setTimeout(r, 5000))
  }
}
