// Fetches the modules that a change puts in the gallery, and compares each with its entry. Nothing of them is run.
// node cli/check-gallery.mjs gallery/modules/workshop.json ...
import { basename, dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { checkModules, readGallery } from './gallery.mjs'
import { settings } from './modulyard.mjs'
import { readAt } from './packages.mjs'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const names = process.argv.slice(2).filter((f) => f.endsWith('.json')).map((f) => basename(f, '.json'))
const modules = readGallery(join(root, 'gallery'), root).modules.filter((m) => names.includes(m.name))
await checkModules(modules, settings(root).modules, (file) => readAt('', file))
console.log(`${modules.length} checked.`)
