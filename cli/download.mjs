// Gets Modulyard from GitHub, for people who do not have its folder. Needs nothing but Node.
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve, sep } from 'node:path'
import { gunzipSync } from 'node:zlib'

const REPOSITORY = 'MasterBen00/modulyard'
const OFFLINE = 'Could not reach github.com. Check your internet connection and try again.'
/** Not needed to make an app. */
const LEAVE_OUT = /^(site|\.github)\//

/**
 * Gets a whole file. A slow line may take as long as it needs, so only silence counts as a problem.
 * When the line breaks it goes on from there, if the server can do that, and begins again if not.
 * @param quiet how long nothing may come, in milliseconds  @param told hears how many bytes are here, and again with each piece
 * @param tries how often in a row it may fail without getting any further
 * @param pause how long to wait after the first failure. It doubles each time, up to 30 times as long
 * @param waits hears how long the next wait is, in milliseconds
 * @returns the answer, and its bytes when it is a good one
 */
export async function getFile(address, { quiet = 60_000, told, waits, ask = fetch, tries = 7, pause = 1000 } = {}) {
  let pieces = [], size = 0, whole
  for (let failed = 0; ;) {
    const stop = new AbortController()
    const before = size
    let goesOn = false
    let clock = setTimeout(() => stop.abort(), quiet)
    try {
      const answer = await ask(address, { signal: stop.signal, headers: size ? { range: `bytes=${size}-` } : {} })
      const [, from, all] = /^bytes (\d+)-\d+\/(\d+)$/.exec(answer.headers.get('content-range') ?? '') ?? []
      goesOn = size > 0 && answer.status === 206 && Number(from) === size && all === whole
      if (!answer.ok) { await answer.body?.cancel(); return { answer } }
      if (!goesOn) { pieces = []; size = 0; whole = answer.headers.get('content-length') ?? undefined }
      if (!goesOn && answer.status === 206) throw new Error('The file changed on the way.')
      for await (const piece of answer.body ?? []) {
        clearTimeout(clock)
        clock = setTimeout(() => stop.abort(), quiet)
        pieces.push(piece)
        size += piece.length
        told?.(size)
      }
      return { answer, bytes: Buffer.concat(pieces) }
    } catch (error) {
      failed = goesOn && size > before ? 1 : failed + 1
      if (failed >= tries) throw error
      const wait = pause * Math.min(2 ** (failed - 1), 30)
      waits?.(wait)
      await new Promise((done) => setTimeout(done, wait))
    } finally { clearTimeout(clock) }
  }
}

/** Shows on one line how much has come, so nobody thinks it hangs. */
function counter(out = process.stdout) {
  let shown = 0
  return {
    told: (bytes) => { const mb = Math.floor(bytes / 1_000_000); if (out.isTTY && mb !== shown) out.write(`\r  ${shown = mb} MB`) },
    end: () => { if (shown) out.write('\r          \r'); shown = 0 },
    // The first waits are so short that nobody needs to know.
    waits(wait) { if (wait < 4000) return; this.end(); out.write(`The internet line broke. Trying again in ${wait / 1000} seconds ...\n`) },
  }
}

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
export async function newestRelease(ask = fetch, pause = 1000) {
  let answer
  for (let failed = 0; !answer;) {
    try { answer = await ask(`https://github.com/${REPOSITORY}/releases/latest`, { redirect: 'manual', signal: AbortSignal.timeout(30_000) }) } catch {
      // Who has no internet at all should hear it soon.
      if (++failed === 3) throw new Error(OFFLINE)
      await new Promise((done) => setTimeout(done, pause * failed))
    }
  }
  const version = /\/releases\/tag\/(\d+\.\d+\.\d+)$/.exec(answer.headers.get('location') ?? '')?.[1]
  if (!version) throw new Error('GitHub did not say which version is the newest. Try again in some minutes.')
  return version
}

/**
 * @param commit which one, or nothing for the newest release
 * A release has a small file that goes on after a broken line. A commit, and a release from before that file, come whole from GitHub.
 */
export async function download(folder, commit, options = {}) {
  const line = counter()
  const get = async (address) => { try { return await getFile(address, { told: line.told, waits: (wait) => line.waits(wait), ...options }) } catch { throw new Error(OFFLINE) } finally { line.end() } }
  const version = commit ? undefined : await newestRelease(options.ask, options.pause)
  let address = `https://github.com/${REPOSITORY}/releases/download/${version}/modulyard.tar.gz`
  let got = version && await get(address)
  if (!got || got.answer.status === 404) got = await get(address = `https://codeload.github.com/${REPOSITORY}/tar.gz/${commit ?? `refs/tags/${version}`}`)
  if (!got.answer.ok) throw new Error(`GitHub answered ${got.answer.status} for ${address}. Try again in some minutes.`)
  return unpackDownload(got.bytes, folder)
}
