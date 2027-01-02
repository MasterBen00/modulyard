// A module in one file, to give to somebody else. It is signed, so an update can only come from whoever made the first one.
import { createHash, createPrivateKey, createPublicKey, generateKeyPairSync, sign, verify } from 'node:crypto'
import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { gunzipSync, gzipSync } from 'node:zlib'
import { getFile } from './download.mjs'

export const ENDING = '.modulyard.gz'
const publicText = (key) => createPublicKey(key).export({ type: 'spki', format: 'der' }).toString('base64')
/** Short enough to read out to somebody. */
export const fingerprint = (key) => createHash('sha256').update(key).digest('hex').slice(0, 24).replace(/(.{4})(?=.)/g, '$1 ')
export const sha256 = (bytes) => createHash('sha256').update(bytes).digest('hex')

function privateKey(file) {
  if (!existsSync(file)) {
    mkdirSync(dirname(resolve(file)), { recursive: true })
    writeFileSync(file, generateKeyPairSync('ed25519').privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600, flag: 'wx' })
  }
  return createPrivateKey(readFileSync(file, 'utf8'))
}

/** @param content its manifest and files. The same content always gives the same bytes to sign. */
export function seal(content, keyFile) {
  const key = privateKey(keyFile)
  const text = JSON.stringify(content)
  return gzipSync(JSON.stringify({ text, key: publicText(key), signature: sign(null, Buffer.from(text), key).toString('base64') }))
}

/** @returns the manifest, the files and the key, or null when the file is not a package or was changed after it was signed */
export function open(bytes) {
  try {
    const { text, key, signature } = JSON.parse(gunzipSync(bytes, { maxOutputLength: 1 << 28 }).toString('utf8'))
    if (!verify(null, Buffer.from(text), createPublicKey({ key: Buffer.from(key, 'base64'), type: 'spki', format: 'der' }), Buffer.from(signature, 'base64'))) return null
    return { ...JSON.parse(text), key }
  } catch {
    return null
  }
}

/** What a module can do, read from its code, so nobody has to take its word for it. */
export function abilities(name, files, modules) {
  const code = Object.entries(files).filter(([file, text]) => !/\/src\/test\/|\/e2e\/|\.test\.ts$/.test(file) && !text.startsWith('\0'))
  const uses = (pattern) => code.some(([, text]) => pattern.test(text))
  const found = (pattern) => [...new Set(code.flatMap(([, text]) => [...text.matchAll(pattern)].map((m) => m[1])))].sort()
  const others = modules.filter((m) => m !== name && code.some(([file, text]) => /\.(java|sql)$/.test(file) && new RegExp(`\\b(FROM|JOIN|INTO|UPDATE|REFERENCES|TABLE)\\s+${m}\\.`, 'i').test(text)))
  const writes = others.filter((m) => code.some(([, text]) => new RegExp(`\\b(INTO|UPDATE|DELETE FROM|(ALTER|DROP) TABLE)\\s+${m}\\.`, 'i').test(text)))
  const open = found(/["'](\/api\/open\/[a-z-]+)/g)
  const own = found(/new Permission\(\s*"([^"]+)"/g)
  return [
    open.length && `Answers people who are not signed in, at ${open.join(', ')}`,
    uses(/java\.net\.(http|URL|Socket)|HttpClient|RestClient|RestTemplate|WebClient|fetch\(\s*[`'"]https?:/) && 'Talks to other computers',
    uses(/withModuleRights|Actor\.system/) && 'Does work that the person who started it may not do alone',
    uses(/ProcessBuilder|getRuntime\(\)|ClassLoader|java\.lang\.reflect|setAccessible/) && 'Starts programs, or changes code while it runs',
    uses(/java\.nio\.file|java\.io\.File\b|FileOutputStream/) && 'Reads or writes files on the server',
    uses(/v-html|innerHTML|\beval\(|new Function\(/) && 'Puts raw text into pages, which can run scripts',
    others.length && `Reads the tables of ${others.join(', ')}`,
    writes.length && `CHANGES the tables of ${writes.join(', ')}, past their rules`,
    own.length && `Adds the permissions ${own.join(', ')}, besides the usual ones for its records`,
  ].filter(Boolean)
}

/** A folder of packages becomes a directory: a list that can be put on any web server beside them. */
export function makeDirectory(folder) {
  const newest = {}
  for (const file of readdirSync(folder).filter((f) => f.endsWith(ENDING)).sort()) {
    const bytes = readFileSync(join(folder, file))
    const found = open(bytes)
    if (!found) throw new Error(`${file} is damaged, or was changed after it was signed.`)
    const { name, title, about, version, foundation, needs } = found.manifest
    const before = newest[name]
    if (before && before.key !== found.key) throw new Error(`Two different people made a module called ${name}: ${before.file} and ${file}.`)
    const numbers = (v) => v.split('.').map(Number)
    if (!before || numbers(version).reduce((d, n, i) => d || n - numbers(before.version)[i], 0) > 0) newest[name] = { name, title, about, version, foundation, needs, file, sha256: sha256(bytes), key: found.key }
  }
  const modules = Object.values(newest)
  writeFileSync(join(folder, 'modules.json'), `${JSON.stringify({ modules }, null, 2)}\n`)
  return modules
}

/** @param at a folder or a web address @param file a name there, or a whole web address of its own */
export async function readAt(at, file) {
  if (!/^https?:\/\//.test(`${at}`) && !/^https:\/\//.test(file)) return readFileSync(join(at, file))
  const address = /^https:\/\//.test(file) ? file : new URL(file, at.endsWith('/') ? at : `${at}/`)
  let got
  try { got = await getFile(address, { tries: 3 }) } catch { throw new Error(`Could not get ${address}. Check your internet connection and try again.`) }
  if (!got.answer.ok) throw new Error(`${got.answer.url} answered ${got.answer.status}.`)
  return got.bytes
}
