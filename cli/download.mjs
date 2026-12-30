// Gets Modulyard from GitHub, for people who do not have its folder. Needs nothing but Node.
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve, sep } from 'node:path'
import { gunzipSync } from 'node:zlib'

const REPOSITORY = 'MasterBen00/modulyard'
const OFFLINE = 'Could not reach github.com. Check your internet connection and try again.'
/** Not needed to make an app. */
const LEAVE_OUT = /^(site|\.github)\//

/** Puts the files of a .tar.gz from GitHub in a folder. @returns the commit they are from */
export function unpackDownload(bytes, folder) {
  const tar = gunzipSync(bytes)
  const text = (from, length) => { const part = tar.subarray(from, from + length); const end = part.indexOf(0); return part.subarray(0, end < 0 ? length : end).toString('utf8') }
  let commit, long
  for (let at = 0; at + 512 <= tar.length && tar[at];) {
    const size = parseInt(text(at + 124, 12), 8) || 0
    const kind = String.fromCharCode(tar[at + 156])
    const start = at + 512
    const before = text(at + 345, 155)
    const name = long ?? (before ? `${before}/${text(at, 100)}` : text(at, 100))
    // Notes about the next file, or about all of them.
    if (kind === 'g') commit = /comment=([0-9a-f]{40})/.exec(tar.toString('utf8', start, start + size))?.[1]
    long = kind === 'x' ? /\d+ path=([^\n]+)\n/.exec(tar.toString('utf8', start, start + size))?.[1] : undefined
    const inside = name.slice(name.indexOf('/') + 1)
    if (kind === '0' && !LEAVE_OUT.test(inside)) {
      const file = join(folder, inside)
      if (!resolve(file).startsWith(resolve(folder) + sep)) throw new Error('The download names a file outside its own folder.')
      mkdirSync(dirname(file), { recursive: true })
      writeFileSync(file, tar.subarray(start, start + size), { mode: parseInt(text(at + 100, 8), 8) & 0o111 ? 0o755 : 0o644 })
    }
    at = start + Math.ceil(size / 512) * 512
  }
  // The app remembers it, so a module of the same version can be added later.
  if (commit) writeFileSync(join(folder, '.commit'), commit)
  return commit
}

/** The newest version that was released. What was merged after it may not be finished. */
export async function newestRelease(ask = fetch) {
  let answer
  try { answer = await ask(`https://github.com/${REPOSITORY}/releases/latest`, { redirect: 'manual', signal: AbortSignal.timeout(30_000) }) } catch { throw new Error(OFFLINE) }
  const version = /\/releases\/tag\/(\d+\.\d+\.\d+)$/.exec(answer.headers.get('location') ?? '')?.[1]
  if (!version) throw new Error('GitHub did not say which version is the newest. Try again in some minutes.')
  return version
}

/** @param commit which one, or nothing for the newest release */
export async function download(folder, commit) {
  const address = `https://codeload.github.com/${REPOSITORY}/tar.gz/${commit ?? `refs/tags/${await newestRelease()}`}`
  let answer
  try { answer = await fetch(address, { signal: AbortSignal.timeout(300_000) }) } catch { throw new Error(OFFLINE) }
  if (!answer.ok) throw new Error(`GitHub answered ${answer.status} for ${address}. Try again in some minutes.`)
  return unpackDownload(Buffer.from(await answer.arrayBuffer()), folder)
}
