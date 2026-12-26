import { computed, ref, shallowRef, toRaw } from 'vue'
import { call, Problem, unreachable } from './api'
import { keepPage, onlyTab, Store } from './offline'
import { keepSession, me } from './session'

/** One thing that was done on the phone. Things about the same subject are sent in the order they were done. */
export interface Unsent<Job> { at?: number; title: string; subject: string; job: Job; problem: string | null }
export type Ask = <T = void>(method: string, path: string, body?: unknown) => Promise<T>

interface Work<Known, Job> {
  /** The address of the page. It also names what this phone keeps. */
  page: string
  /** Where everything the page needs comes from. */
  load: string
  send: (subject: string, job: Job, ask: Ask) => Promise<unknown>
  /** What the page shows while a job has not arrived yet. Must not change what it is given. */
  apply: (known: Known, subject: string, job: Job) => Known
  /** A newer job of this kind makes one that still waits needless. */
  replaces?: (older: Job, newer: Job) => boolean
}

/** Work on a phone that survives a reload, a closed browser and a lost connection. */
export function offlineWork<Known extends object, Job>(o: Work<Known, Job>) {
  /** 'other' means that another tab of this browser has the page open. */
  const phase = ref<'loading' | 'other' | 'ready' | 'failed'>('loading')
  const known = shallowRef<Known | null>(null)
  const unsent = shallowRef<Unsent<Job>[]>([])
  const online = ref(true)
  const signedOut = ref(false)
  const readyOffline = ref(false)
  const loadProblem = ref('')
  const refused = computed(() => unsent.value.filter((u) => u.problem))
  const waiting = computed(() => unsent.value.length - refused.value.length)
  const shown = computed<Known | null>(() => known.value && unsent.value.filter((u) => !u.problem).reduce<Known>((all, u) => o.apply(all, u.subject, u.job), known.value))

  let store: Store<Unsent<Job>>
  let release = () => {}
  let sending: Unsent<Job> | null = null
  let timer = 0
  const back = () => void refresh()
  const lost = () => { online.value = false }

  const ask: Ask = async (method, path, body) => {
    try {
      const answer = await call(method, path, body, { stay: true, patience: 45 })
      online.value = true
      signedOut.value = false
      return answer as never
    } catch (error) {
      online.value = !unreachable(error)
      if (error instanceof Problem && error.status === 401) signedOut.value = true
      throw error
    }
  }

  async function open() {
    try {
      // Someone else on the same phone never sees or sends the work of this person.
      const name = `${o.page.slice(1).replaceAll('/', '-')}-${me.value!.companyId}-${me.value!.userId}`
      const free = await onlyTab(name)
      if (!free) return void (phase.value = 'other')
      release = free
      store = await Store.open(name)
      void navigator.storage?.persist?.()
      known.value = (await store.get<Known>('known')) ?? null
      unsent.value = await store.waiting()
      readyOffline.value = !!(await store.get<boolean>('kept'))
    } catch {
      phase.value = 'failed'
      return
    }
    await refresh()
    phase.value = 'ready'
    timer = window.setInterval(back, 60_000)
    addEventListener('online', back)
    addEventListener('offline', lost)
    void keepPage(o.page, () => {
      readyOffline.value = true
      void store.set({ kept: true })
    })
  }
  function close() {
    clearInterval(timer)
    removeEventListener('online', back)
    removeEventListener('offline', lost)
    release()
    release = () => {}
    phase.value = 'loading'
  }

  let refreshing: Promise<void> | null = null
  const refresh = (): Promise<void> => (refreshing ??= load().finally(() => { refreshing = null }))
  async function load() {
    loadProblem.value = ''
    await sendAll()
    try {
      const next = await ask<Known>('GET', o.load)
      known.value = next
      keepSession(o.page)
      await store.set({ known: next })
    } catch (error) {
      if (!unreachable(error) && !signedOut.value) loadProblem.value = error instanceof Error ? error.message : 'Something went wrong.'
    }
  }
  /** What is being sent now may have started before the newest job. */
  const soon = () => void (refreshing ?? Promise.resolve()).then(refresh)

  /** Saved on the phone first. The server hears of it when there is a connection. */
  async function add(title: string, subject: string, job: Job) {
    const old = o.replaces && unsent.value.find((u) => u !== sending && !u.problem && u.subject === subject && u === unsent.value.findLast((x) => x.subject === subject) && o.replaces!(u.job, job))
    if (old) {
      const entry = { ...toRaw(old), title, job }
      await store.change(entry)
      unsent.value = unsent.value.map((u) => (u.at === old.at ? entry : u))
    } else {
      const entry: Unsent<Job> = { title, subject, job, problem: null }
      entry.at = await store.keep(entry)
      unsent.value = [...unsent.value, entry]
    }
    soon()
  }
  async function again(entry: Unsent<Job>) {
    const next = { ...toRaw(entry), problem: null }
    await store.change(next)
    unsent.value = unsent.value.map((u) => (u.at === entry.at ? next : u))
    soon()
  }
  async function forget(entry: Unsent<Job>) {
    await store.sent(entry.at!)
    unsent.value = unsent.value.filter((u) => u.at !== entry.at)
  }

  /** Oldest first and one at a time. When one is refused, later ones about the same subject wait for a decision. */
  async function sendAll() {
    for (;;) {
      const entry = unsent.value.find((u) => !u.problem && !refused.value.some((r) => r.subject === u.subject))
      if (!entry) return
      sending = entry
      try {
        await o.send(entry.subject, entry.job, ask)
        if (known.value) known.value = o.apply(known.value, entry.subject, entry.job)
        await store.sent(entry.at!, { known: known.value })
        unsent.value = unsent.value.filter((u) => u.at !== entry.at)
      } catch (error) {
        if (unreachable(error) || (error instanceof Problem && ([401, 403, 429].includes(error.status) || error.status >= 500))) return
        const refusedNow = { ...toRaw(entry), problem: error instanceof Error ? error.message : 'Something went wrong.' }
        await store.change(refusedNow)
        unsent.value = unsent.value.map((u) => (u.at === entry.at ? refusedNow : u))
      } finally {
        sending = null
      }
    }
  }

  return { page: o.page, phase, shown, refused, waiting, online, signedOut, readyOffline, loadProblem, open, close, refresh, add, again, forget }
}
