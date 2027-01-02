// The gallery: modules that people give to each other. A plan is a description without any code, which the generator turns into a module.
// A module is a signed package that lies at its maker's place. The gallery holds only where it is and how it must look.
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { readPlan } from './describe.mjs'
import { Mistake, settings } from './modulyard.mjs'
import { abilities, ENDING, open, sha256 } from './packages.mjs'

export const GROUPS = ['Office', 'Services', 'Places and equipment', 'Health and care', 'Teaching and leisure', 'Making and selling']
const BY = /^[A-Za-z0-9][A-Za-z0-9 ._-]{1,49}$/, ADDRESS = /^https:\/\/[a-z0-9.-]+\/[^\s"'<>`\\]+$/i
const LINE = /^[^<>`{}\\\p{C}]{10,300}$/u

function common(entry, file) {
  const no = (why) => { throw new Mistake(`${file}: ${why}`) }
  if (typeof entry.by !== 'string' || !BY.test(entry.by)) no('"by" says who made it, such as your name at GitHub.')
  if (!GROUPS.includes(entry.group)) no(`"group" must be one of: ${GROUPS.join(', ')}.`)
  if (typeof entry.about !== 'string' || !LINE.test(entry.about)) no('"about" is one line of 10 to 300 letters, without < > { } ` or \\.')
  if (`${entry.name}.json` !== file) no(`The file must have the name of the module: ${entry.name}.json`)
}

/** What a plan needs: the modules that its links lead to. */
const needsOf = (plan) => [...new Set(plan.records.flatMap((r) => r.fields).filter((f) => f.kind === 'link').map((f) => f.link.split('.')[0]))].filter((m) => m !== plan.name && m !== 'organisation').sort()

/** Reads the whole folder and refuses anything that is not right. @param app an app with every module, to check the plans against */
export function readGallery(folder, app) {
  const read = (kind) => (existsSync(join(folder, kind)) ? readdirSync(join(folder, kind)) : []).filter((f) => f.endsWith('.json')).sort().map((file) => {
    let entry
    try { entry = JSON.parse(readFileSync(join(folder, kind, file), 'utf8')) } catch { throw new Mistake(`${file} is not JSON.`) }
    common(entry, file)
    return entry
  })
  const plans = read('plans').map((entry) => {
    try { readPlan(JSON.stringify(entry), app) } catch (error) { throw new Mistake(`${entry.name}.json: ${error.message}`) }
    return { ...entry, needs: needsOf(entry) }
  })
  const modules = read('modules')
  for (const m of modules) {
    for (const [what, fits] of [['name', /^[a-z][a-z0-9]{1,29}$/], ['title', /^[A-Za-z][A-Za-z0-9 &-]{1,39}$/], ['version', /^\d+\.\d+\.\d+$/], ['foundation', /^\d+\.\d+\.\d+$/], ['source', ADDRESS], ['file', ADDRESS], ['sha256', /^[0-9a-f]{64}$/], ['key', /^[A-Za-z0-9+/=]{40,200}$/]]) {
      if (typeof m[what] !== 'string' || !fits.test(m[what])) throw new Mistake(`${m.name}.json: "${what}" is missing or not right. Make the entry with share-module.`)
    }
    for (const list of ['needs', 'can']) if (!Array.isArray(m[list]) || m[list].some((x) => typeof x !== 'string' || /[<>`]/.test(x))) throw new Mistake(`${m.name}.json: "${list}" is not right. Make the entry with share-module.`)
  }
  const names = [...plans, ...modules].map((e) => e.name)
  for (const name of names) if (names.indexOf(name) !== names.lastIndexOf(name)) throw new Mistake(`Two entries are called ${name}.`)
  return { plans, modules }
}

/** Gets each module from its maker and compares it with its entry. */
export async function checkModules(modules, known, get) {
  for (const entry of modules) {
    const again = entryOf(await get(entry.file), entry, known)
    for (const key of Object.keys(again)) if (JSON.stringify(again[key]) !== JSON.stringify(entry[key])) throw new Mistake(`${entry.name}.json: "${key}" does not say what is in the package. Make the entry again with share-module.`)
  }
}

/** @param bytes the package @param told source, file, by and group */
export function entryOf(bytes, told, known) {
  const found = open(bytes)
  if (!found) throw new Mistake('This is not a module package, or somebody changed it after it was signed.')
  const { name, title, about, version, foundation, needs } = found.manifest
  return { name, title, about, by: told.by, group: told.group, version, foundation, needs, source: told.source, file: told.file, sha256: sha256(bytes), key: found.key, can: abilities(name, found.files, [...new Set([...known, ...needs, name])].sort()) }
}

/** Makes the entry for the gallery from a plan or a package. @returns the file that was written */
export function share({ file, by, group, source, at, to = '.' }, app) {
  const bytes = readFileSync(file)
  let entry
  if (file.endsWith(ENDING)) {
    if (!source || !at) throw new Mistake('Say where people can read the code and where the package lies, such as --source https://github.com/you/workshop --at https://github.com/you/workshop/releases/download/1.0.0/workshop-1.0.0.modulyard.gz')
    entry = entryOf(bytes, { by, group, source, file: at }, settings(app).modules)
  } else {
    const text = bytes.toString('utf8')
    let plan
    try { plan = JSON.parse(text.slice(text.indexOf('{'), text.lastIndexOf('}') + 1)) } catch { throw new Mistake(`${file} is neither a plan nor a module package.`) }
    const { name, title, about, icon, records } = plan
    entry = { name, title, about, icon, by, group, records }
  }
  common(entry, `${entry.name}.json`)
  const made = join(to, `${entry.name}.json`)
  if (existsSync(made)) throw new Mistake(`${made} is there already.`)
  writeFileSync(made, `${JSON.stringify(entry, null, 2)}\n`)
  return { made, kind: file.endsWith(ENDING) ? 'modules' : 'plans' }
}
