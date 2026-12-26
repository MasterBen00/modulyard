import { computed, ref, shallowRef, toRaw } from 'vue'
import { call, Problem, unreachable } from '../../core/api'
import { keepPage as keep, newKey, onlyTab, Store } from '../../core/offline'
import { keepSession, me } from '../../core/session'
import { overlay, type Unsent, type Work } from './answers'
import type { Inspection } from './kit'

// The phone of someone who inspects. Answers and photos survive a reload, a closed browser and a lost connection.

interface Phone { company: string; today: string; inspections: Inspection[] }
/** 'other' means that another tab of this browser has the page open. */
export const phase = ref<'loading' | 'other' | 'ready'>('loading')
const known = shallowRef<Phone | null>(null)
export const unsent = ref<Unsent[]>([])
export const online = ref(true)
export const signedOut = ref(false)
export const readyOffline = ref(false)
export const loadProblem = ref('')
export const inspections = computed(() => known.value && overlay(known.value.inspections, unsent.value.filter((u) => !u.problem).map((u) => toRaw(u))))
export const refused = computed(() => unsent.value.filter((u) => u.problem))
export const waiting = computed(() => unsent.value.length - refused.value.length)
export const today = computed(() => known.value?.today ?? '')

let store: Store<Unsent>
let release = () => {}
const timers: number[] = []
const back = () => void refresh()
const lost = () => (online.value = false)

async function ask<T = void>(method: string, path: string, body?: unknown): Promise<T> {
  try {
    const answer = await call<T>(method, path, body, { stay: true, patience: 45 })
    online.value = true
    signedOut.value = false
    return answer
  } catch (error) {
    online.value = !unreachable(error)
    if (error instanceof Problem && error.status === 401) signedOut.value = true
    throw error
  }
}

export async function openPage() {
  // Someone else on the same phone never sees or sends the work of this person.
  const name = `inspect-${me.value!.companyId}-${me.value!.userId}`
  const free = await onlyTab(name)
  if (!free) return void (phase.value = 'other')
  release = free
  store = await Store.open<Unsent>(name)
  void navigator.storage?.persist?.()
  known.value = (await store.get<Phone>('phone')) ?? null
  unsent.value = await store.waiting()
  await refresh()
  phase.value = 'ready'
  timers.push(window.setInterval(back, 60_000))
  addEventListener('online', back)
  addEventListener('offline', lost)
}
export function closePage() {
  timers.splice(0).forEach(clearInterval)
  removeEventListener('online', back)
  removeEventListener('offline', lost)
  release()
  release = () => {}
  phase.value = 'loading'
}

let refreshing: Promise<void> | null = null
export function refresh(): Promise<void> { return (refreshing ??= load().finally(() => (refreshing = null))) }
async function load() {
  loadProblem.value = ''
  await send()
  try {
    const next = await ask<Phone>('GET', '/api/risk/phone')
    known.value = next
    keepSession('/inspect')
    await store.set({ phone: next })
  } catch (error) {
    if (!unreachable(error) && !signedOut.value) loadProblem.value = error instanceof Error ? error.message : 'Something went wrong.'
  }
}

/** Saved on the phone first. The server hears of it when there is a connection. */
export async function add(title: string, inspection: string, work: Work) {
  const entry: Unsent = { title, inspection, work, problem: null }
  entry.at = await store.keep(entry)
  unsent.value.push(entry)
  soon()
}
/** What is being sent now may have started before the newest answer. */
const soon = () => void (refreshing ?? Promise.resolve()).then(refresh)
export async function again(entry: Unsent) {
  entry.problem = null
  await store.change(toRaw(entry))
  soon()
}
export async function forget(entry: Unsent) {
  await store.sent(entry.at!)
  unsent.value = unsent.value.filter((u) => u.at !== entry.at)
}
export { newKey }

/** Oldest first and one at a time, so an inspection is finished only after its answers and photos arrived. */
async function send() {
  for (;;) {
    const entry = unsent.value.find((u) => !u.problem && !refused.value.some((r) => r.inspection === u.inspection))
    if (!entry) return
    const { work, inspection } = toRaw(entry)
    try {
      const path = `/api/risk/inspections/${inspection}/`
      if (work.kind === 'ANSWER') await ask('POST', `${path}answers`, { answers: [work.answer] })
      else if (work.kind === 'PHOTO') await ask('POST', `${path}photos`, work.photo)
      else await ask('POST', `${path}finish`, { text: work.note })
      if (known.value) known.value = { ...known.value, inspections: overlay(known.value.inspections, [toRaw(entry)]) }
      await store.sent(entry.at!, { phone: known.value })
      unsent.value = unsent.value.filter((u) => u.at !== entry.at)
    } catch (error) {
      if (unreachable(error) || (error instanceof Problem && [401, 403, 429].includes(error.status)) || (error instanceof Problem && error.status >= 500)) return
      entry.problem = error instanceof Error ? error.message : 'Something went wrong.'
      await store.change(toRaw(entry))
    }
  }
}
export const keepPage = () => keep('/inspect', () => (readyOffline.value = true))
