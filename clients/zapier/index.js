// The app definition that Zapier runs. See ../README.md for how to put it into your own Zapier account.
const base = (bundle) => String(bundle.authData.url).replace(/\/+$/, '')
const at = (bundle, path) => `${base(bundle)}${path}`
const one = (bundle, type, id) => at(bundle, `/api/records/${encodeURIComponent(type)}/${encodeURIComponent(id)}`)

/** What a step gives on: the values, with the name instead of the number where a field points to another record. */
const flat = ({ id, version, values = {}, labels = {} }) => ({ id, version, ...values, ...Object.fromEntries(Object.entries(labels).map(([k, v]) => [`${k}Name`, v])) })

const types = async (z, bundle) => (await z.request({ url: at(bundle, '/api/records') })).data

const addKey = (request, z, bundle) => {
  if (bundle.authData?.key) request.headers = { ...request.headers, Authorization: `Bearer ${bundle.authData.key}`, Accept: 'application/json' }
  // Our own answers say what is wrong better than a number does.
  request.skipThrowForStatus = true
  return request
}
const explain = (response, z) => {
  if (response.status < 400) return response
  let said = {}
  try { said = JSON.parse(response.content) } catch { /* Not from the app itself. */ }
  const fields = Object.entries(said.fields ?? {}).map(([k, v]) => `${k}: ${v}`)
  const text = [said.detail ?? `The server answered ${response.status}.`, ...fields].join(' ')
  if (response.status === 401) throw new z.errors.Error('This key does not work any more. Connect again with a new one.', 'AuthenticationError', 401)
  throw new z.errors.Error(text, 'Refused', response.status)
}

const KINDS = { WHOLE_NUMBER: 'integer', DECIMAL: 'number', MONEY: 'number', YES_NO: 'boolean', DATE: 'string', MOMENT: 'datetime', LONG_TEXT: 'text' }
const typeField = (may) => async (z, bundle) => [{
  key: 'type', label: 'Records', required: true, altersDynamicFields: true,
  choices: Object.fromEntries((await types(z, bundle)).filter((t) => !may || t[may]).map((t) => [t.key, t.pluralTitle])),
}]
/** The fields of the chosen records. Lines and files are left out, as Zapier has no good way to fill them. */
const valueFields = (needed) => async (z, bundle) => {
  const type = (await types(z, bundle)).find((t) => t.key === bundle.inputData.type)
  return (type?.fields ?? []).filter((f) => !f.readOnly && !['LINES', 'FILE'].includes(f.kind)).map((f) => ({
    key: `v__${f.name}`, label: f.title, required: needed && f.required, type: KINDS[f.kind] ?? 'string',
    ...(f.choices?.length && { choices: Object.fromEntries(f.choices.map((c) => [c.value, c.title])) }),
    ...(f.kind === 'TAGS' && { type: 'string', list: true }),
    ...(f.kind === 'LINK' && { helpText: 'The number of the other record. A "Find a record" step gives it.' }),
    ...(f.kind === 'DATE' && { helpText: 'Such as 2026-03-31.' }),
  }))
}
const typed = (input) => Object.fromEntries(Object.entries(input).filter(([k, v]) => k.startsWith('v__') && v !== undefined && v !== '').map(([k, v]) => [k.slice(3), v]))
const read = async (z, bundle, type, id) => flat((await z.request({ url: one(bundle, type, id) })).data.record)

const heard = {
  key: 'record', noun: 'Record',
  display: { label: 'Record Added or Changed', description: 'Starts when a record is added or changed.' },
  operation: {
    type: 'hook',
    inputFields: [typeField(), { key: 'when', label: 'When', required: true, default: 'CREATED', choices: { CREATED: 'Added', CHANGED: 'Changed', SAVED: 'Added or changed' } }],
    performSubscribe: async (z, bundle) => (await z.request({ url: at(bundle, '/api/hooks'), method: 'POST', body: { name: `Zapier ${bundle.meta?.zap?.id ?? ''}`.trim(), type: bundle.inputData.type, when: bundle.inputData.when, address: bundle.targetUrl } })).data,
    performUnsubscribe: async (z, bundle) => (await z.request({ url: at(bundle, `/api/hooks/${bundle.subscribeData.id}`), method: 'DELETE' })).data ?? {},
    // The message says only which record it is. We read it with the key, so nobody can send us made-up values.
    perform: async (z, bundle) => [await read(z, bundle, bundle.cleanedRequest.type, bundle.cleanedRequest.recordId)],
    performList: async (z, bundle) => {
      const { rows } = (await z.request({ url: at(bundle, `/api/records/${encodeURIComponent(bundle.inputData.type)}/find`), method: 'POST', body: { page: 0, size: 3 } })).data
      return Promise.all(rows.map((r) => read(z, bundle, bundle.inputData.type, r.id)))
    },
    sample: { id: '0197a1b2-0000-7000-8000-000000000000', version: 1, name: 'Example' },
  },
}

