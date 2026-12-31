/** A problem the server explained, with messages for single fields where it can. */
export class Problem extends Error {
  constructor(message: string, readonly status: number, readonly fields: Record<string, string> = {}) {
    super(message)
  }
}

/** Whether nobody answered, so the same thing may work later. */
export const unreachable = (error: unknown) => error instanceof Problem && (error.status === 0 || error.status >= 502)

const cookie = (name: string) => document.cookie.split('; ').find((c) => c.startsWith(`${name}=`))?.slice(name.length + 1) ?? ''

let signedOut = () => {}
export const onSignedOut = (action: () => void) => (signedOut = action)

/** @param stay the screen handles being signed out by itself; @param patience how many seconds to wait for an answer */
export async function send(method: string, path: string, body?: unknown, { stay = false, patience }: { stay?: boolean; patience?: number } = {}): Promise<Response> {
  const isForm = body instanceof FormData
  let response: Response
  try {
    response = await fetch(path, {
      method,
      headers: {
        Accept: 'application/json',
        'X-XSRF-TOKEN': cookie('XSRF-TOKEN'),
        ...(body === undefined || isForm ? {} : { 'Content-Type': 'application/json' }),
      },
      body: body === undefined ? undefined : isForm ? body : JSON.stringify(body),
      signal: patience ? AbortSignal.timeout(patience * 1000) : undefined,
    })
  } catch {
    throw new Problem('The server cannot be reached. Check your connection and try again.', 0)
  }
  if (response.ok) return response
  const detail = await response.json().catch(() => ({}))
  if (response.status === 401 && !stay && !path.startsWith('/api/auth/')) signedOut()
  // While the app starts, the web server answers in its place, without a message for people.
  const other = response.status >= 502 ? 'The app is not ready at the moment. Try again in a minute.' : 'Something went wrong. Try again.'
  throw new Problem(detail.detail ?? other, response.status, detail.fields ?? {})
}

export async function call<T = void>(method: string, path: string, body?: unknown, how?: Parameters<typeof send>[3]): Promise<T> {
  const text = await (await send(method, path, body, how)).text()
  return (text ? JSON.parse(text) : undefined) as T
}

export const get = <T>(path: string) => call<T>('GET', path)
export const post = <T = void>(path: string, body: unknown = {}) => call<T>('POST', path, body)
export const put = <T = void>(path: string, body: unknown) => call<T>('PUT', path, body)
export const remove = (path: string) => call('DELETE', path)

/** Saves an answer from the server as a file. */
export async function download(method: string, path: string, body: unknown, name: string) {
  const url = URL.createObjectURL(await (await send(method, path, body)).blob())
  const link = Object.assign(document.createElement('a'), { href: url, download: name })
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 10_000)
}
