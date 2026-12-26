import assert from 'node:assert/strict'
import { createHmac } from 'node:crypto'
import { createServer } from 'node:http'
import { after, before, test } from 'node:test'
import { connect, Problem, verify } from './index.js'

const seen = []
let busy = 0
const server = createServer(async (request, response) => {
  let body = ''
  for await (const part of request) body += part
  seen.push({ method: request.method, url: request.url, key: request.headers.authorization, body })
  const say = (status, value, headers) => { response.writeHead(status, { 'Content-Type': 'application/json', ...headers }); response.end(value === undefined ? '' : JSON.stringify(value)) }
  if (busy-- > 0) return say(429, {}, { 'Retry-After': '0.01' })
  if (request.url.endsWith('/find')) { const { page } = JSON.parse(body); return say(200, { total: 201, rows: Array.from({ length: page ? 1 : 200 }, (_, i) => ({ id: `${page}-${i}` })) }) }
  if (request.url.endsWith('/bad')) return say(422, { detail: 'Look at the marked fields.', fields: { name: 'Give it a name.' } })
  if (request.method === 'PUT') return say(200)
  return say(200, request.method === 'POST' ? { id: 'new' } : { record: { id: 'one', version: 3 } })
})
let app
before(async () => { await new Promise((done) => server.listen(0, done)); app = connect({ url: `http://localhost:${server.address().port}/`, key: 'mk_test' }) })
after(() => server.close())

test('reads, adds and changes records with the key', async () => {
  const contacts = app.records('contacts.contact')
  assert.equal((await contacts.get('one')).version, 3)
  assert.equal(await contacts.add({ name: 'Ada' }), 'new')
  assert.equal(await contacts.change('one', 3, { name: 'Ada L' }), undefined)
  assert.deepEqual(seen.at(-1), { method: 'PUT', url: '/api/records/contacts.contact/one', key: 'Bearer mk_test', body: '{"version":3,"values":{"name":"Ada L"}}' })
  let count = 0
  for await (const row of contacts.all()) { assert.ok(row.id); count++ }
  assert.equal(count, 201)
  assert.equal(await contacts.attach('one', 'a.txt', 'hello'), 'new')
  assert.match(seen.at(-1).body, /filename="a\.txt"[\s\S]*hello/)
})

test('waits when asked to, and says what is wrong', async () => {
  busy = 2
  assert.equal((await app.records('x').get('one')).id, 'one')
  await assert.rejects(app.call('GET', '/api/m/shop/bad'), (e) => e instanceof Problem && e.status === 422 && e.fields.name === 'Give it a name.')
})

test('a message is only true with the right signature, and for five minutes', async () => {
  const now = Date.now(), time = String(Math.floor(now / 1000)), body = '{"id":1}'
  const headers = { 'x-modulyard-time': time, 'x-modulyard-signature': createHmac('sha256', 'secret').update(`${time}.${body}`).digest('hex') }
  assert.equal(await verify({ secret: 'secret', body, headers, now }), true)
  assert.equal(await verify({ secret: 'secret', body, headers: new Headers(headers), now }), true)
  assert.equal(await verify({ secret: 'other', body, headers, now }), false)
  assert.equal(await verify({ secret: 'secret', body: body + ' ', headers, now }), false)
  assert.equal(await verify({ secret: 'secret', body, headers, now: now + 400_000 }), false)
  assert.equal(await verify({ secret: 'secret', body, headers: {}, now }), false)
})
