// Runs the Zapier and n8n parts against a small stand-in of the app, without either of them installed.
import assert from 'node:assert/strict'
import { createHmac } from 'node:crypto'
import { createServer } from 'node:http'
import { createRequire } from 'node:module'
import { after, before, test } from 'node:test'

const require = createRequire(import.meta.url)
const zapier = require('./zapier/index.js')
const { Modulyard } = require('./n8n/nodes/Modulyard/Modulyard.node.js')
const { ModulyardTrigger } = require('./n8n/nodes/ModulyardTrigger/ModulyardTrigger.node.js')

const seen = []
const contact = { id: 'one', version: 3, values: { name: 'Ada', companyId: 'c' }, labels: { companyId: 'Paper Ltd' } }
const TYPES = [{ key: 'contacts.contact', pluralTitle: 'Contacts', canCreate: true, canEdit: true, fields: [{ name: 'name', title: 'Name', kind: 'TEXT', required: true }, { name: 'kind', title: 'Kind', kind: 'CHOICE', choices: [{ value: 'PERSON', title: 'Person' }] }, { name: 'number', title: 'Number', kind: 'TEXT', readOnly: true }] }, { key: 'x.y', pluralTitle: 'Only to look at', fields: [] }]
const server = createServer(async (request, response) => {
  let body = ''
  for await (const part of request) body += part
  seen.push({ method: request.method, url: request.url, key: request.headers.authorization, body: body && JSON.parse(body) })
  const say = (status, value) => { response.writeHead(status, { 'Content-Type': 'application/json' }); response.end(value === undefined ? '' : JSON.stringify(value)) }
  if (request.url === '/api/records') return say(200, TYPES)
  if (request.url === '/api/hooks') return say(200, { id: 'h1', secret: 'mys_test' })
  if (request.url.startsWith('/api/hooks/')) return say(200, {})
  if (request.url.endsWith('/find')) return say(200, { total: 1, rows: [contact] })
  if (request.method === 'POST' && body.includes('"bad"')) return say(422, { detail: 'Look at the marked fields.', fields: { name: 'Give it a name.' } })
  if (request.method === 'POST') return say(200, { id: 'one' })
  if (request.method === 'PUT') return say(200)
  return say(200, { record: contact, actions: [{ key: 'post', title: 'Post' }] })
})
let url
before(async () => { await new Promise((done) => server.listen(0, '127.0.0.1', done)); url = `http://127.0.0.1:${server.address().port}` })
after(() => server.close())

const z = {
  errors: { Error: class extends Error { constructor(message, kind, status) { super(message); Object.assign(this, { kind, status }) } } },
  bundle: null,
  async request(options) {
    const asked = zapier.beforeRequest.reduce((r, f) => f(r, z, z.bundle), { method: 'GET', headers: {}, ...options })
    const answer = await fetch(asked.url, { method: asked.method, headers: { ...asked.headers, 'Content-Type': 'application/json' }, body: asked.body && JSON.stringify(asked.body) })
    const content = await answer.text()
    return zapier.afterResponse.reduce((r, f) => f(r, z), { status: answer.status, content, data: content ? JSON.parse(content) : undefined })
  },
}
const bundle = (more) => (z.bundle = { authData: { url: `${url}/`, key: 'mk_test' }, inputData: {}, ...more })
const fields = async (list, b) => (await Promise.all(list.map((f) => (typeof f === 'function' ? f(z, b) : [f])))).flat()

test('Zapier: fills its forms from the app', async () => {
  const b = bundle({ inputData: { type: 'contacts.contact' } })
  assert.deepEqual(await zapier.authentication.test(z, b), { records: 2 })
  const form = await fields(zapier.creates.add.operation.inputFields, b)
  assert.deepEqual(form.map((f) => [f.key, f.required]), [['type', true], ['v__name', true], ['v__kind', undefined]])
  assert.deepEqual(form[0].choices, { 'contacts.contact': 'Contacts' })
  assert.deepEqual(form[2].choices, { PERSON: 'Person' })
})

