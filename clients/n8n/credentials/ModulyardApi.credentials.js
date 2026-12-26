class ModulyardApi {
  name = 'modulyardApi'
  displayName = 'Modulyard API'
  properties = [
    { displayName: 'Address of Your App', name: 'url', type: 'string', default: '', placeholder: 'https://app.example.com', required: true },
    { displayName: 'API Key', name: 'key', type: 'string', typeOptions: { password: true }, default: '', required: true, description: 'Make one under Settings, API keys' },
  ]
  authenticate = { type: 'generic', properties: { headers: { Authorization: '=Bearer {{$credentials.key}}' } } }
  test = { request: { baseURL: '={{$credentials.url.replace(/\\/+$/, "")}}', url: '/api/records' } }
}
module.exports = { ModulyardApi }
