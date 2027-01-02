// Makes a module from a description in plain words. An AI writes a plan, never code. The plan is checked here, the person sees it,
// and the same generator as always writes the files. So whatever the AI answers, no text of its own can become a program.
import { spawnSync } from 'node:child_process'
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { pathToFileURL } from 'node:url'
import { createModule, createRecord, KINDS, Mistake, readFields, settings, snake, splitSteps } from './modulyard.mjs'

const MOST_RECORDS = 8, MOST_FIELDS = 20
const SDK = '1.25.0', MODEL = 'claude-opus-5-6'
const TITLE = /^[A-Za-z][A-Za-z0-9 ]{1,39}$/

const javaOf = (app, folder) => (existsSync(folder) ? readdirSync(folder, { recursive: true }) : []).filter((f) => /src[\\/]main[\\/].*\.java$/.test(f)).map((f) => readFileSync(join(folder, f), 'utf8'))

/** What is there already: the records a field can link to, and the number series that are taken. */
export function surroundings(app) {
  const { modules, own } = settings(app)
  const links = new Map(), series = new Set()
  for (const module of ['organisation', ...modules, ...own]) {
    const folder = module === 'organisation' ? join(app, 'backend', 'platform') : join(app, 'backend', 'modules', module)
    for (const java of javaOf(app, folder)) {
      for (const [, prefix] of java.matchAll(/new NumberSeries\("([^"]+)"/g)) series.add(prefix)
      for (const [, key, title] of java.matchAll(/(?:new RecordType|RecordType\.forSetUp)\(\s*[^",]*?(?:"([a-z]+\.[a-z_]+)"|[A-Za-z.]+)\s*,\s*"([^"]+)"/g)) if (key) links.set(key, title)
      for (const [, key] of java.matchAll(/public static final String [A-Z_]+ = "([a-z]+\.[a-z_]+)"/g)) if (!links.has(key) && key.startsWith(`${module}.`)) links.set(key, key.split('.')[1].replaceAll('_', ' '))
    }
  }
  return { links, series, modules: [...modules, ...own] }
}

const text = { type: 'string' }, texts = { type: 'array', items: text }
const shape = (properties) => ({ type: 'object', properties, required: Object.keys(properties), additionalProperties: false })
export const SHAPE = shape({
  name: text, title: text, about: text, icon: text,
  records: { type: 'array', items: shape({
    title: text, plural: text, number: text, icon: text, steps: texts,
    fields: { type: 'array', items: shape({ title: text, kind: { type: 'string', enum: [...Object.keys(KINDS), 'choice', 'link'] }, required: { type: 'boolean' }, choices: texts, link: text }) },
  }) },
})

const EXAMPLE = {
  name: 'workshop', title: 'Workshop', about: 'Repairs from the counter to the customer.', icon: 'wrench',
  records: [
    { title: 'Bench', plural: 'Benches', number: '', icon: 'table', steps: [], fields: [{ title: 'Place', kind: 'choice', required: false, choices: ['Front', 'Back'], link: '' }] },
    { title: 'Repair job', plural: 'Repair jobs', number: 'JOB', icon: 'hammer', steps: ['New', 'Start work: In work', 'Finish: Done'], fields: [
      { title: 'Customer', kind: 'link', required: true, choices: [], link: 'contacts.contact' }, { title: 'Bench', kind: 'link', required: false, choices: [], link: 'workshop.bench' },
      { title: 'Promised on', kind: 'date', required: false, choices: [], link: '' }, { title: 'Price', kind: 'money', required: false, choices: [], link: '' }] },
  ],
}

/** The question for the AI. It is also what a person can paste into any AI chat. */
export function question(wish, app) {
  const { links, series, modules } = surroundings(app)
  return `Plan a module for a business app. Answer with one JSON object and nothing else.

What the person wants:
<wish>
${wish.replaceAll('</wish>', '')}
</wish>

A module holds records, such as "Repair job". Each record gets a list, a form, search, rights, comments, files, history, export and an API by itself, so plan none of these. Plan what the business really needs, and no more: usually 2 to 5 records.

The JSON looks like this example:
${JSON.stringify(EXAMPLE, null, 1)}

Rules:
- "name": one short word of small letters a to z that is not in use yet. In use: ${modules.join(', ')}.
- Titles, choices and steps: English letters, digits and spaces only, and they start with a letter. Like "Parking space", not "ParkingSpace".
- Every record has a field "Name" already, which people must fill in. It also has an owner, comments, files and the day it was made. Do not plan these.
- "kind" is one of: ${Object.keys(KINDS).join(', ')}, choice, link. "money" is for amounts, "moment" for a day with its time, "tags" for several short words, "file" for a photo or document. "choices" is for choice only and has at least two. "link" is for link only.
- A link leads to a record of this plan, written as name.record_title in small letters with _ for spaces, or to one that is there already (below). Put a record before the ones that link to it. No circles.
- "number": two to five capital letters when papers of this kind are numbered, such as JOB for JOB-2027-0001. Otherwise "". Taken: ${[...series].sort().join(', ') || 'none'}.
- "steps": for work that goes one way, from the first step to the last. The first is only a name. Each later one is "what the button says: name of the step". Otherwise []. What changes back and forth, such as free and taken, is a choice field instead. A record with steps has no field called State.
- "required": true only when the record makes no sense without it.
- "icon": a name from lucide.dev, such as car.
- At most ${MOST_RECORDS} records, and ${MOST_FIELDS} fields each.

Records that are there already:
${[...links].map(([key, title]) => `${key} (${title})`).join(', ')}
`
}

/** Reads and checks what the AI answered. Nothing is written here. @returns the plan, ready for the generator */
export function readPlan(answer, app) {
  const from = answer.indexOf('{'), to = answer.lastIndexOf('}')
  let plan
  try { plan = JSON.parse(answer.slice(from, to + 1)) } catch { throw new Mistake('This is not a plan. It must be one JSON object, from { to }.') }
  const { links, series, modules } = surroundings(app)
  const words = (value, what) => {
    if (typeof value !== 'string' || !TITLE.test(value.trim())) throw new Mistake(`${what} must be 2 to 40 letters, digits and spaces, and start with a letter. It is ${JSON.stringify(value)}.`)
    return value.trim()
  }
  const icons = join(app, 'web', 'node_modules', '@iconify-json', 'lucide', 'icons.json')
  const known = existsSync(icons) ? JSON.parse(readFileSync(icons, 'utf8')) : null
  const icon = (name) => (typeof name === 'string' && /^[a-z][a-z0-9-]{1,40}$/.test(name) && (!known || known.icons[name] || known.aliases?.[name]) ? name : 'box')
  const name = typeof plan.name === 'string' ? plan.name.trim() : ''
  if (!/^[a-z][a-z0-9]{1,29}$/.test(name)) throw new Mistake(`"name" must be one word of small letters. It is ${JSON.stringify(plan.name)}.`)
  if (modules.includes(name)) throw new Mistake(`There is already a module called ${name}.`)
  if (!Array.isArray(plan.records) || !plan.records.length || plan.records.length > MOST_RECORDS) throw new Mistake(`A plan has 1 to ${MOST_RECORDS} records.`)
  const samples = new Map(), notes = []
  const records = plan.records.map((r) => {
    const title = words(r?.title, 'The title of a record'), key = `${name}.${snake(title)}`
    if (samples.has(key)) throw new Mistake(`"${title}" is there twice.`)
    const number = typeof r.number === 'string' ? r.number.trim() : ''
    if (number && (!/^[A-Z]{2,5}$/.test(number) || series.has(number))) throw new Mistake(`The number of "${title}" must be two to five capital letters that are not taken. It is ${JSON.stringify(number)}.`)
    if (number) series.add(number)
    const steps = (Array.isArray(r.steps) ? r.steps : []).map(String).join('|')
    splitSteps(steps)
    if (!Array.isArray(r.fields) || r.fields.length > MOST_FIELDS) throw new Mistake(`"${title}" can have at most ${MOST_FIELDS} fields.`)
    const fields = r.fields.map((f) => {
      const field = words(f?.title, `A field of "${title}"`)
      if (!Object.hasOwn(KINDS, f.kind) && f.kind !== 'choice' && f.kind !== 'link') throw new Mistake(`"${f.kind}" is not a kind of field.`)
      let inside = '', required = f.required === true
      if (f.kind === 'choice') inside = `(${(Array.isArray(f.choices) ? f.choices : []).map((c) => words(c, `A choice of "${field}"`)).join('|')})`
      if (f.kind === 'link') {
        if (!links.has(f.link) && !samples.has(f.link)) throw new Mistake(`"${field}" of "${title}" links to ${JSON.stringify(f.link)}, which is not there. A record comes before the ones that link to it.`)
        inside = `(${f.link})`
        // The tests need an example of everything that must be filled in, and only know how to make these.
        if (required && !samples.has(f.link) && f.link !== 'contacts.contact') { required = false; notes.push(`"${field}" of "${title}" may stay empty. To ask for it, add asRequired() in the code.`) }
      }
      if (f.kind === 'file' && required) { required = false; notes.push(`"${field}" of "${title}" may stay empty. To ask for it, add asRequired() in the code.`) }
      return `${field}:${f.kind}${inside}${required ? '!' : ''}`
    }).join(', ')
    // Everything the generator would refuse later is refused now, before the first file is written.
    const must = readFields(fields, [...modules, name], samples).filter((f) => f.required)
    for (const own of [number && 'number', steps && 'state'].filter(Boolean)) if (fields && readFields(fields, [...modules, name], samples).some((f) => f.column === own)) throw new Mistake(`The field "${own}" of "${title}" is made for you. Leave it out.`)
    if (must.length > 8) throw new Mistake(`"${title}" has too many fields that must be filled in. Eight are enough.`)
    samples.set(key, `add(owner, "${key}", Map.of("name", "First"${must.map((f) => `, "${f.name}", ${f.sample}`).join('')}))`)
    return { record: title, plural: words(r.plural, `The plural of "${title}"`), number, steps, fields, icon: icon(r.icon) }
  })
  return { name, title: words(plan.title, 'The title'), about: typeof plan.about === 'string' ? plan.about.replace(/\s+/g, ' ').slice(0, 300) : '', icon: icon(plan.icon), records, samples, notes }
}

export function showPlan(plan) {
  const lines = [`${plan.title}. ${plan.about}`]
  for (const r of plan.records) {
    lines.push('', `  ${r.plural}${r.number ? `, numbered ${r.number}-...` : ''}`)
    for (const f of r.fields.split(/, (?![^(]*\))/).filter(Boolean)) {
      const [title, kind] = f.split(/:(.+)/)
      lines.push(`    ${title.padEnd(24)} ${kind.replace('!', ', must be filled in').replaceAll('|', ', ')}`)
    }
    if (r.steps) lines.push(`    ${'Steps'.padEnd(24)} ${splitSteps(r.steps).map((s) => s.title).join(' > ')}`)
  }
  return [...lines, ...(plan.notes.length ? ['', ...plan.notes] : [])].join('\n')
}

export function makePlanned(plan, app) {
  const [first, ...others] = plan.records
  const made = createModule({ name: plan.name, title: plan.title, moduleIcon: plan.icon, samples: plan.samples, ...first }, app)
  for (const record of others) createRecord({ module: plan.name, samples: plan.samples, ...record }, app)
  return made
}

/** Asks Claude with the person's own key. Anthropic's package is not part of the app, so it is fetched into a folder for temporary files, once. */
async function claude() {
  const folder = join(tmpdir(), `modulyard-anthropic-${SDK}`), entry = join(folder, 'node_modules', '@anthropic-ai', 'sdk', 'index.mjs')
  if (!existsSync(entry)) {
    console.log('Getting the package that talks to Claude ...')
    const got = spawnSync(`npm install --no-audit --no-fund --ignore-scripts --prefix "${folder}" @anthropic-ai/sdk@${SDK}`, { shell: true, encoding: 'utf8' })
    if (!existsSync(entry)) throw new Mistake(`The package could not be fetched. ${got.stderr}`)
  }
  const { default: Anthropic } = await import(pathToFileURL(entry).href)
  return new Anthropic()
}

export async function askClaude(wish, app) {
  const client = await claude()
  const messages = [{ role: 'user', content: question(wish, app) }]
  for (let again = 0; ; again++) {
    let answer
    try {
      answer = await client.beta.messages.stream({
        model: MODEL, max_tokens: 16_000, betas: ['server-side-fallback-2026-07-01'], fallbacks: 'default',
        output_config: { effort: 'medium', format: { type: 'json_schema', schema: SHAPE } }, messages,
      }).finalMessage()
    } catch (error) {
      if (error.status === 401 || error.status === 403) throw new Mistake('Claude did not accept your key. Check ANTHROPIC_API_KEY.')
      throw new Mistake(`Claude did not answer. ${error.message}`)
    }
    if (answer.stop_reason === 'refusal') throw new Mistake('Claude did not want to answer this. Describe the module in other words.')
    const said = answer.content.filter((b) => b.type === 'text').map((b) => b.text).join('')
    try {
      if (answer.stop_reason !== 'end_turn') throw new Mistake('The answer was not complete.')
      return readPlan(said, app)
    } catch (error) {
      if (!(error instanceof Mistake) || again === 2) throw error
      console.log(`The plan has a mistake, asking again. ${error.message}`)
      messages.push({ role: 'assistant', content: answer.content }, { role: 'user', content: `This plan cannot be used: ${error.message} Answer with the whole corrected JSON.` })
    }
  }
}

/** For people without a key: a file to paste into any AI chat. */
export function writeQuestion(wish, app, file) {
  writeFileSync(file, question(wish, app))
  return file
}
