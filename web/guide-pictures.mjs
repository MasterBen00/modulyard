import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { chromium } from '@playwright/test'

// Run with WEB_URL and SAMPLE_PASSWORD against an app with sample data.
// Pass kit keys as arguments, or omit them to capture every kit.
const manifest = new URL('../docs/kits/pictures.json', import.meta.url)
const output = new URL('../docs/kits/images/', import.meta.url)
const baseURL = process.env.WEB_URL ?? 'http://localhost:8088'
const options = { baseURL, viewport: { width: 1280, height: 800 }, deviceScaleFactor: 1, colorScheme: 'light' }
const timeout = 15_000
const fileName = ({ kit, name }) => `${kit}-${name}.webp`
const localPath = (path) => typeof path === 'string' && /^\/(?![\\/])/.test(path) && new URL(path, baseURL).origin === new URL(baseURL).origin

async function visit(page, path) {
  if (!localPath(path)) throw new Error(`Expected an app path, got ${path}`)
  const response = await page.goto(path, { waitUntil: 'domcontentloaded', timeout })
  if (response && !response.ok()) throw new Error(`${path} returned HTTP ${response.status()}`)
}

async function api(page, path, data) {
  const headers = { Accept: 'application/json' }
  if (data !== undefined) {
    const token = (await page.context().cookies(baseURL)).find(({ name }) => name === 'XSRF-TOKEN')?.value
    if (!token) throw new Error('No request token after sign-in')
    headers['X-XSRF-TOKEN'] = token
  }
  const response = await page.request.fetch(path, { method: data === undefined ? 'GET' : 'POST', data, headers, timeout })
  if (!response.ok()) throw new Error(`${path} returned HTTP ${response.status()}`)
  const body = await response.text()
  return body ? JSON.parse(body) : undefined
}

async function signIn(browser, company, password) {
  const context = await browser.newContext(options)
  try {
    const page = await context.newPage()
    page.setDefaultTimeout(timeout)
    await visit(page, '/sign-in')
    await page.getByLabel('Email').fill('owner@modulyard.test')
    await page.getByLabel('Password').fill(password)
    await page.getByRole('button', { name: 'Sign in', exact: true }).click()
    await page.waitForURL((url) => url.pathname !== '/sign-in')
    const { me } = await api(page, '/api/auth/start')
    const sample = me?.companies.find(({ name }) => name === company)
    if (!sample) throw new Error(`Sample company ${company} is missing from the owner's companies`)
    if (me.companyId !== sample.id) await api(page, '/api/companies/choose', { companyId: sample.id })
    const selected = await api(page, '/api/auth/start')
    if (selected.me?.companyId !== sample.id) throw new Error(`Could not select ${company}`)
    return await context.storageState()
  } finally {
    await context.close()
  }
}

function watchRequests(page) {
  const pending = new Set()
  let activity = Date.now()
  const done = (request) => {
    if (pending.delete(request)) activity = Date.now()
  }
  page.on('request', (request) => {
    // Live notifications keep their connection open while the page is ready to use.
    if (['eventsource', 'websocket'].includes(request.resourceType())) return
    pending.add(request)
    activity = Date.now()
  })
  page.on('requestfinished', done)
  page.on('requestfailed', done)
  return async () => {
    activity = Date.now()
    const deadline = activity + timeout
    while (pending.size || Date.now() - activity < 500) {
      if (Date.now() >= deadline) throw new Error('Page requests did not settle within 15 seconds')
      await new Promise((resolve) => setTimeout(resolve, 50))
    }
  }
}

async function stepOn(page, step) {
  if (step.open) {
    const type = encodeURIComponent(step.open)
    const { field, value } = step.where
    const { rows } = await api(page, `/api/records/${type}/find`, {
      filters: [{ field, operator: 'is', value }], size: 1,
    })
    if (!rows.length) throw new Error(`No ${step.open} record with ${field} = ${JSON.stringify(value)}`)
    await visit(page, `/r/${type}/${encodeURIComponent(rows[0].id)}`)
  } else if (step.click) {
    await page.getByRole(step.click.role, { name: step.click.name, exact: true }).click()
  } else if (step.wait) {
    await page.getByText(step.wait, { exact: true }).first().waitFor({ state: 'visible' })
  } else {
    throw new Error(`Unknown picture step ${JSON.stringify(step)}`)
  }
}