const add = {
  key: 'add', noun: 'Record', display: { label: 'Add a Record', description: 'Adds a contact, a task, an order or anything else your key may add.' },
  operation: {
    inputFields: [typeField('canCreate'), valueFields(true)],
    perform: async (z, bundle) => {
      const { id } = (await z.request({ url: at(bundle, `/api/records/${encodeURIComponent(bundle.inputData.type)}`), method: 'POST', body: typed(bundle.inputData) })).data
      return read(z, bundle, bundle.inputData.type, id)
    },
    sample: heard.operation.sample,
  },
}
const change = {
  key: 'change', noun: 'Record', display: { label: 'Change a Record', description: 'Changes some fields of a record. Empty ones stay as they are.' },
  operation: {
    inputFields: [typeField('canEdit'), { key: 'id', label: 'Number of the record', required: true, helpText: 'From an earlier step.' }, valueFields(false)],
    perform: async (z, bundle) => {
      const { type, id } = bundle.inputData
      const { version } = (await z.request({ url: one(bundle, type, id) })).data.record
      await z.request({ url: one(bundle, type, id), method: 'PUT', body: { version, values: typed(bundle.inputData) } })
      return read(z, bundle, type, id)
    },
    sample: heard.operation.sample,
  },
}
const act = {
  key: 'act', noun: 'Step', display: { label: 'Do a Step', description: 'Presses a button of a record, such as Post or Confirm.' },
  operation: {
    inputFields: [typeField('canEdit'), { key: 'id', label: 'Number of the record', required: true, altersDynamicFields: true }, async (z, bundle) => {
      const { type, id } = bundle.inputData
      const actions = type && id ? (await z.request({ url: one(bundle, type, id) })).data.actions : []
      return [{ key: 'action', label: 'Step', required: true, ...(actions.length && { choices: Object.fromEntries(actions.map((a) => [a.key, a.title])) }) }]
    }],
    perform: async (z, bundle) => {
      const { type, id, action } = bundle.inputData
      await z.request({ url: `${one(bundle, type, id)}/actions/${encodeURIComponent(action)}`, method: 'POST' })
      return read(z, bundle, type, id)
    },
    sample: heard.operation.sample,
  },
}
const find = {
  key: 'find', noun: 'Record', display: { label: 'Find a Record', description: 'Finds the first record with these words.' },
  operation: {
    inputFields: [typeField(), { key: 'search', label: 'Words to look for', required: true }],
    perform: async (z, bundle) => {
      const { type, search } = bundle.inputData
      const { rows } = (await z.request({ url: at(bundle, `/api/records/${encodeURIComponent(type)}/find`), method: 'POST', body: { search, page: 0, size: 1 } })).data
      return Promise.all(rows.map((r) => read(z, bundle, type, r.id)))
    },
    sample: heard.operation.sample,
  },
}

let core = '1.0.0'
try { core = require('zapier-platform-core').version } catch { /* Only Zapier's own tools need it. */ }

module.exports = {
  version: require('./package.json').version,
  platformVersion: core,
  authentication: {
    type: 'custom',
    fields: [
      { key: 'url', label: 'Address of your app', required: true, helpText: 'Such as https://app.example.com' },
      { key: 'key', label: 'API key', required: true, type: 'password', helpText: 'Make one under Settings, API keys. It needs a role that may see and change what your Zaps use.' },
    ],
    test: async (z, bundle) => ({ records: (await types(z, bundle)).length }),
    connectionLabel: '{{bundle.authData.url}}',
  },
  beforeRequest: [addKey],
  afterResponse: [explain],
  triggers: { [heard.key]: heard },
  searches: { [find.key]: find },
  creates: { [add.key]: add, [change.key]: change, [act.key]: act },
}
