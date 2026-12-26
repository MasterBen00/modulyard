import type { Waiting } from './types'

/** What a till keeps on this device, for each company apart: settings, items, bills, and everything that was not sent yet. */
export class Store {
  private constructor(private db: IDBDatabase) {}

  static open(company: string): Promise<Store> {
    return new Promise((done, fail) => {
      const ask = indexedDB.open(`till-${company}`, 1)
      ask.onupgradeneeded = () => {
        ask.result.createObjectStore('values')
        ask.result.createObjectStore('waiting', { keyPath: 'at', autoIncrement: true })
      }
      ask.onsuccess = () => done(new Store(ask.result))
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
  waiting() { return this.run<Waiting[]>('readonly', (_, w) => w.getAll()) }
  /** Keeps something to send together with other values, or none of it. @returns its place in the queue */
  keep(entry: Waiting, values: Record<string, unknown>) {
    return this.run<number>('readwrite', (v, w) => {
      for (const [k, x] of Object.entries(values)) v.put(plain(x), k)
      return w.add(plain(entry) as Waiting)
    })
  }
  change(entry: Waiting) { return this.run<void>('readwrite', (_, w) => { w.put(plain(entry)) }) }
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
