const { createHmac, timingSafeEqual } = require('node:crypto')
const { ask, read, getTypes, typeField } = require('../shared.js')

/** Whether the message really comes from the app, and only just now. */
function genuine(secret, headers, body) {
  const time = headers['x-modulyard-time'] ?? '', signature = headers['x-modulyard-signature'] ?? ''
  if (!/^\d+$/.test(time) || !/^[0-9a-f]{64}$/.test(signature) || Math.abs(Date.now() / 1000 - Number(time)) > 300) return false
  return timingSafeEqual(Buffer.from(signature, 'hex'), createHmac('sha256', secret).update(`${time}.`).update(body).digest())
}

class ModulyardTrigger {
  description = {
    displayName: 'Modulyard Trigger', name: 'modulyardTrigger', icon: 'fa:cubes', group: ['trigger'], version: 1, subtitle: '={{$parameter["type"]}}',
    description: 'Starts when a record is added or changed', defaults: { name: 'Modulyard Trigger' }, inputs: [], outputs: ['main'],
    credentials: [{ name: 'modulyardApi', required: true }],
    webhooks: [{ name: 'default', httpMethod: 'POST', responseMode: 'onReceived', path: 'webhook' }],
    properties: [typeField, { displayName: 'When', name: 'when', type: 'options', default: 'CREATED', options: [{ name: 'Added', value: 'CREATED' }, { name: 'Added or Changed', value: 'SAVED' }, { name: 'Changed', value: 'CHANGED' }] }],
  }

  methods = { loadOptions: { getTypes } }

  webhookMethods = {
    default: {
      async checkExists() { return !!this.getWorkflowStaticData('node').id },
      async create() {
        const { id, secret } = await ask(this, 'POST', '/api/hooks', { name: `n8n ${this.getWorkflow().name ?? ''}`.trim(), type: this.getNodeParameter('type'), when: this.getNodeParameter('when'), address: this.getNodeWebhookUrl('default') })
        Object.assign(this.getWorkflowStaticData('node'), { id, secret })
        return true
      },
      async delete() {
        const kept = this.getWorkflowStaticData('node')
        // Somebody may have removed it in the app already.
        if (kept.id) await ask(this, 'DELETE', `/api/hooks/${kept.id}`).catch(() => {})
        delete kept.id
        delete kept.secret
        return true
      },
    },
  }

  async webhook() {
    const request = this.getRequestObject()
    const body = request.rawBody ?? Buffer.from(JSON.stringify(this.getBodyData()))
    if (!genuine(this.getWorkflowStaticData('node').secret ?? '', this.getHeaderData(), body)) {
      this.getResponseObject().status(401).send('This message is not signed by the app.')
      return { noWebhookResponse: true }
    }
    const { type, recordId } = JSON.parse(body.toString('utf8'))
    return { workflowData: [[{ json: await read(this, type, recordId) }]] }
  }
}
module.exports = { ModulyardTrigger, genuine }
