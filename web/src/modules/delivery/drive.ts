import { computed, ref, shallowRef, toRaw } from 'vue'
import { call, Problem, unreachable } from '../../core/api'
import { keepPage as keep, newKey, onlyTab, Store } from '../../core/offline'
import { keepSession, me } from '../../core/session'
import { toast } from '../../core/ui/toast'
import { overlay, type MapApp } from './stops'
import type { Act, Drive, Unsent } from './types'

// The phone of a driver. Everything here survives a reload, a closed browser and a lost connection.

/** 'other' means that another tab of this browser is the driver screen. */
export const phase = ref<'loading' | 'other' | 'ready'>('loading')
/** The last answer of the server, without what waits here. */
const known = shallowRef<Drive | null>(null)
export const knownAt = ref<string | null>(null)
export const unsent = ref<Unsent[]>([])
export const online = ref(true)
export const signedOut = ref(false)
export const readyOffline = ref(false)
export const mapApp = ref<MapApp | ''>('')
export const loadProblem = ref('')
/** What was refused is not shown as done. The driver has to look at it. */
export const drive = computed(() => known.value && overlay(known.value, unsent.value.filter((u) => !u.problem).map((u) => toRaw(u).act)))
export const refused = computed(() => unsent.value.filter((u) => u.problem))
export const waiting = computed(() => unsent.value.length - refused.value.length)

let store: Store<Unsent>

/** Asks the server, and notices whether it can be reached. */
async function ask<T = void>(method: string, path: string, body?: unknown, patience = 15): Promise<T> {
  try {
    const answer = await call<T>(method, path, body, { stay: true, patience })
    online.value = true
    signedOut.value = false
    return answer
  } catch (error) {
    online.value = !unreachable(error)
    if (error instanceof Problem && error.status === 401) signedOut.value = true
    throw error
  }
}

const timers: number[] = []
const back = () => void refresh()
const lost = () => (online.value = false)
let release = () => {}

export async function openPage() {
  // Someone else on the same phone never sees or sends the work of this driver.
  const name = `driver-${me.value!.companyId}-${me.value!.userId}`
  const free = await onlyTab(name)
  if (!free) {
    phase.value = 'other'
    return
  }
  release = free
  store = await Store.open(name)
  void navigator.storage?.persist?.()
  known.value = (await store.get<Drive>('drive')) ?? null
  knownAt.value = (await store.get<string>('at')) ?? null
  mapApp.value = (await store.get<MapApp>('map')) ?? ''
  spots = (await store.get<Spots>('spots')) ?? { route: '', spots: [] }
  unsent.value = await store.waiting()
  await refresh()
  phase.value = 'ready'
  timers.push(window.setInterval(() => void refresh(), 45_000))
  addEventListener('online', back)
  addEventListener('offline', lost)
}
export function closePage() {
  timers.splice(0).forEach(clearInterval)
  removeEventListener('online', back)
  removeEventListener('offline', lost)
  stopWatching()
  release()
  phase.value = 'loading'
}

let refreshing: Promise<void> | null = null
/** Sends what waits, then gets the newest route. */
export function refresh(): Promise<void> {
  return (refreshing ??= load().finally(() => (refreshing = null)))
}
async function load() {
  loadProblem.value = ''
  await send()
  try {
    const next = await ask<Drive>('GET', '/api/delivery/drive')
    known.value = next
    knownAt.value = new Date().toISOString()
    keepSession('/driver')
    await store.set({ drive: next, at: knownAt.value })
    watchPlace()
    await sendSpots()
  } catch (error) {
    if (!unreachable(error) && !signedOut.value) loadProblem.value = error instanceof Error ? error.message : 'Something went wrong.'
  }
}

/** Saves it on the phone first. The server hears of it when there is a connection, and nobody at the door has to wait for that. */
export async function act(title: string, what: Omit<Act, 'key' | 'at'>) {
  const entry: Unsent = { title, problem: null, act: { ...what, key: newKey(), at: new Date().toISOString() } }
  entry.at = await store.keep(entry)
  unsent.value.push(entry)
  watchPlace()
  soon()
}
/** What is being sent now may have started before the newest step was added. */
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

/** Oldest first and one at a time, as a stop can only be finished after the route has started. */
async function send() {
  for (;;) {
    const entry = unsent.value.find((u) => !u.problem)
    if (!entry) return
    try {
      const answer = await ask<{ again: boolean; note: string | null }>('POST', '/api/delivery/drive/act', toRaw(entry).act, 60)
      // Kept as known at once, so nothing jumps back before the new route is here.
      if (known.value) {
        known.value = overlay(known.value, [toRaw(entry).act])
        await store.sent(entry.at!, { drive: known.value })
      } else await store.sent(entry.at!)
      unsent.value = unsent.value.filter((u) => u.at !== entry.at)
      if (answer.note) toast(answer.note)
    } catch (error) {
      if (unreachable(error) || (error instanceof Problem && (error.status === 401 || error.status === 403 || error.status === 429 || error.status >= 500))) return
      entry.problem = error instanceof Error ? error.message : 'Something went wrong.'
      await store.change(toRaw(entry))
      toast(entry.problem, true)
    }
  }
}

export async function chooseMap(app: MapApp) {
  mapApp.value = app
  await store.set({ map: app })
}

// ---- where the driver is: only while a route runs, only when they allowed it, and only while this screen is open

interface Spots { route: string; spots: { at: string; lat: number; lng: number; accuracy: number }[] }
let spots: Spots = { route: '', spots: [] }
let watching: number | null = null
export const placeProblem = ref('')
const running = () => drive.value?.routes.find((r) => r.state === 'RUNNING')
export const here = shallowRef<{ lat: string; lng: string } | null>(null)

function watchPlace() {
  if (!drive.value?.me?.shareLocation || !running()) return stopWatching()
  if (watching !== null || !navigator.geolocation) return
  watching = navigator.geolocation.watchPosition(({ coords, timestamp }) => {
    placeProblem.value = ''
    here.value = { lat: coords.latitude.toFixed(6), lng: coords.longitude.toFixed(6) }
    const route = running()?.id
    if (!route || coords.accuracy > 200) return
    if (spots.route !== route) spots = { route, spots: [] }
    const last = spots.spots.at(-1)
    // Twice a minute is enough to follow a route, and is kind to the battery.
    if (last && timestamp - Date.parse(last.at) < 30_000) return
    spots.spots.push({ at: new Date(timestamp).toISOString(), lat: coords.latitude, lng: coords.longitude, accuracy: Math.round(coords.accuracy) })
    spots.spots = spots.spots.slice(-1000)
    void store.set({ spots })
  }, (error) => (placeProblem.value = error.code === 1 ? 'Your browser does not allow this page to see where you are.' : 'The phone cannot find where you are right now.'), { enableHighAccuracy: true, maximumAge: 15_000 })
}
function stopWatching() {
  if (watching !== null) navigator.geolocation.clearWatch(watching)
  watching = null
  here.value = null
}
async function sendSpots() {
  const batch = spots.spots.length
  if (!batch) return
  const { route } = spots
  await ask('POST', '/api/delivery/drive/spots', spots)
  if (spots.route === route) spots.spots = spots.spots.slice(batch)
  await store.set({ spots })
}
export async function share(on: boolean) {
  await ask('PUT', '/api/delivery/drive/share', { on })
  if (!on) {
    stopWatching()
    spots = { route: '', spots: [] }
    await store.set({ spots })
  }
  await refresh()
}

export const keepPage = () => keep('/driver', () => (readyOffline.value = true))
