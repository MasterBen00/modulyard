/** Asks the app with the key of the credentials. */
async function ask(node, method, path, body) {
  const { url } = await node.getCredentials('modulyardApi')
  return node.helpers.httpRequestWithAuthentication.call(node, 'modulyardApi', { method, url: `${String(url).replace(/\/+$/, '')}${path}`, json: true, ...(body !== undefined && { body }) })
}
const at = (type, id) => `/api/records/${encodeURIComponent(type)}${id ? `/${encodeURIComponent(id)}` : ''}`
const flat = ({ id, version, values = {}, labels = {} }) => ({ id, version, ...values, labels })
const read = async (node, type, id) => flat((await ask(node, 'GET', at(type, id))).record)
/** For the list of records in n8n's form. */
async function getTypes() { return (await ask(this, 'GET', '/api/records')).map((t) => ({ name: t.pluralTitle, value: t.key })) }
const typeField = { displayName: 'Records', name: 'type', type: 'options', noDataExpression: true, typeOptions: { loadOptionsMethod: 'getTypes' }, default: '', required: true }
module.exports = { ask, at, flat, read, getTypes, typeField }
