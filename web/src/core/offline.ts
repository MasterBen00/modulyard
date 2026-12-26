/** What a screen keeps on this phone: what it knows, and everything that was not sent yet. */
export class Store<Entry extends { at?: number }> {
  private constructor(private db: IDBDatabase) {}

  static open<E extends { at?: number }>(name: string): Promise<Store<E>> {
    return new Promise((done, fail) => {
      const ask = indexedDB.open(name, 1)
      ask.onupgradeneeded = () => {
        ask.result.createObjectStore('values')
        ask.result.createObjectStore('waiting', { keyPath: 'at', autoIncrement: true })
      }
      ask.onsuccess = () => done(new Store<E>(ask.result))
      ask.onerror = () => fail(ask.error)
    })
  }

  /** Done only when it is safely on the disk. */
  private run<T>(mode: IDBTransactionMode, work: (values: IDBObjectStore, waiting: IDBObjectStore) => IDBRequest | void): Promise<T> {
    return new Promise((done, fail) => {
      const t = this.db.transaction(['values', 'waiting'], mode, { durability: mode === 'readwrite' ? 'strict' : 'default' })
      const ask = work(t.objectStore('values'), t.objectStore('waiting'))
      t.oncomplete = () => done((ask ? ask.result : undefined) as T)
      t.onerror = () => fail(t.error)
      t.onabort = () => fail(t.error)
    })
  }

  get<T>(name: string) { return this.run<T | undefined>('readonly', (v) => v.get(name)) }
  /** Vue's own wrapping cannot be stored, so everything is copied as plain data. */
  set(values: Record<string, unknown>) { return this.run<void>('readwrite', (v) => { for (const [k, x] of Object.entries(values)) v.put(plain(x), k) }) }
  waiting() { return this.run<Entry[]>('readonly', (_, w) => w.getAll()) }
  /** @returns its place in the queue */
  keep(entry: Entry) { return this.run<number>('readwrite', (_, w) => w.add(plain(entry))) }
  change(entry: Entry) { return this.run<void>('readwrite', (_, w) => { w.put(plain(entry)) }) }
  sent(at: number, values: Record<string, unknown> = {}) {
    return this.run<void>('readwrite', (v, w) => {
      for (const [k, x] of Object.entries(values)) v.put(plain(x), k)
      w.delete(at)
    })
  }
}

const plain = (value: unknown) => (value === undefined ? null : JSON.parse(JSON.stringify(value)))

/** Also works where the page is not opened over https. */
export function newKey(): string {
  if (crypto.randomUUID) return crypto.randomUUID()
  const b = crypto.getRandomValues(new Uint8Array(16))
  b[6] = (b[6]! & 15) | 64
  b[8] = (b[8]! & 63) | 128
  const h = [...b].map((x) => x.toString(16).padStart(2, '0')).join('')
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`
}

/** Only one tab of a browser may send what waits. @returns a function that gives the place free again, or null when another tab has it */
export function onlyTab(name: string): Promise<(() => void) | null> {
  return new Promise((done) => {
    if (!navigator.locks) return done(() => {})
    void navigator.locks.request(name, { ifAvailable: true }, (lock) => {
      if (!lock) return done(null)
      return new Promise<void>((end) => done(end))
    })
  })
}

/** Keeps a page and its files on this phone, so it opens without a connection. Only over https or on localhost. @param kept is told when it is safely there */
export async function keepPage(page: string, kept: () => void) {
  if (!('serviceWorker' in navigator) || import.meta.env.DEV) return
  try {
    const registration = await navigator.serviceWorker.register(`/offline-worker.js?page=${page}`, { scope: page })
    const worker = registration.active ?? (await navigator.serviceWorker.ready).active!
    navigator.serviceWorker.addEventListener('message', (e) => { if (e.data?.type === 'kept' && e.data.ok) kept() })
    await document.fonts.ready
    const entry = new URL(document.querySelector<HTMLScriptElement>('script[type="module"][src]')!.src).pathname
    const files = performance.getEntriesByType('resource').map((r) => new URL(r.name)).filter((u) => u.origin === location.origin && !u.pathname.startsWith('/api/')).map((u) => u.pathname)
    worker.postMessage({ type: 'keep', entry, files: [...files, ...[...document.querySelectorAll<HTMLLinkElement>('link[href]')].map((l) => new URL(l.href).pathname), '/logo.svg'] })
  } catch { /* without it the screen still works while it stays open */ }
}