test('Zapier: hears, adds, changes and finds', async () => {
  const hook = zapier.triggers.record.operation
  const b = bundle({ inputData: { type: 'contacts.contact', when: 'CREATED' }, targetUrl: 'https://hooks.zapier.test/1' })
  b.subscribeData = await hook.performSubscribe(z, b)
  assert.deepEqual(seen.at(-1).body, { name: 'Zapier', type: 'contacts.contact', when: 'CREATED', address: 'https://hooks.zapier.test/1' })
  b.cleanedRequest = { type: 'contacts.contact', recordId: 'one' }
  assert.deepEqual(await hook.perform(z, b), [{ id: 'one', version: 3, name: 'Ada', companyId: 'c', companyIdName: 'Paper Ltd' }])
  assert.equal((await hook.performList(z, b)).length, 1)
  await hook.performUnsubscribe(z, b)
  assert.deepEqual([seen.at(-1).method, seen.at(-1).url, seen.at(-1).key], ['DELETE', '/api/hooks/h1', 'Bearer mk_test'])
  await zapier.creates.change.operation.perform(z, bundle({ inputData: { type: 'contacts.contact', id: 'one', v__name: 'Ada L', v__kind: '' } }))
  assert.deepEqual(seen.at(-2).body, { version: 3, values: { name: 'Ada L' } })
  assert.equal((await zapier.searches.find.operation.perform(z, bundle({ inputData: { type: 'contacts.contact', search: 'ada' } })))[0].name, 'Ada')
  assert.equal((await fields(zapier.creates.act.operation.inputFields, bundle({ inputData: { type: 'contacts.contact', id: 'one' } }))).at(-1).choices.post, 'Post')
  await assert.rejects(zapier.creates.add.operation.perform(z, bundle({ inputData: { type: 'contacts.contact', v__name: 'bad' } })), /Look at the marked fields\. name: Give it a name\./)
})

/** The part of n8n that a node sees. */
const n8n = (parameters, more = {}) => ({
  getInputData: () => [{ json: {} }], getNodeParameter: (name) => parameters[name], getCredentials: async () => ({ url, key: 'mk_test' }), continueOnFail: () => false,
  helpers: { httpRequestWithAuthentication: async (name, o) => { const a = await fetch(o.url, { method: o.method, headers: { Authorization: 'Bearer mk_test', 'Content-Type': 'application/json' }, body: o.body && JSON.stringify(o.body) }); const t = await a.text(); if (!a.ok) throw new Error(t); return t ? JSON.parse(t) : undefined } },
  ...more,
})

test('n8n: the node finds, adds and changes', async () => {
  const node = new Modulyard()
  assert.deepEqual((await node.methods.loadOptions.getTypes.call(n8n({}))).map((t) => t.value), ['contacts.contact', 'x.y'])
  const run = async (parameters) => (await node.execute.call(n8n({ type: 'contacts.contact', ...parameters })))[0]
  assert.equal((await run({ operation: 'find', limit: 5, filters: '[]' }))[0].json.name, 'Ada')
  assert.equal((await run({ operation: 'add', values: '{"name":"Ada"}' }))[0].json.id, 'one')
  await run({ operation: 'change', id: 'one', values: { name: 'B' } })
  assert.deepEqual(seen.at(-2).body, { version: 3, values: { name: 'B' } })
  await run({ operation: 'act', id: 'one', action: 'post' })
  assert.equal(seen.at(-2).url, '/api/records/contacts.contact/one/actions/post')
})

test('n8n: the trigger starts, checks the signature and stops', async () => {
  const kept = {}
  const node = new ModulyardTrigger()
  const about = { getWorkflowStaticData: () => kept, getWorkflow: () => ({ name: 'Flow' }), getNodeWebhookUrl: () => 'https://n8n.test/w' }
  const hooks = node.webhookMethods.default
  const at = n8n({ type: 'contacts.contact', when: 'SAVED' }, about)
  assert.equal(await hooks.checkExists.call(at), false)
  await hooks.create.call(at)
  assert.equal(kept.secret, 'mys_test')
  const body = Buffer.from('{"type":"contacts.contact","recordId":"one"}'), time = String(Math.floor(Date.now() / 1000))
  const come = (signature) => { let status = 200; return node.webhook.call(n8n({}, { ...about, getRequestObject: () => ({ rawBody: body }), getHeaderData: () => ({ 'x-modulyard-time': time, 'x-modulyard-signature': signature }), getResponseObject: () => ({ status: (s) => { status = s; return { send() {} } } }) })).then((r) => ({ ...r, status })) }
  const right = createHmac('sha256', 'mys_test').update(`${time}.${body}`).digest('hex')
  assert.equal((await come(right)).workflowData[0][0].json.name, 'Ada')
  assert.equal((await come('0'.repeat(64))).status, 401)
  await hooks.delete.call(at)
  assert.deepEqual(kept, {})
})
