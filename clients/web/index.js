// Works in Node, Deno, Bun and workers. An API key must never be in a web page: everybody could read it there.

export class Problem extends Error {
  constructor(message, status, fields = {}) {
    super(message)
    this.name = 'Problem'
    this.status = status
    this.fields = fields
  }
}

const wait = (ms) => new Promise((done) => setTimeout(done, ms))

export function connect({ url, key, fetch: send = globalThis.fetch, patience = 30_000 }) {
  const base = String(url).replace(/\/+$/, '')

  async function call(method, path, body) {
    const form = body instanceof FormData
    for (let attempt = 1; ; attempt++) {
      const answer = await send(base + path, {
        method,
        headers: { Accept: 'application/json', Authorization: `Bearer ${key}`, ...(body !== undefined && !form && { 'Content-Type': 'application/json' }) },
        body: body === undefined || form ? body : JSON.stringify(body),
        signal: AbortSignal.timeout(patience),
      })
      if (answer.ok) return answer
      // Nothing was done yet when the server asks to slow down, so the same can be sent again.
      if (answer.status === 429 && attempt < 4) {
        await answer.body?.cancel()
        await wait(Math.min(Number(answer.headers.get('Retry-After')) || 2 ** attempt, 60) * 1000)
        continue
      }
      const said = await answer.json().catch(() => ({}))
      throw new Problem(said.detail ?? `The server answered ${answer.status}.`, answer.status, said.fields)
    }
  }
  const json = async (method, path, body) => {
    const text = await (await call(method, path, body)).text()
    return text ? JSON.parse(text) : undefined
  }

  const records = (type) => {
    const at = `/api/records/${encodeURIComponent(type)}`
    const one = (id) => `${at}/${encodeURIComponent(id)}`
    const find = ({ search, filters, sort, archived = false, page = 0, size = 50 } = {}) => json('POST', `${at}/find`, { search, filters, sort, archived, page, size })
    return {
      find,
      async *all(query = {}) {
        for (let page = 0, seen = 0; ; page++) {
          const { rows, total } = await find({ ...query, page, size: 200 })
          yield* rows
          seen += rows.length
          if (!rows.length || seen >= total) return
        }
      },
      get: async (id) => (await json('GET', one(id))).record,
      add: async (values) => (await json('POST', at, values)).id,
      change: (id, version, values) => json('PUT', one(id), { version, values }),
      act: (id, action) => json('POST', `${one(id)}/actions/${encodeURIComponent(action)}`),
      archive: (id) => json('POST', `${one(id)}/archive`),
      restore: (id) => json('POST', `${one(id)}/restore`),
      files: (id) => json('GET', `/api/files/of/${encodeURIComponent(type)}/${encodeURIComponent(id)}`),
      attach: async (id, name, content) => {
        const form = new FormData()
        form.append('file', content instanceof Blob ? content : new Blob([content]), name)
        return (await json('POST', `/api/files/of/${encodeURIComponent(type)}/${encodeURIComponent(id)}`, form)).id
      },
    }
  }

  return {
    records,
    file: async (id) => new Uint8Array(await (await call('GET', `/api/files/${encodeURIComponent(id)}`)).arrayBuffer()),
    /** Any other address, such as one of your own module. */
    call: json,
  }
}

/** Whether a message really comes from the app. Give it the text exactly as it arrived. */
export async function verify({ secret, body, headers, now = Date.now() }) {
  const read = (name) => (typeof headers.get === 'function' ? headers.get(name) : (headers[name.toLowerCase()] ?? headers[name]))
  const time = read('X-Modulyard-Time'), signature = read('X-Modulyard-Signature')
  // An old message could be one that somebody caught and sends again.
  if (!/^\d+$/.test(time ?? '') || !/^[0-9a-f]{64}$/.test(signature ?? '') || Math.abs(now / 1000 - Number(time)) > 300) return false
  const text = new TextEncoder()
  const key = await crypto.subtle.importKey('raw', text.encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['verify'])
  return crypto.subtle.verify('HMAC', key, Uint8Array.from(signature.match(/../g), (b) => parseInt(b, 16)), text.encode(`${time}.${body}`))
}
