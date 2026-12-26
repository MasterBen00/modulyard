import { useQueryClient } from '@tanstack/vue-query'
import { company } from '../../core/session'
import type { Act, Drive, DriveStop, Stop } from './types'

export const clock = (moment: string) => new Intl.DateTimeFormat('en-GB', { timeZone: company.value?.timeZone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(moment))

/** Whole and exact, as money must not go through floating point. */
export function plus(a: string, b: string): string {
  const places = Math.max(...[a, b].map((n) => (n.split('.')[1] ?? '').length))
  const whole = (n: string) => BigInt(n.replace('.', '') + '0'.repeat(places - (n.split('.')[1] ?? '').length))
  const sum = whole(a) + whole(b)
  const digits = (sum < 0n ? -sum : sum).toString().padStart(places + 1, '0')
  const text = places ? `${digits.slice(0, -places)}.${digits.slice(-places)}` : digits
  return (sum < 0n ? '-' : '') + text
}
/** "1,250.5" or "1250.50" as the server wants it, or null when it is no amount. */
export function typed(text: string): string | null {
  const plain = text.replace(/[,\s]/g, '')
  return /^\d{1,13}(\.\d{1,6})?$/.test(plain) ? plain : null
}

export const isOpen = (s: { state: Stop['state'] }) => s.state === 'OPEN' || s.state === 'ARRIVED'

/** The work of the driver with everything they did that the server does not know yet. */
export function overlay(drive: Drive, acts: Act[]): Drive {
  if (!acts.length) return drive
  const next = structuredClone(drive)
  for (const a of acts) {
    const route = next.routes.find((r) => (a.routeId ? r.id === a.routeId : r.stops.some((s) => s.stop.id === a.stopId)))
    if (!route) continue
    if (a.kind === 'ACCEPT') route.acceptedAt ??= a.at
    if (a.kind === 'CHECK') route.checked = true
    if (a.kind === 'START' && route.state === 'PLANNED') Object.assign(route, { state: 'RUNNING', startedAt: a.at, acceptedAt: route.acceptedAt ?? a.at })
    if (a.kind === 'END' && route.state === 'RUNNING') {
      route.state = 'DONE'
      route.stops = route.stops.filter((s) => !isOpen(s.stop))
    }
    const found = route.stops.find((s) => s.stop.id === a.stopId)
    if (!found || !isOpen(found.stop)) continue
    if (a.kind === 'ARRIVE') Object.assign(found.stop, { state: 'ARRIVED', arrivedAt: a.at })
    if (a.kind === 'DONE') {
      finish(found, 'DONE', a.at)
      found.cashCollected = a.cash ?? '0'
      if (next.purse && a.cash) {
        next.purse.held = plus(next.purse.held, a.cash)
        next.purse.collected = plus(next.purse.collected, a.cash)
      }
    }
    if (a.kind === 'FAILED') {
      finish(found, 'FAILED', a.at)
      found.failedBecause = next.reasons.find((r) => r.id === a.reasonId)?.name ?? null
    }
  }
  return next
}
const finish = (s: DriveStop, state: 'DONE' | 'FAILED', at: string) => Object.assign(s.stop, { state, finishedAt: at, arrivedAt: s.stop.arrivedAt ?? at })

// ---- the map

export interface Dot { lat: number; lng: number }
export interface View { x: (d: Dot) => number; y: (d: Dot) => number; /** A round number of km, and how wide it is on the map. */ scale: { km: number; width: number } }

/** Fits all places into a picture of this size. Straight and simple: good for one town or region, not for the whole world. */
export function fit(dots: Dot[], width: number, height: number, edge = 36): View {
  const all = dots.length ? dots : [{ lat: 0, lng: 0 }]
  const lats = all.map((d) => d.lat), lngs = all.map((d) => d.lng)
  const middle = { lat: (Math.min(...lats) + Math.max(...lats)) / 2, lng: (Math.min(...lngs) + Math.max(...lngs)) / 2 }
  const narrow = Math.max(Math.cos((middle.lat * Math.PI) / 180), 0.05)
  // Never closer than about 1 km, so one single place does not fill everything.
  const high = Math.max(Math.max(...lats) - Math.min(...lats), 0.009), wide = Math.max((Math.max(...lngs) - Math.min(...lngs)) * narrow, 0.009)
  const size = Math.min((width - 2 * edge) / wide, (height - 2 * edge) / high)
  const perKm = size / 111.195
  const km = [0.1, 0.2, 0.5, 1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000].filter((k) => k * perKm <= width / 4).at(-1) ?? 0.1
  return { x: (d) => width / 2 + (d.lng - middle.lng) * narrow * size, y: (d) => height / 2 - (d.lat - middle.lat) * size, scale: { km, width: km * perKm } }
}
export const hasPlace = <T extends { lat: number | null; lng: number | null }>(p: T): p is T & Dot => p.lat !== null && p.lng !== null

// ---- links to a map app. The driver chooses, and nothing is sent before they tap it.

export const mapApps = {
  phone: { title: 'The map app of this phone', to: (s: Stop) => `geo:${hasPlace(s) && !s.near ? `${s.lat},${s.lng}?q=${s.lat},${s.lng}` : `0,0?q=${encodeURIComponent(s.address)}`}` },
  google: { title: 'Google Maps', to: (s: Stop) => `https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(hasPlace(s) && !s.near ? `${s.lat},${s.lng}` : s.address)}` },
  apple: { title: 'Apple Maps', to: (s: Stop) => `https://maps.apple.com/?daddr=${encodeURIComponent(hasPlace(s) && !s.near ? `${s.lat},${s.lng}` : s.address)}` },
  osm: { title: 'OpenStreetMap', to: (s: Stop) => (hasPlace(s) && !s.near ? `https://www.openstreetmap.org/directions?to=${s.lat}%2C${s.lng}` : `https://www.openstreetmap.org/search?query=${encodeURIComponent(s.address)}`) },
} as const
export type MapApp = keyof typeof mapApps

export const kinds = { DELIVER: 'Bring', COLLECT: 'Collect', TRANSFER: 'Move' }
export const count = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`

export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all(['record', 'list', 'side', 'delivery'].map((key) => client.invalidateQueries({ queryKey: [key] })))
}
