const { ask, at, flat, read, getTypes, typeField } = require('../shared.js')

const only = (...operation) => ({ show: { operation } })

class Modulyard {
  description = {
    displayName: 'Modulyard', name: 'modulyard', icon: 'fa:cubes', group: ['transform'], version: 1, subtitle: '={{$parameter["operation"] + ": " + $parameter["type"]}}',
    description: 'Find, add and change records of your Modulyard app', defaults: { name: 'Modulyard' }, inputs: ['main'], outputs: ['main'], usableAsTool: true,
    credentials: [{ name: 'modulyardApi', required: true }],
    properties: [
      { displayName: 'Operation', name: 'operation', type: 'options', noDataExpression: true, default: 'find', options: [
        { name: 'Add', value: 'add', action: 'Add a record' }, { name: 'Change', value: 'change', action: 'Change a record' }, { name: 'Do a Step', value: 'act', action: 'Do a step of a record', description: 'Such as post or confirm' },
        { name: 'Find', value: 'find', action: 'Find records' }, { name: 'Get', value: 'get', action: 'Get a record' }] },
      typeField,
      { displayName: 'Record ID', name: 'id', type: 'string', default: '', required: true, displayOptions: only('get', 'change', 'act') },
      { displayName: 'Step', name: 'action', type: 'string', default: '', required: true, placeholder: 'post', displayOptions: only('act') },
      { displayName: 'Values', name: 'values', type: 'json', default: '{}', required: true, description: 'The fields to fill, by their name in the API. The page API description under Settings lists them.', displayOptions: only('add', 'change') },
      { displayName: 'Search', name: 'search', type: 'string', default: '', displayOptions: only('find') },
      { displayName: 'Filters', name: 'filters', type: 'json', default: '[]', description: 'Such as [{"field":"city","operator":"is","value":"Dhaka"}]', displayOptions: only('find') },
      { displayName: 'Limit', name: 'limit', type: 'number', typeOptions: { minValue: 1 }, default: 50, description: 'Max number of results to return', displayOptions: only('find') },
    ],
  }

  methods = { loadOptions: { getTypes } }

  async execute() {
    const items = this.getInputData()
    const made = []
    const json = (name, i) => { const v = this.getNodeParameter(name, i); return typeof v === 'string' ? JSON.parse(v || 'null') : v }
    for (let i = 0; i < items.length; i++) {
      try {
        const operation = this.getNodeParameter('operation', i), type = this.getNodeParameter('type', i)
        let found
        if (operation === 'find') {
          const limit = this.getNodeParameter('limit', i)
          found = []
          for (let page = 0; found.length < limit; page++) {
            const { rows, total } = await ask(this, 'POST', `${at(type)}/find`, { search: this.getNodeParameter('search', i) || null, filters: json('filters', i) ?? [], page, size: 200 })
            found.push(...rows.map(flat))
            if (!rows.length || found.length >= total) break
          }
          found = found.slice(0, limit)
        } else if (operation === 'add') {
          const { id } = await ask(this, 'POST', at(type), json('values', i))
          found = [await read(this, type, id)]
        } else {
          const id = this.getNodeParameter('id', i)
          if (operation === 'change') await ask(this, 'PUT', at(type, id), { version: (await read(this, type, id)).version, values: json('values', i) })
          if (operation === 'act') await ask(this, 'POST', `${at(type, id)}/actions/${encodeURIComponent(this.getNodeParameter('action', i))}`)
          found = [await read(this, type, id)]
        }
        made.push(...found.map((value) => ({ json: value, pairedItem: { item: i } })))
      } catch (error) {
        if (!this.continueOnFail()) throw error
        made.push({ json: { error: error.message }, pairedItem: { item: i } })
      }
    }
    return [made]
  }
}
module.exports = { Modulyard }