async function capture(browser, state, picture) {
  const context = await browser.newContext({ ...options, storageState: state })
  try {
    await context.addInitScript(() => localStorage.setItem('theme', 'light'))
    const page = await context.newPage()
    page.setDefaultTimeout(timeout)
    const quiet = watchRequests(page)
    const errors = []
    page.on('pageerror', (error) => errors.push(error.message))
    page.on('response', (response) => {
      const { pathname } = new URL(response.url())
      if (pathname.startsWith('/api/') && response.status() >= 400) errors.push(`${pathname} returned HTTP ${response.status()}`)
    })
    await visit(page, picture.path)
    await page.getByRole('main').waitFor({ state: 'visible' })
    for (const step of picture.steps) {
      await stepOn(page, step)
      await quiet()
    }
    await quiet()
    if (new URL(page.url()).pathname === '/sign-in') throw new Error('The app asked to sign in again')
    if (await page.getByRole('heading', { name: 'Page not found', exact: true }).isVisible()) throw new Error(`Page not found at ${new URL(page.url()).pathname}`)
    if (errors.length) throw new Error(errors.join('; '))
    const png = await page.screenshot({ animations: 'disabled', timeout })
    const encoded = await page.evaluate(async (base64) => {
      const image = new Image()
      image.src = `data:image/png;base64,${base64}`
      await image.decode()
      const canvas = document.createElement('canvas')
      canvas.width = image.width
      canvas.height = image.height
      canvas.getContext('2d').drawImage(image, 0, 0)
      return canvas.toDataURL('image/webp', 0.72)
    }, png.toString('base64'))
    const prefix = 'data:image/webp;base64,'
    if (!encoded.startsWith(prefix)) throw new Error('Browser could not encode WebP')
    await writeFile(new URL(fileName(picture), output), Buffer.from(encoded.slice(prefix.length), 'base64'))
  } finally {
    await context.close()
  }
}

async function run() {
  const pictures = JSON.parse(await readFile(manifest, 'utf8'))
  const keys = process.argv.slice(2)
  const known = new Set(pictures.map(({ kit }) => kit))
  const unknown = keys.filter((key) => !known.has(key))
  if (unknown.length) throw new Error(`Unknown kit: ${unknown.join(', ')}`)
  const selected = keys.length ? pictures.filter(({ kit }) => keys.includes(kit)) : pictures
  for (const { kit, name } of selected) {
    if (![kit, name].every((part) => /^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(part))) throw new Error(`Invalid picture name: ${kit}-${name}`)
  }
  const password = process.env.SAMPLE_PASSWORD
  if (!password) throw new Error('Set SAMPLE_PASSWORD to the password for the sample owner')
  const failures = new Map()
  const reportFailure = (picture, error) => failures.set(fileName(picture), String(error.message ?? error))
  await mkdir(output, { recursive: true })
  const browser = await chromium.launch()
  try {
    const states = new Map()
    for (const company of new Set(selected.map((picture) => picture.company))) {
      try {
        states.set(company, await signIn(browser, company, password))
      } catch (error) {
        for (const picture of selected.filter((item) => item.company === company)) reportFailure(picture, error)
      }
    }
    const queue = selected.filter(({ company }) => states.has(company))
    async function worker() {
      for (let picture = queue.shift(); picture; picture = queue.shift()) {
        try {
          await capture(browser, states.get(picture.company), picture)
          console.log(`Saved ${fileName(picture)}`)
        } catch (error) {
          reportFailure(picture, error)
        }
      }
    }
    await Promise.all(Array.from({ length: Math.min(6, queue.length) }, worker))
  } finally {
    await browser.close()
  }
  console.log(`Saved ${selected.length - failures.size} of ${selected.length} pictures.`)
  for (const [name, reason] of failures) console.error(`${name}: ${reason}`)
  if (failures.size) process.exitCode = 1
}

run().catch((error) => {
  console.error(error.message ?? error)
  process.exitCode = 1
})
