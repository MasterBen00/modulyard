// Makes PDFs on a server without Docker, with the Chromium and LibreOffice that are installed there.
// It answers at the same addresses as the PDF service that the Docker setup uses, for as much as the app needs.
import { spawn } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import { createServer } from 'node:http'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const port = Number(process.env.PORT ?? 3000)
const pages = new Map()
let last = Promise.resolve()

function run(command, args, seconds) {
  return new Promise((done, failed) => {
    const child = spawn(command, args, { stdio: ['ignore', 'ignore', 'pipe'], detached: true })
    let said = ''
    child.stderr.on('data', (part) => { said = (said + part).slice(-2000) })
    // The whole group, or helpers of the browser would stay behind.
    const late = setTimeout(() => { try { process.kill(-child.pid, 'SIGKILL') } catch { /* gone already */ } }, seconds * 1000)
    child.on('error', (error) => { clearTimeout(late); failed(error) })
    child.on('close', (code) => { clearTimeout(late); code === 0 ? done() : failed(new Error(`${command} stopped with ${code}: ${said}`)) })
  })
}

// The page is given over http and not as a file, so that nothing in it can read files of the server.
async function fromHtml(file, folder) {
  const id = randomUUID()
  pages.set(id, Buffer.from(await file.arrayBuffer()))
  try {
    await run(process.env.CHROMIUM ?? 'chromium', ['--headless', '--disable-gpu', '--no-first-run', '--no-pdf-header-footer', `--user-data-dir=${join(folder, 'browser')}`,
      '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1', `--print-to-pdf=${join(folder, 'out.pdf')}`, `http://127.0.0.1:${port}/page/${id}`], 25)
    return await readFile(join(folder, 'out.pdf'))
  } finally { pages.delete(id) }
}

async function fromOffice(file, folder) {
  const kind = /\.([a-z0-9]{1,5})$/i.exec(file.name)?.[1] ?? 'bin'
  await writeFile(join(folder, `document.${kind}`), Buffer.from(await file.arrayBuffer()))
  await run('soffice', [`-env:UserInstallation=file://${join(folder, 'office')}`, '--headless', '--convert-to', 'pdf', '--outdir', folder, join(folder, `document.${kind}`)], 50)
  return readFile(join(folder, 'document.pdf'))
}

const makers = { '/forms/chromium/convert/html': fromHtml, '/forms/libreoffice/convert': fromOffice }

async function make(maker, body, type) {
  const file = (await new Response(body, { headers: { 'Content-Type': type } }).formData()).get('files')
  const folder = await mkdtemp(join(tmpdir(), 'pdf-'))
  try { return await maker(file, folder) } finally { await rm(folder, { recursive: true, force: true, maxRetries: 3 }) }
}

createServer(async (request, response) => {
  const answer = (status, content = '', type = 'text/plain') => response.writeHead(status, { 'Content-Type': type }).end(content)
  if (request.url === '/health') return answer(200, 'ok')
  const page = pages.get(request.url.slice('/page/'.length))
  if (request.method === 'GET') return page ? answer(200, page, 'text/html; charset=utf-8') : answer(404)
  const maker = makers[request.url]
  if (!maker) return answer(404)
  try {
    const parts = []
    for await (const part of request) parts.push(part)
    // One at a time, so that many at once do not fill the memory.
    const mine = last.then(() => make(maker, Buffer.concat(parts), request.headers['content-type']))
    last = mine.catch(() => {})
    answer(200, await mine, 'application/pdf')
  } catch (error) {
    console.error(error.message)
    answer(422, 'No PDF could be made of this.')
  }
}).listen(port, '127.0.0.1')
